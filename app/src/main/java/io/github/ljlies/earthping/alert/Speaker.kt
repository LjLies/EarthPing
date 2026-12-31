package io.github.ljlies.earthping.alert

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import io.github.ljlies.earthping.EventLog
import java.util.Locale

/**
 * Text-to-speech warning and countdown, spoken on the alarm stream.
 *
 * - The engine is bound when the service starts, so the first words come out without delay,
 *   and re-bound when the user picks another engine in the system settings, or when the
 *   engine refuses a phrase because it was killed, updated or uninstalled in the meantime.
 * - The language is requested explicitly (language and, where possible, a matching voice),
 *   and countdown numbers are spelled out as words in that language, so engines that guess
 *   the language of short texts don't read "10" in another language.
 * - Numbers are started early by the engine's measured latency, and are queued rather than
 *   cut off, so slow engines don't skip them.
 */
class Speaker(
    private val ctx: Context,
    private val newEngine: (Context, TextToSpeech.OnInitListener) -> TextToSpeech = ::TextToSpeech,
    private val onSpeaking: (Boolean) -> Unit,
) {
    private var tts: TextToSpeech? = null
    private var engine: String? = null
    /** Binding [engine] threw: don't try it again until the user picks another engine. */
    private var bindFailed = false
    @Volatile private var ready = false
    private val main = Handler(Looper.getMainLooper())
    private val pending = ArrayList<() -> Unit>()

    @Volatile private var wanted: Locale = Locale.getDefault().let { Locale.Builder().setLanguage(it.language).setRegion(it.country).build() }
    private var applied: Locale? = null

    /** Whether the engine has a voice for the last locale asked for (null = unknown yet). */
    @Volatile var localeSupported: Boolean? = null
        private set

    // Countdown state (main thread only)
    private var countdownTarget: (() -> Long?)? = null
    private var lastSpoken = Int.MAX_VALUE
    private var finished = true
    private var numberText: (Int) -> String = { it.toString() }
    private var leadText: ((Int) -> String)? = null
    private var announcementId: String? = null
    private var announcementDone = true

    /** Speech speed relative to the system's default rate (Settings → Text-to-speech). */
    @Volatile var rateFactor = 1.0f

    // Utterance bookkeeping (main thread only)
    private val issuedAt = HashMap<String, Long>()
    private val numberIds = HashSet<String>()
    private var queued = 0
    private var speakingId: String? = null
    private var latencyMs = 400L
    /** The countdown reconnects to the engine only once. */
    private var countdownReconnected = false

    /** The engine chosen in the system settings, or null if there is none or it was uninstalled. */
    private fun systemEngine(): String? = try {
        Settings.Secure.getString(ctx.contentResolver, "tts_default_synth")?.takeIf { installed(it) }
    } catch (e: Exception) { null }

    private fun installed(engine: String): Boolean = ctx.packageManager
        .queryIntentServices(Intent(TextToSpeech.Engine.INTENT_ACTION_TTS_SERVICE).setPackage(engine), 0).isNotEmpty()

    /** Binds the engine now (call early); re-binds if the system default engine changed. */
    fun warmUp() = main.post { ensureEngine() }

    /** Settings screen came back to the foreground: pick up a newly chosen engine. */
    fun refreshEngine() = main.post { ensureEngine() }

    private fun ensureEngine() {
        val want = systemEngine()
        // With no engine chosen, the system picked one: keep it for as long as it's installed.
        if (tts != null && (want == engine || want == null && engine?.let { installed(it) } != false)) return
        if (tts == null && bindFailed && want == engine) return
        tts?.let {
            EventLog.log("Text-to-speech engine changed ($engine → $want): reconnecting")
            release()
        }
        ready = false
        applied = null
        engine = want
        val created = arrayOfNulls<TextToSpeech>(1)
        // The constructor binds the engine's service, and that can throw: some ROMs refuse the
        // bind with a SecurityException (issue #34), which would otherwise crash the app on start.
        val t = try {
            newEngine(ctx.applicationContext) { status -> main.post { onInit(created[0], status) } }
        } catch (e: Exception) {
            EventLog.log("Text-to-speech engine ${want ?: "default"} can't be used: $e")
            tts = null
            bindFailed = true
            pending.clear()
            return
        }
        bindFailed = false
        created[0] = t
        tts = t
    }

    /** Lets go of the engine, and of the phrases it had: it won't report on them any more. */
    private fun release() {
        try { tts?.shutdown() } catch (_: Exception) {}
        tts = null
        ready = false
        queued = 0
        issuedAt.clear()
        numberIds.clear()
        announcementDone = true
        if (speakingId != null) {
            speakingId = null
            onSpeaking(false)
        }
    }

    /**
     * Binds the engine again after it refused a phrase. When its process is force-stopped, Android
     * drops our connection for good without telling us: all we see is that speak() fails.
     */
    private fun reconnect() {
        EventLog.log("Text-to-speech refused a phrase (engine ${engine ?: "default"}): reconnecting")
        release()
        bindFailed = false
        ensureEngine()
    }

    private fun onInit(t: TextToSpeech?, status: Int) {
        if (t == null || t !== tts) return
        if (status != TextToSpeech.SUCCESS) {
            EventLog.log("Text-to-speech is not available (engine ${engine ?: "default"}, status $status)")
            try { t.shutdown() } catch (_: Exception) {}
            tts = null
            engine = null
            return
        }
        engine = t.defaultEngine ?: engine
        t.setAudioAttributes(AudioAttributes.Builder().setUsage(AlarmPlayer.usageFor(ctx))
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
        t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) = main.post { started(id) }.let { }
            override fun onDone(id: String?) = main.post { done(id) }.let { }
            @Deprecated("Deprecated in Java")
            override fun onError(id: String?) = main.post { done(id); EventLog.log("Text-to-speech error ($id)") }.let { }
            override fun onError(id: String?, errorCode: Int) = main.post { done(id); EventLog.log("Text-to-speech error $errorCode ($id)") }.let { }
        })
        ready = true
        applyLocale(t)
        EventLog.log("Text-to-speech ready: engine $engine, voice ${t.voice?.name ?: "?"}")
        val run = pending.toList()
        pending.clear()
        run.forEach { whenReady(it) } // one of them may find that the engine is gone again
    }

    private fun started(id: String?) {
        id ?: return
        queued = (queued - 1).coerceAtLeast(0)
        speakingId = id
        issuedAt.remove(id)?.let { t ->
            val delay = SystemClock.elapsedRealtime() - t
            if (id == announcementId) EventLog.log("Speech began after $delay ms")
            val sample = delay.coerceIn(0, 2000)
            latencyMs = (latencyMs * 2 + sample) / 3
        }
        onSpeaking(true)
    }

    private fun done(id: String?) {
        if (id != null && id == announcementId) announcementDone = true
        if (id != null && issuedAt.remove(id) != null) queued = (queued - 1).coerceAtLeast(0) // never started
        numberIds.remove(id)
        if (speakingId == id) speakingId = null
        onSpeaking(false)
    }

    /** Language for what is spoken next; independent of the app's language. */
    fun setLocale(locale: Locale) { wanted = locale }

    /**
     * Chooses the voice for [wanted], respecting the user's engine settings as far as possible:
     *  1. the engine's default voice (the one chosen in its settings), if it speaks that language;
     *  2. otherwise whatever voice the engine itself picks for the language;
     *  3. only if the engine still answers in another language, a voice chosen here.
     * The log says which of the three happened.
     */
    private fun applyLocale(t: TextToSpeech) {
        if (applied == wanted) return
        var source: String? = null
        try {
            val def = t.defaultVoice
            if (def != null && def.locale.language == wanted.language && t.setVoice(def) == TextToSpeech.SUCCESS) {
                source = "the engine's default voice"
                localeSupported = true
            }
        } catch (_: Exception) {}
        if (source == null) {
            // Ask for the language with its region, then (some engines only match exactly) without.
            for (l in listOf(wanted, Locale(wanted.language)).distinct()) {
                val res = t.setLanguage(l)
                localeSupported = res != TextToSpeech.LANG_MISSING_DATA && res != TextToSpeech.LANG_NOT_SUPPORTED
                if (localeSupported == true && t.voice?.locale?.language == wanted.language) {
                    source = "the engine's choice for ${l.toLanguageTag()}"
                    break
                }
            }
            if (source == null) {
                // Some engines keep their previous voice after setLanguage: pick one ourselves.
                try {
                    t.voices?.filter { it.locale.language == wanted.language && !it.isNetworkConnectionRequired }
                        ?.sortedWith(compareByDescending<android.speech.tts.Voice> { it.locale.country == wanted.country }.thenByDescending { it.quality })
                        ?.firstOrNull()?.let {
                            t.voice = it
                            localeSupported = true
                            source = "EarthPing's fallback (the engine kept another language)"
                        }
                } catch (_: Exception) {}
            }
        }
        EventLog.log("Speech language ${wanted.toLanguageTag()}: " +
            if (source != null) "voice ${t.voice?.name ?: "?"}, from $source" else "no voice installed, engine default used")
        applied = wanted
    }

    val available get() = ready

    private fun whenReady(block: () -> Unit) {
        ensureEngine()
        if (tts == null) return // no engine can be bound: nothing is spoken
        if (ready) block() else {
            pending += block
            if (pending.size > 20) pending.removeAt(0)
        }
    }

    /**
     * Runs [speak] once the engine is ready. If the engine refuses (false), reconnects and runs it
     * once more, unless that takes so long that the words would be out of date.
     */
    private fun speakOrReconnect(speak: () -> Boolean) = whenReady {
        if (!speak()) {
            val refusedAt = SystemClock.elapsedRealtime()
            reconnect()
            whenReady {
                if (SystemClock.elapsedRealtime() - refusedAt > RETRY_WITHIN_MS) EventLog.log("Text-to-speech reconnected too late: phrase dropped")
                else if (!speak()) EventLog.log("Text-to-speech refused the phrase again: giving up")
            }
        }
    }

    private fun systemRate(): Float = try {
        Settings.Secure.getInt(ctx.contentResolver, "tts_default_rate", 100) / 100f
    } catch (e: Exception) { 1f }

    /** Hands [text] to the engine. Null if it was refused. */
    private fun say(text: String, flush: Boolean, isNumber: Boolean = false): String? {
        val t = tts ?: return null
        if (!ready) return null
        applyLocale(t)
        // Setting a rate overrides the system's, so scale the system's instead of replacing it.
        t.setSpeechRate(systemRate() * rateFactor)
        val id = "a" + System.nanoTime()
        val params = Bundle().apply { putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 1.0f) }
        if (flush) { queued = 0; issuedAt.clear(); numberIds.clear() }
        issuedAt[id] = SystemClock.elapsedRealtime()
        if (isNumber) numberIds += id
        queued++
        if (t.speak(text, if (flush) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD, params, id) != TextToSpeech.SUCCESS) {
            issuedAt.remove(id)
            numberIds.remove(id)
            queued--
            return null
        }
        return id
    }

    /**
     * Speaks [announcement] (never cut short), then [lead] with the seconds left at that moment ("Shaking in about
     * 19 seconds"), then counts down to the time returned by [target] (S-wave arrival, device
     * clock ms), saying each number as [number] words it. Nothing is said at zero.
     */
    fun start(announcement: String, target: () -> Long?, lead: (Int) -> String, number: (Int) -> String) = main.post {
        stopInternal()
        finished = false
        numberText = number
        leadText = lead
        countdownTarget = target
        lastSpoken = Int.MAX_VALUE
        countdownReconnected = false
        speakOrReconnect {
            if (finished) return@speakOrReconnect true
            EventLog.log("Speaking (${wanted.toLanguageTag()}, ${"%.2f".format(java.util.Locale.US, systemRate() * rateFactor)}×, latency ~$latencyMs ms): $announcement")
            announcementId = say(announcement, flush = true)
            if (announcementId == null) return@speakOrReconnect false
            announcementDone = false
            main.postDelayed(tick, 100)
            true
        }
    }

    fun announce(text: String) = main.post {
        speakOrReconnect {
            EventLog.log("Speaking: $text")
            say(text, flush = false) != null
        }
    }

    private val tick = object : Runnable {
        override fun run() {
            if (finished) return
            val target = countdownTarget?.invoke()
            if (target == null) { finished = true; return }
            // Speak each number early by the engine's latency, so it is heard on time.
            val remainingMs = target - System.currentTimeMillis() - latencyMs
            if (remainingMs <= 0) {
                finished = true
                return
            }
            // Reconnecting: go on from the number that is current by then.
            if (!ready) { main.postDelayed(this, 50); return }
            val n = Math.ceil(remainingMs / 1000.0).toInt()
            val lead = leadText
            if (lead != null) {
                when {
                    // The announcement is never cut: the countdown picks up after it, skipping
                    // the numbers that went by (with little time, the announcement is short).
                    !announcementDone -> { main.postDelayed(this, 50); return }
                    else -> {
                        // Said only now, so its number is current; skipped when the countdown
                        // itself is about to start.
                        // The number comes about a second into the sentence.
                        val heard = ((remainingMs - 1000) / 1000).toInt()
                        if (heard > 10) {
                            if (say(lead(heard), flush = false) == null && reconnectCountdown()) return
                            lastSpoken = n
                        }
                        leadText = null
                    }
                }
            }
            if (n < lastSpoken && shouldSpeak(n)) {
                val behind = queued > 0
                val talkingOverNumber = speakingId != null && speakingId !in numberIds
                val accepted = when {
                    // Something is still waiting to be spoken: a number now would be late.
                    behind && n > 5 -> true
                    // The last seconds always come out, cutting a longer sentence if needed.
                    n <= 5 && (behind || talkingOverNumber) -> say(number(n), flush = true, isNumber = true) != null
                    talkingOverNumber && n > 10 -> true
                    else -> say(number(n), flush = false, isNumber = true) != null
                }
                if (!accepted && reconnectCountdown()) return
                lastSpoken = n
            }
            main.postDelayed(this, 50)
        }

        /** After a refusal: true if the countdown will go on once the engine is back. */
        private fun reconnectCountdown(): Boolean {
            if (countdownReconnected) return false
            countdownReconnected = true
            reconnect()
            main.postDelayed(this, 50)
            return true
        }
    }

    private fun shouldSpeak(r: Int) = r <= 10 || (r <= 60 && r % 5 == 0) || r % 10 == 0

    private fun number(n: Int): String = numberText(n)

    private fun stopInternal() {
        finished = true
        leadText = null
        announcementId = null
        announcementDone = true
        main.removeCallbacks(tick)
        pending.clear()
        queued = 0
        issuedAt.clear()
        numberIds.clear()
        try { tts?.stop() } catch (_: Exception) {}
    }

    fun stop() = main.post { stopInternal() }

    fun shutdown() = main.post {
        stopInternal()
        tts?.shutdown()
        tts = null
        ready = false
    }

    private companion object {
        const val RETRY_WITHIN_MS = 15_000L
    }
}

/**
 * Countdown numbers as words in any language (ICU's spell-out rules). Bare digits would leave the
 * engine to guess the language from nothing, and "9." reads as an ordinal in German or Turkish.
 */
object NumberWords {
    fun spell(n: Int, locale: Locale): String = try {
        // ICU puts soft hyphens inside long Italian and German words: they would only confuse engines.
        android.icu.text.MessageFormat("{0,spellout}", locale).format(arrayOf<Any>(n)).replace("\u00AD", "")
    } catch (e: Exception) {
        n.toString()
    }
}
