package com.reater.app.data.repository

import androidx.room3.withWriteTransaction
import android.content.Context
import com.reater.app.R
import com.reater.app.data.local.AppDatabase
import com.reater.app.data.local.dao.CategoryDao
import com.reater.app.data.local.dao.AiRunDao
import com.reater.app.data.local.dao.CommentDao
import com.reater.app.data.local.dao.ItemDao
import com.reater.app.data.local.dao.MediaDao
import com.reater.app.data.local.dao.TagDao
import com.reater.app.data.local.entity.CommentEntity
import com.reater.app.data.local.entity.AiRunEntity
import com.reater.app.data.local.entity.ItemDetail
import com.reater.app.data.local.entity.ItemEntity
import com.reater.app.data.local.entity.MediaEntity
import com.reater.app.data.local.entity.ItemTagCrossRef
import com.reater.app.data.local.entity.TagEntity
import com.reater.app.data.local.entity.UserEditEntity
import com.reater.app.data.remote.FetchedPostResult
import com.reater.app.data.remote.AiAnalysisResult
import com.reater.app.data.remote.OpenAiUsage
import com.reater.app.data.remote.ThreadsGraphQLClient
import com.reater.app.domain.OnDeviceClassifier
import com.reater.app.domain.UrlParser
import com.reater.app.domain.TextAttachmentStore
import com.reater.app.data.remote.threads.TopicTags
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import com.reater.app.domain.CustomKeywordRule
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ThreadPostRepository @Inject constructor(
    private val database: AppDatabase,
    private val itemDao: ItemDao,
    private val commentDao: CommentDao,
    private val mediaDao: MediaDao,
    private val tagDao: TagDao,
    private val categoryDao: CategoryDao,
    private val aiRunDao: AiRunDao,
    private val graphQLClient: ThreadsGraphQLClient,
    private val classifier: OnDeviceClassifier,
    private val settingsRepository: SettingsRepository,
    @ApplicationContext private val context: Context
) {

    fun observeAllPosts(): Flow<List<ItemDetail>> = itemDao.observeAllItemDetails()
    fun observeUnreadPosts(): Flow<List<ItemDetail>> = itemDao.observeUnreadItemDetails()
    fun observeFavoritePosts(): Flow<List<ItemDetail>> = itemDao.observeFavoriteItemDetails()

    /** 重新抓回的音訊貼文來源（fbcdn 網址具時效性，過期後匯出/播放前需重抓） */
    data class RefreshedAudioSources(
        val audioUrl: String,
        val posterUrl: String,
        val audioMetaJson: String
    )

    /**
     * 重抓貼文取得「新鮮的」音訊網址/封面網址/曲名歌手歌詞 metadata。
     * 舊存檔的 fbcdn 網址會過期（下載 403）、且較舊存檔可能沒有注入 audio_meta，
     * 匯出與歌詞卡在來源失效時以此回復。抓不到或非音訊貼文回 null。
     */
    suspend fun refreshAudioPostSources(
        canonicalUrl: String,
        shortcode: String
    ): RefreshedAudioSources? = withContext(Dispatchers.IO) {
        runCatching {
            val fetched = graphQLClient
                .fetchPostByPostIdOrShortcode(canonicalUrl.ifBlank { shortcode }, shortcode)
                .getOrNull() ?: return@runCatching null
            val audio = fetched.media.firstOrNull {
                it.kind.equals("AUDIO", true) && it.remoteUrl.startsWith("http")
            } ?: return@runCatching null
            val cover = fetched.media.firstOrNull {
                it.kind.equals("IMAGE", true) && it.remoteUrl.startsWith("http")
            }
            RefreshedAudioSources(
                audioUrl = audio.remoteUrl,
                posterUrl = cover?.remoteUrl.orEmpty(),
                audioMetaJson = audio.audioMetaJson
            )
        }.getOrNull()
    }

    fun searchPosts(query: String): Flow<List<ItemDetail>> {
        val clean = query.trim()
        if (clean.codePointCount(0, clean.length) < 3) return itemDao.searchItemDetails(clean)
        val quoted = "\"${clean.replace("\"", "\"\"")}\""
        return itemDao.searchItemDetailsFts(quoted)
    }
    fun observePostDetail(id: Long): Flow<ItemDetail?> = itemDao.observeItemDetailById(id)
    suspend fun getItemDetailById(id: Long): ItemDetail? = itemDao.getItemDetailById(id)

    /**
     * 儲存畫面分類預選：同主題優先、同作者其次。
     * 各自取過往「最常用」分類（次數相同取最近使用）；都無紀錄回 null（呼叫方沿用全域上次選擇）。
     */
    suspend fun suggestCategoryId(
        authorHandle: String,
        topicTag: String,
        bodyText: String = "",
        commentsText: String = ""
    ): Long? {
        // 1. 智慧分類（特定自訂關鍵字、基礎領域關鍵字、歷史分類關聯學習）優先
        val smartCat = classifyPostSmartly(
            bodyText = bodyText,
            commentsText = commentsText,
            authorHandle = authorHandle,
            topicTag = topicTag
        )
        if (smartCat != null) return smartCat

        // 2. 同主題最常用分類
        val topic = topicTag.trim()
        if (topic.isNotBlank()) {
            itemDao.getMostFrequentCategoryByTopic(topic)?.let { return it.categoryId }
        }

        // 3. 同作者最常用分類
        val author = authorHandle.trim()
        val authorRuleEnabled = settingsRepository.smartRuleAuthorEnabled.first()
        if (authorRuleEnabled && author.isNotBlank() && !author.equals("threads_user", ignoreCase = true)) {
            itemDao.getMostFrequentCategoryByAuthor(author)?.let { return it.categoryId }
        }
        return null
    }


    private val ruleJson = Json { ignoreUnknownKeys = true }

    /**
     * 智慧分類三大核心規則評估：
     * 1. 最高級自訂比對：特定關鍵字比對，命中時優先歸入指定分類（或標籤）。
     * 2. 根據作者名稱去分類：若開關啟用且作者有效，依歷史紀錄自動歸類。
     * 3. 自動根據內文關鍵字去分類：若開關啟用，以分類關鍵字庫自動歸類。
     */
    suspend fun classifyPostSmartly(
        bodyText: String,
        commentsText: String = "",
        authorHandle: String = "",
        topicTag: String = "",
        excludeItemId: Long? = null,
        onCustomTagMatched: ((String) -> Unit)? = null
    ): Long? {
        val cleanedBodyAndComments = OnDeviceClassifier.stripNoise("$bodyText $commentsText")
        val combinedSearchText = "${authorHandle.lowercase()} ${topicTag.lowercase()} $cleanedBodyAndComments".trim()

        // 規則三（最高級自訂比對）：特定關鍵字比對
        val customRulesJson = settingsRepository.smartRuleCustomKeywordsJson.first()
        val customRules = runCatching {
            ruleJson.decodeFromString<List<CustomKeywordRule>>(customRulesJson)
        }.getOrDefault(emptyList())

        var matchedCategoryId: Long? = null
        for (rule in customRules) {
            if (!rule.isEnabled) continue
            val kws = rule.keyword.split(Regex("[,，、;；\\s]+")).map { it.trim().lowercase() }.filter { it.isNotEmpty() }
            if (kws.any { OnDeviceClassifier.containsKeyword(combinedSearchText, it) }) {
                if (rule.targetTagName.isNotBlank()) {
                    onCustomTagMatched?.invoke(rule.targetTagName.trim())
                }
                if (rule.targetCategoryId != null && matchedCategoryId == null) {
                    matchedCategoryId = rule.targetCategoryId
                }
            }
        }
        if (matchedCategoryId != null) {
            return matchedCategoryId
        }

        // 規則一：自動根據內文關鍵字去分類（開關；優先於作者紀錄，避免內容主題被過往作者分類覆蓋）
        val contentRuleEnabled = settingsRepository.smartRuleContentKeywordsEnabled.first()
        if (contentRuleEnabled) {
            val titlePrefix = if (topicTag.isNotBlank()) "#$topicTag " else ""
            val classResult = classifier.classify(
                titleScope = titlePrefix + authorHandle + " " + bodyText.take(80),
                bodyScope = "$bodyText $commentsText",
                excludeItemId = excludeItemId
            )
            // 只在有足夠信心時才回傳分類結果，避免無關鍵字命中時落入預設分類
            if (classResult.categoryId != null && classResult.score >= 2) {
                return classResult.categoryId
            }
        }

        // 規則二：根據作者名稱去分類（開關；當內文未命中關鍵字時作為補充依據）
        val authorRuleEnabled = settingsRepository.smartRuleAuthorEnabled.first()
        if (authorRuleEnabled && authorHandle.isNotBlank() && !authorHandle.equals("threads_user", ignoreCase = true)) {
            val trimmedAuthor = authorHandle.trim()
            val authorCat = if (excludeItemId != null) {
                itemDao.getMostFrequentCategoryByAuthorExcluding(trimmedAuthor, excludeItemId)?.categoryId
            } else {
                itemDao.getMostFrequentCategoryByAuthor(trimmedAuthor)?.categoryId
            }
            if (authorCat != null) return authorCat
        }

        return null
    }

    /**
     * 批次對貼文重新套用智慧分類規則
     */
    suspend fun applySmartClassificationToAll(onlyUnclassified: Boolean = true): Int {
        val allItems = itemDao.observeAllItemDetails().first()
        val targetItems = if (onlyUnclassified) {
            allItems.filter { it.userEdit?.categoryId == null }
        } else {
            allItems
        }
        var updatedCount = 0
        for (item in targetItems) {
            val customTags = mutableSetOf<String>()
            val newCatId = classifyPostSmartly(
                bodyText = item.displayBody,
                commentsText = item.comments.joinToString(" ") { it.text },
                authorHandle = item.item.authorHandle,
                topicTag = item.item.topicTag,
                excludeItemId = item.item.id,
                onCustomTagMatched = { customTags.add(it) }
            )
            if (newCatId != null && newCatId != item.userEdit?.categoryId) {
                val currentEdit = itemDao.getUserEditByItemId(item.item.id)
                val newEdit = currentEdit?.copy(
                    categoryId = newCatId,
                    editedAt = System.currentTimeMillis()
                ) ?: UserEditEntity(
                    itemId = item.item.id,
                    categoryId = newCatId,
                    editedAt = System.currentTimeMillis()
                )
                itemDao.insertUserEdit(newEdit)
                updatedCount++
            }
            for (customTag in customTags) {
                val tagId = tagDao.getTagByName(customTag)?.id ?: tagDao.insertTag(TagEntity(name = customTag)).let { inserted ->
                    if (inserted >= 0) inserted else tagDao.getTagByName(customTag)?.id
                }
                if (tagId != null && tagId > 0) {
                    tagDao.insertItemTagCrossRef(ItemTagCrossRef(item.item.id, tagId))
                }
            }
        }
        return updatedCount
    }

    class SaveConflictException(val isInTrash: Boolean, message: String) : IllegalStateException(message)

    suspend fun savePost(
        canonicalUrl: String,
        shortcode: String,
        authorHandle: String,
        bodyText: String,
        commentsText: String,
        manualNote: String,
        manualSummary: String,
        categoryId: Long?,
        fetchedResult: FetchedPostResult? = null,
        isFavorite: Boolean = false,
        categoryExplicitlySelected: Boolean = false,
        manualNoteEdited: Boolean = false,
        saveAsNew: Boolean = false,
        overwriteConfirmed: Boolean = false,
        platform: String = com.reater.app.domain.UrlParser.PLATFORM_THREADS
    ): Long = database.withWriteTransaction {
        // 子串分享（母文存在時）：免 DB 遷移，把母文前綴進 body、母文媒體排前面合併存檔。
        // 例 D-J：【母文 @yw202087】下一位勇者… + 分享 @l.m.sheng_1024 永遠空租吧；媒體 = 母圖 + 子（子無圖則只有母圖）。
        // 「留言的留言」為多層鏈：【母文 @A】a + 分享 @B b + 分享 @主 c（詳情頁逐塊渲染）。
        val combinedBody: String = if (
            fetchedResult != null &&
            (
                (fetchedResult.parentChain.isNotEmpty() &&
                    fetchedResult.parentChain.first().shortcode.isNotBlank() &&
                    fetchedResult.parentChain.first().bodyText.isNotBlank()) ||
                    (fetchedResult.parentShortcode.isNotBlank() &&
                        fetchedResult.parentBodyText.isNotBlank())
                )
        ) {
            val childBody = fetchedResult.bodyText.ifBlank { bodyText }
            // ViewModel 預覽已合併過則不再重複前綴
            if (childBody.startsWith("【母文 @")) childBody
            else if (fetchedResult.parentChain.isNotEmpty()) {
                val sb = StringBuilder()
                val root = fetchedResult.parentChain.first()
                sb.append("【母文 @${root.authorHandle}】${root.bodyText}")
                for (mid in fetchedResult.parentChain.drop(1)) {
                    sb.append("\n\n--- 分享 @${mid.authorHandle} ---\n${mid.bodyText}")
                }
                sb.append("\n\n--- 分享 @${fetchedResult.authorHandle} ---\n$childBody")
                sb.toString()
            }
            else "【母文 @${fetchedResult.parentAuthorHandle}】${fetchedResult.parentBodyText}\n\n--- 分享 @${fetchedResult.authorHandle} ---\n$childBody"
        } else {
            fetchedResult?.bodyText?.takeIf { it.isNotBlank() } ?: bodyText
        }
        val combinedMedia = if (
            fetchedResult != null && (fetchedResult.parentMedia.isNotEmpty() || fetchedResult.parentChain.any { it.media.isNotEmpty() })
        ) {
            // 祖先鏈媒體（root 在前）排前面，免遷移合併存檔；
            // 同一內容不同清晰度 URL 只留首份，避免雙份影片/圖片
            val chainMedia = fetchedResult.parentChain.flatMap { it.media }
            com.reater.app.data.remote.MediaDedup.distinctFetched(
                (chainMedia + fetchedResult.parentMedia) + fetchedResult.media
            )
        } else {
            fetchedResult?.media.orEmpty()
        }
        // 留言鏈各區塊媒體歸屬（免 DB 遷移，編碼進 rawJsonMin；詳情頁逐塊渲染用）。
        // 圖3/圖4 錯亂根因：舊版合併後全部掛在子文底下，母文圖（銀晝戰績/裝備/排行）
        // 全跑到「@1yuunu2 黃色盾牌」留言下。此處記錄 chainMedia/mainMedia 的 remoteUrl，
        // 詳情頁用 remoteUrl 反查 MediaEntity（取 localPath）逐塊顯示。
        val resolvedRawJsonBase: String = if (fetchedResult != null &&
            (fetchedResult.parentChain.isNotEmpty() || fetchedResult.parentMedia.isNotEmpty())
        ) {
            buildChainRawJson(fetchedResult)
        } else {
            fetchedResult?.rawJsonMin.orEmpty()
        }
        val resolvedRawJson = if (fetchedResult != null) {
            TextAttachmentStore.withTextAttachment(resolvedRawJsonBase, fetchedResult.textAttachment)
        } else {
            resolvedRawJsonBase
        }
        // 音訊 metadata（曲名/歌手/封面/歌詞）免遷移注入 rawJsonMin：以 normalizeKey(remoteUrl) 為鍵，
        // 詳情頁歌詞卡與匯出（封面影片/含 metadata 音樂檔）用 remoteUrl 反查
        val audioMetaMap = LinkedHashMap<String, com.reater.app.domain.AudioMetaStore.AudioMeta>()
        for (m in combinedMedia) {
            val meta = com.reater.app.domain.AudioMetaStore.decode(m.audioMetaJson) ?: continue
            val key = com.reater.app.data.remote.MediaDedup.normalizeKey(m.remoteUrl)
            if (key.isNotBlank()) audioMetaMap.putIfAbsent(key, meta)
        }
        val resolvedRawJsonWithAudio = if (audioMetaMap.isEmpty()) resolvedRawJson else
            com.reater.app.domain.AudioMetaStore.withAudioMeta(resolvedRawJson, audioMetaMap)
        val combinedStickers = if (fetchedResult != null) {
            fetchedResult.parentChain.flatMap { it.inlineStickers } + fetchedResult.inlineStickers
        } else {
            emptyList()
        }
        val commentStickersMap = if (fetchedResult != null) {
            fetchedResult.comments
                .filter { it.inlineStickers.isNotEmpty() }
                .associate { it.externalId to it.inlineStickers }
        } else {
            emptyMap()
        }
        val resolvedRawJsonFinal = com.reater.app.domain.InlineStickerStore.withInlineStickers(
            rawJson = resolvedRawJsonWithAudio,
            postStickers = combinedStickers,
            commentStickers = commentStickersMap
        )
          // Upsert ItemEntity
          val existing = if (saveAsNew) null else (
              itemDao.getItemByCanonicalUrl(canonicalUrl) ?: itemDao.getItemByShortcode(shortcode)
          )
          // 平台互斥：同短碼但來自不同平台不視為同一篇（Threads/IG 短碼可能撞名）
          val existingRunnable = existing?.takeIf { it.platform == platform }
          if (existingRunnable != null && !overwriteConfirmed) throw SaveConflictException(existingRunnable.isDeleted, context.getString(R.string.conflict_title_exists))
          // 主題標籤：抓取結果優先，否則退取內文首個 hashtag（抓取失敗時仍可累積同主題紀錄）
          val resolvedTopic = fetchedResult?.topicTag?.trim().orEmpty()
              .ifBlank { TopicTags.firstHashtag(combinedBody) }
          val itemId = if (existingRunnable != null) {
              val updated = existingRunnable.copy(
                  platform = platform,
                  shortcode = shortcode,
                  authorHandle = authorHandle.ifBlank { existing.authorHandle },
                  topicTag = resolvedTopic.ifBlank { existing.topicTag },
                authorDisplayName = fetchedResult?.authorDisplayName ?: existing.authorDisplayName,
                authorProfileUrl = fetchedResult?.authorProfileUrl ?: existing.authorProfileUrl,
                authorVerified = fetchedResult?.authorVerified ?: existing.authorVerified,
                postedAt = fetchedResult?.postedAt?.takeIf { it > 0 } ?: existing.postedAt,
                bodyText = combinedBody.ifBlank { existing.bodyText },
                commentsText = commentsText.ifBlank { existing.commentsText },
                likeCount = fetchedResult?.likeCount ?: existing.likeCount,
                replyCount = fetchedResult?.replyCount ?: existing.replyCount,
                repostCount = fetchedResult?.repostCount ?: existing.repostCount,
                rawJsonMin = resolvedRawJsonFinal.ifBlank { existing.rawJsonMin },
                sourceVersion = existing.sourceVersion + 1,
                lastFetchStatus = fetchedResult?.status ?: existing.lastFetchStatus,
                lastFetchAt = System.currentTimeMillis(),
                isDeleted = false,
                deletedAt = null
            )
            itemDao.updateItem(updated)
            existing.id
        } else {
              val newItem = ItemEntity(
                  canonicalUrl = canonicalUrl,
                  shortcode = shortcode,
                  authorHandle = authorHandle,
                  topicTag = resolvedTopic,
                  authorDisplayName = fetchedResult?.authorDisplayName ?: authorHandle,
                authorProfileUrl = fetchedResult?.authorProfileUrl.orEmpty(),
                authorVerified = fetchedResult?.authorVerified ?: false,
                postedAt = fetchedResult?.postedAt ?: System.currentTimeMillis(),
                bodyText = combinedBody.ifBlank { bodyText },
                commentsText = commentsText,
                likeCount = fetchedResult?.likeCount ?: 0,
                replyCount = fetchedResult?.replyCount ?: 0,
                repostCount = fetchedResult?.repostCount ?: 0,
                lastFetchStatus = fetchedResult?.status ?: "COMPLETE",
                rawJsonMin = resolvedRawJsonFinal,
                platform = platform
            )
            itemDao.insertItem(newItem)
        }

        // Auto-classification: 若使用者未明確點選分類，智慧分類（關鍵字/歷史特徵/作者規則）優先；無符合時才退回預選/上次分類
        val customMatchedTags = mutableSetOf<String>()
        val resolvedCategoryId = if (categoryExplicitlySelected) {
            categoryId
        } else {
            classifyPostSmartly(
                bodyText = bodyText,
                commentsText = commentsText,
                authorHandle = authorHandle,
                topicTag = fetchedResult?.topicTag ?: "",
                onCustomTagMatched = { customMatchedTags.add(it) }
            ) ?: categoryId
        }

        // Upsert UserEditEntity
        val existingEdit = itemDao.getUserEditByItemId(itemId)
        val userEdit = existingEdit?.copy(
            userBodyOverride = if (fetchedResult != null) {
                bodyText.takeIf { it != combinedBody }
            } else existingEdit.userBodyOverride,
            manualNote = if (manualNoteEdited) manualNote else manualNote.ifBlank { existingEdit.manualNote },
            manualSummary = manualSummary.ifBlank { existingEdit.manualSummary },
            aiSummary = manualSummary.ifBlank { existingEdit.aiSummary },
            categoryId = if (categoryExplicitlySelected) categoryId else resolvedCategoryId ?: existingEdit.categoryId,
            isFavorite = if (isFavorite) true else existingEdit.isFavorite,
            editedAt = System.currentTimeMillis()
        ) ?: UserEditEntity(
            itemId = itemId,
            userBodyOverride = fetchedResult?.let { if (bodyText != combinedBody) bodyText else null },
            manualNote = manualNote,
            manualSummary = manualSummary,
            aiSummary = manualSummary,
            categoryId = resolvedCategoryId,
            isRead = false,
            isFavorite = isFavorite
        )
        itemDao.insertUserEdit(userEdit)
        for (tName in customMatchedTags) {
            val tagId = tagDao.getTagByName(tName)?.id ?: tagDao.insertTag(TagEntity(name = tName)).let { inserted ->
                if (inserted >= 0) inserted else tagDao.getTagByName(tName)?.id
            }
            if (tagId != null && tagId > 0) {
                tagDao.insertItemTagCrossRef(ItemTagCrossRef(itemId, tagId))
            }
        }

        // Insert fetched structured comments；若抓取無留言但使用者手貼了留言文字，        // 把手貼文字結構化入庫（支援「作者: 內容」或「@作者 內容」開頭，否則作者記為手動筆記），
        // 否則「貼上留言」存了卻不顯示、計數也不對。
        val manualComments = if ((fetchedResult == null || fetchedResult.comments.isEmpty()) &&
            commentsText.isNotBlank()
        ) {
            parseManualComments(commentsText)
        } else {
            emptyList()
        }
        if ((fetchedResult != null && fetchedResult.comments.isNotEmpty()) || manualComments.isNotEmpty()) {
            commentDao.deleteCommentsByItemId(itemId)
            val fetchedEntities = fetchedResult?.comments.orEmpty().mapIndexed { index, c ->
                CommentEntity(
                    itemId = itemId,
                    externalId = c.externalId.ifBlank { "c_$index" },
                    author = c.author,
                    text = c.text,
                    likeCount = c.likeCount,
                    parentExternalId = c.parentExternalId,
                    depth = c.depth,
                    // 讀取 DAO 時直接依此 key 排序，確保「熱門」不會因重新開啟／合併 DOM 而失序。
                    // 置頂優先；其餘讚數越高越前；最後用原始 index 穩定排序。
                    sortKey = "0:${if (c.isPinned) 0 else 1}:${(999_999_999 - c.likeCount.coerceIn(0, 999_999_999)).toString().padStart(10, '0')}:${index.toString().padStart(8, '0')}",
                    mediaJson = com.reater.app.data.remote.FetchedMediaJson.encode(c.media),
                    authorProfileUrl = c.authorProfileUrl,
                    authorProfileLocalPath = c.authorProfileLocalPath
                )
            }
            val manualEntities = manualComments.mapIndexed { index, (author, text) ->
                CommentEntity(
                    itemId = itemId,
                    externalId = "manual_$index",
                    author = author,
                    text = text,
                    likeCount = 0,
                    parentExternalId = null,
                    depth = 0,
                    sortKey = "1:${System.currentTimeMillis()}:$index"
                )
            }
            commentDao.insertComments(fetchedEntities + manualEntities)
        }

        // Insert media attachments（母文媒體排前面，免遷移合併存檔；覆蓋更新時僅在有新媒體時才替換）
        if (fetchedResult != null && (combinedMedia.isNotEmpty() || existing == null)) {
            mediaDao.deleteMediaByItemId(itemId)
            val mediaEntities = combinedMedia.mapIndexed { index, m ->
                MediaEntity(
                    itemId = itemId,
                    kind = m.kind,
                    remoteUrl = m.remoteUrl,
                    localPath = m.localPath,
                    width = m.width,
                    height = m.height,
                    position = index
                )
            }
            if (mediaEntities.isNotEmpty()) mediaDao.insertMediaList(mediaEntities)
        }

        refreshSearchIndex(itemId)

        itemId
    }

    /**
     * 留言鏈媒體歸屬編碼（免 DB 遷移）：把每層祖先 + 主文各自的 remoteUrl 存進 rawJsonMin。
     * 詳情頁用 remoteUrl 反查 MediaEntity（取 localPath）逐塊渲染，避免母文圖掛到子文下。
     */
    private fun buildChainRawJson(fetched: com.reater.app.data.remote.FetchedPostResult): String {
        return try {
            val root = org.json.JSONObject()
            root.put("code", fetched.shortcode)
            val chainArr = org.json.JSONArray()
            for (pp in fetched.parentChain) {
                val o = org.json.JSONObject()
                o.put("author", pp.authorHandle)
                val urls = org.json.JSONArray()
                for (m in pp.media) urls.put(m.remoteUrl)
                o.put("media", urls)
                chainArr.put(o)
            }
            // 舊單層 parent（無 chain 時）也保留一層，避免遺失
            if (chainArr.length() == 0 && fetched.parentMedia.isNotEmpty()) {
                val o = org.json.JSONObject()
                o.put("author", fetched.parentAuthorHandle)
                val urls = org.json.JSONArray()
                for (m in fetched.parentMedia) urls.put(m.remoteUrl)
                o.put("media", urls)
                chainArr.put(o)
            }
            root.put("chainMedia", chainArr)
            val mainArr = org.json.JSONArray()
            for (m in fetched.media) mainArr.put(m.remoteUrl)
            root.put("mainMedia", mainArr)
            // 保留原始 code 供除錯
            if (fetched.rawJsonMin.isNotBlank() && fetched.rawJsonMin.trimStart().startsWith("{")) {
                root.put("orig", fetched.rawJsonMin.take(200))
            }
            root.toString()
        } catch (_: Exception) {
            fetched.rawJsonMin.orEmpty()
        }
    }

    /**
     * 解析手貼留言文字為 (author, text) 列表。
     * 切分規則：先按「---」分隔線分則，再按行；單行支援「作者: 內容」/「@作者 內容」
     * 開頭，無前綴則作者記為「手動筆記」。上限 50 則，與抓取側一致。
     */
    private fun parseManualComments(commentsText: String): List<Pair<String, String>> {
        val chunks = commentsText.split(Regex("\\n\\s*---\\s*\\n"))
            .flatMap { it.lines() }
            .map { it.trim() }
            .filter { it.isNotBlank() }
        val out = mutableListOf<Pair<String, String>>()
        for (raw in chunks) {
            if (out.size >= 50) break
            // 「作者: 內容」（半形/全形冒號）
            val colon = Regex("^(@?[\\w.\\u4e00-\\u9fa5_-]{1,30})\\s*[:：]\\s*(.+)$", RegexOption.DOT_MATCHES_ALL)
                .find(raw)
            if (colon != null) {
                out.add(colon.groupValues[1].trimStart('@') to colon.groupValues[2].trim())
                continue
            }
            // 「@作者 內容」
            val at = Regex("^@([\\w.\\u4e00-\\u9fa5_-]{1,30})\\s+(.+)$", RegexOption.DOT_MATCHES_ALL).find(raw)
            if (at != null) {
                out.add(at.groupValues[1] to at.groupValues[2].trim())
                continue
            }
            out.add(context.getString(R.string.repo_manual_note_author) to raw)
        }
        return out.filter { it.second.isNotBlank() }
    }

    suspend fun toggleReadStatus(itemId: Long, isRead: Boolean) = database.withWriteTransaction {
        val current = itemDao.getUserEditByItemId(itemId)
        if (current != null) {
            itemDao.updateReadStatus(itemId, isRead)
        } else {
            itemDao.insertUserEdit(UserEditEntity(itemId = itemId, isRead = isRead))
        }
    }

    suspend fun toggleFavoriteStatus(itemId: Long, isFavorite: Boolean) = database.withWriteTransaction {
        val current = itemDao.getUserEditByItemId(itemId)
        if (current != null) {
            itemDao.updateFavoriteStatus(itemId, isFavorite)
        } else {
            itemDao.insertUserEdit(UserEditEntity(itemId = itemId, isFavorite = isFavorite))
        }
    }

    /** 筆記更新只修改人工欄位，避免 AI 與閱讀狀態更新互相覆蓋。 */
    suspend fun updateManualNote(itemId: Long, note: String) = database.withWriteTransaction {
        val current = itemDao.getUserEditByItemId(itemId) ?: UserEditEntity(itemId = itemId)
        itemDao.insertUserEdit(current.copy(manualNote = note, editedAt = System.currentTimeMillis()))
        refreshSearchIndex(itemId)
    }

    /** 詳情頁改分類：保留既有 UserEdit，僅更新 categoryId */
    suspend fun updateCategory(itemId: Long, categoryId: Long?) = database.withWriteTransaction {
        val current = itemDao.getUserEditByItemId(itemId)
        if (current != null) {
            itemDao.updateCategory(itemId, categoryId)
        } else {
            itemDao.insertUserEdit(UserEditEntity(itemId = itemId, categoryId = categoryId))
        }
        refreshSearchIndex(itemId)
    }

    /** 詳情開啟：開啟次數 +1（分析頁統計用；無列時先建列） */
    suspend fun recordOpen(itemId: Long) = database.withWriteTransaction {
        val current = itemDao.getUserEditByItemId(itemId)
        if (current != null) {
            itemDao.recordOpen(itemId)
        } else {
            itemDao.insertUserEdit(
                UserEditEntity(itemId = itemId, openCount = 1, lastOpenedAt = System.currentTimeMillis())
            )
        }
    }

    data class AnalyticsSnapshot(
        val savedToday: Int,
        val openedToday: Int,
        val totalReviews: Int,
        /** 日期 → 當日儲存數（已按 since 裁切：免費當週、Pro 近30日） */
        val dailySaved: List<Pair<String, Int>>,
        /** 小時 (0..23) → 當小時儲存數 */
        val hourlySaved: List<Pair<Int, Int>> = emptyList()
    )

    suspend fun getAnalytics(since: Long, todayStart: Long): AnalyticsSnapshot {
        val hourly = itemDao.hourlySavedSince(since).mapNotNull {
            val h = it.hour.toIntOrNull() ?: return@mapNotNull null
            h to it.cnt
        }
        return AnalyticsSnapshot(
            savedToday = itemDao.countSavedSince(todayStart),
            openedToday = itemDao.countOpenedSince(todayStart),
            totalReviews = itemDao.countTotalReviews(),
            dailySaved = itemDao.dailySavedSince(since).map { it.day to it.cnt },
            hourlySaved = hourly
        )
    }

    suspend fun countUnreadSince(since: Long): Int = itemDao.countUnreadSince(since)

    fun observeTrashPosts(): Flow<List<ItemDetail>> = itemDao.observeTrashItemDetails()

    suspend fun moveToTrash(itemId: Long) {
        itemDao.moveToTrash(itemId)
    }

    suspend fun restoreFromTrash(itemId: Long) {
        itemDao.restoreFromTrash(itemId)
    }

    suspend fun emptyTrash() {
        itemDao.emptyTrash()
    }

    suspend fun purgeExpiredTrash() {
        val thirtyDaysAgo = System.currentTimeMillis() - 30L * 24 * 60 * 60 * 1000
        itemDao.purgeExpiredTrash(thirtyDaysAgo)
    }

    suspend fun deletePost(itemId: Long) {
        itemDao.deleteItemById(itemId)
        itemDao.deleteSearchIndex(itemId)
    }

    suspend fun persistAiAnalysis(
        itemId: Long,
        analysis: AiAnalysisResult,
        usage: OpenAiUsage,
        model: String,
        inputHash: String,
        promptVersion: String
    ) = database.withWriteTransaction {
        val categoryId = categoryDao.getCategoryByName(analysis.category)?.id
        val current = itemDao.getUserEditByItemId(itemId) ?: UserEditEntity(itemId = itemId)
        itemDao.insertUserEdit(
            current.copy(
                aiSummary = analysis.summary,
                categoryId = categoryId ?: current.categoryId,
                editedAt = System.currentTimeMillis(),
                editSource = "AI"
            )
        )
        tagDao.clearTagsForItem(itemId)
        analysis.tags.map(String::trim).filter(String::isNotEmpty).distinctBy { it.lowercase() }.forEach { name ->
            val tagId = tagDao.getTagByName(name)?.id ?: tagDao.insertTag(TagEntity(name = name)).let { inserted ->
                if (inserted >= 0) inserted else tagDao.getTagByName(name)?.id
            }
            if (tagId != null && tagId > 0) tagDao.insertItemTagCrossRef(ItemTagCrossRef(itemId, tagId))
        }
        val encoded = kotlinx.serialization.json.Json.encodeToString(AiAnalysisResult.serializer(), analysis)
        aiRunDao.insert(
            AiRunEntity(
                itemId = itemId,
                purpose = "CLASSIFY_AND_SUMMARIZE",
                model = model,
                promptVersion = promptVersion,
                inputHash = inputHash,
                outputJson = encoded,
                usageIn = usage.prompt_tokens,
                usageOut = usage.completion_tokens
            )
        )
        refreshSearchIndex(itemId)
    }

    suspend fun refreshSearchIndex(itemId: Long) {
        val detail = itemDao.getItemDetailById(itemId) ?: return
        val tags = detail.tags.joinToString(" ") { it.name }
        val comments = detail.comments.joinToString(" ") { it.text }
          val searchable = listOf(
              detail.item.bodyText,
              detail.item.topicTag,
              detail.item.commentsText,
            detail.userEdit?.userBodyOverride.orEmpty(),
            detail.manualNote,
            detail.aiSummary,
            detail.item.authorHandle,
            detail.item.authorDisplayName,
            tags,
            comments
        ).filter(String::isNotBlank).joinToString(" ")
        itemDao.updateSearchIndex(itemId, searchable)
    }
}
