package com.reater.app.data.remote.x

import android.content.Context
import com.reater.app.R
import com.reater.app.data.remote.FetchedComment
import com.reater.app.data.remote.FetchedMedia
import com.reater.app.data.remote.FetchedPostResult
import com.reater.app.data.remote.MediaDedup
import com.reater.app.data.remote.MediaDownloader
import com.reater.app.data.remote.threads.TopicTags
import com.reater.app.domain.UrlParser
import com.reater.app.data.remote.FetchProgressInfo
import com.reater.app.data.remote.FetchStage
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * X (Twitter) 抓取 Facade（模組化入口，Hilt 只需注入此類）。
 *
 * X 官方 API 需登入 token，App 內不可用；改用兩個免認證公開端點（2026-11 實測）：
 *
 * Pass 1（主）：fxtwitter 公開 API
 *   https://api.fxtwitter.com/{handle}/status/{id}
 *   → {"code":200,"tweet":{text, author{screen_name,name,avatar_url,verification},
 *     created_timestamp(秒), replies, retweets, likes, views,
 *     media{all:[{type:photo|video|gif, url, width, height, formats:[{url,bitrate,container}]}]}}}
 *   text 已去除 t.co 媒體短連結，直接是乾淨主文。
 *
 * Pass 2（備援）：X 官方 syndication 端點（網頁嵌入用，免 token）
 *   https://cdn.syndication.twimg.com/tweet-result?id={id}&token=a
 *   → {id_str, text(尾端帶 t.co 短連結需清除), user{screen_name,name,profile_image_url_https},
 *     created_at(ISO), favorite_count, conversation_count,
 *     mediaDetails[{type, media_url_https, video_info.variants[{bitrate,content_type,url}]}]}
 *
 * 留言：兩個端點皆不回覆留言內容 → comments 為空（主文/媒體/計數完整，符合「至少主文存下來」）。
 */
@Singleton
class XClient @Inject constructor(
    private val mediaDownloader: MediaDownloader,
    @ApplicationContext private val context: Context,
    baseOkHttpClient: OkHttpClient
) {
    private val client: OkHttpClient = baseOkHttpClient.newBuilder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val desktopUa =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"
    private val apiUa = "Reater/1.1"

    suspend fun fetchPost(url: String, fallbackStatusId: String, onProgress: ((FetchProgressInfo, FetchedPostResult) -> Unit)? = null): Result<FetchedPostResult> {
        return withContext(Dispatchers.IO) {
            try {
                val parse = UrlParser.parseXUrl(url)
                val statusId = parse?.statusId?.takeIf { it.isNotBlank() && it.all(Char::isDigit) }
                    ?: fallbackStatusId.trim().takeIf { it.isNotBlank() && it.all(Char::isDigit) }
                if (statusId.isNullOrBlank()) {
                    return@withContext Result.failure(IllegalArgumentException(context.getString(R.string.fetch_error_invalid_x_url)))
                }
                val handleHint = parse?.handle.orEmpty()

                var parsed = fetchFxtwitterConversation(statusId)
                if (parsed == null) {
                    parsed = fetchFxtwitter(handleHint, statusId)
                }
                if (parsed == null) {
                    parsed = fetchSyndication(statusId)
                }
                if (parsed == null) {
                    return@withContext Result.failure(IllegalStateException(context.getString(R.string.fetch_error_x_failed)))
                }

                val body = parsed.bodyText
                val finalHandle = parsed.handle.ifBlank { handleHint.ifBlank { "x_user" } }
                var currentResult = FetchedPostResult(
                    shortcode = statusId,
                    authorHandle = finalHandle,
                    authorDisplayName = parsed.displayName.ifBlank { finalHandle },
                    authorProfileUrl = parsed.avatarUrl,
                    authorVerified = parsed.verified,
                    postedAt = if (parsed.postedAtMs > 0) parsed.postedAtMs else System.currentTimeMillis(),
                    bodyText = body,
                    likeCount = parsed.likeCount,
                    replyCount = parsed.replyCount,
                    repostCount = parsed.repostCount,
                    comments = parsed.comments,
                    media = emptyList(),
                    rawJsonMin = """{"code":"$statusId"}""",
                    resolvedUrl = parsed.url.ifBlank { "https://x.com/$finalHandle/status/$statusId" },
                    status = "PARTIAL",
                    topicTag = TopicTags.firstHashtag(body)
                )
                onProgress?.invoke(FetchProgressInfo(stage = FetchStage.BODY_PARSED, message = context.getString(R.string.fetch_progress_body_parsed)), currentResult)

                val distinctMedia = MediaDedup.distinctFetched(parsed.media)
                val totalMedia = distinctMedia.size
                var failedMediaCount = 0
                var succeededMediaCount = 0

                if (totalMedia > 0) {
                    currentResult = currentResult.copy(media = distinctMedia)
                    onProgress?.invoke(
                        FetchProgressInfo(stage = FetchStage.DOWNLOADING_MEDIA, message = context.getString(R.string.fetch_progress_downloading_media, 0, totalMedia), mediaIndex = 0, mediaTotal = totalMedia),
                        currentResult
                    )
                    distinctMedia.forEachIndexed { index, m ->
                        var lastReported = 0L
                        val localPath = mediaDownloader.downloadMedia(m.remoteUrl, statusId, index) { p ->
                            val now = System.currentTimeMillis()
                            if (now - lastReported >= 250) {
                                lastReported = now
                                onProgress?.invoke(
                                    FetchProgressInfo(
                                        stage = FetchStage.DOWNLOADING_MEDIA,
                                        message = context.getString(R.string.fetch_progress_downloading_media, succeededMediaCount + 1, totalMedia),
                                        mediaIndex = succeededMediaCount + 1,
                                        mediaTotal = totalMedia,
                                        bytesRead = p.bytesRead,
                                        totalBytes = p.totalBytes,
                                        speedBps = p.speedBytesPerSec,
                                        etaSeconds = p.etaSeconds
                                    ),
                                    currentResult
                                )
                            }
                        }
                        val resolvedKind = when {
                            localPath.endsWith(".gif", ignoreCase = true) -> "IMAGE"
                            localPath.endsWith(".mp4", ignoreCase = true) -> "VIDEO"
                            else -> m.kind
                        }
                        currentResult = currentResult.copy(
                            media = currentResult.media.mapIndexed { i, existing ->
                                if (i == index) existing.copy(kind = resolvedKind, localPath = localPath) else existing
                            }
                        )
                        if (localPath.isNotBlank()) succeededMediaCount++ else failedMediaCount++
                        onProgress?.invoke(
                            FetchProgressInfo(
                                stage = FetchStage.DOWNLOADING_MEDIA,
                                message = context.getString(R.string.fetch_progress_downloading_media, succeededMediaCount, totalMedia),
                                mediaIndex = succeededMediaCount,
                                mediaTotal = totalMedia
                            ),
                            currentResult
                        )
                    }
                }

                if (parsed.comments.isNotEmpty()) {
                    val commentsWithAssets = downloadCommentAssets(parsed.comments, statusId)
                    currentResult = currentResult.copy(comments = commentsWithAssets)
                }

                // 階段 5：完成或部分成功
                val downloadedCount = succeededMediaCount
                val status = when {
                    body.isNotBlank() && failedMediaCount == 0 && currentResult.media.isNotEmpty() -> "COMPLETE"
                    body.isNotBlank() || currentResult.media.isNotEmpty() -> "PARTIAL"
                    else -> "FAILED"
                }
                val finalStage = if (failedMediaCount == 0) FetchStage.COMPLETED else FetchStage.PARTIAL_SUCCESS
                val finalMsg = if (failedMediaCount == 0) context.getString(R.string.fetch_progress_media_done)
                    else context.getString(R.string.fetch_progress_media_partial, downloadedCount, failedMediaCount)
                currentResult = currentResult.copy(status = status)
                onProgress?.invoke(
                    FetchProgressInfo(stage = finalStage, message = finalMsg, mediaIndex = downloadedCount, mediaTotal = totalMedia),
                    currentResult
                )
                Result.success(currentResult)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
    }

    private suspend fun downloadCommentAssets(
        comments: List<FetchedComment>,
        statusId: String,
        mediaBudget: Int = 12,
        avatarBudget: Int = 30
    ): List<FetchedComment> {
        var remainingMedia = mediaBudget
        var remainingAvatars = avatarBudget
        var commentMediaIdx = 0
        return comments.mapIndexed { idx, original ->
            val withAvatar = if (original.authorProfileUrl.startsWith("http") && remainingAvatars > 0) {
                remainingAvatars--
                val localAvatar = mediaDownloader.downloadMedia(original.authorProfileUrl, statusId, 8000 + idx)
                original.copy(authorProfileLocalPath = localAvatar)
            } else original
            if (withAvatar.media.isEmpty() || remainingMedia <= 0) return@mapIndexed withAvatar
            val toDownload = withAvatar.media.take(remainingMedia)
            val downloaded = toDownload.mapIndexed { j, m ->
                val local = mediaDownloader.downloadMedia(m.remoteUrl, statusId, 500 + commentMediaIdx * 8 + j)
                val resolvedKind = when {
                    local.endsWith(".gif", ignoreCase = true) -> "IMAGE"
                    local.endsWith(".mp4", ignoreCase = true) -> "VIDEO"
                    else -> m.kind
                }
                m.copy(kind = resolvedKind, localPath = local)
            }
            remainingMedia -= downloaded.size
            commentMediaIdx++
            withAvatar.copy(media = downloaded)
        }
    }

    private fun fetchFxtwitterConversation(statusId: String): ParsedXPost? {
        val body = httpGet("https://api.fxtwitter.com/2/conversation/$statusId", apiUa) ?: return null
        return try {
            val root = JSONObject(body)
            if (root.optInt("code", 0) !in 200..299) return null
            XJsonParser.fromFxtwitterV2(root, statusId)
        } catch (_: Exception) {
            null
        }
    }

    private fun fetchFxtwitter(handle: String, statusId: String): ParsedXPost? {
        val apiPath = if (handle.isNotBlank()) "/$handle/status/$statusId" else "/status/$statusId"
        val body = httpGet("https://api.fxtwitter.com$apiPath", apiUa) ?: return null
        return try {
            val root = JSONObject(body)
            if (root.optInt("code", 0) !in 200..299) return null
            val tweet = root.optJSONObject("tweet") ?: return null
            XJsonParser.fromFxtwitter(tweet, statusId)
        } catch (_: Exception) {
            null
        }
    }

    private fun fetchSyndication(statusId: String): ParsedXPost? {
        val body = httpGet("https://cdn.syndication.twimg.com/tweet-result?id=$statusId&token=a", desktopUa) ?: return null
        return try {
            XJsonParser.fromSyndication(JSONObject(body), statusId)
        } catch (_: Exception) {
            null
        }
    }

    private fun httpGet(url: String, userAgent: String = desktopUa): String? {
        return try {
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", userAgent)
                .header("Accept", "application/json,*/*;q=0.8")
                .header("Accept-Language", "zh-TW,zh;q=0.9,en;q=0.8")
                .build()
            client.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) null else resp.body?.string()?.takeIf { it.isNotBlank() }
            }
        } catch (_: Exception) {
            null
        }
    }
}

internal data class ParsedXPost(
    val url: String,
    val handle: String,
    val displayName: String,
    val avatarUrl: String,
    val verified: Boolean,
    val postedAtMs: Long,
    val bodyText: String,
    val likeCount: Int,
    val replyCount: Int,
    val repostCount: Int,
    val media: List<FetchedMedia>,
    val comments: List<FetchedComment> = emptyList()
)

internal object XJsonParser {

    fun fromFxtwitterV2(root: JSONObject, fallbackStatusId: String): ParsedXPost? {
        val status = root.optJSONObject("status") ?: return null
        val base = fromFxtwitter(status, fallbackStatusId) ?: return null
        val repliesArr = root.optJSONArray("replies")
        val comments = mutableListOf<FetchedComment>()
        if (repliesArr != null) {
            val limit = minOf(repliesArr.length(), 50)
            for (i in 0 until limit) {
                val r = repliesArr.optJSONObject(i) ?: continue
                val replyId = r.stringOrEmpty("id").ifBlank { "x_reply_$i" }
                if (replyId == fallbackStatusId) continue
                val authorObj = r.optJSONObject("author")
                val author = authorObj?.stringOrEmpty("screen_name").orEmpty()
                    .ifBlank { authorObj?.stringOrEmpty("name").orEmpty() }
                val text = r.stringOrEmpty("text").trim()
                val replyMedia = extractFxtwitterMedia(r)
                if (author.isBlank() || (text.isBlank() && replyMedia.isEmpty())) continue
                comments.add(
                    FetchedComment(
                        externalId = replyId,
                        author = author,
                        text = text,
                        likeCount = r.optInt("likes", 0),
                        media = MediaDedup.distinctFetched(replyMedia),
                        authorProfileUrl = authorObj?.stringOrEmpty("avatar_url").orEmpty()
                    )
                )
            }
        }
        return base.copy(comments = comments)
    }

    fun fromFxtwitter(tweet: JSONObject, fallbackStatusId: String): ParsedXPost? {
        val id = tweet.optString("id").orEmpty()
            .takeIf { it.isNotBlank() && it != "null" } ?: fallbackStatusId
        val body = tweet.stringOrEmpty("text").trim()
        val author = tweet.optJSONObject("author")
        val media = extractFxtwitterMedia(tweet)
        val createdSec = tweet.optLong("created_timestamp", 0L)
        if (body.isBlank() && media.isEmpty()) return null
        return ParsedXPost(
            url = tweet.stringOrEmpty("url").ifBlank { "https://x.com/i/web/status/$id" },
            handle = author?.stringOrEmpty("screen_name").orEmpty(),
            displayName = author?.stringOrEmpty("name").orEmpty(),
            avatarUrl = author?.stringOrEmpty("avatar_url").orEmpty(),
            verified = author?.optJSONObject("verification")?.optBoolean("verified", false) == true,
            postedAtMs = if (createdSec > 0) createdSec * 1000L else 0L,
            bodyText = body,
            likeCount = tweet.optInt("likes", 0),
            replyCount = tweet.optInt("replies", 0),
            repostCount = tweet.optInt("reposts", tweet.optInt("retweets", 0)),
            media = media
        )
    }

    private fun extractFxtwitterMedia(tweet: JSONObject): List<FetchedMedia> {
        val media = mutableListOf<FetchedMedia>()
        val mediaObj = tweet.optJSONObject("media")
        val all = mediaObj?.optJSONArray("all")
        if (all != null) {
            for (i in 0 until all.length()) {
                val m = all.optJSONObject(i) ?: continue
                addMediaByType(
                    out = media,
                    type = m.stringOrEmpty("type"),
                    url = m.stringOrEmpty("url"),
                    thumbnailUrl = m.stringOrEmpty("thumbnail_url"),
                    width = m.optInt("width", 0),
                    height = m.optInt("height", 0),
                    variants = m.optJSONArray("formats") ?: m.optJSONArray("variants")
                )
            }
        }
        if (media.isEmpty() && mediaObj != null) {
            val videos = mediaObj.optJSONArray("videos")
            if (videos != null) {
                for (i in 0 until videos.length()) {
                    val m = videos.optJSONObject(i) ?: continue
                    addMediaByType(
                        out = media,
                        type = m.stringOrEmpty("type").ifBlank { "video" },
                        url = m.stringOrEmpty("url"),
                        thumbnailUrl = m.stringOrEmpty("thumbnail_url"),
                        width = m.optInt("width", 0),
                        height = m.optInt("height", 0),
                        variants = m.optJSONArray("formats") ?: m.optJSONArray("variants")
                    )
                }
            }
            val photos = mediaObj.optJSONArray("photos")
            if (photos != null) {
                for (i in 0 until photos.length()) {
                    val m = photos.optJSONObject(i) ?: continue
                    addMediaByType(
                        out = media,
                        type = "photo",
                        url = m.stringOrEmpty("url"),
                        thumbnailUrl = m.stringOrEmpty("url"),
                        width = m.optInt("width", 0),
                        height = m.optInt("height", 0),
                        variants = null
                    )
                }
            }
        }
        return media
    }

    /** syndication tweet-result：根物件即貼文 */
    fun fromSyndication(root: JSONObject, fallbackStatusId: String): ParsedXPost? {
        val id = root.stringOrEmpty("id_str").ifBlank { fallbackStatusId }
        // text 尾端常帶媒體 t.co 短連結，清除（fxtwitter 版已清除）
        val body = root.stringOrEmpty("text")
            .replace(Regex("\\s*https?://t\\.co/\\w+\\s*$"), "")
            .trim()
        val user = root.optJSONObject("user")
        val media = mutableListOf<FetchedMedia>()
        val details = root.optJSONArray("mediaDetails")
        if (details != null) {
            for (i in 0 until details.length()) {
                val m = details.optJSONObject(i) ?: continue
                addMediaByType(
                    out = media,
                    type = m.stringOrEmpty("type"),
                    url = m.stringOrEmpty("media_url_https"),
                    thumbnailUrl = m.stringOrEmpty("media_url_https"),
                    width = m.optInt("original_info_width", 0).takeIf { it > 0 }
                        ?: m.optJSONObject("original_info")?.optInt("width", 0) ?: 0,
                    height = m.optInt("original_info_height", 0).takeIf { it > 0 }
                        ?: m.optJSONObject("original_info")?.optInt("height", 0) ?: 0,
                    variants = m.optJSONObject("video_info")?.optJSONArray("variants")
                        ?: root.optJSONObject("video")?.optJSONArray("variants")
                )
            }
        }
        if (media.isEmpty()) {
            val videoObj = root.optJSONObject("video")
            if (videoObj != null) {
                addMediaByType(
                    out = media,
                    type = videoObj.stringOrEmpty("contentType").ifBlank { "video" },
                    url = "",
                    thumbnailUrl = videoObj.stringOrEmpty("poster"),
                    width = 0,
                    height = 0,
                    variants = videoObj.optJSONArray("variants")
                )
            }
        }
        if (body.isBlank() && media.isEmpty()) return null
        return ParsedXPost(
            url = "https://x.com/${user?.stringOrEmpty("screen_name").orEmpty().ifBlank { "i/web" }}/status/$id",
            handle = user?.stringOrEmpty("screen_name").orEmpty(),
            displayName = user?.stringOrEmpty("name").orEmpty(),
            avatarUrl = user?.stringOrEmpty("profile_image_url_https").orEmpty(),
            verified = user?.optBoolean("verified", false) == true,
            postedAtMs = parseIsoDate(root.stringOrEmpty("created_at")),
            bodyText = body,
            likeCount = root.optInt("favorite_count", 0),
            replyCount = root.optInt("conversation_count", 0),
            repostCount = 0,
            media = media
        )
    }

    /**
     * 依媒體類型加入清單：
     *  - photo → IMAGE（pbs.twimg.com 直連）
     *  - video/gif → VIDEO：mp4 候選擇最高碼率（m3u8 為串流清單，下載層不支援，跳過）
     *    候選來源：variants（formats/video_info.variants）；主 url 為 mp4 時直接採用。
     */
    private fun addMediaByType(
        out: MutableList<FetchedMedia>,
        type: String,
        url: String,
        thumbnailUrl: String,
        width: Int,
        height: Int,
        variants: org.json.JSONArray?
    ) {
        when {
            type.equals("photo", ignoreCase = true) -> {
                if (url.startsWith("http")) {
                    out.add(FetchedMedia(kind = "IMAGE", remoteUrl = url, width = width, height = height))
                }
            }
            type.equals("video", ignoreCase = true) ||
                type.equals("gif", ignoreCase = true) ||
                type.equals("animated_gif", ignoreCase = true) -> {
                val mp4 = pickBestMp4(url, variants)
                val chosen = mp4 ?: thumbnailUrl.takeIf { it.startsWith("http") && !it.contains(".m3u8") }
                if (chosen != null) {
                    val isGif = type.equals("gif", ignoreCase = true) ||
                        type.equals("animated_gif", ignoreCase = true) ||
                        MediaDownloader.isTwitterGifMp4(chosen)
                    out.add(
                        FetchedMedia(
                            kind = if (mp4 != null && !isGif) "VIDEO" else "IMAGE",
                            remoteUrl = chosen,
                            width = width,
                            height = height
                        )
                    )
                }
            }
        }
    }

    /** 最高碼率 mp4 候選；主 url 本身為 mp4 時優先（fxtwitter url 即最高畫質 mp4） */
    private fun pickBestMp4(primaryUrl: String, variants: org.json.JSONArray?): String? {
        if (primaryUrl.startsWith("http") && primaryUrl.contains(".mp4") && !primaryUrl.contains(".m3u8")) {
            return primaryUrl
        }
        var best: String? = null
        var bestBitrate = -1
        if (variants != null) {
            for (i in 0 until variants.length()) {
                val v = variants.optJSONObject(i) ?: continue
                val u = v.stringOrEmpty("url").ifBlank { v.stringOrEmpty("src") }
                if (!u.startsWith("http") || u.contains(".m3u8") || !u.contains(".mp4")) continue
                val bitrate = v.optInt("bitrate", 0)
                if (bitrate > bestBitrate) {
                    best = u
                    bestBitrate = bitrate
                }
            }
        }
        return best
    }

    private fun JSONObject.stringOrEmpty(key: String): String =
        when (val v = opt(key)) {
            null, JSONObject.NULL -> ""
            is String -> v.takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) }.orEmpty()
            else -> ""
        }

    /** ISO 8601（2026-11-03T09:19:08.000Z）→ epoch ms；失敗回 0 */
    private fun parseIsoDate(raw: String): Long {
        if (raw.isBlank()) return 0L
        return try {
            java.time.Instant.parse(raw).toEpochMilli()
        } catch (_: Exception) {
            0L
        }
    }
}
