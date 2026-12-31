package io.github.ljlies.earthping.alert

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.icu.text.MeasureFormat
import android.icu.util.Measure
import android.icu.util.MeasureUnit
import android.icu.util.ULocale
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import io.github.ljlies.earthping.EventLog
import io.github.ljlies.earthping.Place
import io.github.ljlies.earthping.Places
import io.github.ljlies.earthping.Prefs
import io.github.ljlies.earthping.R
import io.github.ljlies.earthping.Subscription
import io.github.ljlies.earthping.gcm.DataMessage
import io.github.ljlies.earthping.geo.Geo
import io.github.ljlies.earthping.geo.LatLng
import io.github.ljlies.earthping.geo.S2
import io.github.ljlies.earthping.provider.Product
import io.github.ljlies.earthping.ui.AlertActivity
import io.github.ljlies.earthping.ui.AppVisibility
import io.github.ljlies.earthping.ui.MainActivity
import io.github.ljlies.earthping.ui.Tv
import java.security.MessageDigest
import java.util.Locale
import kotlin.random.Random

/** An earthquake alert for the user's own location, as shown on screen and spoken. */
class LocalQuake(
    @Volatile var alert: Alert,
    val user: LatLng,
    val isTest: Boolean,
    val receivedAtMs: Long,
    private val clockOffsetMs: Long,
    /** The first alert's id: revisions may come with other ids. */
    val eventId: String = alert.id,
) {
    @Volatile var loud = false
    @Volatile var dismissed = false
    /** Sound to use; tests may be quiet. */
    var sound = 0
    /** Playing the full-volume siren because the expected shaking is strong. */
    @Volatile var siren = false
    /** Incremented on every revision received (the UI redraws on change). */
    @Volatile var revision = 0
    @Volatile var updatedAtMs = 0L
    /** The "earthquake nearby" chime was handled (it sounds once per quake). */
    @Volatile var noticeChimed = false
    /** The "earthquake nearby" notification's map, for [pictureRevision]. */
    @Volatile var picture: android.graphics.Bitmap? = null
    @Volatile var pictureRevision = -1
    @Volatile var pictureRendering = false
    /** Ids of the other alerts merged into this warning (earlier ones, other sources', merged feed events). */
    val otherIds: MutableSet<String> = java.util.Collections.synchronizedSet(HashSet())
    /** The source withdrew the warning (a feed's cancel): silent, and shown as withdrawn. */
    @Volatile var withdrawn = false
    /**
     * The latest of each feed event merged into this warning. A feed may detect one quake twice
     * (ShakePing's duplicate detections): the first event leads, and the others are kept here
     * to take over if it is withdrawn, instead of each revising the warning in turn.
     */
    val feedEvents: MutableMap<String, Alert> = java.util.concurrent.ConcurrentHashMap()
    /** The leading feed event was merged away by its server: the next one to arrive leads. */
    @Volatile var leaderGone = false

    val quake get() = alert.quake
    val epicenter get() = quake?.epicenter ?: alert.center()
    val magnitude get() = quake?.magnitude
    val distanceKm get() = epicenter?.let { Geo.distanceKm(user, it) }
    val hypoKm get() = distanceKm?.let { Geo.hypocentralKm(it, quake?.depthKm) }
    val originMs get() = quake?.originMs

    /** S-wave speed: the one in the alert when present, otherwise a crustal average. */
    val sSpeedKms get() = quake?.waveSpeedMps?.takeIf { it in 2000..6000 }?.div(1000.0) ?: Geo.S_WAVE_KMS
    val pSpeedKms get() = sSpeedKms * (Geo.P_WAVE_KMS / Geo.S_WAVE_KMS)

    val sArrivalMs: Long? get() { val o = originMs ?: return null; val h = hypoKm ?: return null; return o + (h / sSpeedKms * 1000).toLong() }
    val pArrivalMs: Long? get() { val o = originMs ?: return null; val h = hypoKm ?: return null; return o + (h / pSpeedKms * 1000).toLong() }

    val estimatedMmi: Double? get() { val m = magnitude ?: return null; val d = distanceKm ?: return null; return Geo.shakingMmi(m, d, quake?.depthKm) }

    /** Highest-intensity contour the user is inside (5 = MMI5+, 4, 3), or null. */
    val contourMmi: Int? get() = alert.contours.filter { c ->
        c.rings.any { Geo.inside(user, it) } || c.circles.any { Geo.distanceKm(user, it.center) * 1000 <= it.radiusM }
    }.maxOfOrNull { it.mmi }

    val effectiveMmi: Double? get() = listOfNotNull(estimatedMmi, contourMmi?.toDouble()).maxOrNull()

    fun now() = System.currentTimeMillis() + clockOffsetMs
    /** Corrected S-wave arrival expressed in this device's clock. */
    val sArrivalLocalMs: Long? get() = sArrivalMs?.minus(clockOffsetMs)

    /**
     * The shaking has passed, so this can't be a warning any more: Google may deliver an alert
     * hours late, for instance after the phone was offline. An alert that says neither where nor
     * when the quake was counts as current, since a missed warning is worse than a late one.
     */
    val shakingPassed: Boolean get() {
        sArrivalMs?.let { return it < now() - AlertCenter.PASSED_MS }
        return (originMs ?: alert.issuedMs)?.let { it < now() - AlertCenter.PASSED_UNPLACED_MS } ?: false
    }
}

/**
 * Receives decoded push messages, decides what they mean for the user and raises the right
 * level of alarm. Must be [init]ed with a context before use.
 */
object AlertCenter {
    /** Feeds: the least expected shaking that counts as "near" (Google's alert areas start here too). */
    const val FEED_MIN_MMI = 3
    /** The confidence (1 to 3) an earthquake that isn't a warning needs before it is notified. */
    private const val NOTIFY_MIN_CONFIDENCE = 2
    /** An alert is still a warning until this long after the S-wave. */
    const val PASSED_MS = 60_000L
    /** The same since the quake (or the alert) when the S-wave's arrival can't be worked out. */
    const val PASSED_UNPLACED_MS = 5 * 60_000L
    /**
     * An earthquake first reported at this age or later is notified without sound, with its age.
     * Some agencies take half an hour or more to publish a quake for the first time.
     */
    const val OLD_MS = 90 * 60_000L
    /**
     * From this age one first reported for a watched place or worldwide is not shown at all. USGS
     * adds many M4 quakes in remote areas to its catalogue weeks later. Of the M4+ quakes that
     * people reported feeling (Oct-Dec 2026), about 1% first appeared after 4 hours.
     */
    const val HIDE_MS = 4 * 3600_000L
    private const val TEST_UPDATE_MS = 10_000L
    private lateinit var app: Context
    private lateinit var prefs: Prefs
    private val main = Handler(Looper.getMainLooper())
    lateinit var player: AlarmPlayer
        private set
    lateinit var speaker: Speaker
        private set
    private val seenPayloads = LinkedHashSet<String>()
    private val crisisSeen = HashMap<String, String>()

    @Volatile var active: LocalQuake? = null
        private set
    /**
     * Warnings of the last 10 minutes that are not [active]: replaced by a warning for a
     * different quake, or never shown because another warning expected stronger shaking. A
     * feed's revisions and cancels of them update them here quietly, so that two quakes at
     * once don't take the warning from each other on every revision.
     */
    private val others = ArrayList<LocalQuake>()
    private val listeners = java.util.concurrent.CopyOnWriteArrayList<() -> Unit>()
    fun addListener(l: () -> Unit) { listeners += l }
    fun removeListener(l: () -> Unit) { listeners -= l }
    private fun changed() = main.post { listeners.forEach { it() } }

    @Synchronized
    fun init(ctx: Context) {
        // Once per process; tests get a new application each time.
        if (::app.isInitialized && app === ctx.applicationContext) return
        if (::app.isInitialized) speaker.shutdown()
        app = ctx.applicationContext
        active = null
        others.clear()
        feedLatest.clear()
        prefs = Prefs(app)
        player = AlarmPlayer(app).also { it.warmUp() }
        speaker = Speaker(app) { speaking -> player.duck(speaking) }
        speaker.setLocale(speechLocale())
        speaker.warmUp()
        AlertHistory.init(app)
        reported.restore(AlertHistory.list())
    }

    private fun str(id: Int, vararg args: Any) = app.getString(id, *args)
    private fun fmt1(v: Double) = String.format(Locale.getDefault(), "%.1f", v)
    private fun km(v: Double) = if (v < 10) fmt1(v) else Math.round(v).toString()

    // ---- speech, in its own language (independent of the app's)

    /** The language to speak: the one chosen in settings, or the app's current language. */
    fun speechLocale(): Locale {
        val tag = prefs.ttsLanguage
        val l = if (tag.isNotBlank()) Locale.forLanguageTag(tag) else app.resources.configuration.locales[0] ?: Locale.getDefault()
        // Only language and region: regional-preference extensions (-u-…) confuse some engines.
        return Locale.Builder().setLanguage(l.language).setRegion(l.country).build()
    }

    private fun speechContext(): Context {
        val conf = android.content.res.Configuration(app.resources.configuration)
        conf.setLocale(speechLocale())
        return app.createConfigurationContext(conf)
    }

    private class Spoken(val ctx: Context, val locale: Locale) {
        fun s(id: Int, vararg args: Any) = ctx.getString(id, *args)
        fun seconds(n: Int) = ctx.resources.getQuantityString(R.plurals.tts_seconds, n, n)
        fun shaking(mmi: Double) = ctx.resources.getStringArray(R.array.shaking_terms)[(Math.round(mmi).toInt().coerceIn(3, 10)) - 3]
        fun fmt1(v: Double) = String.format(locale, "%.1f", v)
        fun km(v: Double) = if (v < 10) fmt1(v) else Math.round(v).toString()

        /**
         * A countdown step: "25 seconds." for the round markers above ten, then a bare "Ten."
         * (short, so it is not cut off; a sentence, so neural voices don't clip its start).
         */
        fun countdown(n: Int) = if (n > 10) ctx.resources.getQuantityString(R.plurals.tts_seconds_marker, n, n)
            else NumberWords.spell(n, locale).replaceFirstChar { it.titlecase(locale) } + "."
    }

    private fun spoken(): Spoken {
        val l = speechLocale()
        speaker.setLocale(l)
        speaker.rateFactor = prefs.ttsRate
        return Spoken(speechContext(), l)
    }

    /**
     * "Also in silent mode": the notification's own chime is muted in silent and vibrate mode,
     * so play it on the alarm stream instead. Not during Do Not Disturb, and not if the user
     * silenced the channel.
     */
    private fun chimeIfSilenced() {
        if (prefs.noticeSound != "chime_always") return
        val am = app.getSystemService(android.media.AudioManager::class.java)
        val nm = app.getSystemService(NotificationManager::class.java)
        if (am.ringerMode == android.media.AudioManager.RINGER_MODE_NORMAL) return
        if (nm.currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_ALL) return
        if (!Notifications.noticeChannelAudible(app)) return
        EventLog.log("Silent mode: playing the notification chime on the alarm stream")
        playNoticeChime()
    }

    /** Tests page: the chime of the discreet "earthquake nearby" notification, as configured. */
    fun playNoticeChime() {
        try {
            val usage = if (prefs.noticeSound == "chime_always") AlarmPlayer.usageFor(app)
                else android.media.AudioAttributes.USAGE_NOTIFICATION_EVENT
            android.media.MediaPlayer().apply {
                setAudioAttributes(android.media.AudioAttributes.Builder().setUsage(usage)
                    .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                setDataSource(app, android.net.Uri.parse("android.resource://${app.packageName}/${R.raw.notice_chime}"))
                setOnCompletionListener { it.release() }
                prepare()
                start()
            }
        } catch (e: Exception) {
            EventLog.log("Notice chime failed: $e")
        }
    }

    /** "Test speech" in settings: a sample warning in the chosen language. */
    fun speakSample(): Boolean? {
        if (!speaker.available) { speaker.warmUp(); return null }
        val sp = spoken()
        speaker.announce(listOf(sp.s(R.string.tts_test), sp.s(R.string.tts_earthquake),
            sp.s(R.string.tts_shaking, sp.shaking(6.0)), sp.s(R.string.tts_magnitude, sp.fmt1(5.8)),
            sp.s(R.string.tts_distance, sp.km(82.0)), sp.seconds(20)).joinToString(" "))
        return speaker.localeSupported
    }

    // ------------------------------------------------------------------ incoming

    fun onDataMessage(msg: DataMessage) {
        val wl = app.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "earthping:message")
        wl.acquire(60_000)
        try {
            val alerts = when {
                msg.rawData != null -> AlertDecoder.decodeBatch(msg.rawData)
                msg.appString("ea.msg") != null -> listOfNotNull(AlertDecoder.decodeLegacy(msg.appString("ea.msg")!!))
                else -> emptyList()
            }.map { it.toAlert() }
            EventLog.log("Push message from ${msg.from ?: "?"} (${msg.category ?: "?"}, pid=${msg.persistentId}): ${alerts.size} alert(s)")
            if (alerts.isEmpty()) return
            val digest = MessageDigest.getInstance("SHA-256").digest(msg.rawData ?: msg.appString("ea.msg")!!.toByteArray())
            val key = (msg.persistentId ?: "") + "|" + digest.take(12).joinToString("") { "%02x".format(it) }
            synchronized(seenPayloads) {
                if (!seenPayloads.add(key)) { EventLog.log("Duplicate delivery ignored"); return }
                while (seenPayloads.size > 300) seenPayloads.remove(seenPayloads.first())
            }
            val subs = Places.subscriptions(app)
            for (a in alerts) {
                try { handle(a, msg.from, subs, msg.receivedAtMs) } catch (e: Exception) { EventLog.log("Alert handling failed: $e") }
            }
        } finally {
            if (wl.isHeld) wl.release()
        }
    }

    /** Which subscription (own cell or a watched place) an alert was delivered for. */
    fun match(a: Alert, from: String?, subs: List<Subscription>): Subscription? {
        if (subs.isEmpty()) return null
        from?.let { f -> subs.firstOrNull { f.contains(it.topic) }?.let { return it } }
        val ordered = subs.sortedByDescending { it.primary }
        val cells = a.google?.cells.orEmpty()
        ordered.firstOrNull { s -> cells.any { S2.related(it, s.token) } }?.let { return it }
        val rings = a.allRings()
        ordered.firstOrNull { s -> rings.any { Geo.inside(s.place.latLng, it) } }?.let { return it }
        val center = a.center() ?: return ordered.first()
        return subs.minByOrNull { s ->
            val ringDist = rings.minOfOrNull { Geo.minDistanceKm(s.place.latLng, it) }
            ringDist ?: Geo.distanceKm(s.place.latLng, center)
        }
    }

    private fun handle(a: Alert, from: String?, subs: List<Subscription>, receivedAt: Long) {
        val sub = match(a, from, subs)
        val g = a.google
        val label = a.quake?.let { "M${it.magnitude} at ${it.epicenter}" } ?: (a.title ?: a.regionName ?: a.kind.name)
        val how = if (g != null) "${g.type}/${g.mode}" else "${a.kind}/${a.sourceName}"
        EventLog.log("Alert ${a.id} [$how] $label -> ${sub?.let { if (it.primary) "my location" else it.place.name } ?: "unknown"}")
        if (!a.isEarthquake && g != null) {
            // What else came with it: these alerts are rare enough that each one is worth a look.
            val area = listOfNotNull(
                g.areaPolygons.takeIf { it.isNotEmpty() }?.let { p -> "${p.size} polygon(s), ${p.sumOf { it.size }} points" },
                g.cells.takeIf { it.isNotEmpty() }?.let { "${it.size} cell(s)" },
            ).joinToString(", ").ifEmpty { "no area" }
            val details = listOfNotNull(
                area,
                a.center()?.let { String.format(Locale.US, "centre %.3f, %.3f", it.lat, it.lon) },
                a.expiresMs?.let { "until " + java.text.SimpleDateFormat("MM-dd HH:mm", Locale.US).format(java.util.Date(it)) },
                g.eventCode?.let { "event $it" }, g.sourceName?.let { "source $it" }, g.query,
            )
            EventLog.log("  ${details.joinToString(" · ")}")
        }
        if (a.isSourceTest) {
            AlertHistory.add(app, a, sub, note = "Google test alert (not shown)")
            return
        }
        if (a.isEarthquake) {
            if (sub == null || sub.primary) {
                val user = prefs.effectiveLocation()
                if (user != null) { localQuake(a, user, isTest = false, receivedAt); return }
            }
            if (synchronized(this) { reported.find(a) } != null || !hideOld(a)) watchedReport(a, sub)
        } else {
            crisis(a, sub)
        }
    }

    // ------------------------------------------------------------------ local earthquakes

    /**
     * Whether [a] is about the same quake as the warning [q]: the same alert (or one already
     * merged into it), or one within 150 km and 90 s of it. The second test also merges the same
     * quake from two sources (Google and an earthquake feed) into one warning.
     */
    private fun sameQuake(q: LocalQuake, a: Alert): Boolean {
        if (q.alert.id == a.id || a.id in q.otherIds) return true
        // EarthPing's own tests only ever revise themselves, and real alerts never merge into a
        // test. A server's test earthquakes (ShakePing's SendTest) do merge among themselves,
        // like real ones, so that a duplicate detection is tried out too.
        if (q.alert.source == Source.TEST || a.source == Source.TEST) return false
        if (q.isTest != a.isTestEvent) return false
        val e1 = q.epicenter; val e2 = a.quake?.epicenter
        val o1 = q.originMs; val o2 = a.quake?.originMs
        return e1 != null && e2 != null && o1 != null && o2 != null &&
            Geo.distanceKm(e1, e2) < ReportedQuake.SAME_QUAKE_KM && kotlin.math.abs(o1 - o2) < ReportedQuake.SAME_QUAKE_MS
    }

    private fun localQuake(a: Alert, user: LatLng, isTest: Boolean, receivedAt: Long) {
        val current = active
        // A withdrawn warning is not revised: another source confirming the quake starts a new one.
        if (current != null && !current.withdrawn && sameQuake(current, a) && System.currentTimeMillis() - current.receivedAtMs < 10 * 60_000) {
            revise(current, a)
            return
        }
        // A report of it may already be notified: the warning replaces that and keeps its history entry.
        val known = synchronized(this) { reported.find(a) }
        val q = LocalQuake(a, user, isTest, receivedAt, prefs.clockOffsetMs, known?.key ?: a.id)
        if (q.shakingPassed) { pastQuake(q); return }
        q.sound = if (isTest && prefs.testQuiet) Prefs.SOUND_NONE else prefs.alarmSound
        if (current != null && !current.withdrawn) others += current
        others.remove(q)
        active = q
        if (known != null) app.getSystemService(NotificationManager::class.java).cancel(otherNotificationId(known.key))
        AlertHistory.add(app, a, null, note = if (isTest) "Test" else null, local = true, distanceKm = q.distanceKm, event = q.eventId, at = user)
        rememberWarning(q)
        val loud = shouldBeLoud(q)
        EventLog.log("Decision for ${a.id}: estimated intensity ${q.estimatedMmi?.let { String.format(Locale.US, "%.1f", it) } ?: "?"}" +
            ", inside contour ${q.contourMmi ?: "none"}, loud threshold ${prefs.loudMinMmi.takeIf { it > 0 } ?: "any"}" +
            ", siren threshold ${prefs.sirenMinMmi.takeIf { it > 0 } ?: "never"}" +
            (a.confidence?.let { ", confidence $it (loud from ${prefs.feedMinConfidence})" } ?: "") + " → ${if (loud) "LOUD" else "notice"}")
        if (loud) startLoud(q) else postLocalNotification(q)
        changed()
    }

    /**
     * An alert for the user's location that arrived after the shaking: an ordinary notification
     * that opens the alert map. It never becomes [active], so it can't replace a current warning.
     */
    @Synchronized
    private fun pastQuake(q: LocalQuake) {
        val a = q.alert
        EventLog.log("Alert ${a.id} arrived after the shaking: not a warning")
        val known = reported.find(a)
        if (known != null && !shows(known, a)) return
        AlertHistory.add(app, a, null, note = if (q.isTest) "Test" else null, local = true, distanceKm = q.distanceKm, event = known?.key, at = q.user)
        notifyReport(a, known, Notifications.CH_NOTICE, localTitle(q), localText(q), q.effectiveMmi, "my location")
    }

    /** The user was warned about [q]: later reports of it, from any source, are not news. */
    @Synchronized
    private fun rememberWarning(q: LocalQuake) {
        if (q.alert.source == Source.TEST) return
        val known = reported.byId(q.eventId) ?: reported.create(q.alert, q.eventId)
        known.add(q.alert)
        known.told(q.magnitude, q.effectiveMmi, "my location")
        AlertHistory.remember(app, known)
    }

    /**
     * Google revises an alert within seconds (magnitude, epicentre, depth, contours), pushing
     * each revision on the same connection. Update everything shown, say what changed, and
     * escalate if the quake got worse.
     */
    private fun revise(q: LocalQuake, a: Alert) {
        val oldMag = q.magnitude
        val oldDist = q.distanceKm
        val oldMmi = q.effectiveMmi
        val oldS = q.sArrivalLocalMs
        if (a.id != q.alert.id) q.otherIds += q.alert.id
        q.alert = a
        q.revision++
        q.updatedAtMs = System.currentTimeMillis()
        AlertHistory.add(app, a, null, local = true, distanceKm = q.distanceKm, event = q.eventId, at = q.user)
        rememberWarning(q)

        val newMag = q.magnitude
        val newDist = q.distanceKm
        val newMmi = q.effectiveMmi
        val newS = q.sArrivalLocalMs
        val magChanged = oldMag != null && newMag != null && kotlin.math.abs(newMag - oldMag) >= 0.1
        val distChanged = oldDist != null && newDist != null && kotlin.math.abs(newDist - oldDist) >= 5
        val timeChanged = oldS != null && newS != null && kotlin.math.abs(newS - oldS) >= 2000
        val mmiChanged = oldMmi != null && newMmi != null && Geo.roman(oldMmi) != Geo.roman(newMmi)
        val notes = ArrayList<String>()
        if (magChanged) notes += String.format(Locale.US, "M%.1f → M%.1f", oldMag, newMag)
        if (distChanged) notes += "${Math.round(oldDist!!)} → ${Math.round(newDist!!)} km"
        if (mmiChanged) notes += "intensity ${Geo.roman(oldMmi!!)} → ${Geo.roman(newMmi!!)}"
        if (timeChanged) notes += "shaking ${String.format(Locale.US, "%+d", Math.round((newS!! - oldS!!) / 1000.0))} s"
        EventLog.log("Revision ${q.revision} of ${a.id}: ${notes.joinToString(", ").ifEmpty { "no visible change" }}")

        val worse = (newMag != null && oldMag != null && newMag - oldMag >= 0.5 - 1e-6) ||
            (newMmi != null && oldMmi != null && newMmi - oldMmi >= 1.0)
        when {
            q.dismissed && worse -> {
                // The user had silenced it, but it is now clearly stronger: alarm again.
                q.dismissed = false
                q.loud = false
                if (shouldBeLoud(q)) startLoud(q) else postLocalNotification(q)
            }
            q.dismissed -> Unit // stay silent; the screen and history still update
            !q.loud && shouldBeLoud(q) -> startLoud(q)
            else -> {
                val visibleChange = magChanged || distChanged || mmiChanged || timeChanged
                val shakingOver = (q.sArrivalLocalMs ?: q.receivedAtMs) < System.currentTimeMillis() - 30_000
                if (visibleChange && q.loud) {
                    if (shakingOver && !alertScreenVisible) {
                        // Long after the shaking, with the warning closed: a plain notification.
                        postUpdateNotification(q)
                    } else {
                        if (!q.siren && sirenWanted(q)) {
                            // Now expected to be strong: switch to the full-volume siren.
                            q.siren = true
                            player.stop()
                            player.start(Prefs.SOUND_SIREN_MAX, Prefs.TONE_SIREN, overrideSilence = true)
                            scheduleSirenStop(q)
                        } else if (q.sound != Prefs.SOUND_NONE) {
                            player.playUpdateChime()
                        }
                        if (prefs.ttsEnabled && (magChanged || mmiChanged)) {
                            updateSpeech(q, oldMag, mmiChanged, spoken()).takeIf { it.isNotEmpty() }?.let { speaker.announce(it) }
                        }
                    }
                }
                postLocalNotification(q) // updates the existing notification in place, quietly
            }
        }
        // Silenced, and the warning no longer on screen: changes arrive as a heads-up notification.
        if (q.dismissed && !worse && !alertScreenVisible && (magChanged || distChanged || mmiChanged)) postUpdateNotification(q)
        changed()
    }

    /** A revision that arrives when the warning is no longer on screen: an ordinary notification. */
    private fun postUpdateNotification(q: LocalQuake) {
        val nm = app.getSystemService(NotificationManager::class.java)
        val open = PendingIntent.getActivity(app, 13, Intent(app, AlertActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        nm.notify(Notifications.ID_LOCAL_QUAKE + 1, Notification.Builder(app, Notifications.CH_NOTICE)
            .setSmallIcon(R.drawable.ic_stat_quake)
            .setContentTitle(str(R.string.notif_update_title, localTitle(q)))
            .setContentText(localText(q))
            .setStyle(Notification.BigTextStyle().bigText(localText(q)))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build())
        EventLog.log("Update notification posted")
        tvToast(str(R.string.notif_update_title, localTitle(q)), localText(q))
        chimeIfSilenced()
    }

    /**
     * TVs show no notification pop-ups (they only list notifications in a settings panel), so
     * a discreet notice or an update would go unseen: there, also show it as a toast.
     */
    private fun tvToast(title: String, text: String) {
        if (!Tv.isTv(app)) return
        main.post {
            try {
                android.widget.Toast.makeText(app, if (text.isEmpty()) title else "$title\n$text", android.widget.Toast.LENGTH_LONG).show()
            } catch (e: Exception) {
                EventLog.log("TV toast failed: $e")
            }
        }
    }

    /** The full-screen warning reports whether it is on screen (no heads-up should cover it). */
    @Volatile var alertScreenVisible = false
        private set

    fun onAlertScreen(visible: Boolean) {
        alertScreenVisible = visible
        EventLog.log("Alert screen ${if (visible) "shown" else "hidden"}")
        val q = active ?: return
        if (visible && q.loud && !q.dismissed && lastChannel != Notifications.CH_ALERT_SHOWN) {
            // Replace the heads-up with the silent version, so it doesn't cover the screen.
            app.getSystemService(NotificationManager::class.java).cancel(Notifications.ID_LOCAL_QUAKE)
            postLocalNotification(q)
        }
    }

    private var lastChannel: String? = null

    /**
     * No "update" word (the chime says that). A new shaking level comes first: "Now expecting
     * strong shaking, magnitude 7.4."; otherwise just the direction: "Now higher magnitude 6.2."
     * With little time left only a new shaking level is said, without the magnitude, and in the
     * last six seconds nothing (the countdown has priority there).
     */
    private fun updateSpeech(q: LocalQuake, oldMag: Double?, mmi: Boolean, sp: Spoken): String {
        if (q.alert.magnitudeDoubtful) return ""
        val newMag = q.magnitude
        val left = secondsLeft(q) ?: Int.MAX_VALUE
        val hurry = left <= 12
        val shaking = q.effectiveMmi?.let { sp.shaking(it) }
        return when {
            // The last seconds belong to the countdown, which would cut the sentence anyway.
            left in 0..6 -> ""
            mmi && shaking != null && (hurry || newMag == null) -> sp.s(R.string.tts_expecting, shaking)
            mmi && shaking != null -> sp.s(R.string.tts_expecting_mag, shaking, sp.fmt1(newMag!!))
            hurry -> ""
            newMag != null && oldMag != null -> sp.s(if (newMag > oldMag) R.string.tts_mag_higher else R.string.tts_mag_lower, sp.fmt1(newMag))
            else -> ""
        }
    }

    /** Intensity index into the shaking/intensity term arrays (III and below → 0 … X → 7). */
    private fun termIndex(mmi: Double) = (Math.round(mmi).toInt().coerceIn(3, 10)) - 3

    fun intensityTerm(ctx: Context, mmi: Double): String = ctx.resources.getStringArray(R.array.intensity_terms)[termIndex(mmi)]

    /** The full-volume siren is used when the expected shaking reaches the chosen level. */
    private fun sirenWanted(q: LocalQuake): Boolean {
        if (q.isTest && prefs.testQuiet) return false
        val min = prefs.sirenMinMmi
        val mmi = q.effectiveMmi ?: return false
        return min > 0 && Math.round(mmi) >= min
    }

    private fun shouldBeLoud(q: LocalQuake): Boolean {
        // Also for a revision that would escalate a notice once the shaking is over.
        if (q.shakingPassed) return false
        // Feeds that rate their estimates (ShakePing): a quiet notice until the estimate is as
        // good as the user asked for. Google and seismicportal.eu don't rate theirs.
        q.alert.confidence?.let { if (it < prefs.feedMinConfidence) return false }
        val min = prefs.loudMinMmi
        if (min <= 0) return true
        val mmi = q.effectiveMmi ?: return true
        // Compare the same rounded level the user sees on screen ("VI"), not the raw estimate.
        return Math.round(mmi) >= min
    }

    private val SIREN_TOKEN = Any()

    private fun startLoud(q: LocalQuake) {
        q.loud = true
        app.getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "earthping:alert").acquire(3 * 60_000L)
        if (!speaker.available) speaker.warmUp()
        q.siren = sirenWanted(q)
        if (q.siren) EventLog.log("Strong shaking expected: full-volume siren")
        if (q.siren) player.start(Prefs.SOUND_SIREN_MAX, Prefs.TONE_SIREN, overrideSilence = true)
        else player.start(q.sound, prefs.alarmTone, prefs.overrideSilence)
        if (showAlertScreen()) {
            // The screen is on its way: only fall back to the loud notification if it didn't show.
            postLocalNotification(q, screenExpected = true)
            main.postDelayed({ if (!alertScreenVisible && active === q && !q.dismissed) postLocalNotification(q) }, 1500)
        } else {
            postLocalNotification(q)
        }
        if (prefs.ttsEnabled) {
            val sp = spoken()
            speaker.start(announcement(q, sp), { q.sArrivalLocalMs?.takeIf { it > System.currentTimeMillis() - 1000 } }, sp::seconds, sp::countdown)
        }
        scheduleSirenStop(q)
    }

    /** The siren stops a few seconds after the shaking should have arrived (or after 30 s). */
    private fun scheduleSirenStop(q: LocalQuake) {
        main.removeCallbacksAndMessages(SIREN_TOKEN)
        val now = System.currentTimeMillis()
        val stopAt = (q.sArrivalLocalMs?.let { it + 5_000 } ?: (now + 30_000)).coerceAtLeast(now + 8_000)
        main.postAtTime({
            // A revision may have pushed the arrival later: check again.
            val s = q.sArrivalLocalMs
            if (s != null && s + 5_000 > System.currentTimeMillis() + 1_000) scheduleSirenStop(q)
            else if (active === q) player.stop()
        }, SIREN_TOKEN, SystemClock.uptimeMillis() + (stopAt - now))
    }

    /**
     * The first sentence: "Earthquake!", then the expected shaking (what matters most, and quick
     * to grasp), then magnitude and distance. Shorter when there is little time: the distance goes
     * below 15 s, the magnitude below 12 s (8 s when the shaking isn't known), and "Earthquake!"
     * comes even before "This is a test." below 8 s. The seconds left follow separately
     * (Speaker), so they are current.
     */
    private fun announcement(q: LocalQuake, sp: Spoken): String {
        val secs = secondsLeft(q) ?: Int.MAX_VALUE
        val test = if (q.isTest) sp.s(R.string.tts_test) else null
        if (q.alert.magnitudeDoubtful) {
            return listOfNotNull(test.takeIf { secs >= 8 }, sp.s(R.string.tts_earthquake), test.takeIf { secs < 8 },
                (sp.s(R.string.estimate_doubtful) + ".").takeIf { secs >= 8 }).joinToString(" ")
        }
        val shaking = q.effectiveMmi?.let { sp.s(R.string.tts_shaking, sp.shaking(it)) }
        return listOfNotNull(
            if (secs >= 8) test else null,
            sp.s(R.string.tts_earthquake),
            if (secs < 8) test else null,
            shaking,
            q.magnitude?.takeIf { secs >= (if (shaking != null) 12 else 8) }?.let { sp.s(R.string.tts_magnitude, sp.fmt1(it)) },
            q.distanceKm?.takeIf { secs >= 15 }?.let { sp.s(R.string.tts_distance, sp.km(it)) },
        ).joinToString(" ")
    }

    private fun secondsLeft(q: LocalQuake): Int? = q.sArrivalLocalMs?.let { ((it - System.currentTimeMillis()) / 1000).toInt() }

    /** Wakes the screen and opens the warning directly when allowed. Returns whether it tried. */
    private fun showAlertScreen(): Boolean {
        // Turn the screen on right away (deprecated flag, but still honoured), so the alert
        // screen -- which is allowed over the lock screen -- is visible even if the display was off.
        try {
            @Suppress("DEPRECATION")
            app.getSystemService(PowerManager::class.java).newWakeLock(
                PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP or PowerManager.ON_AFTER_RELEASE,
                "earthping:screen").acquire(15_000)
        } catch (e: Exception) {
            EventLog.log("Cannot wake the screen: $e")
        }
        val i = Intent(app, AlertActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        // Direct start works with "display over other apps" or while our UI is visible; the
        // full-screen intent on the notification is the other path (and covers the lock screen).
        // TVs may show no full-screen notification at all, so there it is always tried: if
        // Android blocks it, the loud notification follows anyway (see startLoud).
        val overlay = Settings.canDrawOverlays(app)
        val tv = Tv.isTv(app)
        if (AppVisibility.visible || overlay || tv) {
            try {
                app.startActivity(i)
                if (tv && !overlay && !AppVisibility.visible) EventLog.log("TV: alert screen started without overlay permission; Android may block it")
                return true
            } catch (e: Exception) {
                EventLog.log("Cannot open alert screen: $e")
            }
        } else {
            EventLog.log("Alert screen via full-screen notification (no overlay permission)")
        }
        return false
    }

    /** Title for the notification or screen; [ctx] decides the language (an activity may differ). */
    fun localTitle(q: LocalQuake, ctx: Context = app): String {
        if (q.withdrawn) return ctx.getString(R.string.warning_withdrawn)
        val mag = q.magnitude?.takeIf { !q.alert.magnitudeDoubtful }?.let { " M${fmt1(it)}" } ?: ""
        return (if (q.isTest) ctx.getString(R.string.test_prefix) + " " else "") + ctx.getString(R.string.notif_quake_title, mag)
    }

    fun localText(q: LocalQuake, ctx: Context = app): String {
        // The distance and the intensity would be as wrong as the magnitude and the place.
        if (q.alert.magnitudeDoubtful) return ctx.getString(R.string.estimate_doubtful)
        val parts = ArrayList<String>()
        q.distanceKm?.let { parts += ctx.getString(R.string.km_away, km(it)) }
        q.effectiveMmi?.let { parts += ctx.getString(R.string.est_intensity, Geo.roman(it) + " (" + intensityTerm(ctx, it) + ")") }
        q.alert.title?.let { parts += it }
        return parts.joinToString(" · ")
    }

    private fun postLocalNotification(q: LocalQuake, screenExpected: Boolean = false) {
        val nm = app.getSystemService(NotificationManager::class.java)
        val open = PendingIntent.getActivity(app, 10, Intent(app, AlertActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val stop = PendingIntent.getBroadcast(app, 11, Intent(app, StopReceiver::class.java), PendingIntent.FLAG_IMMUTABLE)
        val channel = when {
            !q.loud -> Notifications.CH_NOTICE
            // The warning is on screen: a silent notification, so no heads-up covers it.
            alertScreenVisible || screenExpected -> Notifications.CH_ALERT_SHOWN
            else -> Notifications.CH_QUAKE
        }
        val b = Notification.Builder(app, channel)
            .setSmallIcon(io.github.ljlies.earthping.R.drawable.ic_stat_quake)
            .setContentTitle(localTitle(q))
            .setContentText(localText(q))
            .setCategory(Notification.CATEGORY_ALARM)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setContentIntent(open)
            .setOnlyAlertOnce(true)
            .setAutoCancel(false)
            .setColor(0xFFD32F2F.toInt())
        val s = q.sArrivalLocalMs
        if (s != null && s > System.currentTimeMillis()) {
            b.setWhen(s).setShowWhen(true).setUsesChronometer(true).setChronometerCountDown(true)
        }
        if (q.loud && channel != Notifications.CH_ALERT_SHOWN) b.setFullScreenIntent(open, true)
        if (!q.loud) noticePicture(q, b)
        if (q.loud) {
            b.addAction(Notification.Action.Builder(null, str(R.string.stop_alarm), stop).build())
            b.setOngoing(true)
        }
        nm.notify(Notifications.ID_LOCAL_QUAKE, b.build())
        if (!q.loud && !q.noticeChimed) { q.noticeChimed = true; tvToast(localTitle(q), localText(q)); chimeIfSilenced() }
        if (channel != lastChannel) EventLog.log("Notification: ${if (q.loud) "loud" else "notice"} on $channel")
        lastChannel = channel
    }

    /**
     * The quiet "earthquake nearby" notification shows a still map (the loud alert has the full
     * screen instead). Drawn in the background on the first post and after each revision; the
     * notification is posted again, silently, once it is ready.
     */
    private fun noticePicture(q: LocalQuake, b: Notification.Builder) {
        q.picture?.let { pic ->
            b.setLargeIcon(pic).setStyle(Notification.BigPictureStyle().bigPicture(pic)
                .bigLargeIcon(null as android.graphics.drawable.Icon?).setSummaryText(localText(q)))
        }
        if (q.pictureRevision == q.revision || q.pictureRendering) return
        q.pictureRendering = true
        val revision = q.revision
        io.github.ljlies.earthping.ui.NoticeMap.render(app, q) { bmp ->
            q.pictureRendering = false
            q.pictureRevision = revision // also on failure: not retried until the next revision
            if (bmp != null) q.picture = bmp
            if (bmp != null && active === q && !q.loud && !q.dismissed) postLocalNotification(q)
        }
    }

    /** User pressed "stop" (in the alert screen or the notification). */
    fun silence() {
        player.stop()
        speaker.stop()
        active?.let {
            it.dismissed = true
            val nm = app.getSystemService(NotificationManager::class.java)
            nm.cancel(Notifications.ID_LOCAL_QUAKE)
        }
        changed()
    }

    // ------------------------------------------------------------------ watched places & crisis alerts

    /** Google's alert for a watched place. */
    @Synchronized
    private fun watchedReport(a: Alert, sub: Subscription?, correction: Boolean? = null) {
        val known = reported.find(a)
        if (sub == null || sub.automaticDecoy) {
            // Only listed.
            if (known == null) AlertHistory.add(app, a, sub, distanceKm = distanceTo(a, sub), note = if (a.isTestEvent) "Test" else null)
            return
        }
        if (known == null || shows(known, a)) watchedQuake(a, known, sub,
            correction = correction ?: (known != null && corrects(known, a)))
    }

    private fun distanceTo(a: Alert, sub: Subscription?) =
        sub?.place?.let { p -> a.quake?.epicenter?.let { Geo.distanceKm(p.latLng, it) } }

    private fun watchedQuake(a: Alert, known: ReportedQuake?, sub: Subscription, areaMmi: Double? = null,
                             correction: Boolean = false) {
        val q = a.quake
        val place = sub.place
        val dist = distanceTo(a, sub)
        AlertHistory.add(app, a, sub, distanceKm = dist, note = if (a.isTestEvent) "Test" else null, event = known?.key, areaMmi = areaMmi)
        val title = testPrefix(a) + str(R.string.notif_watched_quake, place.name, q?.magnitude?.let { "M${fmt1(it)}" } ?: "")
        val text = buildString {
            dist?.let { append(str(R.string.km_from, km(it), place.name)) }
            if (areaMmi != null) {
                append(" · ").append(str(R.string.area_mmi, Geo.roman(areaMmi)))
            } else if (q?.magnitude != null && dist != null) {
                append(" · ").append(str(R.string.est_intensity, Geo.roman(Geo.shakingMmi(q.magnitude, dist, q.depthKm))))
            }
        }
        val mmi = areaMmi ?: if (q?.magnitude != null && dist != null) Geo.shakingMmi(q.magnitude, dist, q.depthKm) else null
        notifyReport(a, known, Notifications.CH_WATCHED, title, text, mmi, place.name, correction)
    }

    /** Public and SOS alerts: only Google sends them. */
    private fun crisis(a: Alert, sub: Subscription?) {
        val fingerprint = "${a.title}|${a.areaText}|${a.expiresMs}"
        val previous = crisisSeen.put(a.id, fingerprint)
        if (previous == fingerprint) return // periodic re-issue
        AlertHistory.add(app, a, sub)
        if (!prefs.crisisAlerts || sub == null) return
        val local = sub.primary
        if (sub.automaticDecoy) return
        val title = (a.title ?: str(R.string.crisis_generic)) + if (!local) " · ${sub.place.name}" else ""
        val until = a.expiresMs?.let {
            str(R.string.history_until, android.text.format.DateUtils.formatDateTime(app, it,
                android.text.format.DateUtils.FORMAT_SHOW_DATE or android.text.format.DateUtils.FORMAT_SHOW_TIME or android.text.format.DateUtils.FORMAT_ABBREV_MONTH))
        }
        // SOS alerts name no issuer, and their source is an internal name ("SOS_ALERT"): say what they are.
        val issuer = a.sender ?: if (a.kind == Alert.Kind.SOS_ALERT) str(R.string.kind_sos_alert) else a.google?.sourceName
        val text = listOfNotNull(listOfNotNull(a.areaText, issuer).joinToString(" · ").ifEmpty { null }, until).joinToString("\n")
        notifyOther(a.id, if (local) Notifications.CH_CRISIS else Notifications.CH_WATCHED_PUBLIC, title, text, silent = previous != null)
    }

    /** The age of an earthquake reported late, or null if it is recent. */
    private fun oldAge(a: Alert): Long? = (a.quake?.originMs ?: a.issuedMs)
        ?.let { System.currentTimeMillis() + prefs.clockOffsetMs - it }?.takeIf { it >= OLD_MS }

    /**
     * Whether to ignore an old earthquake for a watched place or worldwide. SeismicPortal revises
     * earthquakes hours or even weeks later, and such a revision may be the first report that
     * matches: the app was not running, or the place or its rules were changed since. One that was
     * already notified is still revised (the caller checks).
     */
    private fun hideOld(a: Alert): Boolean {
        val age = oldAge(a)?.takeIf { it >= HIDE_MS } ?: return false
        EventLog.log("Alert ${a.id} ignored: first reported ${age / 60_000} min after the earthquake")
        return true
    }

    /** The earthquakes the user was told about, each with every source's reports of it. */
    private val reported = ReportedQuakes()

    /** Adds the report [a] of a [known] quake. Returns whether it is the one to show. */
    private fun shows(known: ReportedQuake, a: Alert): Boolean {
        val isNew = a.id !in known.ids
        val shows = known.add(a)
        if (isNew) EventLog.log("${a.id} M${a.quake?.magnitude} is the earthquake already notified as ${known.key}" + if (shows) ": updated" else "")
        AlertHistory.remember(app, known)
        return shows
    }

    /**
     * Notifies a quake, or updates its notification if it is [known]. It makes a sound the first
     * time, and another one when it turns out clearly stronger or is expected to shake [place]
     * harder ([mmi]), but never when the quake is old. Other updates are silent and don't bring
     * back a notification that was dismissed. [correction]: the quake turned out so much weaker that
     * it no longer matches the user's rules, which is worth one sound too. The age is given if the
     * first report came late, not for a late revision of a timely one.
     */
    private fun notifyReport(a: Alert, known: ReportedQuake?, channel: String, title: String, text: String,
                             mmi: Double? = null, place: String? = null, correction: Boolean = false) {
        val nm = app.getSystemService(NotificationManager::class.java)
        val quake = known ?: reported.create(a)
        val age = oldAge(a)
        // Withdrawn, and now reported again as something the user wants to know about.
        val back = known?.withdrawn == true && known.correctedFrom == null
        known?.withdrawn = false
        val sounds = age == null && (known == null || correction || back ||
            (known.correctedFrom == null && (known.isStronger(a) || known.shakesHarder(mmi, place))))
        val shown = known == null || sounds || nm.activeNotifications.any { it.id == otherNotificationId(quake.key) }
        logRevision(a, quake, isNew = known == null, outcome = when {
            !shown -> "dismissed, so not updated"
            correction && sounds -> "corrected with a sound"
            sounds -> "updated with a sound"
            else -> "updated silently"
        })
        if (shown) {
            // After a warning, its notification may still be there.
            active?.takeIf { it.eventId == quake.key }?.let {
                nm.cancel(Notifications.ID_LOCAL_QUAKE)
                nm.cancel(Notifications.ID_LOCAL_QUAKE + 1)
            }
            if (known == null || (sounds && !correction)) quake.told(a.quake?.magnitude, mmi, place)
            val receivedMs = AlertHistory.list().firstOrNull { it.event == quake.key }?.timeMs ?: System.currentTimeMillis()
            val cameLate = age != null && System.currentTimeMillis() - receivedMs <= age - OLD_MS
            // A blocked channel would drop the update, so then it only goes without the sound.
            val updates = known != null && sounds
            val blocked = updates && Notifications.updatesBlocked(app)
            val was = known?.correctedFrom
            notifyOther(quake.key, if (updates && !blocked) Notifications.CH_UPDATES else channel,
                if (was == null) title else testPrefix(a) + str(R.string.notif_corrected, "M${fmt1(a.quake?.magnitude ?: was)}", "M${fmt1(was)}"),
                withAge(age.takeIf { cameLate }, if (was == null) text else "$title · $text".removeSuffix(" · ")), silent = !sounds || blocked)
        }
        AlertHistory.remember(app, quake)
    }

    /**
     * Nobody reports [quake] any more. Its notification says so instead of vanishing, as the user may
     * have read it, and sounds once unless they already know that it was wrong or it is old.
     */
    private fun showWithdrawn(quake: ReportedQuake) {
        AlertHistory.annotate(app, quake.key, "Withdrawn")
        val e = AlertHistory.list().firstOrNull { it.event == quake.key }
        val old = e == null || System.currentTimeMillis() + prefs.clockOffsetMs - (e.originMs ?: e.timeMs) >= OLD_MS
        val sounds = !old && !quake.withdrawn && quake.correctedFrom == null
        val nm = app.getSystemService(NotificationManager::class.java)
        val shown = sounds || nm.activeNotifications.any { it.id == otherNotificationId(quake.key) }
        EventLog.log("Notification ${quake.key} withdrawn: " + if (sounds) "said with a sound" else if (shown) "said silently" else "dismissed, so not said")
        quake.withdrawn = true
        quake.correctedFrom = quake.correctedFrom ?: quake.toldMagnitude
        if (e == null || !shown) return
        val magnitude = e.magnitude?.let { "M${fmt1(it)}" } ?: ""
        val text = when {
            e.where == "?" || e.where == "my location" -> magnitude
            prefs.watchedPlaces.any { it.place.name == e.where } -> str(R.string.notif_watched_quake, e.where, magnitude)
            else -> str(R.string.notif_world_quake, magnitude, e.where)
        }
        val blocked = sounds && Notifications.updatesBlocked(app)
        notifyOther(quake.key, if (sounds && !blocked) Notifications.CH_UPDATES else Notifications.CH_WATCHED,
            str(R.string.notif_withdrawn), text, silent = !sounds || blocked)
    }

    /** For the log. Not every source gives one. */
    private fun confidenceNote(a: Alert) = (a.confidence?.let { ", confidence $it" } ?: "") + if (a.magnitudeDoubtful) ", magnitude doubtful" else ""

    /** The first report is logged where it's decided to notify it. A repeated one says nothing new. */
    private fun logRevision(a: Alert, quake: ReportedQuake, isNew: Boolean, outcome: String) {
        val now = "M${a.quake?.magnitude} ${a.regionName ?: ""}".trim() + confidenceNote(a)
        if (!isNew && now != quake.logged) EventLog.log("Notification ${quake.key}: ${a.id} now $now: $outcome")
        quake.logged = now
    }

    private fun withAge(age: Long?, text: String) =
        if (age == null) text else listOf(str(R.string.notif_old_report, formatAge(age)), text).filter { it.isNotEmpty() }.joinToString(" · ")

    /** Minutes only below two hours, whole hours from ten; days and hours from two days, whole days from ten. */
    private fun formatAge(ms: Long): String {
        val minutes = Math.round(ms / 60_000.0)
        val hours = Math.round(ms / 3600_000.0)
        val parts = when {
            minutes < 2 * 60 -> listOf(Measure(minutes, MeasureUnit.MINUTE))
            minutes < 10 * 60 -> listOf(Measure(minutes / 60, MeasureUnit.HOUR), Measure(minutes % 60, MeasureUnit.MINUTE))
            hours < 48 -> listOf(Measure(hours, MeasureUnit.HOUR))
            hours < 10 * 24 -> listOf(Measure(hours / 24, MeasureUnit.DAY), Measure(hours % 24, MeasureUnit.HOUR))
            else -> listOf(Measure(Math.round(hours / 24.0), MeasureUnit.DAY))
        }
        // With the script spelled out, so that zh-TW always gets traditional characters.
        val locale = ULocale.addLikelySubtags(ULocale.forLocale(app.resources.configuration.locales[0]))
        return MeasureFormat.getInstance(locale, MeasureFormat.FormatWidth.SHORT)
            .formatMeasures(*parts.filter { it.number.toLong() != 0L }.toTypedArray())
    }

    /** [silent]: no sound, vibration or pop-up, even if an earlier notification was dismissed. */
    private fun notifyOther(id: String, channel: String, title: String, text: String, silent: Boolean = false) {
        val nm = app.getSystemService(NotificationManager::class.java)
        // Opens this alert on the alert map, with the main screen behind it for Back.
        val notificationId = otherNotificationId(id)
        val open = android.app.TaskStackBuilder.create(app)
            .addNextIntent(Intent(app, MainActivity::class.java))
            .addNextIntent(Intent(app, io.github.ljlies.earthping.ui.HistoryMapActivity::class.java)
                .putExtra(io.github.ljlies.earthping.ui.HistoryMapActivity.EXTRA_EVENT, id))
            .getPendingIntent(notificationId, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        nm.notify(notificationId, Notification.Builder(app, channel)
            .setSmallIcon(R.drawable.ic_stat_quake)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .setOnlyAlertOnce(silent)
            // As NotificationCompat.setSilent does: only a group's summary may alert, and there is none.
            .apply { if (silent) setGroup("silent").setGroupAlertBehavior(Notification.GROUP_ALERT_SUMMARY) }
            .build())
    }

    private fun otherNotificationId(id: String) = 1000 + (id.hashCode() and 0xFFFFF)

    // ------------------------------------------------------------------ earthquake feeds

    /** The latest message of each feed event: which source sent it, and the event's own time. */
    private class Latest(val source: Source, val updatedMs: Long, val cancelled: Boolean)
    private val feedLatest = LinkedHashMap<String, Latest>()

    /**
     * Whether another relay already delivered this message, or a newer one. Two relays of one
     * agency share its event IDs, and each may be ahead of the other. The order within one feed
     * is left as it is.
     */
    private fun alreadyRelayed(id: String, source: Source, updatedMs: Long?, cancelled: Boolean): Boolean {
        val last = feedLatest[id]
        if (last != null && last.source != source) {
            if (last.cancelled || (!cancelled && updatedMs != null && updatedMs <= last.updatedMs)) return true
        }
        feedLatest.remove(id)
        feedLatest[id] = Latest(source, updatedMs ?: 0L, cancelled)
        while (feedLatest.size > 300) feedLatest.remove(feedLatest.keys.first())
        return false
    }

    /**
     * An earthquake from a feed (ShakePing, seismicportal.eu), new or revised. Google sends an
     * alert only where it expects shaking, but a feed sends every earthquake everywhere, so the
     * app decides here what concerns the user:
     *
     * - a warning, as for Google's alerts, when shaking of [FEED_MIN_MMI] or more is expected at
     *   the user's location and the S-wave is still coming (or passed less than a minute ago);
     * - otherwise a notification when that shaking is expected at a watched place, or when the
     *   magnitude reaches the "earthquakes anywhere" threshold in Settings.
     *
     * The same quake from Google and a feed is one warning (sameQuake). Once Google has sent it,
     * Google's revisions lead and the feed's are ignored, so that the warning doesn't swing
     * between two sources' estimates.
     */
    @Synchronized
    fun onFeedEvent(a: Alert) {
        val q = a.quake ?: return
        val epi = q.epicenter ?: return
        val mag = q.magnitude ?: return
        if (!a.isEarthquake || alreadyRelayed(a.id, a.source, a.updatedMs, cancelled = false)) return
        val user = prefs.effectiveLocation()
        val localMmi = if (user != null && q.originMs != null) {
            val surface = Geo.distanceKm(user, epi)
            val distance = Geo.hypocentralKm(surface, q.depthKm)
            val arrival = q.originMs + (distance / Geo.S_WAVE_KMS * 1000).toLong()
            Geo.shakingMmi(mag, surface, q.depthKm).takeIf {
                Math.round(it) >= FEED_MIN_MMI && arrival > System.currentTimeMillis() + prefs.clockOffsetMs - PASSED_MS
            }
        } else null
        // A rapid report may match a watch, but cannot create or take over a countdown.
        val provider = a.source.provider ?: return
        if (provider.product(a) != Product.EARLY_WARNING) {
            if (Product.RAPID_REPORT !in provider.products) return
            val warning = active
            if (warning != null && !warning.withdrawn && sameQuake(warning, a) &&
                System.currentTimeMillis() - warning.receivedAtMs < 10 * 60_000) return
            notifyFeedReport(a, user, localMmi != null)
            return
        }
        val current = active
        // After a withdrawal, a new detection at the same place is a new warning.
        if (current != null && !current.withdrawn && sameQuake(current, a) && System.currentTimeMillis() - current.receivedAtMs < 10 * 60_000) {
            current.otherIds += a.id
            if (current.alert.source == Source.GOOGLE) return
            current.feedEvents[a.id] = a
            if (a.id != current.alert.id && !current.leaderGone) {
                // A duplicate of the quake being warned about: kept aside, not alternated with the leader.
                return
            }
            current.leaderGone = false
            revise(current, a)
            return
        }
        others.removeAll { it === current || System.currentTimeMillis() - it.receivedAtMs > 10 * 60_000 }
        val other = others.firstOrNull { !it.withdrawn && sameQuake(it, a) }
        if (other != null) {
            // A revision of a quake whose warning another quake has taken over.
            other.otherIds += a.id
            if (other.alert.source == Source.GOOGLE) return
            other.feedEvents[a.id] = a
            if (a.id != other.alert.id && !other.leaderGone) return
            other.leaderGone = false
            other.alert = a
            if (!takesOver(other, current)) {
                AlertHistory.add(app, a, null, local = true, distanceKm = other.distanceKm, event = other.eventId, at = other.user)
                EventLog.log("Feed: ${a.id} M$mag revised quietly: the warning for ${current?.eventId} expects stronger shaking")
                return
            }
            others.remove(other)
        }
        if (user != null && localMmi != null) {
            EventLog.log("Feed: ${a.id} M$mag${confidenceNote(a)}, expected shaking ${Geo.roman(localMmi)} here")
            val candidate = LocalQuake(a, user, a.isTestEvent, System.currentTimeMillis(), prefs.clockOffsetMs, reported.find(a)?.key ?: a.id)
            if (other == null && !takesOver(candidate, current)) {
                // Another quake's warning expects stronger shaking: don't interrupt it.
                candidate.feedEvents[a.id] = a
                others += candidate
                AlertHistory.add(app, a, null, note = if (a.isTestEvent) "Test" else null, local = true, distanceKm = candidate.distanceKm, event = candidate.eventId, at = user)
                EventLog.log("Feed: ${a.id} kept quiet: the warning for ${current?.eventId} expects stronger shaking")
                return
            }
            localQuake(a, user, isTest = a.isTestEvent, System.currentTimeMillis())
            active?.takeIf { it.alert.id == a.id }?.feedEvents?.put(a.id, a)
            return
        }
        notifyFeedReport(a, user)
    }

    /**
     * An automatic system's first guess may be far off (an M6.0 that was an M3.2 hundreds of km
     * away), so only a warning, where seconds count, is based on one. Not every source rates its
     * reports: one without a confidence isn't held.
     */
    private fun isGuess(a: Alert) = a.confidence?.let { it < NOTIFY_MIN_CONFIDENCE } == true

    /** A quake that would have been notified if it were surer. Kept for the log only. */
    private class Held(var logged: String? = null) {
        private val sinceMs = System.currentTimeMillis()
        fun age() = "${(System.currentTimeMillis() - sinceMs) / 1000} s"
    }
    private val held = LinkedHashMap<String, Held>()

    private fun hold(a: Alert, why: String) {
        val h = held.getOrPut(a.id) { Held() }
        while (held.size > 50) held.remove(held.keys.first())
        val line = "Feed: ${describe(a)}, $why"
        if (line != h.logged) EventLog.log(line)
        h.logged = line
    }

    private fun describe(a: Alert) = "${a.id} M${a.quake?.magnitude} ${a.regionName ?: ""}".trim() + confidenceNote(a)

    private fun notifyFeedReport(a: Alert, user: LatLng?, nearby: Boolean = false) {
        val known = reported.find(a)
        if (known != null) {
            // Nor may a first guess change what a better report already said.
            if (a.id !in known.ids && isGuess(a)) return hold(a, "already notified as ${known.key}")
            if (shows(known, a)) showFeedReport(a, known, user, nearby)
        } else {
            showFeedReport(a, null, user, nearby)
        }
    }

    private fun evaluateWatched(magnitude: Double, epicenter: LatLng, depthKm: Double?) = prefs.watchedPlaces.map { watch ->
        watch to watch.rules.evaluate(Geo.distanceKm(watch.place.latLng, epicenter), watch.radiusKm.toDouble(), magnitude, depthKm)
    }

    /**
     * Whether [a] takes the [known] quake below the user's rules by enough to say so, the first time
     * it does. For every source: Google decides itself what to send first, but not what this means.
     */
    private fun corrects(known: ReportedQuake, a: Alert): Boolean {
        val q = a.quake ?: return false
        val mag = q.magnitude ?: return false
        val watched = evaluateWatched(mag, q.epicenter ?: return false, q.depthKm)
        if (watched.any { it.second.matches } || prefs.feedWorldMinMag?.let { mag >= it } == true) {
            known.correctedFrom = null
            return false
        }
        val told = watched.firstOrNull { it.first.place.name == known.toldPlace }?.second?.mmi
        if (known.correctedFrom != null || !known.isWeaker(a, told)) return false
        known.corrected(a, told)
        return true
    }

    /** Notifies [a] if it matches the user's rules. A [known] quake is updated even if it no longer does. */
    private fun showFeedReport(a: Alert, known: ReportedQuake?, user: LatLng?, nearby: Boolean = false) {
        val q = a.quake ?: return
        val epi = q.epicenter ?: return
        val mag = q.magnitude ?: return
        val watched = evaluateWatched(mag, epi, q.depthKm)
        var match = watched.filter { it.second.matches }.maxByOrNull { it.second.mmi }
        val world = prefs.feedWorldMinMag?.let { mag >= it } == true
        val correction = known != null && corrects(known, a)
        if (known == null) {
            if (match == null && !world && !nearby) {
                held.remove(a.id)?.let { EventLog.log("Feed: ${describe(a)}: no longer matches after ${it.age()}, never notified") }
                return
            }
            if (hideOld(a)) return
            if (isGuess(a)) return hold(a, "held -> ${match?.first?.place?.name ?: "anywhere"}")
            held.remove(a.id)?.let { EventLog.log("Feed: ${a.id} was held for ${it.age()}") }
            EventLog.log("Feed: ${a.id} M$mag ${a.regionName ?: ""}${confidenceNote(a)} -> ${match?.first?.place?.name ?: "anywhere"}")
        } else if (match == null) {
            val where = AlertHistory.list().firstOrNull { it.event == known.key }?.where
            match = watched.firstOrNull { it.first.place.name == where }
        }
        if (match != null) {
            watchedQuake(a, known, Subscription(match.first.place, primary = false),
                match.second.mmi.takeIf { match.first.radiusKm > 0 }, correction)
            return
        }
        val region = a.regionName?.let { regionLabel(it) }
        AlertHistory.add(app, a, null, distanceKm = user?.let { Geo.distanceKm(it, epi) }, where = region,
            note = if (a.isTestEvent) "Test" else null, event = known?.key)
        notifyReport(a, known, Notifications.CH_WATCHED, testPrefix(a) + str(R.string.notif_world_quake, "M${fmt1(mag)}", region ?: a.sourceName),
            listOfNotNull(q.depthKm?.let { str(R.string.depth_km, Math.round(it).toString()) },
                user?.let { str(R.string.km_away, km(Geo.distanceKm(it, epi))) }).joinToString(" · "), correction = correction)
    }

    /**
     * A feed withdrew an earthquake. "retracted": the detection didn't hold up, so a warning
     * based on it stops and says so. "merged": it carries on as the event [into], whose
     * revisions then update the same warning.
     */
    @Synchronized
    fun onFeedCancel(id: String, reason: String, into: String?, source: Source) {
        if (alreadyRelayed(id, source, null, cancelled = true)) return
        held.remove(id)
        EventLog.log("Feed: $id cancelled ($reason${into?.let { " into $it" } ?: ""})")
        val q = active
        if (q != null && (q.alert.id == id || id in q.otherIds)) {
            q.feedEvents.remove(id)
            if (into != null) q.otherIds += into
            // Only the event that leads the warning matters (and never when Google confirmed it).
            if (q.alert.id != id || q.withdrawn) return
            // Another detection of the same quake is still going: it carries on the warning.
            val next = (into?.let { q.feedEvents[it] }) ?: q.feedEvents.values.maxByOrNull { it.updatedMs ?: 0L }
            when {
                next != null -> {
                    EventLog.log("Warning ${q.eventId} carries on as ${next.id}")
                    revise(q, next)
                }
                reason == "merged" -> q.leaderGone = true
                else -> withdraw(q, source)
            }
            return
        }
        val other = others.firstOrNull { it.alert.id == id || id in it.otherIds }
        if (other != null) {
            // A quake whose warning another quake took over: updated quietly.
            other.feedEvents.remove(id)
            if (into != null) other.otherIds += into
            if (other.alert.id != id || other.withdrawn) return
            val next = (into?.let { other.feedEvents[it] }) ?: other.feedEvents.values.maxByOrNull { it.updatedMs ?: 0L }
            when {
                next != null -> other.alert = next
                reason == "merged" -> other.leaderGone = true
                else -> {
                    other.withdrawn = true
                    reported.remove(other.eventId)
                    AlertHistory.annotate(app, other.eventId, "Withdrawn")
                }
            }
            return
        }
        val quake = reported.byId(id) ?: return
        val nm = app.getSystemService(NotificationManager::class.java)
        val target = into?.let { reported.byId(it) }
        if (into != null && target == null) quake.continuesAs(id, into)
        val wasShown = quake.shown == id
        val next = quake.remove(id)
        when {
            // Another source, or the event it was merged into, still reports the quake.
            next != null -> {
                EventLog.log("Notification ${quake.key} carries on as ${next.id}")
                showFeedReport(next, quake, prefs.effectiveLocation())
            }
            quake.ids.isNotEmpty() -> if (wasShown) EventLog.log("Notification ${quake.key} waits for the next report")
            else -> {
                if (target != null) {
                    reported.remove(quake)
                    nm.cancel(otherNotificationId(quake.key))
                    AlertHistory.remove(app, quake.key)
                    return
                }
                // Still remembered, so that another source's report of it corrects this notification.
                showWithdrawn(quake)
            }
        }
        AlertHistory.remember(app, quake)
    }

    /**
     * Whether a warning for [q] should replace the warning for [current], a different quake:
     * only if [q] is expected to shake harder here, or [current]'s shaking is over. Equal
     * shaking keeps the warning already showing.
     */
    private fun takesOver(q: LocalQuake, current: LocalQuake?): Boolean {
        if (current == null || current.withdrawn || System.currentTimeMillis() - current.receivedAtMs >= 10 * 60_000) return true
        if ((current.sArrivalLocalMs ?: current.receivedAtMs) < System.currentTimeMillis() - 60_000) return true
        val mine = q.effectiveMmi ?: return false
        val theirs = current.effectiveMmi ?: return true
        return Math.round(mine) > Math.round(theirs)
    }

    private fun withdraw(q: LocalQuake, source: Source) {
        EventLog.log("Warning ${q.eventId} withdrawn by ${source.name}")
        val wasLoud = q.loud && !q.dismissed
        q.withdrawn = true
        q.dismissed = true
        main.removeCallbacksAndMessages(SIREN_TOKEN)
        player.stop()
        speaker.stop()
        reported.remove(q.eventId)
        AlertHistory.annotate(app, q.eventId, "Withdrawn")
        app.getSystemService(NotificationManager::class.java).cancel(Notifications.ID_LOCAL_QUAKE)
        postUpdateNotification(q)
        if (wasLoud && prefs.ttsEnabled) speaker.announce(spoken().s(R.string.tts_withdrawn))
        changed()
    }

    private fun testPrefix(a: Alert) = if (a.isTestEvent) str(R.string.test_prefix) + " " else ""

    /** seismicportal.eu writes regions in capitals ("CENTRAL ITALY"). */
    private fun regionLabel(r: String) = if (r != r.uppercase()) r else
        r.lowercase(Locale.ROOT).split(' ').joinToString(" ") { w -> w.replaceFirstChar { it.titlecase(Locale.ROOT) } }

    // ------------------------------------------------------------------ test mode

    /** Tests: a real (recorded) alert delivered for the first watched place. */
    internal fun deliverForWatchedTest(a: Alert) = watchedReport(a, Places.subscriptions(app).first { !it.primary })

    /** Store screenshots: a real (recorded) alert delivered as if it had just arrived. */
    internal fun deliverForScreenshot(a: Alert, user: LatLng) = localQuake(a, user, isTest = false, System.currentTimeMillis())

    /** Synthesizes an alert near the user whose S-wave arrives [Prefs.testLeadS] seconds from now. */
    fun fireTest() {
        main.post {
            val user = prefs.effectiveLocation() ?: LatLng(41.9028, 12.4964)
            val lead = prefs.testLeadS.coerceIn(3, 120)
            val mag = Math.round(prefs.testMagnitude * 10) / 10.0
            val depth = 10.0
            val latencyS = 8.0 // typical delay between rupture and Google's alert
            val now = System.currentTimeMillis()
            val hypo = Geo.S_WAVE_KMS * (lead + latencyS)
            val epi = kotlin.math.sqrt((hypo * hypo - depth * depth).coerceAtLeast(1.0))
            val epicenter = Geo.destination(user, Random.nextDouble(0.0, 360.0), epi)
            val contours = listOf(5.0 to 1, 4.0 to 2, 3.0 to 3).mapNotNull { (mmi, level) ->
                Geo.radiusForMmi(mag, depth, mmi)?.takeIf { it > 1 }?.let { Contour(level, listOf(Geo.circle(epicenter, it)), emptyList()) }
            }
            val origin = now - (latencyS * 1000).toLong() + prefs.clockOffsetMs
            val alert = Alert(
                source = Source.TEST, id = "test-$now", kind = Alert.Kind.EARTHQUAKE,
                issuedMs = now, updatedMs = now, contours = contours,
                quake = Quake(mag, epicenter, depth, origin, null, null, true),
            )
            EventLog.log("Firing test alert: M$mag, ${Math.round(epi)} km away, S-wave in $lead s")
            localQuake(alert, user, isTest = true, now)
            if (lead >= 10) main.postDelayed({
                // Only while this test is still the current alert (another test may have started).
                if (active?.alert?.id != alert.id) return@postDelayed
                val q2 = alert.quake!!
                val mag2 = testUpdated(mag)
                val epi2 = Geo.destination(epicenter, Random.nextDouble(0.0, 360.0), 8.0)
                val contours2 = listOf(5.0 to 1, 4.0 to 2, 3.0 to 3).mapNotNull { (mmi, level) ->
                    Geo.radiusForMmi(mag2, depth, mmi)?.takeIf { it > 1 }?.let { Contour(level, listOf(Geo.circle(epi2, it)), emptyList()) }
                }
                localQuake(alert.copy(contours = contours2, quake = q2.copy(magnitude = mag2, epicenter = epi2)), user, isTest = true, now)
            }, (lead * 1000L / 2).coerceIn(4000, 10_000)) // after the first announcement
        }
    }

    private fun testUpdated(magnitude: Double) = Math.round((magnitude + prefs.testUpdate).coerceIn(1.0, 9.9) * 10) / 10.0

    /** Tests: an ordinary notification, as for a watched place, and an update of it [TEST_UPDATE_MS] later. */
    fun fireTestNotification() {
        main.post {
            val place = prefs.watchedPlaces.firstOrNull()?.place ?: Place("Roma", 41.9028, 12.4964)
            val mag = Math.round(prefs.testMagnitude * 10) / 10.0
            val now = System.currentTimeMillis()
            val epicenter = Geo.destination(place.latLng, Random.nextDouble(0.0, 360.0), 30.0)
            val alert = Alert(source = Source.TEST, id = "test-$now", kind = Alert.Kind.EARTHQUAKE, isTestEvent = true,
                quake = Quake(mag, epicenter, 10.0, now - 60_000 + prefs.clockOffsetMs, null, null, true))
            val sub = Subscription(place, primary = false)
            val updated = alert.copy(quake = alert.quake!!.copy(magnitude = testUpdated(mag)))
            EventLog.log("Test notification: M$mag, then M${updated.quake!!.magnitude}")
            watchedReport(alert, sub)
            main.postDelayed({
                // The test is notified whatever the place's rules, so any clear drop counts as below them.
                synchronized(this) {
                    val known = reported.byId(alert.id)
                    val told = Geo.shakingMmi(updated.quake!!.magnitude!!, Geo.distanceKm(place.latLng, epicenter), 10.0)
                    val correction = known?.isWeaker(updated, told) == true
                    if (correction) known?.corrected(updated, told)
                    watchedReport(updated, sub, correction)
                }
            }, TEST_UPDATE_MS)
        }
    }
}

/** "Stop alarm" from the notification. */
class StopReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        AlertCenter.init(context)
        AlertCenter.silence()
    }
}
