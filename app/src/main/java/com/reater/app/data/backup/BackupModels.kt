package com.reater.app.data.backup

import android.content.Context
import com.reater.app.ui.components.formatEtaText
import com.reater.app.ui.components.selectEtaFormatRes
import kotlinx.serialization.Serializable

@Serializable
data class ExportedSettings(
    val themeMode: String = "system",
    val fontScale: Float = 1f,
    val unreadNudgeEnabled: Boolean = true,
    val unreadNudgeDelayMin: Int = 10,
    val reviewDigestEnabled: Boolean = true,
    val reviewDigestHour: Int = 21,
    val selectedModel: String = "gpt-5-nano",
    val customBaseUrl: String = "https://api.openai.com/v1",
    val aiTransmissionConsent: Boolean = false,
    val customAvatarId: String = "life",
    val customAvatarUri: String? = null,
    val autoFetchEnabled: Boolean = true,
    val lastCategoryName: String? = null,
    val isProLicensed: Boolean = false,
    val proLicenseEmail: String? = null,
    val proLicenseCode: String? = null,
    val aiAnalyzeOnSave: Boolean = false
)

@Serializable
data class ExportedAvatarFile(val name: String, val contentBase64: String)

@Serializable
data class ExportedAsset(val path: String, val size: Long, val sha256: String)

@Serializable
data class ExportedQuery(val name: String, val filterJson: String, val createdAt: Long)

@Serializable
data class ReaterExportV1(
    val version: String = "v1",
    val fileFormat: String = "reater",
    val exportedAt: Long = System.currentTimeMillis(),
    val appVersion: String = "1.0.2",
    val settings: ExportedSettings? = null,
    val items: List<ExportedItem>,
    val categories: List<ExportedCategory> = emptyList(),
    val collections: List<ExportedCollection> = emptyList(),
    val avatarFiles: List<ExportedAvatarFile> = emptyList(),
    val avatarHistory: List<String> = emptyList(),
    val currentAvatarReference: String? = null,
    val assets: List<ExportedAsset> = emptyList(),
    val queries: List<ExportedQuery> = emptyList()
)

@Serializable
data class ExportedCollection(
    val name: String,
    val iconName: String = "life",
    val rulesJson: String,
    val sortOrder: Int = 0,
    val isEnabled: Boolean = true,
    val createdAt: Long? = null
)

@Serializable
data class ExportedItem(
    val canonicalUrl: String,
    val shortcode: String,
    val authorHandle: String,
    val authorDisplayName: String,
    val postedAt: Long,
    val bodyText: String,
    val commentsText: String,
    val manualNote: String,
    val manualSummary: String,
    val aiSummary: String? = null,
    val isRead: Boolean,
    val isFavorite: Boolean,
    val tags: List<String> = emptyList(),
    val comments: List<ExportedComment> = emptyList(),
    val categoryName: String? = null,
    val media: List<ExportedMedia> = emptyList(),
    val topicTag: String = "",
    val isDeleted: Boolean = false,
    val openCount: Int = 0,
    val lastOpenedAt: Long = 0L,
    val authorProfileUrl: String = "",
    val authorVerified: Boolean = false,
    val postedAtRaw: String = "",
    val mediaJson: String = "[]",
    val likeCount: Int = 0,
    val replyCount: Int = 0,
    val repostCount: Int = 0,
    val sourceFetchedAt: Long? = null,
    val sourceVersion: Int = 1,
    val lastFetchStatus: String = "NOT_FETCHED",
    val lastFetchAt: Long = 0,
    val rawJsonMin: String = "",
    /** THREADS（預設，舊備份）/ INSTAGRAM */
    val platform: String = com.reater.app.domain.UrlParser.PLATFORM_THREADS,
    val deletedAt: Long? = null,
    val userBodyOverride: String? = null,
    val editedAt: Long? = null,
    val editSource: String = "IMPORT",
    val dirtyFlag: Boolean = false,
    val aiRuns: List<com.reater.app.data.local.entity.AiRunEntity> = emptyList(),
    val fetchAttempts: List<com.reater.app.data.local.entity.FetchAttemptEntity> = emptyList()
)

@Serializable
data class ExportedComment(
    val externalId: String,
    val author: String,
    val text: String,
    val likeCount: Int,
    val parentExternalId: String? = null,
    val depth: Int = 0,
    val sortKey: String = "",
    val mediaJson: String = "",
    val authorProfileUrl: String = "",
    val authorProfileLocalPath: String = "",
    val fetchedAt: Long = 0L
)

@Serializable
data class ExportedMedia(
    val kind: String,
    val remoteUrl: String,
    val width: Int = 0,
    val height: Int = 0,
    val position: Int = 0,
    val archivePath: String = ""
)

@Serializable
data class ExportedCategory(
    val name: String,
    val colorArgb: Int,
    val sort: Int,
    val isDefault: Boolean,
    val avatarIcon: String = "life",
    val originalId: Long? = null,
    val updatedAt: Long? = null,
    val keywords: List<ExportedKeyword> = emptyList()
)

@Serializable
data class ExportedKeyword(
    val term: String,
    val lang: String,
    val weight: Int,
    val matchScope: String
)

data class BackupProgress(
    val current: Int,
    val total: Int,
    val stage: String,
    val detail: String = "",
    val estimatedRemainingSeconds: Long? = null
) {
    val fraction: Float
        get() = if (total > 0) (current.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0f

    /** 供 UI 顯示的 ETA 文字（需 Context 解析字串資源） */
    fun etaText(context: Context): String? = estimatedRemainingSeconds?.let { sec ->
        formatEtaText(context, sec)
    }
}

/** ETA 分支選擇（純邏輯：字串資源 ID + 格式參數），供 BackupProgress.etaText 與單元測試使用 */
internal fun etaFormatSelection(seconds: Long): Pair<Int, LongArray> = selectEtaFormatRes(seconds)

class EtaEstimator(val total: Int) {
    private val startTimeNs = System.nanoTime()

    fun estimateRemainingSeconds(current: Int): Long? {
        if (current <= 0 || total <= 0) return null
        if (current >= total) return 0L
        val elapsedSec = (System.nanoTime() - startTimeNs) / 1_000_000_000.0
        if (elapsedSec < 0.2) return null
        val rate = current / elapsedSec
        if (rate <= 0.0) return null
        val remaining = (total - current) / rate
        return remaining.toLong().coerceAtLeast(1L)
    }
}
