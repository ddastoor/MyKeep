package com.example.google.gmail

import android.net.Uri
import com.example.google.GoogleApiAuth
import com.example.google.GoogleAuthResult
import com.example.google.GoogleScopes
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import okhttp3.OkHttpClient
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.Query

data class GmailMessageRef(val id: String? = null, val threadId: String? = null)
data class GmailMessageList(val messages: List<GmailMessageRef>? = null)

interface GmailApi {
    @GET("gmail/v1/users/me/messages")
    suspend fun search(
        @Header("Authorization") bearer: String,
        @Query("q") query: String,
        @Query("maxResults") maxResults: Int = 1,
    ): Response<GmailMessageList>

    companion object {
        fun create(baseUrl: String = "https://gmail.googleapis.com/"): GmailApi =
            Retrofit.Builder()
                .baseUrl(baseUrl)
                .client(OkHttpClient.Builder().build())
                .addConverterFactory(MoshiConverterFactory.create(Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build()))
                .build()
                .create(GmailApi::class.java)
    }
}

/** A link back to the email a note was captured from. */
data class EmailSource(val url: String, val label: String, val exactThread: Boolean)

/**
 * Keeps a link to the Gmail thread when an email (or text selected in one) is shared to MyKeep.
 * With "Find the exact email" on, MyKeep asks the Gmail API for the message that matches and links
 * its thread; otherwise it links a Gmail search for the email's subject or first words, which
 * finds the same email in one tap.
 */
object GmailCapture {
    const val GMAIL_PACKAGE = "com.google.android.gm"

    fun isFromGmail(referrerHost: String?, callingPackage: String?): Boolean =
        referrerHost == GMAIL_PACKAGE || callingPackage == GMAIL_PACKAGE

    /** The Gmail search that finds the email: its subject if known, otherwise its first words. */
    fun searchQuery(subject: String?, text: String?): String? {
        val cleanSubject = subject?.trim()?.removePrefix("Fwd:")?.removePrefix("Re:")?.trim()?.takeIf { it.isNotBlank() }
        if (cleanSubject != null) return "subject:\"${cleanSubject.replace("\"", "")}\""
        val words = text.orEmpty()
            .replace(Regex("https?://\\S+"), " ")
            .replace("\"", " ")
            .split(Regex("\\s+"))
            .filter { it.isNotBlank() }
            .take(8)
        return if (words.size >= 3) "\"${words.joinToString(" ")}\"" else null
    }

    fun searchUrl(query: String): String = "https://mail.google.com/mail/u/0/#search/" + Uri.encode(query)

    fun threadUrl(threadId: String): String = "https://mail.google.com/mail/u/0/#all/$threadId"

    fun label(subject: String?): String =
        "Gmail" + (subject?.trim()?.takeIf { it.isNotBlank() }?.let { ": ${it.take(60)}" } ?: "")

    /**
     * Works out the link for a capture. Tries the Gmail API only when [lookupThread] is on and access
     * was already granted (never shows a sign-in screen from a share).
     */
    suspend fun resolve(
        context: android.content.Context,
        subject: String?,
        text: String?,
        lookupThread: Boolean,
        api: GmailApi = GmailApi.create(),
    ): EmailSource? {
        val query = searchQuery(subject, text) ?: return EmailSource(
            url = "https://mail.google.com/mail/u/0/#inbox", label = label(subject), exactThread = false,
        )
        if (lookupThread) {
            val auth = GoogleApiAuth.request(context, listOf(GoogleScopes.GMAIL_READONLY))
            if (auth is GoogleAuthResult.Token) {
                val threadId = runCatching {
                    api.search("Bearer ${auth.accessToken}", "$query newer_than:2y").body()?.messages?.firstOrNull()?.threadId
                }.getOrNull()
                if (!threadId.isNullOrBlank()) return EmailSource(threadUrl(threadId), label(subject), exactThread = true)
            }
        }
        return EmailSource(searchUrl(query), label(subject), exactThread = false)
    }
}
