package com.example.capture

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.example.ai.AiKeyCipher
import com.example.domain.CaptureAppend
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.net.URI
import java.net.URLEncoder
import java.security.KeyStore
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

enum class ImageSearchEngine { FREE, GOOGLE }

data class WebImageResult(
    val id: String,
    val title: String,
    val imageUrl: String,
    val thumbnailUrl: String,
    val pageUrl: String,
    val source: String,
    val attribution: String,
    val width: Int = 0,
    val height: Int = 0,
    val provider: String = "openverse",
)

data class WebImageSearchResponse(
    val results: List<WebImageResult>,
    val hasMore: Boolean,
    val notice: String? = null,
)

data class DownloadedWebImage(
    val result: WebImageResult,
    val file: File,
    val mimeType: String,
    val caption: String,
)

data class WebImageHttpReply(
    val code: Int,
    val body: ByteArray,
    val contentType: String = "",
)

fun interface WebImageHttp {
    fun request(method: String, url: String, headers: Map<String, String>, jsonBody: String?): WebImageHttpReply
}

/**
 * Hardware-backed Android Keystore AES-GCM cipher for local search API keys.
 * Does not require a biometric prompt on every image search, while keeping the key encrypted at rest
 * on this device only (never synced to Drive or exported in backups).
 */
object LocalKeystoreCipher : AiKeyCipher {
    private const val ALIAS = "mykeep_web_image_search_key"
    private const val PROVIDER = "AndroidKeyStore"

    private fun keyStore() = KeyStore.getInstance(PROVIDER).apply { load(null) }

    private fun secretKey(create: Boolean): SecretKey? {
        (keyStore().getKey(ALIAS, null) as? SecretKey)?.let { return it }
        if (!create) return null
        val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER).apply { init(spec) }.generateKey()
    }

    override fun encrypt(plain: ByteArray): Pair<ByteArray, ByteArray>? = runCatching {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, secretKey(create = true))
        c.iv to c.doFinal(plain)
    }.getOrNull()

    override fun decrypt(iv: ByteArray, data: ByteArray): ByteArray? = runCatching {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, secretKey(create = false) ?: return null, GCMParameterSpec(128, iv))
        c.doFinal(data)
    }.getOrNull()

    override fun reset() {
        runCatching { keyStore().deleteEntry(ALIAS) }
    }
}

/** Device-local storage for the optional Serper.dev Google Images API key (encrypted at rest). */
class WebImageKeyStore(
    private val prefs: SharedPreferences,
    private val cipher: AiKeyCipher = LocalKeystoreCipher,
) {
    companion object {
        private const val PREFS_NAME = "mykeep_web_image_search"
        private const val KEY_IV = "serper_iv"
        private const val KEY_DATA = "serper_data"
        private const val KEY_FALLBACK = "serper_plain_fallback"

        fun create(context: Context): WebImageKeyStore =
            WebImageKeyStore(context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE))
    }

    fun getGoogleImagesKey(): String {
        val ivB64 = prefs.getString(KEY_IV, null)
        val dataB64 = prefs.getString(KEY_DATA, null)
        if (!ivB64.isNullOrBlank() && !dataB64.isNullOrBlank()) {
            val plain = runCatching {
                cipher.decrypt(Base64.decode(ivB64, Base64.NO_WRAP), Base64.decode(dataB64, Base64.NO_WRAP))
            }.getOrNull()
            if (plain != null) return String(plain, Charsets.UTF_8).trim()
        }
        return prefs.getString(KEY_FALLBACK, null)?.trim().orEmpty()
    }

    fun setGoogleImagesKey(rawKey: String) {
        val clean = rawKey.trim()
        if (clean.isEmpty()) {
            clearGoogleImagesKey()
            return
        }
        val sealed = cipher.encrypt(clean.toByteArray(Charsets.UTF_8))
        prefs.edit().apply {
            if (sealed != null) {
                putString(KEY_IV, Base64.encodeToString(sealed.first, Base64.NO_WRAP))
                putString(KEY_DATA, Base64.encodeToString(sealed.second, Base64.NO_WRAP))
                remove(KEY_FALLBACK)
            } else {
                remove(KEY_IV)
                remove(KEY_DATA)
                putString(KEY_FALLBACK, clean)
            }
        }.apply()
    }

    fun clearGoogleImagesKey() {
        prefs.edit().remove(KEY_IV).remove(KEY_DATA).remove(KEY_FALLBACK).apply()
    }
}

internal const val WEB_IMAGE_USER_AGENT = "MyKeep/1.71 (https://github.com/ddastoor/MyKeep)"
internal const val WEB_IMAGE_ACCEPT = "image/webp,image/png,image/jpeg,image/gif,image/*;q=0.8"

/**
 * Shared Coil image loader configuration for remote web image previews.
 * Wikimedia (`thumb.wikimedia.org` / `upload.wikimedia.org`) rejects Coil's default `okhttp`
 * User-Agent with HTTP 403; attaching MyKeep's compliant User-Agent fixes thumbnails app-wide.
 */
object WebImageLoader {
    private val installed = AtomicBoolean(false)

    private val okHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .followRedirects(true)
            .addInterceptor { chain ->
                val req = chain.request()
                val next = req.newBuilder()
                    .header("User-Agent", WEB_IMAGE_USER_AGENT)
                    .header("Accept", WEB_IMAGE_ACCEPT)
                    .build()
                chain.proceed(next)
            }
            .build()
    }

    /** Installs the app-wide Coil ImageLoader once so every remote AsyncImage sends MyKeep's User-Agent. */
    fun installCoilImageLoader(context: Context) {
        if (!installed.compareAndSet(false, true)) return
        val appCtx = context.applicationContext
        coil.Coil.setImageLoader(
            coil.ImageLoader.Builder(appCtx)
                .okHttpClient(okHttpClient)
                .crossfade(true)
                .build(),
        )
    }

    /** Builds a Coil ImageRequest with explicit User-Agent & Accept headers for remote web images. */
    fun imageRequest(context: Context, url: String): coil.request.ImageRequest =
        coil.request.ImageRequest.Builder(context)
            .data(url)
            .addHeader("User-Agent", WEB_IMAGE_USER_AGENT)
            .addHeader("Accept", WEB_IMAGE_ACCEPT)
            .crossfade(true)
            .build()

    /** Ordered distinct candidate http(s) URLs to attempt when loading a preview or full-screen view. */
    fun candidateUrls(item: WebImageResult, preferFullRes: Boolean): List<String> {
        val ordered = if (preferFullRes) listOf(item.imageUrl, item.thumbnailUrl) else listOf(item.thumbnailUrl, item.imageUrl)
        return ordered.map { it.trim() }.filter { CaptureAppend.isAllowedImageUrl(it) }.distinct()
    }
}

/**
 * Web Image Search engine (1:1 mirror of web/src/domain/webImages.ts):
 * - Free built-in search using Openverse + Wikimedia Commons / Wikipedia (zero setup, no key).
 * - Optional Google Images via Serper.dev (BYOK free 2,500 searches).
 * - Direct OkHttp local image download into app-private files for offline viewing + Drive sync.
 */
object WebImageSearch {
    private const val MAX_DOWNLOAD_BYTES = 12 * 1024 * 1024
    private const val USER_AGENT = WEB_IMAGE_USER_AGENT

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    val okHttp: WebImageHttp = WebImageHttp { method, url, headers, jsonBody ->
        val builder = Request.Builder().url(url).header("User-Agent", USER_AGENT)
        headers.forEach { (k, v) -> builder.header(k, v) }
        if (method.equals("POST", ignoreCase = true)) {
            builder.post((jsonBody ?: "{}").toRequestBody("application/json; charset=utf-8".toMediaType()))
        } else {
            builder.get()
        }
        client.newCall(builder.build()).execute().use { resp ->
            val bytes = resp.body?.bytes() ?: ByteArray(0)
            WebImageHttpReply(resp.code, bytes, resp.header("Content-Type").orEmpty())
        }
    }

    @Volatile
    var http: WebImageHttp = okHttp

    fun googleImagesBrowserUrl(query: String): String {
        val q = query.trim()
        return if (q.isEmpty()) "https://images.google.com/"
        else "https://www.google.com/search?tbm=isch&q=${URLEncoder.encode(q, "UTF-8")}"
    }

    private fun hostOf(url: String): String =
        runCatching { URI(url).host.orEmpty().removePrefix("www.") }.getOrDefault("")

    suspend fun searchSerperGoogleImages(query: String, apiKey: String, page: Int = 1): WebImageSearchResponse =
        withContext(Dispatchers.IO) {
            val q = query.trim()
            if (q.isEmpty()) return@withContext WebImageSearchResponse(emptyList(), false)
            val key = apiKey.trim()
            if (key.isEmpty()) throw IllegalStateException("Add a free Serper.dev API key to search Google Images directly.")
            val body = JSONObject().put("q", q).put("num", 20).put("page", page.coerceAtLeast(1)).toString()
            val reply = http.request("POST", "https://google.serper.dev/images", mapOf("X-API-KEY" to key), body)
            when (reply.code) {
                401, 403 -> throw IllegalStateException("Your Google Images (Serper) key was rejected. Check the key and try again.")
                429 -> throw IllegalStateException("Your Google Images (Serper) key reached its limit. Try Free web search or check your quota.")
                !in 200..299 -> throw IllegalStateException("Google Images search failed (HTTP ${reply.code}).")
            }
            val root = JSONObject(String(reply.body, Charsets.UTF_8))
            val arr = root.optJSONArray("images")
            val seen = mutableSetOf<String>()
            val results = mutableListOf<WebImageResult>()
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val imageUrl = o.optString("imageUrl").trim()
                    val thumbRaw = o.optString("thumbnailUrl").trim()
                    val thumb = if (CaptureAppend.isAllowedImageUrl(thumbRaw)) thumbRaw else imageUrl
                    if (!CaptureAppend.isAllowedImageUrl(imageUrl) || !seen.add(imageUrl)) continue
                    val link = o.optString("link").trim()
                    val source = o.optString("source").trim().ifEmpty { hostOf(link.ifEmpty { imageUrl }).ifEmpty { "Google Images" } }
                    results += WebImageResult(
                        id = "g-$page-$i-${imageUrl.takeLast(24)}",
                        title = o.optString("title").trim().ifEmpty { source },
                        imageUrl = imageUrl,
                        thumbnailUrl = thumb,
                        pageUrl = if (CaptureAppend.isAllowedImageUrl(link)) link else imageUrl,
                        source = source,
                        attribution = source,
                        width = o.optInt("imageWidth", 0),
                        height = o.optInt("imageHeight", 0),
                        provider = "google",
                    )
                }
            }
            WebImageSearchResponse(results, hasMore = results.size >= 12 && page < 5)
        }

    private data class ProviderSlice(val results: List<WebImageResult>, val hasMore: Boolean, val rateLimited: Boolean = false)

    private fun searchOpenverseSync(query: String, page: Int): ProviderSlice {
        val enc = URLEncoder.encode(query, "UTF-8")
        val url = "https://api.openverse.org/v1/images/?q=$enc&page=${page.coerceAtLeast(1)}&page_size=16&mature=false"
        val reply = runCatching { http.request("GET", url, emptyMap(), null) }.getOrNull() ?: return ProviderSlice(emptyList(), false)
        if (reply.code == 429) return ProviderSlice(emptyList(), false, rateLimited = true)
        if (reply.code !in 200..299) return ProviderSlice(emptyList(), false)
        val root = runCatching { JSONObject(String(reply.body, Charsets.UTF_8)) }.getOrNull() ?: return ProviderSlice(emptyList(), false)
        val arr = root.optJSONArray("results") ?: return ProviderSlice(emptyList(), false)
        val results = mutableListOf<WebImageResult>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val rawUrl = o.optString("url").trim()
            val rawThumb = o.optString("thumbnail").trim()
            val cleanUrl = when {
                CaptureAppend.isAllowedImageUrl(rawUrl) -> rawUrl
                CaptureAppend.isAllowedImageUrl(rawThumb) -> rawThumb
                else -> continue
            }
            val cleanThumb = if (CaptureAppend.isAllowedImageUrl(rawThumb)) rawThumb else cleanUrl
            val source = o.optString("source").trim().ifEmpty { o.optString("provider").trim().ifEmpty { "Openverse" } }
            val landing = o.optString("foreign_landing_url").trim()
            results += WebImageResult(
                id = "ov-${o.optString("id").ifEmpty { cleanUrl }}",
                title = o.optString("title").trim().ifEmpty { query },
                imageUrl = cleanUrl,
                thumbnailUrl = cleanThumb,
                pageUrl = if (CaptureAppend.isAllowedImageUrl(landing)) landing else cleanUrl,
                source = source,
                attribution = o.optString("attribution").trim().ifEmpty { o.optString("creator").trim().ifEmpty { source } },
                width = o.optInt("width", 0),
                height = o.optInt("height", 0),
                provider = "openverse",
            )
        }
        val pageCount = root.optInt("page_count", 1)
        return ProviderSlice(results, hasMore = page < pageCount && results.isNotEmpty())
    }

    private fun searchWikimediaSync(query: String, page: Int): ProviderSlice {
        val offset = ((page.coerceAtLeast(1) - 1) * 16)
        val encCommons = URLEncoder.encode("filetype:bitmap $query", "UTF-8")
        val commonsUrl = "https://commons.wikimedia.org/w/api.php?action=query&generator=search&gsrnamespace=6&gsrsearch=$encCommons&gsrlimit=16&gsroffset=$offset&prop=imageinfo&iiprop=url|mime|size&iiurlwidth=640&format=json"
        val commonsReply = runCatching { http.request("GET", commonsUrl, emptyMap(), null) }.getOrNull()
        if (commonsReply != null && commonsReply.code in 200..299) {
            val root = runCatching { JSONObject(String(commonsReply.body, Charsets.UTF_8)) }.getOrNull()
            if (root != null && !root.has("error")) {
                val pagesObj = root.optJSONObject("query")?.optJSONObject("pages")
                if (pagesObj != null) {
                    val pages = mutableListOf<Pair<Int, JSONObject>>()
                    val keys = pagesObj.keys()
                    while (keys.hasNext()) {
                        val p = pagesObj.optJSONObject(keys.next()) ?: continue
                        pages += p.optInt("index", Int.MAX_VALUE) to p
                    }
                    val results = mutableListOf<WebImageResult>()
                    pages.sortedBy { it.first }.forEach { (_, p) ->
                        val info = p.optJSONArray("imageinfo")?.optJSONObject(0) ?: return@forEach
                        val mime = info.optString("mime").lowercase()
                        if (mime.isNotEmpty() && !mime.startsWith("image/")) return@forEach
                        val full = info.optString("url").trim()
                        val thumb = info.optString("thumburl").trim().ifEmpty { full }
                        if (!CaptureAppend.isAllowedImageUrl(thumb)) return@forEach
                        val title = p.optString("title")
                            .removePrefix("File:")
                            .replace(Regex("\\.[^.]+$"), "")
                            .replace('_', ' ')
                            .trim()
                        val width = info.optInt("width", 0)
                        val descUrl = info.optString("descriptionurl").trim()
                        results += WebImageResult(
                            id = "wm-${p.optInt("pageid", 0)}-$thumb",
                            title = title.ifEmpty { query },
                            imageUrl = if (CaptureAppend.isAllowedImageUrl(full) && width in 1..2200) full else thumb,
                            thumbnailUrl = thumb,
                            pageUrl = if (CaptureAppend.isAllowedImageUrl(descUrl)) descUrl else full,
                            source = "Wikimedia Commons",
                            attribution = "Wikimedia Commons",
                            width = width,
                            height = info.optInt("height", 0),
                            provider = "wikimedia",
                        )
                    }
                    if (results.isNotEmpty()) {
                        val hasMore = root.optJSONObject("continue")?.has("gsroffset") == true
                        return ProviderSlice(results, hasMore)
                    }
                }
            }
        }

        // Fallback: Wikipedia pageimages when Commons CirrusSearch is temporarily busy.
        val encWiki = URLEncoder.encode(query, "UTF-8")
        val wikiUrl = "https://en.wikipedia.org/w/api.php?action=query&generator=search&gsrsearch=$encWiki&gsrlimit=16&gsroffset=$offset&prop=pageimages&piprop=thumbnail|original&pithumbsize=640&format=json"
        val wikiReply = runCatching { http.request("GET", wikiUrl, emptyMap(), null) }.getOrNull() ?: return ProviderSlice(emptyList(), false)
        if (wikiReply.code !in 200..299) return ProviderSlice(emptyList(), false)
        val root = runCatching { JSONObject(String(wikiReply.body, Charsets.UTF_8)) }.getOrNull() ?: return ProviderSlice(emptyList(), false)
        val pagesObj = root.optJSONObject("query")?.optJSONObject("pages") ?: return ProviderSlice(emptyList(), false)
        val pages = mutableListOf<Pair<Int, JSONObject>>()
        val keys = pagesObj.keys()
        while (keys.hasNext()) {
            val p = pagesObj.optJSONObject(keys.next()) ?: continue
            pages += p.optInt("index", Int.MAX_VALUE) to p
        }
        val results = mutableListOf<WebImageResult>()
        pages.sortedBy { it.first }.forEach { (_, p) ->
            val thumbObj = p.optJSONObject("thumbnail") ?: return@forEach
            val thumb = thumbObj.optString("source").trim()
            if (!CaptureAppend.isAllowedImageUrl(thumb)) return@forEach
            val origObj = p.optJSONObject("original")
            val orig = origObj?.optString("source")?.trim().orEmpty().ifEmpty { thumb }
            val origWidth = origObj?.optInt("width", 0) ?: thumbObj.optInt("width", 0)
            val pageId = p.optInt("pageid", 0)
            results += WebImageResult(
                id = "wp-$pageId-$thumb",
                title = p.optString("title").trim().ifEmpty { query },
                imageUrl = if (CaptureAppend.isAllowedImageUrl(orig) && origWidth in 1..2200) orig else thumb,
                thumbnailUrl = thumb,
                pageUrl = "https://en.wikipedia.org/?curid=$pageId",
                source = "Wikipedia",
                attribution = "Wikipedia / Wikimedia",
                width = origWidth,
                height = origObj?.optInt("height", 0) ?: thumbObj.optInt("height", 0),
                provider = "wikimedia",
            )
        }
        val hasMore = root.optJSONObject("continue")?.has("gsroffset") == true && results.isNotEmpty()
        return ProviderSlice(results, hasMore)
    }

    suspend fun search(
        query: String,
        engine: ImageSearchEngine,
        page: Int = 1,
        googleApiKey: String = "",
    ): WebImageSearchResponse {
        val q = query.trim()
        if (q.isEmpty()) return WebImageSearchResponse(emptyList(), false)
        if (engine == ImageSearchEngine.GOOGLE) {
            return searchSerperGoogleImages(q, googleApiKey, page)
        }
        return coroutineScope {
            val ovDef = async(Dispatchers.IO) { searchOpenverseSync(q, page) }
            val wmDef = async(Dispatchers.IO) { searchWikimediaSync(q, page) }
            val ov = ovDef.await()
            val wm = wmDef.await()
            val merged = mutableListOf<WebImageResult>()
            val seen = mutableSetOf<String>()
            val maxLen = maxOf(ov.results.size, wm.results.size)
            for (i in 0 until maxLen) {
                listOfNotNull(ov.results.getOrNull(i), wm.results.getOrNull(i)).forEach { item ->
                    if (item.imageUrl !in seen && item.thumbnailUrl !in seen) {
                        seen += item.imageUrl
                        seen += item.thumbnailUrl
                        merged += item
                    }
                }
            }
            val notice = when {
                ov.rateLimited && merged.isNotEmpty() ->
                    "Openverse daily free limit reached — showing Wikimedia/Wikipedia results. Add a free Google Images key for broader search."
                ov.rateLimited && merged.isEmpty() ->
                    "Free image search hit a temporary rate limit. Try again shortly or add a free Google Images key."
                else -> null
            }
            WebImageSearchResponse(merged, hasMore = ov.hasMore || wm.hasMore, notice = notice)
        }
    }

    private fun extForMime(mime: String): String = when {
        mime.contains("png") -> "png"
        mime.contains("webp") -> "webp"
        mime.contains("gif") -> "gif"
        mime.contains("bmp") -> "bmp"
        else -> "jpg"
    }

    /**
     * Detects a decodable raster image format strictly from magic bytes (PNG, JPEG, GIF, WebP, BMP).
     * Rejects HTML error/hotlink-block pages with spoofed image content-type headers as well as SVG/AVIF/HEIC
     * payloads that Android's default image decoders cannot render reliably, allowing `downloadSelected`
     * to fall back to the clean `thumbnailUrl`.
     */
    internal fun detectRasterMime(bytes: ByteArray): String? {
        if (bytes.size >= 8 &&
            bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() &&
            bytes[2] == 0x4E.toByte() && bytes[3] == 0x47.toByte() &&
            bytes[4] == 0x0D.toByte() && bytes[5] == 0x0A.toByte() &&
            bytes[6] == 0x1A.toByte() && bytes[7] == 0x0A.toByte()
        ) return "image/png"
        if (bytes.size >= 3 &&
            bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() && bytes[2] == 0xFF.toByte()
        ) return "image/jpeg"
        if (bytes.size >= 4 &&
            bytes[0] == 0x47.toByte() && bytes[1] == 0x49.toByte() &&
            bytes[2] == 0x46.toByte() && bytes[3] == 0x38.toByte()
        ) return "image/gif"
        if (bytes.size >= 12 &&
            bytes[0] == 0x52.toByte() && bytes[1] == 0x49.toByte() &&
            bytes[2] == 0x46.toByte() && bytes[3] == 0x46.toByte() &&
            bytes[8] == 0x57.toByte() && bytes[9] == 0x45.toByte() &&
            bytes[10] == 0x42.toByte() && bytes[11] == 0x50.toByte()
        ) return "image/webp"
        if (bytes.size >= 2 &&
            bytes[0] == 0x42.toByte() && bytes[1] == 0x4D.toByte()
        ) return "image/bmp"
        return null
    }

    /** Downloads a single image URL into [destDir] as an offline file, returning File + mimeType. */
    suspend fun downloadUrlToFile(url: String, destDir: File): Pair<File, String> = withContext(Dispatchers.IO) {
        if (!CaptureAppend.isAllowedImageUrl(url)) throw IllegalArgumentException("Only http(s) image URLs are supported.")
        val reply = http.request("GET", url, emptyMap(), null)
        if (reply.code !in 200..299) throw IllegalStateException("HTTP ${reply.code}")
        if (reply.body.isEmpty()) throw IllegalStateException("Empty image")
        if (reply.body.size > MAX_DOWNLOAD_BYTES) throw IllegalStateException("Image is larger than 12 MB")
        val mime = detectRasterMime(reply.body)
            ?: throw IllegalStateException("URL did not return a supported image")
        destDir.mkdirs()
        val file = File(destDir, "webimg_${UUID.randomUUID()}.${extForMime(mime)}")
        file.writeBytes(reply.body)
        file to mime
    }

    /** Downloads all selected [items] into [destDir], falling back from `imageUrl` to `thumbnailUrl`. */
    suspend fun downloadSelected(
        items: List<WebImageResult>,
        destDir: File,
    ): Pair<List<DownloadedWebImage>, List<WebImageResult>> {
        val ok = mutableListOf<DownloadedWebImage>()
        val failed = mutableListOf<WebImageResult>()
        for (item in items) {
            val urls = listOf(item.imageUrl, item.thumbnailUrl).distinct().filter { CaptureAppend.isAllowedImageUrl(it) }
            var saved: DownloadedWebImage? = null
            for (u in urls) {
                val downloaded = runCatching { downloadUrlToFile(u, destDir) }.getOrNull()
                if (downloaded != null) {
                    saved = DownloadedWebImage(
                        result = item,
                        file = downloaded.first,
                        mimeType = downloaded.second,
                        caption = CaptureAppend.sanitizeImageCaption(item.title, item.source),
                    )
                    break
                }
            }
            if (saved != null) ok += saved else failed += item
        }
        return ok to failed
    }
}
