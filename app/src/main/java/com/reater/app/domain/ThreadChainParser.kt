package com.reater.app.domain

import com.reater.app.data.local.entity.ItemDetail
import com.reater.app.data.local.entity.MediaEntity
import com.reater.app.data.remote.MediaDedup
import org.json.JSONObject

data class ThreadPostBlock(
    val author: String,
    val isParent: Boolean,
    val body: String,
    /** 區塊標籤：「母文」/「分享」，主文為 null */
    val label: String? = null,
    val isVerified: Boolean = false
)

/**
 * 螺紋串文區塊與跨層媒體歸屬解析器。
 */
object ThreadChainParser {

    /** 母文前綴：【母文 @author】 */
    private val THREAD_ROOT_PREFIX = Regex("""^【母文\s*@([^】]+)】""")

    /**
     * 分享分隔線（必須自成一行）：--- 分享 @handle ---
     * handle 允許點/底線/連字號；行尾僅允許空白，內文裡的零散 --- 不會誤判。
     */
    private val THREAD_SHARE_SEP =
        Regex("""(?m)^[ \t]*---[ \t]*分享[ \t]*@([^\r\n]+?)[ \t]*---[ \t]*\r?$""")

    /**
     * 解析螺紋鏈為有序區塊（母文 → … → 主文）。
     *
     * 支援 N 層：「留言的留言」會存成
     * 【母文 @A】a\n\n--- 分享 @B ---\nb\n\n--- 分享 @C ---\nc。
     * 舊版只拆首尾兩層，中間層會殘留成 --- 分享 @B --- 原文（看起來像 3 層亂文）；
     * 此處把每一層都拆成獨立區塊，由 UI 逐塊渲染。
     */
    fun parseThreadChain(rawBody: String, defaultAuthor: String): List<ThreadPostBlock> {
        val trimmed = rawBody.trim()
        if (trimmed.isEmpty()) return listOf(ThreadPostBlock(defaultAuthor, false, ""))
        val rootMatch = THREAD_ROOT_PREFIX.find(trimmed)
            ?: return listOf(ThreadPostBlock(defaultAuthor, false, trimmed))
        val rootAuthor = rootMatch.groupValues[1].trim().trimStart('@').trim()
        if (rootAuthor.isBlank()) return listOf(ThreadPostBlock(defaultAuthor, false, trimmed))
        val rest = trimmed.substring(rootMatch.range.last + 1)
        val seps = THREAD_SHARE_SEP.findAll(rest).toList()
        if (seps.isEmpty()) {
            // 只有母文前綴、無分享分隔：單一母文塊（由 UI 當主文渲染，保留媒體/數據列）
            return listOf(ThreadPostBlock(rootAuthor, true, rest.trim(), label = "母文"))
        }
        val blocks = ArrayList<ThreadPostBlock>(seps.size + 1)
        blocks.add(
            ThreadPostBlock(
                author = rootAuthor,
                isParent = true,
                body = rest.substring(0, seps[0].range.first).trim(),
                label = "母文"
            )
        )
        for (i in seps.indices) {
            var handle = seps[i].groupValues[1].trim().trimStart('@').trim()
            // 防呆：分隔行 @ 後若夾雜空白，一律取第一段當帳號
            handle = handle.split(Regex("\\s+")).firstOrNull()?.trim().orEmpty()
            if (handle.isBlank()) handle = defaultAuthor
            val start = seps[i].range.last + 1
            val end = if (i + 1 < seps.size) seps[i + 1].range.first else rest.length
            val body = rest.substring(start, end).trim()
            val isLast = (i == seps.lastIndex)
            blocks.add(
                ThreadPostBlock(
                    author = handle,
                    isParent = !isLast,
                    body = body,
                    label = if (isLast) null else "分享"
                )
            )
        }
        // 避免病態堆疊拖慢渲染
        return blocks.take(6)
    }

    /**
     * 留言鏈各區塊媒體歸屬（對應圖3/圖4 錯亂修正）。
     *
     * 新存檔：ThreadPostRepository.buildChainRawJson 已把每層祖先 + 主文各自的
     * remoteUrl 寫進 ItemEntity.rawJsonMin（chainMedia/mainMedia），此處用
     * remoteUrl 反查 MediaEntity（取 localPath 離線檔）逐塊還原。
     * 例：母文 pito 銀晝戰績/裝備/排行圖 → 母文塊；子文 1yuunu2 提問（無圖）→ 空。
     *
     * 舊存檔（rawJsonMin 無 chainMedia，只有合併後的 item.media）：
     * 合併順序恆為「祖先在前、子文在後」，且子留言通常無圖（如黃色盾牌提問），
     * 若仍全掛在最後一塊子文下就會出現「留言配主文圖」。因此舊資料一律把
     * 全部媒體歸還給第一塊母文，主文顯示空並由 UI 標註「舊資料已自動歸位」。
     */
    fun resolveThreadBlockMedia(
        item: ItemDetail,
        blocks: List<ThreadPostBlock>
    ): List<List<MediaEntity>> {
        if (blocks.isEmpty()) return emptyList()
        // 單塊：已存髒資料可能含同內容多變體（多解析度/多碼率存成多列），顯示前先正規化去重
        if (blocks.size == 1) return listOf(
            MediaDedup.distinctEntities(item.media.sortedBy { it.position })
        )
        // 正規化查表：同一內容不同清晰度 URL 視為同一媒體（byUrl 同時支援精確與正規化命中）
        val byUrlExact = item.media.associateBy { it.remoteUrl }
        val byUrlNorm = LinkedHashMap<String, MediaEntity>()
        for (m in item.media.sortedBy { it.position }) {
            byUrlNorm.putIfAbsent(
                MediaDedup.normalizeKey(m.remoteUrl),
                m
            )
        }
        fun lookup(url: String): MediaEntity? {
            byUrlExact[url]?.let { return it }
            return byUrlNorm[MediaDedup.normalizeKey(url)]
        }
        try {
            val raw = item.item.rawJsonMin
            if (raw.isNotBlank() && raw.contains("chainMedia")) {
                val root = JSONObject(raw)
                val chainArr = root.optJSONArray("chainMedia")
                val mainArr = root.optJSONArray("mainMedia")
                if (chainArr != null) {
                    val out = ArrayList<List<MediaEntity>>(blocks.size)
                    // 祖先塊：blocks[0..n-2] ← chainMedia[0..]
                    for (i in 0 until blocks.size - 1) {
                        val urls = chainArr.optJSONObject(i)?.optJSONArray("media")
                        val list = ArrayList<MediaEntity>()
                        if (urls != null) {
                            for (j in 0 until urls.length()) {
                                val u = urls.optString(j).trim()
                                if (u.isBlank()) continue
                                lookup(u)?.let { list.add(it) }
                                    ?: run {
                                        // 離線檔遺失仍用遠端顯示，避免整塊消失
                                        list.add(
                                            MediaEntity(
                                                itemId = item.item.id,
                                                kind = "IMAGE",
                                                remoteUrl = u,
                                                localPath = "",
                                                position = -1
                                            )
                                        )
                                    }
                            }
                        }
                        out.add(list)
                    }
                    // 主文塊 ← mainMedia
                    val mainList = ArrayList<MediaEntity>()
                    if (mainArr != null) {
                        for (j in 0 until mainArr.length()) {
                            val u = mainArr.optString(j).trim()
                            if (u.isBlank()) continue
                            lookup(u)?.let { mainList.add(it) }
                                ?: run {
                                    mainList.add(
                                        MediaEntity(
                                            itemId = item.item.id,
                                            kind = "IMAGE",
                                            remoteUrl = u,
                                            localPath = "",
                                            position = -1
                                        )
                                    )
                                }
                        }
                    }
                    out.add(mainList)
                    // 跨塊去重：同一內容同時出現在母文與主文映射時只留首次，避免雙份顯示；
                    // 塊內同內容多變體也只留首個（含已存髒資料）
                    val deduped = ArrayList<List<MediaEntity>>(out.size)
                    val seen = LinkedHashSet<String>()
                    for (block in out) {
                        val kept = ArrayList<MediaEntity>(block.size)
                        for (m in MediaDedup.distinctEntities(block)) {
                            val key = MediaDedup.normalizeKey(m.remoteUrl)
                                .ifBlank { m.remoteUrl.trim() }
                            if (key.isBlank() || !seen.add(key)) continue
                            kept.add(m)
                        }
                        deduped.add(kept)
                    }
                    // 容錯：解析成功但全空、而 item.media 非空（去重/寫入異常）→ 回退舊邏輯
                    if (deduped.flatten().isEmpty() && item.media.isNotEmpty()) {
                        return listOf(
                            MediaDedup.distinctEntities(
                                item.media.sortedBy { it.position }
                            )
                        ) + List(blocks.size - 1) { emptyList<MediaEntity>() }
                    }
                    return deduped
                }
            }
        } catch (_: Exception) {
            // 落到舊資料相容
        }
        // 舊資料相容：全部歸還母文（blocks[0]），子文清空（顯示前先去重，避免已存雙份）
        val sorted = MediaDedup.distinctEntities(item.media.sortedBy { it.position })
        return listOf(sorted) + List(blocks.size - 1) { emptyList<MediaEntity>() }
    }

    /** 是否為舊合併資料（無 chainMedia 映射、卻有多塊 + 有媒體）：需顯示歸位提示 */
    fun isLegacyMergedMedia(item: ItemDetail, blocks: List<ThreadPostBlock>): Boolean {
        if (blocks.size <= 1 || item.media.isEmpty()) return false
        return !item.item.rawJsonMin.contains("chainMedia")
    }
}
