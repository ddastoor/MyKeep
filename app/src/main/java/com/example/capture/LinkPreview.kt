package com.example.capture

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.net.URI
import java.util.concurrent.TimeUnit

/** What we could learn about a shared web page: shown as the note title, body and preview image. */
data class LinkPreview(
    val url: String,
    val title: String? = null,
    val description: String? = null,
    val imageUrl: String? = null,
    val siteName: String? = null,
)

/** Fetches a page's title, description and preview image. Implementations must never throw. */
interface LinkPreviewFetcher {
    suspend fun fetch(url: String): LinkPreview?

    /** Downloads [imageUrl] into [dest]. Returns false when it fails or the image is too large. */
    suspend fun downloadImage(imageUrl: String, dest: File): Boolean
}

/**
 * Talks only to the shared page's own server, never to a third-party preview service, and reads
 * at most the first [MAX_HTML_BYTES] of HTML.
 */
class OkHttpLinkPreviewFetcher(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(4, TimeUnit.SECONDS)
        .callTimeout(6, TimeUnit.SECONDS)
        .followRedirects(true)
        .build(),
) : LinkPreviewFetcher {

    override suspend fun fetch(url: String): LinkPreview? = withContext(Dispatchers.IO) {
        runCatching {
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", USER_AGENT)
                .header("Accept", "text/html,application/xhtml+xml")
                .build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use null
                val body = response.body ?: return@use null
                val contentType = body.contentType()
                if (contentType != null && contentType.subtype !in setOf("html", "xhtml+xml")) return@use null
                val source = body.source()
                source.request(MAX_HTML_BYTES)
                val bytes = source.buffer.readByteArray(minOf(source.buffer.size, MAX_HTML_BYTES))
                val charset = contentType?.charset(Charsets.UTF_8) ?: Charsets.UTF_8
                LinkPreviewParser.parse(String(bytes, charset), response.request.url.toString())
            }
        }.getOrNull()
    }

    override suspend fun downloadImage(imageUrl: String, dest: File): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val request = Request.Builder().url(imageUrl).header("User-Agent", USER_AGENT).build()
            client.newCall(request).execute().use { response ->
                val body = response.body
                if (!response.isSuccessful || body == null) return@use false
                if (body.contentType()?.type != "image") return@use false
                if (body.contentLength() > MAX_IMAGE_BYTES) return@use false
                var total = 0L
                dest.outputStream().use { out ->
                    body.byteStream().use { input ->
                        val buf = ByteArray(16 * 1024)
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            total += n
                            if (total > MAX_IMAGE_BYTES) break
                            out.write(buf, 0, n)
                        }
                    }
                }
                if (total > MAX_IMAGE_BYTES || total == 0L) {
                    dest.delete()
                    false
                } else {
                    true
                }
            }
        }.getOrElse {
            dest.delete()
            false
        }
    }

    private companion object {
        const val USER_AGENT = "Mozilla/5.0 (Linux; Android) MyKeep link preview"
        const val MAX_HTML_BYTES = 512L * 1024
        const val MAX_IMAGE_BYTES = 5L * 1024 * 1024
    }
}

object LinkPreviewParser {

    private val URL_REGEX = Regex("""https?://[^\s<>"'()\[\]{}]+""", RegexOption.IGNORE_CASE)
    private val META_TAG = Regex("""<meta\b[^>]*>""", RegexOption.IGNORE_CASE)
    private val ATTR = Regex("""([a-zA-Z:_-]+)\s*=\s*("([^"]*)"|'([^']*)'|([^\s>]+))""")
    private val TITLE_TAG = Regex("""<title[^>]*>(.*?)</title>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))

    /** The first http(s) URL in [text], without trailing punctuation. */
    fun extractFirstUrl(text: String?): String? {
        if (text.isNullOrBlank()) return null
        return URL_REGEX.find(text)?.value?.trimEnd('.', ',', ';', ':', '!', '?')
    }

    /** True when [text] is just a link, maybe with whitespace around it. */
    fun isBareUrl(text: String?): Boolean {
        val trimmed = text?.trim().orEmpty()
        return trimmed.isNotEmpty() && extractFirstUrl(trimmed) == trimmed
    }

    fun parse(html: String, pageUrl: String): LinkPreview {
        val meta = mutableMapOf<String, String>()
        META_TAG.findAll(html).forEach { tag ->
            val attrs = ATTR.findAll(tag.value).associate { m ->
                m.groupValues[1].lowercase() to (m.groups[3]?.value ?: m.groups[4]?.value ?: m.groups[5]?.value ?: "")
            }
            val key = (attrs["property"] ?: attrs["name"] ?: attrs["itemprop"])?.lowercase() ?: return@forEach
            val content = attrs["content"]?.let(::decodeEntities)?.trim().orEmpty()
            if (content.isNotEmpty() && key !in meta) meta[key] = content
        }
        val htmlTitle = TITLE_TAG.find(html)?.groupValues?.get(1)
            ?.let(::decodeEntities)
            ?.replace(Regex("\\s+"), " ")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }

        val title = meta["og:title"] ?: meta["twitter:title"] ?: htmlTitle
        val description = meta["og:description"] ?: meta["twitter:description"] ?: meta["description"]
        val image = (meta["og:image:secure_url"] ?: meta["og:image"] ?: meta["og:image:url"] ?: meta["twitter:image"]
            ?: meta["twitter:image:src"])?.let { resolve(pageUrl, it) }
        return LinkPreview(
            url = pageUrl,
            title = title?.take(300),
            description = description?.take(1000),
            imageUrl = image,
            siteName = meta["og:site_name"] ?: hostOf(pageUrl),
        )
    }

    fun hostOf(url: String): String? =
        runCatching { URI(url).host?.removePrefix("www.") }.getOrNull()

    private fun resolve(base: String, ref: String): String? = runCatching {
        val resolved = URI(base).resolve(ref.trim().replace(" ", "%20"))
        resolved.toString().takeIf { resolved.scheme == "http" || resolved.scheme == "https" }
    }.getOrNull()

    private fun decodeEntities(s: String): String {
        var out = s
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&nbsp;", " ")
        out = Regex("&#(x?)([0-9a-fA-F]+);").replace(out) { m ->
            val code = if (m.groupValues[1].isNotEmpty()) m.groupValues[2].toIntOrNull(16) else m.groupValues[2].toIntOrNull()
            code?.let { String(Character.toChars(it)) } ?: m.value
        }
        return out.replace("&amp;", "&")
    }
}
