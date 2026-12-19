package com.example.google.docs

import com.example.data.local.MyKeepDao
import com.example.data.local.NoteWithDetails
import com.example.google.GoogleApiAuth
import com.example.google.NoteDeepLink
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import retrofit2.http.Body
import retrofit2.http.Header
import retrofit2.http.Multipart
import retrofit2.http.PATCH
import retrofit2.http.POST
import retrofit2.http.Part
import retrofit2.http.Path
import retrofit2.http.Query

data class DriveDocFile(val id: String? = null, val name: String? = null, val webViewLink: String? = null)

/** Drive's upload endpoints, used to import HTML as a Google Doc (Drive converts it). */
interface DriveDocsUploadApi {
    @Multipart
    @POST("upload/drive/v3/files")
    suspend fun create(
        @Header("Authorization") bearer: String,
        @Part metadata: MultipartBody.Part,
        @Part media: MultipartBody.Part,
        @Query("uploadType") uploadType: String = "multipart",
        @Query("fields") fields: String = "id,name,webViewLink",
    ): Response<DriveDocFile>

    @Multipart
    @PATCH("upload/drive/v3/files/{id}")
    suspend fun update(
        @Header("Authorization") bearer: String,
        @Path("id") fileId: String,
        @Part metadata: MultipartBody.Part,
        @Part media: MultipartBody.Part,
        @Query("uploadType") uploadType: String = "multipart",
        @Query("fields") fields: String = "id,name,webViewLink",
    ): Response<DriveDocFile>

    companion object {
        fun create(baseUrl: String = "https://www.googleapis.com/"): DriveDocsUploadApi =
            Retrofit.Builder()
                .baseUrl(baseUrl)
                .client(OkHttpClient.Builder().build())
                .addConverterFactory(MoshiConverterFactory.create(Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build()))
                .build()
                .create(DriveDocsUploadApi::class.java)
    }
}

data class DocsExportResult(val docId: String, val url: String, val updatedExisting: Boolean)

/**
 * "Send to Google Docs": makes a formatted Google Doc from a note, with a link back to the note,
 * and remembers the Doc so sending again updates the same Doc instead of making a copy.
 * Uses only the drive.file scope (access to files MyKeep created), through the Drive API.
 */
class GoogleDocsExport(
    private val dao: MyKeepDao,
    private val api: DriveDocsUploadApi = DriveDocsUploadApi.create(),
) {
    suspend fun send(details: NoteWithDetails, token: String): Result<DocsExportResult> = withContext(Dispatchers.IO) {
        runCatching {
            val bearer = "Bearer $token"
            val html = NoteHtml.render(details, NoteDeepLink.uriFor(details.note.id))
            val title = details.note.title.ifBlank { "MyKeep note" }
            val createJson = """{"name":${jsonString(title)},"mimeType":"$DOC_MIME"}"""
            // The type of an existing Doc can't be set again; only rename it.
            val updateJson = """{"name":${jsonString(title)}}"""
            fun metadata(json: String = createJson) = MultipartBody.Part.create(json.toRequestBody(JSON))
            fun media(): MultipartBody.Part = MultipartBody.Part.create(html.toRequestBody(HTML))

            val existing = details.note.googleDocId
            if (existing != null) {
                val res = api.update(bearer, existing, metadata(updateJson), media())
                if (res.isSuccessful) {
                    val id = res.body()?.id ?: existing
                    return@runCatching DocsExportResult(id, docUrl(id), updatedExisting = true)
                }
                // A Doc that was deleted (or that this install can't reach) gets replaced by a new one.
                if (res.code() != 404 && res.code() != 403) {
                    throw IllegalStateException(GoogleApiAuth.explainHttpError("Google Drive", res.code(), res.errorBody()?.string()))
                }
            }
            val res = api.create(bearer, metadata(), media())
            if (!res.isSuccessful) {
                throw IllegalStateException(GoogleApiAuth.explainHttpError("Google Drive", res.code(), res.errorBody()?.string()))
            }
            val id = res.body()?.id ?: throw IllegalStateException("Google Drive didn't return the new Doc.")
            dao.setGoogleDocId(details.note.id, id)
            DocsExportResult(id, docUrl(id), updatedExisting = false)
        }
    }

    companion object {
        const val DOC_MIME = "application/vnd.google-apps.document"
        private val JSON = "application/json; charset=UTF-8".toMediaType()
        private val HTML = "text/html; charset=UTF-8".toMediaType()

        fun docUrl(docId: String) = "https://docs.google.com/document/d/$docId/edit"

        private fun jsonString(s: String): String = buildString {
            append('"')
            s.forEach { c ->
                when (c) {
                    '"' -> append("\\\"")
                    '\\' -> append("\\\\")
                    '\n' -> append("\\n")
                    '\r' -> append("\\r")
                    '\t' -> append("\\t")
                    else -> if (c < ' ') append(String.format("\\u%04x", c.code)) else append(c)
                }
            }
            append('"')
        }
    }
}
