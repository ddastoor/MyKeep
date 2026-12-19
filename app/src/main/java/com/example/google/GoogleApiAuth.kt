package com.example.google

import android.app.Activity
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/** OAuth scopes used by the Google app integrations. Each feature asks only for its own. */
object GoogleScopes {
    const val TASKS = "https://www.googleapis.com/auth/tasks"
    /** Creating a Google Doc goes through Drive's import, which only needs per-file access. */
    const val DRIVE_FILE = "https://www.googleapis.com/auth/drive.file"
    /** Finding the Gmail thread a shared snippet came from. */
    const val GMAIL_READONLY = "https://www.googleapis.com/auth/gmail.readonly"
}

/** The result of asking Google for an access token. */
sealed class GoogleAuthResult {
    data class Token(val accessToken: String) : GoogleAuthResult()
    /** Google needs to show its consent screen first; launch this and call [GoogleApiAuth.tokenFromConsent]. */
    data class NeedsConsent(val pendingIntent: PendingIntent) : GoogleAuthResult()
    data class Failed(val message: String) : GoogleAuthResult()
}

/**
 * Gets OAuth access tokens for Google APIs through Google Play services' AuthorizationClient.
 * Works without an Activity once the user has granted the scopes, so background sync can use it;
 * if consent is still needed it returns [GoogleAuthResult.NeedsConsent] instead of showing UI.
 */
object GoogleApiAuth {

    suspend fun request(context: Context, scopes: List<String>): GoogleAuthResult =
        suspendCancellableCoroutine { cont ->
            runCatching {
                val request = AuthorizationRequest.Builder()
                    .setRequestedScopes(scopes.map { Scope(it) })
                    .build()
                Identity.getAuthorizationClient(context)
                    .authorize(request)
                    .addOnSuccessListener { result ->
                        val pending = result.pendingIntent
                        val token = result.accessToken
                        cont.resume(
                            when {
                                result.hasResolution() && pending != null -> GoogleAuthResult.NeedsConsent(pending)
                                !token.isNullOrBlank() -> GoogleAuthResult.Token(token)
                                else -> GoogleAuthResult.Failed("Google didn't return an access token.")
                            }
                        )
                    }
                    .addOnFailureListener { err ->
                        cont.resume(GoogleAuthResult.Failed(describe(err.localizedMessage)))
                    }
            }.onFailure { err ->
                if (cont.isActive) cont.resume(GoogleAuthResult.Failed(describe(err.localizedMessage)))
            }
        }

    fun tokenFromConsent(activity: Activity, data: Intent?): String? =
        runCatching {
            Identity.getAuthorizationClient(activity).getAuthorizationResultFromIntent(data).accessToken
        }.getOrNull()

    private fun describe(raw: String?): String = when {
        raw == null -> "Google sign-in isn't available on this device."
        raw.contains("API has not been used", ignoreCase = true) ||
            raw.contains("is disabled", ignoreCase = true) -> "This Google API isn't turned on for MyKeep yet."
        else -> raw
    }

    /** Explains an HTTP error from a Google API in words a user can act on. */
    fun explainHttpError(api: String, code: Int, body: String?): String = when {
        code == 401 -> "Google sign-in expired. Try again."
        code == 403 && body.orEmpty().contains("SERVICE_DISABLED") ->
            "The $api API isn't turned on in MyKeep's Google Cloud project yet."
        code == 403 && body.orEmpty().contains("insufficient", ignoreCase = true) ->
            "MyKeep doesn't have permission for $api yet. Try again and allow access."
        code == 429 -> "Google is rate-limiting $api. Try again in a minute."
        else -> "$api error $code"
    }
}
