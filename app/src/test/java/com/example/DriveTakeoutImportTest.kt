package com.example

import com.example.google.drive.DriveTakeoutFile
import com.example.google.drive.DriveTakeoutImport
import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class DriveTakeoutImportTest {
    private val requests = mutableListOf<okhttp3.Request>()
    private val zipBytes = ByteArray(700_000) { (it % 251).toByte() }

    private val client = OkHttpClient.Builder().addInterceptor(Interceptor { chain ->
        val req = chain.request()
        requests += req
        val body = if (req.url.queryParameter("alt") == "media") {
            zipBytes.toResponseBody("application/zip".toMediaType())
        } else {
            """{"files":[{"id":"other","name":"photos.zip","size":"10","modifiedTime":"2026-12-18T10:00:00Z"},
               {"id":"t1","name":"takeout-20261219T000000Z-001.zip","size":"${zipBytes.size}","modifiedTime":"2026-12-19T10:00:00Z"}]}"""
                .toResponseBody("application/json".toMediaType())
        }
        Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK").body(body).build()
    }).build()

    @Test
    fun `lists Takeout archives first and downloads with progress`() = runTest {
        val drive = DriveTakeoutImport(client)
        val files = drive.list("tok", "take'out")
        assertEquals(listOf("t1", "other"), files.map { it.id })
        val q = requests.first().url.queryParameter("q")!!
        assertTrue(q.contains("trashed = false") && q.contains("application/zip") && q.contains("name contains 'takeout'"))
        assertEquals("Bearer tok", requests.first().header("Authorization"))

        val dest = File.createTempFile("takeout", ".zip")
        val progress = mutableListOf<Pair<Long, Long>>()
        drive.download("tok", files.first(), dest) { done, total -> progress += done to total }
        assertEquals(zipBytes.size.toLong(), dest.length())
        assertEquals(zipBytes.size.toLong() to zipBytes.size.toLong(), progress.last())
        assertTrue(progress.size > 1)
        dest.delete()
        assertEquals("1.5 MB", DriveTakeoutImport.formatSize(1_500_000))
        assertTrue(DriveTakeoutFile("j", "Keep.json", 1, "").isJson)
    }
}
