package com.example.integrations

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.launch
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.CoroutineScope
import com.example.data.local.NoteEntity
import com.example.data.local.MyKeepDatabase
import android.Manifest
import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Geocoder
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.GeofencingEvent
import com.google.android.gms.location.GeofencingRequest
import com.google.android.gms.location.LocationServices
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.coroutines.resume

object NotificationChannels {
    const val REMINDERS_CHANNEL_ID = "mykeep_reminders"
    const val EXTRA_NOTE_ID = "extra_note_id"
    const val EXTRA_NOTE_TITLE = "extra_note_title"
    const val EXTRA_PLACE_NAME = "extra_place_name"
    const val EXTRA_BODY_PREVIEW = "extra_body_preview"

    fun ensureCreated(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                REMINDERS_CHANNEL_ID,
                context.getString(R.string.channel_reminders_name),
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = context.getString(R.string.channel_reminders_desc)
            }
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(channel)
        }
    }

    @SuppressLint("MissingPermission")
    fun postReminderNotification(
        context: Context,
        noteId: String,
        title: String,
        contentText: String,
        isLocationArrival: Boolean,
        withDoneAction: Boolean = false,
    ) {
        ensureCreated(context)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }

        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_NOTE_ID, noteId)
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            noteId.hashCode(),
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(context, REMINDERS_CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(contentText)
            .setStyle(NotificationCompat.BigTextStyle().bigText(contentText))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(if (isLocationArrival) NotificationCompat.CATEGORY_NAVIGATION else NotificationCompat.CATEGORY_REMINDER)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .apply {
                // Notes with a "when done" action: Done archives or starts the self-destruct countdown.
                if (withDoneAction) addAction(0, "Done", WhenDoneRunner.actionIntent(context, WhenDoneRunner.ACTION_DONE, noteId))
                // Nag mode: "Done, stop reminding" on reminders that repeat every 10 minutes.
                if (!isLocationArrival) com.example.power.NagMode.addStopAction(this, context, noteId)
                // Snooze: 1 hour, this evening (until 5 pm), tomorrow morning. Not for arrivals at a place.
                if (!isLocationArrival) {
                    SnoozeReceiver.buttonLabels(withDoneAction).forEach { o ->
                        addAction(0, SnoozeReceiver.shortLabel(o), SnoozeReceiver.actionIntent(context, noteId, o))
                    }
                }
            }
            .build()

        NotificationManagerCompat.from(context).notify(noteId.hashCode(), notification)
    }
}

class GeofenceBroadcastReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val geofencingEvent = GeofencingEvent.fromIntent(intent)
        val noteId = intent.getStringExtra(NotificationChannels.EXTRA_NOTE_ID)
        val noteTitle = intent.getStringExtra(NotificationChannels.EXTRA_NOTE_TITLE).orEmpty()
        val placeName = intent.getStringExtra(NotificationChannels.EXTRA_PLACE_NAME).orEmpty()

        val triggeredByGeofence = geofencingEvent != null &&
            !geofencingEvent.hasError() &&
            geofencingEvent.geofenceTransition == Geofence.GEOFENCE_TRANSITION_ENTER

        val directTriggerNoteId = if (triggeredByGeofence) {
            geofencingEvent?.triggeringGeofences?.firstOrNull()?.requestId ?: noteId
        } else {
            noteId
        }

        if (directTriggerNoteId.isNullOrBlank()) return

        val header = if (placeName.isNotBlank()) "Arrived at $placeName" else "Location Reminder Arrived"
        postRespectingVault(context, directTriggerNoteId, isLocationArrival = true) { note ->
            // Prefer the note's current title over the one baked in when the reminder was set.
            val title = note?.title?.takeIf { it.isNotBlank() } ?: noteTitle
            header to (if (title.isNotBlank()) "Note: $title" else "Tap to open your location note in MyKeep.")
        }
    }
}

/**
 * Posts a reminder only after checking the note's *current* state: trashed or deleted notes get no
 * notification, and notes locked in the vault show a generic text, because the title and preview
 * captured when the reminder was scheduled would otherwise appear on the lock screen.
 */
internal fun BroadcastReceiver.postRespectingVault(
    context: Context,
    noteId: String,
    isLocationArrival: Boolean,
    content: (NoteEntity?) -> Pair<String, String>,
) {
    val appContext = context.applicationContext
    suspend fun post() {
        val note = runCatching {
            MyKeepDatabase.getInstance(appContext).dao().getNoteByIdOnce(noteId)?.note
        }.getOrNull()
        if (note?.isTrashed == true) return
        val (title, text) = if (note?.isPrivate == true) {
            (if (isLocationArrival) content(null).first else "Vault reminder") to
                "A locked note has a reminder. Unlock MyKeep to read it."
        } else {
            content(note)
        }
        NotificationChannels.postReminderNotification(
            context = appContext,
            noteId = noteId,
            title = title,
            contentText = text,
            isLocationArrival = isLocationArrival,
            withDoneAction = note != null && note.whenDone != null && note.doneAt == null,
        )
        if (!isLocationArrival) com.example.power.NagMode.onReminderFired(appContext, noteId)
    }
    // goAsync() is null when onReceive is called directly (not via a broadcast); then post inline.
    val pending: BroadcastReceiver.PendingResult? = goAsync()
    if (pending == null) {
        runBlocking { post() }
        return
    }
    CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
        try {
            post()
        } finally {
            pending.finish()
        }
    }
}

class ReminderBroadcastReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val noteId = intent.getStringExtra(NotificationChannels.EXTRA_NOTE_ID) ?: return
        val noteTitle = intent.getStringExtra(NotificationChannels.EXTRA_NOTE_TITLE).orEmpty().ifBlank { "MyKeep Reminder" }
        val preview = intent.getStringExtra(NotificationChannels.EXTRA_BODY_PREVIEW).orEmpty().ifBlank { "Tap to read your note." }
        postRespectingVault(context, noteId, isLocationArrival = false) { note ->
            val title = note?.title?.takeIf { it.isNotBlank() } ?: noteTitle
            val body = note?.body?.trim()?.take(140)?.takeIf { it.isNotBlank() } ?: preview
            title to body
        }
    }
}

data class ResolvedLocation(
    val displayName: String,
    val address: String,
    val latitude: Double,
    val longitude: Double,
)

class LocationReminderManager(private val context: Context) {

    fun hasLocationPermission(): Boolean {
        val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        return fine || coarse
    }

    /**
     * Parses direct "lat, lng" coordinates or geocodes a street address into GPS coordinates.
     */
    suspend fun resolveAddressOrCoordinates(input: String): ResolvedLocation? = withContext(Dispatchers.IO) {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return@withContext null

        val coordMatch = Regex("^(-?\\d+(?:\\.\\d+)?)\\s*,\\s*(-?\\d+(?:\\.\\d+)?)$").find(trimmed)
        if (coordMatch != null) {
            val lat = coordMatch.groupValues[1].toDoubleOrNull()
            val lng = coordMatch.groupValues[2].toDoubleOrNull()
            if (lat != null && lng != null && lat in -90.0..90.0 && lng in -180.0..180.0) {
                return@withContext ResolvedLocation(
                    displayName = String.format(Locale.US, "%.4f, %.4f", lat, lng),
                    address = trimmed,
                    latitude = lat,
                    longitude = lng,
                )
            }
        }

        if (!Geocoder.isPresent()) return@withContext null
        runCatching {
            val geocoder = Geocoder(context, Locale.getDefault())
            @Suppress("DEPRECATION")
            val results = geocoder.getFromLocationName(trimmed, 1)
            val first = results?.firstOrNull() ?: return@runCatching null
            val formattedAddress = first.getAddressLine(0) ?: trimmed
            ResolvedLocation(
                displayName = first.featureName?.takeIf { it.isNotBlank() } ?: trimmed,
                address = formattedAddress,
                latitude = first.latitude,
                longitude = first.longitude,
            )
        }.getOrNull()
    }

    @SuppressLint("MissingPermission")
    suspend fun fetchCurrentLocation(): ResolvedLocation? {
        if (!hasLocationPermission()) return null
        return suspendCancellableCoroutine { cont ->
            val client = LocationServices.getFusedLocationProviderClient(context)
            client.lastLocation
                .addOnSuccessListener { loc ->
                    if (loc != null) {
                        cont.resume(
                            ResolvedLocation(
                                displayName = "Current Location",
                                address = String.format(Locale.US, "%.5f, %.5f", loc.latitude, loc.longitude),
                                latitude = loc.latitude,
                                longitude = loc.longitude,
                            )
                        )
                    } else {
                        cont.resume(null)
                    }
                }
                .addOnFailureListener {
                    cont.resume(null)
                }
        }
    }

    @SuppressLint("MissingPermission")
    suspend fun registerArrivalGeofence(
        noteId: String,
        noteTitle: String,
        placeName: String,
        latitude: Double,
        longitude: Double,
        radiusMeters: Float = 150f,
    ): Result<String> {
        if (!hasLocationPermission()) {
            return Result.failure(SecurityException("Location permission is required to monitor GPS arrival."))
        }
        return suspendCancellableCoroutine { cont ->
            val geofence = Geofence.Builder()
                .setRequestId(noteId)
                .setCircularRegion(latitude, longitude, radiusMeters.coerceIn(50f, 2000f))
                .setExpirationDuration(Geofence.NEVER_EXPIRE)
                .setTransitionTypes(Geofence.GEOFENCE_TRANSITION_ENTER)
                .build()

            val request = GeofencingRequest.Builder()
                .setInitialTrigger(GeofencingRequest.INITIAL_TRIGGER_ENTER)
                .addGeofence(geofence)
                .build()

            val intent = Intent(context, GeofenceBroadcastReceiver::class.java).apply {
                putExtra(NotificationChannels.EXTRA_NOTE_ID, noteId)
                putExtra(NotificationChannels.EXTRA_NOTE_TITLE, noteTitle)
                putExtra(NotificationChannels.EXTRA_PLACE_NAME, placeName)
            }
            val pendingIntent = PendingIntent.getBroadcast(
                context,
                noteId.hashCode(),
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
            )

            LocationServices.getGeofencingClient(context)
                .addGeofences(request, pendingIntent)
                .addOnSuccessListener {
                    cont.resume(Result.success("GPS arrival alert active (${radiusMeters.toInt()}m radius)"))
                }
                .addOnFailureListener { exc ->
                    cont.resume(Result.failure(exc))
                }
        }
    }

    fun removeArrivalGeofence(noteId: String) {
        runCatching {
            LocationServices.getGeofencingClient(context).removeGeofences(listOf(noteId))
        }
    }

    fun scheduleTimeReminder(
        noteId: String,
        noteTitle: String,
        bodyPreview: String,
        triggerAtMillis: Long,
    ) {
        NotificationChannels.ensureCreated(context)
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val intent = Intent(context, ReminderBroadcastReceiver::class.java).apply {
            putExtra(NotificationChannels.EXTRA_NOTE_ID, noteId)
            putExtra(NotificationChannels.EXTRA_NOTE_TITLE, noteTitle)
            putExtra(NotificationChannels.EXTRA_BODY_PREVIEW, bodyPreview)
        }
        val pendingIntent = PendingIntent.getBroadcast(
            context,
            noteId.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        alarmManager.set(AlarmManager.RTC_WAKEUP, triggerAtMillis, pendingIntent)
    }

    fun cancelTimeReminder(noteId: String) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val intent = Intent(context, ReminderBroadcastReceiver::class.java)
        val pendingIntent = PendingIntent.getBroadcast(
            context,
            noteId.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        alarmManager.cancel(pendingIntent)
    }
}
