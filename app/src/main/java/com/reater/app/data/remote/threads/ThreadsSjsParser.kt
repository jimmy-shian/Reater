package com.reater.app.data.remote.threads

import com.reater.app.data.remote.FetchedComment
import com.reater.app.data.remote.FetchedMedia
import org.json.JSONArray
import org.json.JSONObject
import com.reater.app.domain.TextAttachmentStore
import com.reater.app.domain.AudioMetaStore
import com.reater.app.domain.InlineStickerStore
import java.net.URI
import java.net.URLDecoder

/**
 * Threads SJS 內嵌 JSON 解析器（主力解析器）。
 *
 * 方法來源：cobalt PR #1558（threads extractor）+ discordbot threads.py 交叉驗證，
 * 並含 2026-09 Googlebot UA SSR 實測的新 shape。
 *
 * 舊 shape（thread_items，仍保留相容）：
 *   <script type="application/json" ... data-sjs ...>{"require":... "thread_items":[{"post":{...}}]}}
 *
 * 新 shape（2026-09 起，Googlebot UA 才拿得到）：
 *   主貼："data":{"media":{...post 物件含 code/caption...}}
 *   留言：data.media.text_post_app_info.direct_replies.edges[].node.posts.edges[].node
 *   每則留言是完整 post 物件（caption/like_count/taken_at/自己的 image/video/carousel）。
 *
 * post 物件關鍵欄位（Instagram 系 shape）：
 *  code / caption{text} / user{username, profile_pic_url, is_verified} /
 *  taken_at / like_count / image_versions2{candidates[{url,width,height}](大→小)} /
 *  video_versions[{url}](同檔多版，取首個有效) / carousel_media[] /
 *  giphy_media_info{images{fixed_height{url}}} /
 *  text_post_app_info{text_fragments{fragments[{plaintext}]},
 *    share_info{quoted_attachment_post}, linked_inline_media}
 */
object ThreadsSjsParser {

    data class ParentPost(
        val shortcode: String,
        val authorHandle: String,
        val bodyText: String,
        val likeCount: Int,
        val postedAtMs: Long,
        val media: List<FetchedMedia>,
        val inlineStickers: List<InlineStickerStore.InlineSticker> = emptyList()
    )

    data class SjsResult(
        val bodyText: String,
        val authorHandle: String,
        val authorDisplayName: String,
        val authorProfileUrl: String,
        val authorVerified: Boolean,
        val postedAtMs: Long,
        val likeCount: Int,
        val media: List<FetchedMedia>,
        /** 留言（含每則留言自帶的圖/影媒體），上限 50 */
        val comments: List<FetchedComment>,
        /** Threads 主題標籤（pill 欄位優先，否則內文首個 hashtag；供同主題預選分類用） */
        val topicTag: String = "",
        /** 獨立文字附件：snippet_attachment_info.text_fragments 的完整原文。 */
        val textAttachment: String = "",
        /** /share/ 留言鏈的母文（主本身 is_reply==true 時回溯；頂層串文為 null） */
        val parent: ParentPost? = null,
        /**
         * 完整祖先鏈（root → … → 直接父層）。
         * 「留言的留言」（主回覆 B、B 回覆 A）會回溯出 [A, B]；
         * 單層回覆時只含 [A]，與 parent 相同；頂層串文為空。
         */
        val parentChain: List<ParentPost> = emptyList(),
        val inlineStickers: List<InlineStickerStore.InlineSticker> = emptyList()
    )

    const val MAX_COMMENTS = 50
    private const val MAX_DEPTH = 40

    private val sjsRegex =
        Regex("""<script type="application/json"[^>]*\bdata-sjs\b[^>]*>(.*?)</script>""", RegexOption.DOT_MATCHES_ALL)

    /** 是否為含貼文 payload 的 SJS 塊（新舊 shape 通吃） */
    private fun isPayloadBlock(block: String): Boolean =
        block.contains("thread_items") ||
            block.contains("\"direct_replies\"") ||
            block.contains("\"data\":{\"media\"")

    fun parse(html: String, shortcode: String): SjsResult? {
        if (html.isBlank() || shortcode.isBlank()) return null
        // /share/ 未解析時 shortcode 是 share_TOKEN 佔位符：SJS 內絕無此 code，
        // 直接跳過，避免誤匹配到別篇貼文的 caption 當留言。
        if (shortcode.startsWith("share_")) return null
        val allBlocks = sjsRegex.findAll(html)
            .map { it.groupValues[1] }
            .filter { isPayloadBlock(it) }
            .take(80)
            .toList()
        return parseBlocks(allBlocks, shortcode)
    }

    /**
     * 直接解析 SJS JSON 文本列表（供 WebView 渲染路徑使用：
     * JS 端已用 querySelectorAll 抽好 script 內容，不必再跑 HTML 正則）。
     */
    fun parseBlocks(blocks: List<String>, shortcode: String): SjsResult? {
        if (blocks.isEmpty() || shortcode.isBlank() || shortcode.startsWith("share_")) return null
        val relevant = blocks.filter { isPayloadBlock(it) }
        // 含本篇短碼的塊最先（避免別篇 payload 干擾）；其餘依 BarcelonaPostPage / 其他排序
        val hasCode = "\"code\":\"$shortcode\""
        val ranked = (relevant.filter { it.contains(hasCode) } +
            relevant.filter { !it.contains(hasCode) && it.contains("BarcelonaPostPage") } +
            relevant.filter { !it.contains(hasCode) && !it.contains("BarcelonaPostPage") })

        val legacyPosts = mutableListOf<JSONObject>()
        val replyPosts = mutableListOf<JSONObject>()
        val mainCandidates = mutableListOf<JSONObject>()
        val allPosts = mutableListOf<JSONObject>()
        val payloadRoots = mutableListOf<JSONObject>()
        val seenReplyPk = HashSet<String>()
        for (block in ranked) {
            try {
                val root = JSONObject(block)
                payloadRoots.add(root)
                collectNewShape(root, shortcode, mainCandidates, replyPosts, seenReplyPk, 0)
                collectPosts(root, legacyPosts, 0)
                collectAllPosts(root, allPosts, 0)
            } catch (_: Exception) {
                continue
            }
            if (replyPosts.size > 200 && mainCandidates.isNotEmpty()) break
        }
        // 同一 payload 也可能先出現僅含 ID 的留言區塊。主文候選齊備後再
        // 比對一次所有區塊，讓組裝不依賴 script 或 JSON 欄位的先後順序。
        for (root in payloadRoots) {
            collectNewShape(root, shortcode, mainCandidates, replyPosts, seenReplyPk, 0)
        }

        val main = mainCandidates.maxByOrNull { mainScore(it) }
            ?: legacyPosts.firstOrNull { it.optString("code") == shortcode }
            ?: return null

        val user = main.optJSONObject("user")
        val authorHandle = user?.optString("username").orEmpty()
        val authorVerified = user?.optBoolean("is_verified", false) == true
        val authorProfileUrl = user?.optString("profile_pic_url").orEmpty()
        val takenAtSec = main.optLong("taken_at", 0L)
        val likeCount = main.optInt("like_count", 0)

        val body = postText(main)
        val media = postMedia(main)

        // 主貼文的 pk / 作者 / 時間，供回覆歸屬判斷（避免母串/相關貼文/其他串混入）
        val mainPk = main.optString("pk").ifBlank { main.optString("id").substringBefore("_") }
        val mainAuthor = authorHandle
        val mainTakenAt = main.optLong("taken_at", 0L)
        val mainAuthorPk = user?.optString("pk").orEmpty()
            .ifBlank { user?.optString("id").orEmpty() }
        val mainTpa = main.optJSONObject("text_post_app_info")
        val mainIsReply = mainTpa?.optBoolean("is_reply", false) == true

        // direct_replies 歸屬過濾：頂層串文（is_reply==false）沿用嚴格 root 檢查；
        // 子串分享（主本身 is_reply==true，如 D-JnnrknO/DzVwcgDJw 實測）root 指向最終祖先而非主，
        // 若仍要求 root==主會把 5+3 則子留言全滅 → 此時信任伺服器已限定的 direct_replies 全收，
        // 頂層串才額外用 reply_to==主當巢狀相容放行。
        val attributedReplies = replyPosts.filter { p ->
            if (mainAuthorPk.isBlank() && mainAuthor.isBlank()) return@filter true
            val tpa = p.optJSONObject("text_post_app_info")
            val root = tpa?.optJSONObject("root_post_author")
                ?: return@filter true
            // 子串：伺服器已限定範圍，直接放行（後續 resolveReplyAuthor/去重仍會擋空作者）
            if (mainIsReply) return@filter true
            val rootPk = root.optString("pk").ifBlank { root.optString("id") }
            val rootUser = root.optString("username")
            val pkOk = rootPk.isNotBlank() && rootPk == mainAuthorPk
            val userOk = rootUser.isNotBlank() && rootUser.equals(mainAuthor, ignoreCase = true)
            if (pkOk || userOk) return@filter true
            // 巢狀相容：reply_to 直接指主也算屬於本串（root 可能指祖先）
            val replyTo = tpa.optJSONObject("reply_to_author")
            if (replyTo != null) {
                val rtUser = replyTo.optString("username")
                if (rtUser.isNotBlank() && rtUser.equals(mainAuthor, ignoreCase = true)) return@filter true
                val rtId = replyTo.optString("pk").ifBlank { replyTo.optString("id") }
                if (rtId.isNotBlank() && (rtId == mainAuthorPk || rtId == mainPk)) return@filter true
            }
            false
        }

        // Threads 的「熱門」排序不是 SSR edge 順序：置頂優先，其餘依讚數高到低。
        // 保留原始索引作為同讚數的穩定 tie-breaker，避免留言畫面每次重排。
        val orderedReplies = replyPosts.filter { p ->
            attributedReplies.any { it === p }
        }.withIndex().sortedWith(
            compareByDescending<IndexedValue<JSONObject>> { isPinnedReply(it.value) }
                .thenByDescending { it.value.optInt("like_count", 0) }
                .thenBy { it.index }
        ).map { it.value }

        val comments = mutableListOf<FetchedComment>()
        val seen = HashSet<String>()
        var idx = 0

        // 新 shape：direct_replies 留言（結構上已保證屬於本串，直接收，含留言媒體）
        for (p in orderedReplies) {
            if (comments.size >= MAX_COMMENTS) break
            val text = commentText(p)
            val pMedia = postMedia(p)
            if (text.isBlank() && pMedia.isEmpty()) continue
            if (text == body && pMedia.isEmpty()) continue
            val author = resolveReplyAuthor(p)
            if (author.isBlank()) continue
            val key = p.optString("code").ifBlank { author + "||" + text }
            if (!seen.add(key)) continue
            comments.add(
                FetchedComment(
                    externalId = p.optString("code").ifBlank { "sjs_r_$idx" },
                    author = author,
                    text = text,
                    likeCount = p.optInt("like_count", 0),
                    isPinned = isPinnedReply(p),
                    media = pMedia,
                    authorProfileUrl = p.optJSONObject("user")?.optString("profile_pic_url").orEmpty(),
                    inlineStickers = postInlineStickers(p)
                )
            )
            idx++
        }

        // 舊 shape thread_items 回覆（新 shape 已由 direct_replies 收齊，此處僅補舊頁）
        for (p in legacyPosts) {
            if (comments.size >= MAX_COMMENTS) break
            if (p === main) continue
            val pCode = p.optString("code")
            if (pCode.isNotBlank() && pCode == shortcode) continue
            val text = commentText(p)
            if (text.isBlank()) continue
            if (text == body) continue
            // 必須是真正的回覆：text_post_app_info.is_reply==true 或 reply_to_author 非空。
            // 頂層母串（is_reply==false 且無 reply_to）一律排除，否則會把同串前文當留言。
            if (!isTrueReply(p)) continue
            // 回覆歸屬：reply_to / root 指向主串作者或主串 pk 才收；皆無時放行（舊 shape 相容）
            // 但若明確指向他人且與主串無關則排除，避免相關貼文污染。
            if (!belongsToThread(p, mainAuthor, mainPk, mainTakenAt, mainAuthorPk)) continue
            // 作者必須可解析，否則跳過（不用 threads_reply 佔位，避免「抓不到真正留言人名稱」）
            val author = resolveReplyAuthor(p)
            if (author.isBlank()) continue
            val pMedia = postMedia(p)
            val key = p.optString("code").ifBlank { author + "||" + text }
            if (!seen.add(key)) continue
            comments.add(
                FetchedComment(
                    externalId = p.optString("code").ifBlank { "sjs_c_$idx" },
                    author = author,
                    text = text,
                    likeCount = p.optInt("like_count", 0),
                    media = pMedia,
                    authorProfileUrl = p.optJSONObject("user")?.optString("profile_pic_url").orEmpty(),
                    inlineStickers = postInlineStickers(p)
                )
            )
            idx++
        }

        // 寬鬆 fallback：嚴格過濾零結果時（免登入缺 tpa 常見），僅排除主串/同文/無作者再收一次
        if (comments.isEmpty()) {
            for (p in legacyPosts) {
                if (comments.size >= MAX_COMMENTS) break
                if (p === main) continue
                val pCode = p.optString("code")
                if (pCode.isNotBlank() && pCode == shortcode) continue
                val text = commentText(p)
                if (text.isBlank() || text == body) continue
                val author = resolveReplyAuthor(p)
                if (author.isBlank()) continue
                val key = p.optString("code").ifBlank { author + "||" + text }
                if (!seen.add(key)) continue
                comments.add(
                    FetchedComment(
                        externalId = "sjs_c_fb_$idx",
                        author = author,
                        text = text,
                        likeCount = p.optInt("like_count", 0),
                        media = postMedia(p),
                        authorProfileUrl = p.optJSONObject("user")?.optString("profile_pic_url").orEmpty(),
                        inlineStickers = postInlineStickers(p)
                    )
                )
                idx++
            }
        }

        // /share/ 留言鏈母文回溯：主本身 is_reply==true 時（D-JnnrknO/DzVwcgDJw 實測），
        // 同頁 JSON 內含母文（is_reply==false、作者==主的 reply_to/root、時間早於主）。
        // 例：DdwK5xuk6Uk 的母為 Ddvrtejj15a（下一位勇者+圖片）；
        // Dd1Ry_jlKfT 的母為 Dd0sfd4CCLT（他故意输给...+影片）。
        // 「留言的留言」（主回覆 B、B 回覆 A）則沿 reply_to 逐層上溯，得到完整鏈 [A, B]，
        // 存檔時編碼成多段 --- 分享 @... ---，詳情頁逐塊渲染，不再擠成 3 層亂文。
        val parentChain = findParentChain(main, allPosts, shortcode)
        val parent = parentChain.firstOrNull()

        return SjsResult(
            bodyText = body,
            authorHandle = authorHandle,
            authorDisplayName = user?.optString("full_name").orEmpty().ifBlank { authorHandle },
            authorProfileUrl = authorProfileUrl,
            authorVerified = authorVerified,
            postedAtMs = if (takenAtSec > 0) takenAtSec * 1000 else 0L,
            likeCount = likeCount,
            media = media,
            comments = comments,
            parent = parent,
            parentChain = parentChain,
            topicTag = TopicTags.resolve(main, body),
            textAttachment = extractTextAttachment(main),
            inlineStickers = postInlineStickers(main)
        )
    }

    /** 只依據 Threads 明確標記的 snippet_attachment_info 辨識，不使用字數門檻。 */
    private fun extractTextAttachment(post: JSONObject): String {
        val attachment = post.optJSONObject("text_post_app_info")
            ?.optJSONObject("snippet_attachment_info") ?: return ""
        val fragments = attachment.optJSONObject("text_fragments")
            ?.optJSONArray("fragments") ?: return ""
        return buildString {
            for (i in 0 until fragments.length()) {
                val text = fragments.optJSONObject(i)?.optString("plaintext").orEmpty()
                if (text != "null") append(text)
            }
        }
    }

    private fun commentText(post: JSONObject): String =
        TextAttachmentStore.appendToText(postText(post), extractTextAttachment(post))

    private fun isPinnedReply(post: JSONObject): Boolean {
        return post.optJSONObject("text_post_app_info")
            ?.optJSONObject("pinned_post_info")
            ?.optBoolean("is_pinned_to_parent_post", false) == true
    }

    /**
     * 母文鏈回溯：從主貼沿 reply_to 逐層上溯（root 先、直接父層後）。
     * 條件：code!=當前、作者命中 reply_to（直接父層，本身可為回覆）或 root（頂層）、
     * taken_at 早於當前、有內文或媒體；同分取時間最接近當前者（直接父層）。
     * 上限 5 層，避免髒資料循環拖慢。
     */
    private fun findParentChain(
        main: JSONObject,
        allPosts: List<JSONObject>,
        shortcode: String
    ): List<ParentPost> {
        val chain = mutableListOf<ParentPost>()
        var current = main
        var currentCode = shortcode
        val visited = HashSet<String>()
        visited.add(shortcode)
        for (depth in 0 until 5) {
            val parentJson = findDirectParentJson(current, allPosts, currentCode) ?: break
            val code = parentJson.optString("code")
            if (code.isBlank() || !visited.add(code)) break
            chain.add(0, toParentPost(parentJson))
            current = parentJson
            currentCode = code
        }
        return chain
    }

    /**
     * 找當前貼文的直接父層（reply_to 命中優先，含本身是回覆的中間層；
     * 找不到才退回 root 頂層，維持舊版單層行為）。
     */
    private fun findDirectParentJson(
        current: JSONObject,
        allPosts: List<JSONObject>,
        currentCode: String
    ): JSONObject? {
        val tpa = current.optJSONObject("text_post_app_info") ?: return null
        val replyToUser = tpa.optJSONObject("reply_to_author")?.optString("username").orEmpty()
        val rootUser = tpa.optJSONObject("root_post_author")?.optString("username").orEmpty()
        var rootPk = tpa.optJSONObject("root_post_author")?.optString("pk").orEmpty()
        if (rootPk.isBlank()) rootPk = tpa.optJSONObject("root_post_author")?.optString("id").orEmpty()
        val isReply = tpa.optBoolean("is_reply", false)
        if (!isReply && replyToUser.isBlank() && rootUser.isBlank() && rootPk.isBlank()) return null
        val currentTaken = current.optLong("taken_at", 0L)
        var best: JSONObject? = null
        var bestScore = -1
        var bestTaken = -1L
        val seenCode = HashSet<String>()
        for (p in allPosts) {
            if (p === current) continue
            val code = p.optString("code")
            if (code.isBlank() || code == currentCode || !seenCode.add(code)) continue
            val pu = p.optJSONObject("user") ?: continue
            val pauthor = pu.optString("username").orEmpty()
            if (pauthor.isBlank()) continue
            val ppk = pu.optString("pk").orEmpty().ifBlank { pu.optString("id").orEmpty() }
            val ptpa = p.optJSONObject("text_post_app_info")
            val pIsTop = ptpa == null || !ptpa.optBoolean("is_reply", false)
            // 歸屬：直接回覆對象（中間層）優先，其次 root 頂層
            val directHit = replyToUser.isNotBlank() && pauthor.equals(replyToUser, ignoreCase = true)
            val rootHit = (rootUser.isNotBlank() && pauthor.equals(rootUser, ignoreCase = true)) ||
                (rootPk.isNotBlank() && ppk.isNotBlank() && ppk == rootPk)
            if (!directHit && !rootHit) continue
            val ptaken = p.optLong("taken_at", 0L)
            // 時間須早於當前（容差 5 秒）
            if (currentTaken > 0 && ptaken > 0 && ptaken + 5 >= currentTaken) continue
            val ptext = postText(p)
            val hasMedia = try {
                postMedia(p).isNotEmpty()
            } catch (_: Exception) {
                false
            }
            if (ptext.isBlank() && !hasMedia) continue
            var score = if (directHit) 2 else 0
            if (pIsTop) score += 1
            if (score > bestScore || (score == bestScore && ptaken > bestTaken)) {
                best = p
                bestScore = score
                bestTaken = ptaken
            }
        }
        return best
    }

    private fun toParentPost(p: JSONObject): ParentPost {
        val u = p.optJSONObject("user")
        return ParentPost(
            shortcode = p.optString("code"),
            authorHandle = u?.optString("username").orEmpty(),
            bodyText = postText(p),
            likeCount = p.optInt("like_count", 0),
            postedAtMs = p.optLong("taken_at", 0L).let { if (it > 0) it * 1000 else 0L },
            media = try {
                postMedia(p)
            } catch (_: Exception) {
                emptyList()
            },
            inlineStickers = postInlineStickers(p)
        )
    }

    /** 收集同頁所有含 code 的 post 物件（供母文回溯；上限 500 避免側欄污染拖慢）。 */
    private fun collectAllPosts(node: Any?, out: MutableList<JSONObject>, depth: Int) {
        if (node == null || depth > MAX_DEPTH || out.size > 500) return
        when (node) {
            is JSONObject -> {
                val code = node.optString("code")
                if (code.isNotBlank() && (node.optJSONObject("caption") != null || node.optJSONObject("user") != null)) {
                    if (out.none { it === node }) out.add(node)
                }
                val keys = node.keys()
                while (keys.hasNext()) {
                    collectAllPosts(node.opt(keys.next()), out, depth + 1)
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    collectAllPosts(node.opt(i), out, depth + 1)
                }
            }
        }
    }

    // ---------- 遞迴收集 ----------

    /**
     * 新 shape 收集：
     *  - 主貼候選：任何含 code==shortcode 的 post 物件（data.media 下的主貼）
     *  - 留言：direct_replies.edges[].node.posts.edges[].node（完整 post 物件）
     */
    private fun collectNewShape(
        node: Any?,
        shortcode: String,
        mains: MutableList<JSONObject>,
        replies: MutableList<JSONObject>,
        seenReplyPk: HashSet<String>,
        depth: Int
    ) {
        if (node == null || depth > MAX_DEPTH) return
        when (node) {
            is JSONObject -> {
                if (node.optString("code") == shortcode && mains.none { it === node }) {
                    mains.add(node)
                }
                val ownerId = node.optString("id").substringBefore('_')
                    .ifBlank { node.optString("pk") }
                val ownsConnections = node.optString("code") == shortcode ||
                    (ownerId.isNotBlank() && mains.any {
                        it.optString("id").substringBefore('_').ifBlank { it.optString("pk") } == ownerId
                    })
                if (ownsConnections) {
                    val tpa = node.optJSONObject("text_post_app_info")
                    tpa?.optJSONObject("direct_replies")?.let {
                        collectReplyEdges(it, replies, seenReplyPk, depth)
                    }
                    // 作者的續串獨立於 direct_replies；文字附件常放在此處。
                    val selfPosts = tpa?.optJSONObject("self_thread")?.optJSONObject("posts")
                        ?.optJSONArray("edges")
                    if (selfPosts != null) for (i in 0 until selfPosts.length()) {
                        val post = selfPosts.optJSONObject(i)?.optJSONObject("node") ?: continue
                        val key = post.optString("pk").ifBlank { post.optString("id") }
                        if (key.isBlank() || seenReplyPk.add(key)) replies.add(post)
                    }
                }
                // 已是留言節點：其子層多為 caption/media 細節，不必再深挖別的 direct_replies
                val keys = node.keys()
                while (keys.hasNext()) {
                    collectNewShape(node.opt(keys.next()), shortcode, mains, replies, seenReplyPk, depth + 1)
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    collectNewShape(node.opt(i), shortcode, mains, replies, seenReplyPk, depth + 1)
                }
            }
        }
    }

    /** direct_replies.edges[].node.posts.edges[].node → 每則留言的完整 post 物件 */
    private fun collectReplyEdges(
        directReplies: JSONObject,
        replies: MutableList<JSONObject>,
        seenPk: HashSet<String>,
        depth: Int
    ) {
        if (depth > MAX_DEPTH) return
        val edges = directReplies.optJSONArray("edges") ?: return
        for (i in 0 until edges.length()) {
            val node = edges.optJSONObject(i)?.optJSONObject("node") ?: continue
            val posts = node.optJSONObject("posts")?.optJSONArray("edges") ?: continue
            for (j in 0 until posts.length()) {
                val post = posts.optJSONObject(j)?.optJSONObject("node") ?: continue
                // 依 pk/id 去重（同留言可能在多塊出現）
                val key = post.optString("pk").ifBlank { post.optString("id") }
                if (key.isNotBlank() && !seenPk.add(key)) continue
                if (post.optString("code").isBlank() && post.optJSONObject("caption") == null &&
                    post.optJSONObject("user") == null
                ) continue
                replies.add(post)
            }
        }
    }

    /** 主貼候選完整度評分（同一 post 可能出現多個 stub 塊，取資訊最完整者） */
    private fun mainScore(p: JSONObject): Int {
        var s = 0
        if (p.optJSONObject("user") != null) s += 8
        if (p.optJSONObject("caption") != null) s += 4
        if (p.has("taken_at")) s += 2
        if (p.has("image_versions2") || p.has("video_versions") || p.has("carousel_media")) s += 2
        if (p.optJSONObject("text_post_app_info")?.has("direct_reply_count") == true) s += 2
        s += postText(p).length / 100
        return s
    }

    private fun collectPosts(node: Any?, out: MutableList<JSONObject>, depth: Int) {
        if (node == null || depth > MAX_DEPTH || out.size > 300) return
        when (node) {
            is JSONObject -> {
                val items = node.optJSONArray("thread_items")
                if (items != null) {
                    for (i in 0 until items.length()) {
                        val post = items.optJSONObject(i)?.optJSONObject("post")
                        if (post != null && post.optString("code").isNotBlank()) {
                            out.add(post)
                        }
                    }
                }
                val keys = node.keys()
                while (keys.hasNext()) {
                    collectPosts(node.opt(keys.next()), out, depth + 1)
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    collectPosts(node.opt(i), out, depth + 1)
                }
            }
        }
    }

    // ---------- 貼文文字 ----------

    /** 是否為真正的回覆（排除母串/頂層貼文混入留言） */
    private fun isTrueReply(post: JSONObject): Boolean {
        val tpa = post.optJSONObject("text_post_app_info")
        if (tpa == null) {
            // 免登入 SSR 常缺 tpa：有作者有內文即視為候選，交給 belongsToThread + 時間過濾
            return true
        }
        // 新 shape：is_reply 明確標記
        if (tpa.has("is_reply")) {
            // is_reply==false 可能是母串；但若有 reply_to/root 仍視為回覆（巢狀相容）
            if (tpa.optBoolean("is_reply", false)) return true
            val replyTo = tpa.optJSONObject("reply_to_author")?.optString("username").orEmpty()
            if (replyTo.isNotBlank()) return true
            if (tpa.optJSONObject("root_post_author") != null) return true
            return false
        }
        // 舊 shape 相容：有 reply_to_author 即視為回覆
        val replyTo = tpa.optJSONObject("reply_to_author")?.optString("username").orEmpty()
        if (replyTo.isNotBlank()) return true
        if (tpa.optJSONObject("root_post_author") != null) return true
        // 無任何標記：放行候選，靠 taken_at + 歸屬過濾（避免零留言）
        return true
    }

    /** 回覆是否歸屬本串（避免相關貼文/側欄污染） */
    private fun belongsToThread(
        post: JSONObject,
        mainAuthor: String,
        mainPk: String,
        mainTakenAt: Long = 0L,
        mainAuthorPk: String = ""
    ): Boolean {
        // 時間過濾：明顯早於主串的頂層貼文視為母串排除（容差 5 秒）
        if (mainTakenAt > 0) {
            val pt = post.optLong("taken_at", 0L)
            val tpaTmp = post.optJSONObject("text_post_app_info")
            val isReplyFlag = tpaTmp?.optBoolean("is_reply", false) == true ||
                tpaTmp?.optJSONObject("reply_to_author") != null
            if (!isReplyFlag && pt > 0 && pt + 5 < mainTakenAt) return false
        }
        val tpa = post.optJSONObject("text_post_app_info") ?: return true // 無資訊時放行（舊 shape）
        val replyTo = tpa.optJSONObject("reply_to_author")?.optString("username").orEmpty()
        val replyToId = tpa.optJSONObject("reply_to_author")?.optString("id").orEmpty()
            .ifBlank { tpa.optJSONObject("reply_to_author")?.optString("pk").orEmpty() }
        val rootPk = tpa.optJSONObject("root_post_author")?.optString("pk").orEmpty()
            .ifBlank { tpa.optJSONObject("root_post_author")?.optString("id").orEmpty() }
        // 直接回主串：reply_to == 主作者
        if (replyTo.isNotBlank() && mainAuthor.isNotBlank() &&
            replyTo.equals(mainAuthor, ignoreCase = true)
        ) return true
        // 巢狀回覆：root 指向主串 post pk
        if (rootPk.isNotBlank() && mainPk.isNotBlank() && rootPk == mainPk) return true
        // 新 shape：root_post_author 存的是主串「作者」的 user pk → 比對主作者 pk
        if (rootPk.isNotBlank() && mainAuthorPk.isNotBlank() && rootPk == mainAuthorPk) return true
        // reply_to id 與主串 pk 一致（數字 id 比對）
        if (replyToId.isNotBlank() && mainPk.isNotBlank() && replyToId == mainPk) return true
        // 若三者皆空（舊 shape 無歸屬資訊）：放行，避免誤殺
        if (replyTo.isBlank() && rootPk.isBlank() && replyToId.isBlank()) return true
        // 明確指向他人且與主串無關：可能是相關貼文，排除
        // 但巢狀回覆（回覆別則留言）root 仍應指向主串；若 root 缺失則放行以免誤殺
        return rootPk.isBlank()
    }

    /** 回覆作者多路徑解析：user.username → 直屬 username → author.username */
    private fun resolveReplyAuthor(post: JSONObject): String {
        fun clean(s: String?): String {
            val v = s.orEmpty().trim().trimStart('@')
            if (v.isBlank() || v.equals("null", ignoreCase = true)) return ""
            // 過濾明顯非帳號字串
            if (v.contains(" ") || v.contains("\n") || v.length > 30) return ""
            return v
        }
        clean(post.optJSONObject("user")?.optString("username")).takeIf { it.isNotBlank() }?.let { return it }
        clean(post.optString("username")).takeIf { it.isNotBlank() }?.let { return it }
        clean(post.optJSONObject("author")?.optString("username")).takeIf { it.isNotBlank() }?.let { return it }
        clean(
            post.optJSONObject("text_post_app_info")?.optJSONObject("owner")
                ?.optString("username")
        ).takeIf { it.isNotBlank() }?.let { return it }
        // text_post_app_info.reply_to 的對端不是作者，不取；最後嘗試 pk 對應（無帳號則空）
        return ""
    }

    private val META_REDIRECT_HOSTS = setOf(
        "l.threads.com",
        "l.threads.net",
        "l.instagram.com",
        "l.facebook.com"
    )

    private fun isHttpUrl(url: String): Boolean =
        url.startsWith("http://", ignoreCase = true) || url.startsWith("https://", ignoreCase = true)

    /** 解包 Meta 外部跳轉包裝連結（l.threads.com/?u=...），並還原 HTML &amp; 實體。 */
    fun unwrapRedirectUrl(rawUrl: String?): String {
        val cleaned = rawUrl.orEmpty().trim()
            .takeUnless { it.equals("null", ignoreCase = true) }
            ?.replace("&amp;", "&")
            ?: return ""
        if (cleaned.isBlank()) return ""
        return try {
            val uri = URI(cleaned)
            val host = uri.host?.lowercase().orEmpty()
            if (host !in META_REDIRECT_HOSTS) return cleaned
            val rawQuery = uri.rawQuery.orEmpty()
            if (rawQuery.isBlank()) return cleaned
            val uEncoded = rawQuery.split("&")
                .firstOrNull { it.startsWith("u=") }
                ?.substring(2)
                ?: return cleaned
            var decoded = URLDecoder.decode(uEncoded, "UTF-8").trim()
            if (decoded.startsWith("http%3A", ignoreCase = true) ||
                decoded.startsWith("https%3A", ignoreCase = true)
            ) {
                decoded = URLDecoder.decode(decoded, "UTF-8").trim()
            }
            if (isHttpUrl(decoded)) decoded else cleaned
        } catch (_: Exception) {
            cleaned
        }
    }

    internal fun containsUrl(text: String, url: String): Boolean {
        if (url.isBlank() || text.isBlank()) return false
        if (text.contains(url, ignoreCase = true)) return true
        val noSlash = url.trimEnd('/')
        return noSlash.isNotBlank() && text.contains(noSlash, ignoreCase = true)
    }

    private fun extractHttpUrl(obj: JSONObject?): String? {
        if (obj == null) return null
        return listOf("url", "uri", "href")
            .asSequence()
            .map { unwrapRedirectUrl(obj.optString(it)) }
            .firstOrNull { isHttpUrl(it) }
    }

    /**
     * caption.text 優先；無則拼 text_fragments plaintext。
     *
     * 純分享連結或渲染成連結卡片的貼文／留言有時 caption 不含完整網址，Threads 會把連結放在
     * text_fragments（link_fragment、linkified_*）或 link_preview_attachment / link_preview_response；
     * 這裡會還原截斷網址、解包 l.threads.com/?u= 並補齊缺失的連結。
     */
    fun postText(post: JSONObject): String {
        val rawCap = post.optJSONObject("caption")?.optString("text").orEmpty()
        var caption = if (rawCap == "null") "" else rawCap.trim()

        val textInfo = post.optJSONObject("text_post_app_info")
        val fragments = textInfo?.optJSONObject("text_fragments")?.optJSONArray("fragments")
        val sb = StringBuilder()
        val collectedUrls = mutableListOf<String>()

        if (fragments != null) {
            for (i in 0 until fragments.length()) {
                val fragment = fragments.optJSONObject(i) ?: continue
                val linkFrag = fragment.optJSONObject("link_fragment")
                val linkFragUrl = extractHttpUrl(linkFrag)
                val webUrl = unwrapRedirectUrl(fragment.optString("linkified_web_url")).takeIf(::isHttpUrl)
                val inAppUrl = unwrapRedirectUrl(fragment.optString("linkified_in_app_url")).takeIf(::isHttpUrl)
                val fragUrl = linkFragUrl ?: webUrl ?: inAppUrl
                if (fragUrl != null) collectedUrls.add(fragUrl)

                val displayText = linkFrag?.optString("display_text")
                    ?.takeUnless { it.equals("null", ignoreCase = true) }
                    ?.trim()
                    .orEmpty()
                if (caption.isNotBlank() && fragUrl != null && displayText.isNotBlank() &&
                    (displayText.contains("…") || displayText.contains("...") || !isHttpUrl(displayText)) &&
                    caption.contains(displayText) && !containsUrl(caption, fragUrl)
                ) {
                    caption = caption.replace(displayText, fragUrl)
                }

                val part = fragment.optString("plaintext").takeUnless { it == "null" }.orEmpty()
                if (part.isNotBlank()) {
                    val trimmedPart = part.trim()
                    val resolvedPart = when {
                        fragUrl != null && (trimmedPart.contains("…") || trimmedPart.contains("...") ||
                            !isHttpUrl(trimmedPart) || (displayText.isNotBlank() && trimmedPart == displayText)) ->
                            part.replace(trimmedPart, fragUrl)
                        isHttpUrl(trimmedPart) ->
                            part.replace(trimmedPart, unwrapRedirectUrl(trimmedPart))
                        else -> part
                    }
                    sb.append(resolvedPart)
                    continue
                }
                appendUrlText(sb, fragUrl ?: extractLinkObjectUrl(linkFrag))
            }
        }

        for (previewKey in listOf("link_preview_attachment", "link_preview_response")) {
            extractHttpUrl(textInfo?.optJSONObject(previewKey))?.let { collectedUrls.add(it) }
        }

        var base = if (caption.isNotBlank()) caption else sb.toString().trim()
        for (u in collectedUrls) {
            if (!containsUrl(base, u)) {
                base = if (base.isBlank()) u else "$base\n$u"
            }
        }
        return base.trim()
    }

    fun postInlineStickers(post: JSONObject): List<InlineStickerStore.InlineSticker> {
        val fragments = post.optJSONObject("text_post_app_info")
            ?.optJSONObject("text_fragments")
            ?.optJSONArray("fragments") ?: return emptyList()
        val out = ArrayList<InlineStickerStore.InlineSticker>()
        for (i in 0 until fragments.length()) {
            val fragment = fragments.optJSONObject(i) ?: continue
            val fragType = fragment.optString("fragment_type").orEmpty()
            val stickerObj = fragment.optJSONObject("inline_sticker_fragment")
            if (!fragType.equals("inline_sticker", ignoreCase = true) && stickerObj == null) continue
            val directUrl = stickerObj?.optString("sticker_url").orEmpty()
                .takeIf { it.startsWith("http", ignoreCase = true) }
            val stickerId = stickerObj?.optString("sticker_id").orEmpty()
                .takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) }
            val resolvedUrl = directUrl ?: stickerId?.let { "https://media1.giphy.com/media/$it/200.gif" }
            if (!resolvedUrl.isNullOrBlank()) {
                out.add(InlineStickerStore.InlineSticker(remoteUrl = resolvedUrl))
            }
        }
        return out
    }

    private fun extractLinkObjectUrl(link: JSONObject?): String? {
        if (link == null) return null
        extractHttpUrl(link)?.let { return it }
        return listOf("text", "display_text", "title")
            .asSequence()
            .map { link.optString(it).trim() }
            .firstOrNull { it.isNotBlank() && !it.equals("null", ignoreCase = true) }
    }

    private fun appendUrlText(out: StringBuilder, value: String?) {
        val text = value.orEmpty().trim()
        if (text.isNotBlank() && text != "null" && !out.contains(text)) {
            if (out.isNotEmpty()) out.append(' ')
            out.append(text)
        }
    }

    // ---------- 媒體 ----------

    fun postMedia(post: JSONObject): List<FetchedMedia> = postMedia(post, emptySet())

    private fun postMedia(post: JSONObject, inheritedExcludedUrls: Set<String>): List<FetchedMedia> {
        // Threads 的留言物件可能同時帶有作者 profile_pic_url；若只靠 URL
        // 關鍵字過濾，網址格式變更時會把作者頭像誤當成留言圖片。
        val excludedUrls = inheritedExcludedUrls + profileImageUrls(post)

        // GIF：giphy 直連 .gif
        val gif = post.optJSONObject("giphy_media_info")
            ?.optJSONObject("images")
            ?.optJSONObject("fixed_height")
            ?.optString("url").orEmpty()
        if (gif.isNotBlank() && !isExcludedMediaUrl(gif, excludedUrls)) {
            return listOf(FetchedMedia(kind = "IMAGE", remoteUrl = gif))
        }

        // 輪播：逐項取（影片優先，否則最大圖）
        val carousel = post.optJSONArray("carousel_media")
        if (carousel != null && carousel.length() > 0) {
            val out = mutableListOf<FetchedMedia>()
            for (i in 0 until minOf(carousel.length(), 20)) {
                val item = carousel.optJSONObject(i) ?: continue
                out.addAll(mediaFromItem(item, excludedUrls))
            }
            if (out.isNotEmpty()) return out.take(20)
        }

        // 單一媒體（可能回傳多筆：音訊附件 = 聲音 + 封面圖）
        val single = mediaFromItem(post, excludedUrls)
        if (single.isNotEmpty()) return single

        // 轉發包裝：quoted_attachment_post / linked_inline_media（遞迴一層）
        val tpa = post.optJSONObject("text_post_app_info")
        val wrappers = listOf(
            tpa?.optJSONObject("share_info")?.optJSONObject("quoted_attachment_post"),
            tpa?.optJSONObject("linked_inline_media")
        )
        for (w in wrappers) {
            if (w == null) continue
            val inner = postMedia(w, excludedUrls)
            if (inner.isNotEmpty()) return inner
        }

        // 外部連結預覽圖（link_preview_attachment）
        val linkPreview = tpa?.optJSONObject("link_preview_attachment")
        val linkImg = linkPreview?.optString("image_url").orEmpty().takeUnless { it == "null" }.orEmpty()
        if (linkImg.startsWith("http") && !isExcludedMediaUrl(linkImg, excludedUrls)) {
            return listOf(FetchedMedia(kind = "IMAGE", remoteUrl = linkImg))
        }

        return emptyList()
    }

    private fun mediaFromItem(item: JSONObject, excludedUrls: Set<String>): List<FetchedMedia> {
        // video_versions：同檔多版，取首個有效 url（cobalt 同策略）
        val videos = item.optJSONArray("video_versions")
        if (videos != null) {
            for (i in 0 until videos.length()) {
                val url = videos.optJSONObject(i)?.optString("url").orEmpty()
                if (url.startsWith("http") && !isExcludedMediaUrl(url, excludedUrls)) {
                    return listOf(FetchedMedia(kind = "VIDEO", remoteUrl = url))
                }
            }
        }
        // image_versions2.candidates：大→小排序，取首個（最大）
        val candidates = item.optJSONObject("image_versions2")?.optJSONArray("candidates")
        if (candidates != null) {
            for (i in 0 until candidates.length()) {
                val c = candidates.optJSONObject(i) ?: continue
                val url = c.optString("url")
                if (url.startsWith("http") && !isExcludedMediaUrl(url, excludedUrls)) {
                    return listOf(
                        FetchedMedia(
                            kind = "IMAGE",
                            remoteUrl = url,
                            width = c.optInt("width", 0),
                            height = c.optInt("height", 0)
                        )
                    )
                }
            }
        }
        // 音訊附件（2026-11 實測 music 貼文 DfTrNv0D9nw / share/BAckR3y4Sp）：
        // 聲音貼文 image_versions2.candidates 為空、video_versions 為 null，
        // 聲音本體在 text_app_music_info 的 DASH manifest（BaseURL 為可直接播放的 mp4）。
        audioFromItem(item)?.let { return it }
        return emptyList()
    }

    /**
     * 音訊附件抽取（聲音貼文 / 音樂貼文）。
     *
     * 確認 shape（text_app_music_info，__typename=XDTMusicConsumableVideo）：
     *   text_app_music_info.music_consumable_video.audio_metadata.audio_asset{
     *     dash_manifest: "<MPD…><BaseURL>https://video-*.fbcdn.net/….mp4?…</BaseURL>…"（JSON 字串內嵌 XML）
     *     display_title.text / display_artist.text（歌曲名 / 歌手）
     *     large_display_image.downloadable_uri（封面大圖）、display_image.downloadable_uri（封面小圖）
     *   }
     *
     * 回傳 [AUDIO(聲音mp4), IMAGE(封面)] 兩筆：封面讓詳情頁看得到內容，
     * AUDIO 走既有影片播放器（VideoView 可直接播 audio-only mp4，畫面以封面當海報）。
     * 另容錯未來語音貼文可能的 audio{audio_src|audio_url|url} 形狀。
     */
    private fun audioFromItem(item: JSONObject): List<FetchedMedia>? {
        val asset = item.optJSONObject("text_app_music_info")
            ?.optJSONObject("music_consumable_video")
            ?.optJSONObject("audio_metadata")
            ?.optJSONObject("audio_asset")

        val out = mutableListOf<FetchedMedia>()
        if (asset != null) {
            // 封面：大圖優先，退回小圖（dl=1 參數保留，CDN 直連用）
            fun coverUri(obj: JSONObject?): String {
                val uri = obj?.optString("downloadable_uri").orEmpty()
                return uri.takeIf { it.startsWith("http") }.orEmpty()
            }
            val cover = coverUri(asset.optJSONObject("large_display_image"))
                .ifBlank { coverUri(asset.optJSONObject("display_image")) }
            val audioUrl = extractDashAudioBaseUrl(asset.optString("dash_manifest").orEmpty())
            // 曲名/歌手/封面/跑動歌詞：編成 meta 附在 AUDIO 媒體上，
            // 存檔時注入 rawJsonMin（詳情頁歌詞卡 + 匯出檔案的 metadata 用）
            val meta = buildAudioMeta(asset, cover)
            val metaJson = if (meta != null) AudioMetaStore.encode(meta) else ""
            if (audioUrl.startsWith("http")) out.add(FetchedMedia(kind = "AUDIO", remoteUrl = audioUrl, audioMetaJson = metaJson))
            if (cover.isNotBlank()) {
                out.add(FetchedMedia(kind = "IMAGE", remoteUrl = cover))
            }
        }
        if (out.isNotEmpty()) return out

        // 未來語音貼文容錯：post.audio{audio_src|audio_url|url}（目前實測值為 null）
        val audio = item.optJSONObject("audio")
        if (audio != null) {
            for (key in listOf("audio_src", "audio_url", "url", "uri")) {
                val u = audio.optString(key).orEmpty()
                if (u.startsWith("http") && !u.equals("null", ignoreCase = true)) {
                    return listOf(FetchedMedia(kind = "AUDIO", remoteUrl = u))
                }
            }
        }
        return null
    }

    /**
     * 音訊 asset → metadata（2026-11 實測 DfTrNv0D9nw shape）：
     *   display_title.text（曲名）/ display_artist.text（歌手）
     *   lyrics{available, lines[{line{text}, start_time_in_ms, end_time_in_ms}]}（跑動歌詞逐行時間軸）
     */
    private fun buildAudioMeta(asset: JSONObject, cover: String): AudioMetaStore.AudioMeta? {
        val title = asset.optJSONObject("display_title")?.optString("text").orEmpty()
        val artist = asset.optJSONObject("display_artist")?.optString("text").orEmpty()
        val lines = mutableListOf<AudioMetaStore.LyricLine>()
        val lyrics = asset.optJSONObject("lyrics")
        // available=false 時不該有 lines；鍵缺失則照常解析
        if (lyrics != null && lyrics.optBoolean("available", true)) {
            val linesArr = lyrics.optJSONArray("lines")
            for (i in 0 until (linesArr?.length() ?: 0)) {
                val entry = linesArr?.optJSONObject(i) ?: continue
                val line = entry.optJSONObject("line") ?: continue
                val text = line.optString("text")
                if (text.isBlank()) continue
                lines.add(
                    AudioMetaStore.LyricLine(
                        text = text,
                        startMs = entry.optLong("start_time_in_ms", 0L),
                        endMs = entry.optLong("end_time_in_ms", 0L)
                    )
                )
            }
        }
        if (title.isBlank() && artist.isBlank() && cover.isBlank() && lines.isEmpty()) return null
        return AudioMetaStore.AudioMeta(title = title, artist = artist, coverUrl = cover, lyrics = lines)
    }

    /**
     * 從 DASH manifest（MPD XML 字串）抽出可直接播放的音訊 URL。
     * 音樂貼文的 manifest 只有一個 audio AdaptationSet；防未來混入 video 時
     * 優先取 mimeType/contentType 為 audio 的 Representation 的 BaseURL。
     * XML 內 URL 參數帶 & 實體，需還原成 &（否則 CDN 參數會被截斷）。
     */
    private fun extractDashAudioBaseUrl(mpd: String): String {
        if (mpd.isBlank() || !mpd.contains("<BaseURL")) return ""
        // \u0026 = &。實體字串用 unicode escape 組裝，避免原始碼被實體解碼破壞。
        val amp = "\u0026"
        fun unescapeXml(s: String): String = s
            .replace("${amp}amp;", amp)
            .replace("${amp}lt;", "<")
            .replace("${amp}gt;", ">")
            .replace("${amp}quot;", "\"")
            .replace("${amp}apos;", "'")
        val reps = Regex("""<Representation\b[^>]*>.*?</Representation>""", RegexOption.DOT_MATCHES_ALL)
            .findAll(mpd).toList()
        val audioRep = reps.firstOrNull { block ->
            block.value.contains("mimeType=\"audio", ignoreCase = true) ||
                block.value.contains("contentType=\"audio", ignoreCase = true)
        } ?: reps.firstOrNull()
        val scope = audioRep?.value ?: mpd
        val bu = Regex("""<BaseURL>(.*?)</BaseURL>""", RegexOption.DOT_MATCHES_ALL).find(scope) ?: return ""
        return unescapeXml(bu.groupValues[1].trim())
    }

    private fun profileImageUrls(post: JSONObject): Set<String> = buildSet {
        fun addProfileUrl(owner: JSONObject?) {
            owner?.optString("profile_pic_url").orEmpty()
                .takeIf { it.startsWith("http") }
                ?.let { add(normalizeMediaUrl(it)) }
        }
        addProfileUrl(post.optJSONObject("user"))
        addProfileUrl(post.optJSONObject("owner"))
        addProfileUrl(post.optJSONObject("author"))
        addProfileUrl(post.optJSONObject("text_post_app_info")?.optJSONObject("owner"))
    }

    private fun isExcludedMediaUrl(url: String, excludedUrls: Set<String>): Boolean =
        normalizeMediaUrl(url) in excludedUrls

    private fun normalizeMediaUrl(url: String): String = url.substringBefore('?').trim()
}
