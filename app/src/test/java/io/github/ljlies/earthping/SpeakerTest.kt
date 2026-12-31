package io.github.ljlies.earthping

import android.content.Context
import android.os.Bundle
import android.os.Looper
import android.speech.tts.TextToSpeech
import io.github.ljlies.earthping.alert.Speaker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

/** Issue #34: an engine whose service can't be bound must leave the app running, without speech. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SpeakerTest {
    @Test fun refusedBindDoesNotCrash() {
        var attempts = 0
        val speaker = Speaker(RuntimeEnvironment.getApplication(), newEngine = { _, _ ->
            attempts++
            throw SecurityException("Not allowed to bind to service Intent { act=android.intent.action.TTS_SERVICE }")
        }) {}
        speaker.warmUp()
        shadowOf(Looper.getMainLooper()).idle()
        speaker.start("Earthquake", { System.currentTimeMillis() + 20_000 }, { "in $it seconds" }, { it.toString() })
        speaker.announce("Test")
        speaker.refreshEngine()
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(speaker.available)
        // The same engine isn't bound again (and again) after it was refused.
        assertEquals(1, attempts)
        speaker.stop()
        speaker.shutdown()
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test fun workingEngineStillBinds() {
        var attempts = 0
        val speaker = Speaker(RuntimeEnvironment.getApplication(), newEngine = { ctx, listener ->
            attempts++
            TextToSpeech(ctx, listener)
        }) {}
        speaker.warmUp()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1, attempts)
        speaker.shutdown()
        shadowOf(Looper.getMainLooper()).idle()
    }

    /** An engine that refuses everything once [alive] is false, as after a force stop. */
    private class FakeEngine(ctx: Context, private val listener: OnInitListener, var alive: Boolean = true) : TextToSpeech(ctx, listener) {
        val said = ArrayList<String>()
        fun connect() = listener.onInit(SUCCESS)
        override fun speak(text: CharSequence, queueMode: Int, params: Bundle?, utteranceId: String?): Int {
            if (!alive) return ERROR
            said += text.toString()
            return SUCCESS
        }
    }

    private val engines = ArrayList<FakeEngine>()
    private fun speaker(alive: (Int) -> Boolean = { true }, connect: Boolean = true) =
        Speaker(RuntimeEnvironment.getApplication(), newEngine = { ctx, listener ->
            FakeEngine(ctx, listener, alive(engines.size)).also { engines += it; if (connect) it.connect() }
        }) {}
    private fun idle(ms: Long = 0) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    @Test fun refusedPhraseIsSaidAgainAfterReconnecting() {
        val speaker = speaker()
        speaker.announce("One")
        idle()
        engines[0].alive = false
        speaker.announce("Two")
        speaker.announce("Three")
        idle()
        assertEquals(2, engines.size)
        assertEquals(listOf("One"), engines[0].said)
        assertEquals(listOf("Two", "Three"), engines[1].said)
    }

    @Test fun refusedWarningIsSaidAgain() {
        val speaker = speaker()
        speaker.warmUp()
        idle()
        engines[0].alive = false
        speaker.start("Earthquake", { System.currentTimeMillis() + 20_000 }, { "in $it seconds" }, { it.toString() })
        idle()
        assertEquals(listOf("Earthquake"), engines[1].said)
        speaker.stop()
        idle()
    }

    @Test fun phraseRefusedTwiceIsGivenUp() {
        val speaker = speaker(alive = { false })
        speaker.announce("One")
        idle(1000)
        assertEquals(2, engines.size)
    }

    @Test fun phraseIsDroppedIfTheEngineComesBackTooLate() {
        val speaker = speaker(connect = false)
        speaker.warmUp()
        idle()
        engines[0].connect()
        idle()
        engines[0].alive = false
        speaker.announce("One")
        idle(20_000)
        engines[1].connect()
        idle()
        assertEquals(emptyList<String>(), engines[1].said)
    }

    @Test fun stoppedWarningIsNotSaidAfterReconnecting() {
        val speaker = speaker(connect = false)
        speaker.warmUp()
        idle()
        engines[0].connect()
        idle()
        engines[0].alive = false
        speaker.start("Earthquake", { System.currentTimeMillis() + 20_000 }, { "in $it seconds" }, { it.toString() })
        idle()
        speaker.stop()
        engines[1].connect()
        idle()
        assertEquals(emptyList<String>(), engines[1].said)
    }
}
