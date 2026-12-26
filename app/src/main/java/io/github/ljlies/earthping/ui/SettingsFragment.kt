package io.github.ljlies.earthping.ui

import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.LayoutInflater
import android.widget.LinearLayout
import android.widget.Toast
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import io.github.ljlies.earthping.BuildConfig
import io.github.ljlies.earthping.Prefs
import io.github.ljlies.earthping.R
import io.github.ljlies.earthping.alert.AlertCenter
import io.github.ljlies.earthping.feed.FeedAddress
import io.github.ljlies.earthping.provider.SourcePolicy
import io.github.ljlies.earthping.geo.LatLng
import io.github.ljlies.earthping.service.ListenerService

/** The Settings pane. Values live in the same file as the rest of the app's state ([Prefs]). */
class SettingsFragment : PreferenceFragmentCompat(), SharedPreferences.OnSharedPreferenceChangeListener {
    private lateinit var prefs: Prefs

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        preferenceManager.setStorageDeviceProtected()
        preferenceManager.sharedPreferencesName = Prefs.FILE
        setPreferencesFromResource(R.xml.settings, rootKey)
        prefs = Prefs(requireContext())
        AlertCenter.init(requireContext())

        click("sources") { startActivity(Intent(requireContext(), SourcesActivity::class.java)) }
        click("test_alarm") { startActivity(Intent(requireContext(), TestActivity::class.java).putExtra(TestActivity.EXTRA_SECTION, "tone")) }
        click("test_speech") { startActivity(Intent(requireContext(), TestActivity::class.java).putExtra(TestActivity.EXTRA_SECTION, "speech")) }
        findPreference<androidx.preference.ListPreference>("siren_min_mmi")?.summaryProvider =
            Preference.SummaryProvider<androidx.preference.ListPreference> { p -> "${p.entry}\n${getString(R.string.siren_threshold_note)}" }
        findPreference<androidx.preference.SwitchPreferenceCompat>("feed_push")?.setOnPreferenceChangeListener { pref, value ->
            val server = SourcePolicy(prefs).pushServer ?: return@setOnPreferenceChangeListener false
            val message = if (value == true) getString(R.string.source_push_consent, FeedAddress.label(server))
                else getString(R.string.source_push_stop)
            MaterialAlertDialogBuilder(requireContext()).setTitle(R.string.prefer_push)
                .setMessage(message).setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok) { _, _ ->
                    if (server != SourcePolicy(prefs).pushServer) return@setPositiveButton
                    val toggle = pref as androidx.preference.SwitchPreferenceCompat
                    if (value == true) {
                        io.github.ljlies.earthping.push.PushSetup.enable(requireActivity()) { ok ->
                            if (ok && server == SourcePolicy(prefs).pushServer) toggle.isChecked = true
                        }
                    } else {
                        io.github.ljlies.earthping.push.PushSetup.disable(requireContext())
                        toggle.isChecked = false
                    }
                }.show()
            false
        }
        findPreference<androidx.preference.ListPreference>("feed_confidence")?.summaryProvider =
            Preference.SummaryProvider<androidx.preference.ListPreference> { p -> "${p.entry}\n${getString(R.string.feed_confidence_note)}" }
        click("tts_settings") {
            open(Intent("com.android.settings.TTS_SETTINGS"))
        }
        click("app_language") { chooseAppLanguage() }
        click("permissions") {
            startActivity(Intent(requireContext(), OnboardingActivity::class.java).putExtra(OnboardingActivity.EXTRA_REVIEW, true))
        }
        click("diagnostics") { startActivity(Intent(requireContext(), LogActivity::class.java)) }
        click("source") { open(Intent(Intent.ACTION_VIEW, Uri.parse(getString(R.string.source_url)))) }
        // A TV has no silent mode or Do Not Disturb to override.
        if (Tv.isTv(requireContext())) findPreference<Preference>("override_silence")?.isVisible = false
        findPreference<Preference>("about")?.summary = getString(R.string.about_summary, BuildConfig.VERSION_NAME)
        updateSummaries()
    }

    override fun onViewCreated(view: android.view.View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        setDivider(null) // Material 3 separates groups with space and headings
    }

    /** The choices in a Material dialog; androidx.preference still shows the previous kind. */
    override fun onDisplayPreferenceDialog(preference: Preference) {
        if (preference !is androidx.preference.ListPreference) return super.onDisplayPreferenceDialog(preference)
        MaterialAlertDialogBuilder(requireContext()).setTitle(preference.title)
            .setSingleChoiceItems(preference.entries, preference.findIndexOfValue(preference.value)) { dialog, i ->
                val value = preference.entryValues[i].toString()
                if (preference.callChangeListener(value)) preference.value = value
                dialog.dismiss()
            }
            .setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun click(key: String, action: () -> Unit) {
        findPreference<Preference>(key)?.setOnPreferenceClickListener { action(); true }
    }

    private fun open(intent: Intent) {
        try { startActivity(intent) } catch (e: Exception) {
            Toast.makeText(requireContext(), R.string.cannot_open, Toast.LENGTH_SHORT).show()
        }
    }

    override fun onResume() {
        super.onResume()
        prefs.raw.registerOnSharedPreferenceChangeListener(this)
        updateSummaries()
        // Back from the system's text-to-speech settings: use the engine chosen there.
        AlertCenter.speaker.refreshEngine()
    }

    override fun onPause() {
        prefs.raw.unregisterOnSharedPreferenceChangeListener(this)
        super.onPause()
    }

    override fun onSharedPreferenceChanged(sp: SharedPreferences, key: String?) {
        updateSummaries()
        if (key in setOf("tts", "heartbeat_min", "manual_loc", "manual_lat", "manual_lon", "feed_server", "feed_push", "feed_world")) {
            ListenerService.refresh(requireContext())
        }
    }

    private fun currentAppLocaleName(): String {
        val locales = AppCompatDelegate.getApplicationLocales()
        if (locales.isEmpty) return getString(R.string.language_system)
        return locales[0]!!.let { it.getDisplayLanguage(it).replaceFirstChar { c -> c.titlecase(it) } }
    }

    private fun updateSummaries() {
        if (!::prefs.isInitialized) return
        findPreference<Preference>("app_language")?.summary = currentAppLocaleName()
        val policy = SourcePolicy(prefs)
        findPreference<Preference>("sources")?.summary = if (policy.pending.isNotEmpty())
            getString(R.string.review_sources) else listOfNotNull(
                io.github.ljlies.earthping.provider.GoogleProvider.displayName.takeIf { policy.googleEnabled },
                *policy.activeFeeds.keys.map { it.displayName }.toTypedArray()
            ).joinToString(" · ").ifBlank { getString(R.string.source_no_active) }
        findPreference<androidx.preference.SwitchPreferenceCompat>("feed_push")?.apply {
            isEnabled = policy.pushServer != null
            if (isChecked != prefs.feedPush) isChecked = prefs.feedPush
        }
        val missing = Perms.missing(requireContext())
        findPreference<Preference>("permissions")?.summary =
            if (missing.isEmpty()) getString(R.string.permissions_all_granted)
            else getString(R.string.permissions_missing_count, missing.size)
    }

    /**
     * Android 13+: the system's per-app language page. Older versions, and devices without that
     * page (Android TV): an in-app choice.
     */
    private fun chooseAppLanguage() {
        if (Build.VERSION.SDK_INT >= 33) {
            try {
                startActivity(Intent(Settings.ACTION_APP_LOCALE_SETTINGS, Uri.parse("package:${requireContext().packageName}")))
                return
            } catch (_: android.content.ActivityNotFoundException) {}
        }
        val tags = arrayOf("", "en", "it", "es", "tr", "el", "id", "zh-TW")
        val labels = arrayOf(getString(R.string.language_system), "English", "Italiano", "Español", "Türkçe", "Ελληνικά", "Bahasa Indonesia", "繁體中文")
        val current = AppCompatDelegate.getApplicationLocales().toLanguageTags().let { t ->
            tags.firstOrNull { it.isNotEmpty() && it.equals(t, ignoreCase = true) } ?: t.substringBefore('-')
        }
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.app_language)
            .setSingleChoiceItems(labels, tags.indexOf(current).coerceAtLeast(0)) { d, which ->
                AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(tags[which]))
                d.dismiss()
            }
            .show()
    }
}
