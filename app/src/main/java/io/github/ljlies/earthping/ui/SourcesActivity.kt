package io.github.ljlies.earthping.ui

import android.os.Bundle
import android.text.InputType
import android.widget.EditText
import androidx.appcompat.app.AppCompatActivity
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import io.github.ljlies.earthping.Prefs
import io.github.ljlies.earthping.R
import io.github.ljlies.earthping.feed.FeedAddress
import io.github.ljlies.earthping.feed.FeedConnection
import io.github.ljlies.earthping.provider.Endpoint
import io.github.ljlies.earthping.provider.Product
import io.github.ljlies.earthping.provider.Provider
import io.github.ljlies.earthping.provider.Providers
import io.github.ljlies.earthping.provider.Reason
import io.github.ljlies.earthping.provider.SourceMode
import io.github.ljlies.earthping.provider.SourcePolicy
import io.github.ljlies.earthping.push.PushSetup
import io.github.ljlies.earthping.service.ListenerService
import io.github.ljlies.earthping.service.ServiceStatus
import io.github.ljlies.earthping.service.SourceReview

class SourcesActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setTitle(R.string.sources)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        if (savedInstanceState == null) supportFragmentManager.beginTransaction()
            .replace(android.R.id.content, SourcesFragment()).commit()
    }

    override fun onSupportNavigateUp(): Boolean { finish(); return true }
}

class SourcesFragment : PreferenceFragmentCompat() {
    private val prefs by lazy { Prefs(requireContext()) }
    private val choices by lazy { resources.getStringArray(R.array.source_modes) }

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        preferenceScreen = preferenceManager.createPreferenceScreen(requireContext())
        for (provider in Providers.byId.values) {
            preferenceScreen.addPreference(Preference(requireContext()).apply {
                key = provider.id
                title = provider.displayName
                isIconSpaceReserved = false
                setOnPreferenceClickListener { edit(provider); true }
            })
        }
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        val policy = SourcePolicy(prefs)
        val pending = policy.pending
        for (provider in Providers.byId.values) {
            val current = policy.selected == provider
            val mode = policy.mode(provider)
            val state = when {
                mode == SourceMode.DISABLED -> null
                provider in pending -> getString(if (policy.reason == Reason.WORLD) R.string.source_world else R.string.source_area)
                provider.endpoint is Endpoint.Editable && !current -> getString(R.string.source_needs_server)
                provider.endpoint == Endpoint.Managed -> getString(if (prefs.serviceEnabled &&
                    ServiceStatus.state == ServiceStatus.State.CONNECTED) R.string.chip_listening else R.string.feed_not_connected)
                !current -> getString(R.string.source_unapproved)
                policy.activeServer == null -> getString(R.string.source_standby)
                !prefs.serviceEnabled -> getString(R.string.state_disabled)
                FeedConnection.status == FeedConnection.SLEEPING -> getString(R.string.feed_sleeping)
                FeedConnection.status != null -> getString(R.string.feed_connected, FeedConnection.status)
                else -> getString(R.string.feed_not_connected)
            }
            findPreference<Preference>(provider.id)?.summary = listOfNotNull(
                choices[mode.ordinal], policy.server?.takeIf { current }?.let(FeedAddress::label), state
            ).joinToString(" · ")
        }
    }

    private fun edit(provider: Provider) {
        val policy = SourcePolicy(prefs)
        val endpoint = provider.endpoint
        val input = if (endpoint is Endpoint.Editable) EditText(requireContext()).apply {
            hint = endpoint.suggested ?: getString(R.string.feed_server)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setSingleLine()
            setText(if (policy.selected == provider) prefs.feedServer else prefs.raw.getString("draft_${provider.id}", ""))
            val margin = (24 * resources.displayMetrics.density).toInt()
            setPaddingRelative(margin, paddingTop, margin, paddingBottom)
        } else null
        var mode = policy.mode(provider)
        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(provider.displayName)
            .setSingleChoiceItems(choices, mode.ordinal) { _, i -> mode = SourceMode.entries[i] }
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.save, null)
        if (input != null) dialog.setView(input)
        val shown = dialog.show()
        shown.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setOnClickListener {
            val address = when (endpoint) {
                Endpoint.Managed -> null
                is Endpoint.Fixed -> endpoint.url
                is Endpoint.Editable -> endpoint.resolve(input!!.text.toString())
            }
            if (mode != SourceMode.DISABLED && input != null &&
                (address == null || FeedAddress.source(address).provider != provider)) {
                input.error = getString(R.string.source_needs_server)
                input.requestFocus()
                return@setOnClickListener
            }
            shown.dismiss()
            val old = SourcePolicy(prefs)
            val message = when {
                mode == SourceMode.DISABLED -> getString(R.string.source_disable, provider.displayName)
                endpoint == Endpoint.Managed -> getString(R.string.disclaimer_full)
                else -> buildList {
                    add(getString(R.string.source_disclosure, FeedAddress.label(address!!)))
                    if (Product.EARLY_WARNING !in provider.products) add(getString(R.string.source_reports))
                    if (address.startsWith("ws://", true)) add(getString(R.string.source_insecure))
                    if (old.server != null && old.server != address) add(getString(R.string.source_replace, FeedAddress.label(old.server)))
                }.joinToString("\n\n")
            }
            MaterialAlertDialogBuilder(requireContext()).setTitle(provider.displayName)
                .setMessage(message).setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.save) { _, _ ->
                    if (old.server == SourcePolicy(prefs).server) applyChoice(provider, mode, address)
                    refresh()
                }.show()
        }
    }

    private fun applyChoice(provider: Provider, mode: SourceMode, address: String?) {
        val old = SourcePolicy(prefs)
        val changes = prefs.raw.edit().putString("source_mode_${provider.id}", mode.name)
        if (provider.endpoint != Endpoint.Managed && (mode != SourceMode.DISABLED || old.selected == provider)) {
            val next = address.takeUnless { mode == SourceMode.DISABLED }
            if (old.server != next) {
                // A new recipient never inherits push delivery or the old server's keys.
                if (prefs.feedPush) PushSetup.disable(requireContext())
                changes.putBoolean("feed_push", false).remove("push_device")
                prefs.feedVapid = null
                prefs.pushRegisteredServer = null
                PushSetup.forget(requireContext())
                if (old.selected != null && old.selected != provider) {
                    changes.putString("source_mode_${old.selected.id}", SourceMode.DISABLED.name)
                }
                if (old.selected?.endpoint is Endpoint.Editable) {
                    changes.putString("draft_${old.selected.id}", prefs.feedServer)
                }
            }
            changes.putString("feed_server", next.orEmpty())
        }
        changes.apply()
        SourceReview.refresh(requireContext())
        ListenerService.refresh(requireContext())
    }
}
