package io.github.ljlies.earthping.ui

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.Bundle
import android.view.View
import androidx.preference.PreferenceViewHolder
import android.text.InputType
import android.widget.EditText
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceFragmentCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import io.github.ljlies.earthping.Prefs
import io.github.ljlies.earthping.R
import io.github.ljlies.earthping.feed.FeedAddress
import io.github.ljlies.earthping.feed.FeedConnection
import io.github.ljlies.earthping.provider.EarthFeedProvider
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

    companion object {
        internal const val EXTRA_GUIDE = "guide"

        /** Opens the list and goes through the recommended sources, one consent text at a time. */
        fun guide(context: Context): Intent =
            Intent(context, SourcesActivity::class.java).putExtra(EXTRA_GUIDE, true)
    }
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

    private lateinit var recommended: PreferenceCategory
    private val homes = mutableMapOf<Provider, PreferenceCategory>()

    /** The sources still to go through, or null when not guiding. */
    private var guide: List<String>? = null
    private var guideSize = 0
    private var consent: AlertDialog? = null

    /** The server whose push is being offered, kept so that the question survives rotation. */
    private var pushOffer: String? = null

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        if (savedInstanceState != null) {
            guide = savedInstanceState.getStringArrayList(GUIDE)
            guideSize = savedInstanceState.getInt(GUIDE_SIZE)
            pushOffer = savedInstanceState.getString(PUSH_OFFER)
        } else if (requireActivity().intent.getBooleanExtra(SourcesActivity.EXTRA_GUIDE, false)) {
            guide = SourcePolicy(prefs).pending.map { it.id }.also { guideSize = it.size }
        }
        preferenceScreen = preferenceManager.createPreferenceScreen(requireContext())
        fun group(heading: Int?) = PreferenceCategory(requireContext()).apply {
            heading?.let { setTitle(it) }
            preferenceScreen.addPreference(this)
        }
        recommended = group(R.string.source_recommended).apply { isVisible = false }
        val (warnings, reports) = Providers.byId.values.partition { Product.EARLY_WARNING in it.products }
        for ((heading, providers) in listOf(R.string.source_warning to warnings, R.string.source_catalogue to reports)) {
            val group = group(heading)
            for ((index, provider) in providers.withIndex()) group.addPreference(SourceRow(requireContext()).apply {
                homes[provider] = group
                key = provider.id
                order = index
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

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        guide?.let { outState.putStringArrayList(GUIDE, ArrayList(it)) }
        outState.putInt(GUIDE_SIZE, guideSize)
        outState.putString(PUSH_OFFER, pushOffer)
    }

    override fun onDestroyView() {
        consent?.dismiss()
        super.onDestroyView()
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
        if (consent?.isShowing != true && !offerPush()) guideOn()
    }

    /** Asks about the next recommended source. The list behind shows what was chosen so far. */
    private fun guideOn() {
        val pending = SourcePolicy(prefs).pending.associateBy { it.id }
        val left = guide?.filter { it in pending }?.ifEmpty { null }
        guide = left
        val provider = pending[left?.first() ?: return]!!
        val address = (provider.endpoint as? Endpoint.Fixed)?.url ?: return
        confirm(provider, SourceMode.AUTOMATIC, address, step = guideSize - left.size + 1)
    }

    private fun guideNext() {
        guide = guide?.drop(1)
        guideOn()
    }

    /** What a recommended source gives, and for which place. */
    private fun benefit(policy: SourcePolicy, provider: Provider): String {
        val warning = Product.EARLY_WARNING in provider.products
        return when (policy.reasonFor(provider)) {
            Reason.WORLD -> getString(R.string.source_world)
            Reason.HERE -> getString(if (warning) R.string.source_warns_here else R.string.source_reports_here)
            Reason.WATCHED -> getString(if (warning) R.string.source_warns_watched else R.string.source_reports_watched,
                policy.watchedFor(provider)?.place?.name.orEmpty())
            else -> getString(R.string.source_area)
        }
    }

    /** Recommended sources go to the top, each with a button, until they are accepted or refused. */
    private fun place(row: SourceRow, provider: Provider, rank: Int) {
        val group = if (rank >= 0) recommended else homes.getValue(provider)
        if (row.parent !== group) {
            row.parent?.removePreference(row)
            row.widgetLayoutResource = if (rank >= 0) R.layout.source_connect else R.layout.source_connection
            row.order = if (rank >= 0) rank else homes.keys.filter { homes[it] === group }.indexOf(provider)
            group.addPreference(row)
        } else if (rank >= 0) row.order = rank
    }

    private fun refresh() {
        val policy = SourcePolicy(prefs)
        val pending = policy.pending
        view?.removeCallbacks(expiry)
        val recipient = policy.pushServer
        if (recipient != null && prefs.hasPushRegistration(recipient)) {
            view?.postDelayed(expiry, (prefs.pushRegisteredUntil - System.currentTimeMillis()).coerceAtLeast(1L))
        }
        if (pending.isNotEmpty()) recommended.isVisible = true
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
                place(this, provider, pending.indexOf(provider))
                offline = state == R.string.feed_not_connected
                // Automatic is only the default until the source is accepted: don't make it look enabled.
                summary = if (provider in pending) benefit(policy, provider) else listOfNotNull(
                    listOfNotNull(choices[mode.ordinal].takeUnless { state == R.string.source_unapproved },
                        state?.let(::getString)).joinToString(" · "),
                    // Only where the user chose the address
                    server?.takeIf { provider.endpoint is Endpoint.Editable }?.let(FeedAddress::label),
                    push?.let(::getString)
                ).joinToString("\n")
            }
        }
        if (pending.isEmpty()) recommended.isVisible = false
    }

    private fun edit(provider: Provider) {
        val policy = SourcePolicy(prefs)
        val endpoint = provider.endpoint
        // Nothing to choose before it is accepted, so ask that directly.
        if (endpoint is Endpoint.Fixed && provider !in policy.approved) {
            confirm(provider, SourceMode.AUTOMATIC, endpoint.url)
            return
        }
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
                (address == null || FeedAddress.fixedProvider(address) != null)) {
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
            confirm(provider, mode, address)
        }
    }

    /** Shows what [mode] means for [provider] and applies it once accepted. */
    private fun confirm(provider: Provider, mode: SourceMode, address: String?, step: Int? = null) {
        val old = SourcePolicy(prefs)
        val suggested = mode != SourceMode.DISABLED && provider in old.pending
        val message = when {
            mode == SourceMode.DISABLED -> getString(R.string.source_disable, provider.displayName)
            provider.endpoint == Endpoint.Managed -> getString(R.string.disclaimer_full)
            else -> buildList {
                if (suggested) add(getString(R.string.source_recommendation, benefit(old, provider)))
                provider.about?.let { add(getString(it)) }
                add(getString(R.string.source_disclosure, FeedAddress.label(address!!)))
                if (mode == SourceMode.AUTOMATIC) add(getString(
                    if (old.regional(provider)) R.string.source_automatic_region else R.string.source_automatic_other))
                add(getString(if (Transport.UNIFIED_PUSH in provider.delivery)
                    R.string.source_push_disclosure else R.string.source_local_only))
                if (Product.EARLY_WARNING !in provider.products) add(getString(R.string.source_reports))
                if (address.startsWith("ws://", true)) add(getString(R.string.source_insecure))
                if (old.pushServer != null && old.approved[provider] == old.pushServer &&
                    address != old.pushServer && prefs.feedPush) add(getString(R.string.source_change_push))
                else if (provider == EarthFeedProvider && old.pushServer != null && address != old.pushServer && prefs.feedPush)
                    add(getString(R.string.source_push_replaces, FeedAddress.label(old.pushServer!!)))
            }.joinToString("\n\n")
        }
        fun answer(choice: SourceMode?) {
            if (choice != null && old.approved[provider] == SourcePolicy(prefs).approved[provider]) {
                applyChoice(provider, choice, address.takeUnless { choice == SourceMode.DISABLED })
                if (choice != SourceMode.DISABLED && Transport.UNIFIED_PUSH in provider.delivery) pushOffer = address
            }
            refresh()
            if (!offerPush() && step != null) guideNext()
        }
        consent = MaterialAlertDialogBuilder(requireContext())
            .setTitle(if (step != null && guideSize > 1)
                getString(R.string.source_step, provider.displayName, step, guideSize) else provider.displayName)
            .setMessage(message)
            .setNegativeButton(if (suggested) getString(R.string.source_later) else getString(android.R.string.cancel)) { _, _ -> answer(null) }
            .setPositiveButton(if (mode == SourceMode.DISABLED) R.string.source_turn_off else R.string.source_connect) { _, _ -> answer(mode) }
            .apply { if (suggested) setNeutralButton(R.string.source_refuse) { _, _ -> answer(SourceMode.DISABLED) } }
            // Back leaves the rest for later too
            .setOnCancelListener { guide = null }
            .show()
    }

    /**
     * A source that can push saves battery that way, so ask right after it is accepted instead of
     * leaving the user to find the setting. Only if it is the one that would push, and something
     * can receive it. Returns whether it asked.
     */
    private fun offerPush(): Boolean {
        val server = pushOffer ?: return false
        if (prefs.feedPush || SourcePolicy(prefs).pushServer != server || !PushSetup.available(requireContext())) {
            pushOffer = null
            return false
        }
        fun answered() {
            pushOffer = null
            guideOn()
        }
        consent = MaterialAlertDialogBuilder(requireContext()).setTitle(R.string.prefer_push)
            .setMessage(getString(R.string.source_push_consent, FeedAddress.label(server)))
            .setNegativeButton(R.string.source_later) { _, _ -> answered() }
            .setPositiveButton(android.R.string.ok) { _, _ ->
                // The answer can come after this screen is gone, from the distributor's own.
                val context = requireContext().applicationContext
                val prefs = prefs
                PushSetup.enable(requireActivity()) { ok ->
                    if (ok && server == SourcePolicy(prefs).pushServer) {
                        prefs.raw.edit().putBoolean("feed_push", true).apply()
                        ListenerService.refresh(context)
                    }
                }
                answered()
            }
            .setOnCancelListener { pushOffer = null; guide = null }
            .show()
        return true
    }

    private fun stopPush(server: String?) {
        if (prefs.feedPush) PushSetup.disable(requireContext(), server)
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
                if (old.pushServer != null || prefs.feedPush) stopPush(old.pushServer)
                old.reset()
                SourceReview.forget(requireContext())
                SourceReview.refresh(requireContext())
                ListenerService.refresh(requireContext())
                refresh()
                listView.scrollToPosition(0) // where the recommended ones are
            }.show()
    }

    private fun applyChoice(provider: Provider, mode: SourceMode, address: String?) {
        val old = SourcePolicy(prefs)
        val recipient = old.pushServer
        old.save(provider, mode, address)
        // Push was allowed for that server only, not for one that takes its place.
        if (recipient != null && SourcePolicy(prefs).pushServer != recipient) stopPush(recipient)
        SourceReview.refresh(requireContext())
        ListenerService.refresh(requireContext())
    }

    private companion object {
        const val GUIDE = "guide"
        const val GUIDE_SIZE = "guide_size"
        const val PUSH_OFFER = "push_offer"
    }
}
