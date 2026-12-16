package io.github.ljlies.earthping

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
}
