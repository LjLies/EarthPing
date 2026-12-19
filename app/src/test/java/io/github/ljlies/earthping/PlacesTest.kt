package io.github.ljlies.earthping

import android.view.View
import android.widget.Button
import android.widget.EditText
import io.github.ljlies.earthping.geo.LatLng
import io.github.ljlies.earthping.ui.LocationActivity
import io.github.ljlies.earthping.ui.MainActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/** Watched places: the top buttons show what's saved; Save only with a change; Cancel reverts. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PlacesTest {
    @Test fun myLocationRefreshesWithoutReplacingDraft() {
        val prefs = Prefs(RuntimeEnvironment.getApplication()).apply {
            onboardingDone = true
            disclaimerShown = true
            manualLocationEnabled = false
        }
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val a = controller.get()
        a.selectTab(R.id.tab_places)
        val button = a.findViewById<Button>(R.id.edit_my_location)
        assertEquals(a.getString(R.string.location_auto_summary), button.text.toString())
        val field = a.findViewById<EditText>(R.id.name)
        field.setText("Miyako")
        button.performClick()
        assertEquals(LocationActivity::class.java.name, shadowOf(a).nextStartedActivity.component!!.className)
        controller.pause()
        prefs.manualLocation = LatLng(35.677, 139.764)
        prefs.manualLocationName = "Tokyo"
        prefs.manualLocationEnabled = true
        controller.resume()
        assertEquals(a.getString(R.string.location_manual_summary, "Tokyo"), button.text.toString())
        assertEquals("Miyako", field.text.toString())
        controller.pause()
        prefs.manualLocationEnabled = false
        controller.resume()
        assertEquals(a.getString(R.string.location_auto_summary), button.text.toString())
    }

    @Test fun draftAndSave() {
        val app = RuntimeEnvironment.getApplication()
        Prefs(app).apply {
            onboardingDone = true; disclaimerShown = true
            userDecoys = listOf(Place("Miyako", 39.64, 141.95))
        }
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        a.findViewById<View>(R.id.tab_places).performClick()
        ShadowLooper.idleMainLooper()
        val save = a.findViewById<Button>(R.id.save)
        val clear = a.findViewById<Button>(R.id.clear)
        val slot1 = a.findViewById<Button>(R.id.slot1)
        fun field(id: Int) = a.findViewById<EditText>(id)

        assertFalse("nothing to save yet", save.isEnabled)
        assertEquals("Miyako", slot1.text.toString())

        field(R.id.name).setText("Tonosí")
        field(R.id.lat).setText("7.41")
        field(R.id.lon).setText("-80.45")
        assertTrue(save.isEnabled)
        assertEquals("the saved name stays on top until Save", "Miyako", slot1.text.toString())

        clear.performClick() // Cancel
        assertEquals("Miyako", field(R.id.name).text.toString())
        assertFalse(save.isEnabled)

        field(R.id.name).setText("Tonosí")
        field(R.id.lat).setText("7.41")
        field(R.id.lon).setText("-80.45")
        save.performClick()
        assertEquals("Tonosí", slot1.text.toString())
        assertFalse(save.isEnabled)
        assertEquals("Tonosí", Prefs(app).userDecoys.first().name)
    }
}
