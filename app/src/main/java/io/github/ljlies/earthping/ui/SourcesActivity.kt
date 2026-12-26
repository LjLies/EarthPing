package io.github.ljlies.earthping.ui

import android.content.Context
import android.content.SharedPreferences
import android.os.Bundle
import android.view.View
import androidx.preference.PreferenceViewHolder
import android.text.InputType
import android.widget.EditText
import androidx.appcompat.app.AppCompatActivity
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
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
import io.github.ljlies.earthping.provider.Transport
import io.github.ljlies.earthping.push.PushSetup
import io.github.ljlies.earthping.service.ListenerService
import io.github.ljlies.earthping.service.ServiceStatus
import io.github.ljlies.earthping.service.SourceReview

class SourcesActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setTitle(R.string.sources)
        supportActionBar?.setDisplayHomeAsUpEnabled(!Tv.isTv(this))
        if (savedInstanceState == null) supportFragmentManager.beginTransaction()
            .replace(android.R.id.content, SourcesFragment()).commit()
    }

    override fun onSupportNavigateUp(): Boolean { finish(); return true }
}

private class SourceRow(context: Context) : Preference(context) {
    var offline = false
        set(value) {
            if (field == value) return
            field = value
            notifyChanged()
        }

    override fun onBindViewHolder(holder: PreferenceViewHolder) {
        super.onBindViewHolder(holder)
        holder.findViewById(R.id.source_offline)?.visibility = if (offline) View.VISIBLE else View.INVISIBLE
    }
}

class SourcesFragment : PreferenceFragmentCompat() {
    private val prefs by lazy { Prefs(requireContext()) }
    private val choices by lazy { resources.getStringArray(R.array.source_modes) }

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        preferenceScreen = preferenceManager.createPreferenceScreen(requireContext())
        fun group(heading: Int?) = PreferenceCategory(requireContext()).apply {
            heading?.let { setTitle(it) }
            preferenceScreen.addPreference(this)
        }
        val (warnings, reports) = Providers.byId.values.partition { Product.EARLY_WARNING in it.products }
        for ((heading, providers) in listOf(R.string.source_warning to warnings, R.string.source_catalogue to reports)) {
            val group = group(heading)
            for (provider in providers) group.addPreference(SourceRow(requireContext()).apply {
                key = provider.id
                title = provider.displayName
                setIcon(if (Product.EARLY_WARNING in provider.products) R.drawable.ic_early_warning else R.drawable.ic_pref_log)
                widgetLayoutResource = R.layout.source_connection
                setOnPreferenceClickListener { edit(provider); true }
            })
        }
        group(null).addPreference(Preference(requireContext()).apply {
            key = "reset_sources"
            isPersistent = false
            title = getString(R.string.source_reset)
            summary = getString(R.string.source_reset_summary)
            setIcon(R.drawable.ic_restart)
            setOnPreferenceClickListener { confirmReset(); true }
        })
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        setDivider(null)
    }

    private val statusChanged: () -> Unit = {
        view?.post { if (isResumed) refresh() }
    }

    private val registrationChanged = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == "push_until" || key == "push_server" || key == "feed_push") statusChanged()
    }
    private val expiry = Runnable { if (isResumed) refresh() }

    override fun onPause() {
        view?.removeCallbacks(expiry)
        prefs.raw.unregisterOnSharedPreferenceChangeListener(registrationChanged)
        ServiceStatus.removeListener(statusChanged)
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        ServiceStatus.addListener(statusChanged)
        prefs.raw.registerOnSharedPreferenceChangeListener(registrationChanged)
        refresh()
    }

    private fun refresh() {
        val policy = SourcePolicy(prefs)
        val pending = policy.pending
        view?.removeCallbacks(expiry)
        val recipient = policy.pushServer
        if (recipient != null && prefs.hasPushRegistration(recipient)) {
            view?.postDelayed(expiry, (prefs.pushRegisteredUntil - System.currentTimeMillis()).coerceAtLeast(1L))
        }
        for (provider in Providers.byId.values) {
            val server = policy.approved[provider]
            val current = server != null
            val status = server?.let { FeedConnection.statusFor(it) }
            val mode = policy.mode(provider)
            val managed = provider.endpoint == Endpoint.Managed
            val push = when {
                recipient == null || server != recipient -> null
                !prefs.feedPush -> R.string.source_push_off
                prefs.hasPushRegistration(recipient) -> R.string.source_push_registered
                else -> R.string.source_push_unregistered
            }
            val state = when {
                mode == SourceMode.DISABLED -> null
                provider in pending -> when (policy.reasonFor(provider)) {
                    Reason.WORLD -> R.string.source_world
                    Reason.REGION -> R.string.source_region
                    else -> R.string.source_area
                }
                provider.endpoint is Endpoint.Editable && !current -> R.string.source_needs_server
                !managed && !current -> R.string.source_unapproved
                !managed && provider !in policy.activeFeeds -> R.string.source_standby
                !prefs.serviceEnabled -> R.string.state_disabled
                managed && ServiceStatus.state == ServiceStatus.State.CONNECTED -> R.string.source_connected
                managed && ServiceStatus.state == ServiceStatus.State.CONNECTING -> R.string.state_connecting
                status == FeedConnection.SLEEPING && push == R.string.source_push_registered -> R.string.source_stream_idle
                status == FeedConnection.SLEEPING -> R.string.feed_not_connected
                status != null -> R.string.source_stream_live
                server != null && FeedConnection.connecting(server) -> R.string.state_connecting
                push == R.string.source_push_registered -> R.string.source_stream_offline
                else -> R.string.feed_not_connected
            }
            findPreference<SourceRow>(provider.id)?.apply {
                offline = state == R.string.feed_not_connected
                summary = listOfNotNull(
                    listOfNotNull(choices[mode.ordinal], state?.let(::getString)).joinToString(" · "),
                    // Only where the user chose the address
                    server?.takeIf { provider.endpoint is Endpoint.Editable }?.let(FeedAddress::label),
                    push?.let(::getString)
                ).joinToString("\n")
            }
        }
    }

    private fun edit(provider: Provider) {
        val policy = SourcePolicy(prefs)
        val endpoint = provider.endpoint
        val input = if (endpoint is Endpoint.Editable) EditText(requireContext()).apply {
            hint = endpoint.suggested ?: getString(R.string.feed_server)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setSingleLine()
            val saved = policy.approved[provider] ?: prefs.raw.getString("draft_${provider.id}", null)
            setText(saved?.let { FeedAddress.forEditing(endpoint, it) })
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
            val sameRecipient = when (endpoint) {
                Endpoint.Managed -> prefs.disclaimerShown
                else -> address != null && old.approved[provider] == address
            }
            if (mode != SourceMode.DISABLED && old.mode(provider) != SourceMode.DISABLED && sameRecipient) {
                if (old.mode(provider) != mode) applyChoice(provider, mode, address)
                refresh()
                return@setOnClickListener
            }
            val message = when {
                mode == SourceMode.DISABLED -> getString(R.string.source_disable, provider.displayName)
                endpoint == Endpoint.Managed -> getString(R.string.disclaimer_full)
                else -> buildList {
                    provider.about?.let { add(getString(it)) }
                    add(getString(R.string.source_disclosure, FeedAddress.label(address!!)))
                    add(getString(if (Transport.UNIFIED_PUSH in provider.delivery)
                        R.string.source_push_disclosure else R.string.source_local_only))
                    if (Product.EARLY_WARNING !in provider.products) add(getString(R.string.source_reports))
                    if (address.startsWith("ws://", true)) add(getString(R.string.source_insecure))
                    if (old.pushServer != null && old.approved[provider] == old.pushServer &&
                        address != old.pushServer && prefs.feedPush) add(getString(R.string.source_change_push))
                }.joinToString("\n\n")
            }
            MaterialAlertDialogBuilder(requireContext()).setTitle(provider.displayName)
                .setMessage(message).setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(if (mode == SourceMode.DISABLED) R.string.source_turn_off else R.string.source_connect) { _, _ ->
                    if (old.approved[provider] == SourcePolicy(prefs).approved[provider]) applyChoice(provider, mode, address)
                    refresh()
                }.show()
        }
    }

    private fun stopPush() {
        if (prefs.feedPush) PushSetup.disable(requireContext())
        prefs.raw.edit().putBoolean("feed_push", false).remove("push_device").apply()
        prefs.feedVapid = null
        prefs.pushRegisteredServer = null
        PushSetup.forget(requireContext())
    }

    private fun confirmReset() {
        MaterialAlertDialogBuilder(requireContext()).setTitle(R.string.source_reset)
            .setMessage(R.string.source_reset_confirm).setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.source_reset) { _, _ ->
                val old = SourcePolicy(prefs)
                if (old.pushServer != null || prefs.feedPush) stopPush()
                old.reset()
                SourceReview.forget(requireContext())
                SourceReview.refresh(requireContext())
                ListenerService.refresh(requireContext())
                refresh()
            }.show()
    }

    private fun applyChoice(provider: Provider, mode: SourceMode, address: String?) {
        val old = SourcePolicy(prefs)
        val recipient = old.pushServer
        if (recipient != null && old.approved[provider] == recipient &&
            (mode == SourceMode.DISABLED || address != recipient)) stopPush()
        old.save(provider, mode, address)
        SourceReview.refresh(requireContext())
        ListenerService.refresh(requireContext())
    }
}
