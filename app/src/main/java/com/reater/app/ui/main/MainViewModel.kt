package com.reater.app.ui.main

import android.app.Activity
import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.work.WorkManager
import com.reater.app.R
import com.reater.app.data.backup.BackupManager
import com.reater.app.data.backup.BackupProgress
import com.reater.app.data.billing.BillingUiState
import com.reater.app.data.billing.PlayBillingManager
import com.reater.app.data.local.dao.CategoryDao
import com.reater.app.data.local.dao.ProDao
import com.reater.app.data.local.entity.CategoryEntity
import com.reater.app.data.local.entity.ItemDetail
import com.reater.app.data.local.entity.SavedCollectionEntity
import com.reater.app.data.remote.OpenAiClient
import com.reater.app.data.repository.SettingsRepository
import com.reater.app.data.repository.ThreadPostRepository
import com.reater.app.domain.CollectionRule
import com.reater.app.domain.CustomKeywordRule
import com.reater.app.domain.OnDeviceClassifier
import com.reater.app.domain.SmartCollectionEngine
import com.reater.app.notify.AiAnalysisWorker
import com.reater.app.notify.NotifyCenter
import com.reater.app.ui.components.startOfToday
import com.reater.app.ui.components.startOfWeek
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.InputStream
import java.io.OutputStream
import java.util.Collections
import javax.inject.Inject

@HiltViewModel
class MainViewModel @Inject constructor(
    @ApplicationContext private val appContext: Context,
    private val repository: ThreadPostRepository,
    private val settingsRepository: SettingsRepository,
    private val smartCollectionEngine: SmartCollectionEngine,
    private val proDao: ProDao,
    private val categoryDao: CategoryDao,
    private val openAiClient: OpenAiClient,
    private val billingManager: PlayBillingManager,
    private val backupManager: BackupManager
) : ViewModel() {

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery

    /** 音訊貼文來源重抓（fbcdn 網址過期時匯出/歌詞卡回復用） */
    suspend fun refreshAudioPostSources(
        canonicalUrl: String,
        shortcode: String
    ): ThreadPostRepository.RefreshedAudioSources? =
        repository.refreshAudioPostSources(canonicalUrl, shortcode)

    private val _tabIndex = MutableStateFlow(0) // 0: All, 1: Unread, 2: Favorite, 3: Pro 分類, 4: Trash, 5: 分析
    val tabIndex: StateFlow<Int> = _tabIndex

    // PRO Tab 分類篩選：null=全部，-1=未分類，其餘=分類 id
    private val _proCategoryFilter = MutableStateFlow<Long?>(null)
    val proCategoryFilter: StateFlow<Long?> = _proCategoryFilter

    fun openCategory(categoryId: Long?) {
        _proCategoryFilter.value = categoryId ?: -1L
        _tabIndex.value = 0
    }

    private val categoryMoveMutex = Mutex()

    fun moveCategory(category: CategoryEntity, direction: Int) {
        viewModelScope.launch {
            categoryMoveMutex.withLock {
                val ordered = categoryDao.getAllCategories().toMutableList()
                val index = ordered.indexOfFirst { it.id == category.id }
                val target = index + direction
                if (index < 0 || target !in ordered.indices) return@withLock
                Collections.swap(ordered, index, target)
                categoryDao.reorderCategories(ordered.map { it.id })
            }
        }
    }

    fun reorderAllCategories(newOrderedCategories: List<CategoryEntity>) {
        viewModelScope.launch {
            categoryMoveMutex.withLock {
                categoryDao.reorderCategories(newOrderedCategories.map { it.id })
            }
        }
    }

    fun updateCollectionRule(collection: SavedCollectionEntity, rule: CollectionRule) {
        viewModelScope.launch { smartCollectionEngine.updateRule(collection, rule) }
    }

    fun updateCollection(collection: SavedCollectionEntity, newName: String, newIcon: String, rule: CollectionRule) {
        viewModelScope.launch {
            val json = Json { ignoreUnknownKeys = true }
            val updated = collection.copy(
                name = newName,
                iconName = newIcon,
                isEnabled = rule.enabled,
                rulesJson = json.encodeToString(CollectionRule.serializer(), rule)
            )
            proDao.insertCollection(updated)
        }
    }

    fun deleteCollection(collection: SavedCollectionEntity) {
        viewModelScope.launch {
            proDao.deleteCollection(collection.id)
        }
    }

    fun setProCategoryFilter(id: Long?) {
        _proCategoryFilter.value = id
    }

    val isProUnlocked: StateFlow<Boolean> = settingsRepository.isProUnlocked
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    val customAvatarId: StateFlow<String> = settingsRepository.customAvatarId
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "life")

    val customAvatarUri: StateFlow<String?> = settingsRepository.customAvatarUri
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    fun setCustomAvatarId(id: String) {
        viewModelScope.launch { settingsRepository.setCustomAvatarId(id) }
    }

    fun setCustomAvatarUri(uri: String?) {
        viewModelScope.launch { settingsRepository.setCustomAvatarUri(uri) }
    }

    val billingUiState: StateFlow<BillingUiState> = billingManager.uiState

    val customBaseUrl: StateFlow<String> = settingsRepository.customBaseUrl
        .stateIn(viewModelScope, SharingStarted.Eagerly, "https://api.openai.com/v1")

    val selectedModel: StateFlow<String> = settingsRepository.selectedModel
        .stateIn(viewModelScope, SharingStarted.Eagerly, "")

    val aiTransmissionConsent: StateFlow<Boolean> = settingsRepository.aiTransmissionConsent
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    val smartRuleContentKeywordsEnabled: StateFlow<Boolean> = settingsRepository.smartRuleContentKeywordsEnabled
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)

    val smartRuleAuthorEnabled: StateFlow<Boolean> = settingsRepository.smartRuleAuthorEnabled
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)

    private val customRulesJsonSerializer = Json { ignoreUnknownKeys = true }

    val smartRuleCustomKeywords: StateFlow<List<CustomKeywordRule>> = settingsRepository.smartRuleCustomKeywordsJson
        .map { json: String ->
            runCatching {
                customRulesJsonSerializer.decodeFromString(
                    ListSerializer(CustomKeywordRule.serializer()),
                    json
                )
            }.getOrDefault(emptyList())
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    fun setSmartRuleContentKeywordsEnabled(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setSmartRuleContentKeywordsEnabled(enabled) }
    }

    fun setSmartRuleAuthorEnabled(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setSmartRuleAuthorEnabled(enabled) }
    }

    fun saveCustomKeywordRule(rule: CustomKeywordRule) {
        viewModelScope.launch {
            val current = smartRuleCustomKeywords.value.toMutableList()
            val idx = current.indexOfFirst { it.id == rule.id }
            if (idx >= 0) {
                current[idx] = rule
            } else {
                current.add(rule)
            }
            settingsRepository.setSmartRuleCustomKeywordsJson(
                customRulesJsonSerializer.encodeToString(ListSerializer(CustomKeywordRule.serializer()), current)
            )
        }
    }

    fun deleteCustomKeywordRule(ruleId: String) {
        viewModelScope.launch {
            val current = smartRuleCustomKeywords.value.filter { it.id != ruleId }
            settingsRepository.setSmartRuleCustomKeywordsJson(
                customRulesJsonSerializer.encodeToString(ListSerializer(CustomKeywordRule.serializer()), current)
            )
        }
    }

    fun applySmartClassification(onDone: (Int) -> Unit) {
        viewModelScope.launch {
            val count = repository.applySmartClassificationToAll(onlyUnclassified = false)
            onDone(count)
        }
    }

    val smartCollections: StateFlow<List<SavedCollectionEntity>> = proDao.observeAllCollections()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val categories: StateFlow<List<CategoryEntity>> = categoryDao.observeAllCategories()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val trashPosts: StateFlow<List<ItemDetail>> = repository.observeTrashPosts()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    @OptIn(ExperimentalCoroutinesApi::class)
    val posts: StateFlow<List<ItemDetail>> = combine(_searchQuery, _tabIndex) { query, tab ->
        Pair(query, tab)
    }.flatMapLatest { (query, tab) ->
        if (query.isNotBlank()) {
            repository.searchPosts(query)
        } else {
            when (tab) {
                1 -> repository.observeUnreadPosts()
                2 -> repository.observeFavoritePosts()
                4 -> repository.observeTrashPosts()
                else -> repository.observeAllPosts()
            }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val allPosts: StateFlow<List<ItemDetail>> = repository.observeAllPosts()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val unreadPosts: StateFlow<List<ItemDetail>> = repository.observeUnreadPosts()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val favoritePosts: StateFlow<List<ItemDetail>> = repository.observeFavoritePosts()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    init {
        viewModelScope.launch {
            settingsRepository.isProUnlocked.collect { pro ->
                if (pro) smartCollectionEngine.seedDefaultProCollectionsIfEmpty()
            }
        }
        viewModelScope.launch {
            repository.purgeExpiredTrash()
        }
    }

    fun onSearchQueryChanged(q: String) {
        _searchQuery.value = q
    }

    fun onTabChanged(index: Int) {
        _tabIndex.value = index
    }

    fun toggleRead(item: ItemDetail) {
        viewModelScope.launch {
            repository.toggleReadStatus(item.item.id, !item.isRead)
        }
    }

    fun markAsRead(item: ItemDetail) {
        if (!item.isRead) {
            viewModelScope.launch {
                repository.toggleReadStatus(item.item.id, true)
            }
        }
    }

    fun toggleFavorite(item: ItemDetail) {
        viewModelScope.launch {
            repository.toggleFavoriteStatus(item.item.id, !item.isFavorite)
        }
    }

    /** 詳情頁 ... 選單改分類用 */
    fun updateCategory(itemId: Long, categoryId: Long?) {
        viewModelScope.launch {
            repository.updateCategory(itemId, categoryId)
        }
    }

    // PRO Tab 建分類 Dialog 狀態（免費 3 自訂上限，滿額轉解鎖）
    private val _showCreateCategoryDialog = MutableStateFlow(false)
    val showCreateCategoryDialog: StateFlow<Boolean> = _showCreateCategoryDialog

    private val _createCategoryPrefill = MutableStateFlow("")
    val createCategoryPrefill: StateFlow<String> = _createCategoryPrefill

    private val _showProLimitNotice = MutableStateFlow(false)
    val showProLimitNotice: StateFlow<Boolean> = _showProLimitNotice

    fun setShowCreateCategoryDialog(show: Boolean, prefill: String = "") {
        if (show) _createCategoryPrefill.value = prefill
        _showCreateCategoryDialog.value = show
    }

    fun setShowProLimitNotice(show: Boolean) {
        _showProLimitNotice.value = show
    }

    // 分類編輯狀態：null = 未開啟編輯；非 null = 正在編輯該分類
    private val _editingCategory = MutableStateFlow<CategoryEntity?>(null)
    val editingCategory: StateFlow<CategoryEntity?> = _editingCategory

    fun setEditingCategory(category: CategoryEntity?) {
        _editingCategory.value = category
    }

    fun renameCategory(id: Long, name: String, avatarIcon: String) {
        if (name.isBlank()) return
        viewModelScope.launch {
            val normalized = name.trim()
            if (normalized == "未分類" || normalized.length > 80 || normalized.any { it.isISOControl() }) return@launch
            val existing = categoryDao.getCategoryByName(normalized)
            if (existing != null && existing.id != id) return@launch
            categoryDao.updateCategoryMeta(id, normalized, avatarIcon.ifBlank { "life" })
            _editingCategory.value = null
        }
    }

    fun deleteCategory(id: Long) {
        viewModelScope.launch {
            val target = categories.value.firstOrNull { it.id == id } ?: return@launch
            // 內建分類不可刪除：僅允許重新命名/換圖
            if (target.isDefault) return@launch
            categoryDao.deleteCategory(id)
            categoryDao.nullOutDanglingCategoryRefs()
            if (_proCategoryFilter.value == id) _proCategoryFilter.value = null
            _editingCategory.value = null
        }
    }

    fun createCategory(name: String, avatarIcon: String) {
        if (name.isBlank() || name.trim() == "未分類" || name.trim().length > 80 || name.any { it.isISOControl() }) return
        val customCount = categories.value.count { !it.isDefault }
        if (!isProUnlocked.value && customCount >= OnDeviceClassifier.FREE_CUSTOM_CATEGORY_LIMIT) {
            _showCreateCategoryDialog.value = false
            _showProLimitNotice.value = true
            return
        }
        viewModelScope.launch {
            categoryDao.getOrCreateCategory(
                CategoryEntity(
                    name = name.trim(),
                    colorArgb = 0xFF8B5D34.toInt(),
                    avatarIcon = avatarIcon.ifBlank { "life" }
                )
            )
            _showCreateCategoryDialog.value = false
        }
    }

    /**
     * 詳細檢視內建新建分類：建立後直接套用到指定貼文。
     * 與 PRO Tab 的 [createCategory] 共用配額/正規化規則，避免三處 UI 行為分叉；
     * 已存在同名分類則直接套用既有 id（與儲存頁一致）。
     */
    fun createCategoryAndAssign(itemId: Long, name: String, avatarIcon: String) {
        val normalized = name.trim()
        if (normalized.isBlank() || normalized == "未分類" || normalized.length > 80 || normalized.any { it.isISOControl() }) return
        viewModelScope.launch {
            val existing = runCatching { categoryDao.getCategoryByName(normalized) }.getOrNull()
            val customCount = runCatching { categoryDao.getAllCategories().count { !it.isDefault } }
                .getOrDefault(categories.value.count { !it.isDefault })
            if (existing == null && !isProUnlocked.value &&
                customCount >= OnDeviceClassifier.FREE_CUSTOM_CATEGORY_LIMIT
            ) {
                _showProLimitNotice.value = true
                return@launch
            }
            val newId = existing?.id ?: categoryDao.getOrCreateCategory(
                CategoryEntity(
                    name = normalized,
                    colorArgb = 0xFF8B5D34.toInt(),
                    avatarIcon = avatarIcon.ifBlank { "life" }
                )
            )
            runCatching { repository.updateCategory(itemId, newId) }
        }
    }

    // ---------- 分析頁 ----------

    data class AnalyticsUiState(
        val loading: Boolean = true,
        val savedToday: Int = 0,
        val openedToday: Int = 0,
        val totalReviews: Int = 0,
        val dailySaved: List<Pair<String, Int>> = emptyList(),
        val hourlySaved: List<Pair<Int, Int>> = emptyList()
    )

    private val _analytics = MutableStateFlow(AnalyticsUiState())
    val analytics: StateFlow<AnalyticsUiState> = _analytics

    /** 詳情開啟計數（分析頁打開 / 回顧用） */
    fun recordOpen(item: ItemDetail) {
        viewModelScope.launch {
            repository.recordOpen(item.item.id)
            if (_tabIndex.value == 5) loadAnalytics()
        }
    }

    fun loadAnalytics() {
        viewModelScope.launch {
            _analytics.value = AnalyticsUiState(loading = true)
            val pro = isProUnlocked.value
            val today = startOfToday()
            val since = if (pro) {
                today - 29L * 24 * 60 * 60 * 1000
            } else {
                startOfWeek()
            }
            val snap = repository.getAnalytics(since, today)
            _analytics.value = AnalyticsUiState(
                loading = false,
                savedToday = snap.savedToday,
                openedToday = snap.openedToday,
                totalReviews = snap.totalReviews,
                dailySaved = snap.dailySaved,
                hourlySaved = snap.hourlySaved
            )
        }
    }

    // ---------- 外觀（主題 / 字體） ----------

    val themeMode: StateFlow<String> = settingsRepository.themeMode
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "system")

    val fontScale: StateFlow<Float> = settingsRepository.fontScale
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 1f)

    fun setThemeMode(mode: String) {
        viewModelScope.launch { settingsRepository.setThemeMode(mode) }
    }

    fun setFontScale(scale: Float) {
        viewModelScope.launch { settingsRepository.setFontScale(scale) }
    }

    // ---------- 通知（未讀提醒 / 每日回顧） ----------

    val unreadNudgeEnabled: StateFlow<Boolean> = settingsRepository.unreadNudgeEnabled
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)

    val unreadNudgeDelayMin: StateFlow<Int> = settingsRepository.unreadNudgeDelayMin
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 10)

    val reviewDigestEnabled: StateFlow<Boolean> = settingsRepository.reviewDigestEnabled
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)

    val reviewDigestHour: StateFlow<Int> = settingsRepository.reviewDigestHour
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 21)

    fun setUnreadNudgeEnabled(context: Context, enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setUnreadNudgeEnabled(enabled)
        }
    }

    fun setUnreadNudgeDelayMin(delay: Int) {
        viewModelScope.launch { settingsRepository.setUnreadNudgeDelayMin(delay) }
    }

    fun setReviewDigestEnabled(context: Context, enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setReviewDigestEnabled(enabled)
            val savedHour = settingsRepository.reviewDigestHour.first()
            NotifyCenter.rescheduleReviewDigest(
                context.applicationContext, enabled, savedHour
            )
        }
    }

    fun setReviewDigestHour(context: Context, hour: Int) {
        viewModelScope.launch {
            settingsRepository.setReviewDigestHour(hour)
            if (settingsRepository.reviewDigestEnabled.first()) {
                NotifyCenter.rescheduleReviewDigest(
                    context.applicationContext, true, hour
                )
            }
        }
    }

    fun moveToTrash(item: ItemDetail) {
        viewModelScope.launch {
            repository.moveToTrash(item.item.id)
        }
    }

    fun restoreFromTrash(item: ItemDetail) {
        viewModelScope.launch {
            repository.restoreFromTrash(item.item.id)
        }
    }

    fun deletePermanently(item: ItemDetail) {
        viewModelScope.launch {
            repository.deletePost(item.item.id)
        }
    }

    fun emptyTrash() {
        viewModelScope.launch {
            repository.emptyTrash()
        }
    }

    suspend fun unlockWithPasscode(code: String, email: String): Boolean {
        return settingsRepository.unlockProWithPasscode(code, email)
    }

    fun buyPro(activity: Activity) = billingManager.launchPurchase(activity)
    fun restorePro() = billingManager.refreshPurchases()

    suspend fun exportJson(
        output: OutputStream,
        onProgress: (BackupProgress) -> Unit = {}
    ) = backupManager.exportToJson(output, onProgress)

    suspend fun exportCsv(output: OutputStream) = backupManager.exportToCsv(output)

    suspend fun importJson(
        input: InputStream,
        onProgress: (BackupProgress) -> Unit = {}
    ) = backupManager.importFromJson(input, onProgress)

    fun saveAiConfig(apiKey: String, baseUrl: String, model: String) {
        viewModelScope.launch {
            if (apiKey.isNotBlank()) settingsRepository.setOpenAiApiKey(apiKey)
            if (baseUrl.isNotBlank()) settingsRepository.setCustomBaseUrl(baseUrl)
            if (model.isNotBlank()) settingsRepository.setSelectedModel(model)
        }
    }

    suspend fun fetchAvailableModels(apiKey: String, baseUrl: String): Result<List<String>> =
        openAiClient.fetchModels(apiKey, baseUrl)

    fun setAiTransmissionConsent(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setAiTransmissionConsent(enabled) }
    }

    suspend fun getSavedApiKey(): String? {
        return settingsRepository.getOpenAiApiKey()
    }

    val aiAnalyzeOnSave: StateFlow<Boolean> = settingsRepository.aiAnalyzeOnSave
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    fun setAiAnalyzeOnSave(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setAiAnalyzeOnSave(enabled) }
    }

    suspend fun getItemDetailById(id: Long): ItemDetail? = repository.getItemDetailById(id)
    fun observePostDetail(id: Long): Flow<ItemDetail?> = repository.observePostDetail(id)

    private val noteWriteMutex = Mutex()

    fun updateManualNote(itemId: Long, note: String) {
        viewModelScope.launch {
            noteWriteMutex.lock()
            try {
                repository.updateManualNote(itemId, note)
            } finally {
                noteWriteMutex.unlock()
            }
        }
    }

    private val _aiActiveItemIds = MutableStateFlow<Set<Long>>(emptySet())
    val aiActiveItemIds: StateFlow<Set<Long>> = _aiActiveItemIds

    fun startBackgroundAiAnalysis(context: Context, item: ItemDetail, manualNote: String = item.manualNote) {
        val itemId = item.item.id
        _aiActiveItemIds.update { it + itemId }
        AiAnalysisWorker.schedule(
            context = context.applicationContext,
            itemId = itemId,
            postTitle = item.displayBody.take(40),
            manualNote = manualNote
        )
        // 觀察工作是否已完成（透過 Flow 同步更新狀態）
        viewModelScope.launch {
            val workManager = WorkManager.getInstance(context.applicationContext)
            workManager.getWorkInfosForUniqueWorkFlow("ai_analysis_work_$itemId").collect { workInfoList ->
                val state = workInfoList.firstOrNull()?.state
                if (state != null && state.isFinished) {
                    _aiActiveItemIds.update { it - itemId }
                }
            }
        }
    }

    suspend fun summarizeItemWithAi(item: ItemDetail, manualNote: String = item.manualNote): Result<String> {
        if (!aiTransmissionConsent.value) {
            return Result.failure(IllegalStateException(appContext.getString(R.string.main_error_ai_not_authorized)))
        }
        val key = settingsRepository.getOpenAiApiKey().orEmpty()
        if (key.isBlank()) return Result.failure(IllegalStateException(appContext.getString(R.string.main_error_no_api_key)))

        val commentsJoined = item.comments.joinToString("\n") { "${it.author}: ${it.text}" }
        val summaryInput = listOf(item.displayBody, manualNote.takeIf { it.isNotBlank() }?.let {
            "使用者人工筆記：\n$it"
        }).filterNotNull().joinToString("\n\n")
        val res = openAiClient.analyzePost(
            apiKey = key,
            model = selectedModel.value,
            customBaseUrl = customBaseUrl.value,
            postContent = summaryInput,
            commentsContent = commentsJoined
        )

        return res.mapCatching { (analysis, usage) ->
            val summaryText = analysis.summary
            repository.persistAiAnalysis(
                itemId = item.item.id,
                analysis = analysis,
                usage = usage,
                model = selectedModel.value,
                inputHash = openAiClient.computeInputHash(summaryInput + "\n" + commentsJoined),
                promptVersion = "v1"
            )
            summaryText
        }
    }
}
