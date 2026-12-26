package io.github.ljlies.earthping.ui

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import io.github.ljlies.earthping.Place
import io.github.ljlies.earthping.Prefs
import io.github.ljlies.earthping.R
import io.github.ljlies.earthping.WatchedPlace
import io.github.ljlies.earthping.service.ListenerService

/** One editor for My location, a new watch and an existing watch. Search previews a draft until Save. */
class LocationActivity : AppCompatActivity() {
    companion object {
        private const val WATCH = "watched_place_id"
        fun watched(context: Context, id: String?) =
            Intent(context, LocationActivity::class.java).putExtra(WATCH, id.orEmpty())
    }

    private lateinit var prefs: Prefs
    private lateinit var editor: PlaceEditor
    private lateinit var save: Button
    private val watchId by lazy { intent.getStringExtra(WATCH) }

    override fun onCreateOptionsMenu(menu: android.view.Menu): Boolean {
        if (!Tv.isTv(this)) menu.add(R.string.save).apply {
            (save.parent as? android.view.ViewGroup)?.removeView(save)
            actionView = save
            setShowAsAction(android.view.MenuItem.SHOW_AS_ACTION_ALWAYS)
        }
        return true
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_location)
        prefs = Prefs(this)
        val watches = prefs.watchedPlaces
        val existing = watches.firstOrNull { it.id == watchId }
        val personal = watchId == null
        val title = when {
            personal -> getString(R.string.my_location)
            existing != null -> existing.place.name
            else -> getString(R.string.add_place)
        }
        setTitle(title)
        supportActionBar?.setDisplayHomeAsUpEnabled(!Tv.isTv(this))
        val current = if (personal) {
            prefs.manualLocation?.takeIf { prefs.manualLocationEnabled }?.let {
                Place(prefs.manualLocationName ?: title, it.lat, it.lon)
            } ?: prefs.lastLocation()?.first?.copy(name = title)
        } else existing?.place
        val controls = if (personal) null else WatchControls(this, existing)
        val number = if (existing == null) watches.size + 1 else watches.indexOf(existing) + 1
        editor = PlaceEditor(this, findViewById(android.R.id.content), {
            if (personal) title else getString(R.string.place_n, number)
        }) { editor.show(it) }
        // Material's full-screen dialog: X and Save at the top. A TV keeps labelled buttons
        // below the form, where the remote reaches them.
        if (Tv.isTv(this)) {
            save = findViewById(R.id.save)
            findViewById<View>(R.id.editor_actions).visibility = View.VISIBLE
            findViewById<View>(R.id.clear).setOnClickListener { onBackPressedDispatcher.onBackPressed() }
        } else {
            for (id in listOf(R.id.clear, R.id.save)) findViewById<View>(id).let { (it.parent as android.view.ViewGroup).removeView(it) }
            save = MaterialButton(this, null, com.google.android.material.R.attr.borderlessButtonStyle).apply {
                id = R.id.save
                setText(R.string.save)
            }
            supportActionBar?.setHomeAsUpIndicator(R.drawable.ic_close)
            supportActionBar?.setHomeActionContentDescription(android.R.string.cancel)
        }
        editor.show(current)
        val initial = editor.state
        savedInstanceState?.getString("draftName")?.let { name ->
            val point = savedInstanceState.getDoubleArray("draftPoint")
            editor.show(point?.let { Place(name, it[0], it[1]) }, name)
        }
        val initialRules = controls?.state
        val back = object : OnBackPressedCallback(false) {
            override fun handleOnBackPressed() {
                val dialog = MaterialAlertDialogBuilder(this@LocationActivity)
                    .setTitle(R.string.unsaved_place)
                    .setNegativeButton(R.string.discard_place) { _, _ -> finish() }
                    .setNeutralButton(android.R.string.cancel, null)
                if (save.isEnabled) dialog.setPositiveButton(R.string.save) { _, _ -> save.performClick() }
                dialog.show()
            }
        }
        onBackPressedDispatcher.addCallback(this, back)
        fun updateDraft() {
            back.isEnabled = editor.state != initial || controls?.state != initialRules
            supportActionBar?.subtitle = if (back.isEnabled) getString(R.string.unsaved_place) else null

            val point = editor.read()
            val valid = controls == null || controls.read() != null
            save.isEnabled = point != null && valid
            editor.preview(point, controls?.radiusKm ?: 0)
        }
        controls?.watch(::updateDraft)
        editor.watch(::updateDraft)
        updateDraft()
        editor.state.second?.let(editor::frame)

        findViewById<TextView>(R.id.location_state).apply {
            visibility = if (personal) View.VISIBLE else View.GONE
            setText(if (prefs.manualLocationEnabled) R.string.location_state_manual else R.string.location_state_auto)
        }
        findViewById<View>(R.id.location_description).visibility = if (personal) View.VISIBLE else View.GONE
        findViewById<Button>(R.id.use_detected).apply {
            visibility = if (personal && prefs.manualLocationEnabled) View.VISIBLE else View.GONE
            setOnClickListener {
                prefs.manualLocationEnabled = false
                done(R.string.location_auto_summary)
            }
        }
        if (existing != null) findViewById<View>(R.id.remove_place).apply {
            visibility = View.VISIBLE
            setOnClickListener {
                // By its saved name, whatever the draft says
                MaterialAlertDialogBuilder(this@LocationActivity)
                    .setTitle(getString(R.string.remove_place_question, existing.place.name))
                    .setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton(R.string.remove_place) { _, _ ->
                        prefs.watchedPlaces = prefs.watchedPlaces.filterNot { it.id == existing.id }
                        ListenerService.refresh(this@LocationActivity)
                        finish()
                    }.show()
            }
        }
        save.setOnClickListener {
            val point = editor.read() ?: return@setOnClickListener
            if (personal) {
                prefs.manualLocation = point.latLng
                prefs.manualLocationName = point.name
                prefs.manualLocationEnabled = true
            } else {
                val rules = controls?.read() ?: return@setOnClickListener
                val radius = controls.radiusKm
                val latest = prefs.watchedPlaces.toMutableList()
                if (watchId == "") {
                    latest += WatchedPlace(point, radiusKm = radius, rules = rules,
                        requireEarlyWarning = controls.requireEarlyWarning)
                } else {
                    val index = latest.indexOfFirst { it.id == watchId }
                    if (index < 0) {
                        Toast.makeText(this, R.string.place_not_saved, Toast.LENGTH_SHORT).show()
                        finish()
                        return@setOnClickListener
                    }
                    latest[index] = latest[index].copy(place = point, radiusKm = radius, rules = rules,
                        requireEarlyWarning = controls.requireEarlyWarning)
                }
                prefs.watchedPlaces = latest
            }
            done(R.string.saved)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        val (name, point) = editor.state
        outState.putString("draftName", name)
        point?.let { outState.putDoubleArray("draftPoint", doubleArrayOf(it.lat, it.lon)) }
    }

    private fun done(message: Int) {
        ListenerService.refresh(this)
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
        finish()
    }

    override fun onStart() { super.onStart(); editor.onStart() }
    override fun onResume() { super.onResume(); editor.onResume() }
    override fun onPause() { super.onPause(); editor.onPause() }
    override fun onStop() { super.onStop(); editor.onStop() }
    override fun onDestroy() { editor.onDestroy(); super.onDestroy() }
    override fun onLowMemory() { super.onLowMemory(); editor.onLowMemory() }
    override fun onSupportNavigateUp(): Boolean { onBackPressedDispatcher.onBackPressed(); return true }
}
