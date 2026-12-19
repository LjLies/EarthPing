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
    private val watchId by lazy { intent.getStringExtra(WATCH) }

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
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        val current = if (personal) {
            prefs.manualLocation?.takeIf { prefs.manualLocationEnabled }?.let {
                Place(prefs.manualLocationName ?: title, it.lat, it.lon)
            } ?: prefs.lastLocation()?.first?.copy(name = title)
        } else existing?.place
        val number = if (existing == null) watches.size + 1 else watches.indexOf(existing) + 1
        editor = PlaceEditor(this, findViewById(android.R.id.content), {
            if (personal) title else getString(R.string.place_n, number)
        }) { editor.show(it, getString(R.string.location_hint)) }
        val save = findViewById<Button>(R.id.save)
        fun fields() = listOf(R.id.name, R.id.lat, R.id.lon).map {
            findViewById<TextView>(it).text.toString()
        }
        editor.show(current, getString(R.string.location_hint))
        val initial = fields()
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
            back.isEnabled = fields() != initial
            findViewById<TextView>(R.id.slot_hint).setText(
                if (back.isEnabled) R.string.unsaved_place else R.string.location_hint)

            val point = (editor.read() as? PlaceEditor.Read.Ok)?.place
            save.isEnabled = point != null
            editor.setMarkers(listOfNotNull(point))
        }
        editor.watch(::updateDraft)
        updateDraft()
        current?.let { editor.map.moveTo(it.latLng, 8.0) }

        findViewById<TextView>(R.id.location_state).apply {
            visibility = if (personal) View.VISIBLE else View.GONE
            setText(if (prefs.manualLocationEnabled) R.string.location_state_manual else R.string.location_state_auto)
        }
        findViewById<View>(R.id.location_description).visibility = if (personal) View.VISIBLE else View.GONE
        findViewById<Button>(R.id.clear).apply {
            if (personal && prefs.manualLocationEnabled) {
                setText(R.string.use_detected_location)
                setOnClickListener {
                    prefs.manualLocationEnabled = false
                    done(R.string.location_auto_summary)
                }
            } else {
                setText(android.R.string.cancel)
                setOnClickListener { finish() }
            }
        }
        save.setOnClickListener {
            val point = (editor.read() as? PlaceEditor.Read.Ok)?.place ?: return@setOnClickListener
            if (personal) {
                prefs.manualLocation = point.latLng
                prefs.manualLocationName = point.name
                prefs.manualLocationEnabled = true
            } else {
                val latest = prefs.watchedPlaces.toMutableList()
                if (watchId == "") {
                    latest += WatchedPlace(point)
                } else {
                    val index = latest.indexOfFirst { it.id == watchId }
                    if (index < 0) {
                        Toast.makeText(this, R.string.place_not_saved, Toast.LENGTH_SHORT).show()
                        finish()
                        return@setOnClickListener
                    }
                    latest[index] = latest[index].copy(place = point)
                }
                prefs.watchedPlaces = latest
            }
            done(R.string.saved)
        }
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
