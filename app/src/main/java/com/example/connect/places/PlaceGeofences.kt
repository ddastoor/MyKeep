package com.example.connect.places

import android.Manifest
import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.connect.ConnectGraph
import com.example.connect.ConnectSettings
import com.example.integrations.LocationReminderManager
import com.example.integrations.NotificationChannels
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.GeofencingEvent
import com.google.android.gms.location.GeofencingRequest
import com.google.android.gms.location.LocationServices
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

object PlaceGeofences {
    const val ID_PREFIX = "place:"
    private const val REQUEST_CODE = 0x504C4143 // "PLAC"
    /** Android allows 100 geofences per app; leave room for per-note location reminders. */
    const val MAX_PLACES = 60

    fun hasForegroundLocation(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    /** Arrival alerts only fire while MyKeep is closed if "Allow all the time" is granted (Android 10+). */
    fun hasBackgroundLocation(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun pendingIntent(context: Context): PendingIntent {
        val intent = Intent(context, PlaceArrivalReceiver::class.java)
        val mutability = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
        return PendingIntent.getBroadcast(context, REQUEST_CODE, intent, PendingIntent.FLAG_UPDATE_CURRENT or mutability)
    }

    /** Replaces all place geofences with the saved places. Returns an error message, or null when it worked. */
    @SuppressLint("MissingPermission")
    suspend fun syncAll(context: Context): String? {
        val places = PlacesStore.get(context).data.value.places.take(MAX_PLACES)
        val client = LocationServices.getGeofencingClient(context)
        val pi = pendingIntent(context)
        suspendCancellableCoroutine { cont ->
            client.removeGeofences(pi)
                .addOnCompleteListener { cont.resume(Unit) }
        }
        if (places.isEmpty()) return null
        if (!hasForegroundLocation(context)) return "Allow location access so MyKeep can tell when you arrive."

        val request = GeofencingRequest.Builder()
            .setInitialTrigger(0) // Don't alert for places you're already at when they're saved.
            .apply {
                places.forEach { p ->
                    addGeofence(
                        Geofence.Builder()
                            .setRequestId(p.geofenceId)
                            .setCircularRegion(p.latitude, p.longitude, p.radiusMeters.coerceIn(75f, 2000f))
                            .setExpirationDuration(Geofence.NEVER_EXPIRE)
                            .setTransitionTypes(Geofence.GEOFENCE_TRANSITION_ENTER)
                            .setNotificationResponsiveness(60_000)
                            .build()
                    )
                }
            }
            .build()
        return suspendCancellableCoroutine { cont ->
            client.addGeofences(request, pi)
                .addOnSuccessListener { cont.resume(null) }
                .addOnFailureListener { cont.resume(it.message ?: "Couldn't turn on arrival alerts.") }
        }
    }

    @SuppressLint("MissingPermission")
    fun postArrivalNotification(context: Context, place: SavedPlace, arrival: ArrivalNote) {
        NotificationChannels.ensureCreated(context)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return

        val note = arrival.details.note
        val noteTitle = note.title.ifBlank { "Untitled note" }
        val open = PendingIntent.getActivity(
            context,
            ("arrive:" + note.id).hashCode(),
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(NotificationChannels.EXTRA_NOTE_ID, note.id)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = NotificationCompat.Builder(context, NotificationChannels.REMINDERS_CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("At ${place.name}: $noteTitle")
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(open)
            .addAction(0, "Open note", open)

        if (note.isPrivate) {
            builder.setContentText("A note in your vault is linked here. Tap to unlock it.")
        } else {
            val items = arrival.openItems
            if (items.isNotEmpty()) {
                val style = NotificationCompat.InboxStyle().setBigContentTitle("At ${place.name}: $noteTitle")
                items.take(6).forEach { style.addLine("☐ $it") }
                if (items.size > 6) style.setSummaryText("+${items.size - 6} more")
                builder.setContentText("${items.size} item(s) left: ${items.take(3).joinToString(", ")}")
                    .setStyle(style)
            } else {
                val preview = note.body.lineSequence().filter { it.isNotBlank() }.take(4).joinToString("\n")
                builder.setContentText(preview.ifBlank { arrival.reason })
                    .setStyle(NotificationCompat.BigTextStyle().bigText(preview.ifBlank { arrival.reason }))
            }
        }
        NotificationManagerCompat.from(context).notify(("arrive:" + note.id).hashCode(), builder.build())
    }
}

/** Fires when the phone enters a saved place and shows the notes that belong there. */
class PlaceArrivalReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val event = GeofencingEvent.fromIntent(intent) ?: return
        if (event.hasError() || event.geofenceTransition != Geofence.GEOFENCE_TRANSITION_ENTER) return
        val ids = event.triggeringGeofences.orEmpty().map { it.requestId }
            .filter { it.startsWith(PlaceGeofences.ID_PREFIX) }
            .map { it.removePrefix(PlaceGeofences.ID_PREFIX) }
        if (ids.isEmpty()) return

        val appContext = context.applicationContext
        val pending = goAsync()
        ConnectGraph.appScope.launch {
            try {
                val data = PlacesStore.get(appContext).data.value
                val smart = ConnectSettings(appContext).current().smartPlaceMatching
                val notes = ConnectGraph.repository(appContext).getAllNotesOnce()
                val shown = mutableSetOf<String>()
                data.places.filter { it.id in ids }.forEach { place ->
                    PlaceMatcher.notesForArrival(place, data, notes, smart)
                        .filter { shown.add(it.details.note.id) }
                        .take(5)
                        .forEach { PlaceGeofences.postArrivalNotification(appContext, place, it) }
                }
            } finally {
                pending.finish()
            }
        }
    }
}

/**
 * Android forgets geofences after a reboot or an app update. This puts back saved places and
 * the location reminders set on individual notes.
 */
class GeofenceRestoreReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val appContext = context.applicationContext
        val pending = goAsync()
        ConnectGraph.appScope.launch {
            try {
                runCatching { PlaceGeofences.syncAll(appContext) }
                val manager = LocationReminderManager(appContext)
                if (manager.hasLocationPermission()) {
                    ConnectGraph.repository(appContext).getAllNotesOnce()
                        .filter { it.note.isGeofenceActive && !it.note.isTrashed && it.note.locationLat != null && it.note.locationLng != null }
                        .forEach { d ->
                            runCatching {
                                manager.registerArrivalGeofence(
                                    noteId = d.note.id,
                                    noteTitle = d.note.title.ifBlank { "Location Note" },
                                    placeName = d.note.locationName ?: d.note.locationAddress.orEmpty(),
                                    latitude = d.note.locationLat!!,
                                    longitude = d.note.locationLng!!,
                                    radiusMeters = d.note.locationRadiusMeters,
                                )
                            }
                        }
                }
            } finally {
                pending.finish()
            }
        }
    }
}
