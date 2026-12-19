package com.example.google.tasks

import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import okhttp3.OkHttpClient
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.PATCH
import retrofit2.http.POST
import retrofit2.http.Path
import retrofit2.http.Query

data class TaskListDto(val id: String? = null, val title: String = "")
data class TaskListsPage(val items: List<TaskListDto>? = null, val nextPageToken: String? = null)

/** A Google Task. Null fields are left out of requests, so a PATCH only changes what is set. */
data class TaskDto(
    val id: String? = null,
    val title: String? = null,
    val notes: String? = null,
    /** "needsAction" or "completed". */
    val status: String? = null,
    /** RFC 3339; Google keeps only the date part. */
    val due: String? = null,
    val updated: String? = null,
    val deleted: Boolean? = null,
    val hidden: Boolean? = null,
)

data class TasksPage(val items: List<TaskDto>? = null, val nextPageToken: String? = null)

/** The parts of the Google Tasks REST API (v1) that MyKeep uses. */
interface GoogleTasksApi {
    @GET("tasks/v1/users/@me/lists")
    suspend fun listTaskLists(
        @Header("Authorization") bearer: String,
        @Query("maxResults") maxResults: Int = 100,
        @Query("pageToken") pageToken: String? = null,
    ): Response<TaskListsPage>

    @POST("tasks/v1/users/@me/lists")
    suspend fun createTaskList(@Header("Authorization") bearer: String, @Body list: TaskListDto): Response<TaskListDto>

    @GET("tasks/v1/lists/{list}/tasks")
    suspend fun listTasks(
        @Header("Authorization") bearer: String,
        @Path("list") listId: String,
        @Query("showCompleted") showCompleted: Boolean = true,
        @Query("showHidden") showHidden: Boolean = true,
        @Query("showDeleted") showDeleted: Boolean = false,
        @Query("maxResults") maxResults: Int = 100,
        @Query("pageToken") pageToken: String? = null,
    ): Response<TasksPage>

    @POST("tasks/v1/lists/{list}/tasks")
    suspend fun insertTask(
        @Header("Authorization") bearer: String,
        @Path("list") listId: String,
        @Body task: TaskDto,
    ): Response<TaskDto>

    @PATCH("tasks/v1/lists/{list}/tasks/{task}")
    suspend fun patchTask(
        @Header("Authorization") bearer: String,
        @Path("list") listId: String,
        @Path("task") taskId: String,
        @Body task: TaskDto,
    ): Response<TaskDto>

    @DELETE("tasks/v1/lists/{list}/tasks/{task}")
    suspend fun deleteTask(
        @Header("Authorization") bearer: String,
        @Path("list") listId: String,
        @Path("task") taskId: String,
    ): Response<Unit>

    companion object {
        const val STATUS_DONE = "completed"
        const val STATUS_OPEN = "needsAction"

        fun create(baseUrl: String = "https://tasks.googleapis.com/"): GoogleTasksApi {
            val moshi = Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build()
            return Retrofit.Builder()
                .baseUrl(baseUrl)
                .client(OkHttpClient.Builder().build())
                .addConverterFactory(MoshiConverterFactory.create(moshi))
                .build()
                .create(GoogleTasksApi::class.java)
        }
    }
}
