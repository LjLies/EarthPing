package io.github.ljlies.earthping

import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import io.github.ljlies.earthping.geo.LatLng
import io.github.ljlies.earthping.ui.LocationActivity
import io.github.ljlies.earthping.ui.MainActivity
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PlacesTest {
    private fun prefs() = Prefs(RuntimeEnvironment.getApplication()).apply {
        onboardingDone = true
        disclaimerShown = true
        serviceEnabled = false
    }

    @Test fun myLocationRefreshesOnReturn() {
        val prefs = prefs()
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val a = controller.get()
        a.selectTab(R.id.tab_places)
        val button = a.findViewById<View>(R.id.edit_my_location)
        val summary = a.findViewById<TextView>(R.id.my_location_summary)
        assertEquals(a.getString(R.string.location_auto_summary), summary.text.toString())
        button.performClick()
        assertEquals(LocationActivity::class.java.name, shadowOf(a).nextStartedActivity.component!!.className)
        controller.pause()
        prefs.manualLocation = LatLng(35.677, 139.764)
        prefs.manualLocationName = "Tokyo"
        prefs.manualLocationEnabled = true
        controller.resume()
        assertEquals(a.getString(R.string.location_manual_summary, "Tokyo"), summary.text.toString())
        controller.pause()
        prefs.manualLocationEnabled = false
        controller.resume()
        assertEquals(a.getString(R.string.location_auto_summary), summary.text.toString())
    }

    @Test
    @Config(qualifiers = "w360dp-h720dp")
    fun closeAndSaveAreAtTheTopAndClosingNeverSwitchesToDetection() {
        val prefs = prefs()
        prefs.manualLocation = LatLng(35.677, 139.764)
        prefs.manualLocationEnabled = true
        val personal = Robolectric.buildActivity(LocationActivity::class.java).setup().get()
        val intent = LocationActivity.watched(RuntimeEnvironment.getApplication(), null)
        val watch = Robolectric.buildActivity(LocationActivity::class.java, intent).setup().get()
        for (editor in listOf(personal, watch)) {
            assertNull(editor.findViewById<View>(R.id.clear))
            assertEquals(editor.getString(R.string.save), editor.findViewById<Button>(R.id.save).text.toString())
        }
        assertEquals(View.GONE, watch.findViewById<View>(R.id.use_detected).visibility)
        personal.onSupportNavigateUp()
        assertTrue(personal.isFinishing)
        assertTrue(prefs.manualLocationEnabled)
        val again = Robolectric.buildActivity(LocationActivity::class.java).setup().get()
        val detect = again.findViewById<Button>(R.id.use_detected)
        assertEquals(View.VISIBLE, detect.visibility)
        detect.performClick()
        assertFalse(prefs.manualLocationEnabled)
        val automatic = Robolectric.buildActivity(LocationActivity::class.java).setup().get()
        assertEquals(View.GONE, automatic.findViewById<View>(R.id.use_detected).visibility)
    }

    private fun phonePlaces(): Pair<MainActivity, LinearLayout> {
        val main = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        main.selectTab(R.id.tab_places)
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        return main to main.findViewById(R.id.watched_list)
    }

    private fun touch(view: View, action: Int, dy: Float) {
        val e = android.view.MotionEvent.obtain(0, 0, action, 5f, 5f + dy, 0)
        view.dispatchTouchEvent(e)
        e.recycle()
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp")
    fun phoneDragsByTheHandleOrALongPressAndHidesArrows() {
        val prefs = prefs()
        prefs.userDecoys = List(3) { Place("P$it", it * 5.0, 0.0) }
        val (_, list) = phonePlaces()
        fun names() = prefs.watchedPlaces.map { it.place.name }
        val row = list.getChildAt(0)
        val grip = row.findViewById<View>(R.id.reorder)
        assertEquals(View.VISIBLE, grip.visibility)
        assertEquals(View.GONE, row.findViewById<View>(R.id.move_down).visibility)
        val step = list.getChildAt(1).top - row.top
        assertTrue(step > 0)

        touch(grip, android.view.MotionEvent.ACTION_DOWN, 0f)
        touch(grip, android.view.MotionEvent.ACTION_MOVE, step * 1.2f)
        assertEquals(listOf("P0", "P1", "P2"), names())
        touch(grip, android.view.MotionEvent.ACTION_UP, step * 1.2f)
        assertEquals(listOf("P1", "P0", "P2"), names())
        assertSame(row, list.getChildAt(1))

        // A cancelled touch changes nothing
        touch(grip, android.view.MotionEvent.ACTION_DOWN, 0f)
        touch(grip, android.view.MotionEvent.ACTION_MOVE, step * 1.2f)
        touch(grip, android.view.MotionEvent.ACTION_CANCEL, 0f)
        assertEquals(listOf("P1", "P0", "P2"), names())

        org.robolectric.shadows.ShadowLooper.idleMainLooper(1, java.util.concurrent.TimeUnit.SECONDS)
        val first = list.getChildAt(0).findViewById<View>(R.id.edit_place)
        touch(first, android.view.MotionEvent.ACTION_DOWN, 0f)
        first.performLongClick()
        touch(first, android.view.MotionEvent.ACTION_MOVE, step * 5f)
        touch(first, android.view.MotionEvent.ACTION_UP, step * 5f)
        assertEquals(listOf("P0", "P2", "P1"), names())
    }

    @Test fun screenReaderCanReorder() {
        val prefs = prefs()
        prefs.userDecoys = listOf(Place("A", 0.0, 0.0), Place("B", 2.0, 2.0))
        val (_, list) = phonePlaces()
        fun actions(i: Int) = list.getChildAt(i).findViewById<View>(R.id.edit_place)
            .createAccessibilityNodeInfo().actionList.map { it.id }
        assertTrue(R.id.move_down in actions(0) && R.id.move_up !in actions(0))
        assertTrue(R.id.move_up in actions(1) && R.id.move_down !in actions(1))
        list.getChildAt(1).findViewById<View>(R.id.edit_place).performAccessibilityAction(R.id.move_up, null)
        assertEquals(listOf("B", "A"), prefs.watchedPlaces.map { it.place.name })
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun connectionCheckSliderSaves() {
        val prefs = prefs()
        val main = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        main.selectTab(R.id.tab_settings)
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        val settings = main.supportFragmentManager.fragments
            .filterIsInstance<io.github.ljlies.earthping.ui.SettingsFragment>().single()
        settings.scrollToPreference("heartbeat_min")
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        val slider = main.findViewById<com.google.android.material.slider.Slider>(R.id.slider)
        assertEquals(5f, slider.value)
        slider.requestFocus()
        slider.onKeyDown(android.view.KeyEvent.KEYCODE_DPAD_CENTER, android.view.KeyEvent(0, 23))
        slider.onKeyDown(android.view.KeyEvent.KEYCODE_DPAD_RIGHT, android.view.KeyEvent(0, 22))
        assertEquals(slider.value.toInt(), prefs.heartbeatMinutes)
        assertTrue(prefs.heartbeatMinutes > 5)
    }

    @Test fun addFourthReorderAndEditByIdOnTv() {
        shadowOf(RuntimeEnvironment.getApplication().packageManager).setSystemFeature(
            android.content.pm.PackageManager.FEATURE_LEANBACK, true)
        val prefs = prefs()
        prefs.userDecoys = List(3) { Place("Old $it", it * 5.0, 0.0) }
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val main = controller.get()
        main.selectTab(R.id.tab_places)
        val list = main.findViewById<LinearLayout>(R.id.watched_list)
        assertEquals(3, list.childCount)
        main.findViewById<View>(R.id.add_place_inline).performClick()
        controller.pause()
        val add = Robolectric.buildActivity(LocationActivity::class.java, shadowOf(main).nextStartedActivity).setup().get()
        val save = add.findViewById<Button>(R.id.save)
        assertFalse(save.isEnabled)
        add.findViewById<EditText>(R.id.name).setText("Tonosí")
        add.findViewById<View>(R.id.coordinates).performClick()
        val dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog
        val ok = dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE)
        dialog.findViewById<EditText>(R.id.lat)!!.setText("91")
        dialog.findViewById<EditText>(R.id.lon)!!.setText("-80.45")
        ok.performClick()
        assertTrue(dialog.isShowing)
        assertFalse(save.isEnabled)
        dialog.findViewById<EditText>(R.id.lat)!!.setText("7.4123456")
        ok.performClick()
        assertTrue(save.isEnabled)
        save.performClick()
        controller.resume()
        assertEquals(4, list.childCount)
        val added = prefs.watchedPlaces.last()
        assertEquals(Place("Tonosí", 7.4123456, -80.45), added.place)
        assertFalse(list.getChildAt(3).findViewById<Button>(R.id.move_down).isEnabled)
        val fourth = list.getChildAt(3)
        assertEquals(View.GONE, fourth.findViewById<View>(R.id.reorder).visibility)
        assertEquals(View.VISIBLE, fourth.findViewById<View>(R.id.move_up).visibility)
        fourth.findViewById<Button>(R.id.move_up).performClick()
        assertSame(fourth, list.getChildAt(2))
        assertEquals(added, prefs.watchedPlaces[2])
        list.getChildAt(2).findViewById<View>(R.id.edit_place).performClick()
        val edit = Robolectric.buildActivity(LocationActivity::class.java, shadowOf(main).nextStartedActivity).setup().get()
        edit.findViewById<EditText>(R.id.name).apply {
            setText("Panama")
            onEditorAction(android.view.inputmethod.EditorInfo.IME_ACTION_DONE)
        }
        assertEquals(added, prefs.watchedPlaces[2])
        edit.findViewById<Button>(R.id.save).performClick()
        assertEquals(added.copy(place = added.place.copy(name = "Panama")), prefs.watchedPlaces[2])
        assertFalse(prefs.manualLocationEnabled)
    }

    @Test fun removalRequiresConfirmation() {
        val prefs = prefs()
        val entry = WatchedPlace(Place("Miyako", 39.64, 141.95))
        prefs.watchedPlaces = listOf(entry)
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        a.selectTab(R.id.tab_places)
        val list = a.findViewById<LinearLayout>(R.id.watched_list)
        assertNull(list.getChildAt(0).findViewById<View>(R.id.remove_place))
        val intent = LocationActivity.watched(RuntimeEnvironment.getApplication(), entry.id)
        val editor = Robolectric.buildActivity(LocationActivity::class.java, intent).setup().get()
        editor.findViewById<EditText>(R.id.name).setText("Changed")
        editor.findViewById<View>(R.id.remove_place).performClick()
        assertEquals(entry, prefs.watchedPlaces.single())
        val dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog
        dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick()
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        assertTrue(prefs.watchedPlaces.isEmpty())
        assertTrue(editor.isFinishing)
        // Nothing to remove for My location or a new place
        for (other in listOf(null, LocationActivity.watched(RuntimeEnvironment.getApplication(), null))) {
            val a = Robolectric.buildActivity(LocationActivity::class.java, other).setup().get()
            assertEquals(View.GONE, a.findViewById<View>(R.id.remove_place).visibility)
        }
    }

    @Test fun backOffersSaveWithoutOverwritingUntilConfirmed() {
        val prefs = prefs()
        val entry = WatchedPlace(Place("Miyako", 39.64, 141.95))
        prefs.watchedPlaces = listOf(entry)
        val intent = LocationActivity.watched(RuntimeEnvironment.getApplication(), entry.id)
        val a = Robolectric.buildActivity(LocationActivity::class.java, intent).setup().get()
        a.findViewById<EditText>(R.id.name).setText("Changed")
        a.onBackPressedDispatcher.onBackPressed()
        assertFalse(a.isFinishing)
        assertEquals(entry, prefs.watchedPlaces.single())
        val dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog
        dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick()
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        assertEquals("Changed", prefs.watchedPlaces.single().place.name)
    }

    @Test fun searchActionLeavesTheDraftUnsaved() {
        val prefs = prefs()
        val intent = LocationActivity.watched(RuntimeEnvironment.getApplication(), null)
        val a = Robolectric.buildActivity(LocationActivity::class.java, intent).setup().get()
        val search = a.findViewById<EditText>(R.id.name)
        search.requestFocus()
        search.setText("Tokyo")
        search.onEditorAction(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH)
        assertFalse(search.hasFocus())
        assertTrue(prefs.watchedPlaces.isEmpty())
    }

    @Test @Config(sdk = [30]) // newer versions wait for a geocoding service
    fun failedSearchKeepsTheSavedPlace() {
        val prefs = prefs()
        val entry = WatchedPlace(Place("Miyako", 39.64, 141.95))
        prefs.watchedPlaces = listOf(entry)
        org.robolectric.shadows.ShadowGeocoder.setIsPresent(true)
        val intent = LocationActivity.watched(RuntimeEnvironment.getApplication(), entry.id)
        val a = Robolectric.buildActivity(LocationActivity::class.java, intent).setup().get()
        val save = a.findViewById<Button>(R.id.save)
        val name = a.findViewById<EditText>(R.id.name)
        val magnifier = a.findViewById<View>(com.google.android.material.R.id.text_input_end_icon)
        fun coordinates() = a.findViewById<TextView>(R.id.coordinates).text.toString()

        name.setText("Nowhere")
        magnifier.performClick()
        assertFalse(save.isEnabled) // not while looking: the new name isn't this point's
        for (i in 1..100) { Thread.sleep(20); org.robolectric.shadows.ShadowLooper.idleMainLooper(); if (save.isEnabled) break }
        assertEquals("Miyako", name.text.toString())
        assertEquals("39.64000, 141.95000", coordinates())
        assertTrue(save.isEnabled)

        // Typing during a search ends it, and is a rename again
        magnifier.performClick()
        assertFalse(save.isEnabled)
        name.setText("Miyako port")
        assertTrue(save.isEnabled)
        assertEquals("39.64000, 141.95000", coordinates())
        save.performClick()
        assertEquals(entry.copy(place = entry.place.copy(name = "Miyako port")), prefs.watchedPlaces.single())
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE) @Config(qualifiers = "w360dp-h640dp")
    fun sliderStaysPutWhenTheMessageChanges() = sliderStaysPut(1f)

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE) @Config(qualifiers = "el-w320dp-h640dp")
    fun sliderStaysPutWithLargeText() = sliderStaysPut(2f)

    private fun sliderStaysPut(fontScale: Float) {
        RuntimeEnvironment.setFontScale(fontScale)
        val prefs = prefs()
        val entry = WatchedPlace(Place("Miyako", 39.64, 141.95), radiusKm = 100,
            rules = io.github.ljlies.earthping.alert.QuakeRules(3, 4.0))
        prefs.watchedPlaces = listOf(entry)
        val intent = LocationActivity.watched(RuntimeEnvironment.getApplication(), entry.id)
        val a = Robolectric.buildActivity(LocationActivity::class.java, intent).setup().get()
        val radius = a.findViewById<com.google.android.material.slider.Slider>(R.id.radius)
        val message = a.findViewById<TextView>(R.id.save_error)
        fun place(): List<Int> {
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
            val bar = message.parent as View
            assertTrue("message ${message.height}, room ${bar.height}", message.height in 1..bar.height)
            return IntArray(2).also(radius::getLocationInWindow).toList() + radius.height + bar.height
        }
        val before = place()
        radius.value = 0f
        assertEquals(a.getString(R.string.watch_need_radius), message.text.toString())
        assertEquals(before, place())
        radius.value = 10f
        assertEquals(before, place())
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE) @Config(qualifiers = "w360dp-h640dp")
    fun wholeFormFitsASmallPhone() {
        val prefs = prefs()
        val entry = WatchedPlace(Place("Miyako", 39.64, 141.95))
        prefs.watchedPlaces = listOf(entry)
        val intent = LocationActivity.watched(RuntimeEnvironment.getApplication(), entry.id)
        val a = Robolectric.buildActivity(LocationActivity::class.java, intent).setup().get()
        val scroll = a.findViewById<android.view.ViewGroup>(R.id.editor_scroll)
        assertTrue("form ${scroll.getChildAt(0).height}, room ${scroll.height}", scroll.getChildAt(0).height <= scroll.height)
    }

    @Test fun remoteChoosesAThresholdFromADialog() {
        shadowOf(RuntimeEnvironment.getApplication().packageManager).setSystemFeature(
            android.content.pm.PackageManager.FEATURE_LEANBACK, true)
        val prefs = prefs()
        val entry = WatchedPlace(Place("Miyako", 39.64, 141.95))
        prefs.watchedPlaces = listOf(entry)
        val intent = LocationActivity.watched(RuntimeEnvironment.getApplication(), entry.id)
        val a = Robolectric.buildActivity(LocationActivity::class.java, intent).setup().get()
        val shaking = a.findViewById<TextView>(R.id.shaking)
        assertTrue(shaking.requestFocus())
        for (action in 0..1) a.dispatchKeyEvent(android.view.KeyEvent(action, android.view.KeyEvent.KEYCODE_DPAD_CENTER))
        val dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog
        shadowOf(dialog.listView).performItemClick(4)
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        assertFalse(dialog.isShowing)
        a.findViewById<Button>(R.id.save).performClick()
        assertEquals(5, prefs.watchedPlaces.single().rules.minMmi)
    }

    @Test fun draftSurvivesRotation() {
        val prefs = prefs()
        val entry = WatchedPlace(Place("Miyako", 39.64, 141.95))
        prefs.watchedPlaces = listOf(entry)
        val intent = LocationActivity.watched(RuntimeEnvironment.getApplication(), entry.id)
        val c = Robolectric.buildActivity(LocationActivity::class.java, intent).setup()
        c.get().findViewById<com.google.android.material.slider.Slider>(R.id.radius).value = 10f
        c.get().findViewById<android.widget.AutoCompleteTextView>(R.id.epicentre).setText("M5.0+", false)
        c.recreate()
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        val a = c.get()
        a.findViewById<Button>(R.id.save).performClick()
        val watch = prefs.watchedPlaces.single()
        assertEquals(50, watch.radiusKm)
        assertEquals(5.0, watch.rules.minMagnitude!!, 0.0)
    }

    @Test fun closeAsksBeforeDiscardingChanges() {
        val prefs = prefs()
        val entry = WatchedPlace(Place("Miyako", 39.64, 141.95))
        prefs.watchedPlaces = listOf(entry)
        val intent = LocationActivity.watched(RuntimeEnvironment.getApplication(), entry.id)
        val a = Robolectric.buildActivity(LocationActivity::class.java, intent).setup().get()
        a.findViewById<EditText>(R.id.name).setText("Changed")
        a.onSupportNavigateUp()
        assertFalse(a.isFinishing)
        val dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog
        dialog.getButton(android.content.DialogInterface.BUTTON_NEGATIVE).performClick()
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        assertTrue(a.isFinishing)
        assertEquals(entry, prefs.watchedPlaces.single())
    }

    @Test fun watchRulesAreDraftsUntilSavedAndDoNotApplyToMyLocation() {
        val prefs = prefs()
        val entry = WatchedPlace(Place("Tokyo", 35.677, 139.764))
        prefs.watchedPlaces = listOf(entry)
        val intent = LocationActivity.watched(RuntimeEnvironment.getApplication(), entry.id)
        val a = Robolectric.buildActivity(LocationActivity::class.java, intent).setup().get()
        val save = a.findViewById<Button>(R.id.save)
        val hint = a.findViewById<TextView>(R.id.save_error)
        assertSame(a.findViewById<View>(R.id.editor_actions), hint.parent.parent)
        fun select(id: Int, value: Int) {
            val view = a.findViewById<android.widget.AutoCompleteTextView>(id)
            view.setText(view.adapter.getItem(value).toString(), false)
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
        }
        select(R.id.shaking, 0)
        assertFalse(save.isEnabled)
        assertEquals(View.VISIBLE, hint.visibility)
        assertEquals(a.getString(R.string.watch_choose_rule), hint.text.toString())
        select(R.id.epicentre, 10)
        select(R.id.epicentre, 11)
        assertFalse(save.isEnabled)
        assertEquals(a.getString(R.string.watch_need_radius), hint.text.toString())
        val radius = a.findViewById<com.google.android.material.slider.Slider>(R.id.radius)
        radius.value = 10f
        assertTrue(save.isEnabled)
        assertEquals(a.getString(R.string.feed_rule_hint), hint.text.toString())
        radius.value = 0f
        assertFalse(save.isEnabled)
        assertEquals(View.VISIBLE, hint.visibility)
        assertEquals(a.getString(R.string.watch_need_radius), hint.text.toString())
        radius.value = 10f
        assertTrue(save.isEnabled)
        assertEquals(entry, prefs.watchedPlaces.single())
        save.performClick()
        val watch = prefs.watchedPlaces.single()
        assertEquals(50, watch.radiusKm)
        assertEquals(entry.id, watch.id)
        assertNull(watch.rules.minMmi)
        assertEquals(5.0, watch.rules.minMagnitude!!, 0.0)
        val personal = Robolectric.buildActivity(LocationActivity::class.java).setup().get()
        assertEquals(View.GONE, personal.findViewById<View>(R.id.watch_settings).visibility)
        assertEquals(View.GONE, personal.findViewById<View>(R.id.editor_actions).visibility)
    }
}
