package com.reater.app.ui.share

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.reater.app.R
import com.reater.app.data.local.dao.CategoryDao
import com.reater.app.data.local.dao.MediaDao
import com.reater.app.data.local.entity.CategoryEntity
import com.reater.app.data.remote.FetchedPostResult
import com.reater.app.data.remote.FetchStage
import com.reater.app.data.remote.FetchProgressInfo
import com.reater.app.data.remote.ThreadsGraphQLClient
import com.reater.app.data.remote.instagram.InstagramClient
import com.reater.app.data.remote.x.XClient
import com.reater.app.data.repository.SettingsRepository
import com.reater.app.data.repository.ThreadPostRepository
import com.reater.app.domain.UrlParser
import com.reater.app.notify.NotifyCenter
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import javax.inject.Inject

data class ShareSaveUiState(
    val rawText: String = "",
    val targetUrl: String = "",
    /** 實際拿去抓取的 URL（/share/ 保留原樣，不可被 canonical 蓋掉） */
    val fetchUrl: String = "",
    /** 串文 / 短鏈 / 留言/分享（供 UI 顯示） */
    val shareKindLabel: String = "",
    val shortcode: String = "",
    val authorHandle: String = "",
    val bodyText: String = "",
    val commentsText: String = "",
    val manualNote: String = "",
    val selectedCategoryId: Long? = null,
    val categoryQuery: String = "",
    val isCategoryDropdownExpanded: Boolean = false,
    val categoryFieldFocused: Boolean = false,
    /** 自動預選依據：""＝無，"topic"＝同主題紀錄，"author"＝同作者紀錄（供 UI 提示用） */
    val suggestedBasis: String = "",
    val isFavorite: Boolean = false,
    /** 分享文字扣除 URL 後的草稿（抓取失敗時的內文兜底；抓到正文時會被取代） */
    val bodyDraft: String = "",
    /** 原始連結是否帶 /media 尾綴（代表該貼文含圖片/影片，供 UI 顯示提示） */
    val hadMediaSuffix: Boolean = false,
    /** 內建瀏覽器（WebView）正在跑 JS 解析 /share/ 跳轉 */
    val webResolving: Boolean = false,
    /** WebView 解析是否已嘗試過（避免重組重複觸發） */
    val webResolveAttempted: Boolean = false,
    val isFetching: Boolean = false,
    val isFetchFailed: Boolean = false,
    val isSaving: Boolean = false,
    val isSaved: Boolean = false,
    val showSaveConflict: Boolean = false,
    val conflictIsInTrash: Boolean = false,
    val saveError: String? = null,
    val showCreateCategoryDialog: Boolean = false,
    val showProLimitNotice: Boolean = false,
    /** items.platform：THREADS / INSTAGRAM（影響存檔欄位與分類篩選） */
    val platform: String = com.reater.app.domain.UrlParser.PLATFORM_THREADS,
    val fetchedResult: FetchedPostResult? = null,
    val hasApiKey: Boolean = false,
    val aiAnalyzeOnSave: Boolean = false,
    val downloadProgress: com.reater.app.data.remote.DownloadProgress? = null,
    val fetchStage: FetchStage = FetchStage.IDLE,
    val fetchStatusMessage: String = "",
    val mediaTotalCount: Int = 0,
    val mediaDownloadedCount: Int = 0,
    val mediaFailedCount: Int = 0,
    val mediaBytesDownloaded: Long = 0L,
    val mediaBytesTotal: Long = 0L,
    val mediaEtaSeconds: Long = -1L,
    val mediaSpeedBps: Long = 0L,
    val hasPendingMediaBackgroundDownload: Boolean = false
)

@HiltViewModel
class ShareSaveViewModel @Inject constructor(
    private val savedStateHandle: SavedStateHandle,
    private val repository: ThreadPostRepository,
    private val graphQLClient: ThreadsGraphQLClient,
    private val instagramClient: InstagramClient,
    private val xClient: XClient,
    private val facebookClient: com.reater.app.data.remote.facebook.FacebookClient,
    private val youtubeClient: com.reater.app.data.remote.youtube.YouTubeClient,
    private val categoryDao: CategoryDao,
    private val mediaDao: MediaDao,
    private val settingsRepository: SettingsRepository,
    @ApplicationContext private val appContext: Context
) : ViewModel() {

    private val _uiState = MutableStateFlow(ShareSaveUiState(
        manualNote = savedStateHandle["manualNote"] ?: "",
        selectedCategoryId = savedStateHandle["selectedCategoryId"],
        categoryQuery = savedStateHandle["categoryQuery"] ?: ""
    ))
    val uiState: StateFlow<ShareSaveUiState> = _uiState.asStateFlow()

    // 兩條抓取路徑各自保存結果，最後 merge（HTTP 失敗但 WebView 成功也算成功）
    private var httpResult: FetchedPostResult? = null
    private var webResult: FetchedPostResult? = null
    private var httpDone = false
    private var webDone = false
    private var lastAppliedComments = ""
    /** 使用者是否已手動選過分類（手動選擇後，歷史預選不再覆蓋） */
    private var userPickedCategory: Boolean = savedStateHandle["userPickedCategory"] ?: false
    private var suggestionJob: Job? = null
    private var fetchJob: Job? = null

    val categories: StateFlow<List<CategoryEntity>> = categoryDao.observeAllCategories()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val isProUnlocked: StateFlow<Boolean> = settingsRepository.isProUnlocked
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    // 外觀跟隨主 App（主題 / 字級）
    val themeMode: StateFlow<String> = settingsRepository.themeMode
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "system")

    val fontScale: StateFlow<Float> = settingsRepository.fontScale
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 1f)

    init {
        viewModelScope.launch {
            val key = settingsRepository.getOpenAiApiKey()
            _uiState.update { it.copy(hasApiKey = !key.isNullOrBlank()) }
        }
        viewModelScope.launch {
            settingsRepository.aiAnalyzeOnSave.collect { enabled ->
                _uiState.update { it.copy(aiAnalyzeOnSave = enabled) }
            }
        }
        viewModelScope.launch {
            val lastId = settingsRepository.lastSelectedCategoryId.first()
            if (!userPickedCategory && lastId != null && _uiState.value.selectedCategoryId == null) {
                _uiState.update { it.copy(selectedCategoryId = lastId) }
            }
        }
    }

    fun processIncomingText(sharedText: String) {
        if (_uiState.value.rawText == sharedText && _uiState.value.targetUrl.isNotBlank()) return
        _uiState.update { it.copy(rawText = sharedText) }

        // ── 平台路由：Instagram 優先辨識（連結內容不同於 Threads 樣式）──
        val igRaw = UrlParser.extractFirstInstagramUrl(sharedText)
            // 分享文字只帶短連結無 https 前綴時（罕見）直接嘗試整段
            ?: (if (UrlParser.isInstagramHost(sharedText.trim())) sharedText.trim() else null)
        val igParsed = igRaw?.let { UrlParser.parseInstagramUrl(it) }
        if (igParsed != null) {
            val draft = UrlParser.extractBodyDraft(sharedText, igRaw)
            httpDone = false; webDone = true; httpResult = null; webResult = null
            lastAppliedComments = ""
            suggestionJob?.cancel(); suggestionJob = null
            _uiState.update {
                it.copy(
                    targetUrl = igParsed.canonicalUrl,
                    fetchUrl = igParsed.fetchUrl,
                    shareKindLabel = appContext.getString(igParsed.kindLabel),
                    shortcode = igParsed.shortcode,
                    authorHandle = "",
                    bodyText = draft,
                    bodyDraft = draft,
                    hadMediaSuffix = false,
                    platform = UrlParser.PLATFORM_INSTAGRAM,
                    isFetching = true,
                    isFetchFailed = false,
                    fetchStage = FetchStage.READING_POST,
                    fetchStatusMessage = appContext.getString(R.string.fetching_post),
                    webResolving = false,
                    webResolveAttempted = false,
                    fetchedResult = null
                )
            }
            refreshCategorySuggestion()
            fetchInstagramData(igParsed.fetchUrl, igParsed.shortcode)
            return
        }

        // ── 平台路由：X (Twitter) ──（x.com / twitter.com 貼文；fxtwitter 主文＋媒體）
        val xRaw = UrlParser.extractFirstXUrl(sharedText)
            ?: (if (UrlParser.isXHost(sharedText.trim())) sharedText.trim() else null)
        val xParsed = xRaw?.let { UrlParser.parseXUrl(it) }
        if (xParsed != null) {
            val draft = UrlParser.extractBodyDraft(sharedText, xRaw)
            httpDone = false; webDone = true; httpResult = null; webResult = null
            lastAppliedComments = ""
            suggestionJob?.cancel(); suggestionJob = null
            _uiState.update {
                it.copy(
                    targetUrl = xParsed.canonicalUrl,
                    fetchUrl = xParsed.fetchUrl,
                    shareKindLabel = xParsed.kindLabel,
                    shortcode = xParsed.statusId,
                    authorHandle = xParsed.handle,
                    bodyText = draft,
                    bodyDraft = draft,
                    hadMediaSuffix = xParsed.hadMediaSuffix,
                    platform = UrlParser.PLATFORM_X,
                    isFetching = true,
                    isFetchFailed = false,
                    fetchStage = FetchStage.READING_POST,
                    fetchStatusMessage = appContext.getString(R.string.fetching_post),
                    webResolving = false,
                    webResolveAttempted = false,
                    fetchedResult = null
                )
            }
            refreshCategorySuggestion()
            fetchXData(xParsed.fetchUrl, xParsed.statusId)
            return
        }

        // ── 平台路由：YouTube ──（youtube.com / youtu.be 影片與 Shorts）
        val ytRaw = UrlParser.extractFirstYouTubeUrl(sharedText)
            ?: (if (UrlParser.isYouTubeHost(sharedText.trim())) sharedText.trim() else null)
        val ytParsed = ytRaw?.let { UrlParser.parseYouTubeUrl(it) }
        if (ytParsed != null) {
            val draft = UrlParser.extractBodyDraft(sharedText, ytRaw)
            httpDone = false; webDone = true; httpResult = null; webResult = null
            lastAppliedComments = ""
            suggestionJob?.cancel(); suggestionJob = null
            _uiState.update {
                it.copy(
                    targetUrl = ytParsed.canonicalUrl,
                    fetchUrl = ytParsed.fetchUrl,
                    shareKindLabel = ytParsed.kindLabel,
                    shortcode = ytParsed.videoId,
                    authorHandle = "",
                    bodyText = draft,
                    bodyDraft = draft,
                    hadMediaSuffix = false,
                    platform = UrlParser.PLATFORM_YOUTUBE,
                    isFetching = true,
                    isFetchFailed = false,
                    fetchStage = FetchStage.READING_POST,
                    fetchStatusMessage = appContext.getString(R.string.fetching_post),
                    webResolving = false,
                    webResolveAttempted = false,
                    fetchedResult = null,
                    downloadProgress = null
                )
            }
            refreshCategorySuggestion()
            fetchYouTubeData(ytParsed.fetchUrl, ytParsed.videoId)
            return
        }

        // ── 平台路由：Facebook ──（facebook.com / fb.watch 貼文、Reels 與分享連結）
        val fbRaw = UrlParser.extractFirstFacebookUrl(sharedText)
            ?: (if (UrlParser.isFacebookHost(sharedText.trim())) sharedText.trim() else null)
        val fbParsed = fbRaw?.let { UrlParser.parseFacebookUrl(it) }
        if (fbParsed != null) {
            val draft = UrlParser.extractBodyDraft(sharedText, fbRaw)
            httpDone = false; webDone = true; httpResult = null; webResult = null
            lastAppliedComments = ""
            suggestionJob?.cancel(); suggestionJob = null
            _uiState.update {
                it.copy(
                    targetUrl = fbParsed.canonicalUrl,
                    fetchUrl = fbParsed.fetchUrl,
                    shareKindLabel = fbParsed.kindLabel,
                    shortcode = fbParsed.postId,
                    authorHandle = "",
                    bodyText = draft,
                    bodyDraft = draft,
                    hadMediaSuffix = false,
                    platform = UrlParser.PLATFORM_FACEBOOK,
                    isFetching = true,
                    isFetchFailed = false,
                    fetchStage = FetchStage.READING_POST,
                    fetchStatusMessage = appContext.getString(R.string.fetching_post),
                    webResolving = false,
                    webResolveAttempted = false,
                    fetchedResult = null,
                    downloadProgress = null
                )
            }
            refreshCategorySuggestion()
            fetchFacebookData(fbParsed.fetchUrl, fbParsed.postId)
            return
        }

        val extractedUrl = UrlParser.extractFirstThreadsUrl(sharedText) ?: sharedText.trim()
        val parsed = UrlParser.parseAndCanonicalize(extractedUrl)

        // 儲存用 canonical（/share/ 直接保留原鏈，瀏覽器可開啟）；
        // 抓取用 original（/share/ 必須跟 redirect，不可用 /t/ 蓋掉）。
        // /share/ 的短碼未知（token ≠ 短碼），先用 share_<token> 佔位。
        val targetUrl = parsed?.canonicalUrl ?: extractedUrl
        val fetchUrl = parsed?.originalUrl ?: extractedUrl
        val shortcode = when {
            parsed == null -> "sc_${System.currentTimeMillis()}"
            parsed.shortcode.isNotBlank() -> parsed.shortcode
            parsed.shareToken.isNotBlank() -> "share_${parsed.shareToken}"
            else -> "sc_${System.currentTimeMillis()}"
        }
        val initialHandle = parsed?.handle ?: ""
        val kindLabel = with(UrlParser) { parsed?.shareKindLabel(appContext) }.orEmpty()
        // 分享文字常自帶全文（URL + 內文）：先預填，使用者立刻看得到內容；
        // 若抓取拿到更權威的正文再取代（見 fetchRemoteData）。
        val draft = UrlParser.extractBodyDraft(sharedText, extractedUrl)

        httpResult = null
        webResult = null
        httpDone = false
        webDone = false
        lastAppliedComments = ""
        // Restored editing and explicit selection survive Activity recreation.
        suggestionJob?.cancel()
        suggestionJob = null

        _uiState.update {
            it.copy(
                targetUrl = targetUrl,
                fetchUrl = fetchUrl,
                shareKindLabel = kindLabel,
                shortcode = shortcode,
                authorHandle = initialHandle,
                bodyText = draft,
                bodyDraft = draft,
                hadMediaSuffix = parsed?.hadMediaSuffix == true,
                platform = UrlParser.PLATFORM_THREADS,
                isFetching = true,
                isFetchFailed = false,
                fetchStage = FetchStage.READING_POST,
                fetchStatusMessage = appContext.getString(R.string.fetching_post),
                webResolving = false,
                webResolveAttempted = false,
                fetchedResult = null
            )
        }

        // 連結本身已帶作者時先做一次同作者預選；抓取完成後再以主題＋作者重算
        refreshCategorySuggestion()

        fetchRemoteData(fetchUrl, shortcode)
    }

    /**
     * 依過往儲存紀錄預選分類：同主題（topicTag）優先、同作者其次；
     * 各自取最常用分類（次數相同取最近使用，見 ItemDao）。
     * 僅在使用者尚未手動選擇時套用，且套用前再次確認作者/主題未變（避免競態）。
     */
    private fun refreshCategorySuggestion() {
        if (userPickedCategory) return
        val current = _uiState.value
        val author = current.authorHandle.trim()
        val topic = current.fetchedResult?.topicTag?.trim().orEmpty()
        val body = current.bodyText
        val comments = current.commentsText
        if (author.isBlank() && topic.isBlank() && body.isBlank()) return
        suggestionJob?.cancel()
        suggestionJob = viewModelScope.launch {
            val suggested = runCatching {
                repository.suggestCategoryId(
                    authorHandle = author,
                    topicTag = topic,
                    bodyText = body,
                    commentsText = comments
                )
            }.getOrNull() ?: return@launch
            if (userPickedCategory) return@launch
            val latest = _uiState.value
            if (latest.authorHandle.trim() != author) return@launch
            val basis = if (body.isNotBlank()) "smart" else if (topic.isNotBlank()) "topic" else "author"
            _uiState.update {
                it.copy(
                    selectedCategoryId = suggested,
                    suggestedBasis = basis
                )
            }
        }
    }

    private fun handleFetchProgress(info: FetchProgressInfo, partial: FetchedPostResult) {
        httpResult = partial
        val isBodyEdited = savedStateHandle.get<Boolean>("bodyTextEdited") == true
        val isCommentsEdited = savedStateHandle.get<Boolean>("commentsTextEdited") == true

        _uiState.update { current ->
            val useHandsOffBody = current.bodyText.isBlank() || current.bodyText == current.bodyDraft
            val newBody = if (isBodyEdited) current.bodyText else {
                if (partial.parentChain.isNotEmpty() && partial.parentChain.first().shortcode.isNotBlank() && partial.parentChain.first().bodyText.isNotBlank()) {
                    buildThreadDisplayBody(partial.parentChain, partial.authorHandle, partial.bodyText)
                } else if (partial.parentShortcode.isNotBlank() && partial.parentBodyText.isNotBlank()) {
                    "【母文 @${partial.parentAuthorHandle}】${partial.parentBodyText}\n\n--- 分享 @${partial.authorHandle} ---\n${partial.bodyText}"
                } else if (useHandsOffBody && partial.bodyText.isNotBlank()) {
                    partial.bodyText
                } else {
                    current.bodyText.ifBlank { partial.bodyText }
                }
            }
            val commentsJoined = partial.comments.joinToString("\n---\n") { "${it.author}: ${it.text}" }
            val newComments = if (isCommentsEdited) current.commentsText else {
                if (commentsJoined.isNotBlank()) {
                    lastAppliedComments = commentsJoined
                    commentsJoined
                } else current.commentsText
            }

            current.copy(
                fetchStage = info.stage,
                fetchStatusMessage = info.message,
                mediaTotalCount = info.mediaTotal,
                mediaDownloadedCount = info.mediaIndex,
                mediaBytesDownloaded = info.bytesRead,
                mediaBytesTotal = info.totalBytes,
                mediaEtaSeconds = info.etaSeconds,
                mediaSpeedBps = info.speedBps,
                bodyText = newBody,
                commentsText = newComments,
                authorHandle = if (current.authorHandle.isBlank()) partial.authorHandle else current.authorHandle,
                shortcode = pickShortcode(current.shortcode, partial.shortcode),
                fetchedResult = partial,
                isFetching = info.stage != FetchStage.COMPLETED && info.stage != FetchStage.PARTIAL_SUCCESS && info.stage != FetchStage.FAILED,
                isFetchFailed = info.stage == FetchStage.FAILED
            )
        }
        refreshCategorySuggestion()
    }

    private fun fetchRemoteData(urlOrTarget: String, shortcode: String) {
        fetchJob?.cancel()
        fetchJob = viewModelScope.launch {
            val result = graphQLClient.fetchPostByPostIdOrShortcode(urlOrTarget, shortcode) { info, partial ->
                handleFetchProgress(info, partial)
            }
            result.onSuccess { fetched ->
                httpResult = fetched
            }
            httpDone = true
            applyMerged()
        }
    }

    /** IG 抓取路徑：單路即可（WebView 路徑僅 Threads /share/ 需要） */
    private fun fetchInstagramData(url: String, shortcode: String) {
        fetchJob?.cancel()
        fetchJob = viewModelScope.launch {
            val result = instagramClient.fetchPost(url, shortcode) { info, partial ->
                handleFetchProgress(info, partial)
            }
            result.onSuccess { fetched ->
                httpResult = fetched
            }
            httpDone = true
            applyMerged()
        }
    }

    /** X 抓取路徑：fxtwitter 主文＋媒體，單路即可 */
    private fun fetchXData(url: String, statusId: String) {
        fetchJob?.cancel()
        fetchJob = viewModelScope.launch {
            val result = xClient.fetchPost(url, statusId) { info, partial ->
                handleFetchProgress(info, partial)
            }
            result.onSuccess { fetched ->
                httpResult = fetched
            }
            httpDone = true
            applyMerged()
        }
    }

    private fun fetchYouTubeData(url: String, videoId: String) {
        fetchJob?.cancel()
        fetchJob = viewModelScope.launch {
            val result = youtubeClient.fetchPost(url, videoId) { p ->
                _uiState.update { it.copy(downloadProgress = p) }
            }
            result.onSuccess { fetched ->
                httpResult = fetched
            }
            httpDone = true
            applyMerged()
        }
    }

    private fun fetchFacebookData(url: String, postId: String) {
        fetchJob?.cancel()
        fetchJob = viewModelScope.launch {
            val result = facebookClient.fetchPost(url, postId) { p ->
                _uiState.update { it.copy(downloadProgress = p) }
            }
            result.onSuccess { fetched ->
                httpResult = fetched
            }
            httpDone = true
            applyMerged()
        }
    }

    /**
     * 合併 HTTP 與 WebView 兩路結果並更新 UI。
     * 規則：正文取較長者、媒體依 remoteUrl 去重合併、留言依 author+text 去重
     * （後到者帶 media 則補上）、任一路 COMPLETE 即 COMPLETE、兩路皆敗才算失敗。
     */
    private fun applyMerged() {
        val merged = mergeFetched(httpResult, webResult)
        _uiState.update { current ->
            val webPending = current.webResolveAttempted && !webDone
            val anyPending = !httpDone || webPending
            if (merged == null) {
                current.copy(
                    isFetching = anyPending,
                    webResolving = webPending,
                    isFetchFailed = !anyPending,
                    fetchStage = if (!anyPending) FetchStage.FAILED else current.fetchStage,
                    fetchStatusMessage = if (!anyPending) "" else current.fetchStatusMessage,
                    downloadProgress = if (!anyPending) null else current.downloadProgress
                )
            } else {
                val useHandsOffBody = current.bodyText.isBlank() ||
                    current.bodyText == current.bodyDraft
                // 子串分享（母文存在時）：內文預覽同時保留母文 + 分享留言，否則母文會遺失
                // 例 D-J：【母文 @yw202087】下一位勇者… + 分享 @l.m.sheng_1024 永遠空租吧
                // 「留言的留言」為多層鏈：【母文 @A】a + 分享 @B b + 分享 @主 c（詳情頁逐塊渲染）
                val displayBody = if (merged.parentChain.isNotEmpty() &&
                    merged.parentChain.first().shortcode.isNotBlank() &&
                    merged.parentChain.first().bodyText.isNotBlank()
                ) {
                    buildThreadDisplayBody(
                        merged.parentChain,
                        merged.authorHandle,
                        merged.bodyText
                    )
                } else if (merged.parentShortcode.isNotBlank() && merged.parentBodyText.isNotBlank()) {
                    "【母文 @${merged.parentAuthorHandle}】${merged.parentBodyText}\n\n--- 分享 @${merged.authorHandle} ---\n${merged.bodyText}"
                } else {
                    merged.bodyText
                }
                val resolvedBody = when {
                    displayBody.isNotBlank() && useHandsOffBody -> displayBody
                    else -> current.bodyText
                }
                val commentsJoined = merged.comments.joinToString("\n---\n") { "${it.author}: ${it.text}" }
                val resolvedComments = when {
                    commentsJoined.isBlank() -> current.commentsText
                    current.commentsText.isBlank() || current.commentsText == lastAppliedComments -> {
                        lastAppliedComments = commentsJoined
                        commentsJoined
                    }
                    else -> current.commentsText
                }
                val isFailed = merged.bodyText.isBlank() &&
                    merged.media.isEmpty() &&
                    merged.parentMedia.isEmpty() &&
                    merged.comments.isEmpty() &&
                    merged.parentBodyText.isBlank()
                val nextStage = when {
                    anyPending -> current.fetchStage
                    isFailed -> FetchStage.FAILED
                    merged.status.equals("COMPLETE", ignoreCase = true) -> FetchStage.COMPLETED
                    else -> FetchStage.PARTIAL_SUCCESS
                }
                val nextStatusMessage = when {
                    anyPending -> current.fetchStatusMessage
                    isFailed -> ""
                    nextStage == FetchStage.COMPLETED -> appContext.getString(R.string.fetch_progress_media_done)
                    else -> {
                        val total = merged.media.size
                        val downloaded = merged.media.count { it.localPath.isNotBlank() }
                        val failed = (total - downloaded).coerceAtLeast(0)
                        if (failed > 0) {
                            appContext.getString(R.string.fetch_progress_media_partial, downloaded, failed)
                        } else {
                            appContext.getString(R.string.fetch_progress_media_done)
                        }
                    }
                }
                current.copy(
                    isFetching = anyPending,
                    webResolving = webPending,
                    isFetchFailed = isFailed,
                    fetchStage = nextStage,
                    fetchStatusMessage = nextStatusMessage,
                    downloadProgress = if (!anyPending) null else current.downloadProgress,
                    // resolvedUrl 是 redirect 最終 URL，常帶 ?xmt= / ?slof= 追蹤參數：
                    // 存檔前先正規化為 canonical，否則會蓋掉乾淨版並污染後續分享文字
                    targetUrl = merged.resolvedUrl.ifBlank { "" }.let { raw ->
                        if (raw.isBlank()) current.targetUrl
                        else UrlParser.parseAndCanonicalize(raw)?.canonicalUrl
                            ?: UrlParser.stripTrackingParams(raw).ifBlank { current.targetUrl }
                    },
                    shortcode = pickShortcode(current.shortcode, merged.shortcode),
                    authorHandle = pickHandle(current.authorHandle, merged.authorHandle),
                    bodyText = resolvedBody,
                    commentsText = resolvedComments,
                    fetchedResult = merged
                )
            }
        }
        // 抓取帶來作者/主題資訊：以過往同主題（優先）/同作者紀錄重算預選分類
        if (merged != null) {
            refreshCategorySuggestion()
        }
    }

    /**
     * 組裝 N 層螺紋鏈存檔內文：
     * 【母文 @root】rootBody\n\n--- 分享 @mid ---\nmidBody…\n\n--- 分享 @main ---\nmainBody。
     * 詳情頁 parseThreadChain 會逐段拆回區塊渲染。
     */
    private fun buildThreadDisplayBody(
        chain: List<com.reater.app.data.remote.threads.ThreadsSjsParser.ParentPost>,
        mainAuthor: String,
        mainBody: String
    ): String {
        val sb = StringBuilder()
        val root = chain.first()
        sb.append("【母文 @${root.authorHandle}】${root.bodyText}")
        for (mid in chain.drop(1)) {
            sb.append("\n\n--- 分享 @${mid.authorHandle} ---\n${mid.bodyText}")
        }
        sb.append("\n\n--- 分享 @${mainAuthor} ---\n${mainBody}")
        return sb.toString()
    }

    private fun pickShortcode(current: String, incoming: String): String {
        if (incoming.isBlank()) return current
        val good = !incoming.startsWith("share_") && !incoming.startsWith("sc_")
        val currentGood = !current.startsWith("share_") && !current.startsWith("sc_")
        return if (good || !currentGood) incoming else current
    }

    private fun pickHandle(current: String, incoming: String): String {        val inOk = incoming.isNotBlank() && incoming != "threads_user"
        val curOk = current.isNotBlank() && current != "threads_user"
        return when {
            inOk && !curOk -> incoming
            curOk && !inOk -> current
            inOk -> incoming // 兩者皆有效：以抓到的為準
            else -> current
        }
    }

    /**
     * 內建瀏覽器解析流程（/share/ 專用，由 ShareSaveActivity 觸發）：
     * WebView 已跑完 JS 跳轉並抽出 SJS，這裡直接用真短碼解析 + 下載媒體。
     */
    fun markWebResolveStarted() {
        _uiState.update { it.copy(webResolving = true, webResolveAttempted = true) }
    }

    fun onWebResolved(
        finalUrl: String,
        sjsBlocks: List<String>,
        renderedText: String = "",
        renderedHtml: String = "",
        domComments: List<com.reater.app.data.remote.threads.ThreadsWebResolver.DomComment> = emptyList()
    ) {
        viewModelScope.launch {
            val result = graphQLClient.resolveFromRenderedBlocks(sjsBlocks, finalUrl, renderedText, renderedHtml, domComments)
            result.onSuccess { fetched ->
                webResult = fetched
            }
            webDone = true
            applyMerged()
        }
    }

    fun onWebResolveFailed() {
        webDone = true
        applyMerged()
    }

    /**
     * 合併 HTTP 與 WebView 兩路的抓取結果：
     * - 正文取較長（分享草稿之外更完整的來源）
     * - 媒體依 remoteUrl 去重聯集
     * - 留言依 author+text 去重（保留帶 media 的那則）
     * - status：任一路 COMPLETE 即 COMPLETE
     * - authorHandle/shortcode：取非 placeholder 者
     */
    private fun mergeFetched(a: FetchedPostResult?, b: FetchedPostResult?): FetchedPostResult? {
        if (a == null) return b
        if (b == null) return a
        val primary = when {
            a.hasStructuredPost && !b.hasStructuredPost -> a
            b.hasStructuredPost && !a.hasStructuredPost -> b
            a.bodyText.length >= b.bodyText.length -> a
            else -> b
        }
        val secondary = if (primary === a) b else a
        val body = primary.bodyText.ifBlank { secondary.bodyText }
        val sources = listOf(a, b).let { values ->
            values.filter { it.hasStructuredPost }.ifEmpty { values }
        }
        // 同一內容不同清晰度 URL 只留一份，避免詳情頁出現雙份影片/圖片
        val media = com.reater.app.data.remote.MediaDedup.distinctFetched(sources.flatMap { it.media })
        val commentMap = LinkedHashMap<String, com.reater.app.data.remote.FetchedComment>()
        for (c in sources.flatMap { it.comments }) {
            val key = c.externalId.takeUnless { it.startsWith("dom_") || it.startsWith("sjs_") || it.isBlank() }
                ?: (c.author + "\u0000" + c.text.substringBefore(com.reater.app.domain.TextAttachmentStore.INLINE_MARKER).trim())
            val prev = commentMap[key]
            if (prev == null || (prev.media.isEmpty() && c.media.isNotEmpty())) {
                commentMap[key] = c
            }
        }
        val comments = commentMap.values.toList()
        val status = if (a.status == "COMPLETE" || b.status == "COMPLETE") "COMPLETE"
        else if (comments.isNotEmpty() && body.isNotBlank()) "COMPLETE"
        else "PARTIAL"
        // 母文合併：任一路有母文即保留（子串分享如 D-JnnrknO/DzVwcgDJw），媒體去重聯集；
        // 祖先鏈取較長者（「留言的留言」多層鏈優先保留中間層）
        val parent = when {
            a.parentShortcode.isNotBlank() && b.parentShortcode.isNotBlank() ->
                if (a.parentBodyText.length >= b.parentBodyText.length) a else b
            a.parentShortcode.isNotBlank() -> a
            else -> b
        }
        fun chainLen(chain: List<com.reater.app.data.remote.threads.ThreadsSjsParser.ParentPost>) =
            chain.sumOf { it.bodyText.length }
        val parentChain = if (chainLen(a.parentChain) >= chainLen(b.parentChain)) a.parentChain else b.parentChain
        val parentMedia = com.reater.app.data.remote.MediaDedup.distinctFetched(a.parentMedia + b.parentMedia)
        return primary.copy(
            bodyText = body,
            media = media,
            comments = comments,
            replyCount = comments.size,
            likeCount = maxOf(a.likeCount, b.likeCount),
            status = status,
            inlineStickers = primary.inlineStickers.ifEmpty { secondary.inlineStickers },
            authorHandle = pickHandle(a.authorHandle, b.authorHandle),
            authorDisplayName = when {
                primary.authorHandle == pickHandle(a.authorHandle, b.authorHandle) ->
                    primary.authorDisplayName
                secondary.authorHandle == pickHandle(a.authorHandle, b.authorHandle) ->
                    secondary.authorDisplayName
                else -> primary.authorDisplayName
            },
            authorProfileUrl = primary.authorProfileUrl.ifBlank { secondary.authorProfileUrl },
            authorVerified = primary.authorVerified || secondary.authorVerified,
            shortcode = pickShortcode(secondary.shortcode, primary.shortcode)
                .ifBlank { primary.shortcode },
            resolvedUrl = primary.resolvedUrl.ifBlank { secondary.resolvedUrl },
            postedAt = if (primary.postedAt > 0) primary.postedAt else secondary.postedAt,
            rawJsonMin = primary.rawJsonMin.ifBlank { secondary.rawJsonMin },
            textAttachment = primary.textAttachment.ifBlank { secondary.textAttachment },
            hasStructuredPost = a.hasStructuredPost || b.hasStructuredPost,
            parentShortcode = parent.parentShortcode,
            parentAuthorHandle = parent.parentAuthorHandle,
            parentBodyText = parent.parentBodyText,
            parentLikeCount = maxOf(a.parentLikeCount, b.parentLikeCount),
            parentPostedAt = if (parent.parentPostedAt > 0) parent.parentPostedAt else
                maxOf(a.parentPostedAt, b.parentPostedAt),
            parentMedia = parentMedia,
            parentChain = parentChain,
            topicTag = primary.topicTag.ifBlank { secondary.topicTag }
        )
    }

    fun onBodyTextChanged(text: String) {
        savedStateHandle["bodyTextEdited"] = true
        _uiState.update { it.copy(bodyText = text) }
    }
    fun onCommentsTextChanged(text: String) {
        savedStateHandle["commentsTextEdited"] = true
        _uiState.update { it.copy(commentsText = text) }
    }

    fun onNoteChanged(text: String) {
        savedStateHandle["manualNoteEdited"] = true
        savedStateHandle["manualNote"] = text
        _uiState.update { it.copy(manualNote = text) }
    }

    fun onCategoryQueryChanged(query: String) {
        userPickedCategory = true
        savedStateHandle["userPickedCategory"] = true
        suggestionJob?.cancel()
        savedStateHandle["categoryQuery"] = query
        savedStateHandle["selectedCategoryId"] = null
        _uiState.update { it.copy(categoryQuery = query, selectedCategoryId = null, isCategoryDropdownExpanded = true, suggestedBasis = "") }
    }

    fun setCategoryExpanded(expanded: Boolean) {
        _uiState.update { it.copy(isCategoryDropdownExpanded = expanded) }
    }

    fun setCategoryFocused(focused: Boolean) {
        _uiState.update { it.copy(categoryFieldFocused = focused) }
    }

    fun onCategorySelected(categoryId: Long?) {
        userPickedCategory = true
        savedStateHandle["userPickedCategory"] = true
        suggestionJob?.cancel()
        savedStateHandle["selectedCategoryId"] = categoryId
        _uiState.update { it.copy(selectedCategoryId = categoryId, suggestedBasis = "") }
        viewModelScope.launch {
            settingsRepository.setLastSelectedCategoryId(categoryId)
        }
    }

    fun toggleFavorite() {
        _uiState.update { it.copy(isFavorite = !it.isFavorite) }
    }

    fun setShowCreateCategoryDialog(show: Boolean) {
        _uiState.update { it.copy(showCreateCategoryDialog = show) }
    }

    fun setShowProLimitNotice(show: Boolean) {
        _uiState.update { it.copy(showProLimitNotice = show) }
    }

    fun createCategory(name: String, avatarIcon: String) {
        val normalized = name.trim()
        if (normalized.isBlank() || normalized == "未分類" || normalized.length > 80 || normalized.any { it.isISOControl() }) return
        viewModelScope.launch {
            val existing = categoryDao.getCategoryByName(normalized)
            val customCount = categoryDao.getAllCategories().count { !it.isDefault }
            if (existing == null && !settingsRepository.isProUnlocked.first() &&
                customCount >= com.reater.app.domain.OnDeviceClassifier.FREE_CUSTOM_CATEGORY_LIMIT) {
                _uiState.update { it.copy(showProLimitNotice = true, showCreateCategoryDialog = false) }
                return@launch
            }
            val newId = existing?.id ?: categoryDao.getOrCreateCategory(CategoryEntity(
                name = normalized, colorArgb = 0xFF8B5D34.toInt(), avatarIcon = avatarIcon.ifBlank { "life" }
            ))
            onCategorySelected(newId)
            savedStateHandle["categoryQuery"] = normalized
            _uiState.update { it.copy(categoryQuery = normalized, isCategoryDropdownExpanded = false,
                showCreateCategoryDialog = false) }
        }
    }

    fun dismissSaveConflict() {
        _uiState.update { it.copy(showSaveConflict = false) }
    }

    fun savePost(saveAsNew: Boolean? = null, triggerAiAnalysis: Boolean? = null) {
        if (_uiState.value.isSaving) return
        _uiState.update { it.copy(isSaving = true, showSaveConflict = false, saveError = null) }

        viewModelScope.launch {
            try {
                // 優先使用當前快照；若仍在抓取且尚未解析出任何內文與結果，短暫等候 800ms；
                // 若已有內文，則直接存檔並交由背景下載 Worker 接續下載媒體，不再阻塞使用者。
                var state = _uiState.value
                if ((state.isFetching || state.webResolving) && state.bodyText.isBlank() && state.fetchedResult == null) {
                    val completedState = kotlinx.coroutines.withTimeoutOrNull(800) {
                        uiState.first { !it.isFetching && !it.webResolving }
                    }
                    if (completedState != null) {
                        state = completedState
                    }
                }
                fetchJob?.cancel()
                fetchJob = null
                if (saveAsNew == false) {
                    val existingFetched = state.fetchedResult
                    val hasExistingContent = existingFetched != null && (
                        existingFetched.bodyText.isNotBlank() ||
                            existingFetched.media.isNotEmpty() ||
                            existingFetched.comments.isNotEmpty()
                        )
                    val fresh = if (hasExistingContent) {
                        existingFetched
                    } else if (state.platform == UrlParser.PLATFORM_INSTAGRAM) {
                        instagramClient.fetchPost(state.targetUrl, state.shortcode).getOrNull() ?: existingFetched
                    } else if (state.platform == UrlParser.PLATFORM_X) {
                        xClient.fetchPost(state.targetUrl, state.shortcode).getOrNull() ?: existingFetched
                    } else if (state.platform == UrlParser.PLATFORM_FACEBOOK) {
                        facebookClient.fetchPost(state.targetUrl, state.shortcode) { p ->
                            _uiState.update { it.copy(downloadProgress = p) }
                        }.getOrNull() ?: existingFetched
                    } else if (state.platform == UrlParser.PLATFORM_YOUTUBE) {
                        youtubeClient.fetchPost(state.targetUrl, state.shortcode) { p ->
                            _uiState.update { it.copy(downloadProgress = p) }
                        }.getOrNull() ?: existingFetched
                    } else {
                        graphQLClient.fetchPostByPostIdOrShortcode(
                            state.targetUrl, state.shortcode
                        ).getOrNull() ?: existingFetched
                    }
                    if (fresh != null) {
                        val mergedMedia = if (fresh.media.isNotEmpty()) fresh.media else existingFetched?.media.orEmpty()
                        val mergedComments = if (fresh.comments.isNotEmpty()) fresh.comments else existingFetched?.comments.orEmpty()
                        val mergedResult = fresh.copy(media = mergedMedia, comments = mergedComments)
                        val freshBody = if (mergedResult.parentChain.isNotEmpty()) {
                            buildThreadDisplayBody(mergedResult.parentChain, mergedResult.authorHandle, mergedResult.bodyText)
                        } else mergedResult.bodyText.ifBlank { state.bodyText }
                        state = state.copy(
                            fetchedResult = mergedResult,
                            bodyText = if (savedStateHandle.get<Boolean>("bodyTextEdited") == true) state.bodyText else freshBody.ifBlank { state.bodyText },
                            commentsText = if (mergedComments.isNotEmpty()) {
                                mergedComments.joinToString("\n\n") { "@${it.author}: ${it.text}" }
                            } else state.commentsText,
                            authorHandle = mergedResult.authorHandle.ifBlank { state.authorHandle },
                            shortcode = mergedResult.shortcode.ifBlank { state.shortcode }
                        )
                    }
                }
                val itemId = repository.savePost(
                    canonicalUrl = state.targetUrl.ifBlank { "https://www.threads.com/unknown/${System.currentTimeMillis()}" },
                    shortcode = state.shortcode.ifBlank { "sc_${System.currentTimeMillis()}" },
                    authorHandle = state.authorHandle.ifBlank { "threads_user" },
                    bodyText = state.bodyText,
                    commentsText = state.commentsText,
                    manualNote = state.manualNote,
                    manualSummary = "",
                    categoryId = state.selectedCategoryId,
                    categoryExplicitlySelected = userPickedCategory,
                    manualNoteEdited = savedStateHandle["manualNoteEdited"] ?: false,
                    fetchedResult = state.fetchedResult,
                    isFavorite = state.isFavorite,
                    saveAsNew = saveAsNew == true,
                    overwriteConfirmed = saveAsNew == false,
                    platform = state.platform
                )
                val shouldAnalyze = triggerAiAnalysis ?: (state.aiAnalyzeOnSave && state.hasApiKey)
                if (shouldAnalyze) {
                    com.reater.app.notify.AiAnalysisWorker.schedule(
                        context = appContext,
                        itemId = itemId,
                        postTitle = state.bodyText.take(40),
                        manualNote = state.manualNote
                    )
                }
                // 若有尚未完成離線下載的媒體，交由 MediaDownloadWorker 在背景繼續下載並於通知欄顯示即時進度。
                // 以資料庫為準（localPath 空白或檔案已不存在），因為前景抓取可能在使用者按「背景下載」時
                // 被取消，存檔後還沒下載的媒體一樣要能接續，不能只看記憶體裡的抓取結果。
                val pendingMediaAfterSave = runCatching {
                    mediaDao.getMediaByItemId(itemId)
                }.getOrNull().orEmpty()
                val pendingMediaCount = pendingMediaAfterSave.count { m ->
                    m.remoteUrl.isNotBlank() &&
                        (m.localPath.isBlank() || !java.io.File(m.localPath).exists() || java.io.File(m.localPath).length() <= 0L)
                }

                val hasPending = pendingMediaCount > 0
                if (hasPending) {
                    com.reater.app.notify.MediaDownloadWorker.schedule(
                        context = appContext,
                        itemId = itemId,
                        postTitle = state.bodyText.take(40),
                        shortcode = state.shortcode
                    )
                }

                // 儲存後未讀提醒（設定可調分鐘數 / 開關）
                runCatching {
                    if (settingsRepository.unreadNudgeEnabled.first()) {
                        NotifyCenter.scheduleUnreadNudge(
                            appContext,
                            itemId,
                            state.bodyText.take(60).ifBlank { "@${state.authorHandle}" },
                            settingsRepository.unreadNudgeDelayMin.first()
                        )
                    }
                }
                _uiState.update { it.copy(isSaving = false, isSaved = true, hasPendingMediaBackgroundDownload = hasPending) }
            } catch (e: ThreadPostRepository.SaveConflictException) {
                _uiState.update { it.copy(isSaving = false, showSaveConflict = true,
                    conflictIsInTrash = e.isInTrash) }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                _uiState.update { it.copy(isSaving = false, saveError = e.localizedMessage ?: appContext.getString(R.string.error_save_failed)) }
            }
        }
    }
}
