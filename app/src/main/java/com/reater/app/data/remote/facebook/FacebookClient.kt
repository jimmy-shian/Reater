package com.reater.app.data.remote.facebook

import com.reater.app.data.remote.DownloadProgress
import com.reater.app.data.remote.FetchedMedia
import com.reater.app.data.remote.FetchedPostResult
import com.reater.app.data.remote.MediaDownloader
import com.reater.app.data.remote.threads.TopicTags
import com.reater.app.domain.UrlParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class FacebookClient @Inject constructor(
    private val mediaDownloader: MediaDownloader,
    baseOkHttpClient: OkHttpClient
) {
    private val client: OkHttpClient = baseOkHttpClient.newBuilder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val mobileUa =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
    private val crawlerUa = "facebookexternalhit/1.1 (+http://www.facebook.com/externalhit_uatext.php)"

    suspend fun fetchPost(
        url: String,
        fallbackPostId: String,
        onProgress: ((DownloadProgress) -> Unit)? = null
    ): Result<FetchedPostResult> {
        return withContext(Dispatchers.IO) {
            try {
                val parsed = UrlParser.parseFacebookUrl(url)
                val postId = parsed?.postId?.ifBlank { fallbackPostId } ?: fallbackPostId
                val targetUrl = parsed?.fetchUrl ?: url

                val mobileAttempt = fetchHtml(targetUrl, mobileUa, includeSecFetch = true)
                    ?.let { (html, finalUrl) -> FacebookHtmlParser.parse(html, finalUrl) }

                val parsedPost = if (mobileAttempt != null &&
                    (mobileAttempt.bodyText.isNotBlank() || mobileAttempt.media.isNotEmpty())
                ) {
                    mobileAttempt
                } else {
                    val crawlerAttempt = fetchHtml(targetUrl, crawlerUa, includeSecFetch = false)
                        ?.let { (html, finalUrl) -> FacebookHtmlParser.parse(html, finalUrl) }
                    mergeParsed(mobileAttempt, crawlerAttempt)
                }

                if (parsedPost == null) {
                    return@withContext Result.failure(IllegalStateException("Failed to fetch Facebook post"))
                }

                val mediaList = mutableListOf<FetchedMedia>()
                parsedPost.media.forEachIndexed { index, m ->
                    val localPath = mediaDownloader.downloadMedia(
                        remoteUrl = m.remoteUrl,
                        shortcode = postId,
                        index = index,
                        referer = "https://www.facebook.com/",
                        onProgress = onProgress
                    )
                    mediaList.add(m.copy(localPath = localPath))
                }

                val body = parsedPost.bodyText
                val author = parsedPost.author.ifBlank { "Facebook" }

                val status = when {
                    body.isNotBlank() && mediaList.isNotEmpty() -> "COMPLETE"
                    body.isNotBlank() || mediaList.isNotEmpty() -> "PARTIAL"
                    else -> "FAILED"
                }

                Result.success(
                    FetchedPostResult(
                        shortcode = postId,
                        authorHandle = author,
                        authorDisplayName = author,
                        authorProfileUrl = "",
                        authorVerified = false,
                        postedAt = System.currentTimeMillis(),
                        bodyText = body,
                        likeCount = 0,
                        replyCount = 0,
                        repostCount = 0,
                        comments = emptyList(),
                        media = mediaList,
                        rawJsonMin = """{"code":"$postId"}""",
                        resolvedUrl = parsedPost.resolvedUrl.ifBlank { targetUrl },
                        status = status,
                        topicTag = TopicTags.firstHashtag(body)
                    )
                )
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
    }

    private fun fetchHtml(url: String, userAgent: String, includeSecFetch: Boolean): Pair<String, String>? {
        return try {
            val builder = Request.Builder()
                .url(url)
                .header("User-Agent", userAgent)
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                .header("Accept-Language", "zh-TW,zh;q=0.9,en-US;q=0.8,en;q=0.7")
            if (includeSecFetch) {
                builder.header("Sec-Fetch-Mode", "navigate")
                builder.header("Sec-Fetch-Site", "none")
            }
            client.newCall(builder.build()).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val bodyStr = resp.body?.string().orEmpty()
                if (bodyStr.isBlank()) return null
                Pair(bodyStr, resp.request.url.toString())
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun mergeParsed(primary: ParsedFacebookPost?, secondary: ParsedFacebookPost?): ParsedFacebookPost? {
        if (primary == null) return secondary
        if (secondary == null) return primary
        val body = if (primary.bodyText.length >= secondary.bodyText.length) primary.bodyText else secondary.bodyText
        val media = if (primary.media.isNotEmpty()) primary.media else secondary.media
        val author = primary.author.takeIf { it.isNotBlank() && it != "Facebook" } ?: secondary.author
        val resolvedUrl = primary.resolvedUrl.ifBlank { secondary.resolvedUrl }
        return ParsedFacebookPost(
            bodyText = body,
            author = author,
            resolvedUrl = resolvedUrl,
            media = media
        )
    }
}

internal data class ParsedFacebookPost(
    val bodyText: String,
    val author: String,
    val resolvedUrl: String,
    val media: List<FetchedMedia>
)

internal object FacebookHtmlParser {
    private val META_TAG_REGEX = Regex("""<meta\b[^>]+>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val ATTR_KEY_REGEX = Regex("""(?:property|name)\s*=\s*(?:"([^"]*)"|'([^']*)')""", RegexOption.IGNORE_CASE)
    private val ATTR_CONTENT_REGEX = Regex("""content\s*=\s*(?:"([^"]*)"|'([^']*)')""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val TITLE_TAG_REGEX = Regex("""<title[^>]*>(.*?)</title>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val HEX_ENTITY_REGEX = Regex("""&#x([0-9a-fA-F]+);""")
    private val DEC_ENTITY_REGEX = Regex("""&#(\d+);""")
    private val VIEWS_PREFIX_REGEX = Regex("""^[\d.,]+\s*萬?次觀看\s*·[^|]*\|\s*""")

    fun parse(html: String, finalUrl: String): ParsedFacebookPost? {
        val metas = extractMetaTags(html)
        val rawTitleTag = extractTitleTag(html)
        val rawOgTitle = metas["og:title"]?.firstOrNull().orEmpty()
        val rawOgDesc = metas["og:description"]?.firstOrNull()
            ?: metas["description"]?.firstOrNull().orEmpty()
        val rawOgUrl = metas["og:url"]?.firstOrNull().orEmpty()

        val (titleBody, titleAuthor) = splitTitleAndAuthor(rawTitleTag)
        val (ogTitleBody, ogTitleAuthor) = splitTitleAndAuthor(rawOgTitle)
        val descBody = rawOgDesc.trim()

        val body = listOf(titleBody, descBody, ogTitleBody)
            .map { it.trim() }
            .filter { it.isNotBlank() && !it.equals("Facebook", ignoreCase = true) }
            .maxByOrNull { it.length }
            .orEmpty()

        val author = listOf(titleAuthor, ogTitleAuthor)
            .firstOrNull { it.isNotBlank() && !it.equals("Facebook", ignoreCase = true) }
            .orEmpty()

        val media = mutableListOf<FetchedMedia>()
        val videoUrl = (metas["og:video:secure_url"].orEmpty() + metas["og:video"].orEmpty())
            .map { it.trim() }
            .firstOrNull { isDownloadableMediaUrl(it) && !it.contains(".m3u8", ignoreCase = true) }
        val imageUrl = metas["og:image"].orEmpty()
            .map { it.trim() }
            .firstOrNull { isDownloadableMediaUrl(it) }

        if (!videoUrl.isNullOrBlank()) {
            media.add(FetchedMedia(kind = "VIDEO", remoteUrl = videoUrl))
        } else if (!imageUrl.isNullOrBlank()) {
            media.add(FetchedMedia(kind = "IMAGE", remoteUrl = imageUrl))
        }

        if (body.isBlank() && media.isEmpty()) return null

        val resolvedUrl = rawOgUrl.takeIf { it.startsWith("http") } ?: finalUrl
        return ParsedFacebookPost(
            bodyText = body,
            author = author,
            resolvedUrl = resolvedUrl,
            media = media
        )
    }

    fun extractMetaTags(html: String): Map<String, List<String>> {
        val out = LinkedHashMap<String, MutableList<String>>()
        for (match in META_TAG_REGEX.findAll(html)) {
            val tag = match.value
            val keyMatch = ATTR_KEY_REGEX.find(tag) ?: continue
            val key = (keyMatch.groupValues[1].ifEmpty { keyMatch.groupValues[2] }).lowercase()
            if (key.isBlank()) continue
            val contentMatch = ATTR_CONTENT_REGEX.find(tag) ?: continue
            val content = contentMatch.groupValues[1].ifEmpty { contentMatch.groupValues[2] }
            out.getOrPut(key) { mutableListOf() }.add(unescapeHtml(content))
        }
        return out
    }

    fun extractTitleTag(html: String): String {
        val raw = TITLE_TAG_REGEX.find(html)?.groupValues?.get(1).orEmpty()
        return unescapeHtml(raw)
    }

    fun unescapeHtml(text: String): String {
        if (text.isEmpty()) return ""
        var s = text
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
            .replace("&nbsp;", " ")
        s = HEX_ENTITY_REGEX.replace(s) { m ->
            val cp = m.groupValues[1].toIntOrNull(16)
            if (cp != null && Character.isValidCodePoint(cp)) String(Character.toChars(cp)) else m.value
        }
        s = DEC_ENTITY_REGEX.replace(s) { m ->
            val cp = m.groupValues[1].toIntOrNull(10)
            if (cp != null && Character.isValidCodePoint(cp)) String(Character.toChars(cp)) else m.value
        }
        return s.replace('\u00A0', ' ').trim()
    }

    private fun splitTitleAndAuthor(raw: String): Pair<String, String> {
        var text = raw.trim()
        if (text.isBlank() || text.equals("Facebook", ignoreCase = true)) return Pair("", "")
        text = VIEWS_PREFIX_REGEX.replace(text, "").trim()
        if (text.endsWith(" | Facebook", ignoreCase = true)) {
            text = text.removeSuffix(" | Facebook").trim()
        } else if (text.endsWith(" - Facebook", ignoreCase = true)) {
            text = text.removeSuffix(" - Facebook").trim()
        }
        val lastPipe = text.lastIndexOf(" | ")
        if (lastPipe > 0) {
            val left = text.substring(0, lastPipe).trim()
            val right = text.substring(lastPipe + 3).trim()
            if (right.isNotBlank() && right.length <= 60 && !right.contains('\n')) {
                return Pair(left, right)
            }
        }
        return Pair(text, "")
    }

    private fun isDownloadableMediaUrl(url: String): Boolean {
        if (!url.startsWith("http://") && !url.startsWith("https://")) return false
        if (url.contains("lookaside.fbsbx.com", ignoreCase = true)) return false
        return true
    }
}
