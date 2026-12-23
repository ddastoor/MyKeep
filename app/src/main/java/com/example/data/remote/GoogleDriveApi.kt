package com.example.data.remote

import com.squareup.moshi.JsonClass
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.ResponseBody
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.Multipart
import retrofit2.http.PATCH
import retrofit2.http.POST
import retrofit2.http.Part
import retrofit2.http.Path
import retrofit2.http.Query
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import java.util.concurrent.TimeUnit

@JsonClass(generateAdapter = true)
data class GoogleUserInfoResponse(
    val email: String? = null,
)

@JsonClass(generateAdapter = true)
data class DriveFileListResponse(
    val files: List<DriveFileItem> = emptyList(),
    val nextPageToken: String? = null,
)

@JsonClass(generateAdapter = true)
data class DriveFileItem(
    val id: String,
    val name: String,
    val modifiedTime: String? = null,
    val size: String? = null,
)

interface GoogleDriveApi {
    @GET("oauth2/v3/userinfo")
    suspend fun getUserInfo(
        @Header("Authorization") bearerToken: String,
    ): Response<GoogleUserInfoResponse>

    @GET("drive/v3/files")
    suspend fun listFiles(
        @Header("Authorization") bearerToken: String,
        @Query("spaces") spaces: String = "appDataFolder",
        @Query("q") query: String = "name = 'mykeep_vault.json' and trashed = false",
        @Query("fields") fields: String = "files(id,name,modifiedTime,size)",
    ): Response<DriveFileListResponse>

    /** One page of a file search; pass the previous page's nextPageToken to get the next. */
    @GET("drive/v3/files")
    suspend fun listFilesPage(
        @Header("Authorization") bearerToken: String,
        @Query("q") query: String,
        @Query("pageToken") pageToken: String? = null,
        @Query("spaces") spaces: String = "appDataFolder",
        @Query("fields") fields: String = "nextPageToken,files(id,name,modifiedTime,size)",
        @Query("pageSize") pageSize: Int = 1000,
    ): Response<DriveFileListResponse>

    @GET("drive/v3/files/{fileId}")
    suspend fun downloadFile(
        @Header("Authorization") bearerToken: String,
        @Path("fileId") fileId: String,
        @Query("alt") alt: String = "media",
    ): Response<ResponseBody>

    @Multipart
    @POST("upload/drive/v3/files")
    suspend fun createMultipartFile(
        @Header("Authorization") bearerToken: String,
        @Query("uploadType") uploadType: String = "multipart",
        @Part metadata: MultipartBody.Part,
        @Part media: MultipartBody.Part,
    ): Response<DriveFileItem>

    @PATCH("upload/drive/v3/files/{fileId}")
    suspend fun updateFileMedia(
        @Header("Authorization") bearerToken: String,
        @Path("fileId") fileId: String,
        @Query("uploadType") uploadType: String = "media",
        @Body content: RequestBody,
    ): Response<DriveFileItem>

    @DELETE("drive/v3/files/{fileId}")
    suspend fun deleteFile(
        @Header("Authorization") bearerToken: String,
        @Path("fileId") fileId: String,
    ): Response<Unit>

    companion object {
        const val DRIVE_APPDATA_SCOPE = "https://www.googleapis.com/auth/drive.appdata"
        const val DRIVE_FILE_SCOPE = "https://www.googleapis.com/auth/drive.file"

        fun create(baseUrl: String = "https://www.googleapis.com/"): GoogleDriveApi {
            val moshi = Moshi.Builder()
                .addLast(KotlinJsonAdapterFactory())
                .build()
            val client = OkHttpClient.Builder()
                .connectTimeout(20, TimeUnit.SECONDS)
                .readTimeout(30, TimeUnit.SECONDS)
                .writeTimeout(30, TimeUnit.SECONDS)
                .callTimeout(60, TimeUnit.SECONDS)
                .retryOnConnectionFailure(true)
                .build()
            return Retrofit.Builder()
                .baseUrl(baseUrl)
                .client(client)
                .addConverterFactory(MoshiConverterFactory.create(moshi))
                .build()
                .create(GoogleDriveApi::class.java)
        }

        fun filePart(partName: String, file: java.io.File, mimeType: String): MultipartBody.Part {
            val type = mimeType.ifBlank { "application/octet-stream" }.toMediaType()
            return MultipartBody.Part.createFormData(partName, null, file.asRequestBody(type))
        }

        fun jsonPart(partName: String, json: String): MultipartBody.Part {
            val body = json.toRequestBody("application/json; charset=utf-8".toMediaType())
            return MultipartBody.Part.createFormData(partName, null, body)
        }
    }
}
