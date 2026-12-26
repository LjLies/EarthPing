package io.github.ljlies.earthping

import android.content.Context
import android.content.SharedPreferences
import io.github.ljlies.earthping.alert.QuakeRules
import io.github.ljlies.earthping.gcm.Credentials
import io.github.ljlies.earthping.geo.LatLng
import io.github.ljlies.earthping.geo.S2

data class Place(val name: String, val lat: Double, val lon: Double) {
    val latLng get() = LatLng(lat, lon)
    val token get() = S2.token(lat, lon, 8)
}

/** Identity belongs to the saved entry, independent of coordinates, name and priority. */
data class WatchedPlace(
    val place: Place,
    val id: String = java.util.UUID.randomUUID().toString(),
    val radiusKm: Int = 0,
    val rules: QuakeRules = QuakeRules(minMmi = 3),
    val requireEarlyWarning: Boolean = false,
) {
    init {
        require(radiusKm in 0..2000)
        require(rules.minMagnitude == null || rules.minMagnitude in 0.0..10.0)
    }
}

data class Subscription(val place: Place, val primary: Boolean, val automaticDecoy: Boolean = false) {
    val token = place.token
    val topic = "ea.$token"
}

class Prefs(context: Context) {
    val raw: SharedPreferences get() = p

    companion object {
        const val SOUND_SIREN_MAX = 0
        const val SOUND_SIREN = 1
        const val SOUND_BEEPS = 2
        const val SOUND_NONE = 3
        const val TONE_CHIME = 0
        const val TONE_SIREN = 1
        const val FILE = "earthping"
        private val CRASH_DELAYS_MS = longArrayOf(3_000, 10_000, 60_000, 5 * 60_000, 15 * 60_000)
    }

    private val p: SharedPreferences = Storage.of(context).getSharedPreferences(FILE, Context.MODE_PRIVATE)

    /** List preferences are stored as strings by the settings screen; older versions stored ints. */
    private fun listInt(key: String, def: Int): Int = try {
        p.getString(key, null)?.toIntOrNull() ?: def
    } catch (e: ClassCastException) {
        p.getInt(key, def)
    }

    /** Converts values older versions stored as ints into the strings the settings screen expects. */
    fun migrate() {
        for (key in listOf("loud_min_mmi", "alarm_sound", "alarm_tone")) {
            try { p.getString(key, null) } catch (e: ClassCastException) {
                val v = p.getInt(key, 0)
                p.edit().remove(key).putString(key, v.toString()).commit()
            }
        }
        // "III or more" was dropped: Google's alert areas start at III, so it meant "any alert".
        if (p.getString("loud_min_mmi", null) == "3") p.edit().putString("loud_min_mmi", "0").commit()
    }

    private fun putListInt(key: String, v: Int) = p.edit().remove(key).putString(key, v.toString()).apply()

    private fun SharedPreferences.Editor.putDouble(k: String, v: Double) = putLong(k, java.lang.Double.doubleToRawLongBits(v))
    private fun getDouble(k: String, d: Double) = if (p.contains(k)) java.lang.Double.longBitsToDouble(p.getLong(k, 0)) else d

    var onboardingDone: Boolean
        get() = p.getBoolean("onboarding_done", false)
        set(v) = p.edit().putBoolean("onboarding_done", v).apply()

    /** Notify about public alerts other than earthquakes (floods, storms…). */
    val crisisAlerts: Boolean
        get() = p.getBoolean("crisis_alerts", true)

    /** Speech speed relative to the system's text-to-speech rate. */
    val ttsRate: Float
        get() = p.getString("tts_rate", null)?.toFloatOrNull()?.coerceIn(0.5f, 2f) ?: 1.1f

    /** The "experimental, unofficial" notice was acknowledged. */
    var disclaimerShown: Boolean
        get() = p.getBoolean("disclaimer_shown", false)
        set(v) = p.edit().putBoolean("disclaimer_shown", v).apply()

    var serviceEnabled: Boolean
        get() = p.getBoolean("service_enabled", true)
        set(v) = p.edit().putBoolean("service_enabled", v).apply()

    /**
     * Records a crash and returns how long to wait before restarting: 3 s after an isolated
     * crash, then longer while crashes keep coming within 10 minutes of each other.
     */
    fun noteCrash(now: Long): Long {
        val recent = now - p.getLong("crash_last", 0) < 10 * 60_000L
        val count = if (recent) p.getInt("crash_count", 0) + 1 else 1
        p.edit().putLong("crash_last", now).putInt("crash_count", count).commit()
        return CRASH_DELAYS_MS[(count - 1).coerceAtMost(CRASH_DELAYS_MS.size - 1)]
    }

    // ---- identity
    var credentials: Credentials?
        get() {
            val id = p.getString("android_id", null)?.toULongOrNull()?.toLong() ?: return null
            val tok = p.getString("security_token", null)?.toULongOrNull()?.toLong() ?: return null
            return Credentials(id, tok, p.getLong("creds_created", 0), p.getLong("creds_checkin", 0),
                p.getLong("creds_interval", 2L * 86400_000), p.getString("creds_digest", null))
        }
        set(c) {
            val e = p.edit()
            if (c == null) {
                e.remove("android_id").remove("security_token")
            } else {
                e.putString("android_id", java.lang.Long.toUnsignedString(c.androidId))
                    .putString("security_token", java.lang.Long.toUnsignedString(c.securityToken))
                    .putLong("creds_created", c.createdAtMs).putLong("creds_checkin", c.lastCheckinMs)
                    .putLong("creds_interval", c.checkinIntervalMs).putString("creds_digest", c.digest)
            }
            e.commit()
        }

    /** Wall-clock times of recent fresh registrations, for rate limiting. */
    var registrationTimes: List<Long>
        get() = p.getString("registrations", "")!!.split(',').mapNotNull { it.toLongOrNull() }
        set(v) = p.edit().putString("registrations", v.takeLast(20).joinToString(",")).apply()

    var useGenericProfile: Boolean
        get() = p.getBoolean("generic_profile", true)
        set(v) = p.edit().putBoolean("generic_profile", v).apply()

    var clockOffsetMs: Long
        get() = p.getLong("clock_offset", 0)
        set(v) = p.edit().putLong("clock_offset", v).apply()

    var pendingPersistentIds: List<String>
        get() = p.getString("pending_pids", "")!!.split('\n').filter { it.isNotBlank() }
        set(v) = p.edit().putString("pending_pids", v.takeLast(50).joinToString("\n")).apply()

    // ---- location
    fun lastLocation(): Pair<Place, Long>? {
        if (!p.contains("loc_lat")) return null
        return Place(p.getString("loc_src", "") ?: "", getDouble("loc_lat", 0.0), getDouble("loc_lon", 0.0)) to p.getLong("loc_time", 0)
    }

    fun setLastLocation(lat: Double, lon: Double, source: String, timeMs: Long) {
        p.edit().putDouble("loc_lat", lat).putDouble("loc_lon", lon).putString("loc_src", source).putLong("loc_time", timeMs).apply()
    }

    var manualLocationEnabled: Boolean
        get() = p.getBoolean("manual_loc", false)
        set(v) = p.edit().putBoolean("manual_loc", v).apply()

    var manualLocationName: String?
        get() = p.getString("manual_name", null)
        set(v) = p.edit().putString("manual_name", v).apply()

    var manualLocation: LatLng?
        get() = if (p.contains("manual_lat")) LatLng(getDouble("manual_lat", 0.0), getDouble("manual_lon", 0.0)) else null
        set(v) {
            if (v == null) p.edit().remove("manual_lat").remove("manual_lon").apply()
            else p.edit().putDouble("manual_lat", v.lat).putDouble("manual_lon", v.lon).apply()
        }

    /** The location alerts are computed for: manual if enabled, else the last fix. */
    fun effectiveLocation(): LatLng? {
        if (manualLocationEnabled) manualLocation?.let { return it }
        return lastLocation()?.first?.latLng
    }

    // Keep the original three slots readable across upgrades. Old entries have deterministic
    // IDs until the first edit writes the ordered list, including IDs, in one preference edit.
    var watchedPlaces: List<WatchedPlace>
        get() = synchronized(p) {
            (0 until p.getInt("watched_count", 3)).mapNotNull { i ->
                val key = "decoy_${i}_"
                val name = p.getString(key + "name", null) ?: return@mapNotNull null
                val point = Place(name, getDouble(key + "lat", 0.0), getDouble(key + "lon", 0.0))
                val mmi = p.getInt(key + "mmi", 3).takeIf { it > 0 }
                val magnitude = getDouble(key + "mag", -1.0).takeIf { it >= 0 }
                WatchedPlace(point, p.getString(key + "id", null) ?: "legacy-$i",
                    p.getInt(key + "radius", 0), QuakeRules(mmi, magnitude), p.getBoolean(key + "eew", false))
            }
        }
        set(list) = synchronized(p) {
            require(list.map { it.id }.distinct().size == list.size)
            val e = p.edit().putInt("watched_count", list.size)
            list.forEachIndexed { i, entry ->
                val key = "decoy_${i}_"
                val point = entry.place
                e.putString(key + "id", entry.id).putString(key + "name", point.name)
                    .putDouble(key + "lat", point.lat).putDouble(key + "lon", point.lon)
                    .putInt(key + "radius", entry.radiusKm)
                    .putBoolean(key + "eew", entry.requireEarlyWarning)
                    .putInt(key + "mmi", entry.rules.minMmi ?: 0)
                    .putDouble(key + "mag", entry.rules.minMagnitude ?: -1.0)
            }
            for (i in list.size until p.getInt("watched_count", 3)) {
                for (field in listOf("id", "name", "lat", "lon", "radius", "mmi", "mag", "eew")) e.remove("decoy_${i}_$field")
            }
            e.apply()
        }

    var userDecoys: List<Place>
        get() = watchedPlaces.map { it.place }
        set(points) { watchedPlaces = points.map { WatchedPlace(it) } }

    var autoDecoyIndices: List<Int>
        get() = p.getString("auto_decoys", "")!!.split(',').mapNotNull { it.toIntOrNull() }
        set(v) = p.edit().putString("auto_decoys", v.joinToString(",")).apply()

    // ---- behaviour
    /** 0 = loud alert for every earthquake alert in my area; otherwise minimum estimated MMI. */
    var loudMinMmi: Int
        get() = listInt("loud_min_mmi", 0)
        set(v) = putListInt("loud_min_mmi", v)

    /** Earthquake feed: a ShakePing server or seismicportal.eu, as typed (FeedAddress reads it). Empty: none. */
    var feedServer: String
        get() = p.getString("feed_server", "") ?: ""
        set(v) = p.edit().putString("feed_server", v).apply()

    /** Feeds that rate their estimates (1 first guess … 3 well constrained): the least for a loud warning. */
    val feedMinConfidence: Int
        get() = listInt("feed_confidence", 2).coerceIn(1, 3)

    /** Let the feed's server wake the app through UnifiedPush. */
    val feedPush: Boolean
        get() = p.getBoolean("feed_push", false)

    /** This install's id towards the server's push registry (random, made once). */
    val pushDevice: String
        get() = p.getString("push_device", null) ?: java.util.UUID.randomUUID().toString().replace("-", "").also {
            p.edit().putString("push_device", it).apply()
        }

    /** The UnifiedPush endpoint and its public keys (RFC 8291), from the distributor. */
    var pushEndpoint: String?
        get() = p.getString("push_endpoint", null)
        set(v) = p.edit().putString("push_endpoint", v).apply()
    var pushP256dh: String?
        get() = p.getString("push_p256dh", null)
        set(v) = p.edit().putString("push_p256dh", v).apply()
    var pushAuth: String?
        get() = p.getString("push_auth", null)
        set(v) = p.edit().putString("push_auth", v).apply()

    /** "<server address> <VAPID key>" from the server's last hello. */
    var feedVapid: String?
        get() = p.getString("feed_vapid", null)
        set(v) = p.edit().putString("feed_vapid", v).apply()

    /** The server (address) that accepted our push registration, and until when. */
    var pushRegisteredServer: String?
        get() = p.getString("push_server", null)
        set(v) = p.edit().putString("push_server", v).apply()
    var pushRegisteredUntil: Long
        get() = p.getLong("push_until", 0)
        set(v) = p.edit().putLong("push_until", v).apply()

    /** Server acknowledgement for this recipient, independent of the current socket state. */
    fun hasPushRegistration(server: String): Boolean =
        feedPush && pushRegisteredServer == server && pushRegisteredUntil > System.currentTimeMillis()

    /** Notify about feed earthquakes anywhere from this magnitude; null: off. "all" (for testing) is every one. */
    val feedWorldMinMag: Double?
        get() = when (val v = p.getString("feed_world", null)) {
            "all" -> -10.0
            else -> v?.toDoubleOrNull()?.takeIf { it > 0 }
        }

    var ttsEnabled: Boolean
        get() = p.getBoolean("tts", true)
        set(v) = p.edit().putBoolean("tts", v).apply()

    var overrideSilence: Boolean
        get() = p.getBoolean("override_silence", true)
        set(v) = p.edit().putBoolean("override_silence", v).apply()


    /** One of [SOUND_SIREN_MAX], [SOUND_SIREN], [SOUND_BEEPS], [SOUND_NONE]. */
    var alarmSound: Int
        get() = listInt("alarm_sound", SOUND_SIREN_MAX)
        set(v) = putListInt("alarm_sound", v)

    /** [TONE_CHIME] (default) or [TONE_SIREN]. */
    var alarmTone: Int
        get() = listInt("alarm_tone", TONE_CHIME)
        set(v) = putListInt("alarm_tone", v)

    /** BCP-47 tag of the speech language, or "" for the app's language. */
    var ttsLanguage: String
        get() = p.getString("tts_lang", "") ?: ""
        set(v) = p.edit().putString("tts_lang", v).apply()

    /** Full-volume siren, whatever the other sound settings, from this estimated intensity (0 = never). */
    var sirenMinMmi: Int
        get() = listInt("siren_min_mmi", 7)
        set(v) = putListInt("siren_min_mmi", v)

    /** "chime" (ordinary notification) or "chime_always" (also in silent/vibrate mode). */
    var noticeSound: String
        get() = p.getString("notice_sound", "chime") ?: "chime"
        set(v) = p.edit().putString("notice_sound", v).apply()

    /** Private data to put in shared diagnostics: left out unless the user ticks it. */
    var shareLogPlaces: Boolean
        get() = p.getBoolean("share_log_places", false)
        set(v) = p.edit().putBoolean("share_log_places", v).apply()
    var shareLogIds: Boolean
        get() = p.getBoolean("share_log_ids", false)
        set(v) = p.edit().putBoolean("share_log_ids", v).apply()

    var testQuiet: Boolean
        get() = p.getBoolean("test_quiet", false)
        set(v) = p.edit().putBoolean("test_quiet", v).apply()


    var heartbeatMinutes: Int
        get() = p.getInt("heartbeat_min", 5)
        set(v) = p.edit().putInt("heartbeat_min", v.coerceIn(1, 28)).apply()

    // ---- test mode
    var testDelayS: Int
        get() = p.getInt("test_delay", 10)
        set(v) = p.edit().putInt("test_delay", v).apply()
    var testLeadS: Int
        get() = p.getInt("test_lead", 25)
        set(v) = p.edit().putInt("test_lead", v).apply()
    var testMagnitude: Float
        get() = p.getFloat("test_mag", 5.8f)
        set(v) = p.edit().putFloat("test_mag", v).apply()
    /** How much the update that follows a test changes the magnitude. */
    var testUpdate: Float
        get() = p.getFloat("test_update", 0.5f)
        set(v) = p.edit().putFloat("test_update", v).apply()
}
