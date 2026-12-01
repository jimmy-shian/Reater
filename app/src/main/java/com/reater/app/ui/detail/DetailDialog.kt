package com.reater.app.ui.detail

import androidx.activity.compose.BackHandler
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import com.reater.app.ui.components.dismissFocusOnTap
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.material3.OutlinedTextField
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.CircleShape
import com.reater.app.ui.components.ThreadsStatsRow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.Popup
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.foundation.layout.heightIn
import com.reater.app.R
import com.reater.app.ui.player.applyDialogWindowImmersive
import com.reater.app.ui.player.findDialogWindow
import com.reater.app.ui.player.rememberMediaViewerSafeInsets
import coil.compose.AsyncImage
import com.reater.app.data.local.entity.CategoryEntity
import com.reater.app.data.local.entity.CommentEntity
import com.reater.app.data.local.entity.ItemDetail
import com.reater.app.data.remote.FetchedMedia
import com.reater.app.data.remote.FetchedMediaJson
import com.reater.app.ui.main.MainViewModel
import com.reater.app.ui.MediaViewerDialog
import com.reater.app.ui.ViewerMedia
import com.reater.app.ui.components.CategoryBadge
import com.reater.app.ui.components.CategoryDropdown
import com.reater.app.ui.components.LinkifiedText
import com.reater.app.ui.components.CopyableTextBlock
import com.reater.app.domain.TextAttachmentStore
import com.reater.app.ui.components.formatSavedTime
import com.reater.app.ui.feed.formatPostShareText
import com.reater.app.ui.player.InlineVideoPlayer
import com.reater.app.ui.player.VideoPlaybackManager
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.abs

private data class ThreadPostBlock(
    val author: String,
    val isParent: Boolean,
    val body: String,
    /** 區塊標籤：「母文」/「分享」，主文為 null */
    val label: String? = null,
    val isVerified: Boolean = false
)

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
private fun parseThreadChain(rawBody: String, defaultAuthor: String): List<ThreadPostBlock> {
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

/** 區塊標籤顯示：parseThreadChain 的內部標記（「母文」/「分享」）僅供 UI 顯示，此處轉為字串資源（null 視為「分享」） */
@Composable
private fun blockLabelText(label: String?): String =
    stringResource(if (label == "母文") R.string.detail_block_root_post else R.string.detail_label_share)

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
private fun resolveThreadBlockMedia(
    item: ItemDetail,
    blocks: List<ThreadPostBlock>
): List<List<com.reater.app.data.local.entity.MediaEntity>> {
    if (blocks.isEmpty()) return emptyList()
    // 單塊：已存髒資料可能含同內容多變體（多解析度/多碼率存成多列），顯示前先正規化去重
    if (blocks.size == 1) return listOf(
        com.reater.app.data.remote.MediaDedup.distinctEntities(item.media.sortedBy { it.position })
    )
    // 正規化查表：同一內容不同清晰度 URL 視為同一媒體（byUrl 同時支援精確與正規化命中）
    val byUrlExact = item.media.associateBy { it.remoteUrl }
    val byUrlNorm = LinkedHashMap<String, com.reater.app.data.local.entity.MediaEntity>()
    for (m in item.media.sortedBy { it.position }) {
        byUrlNorm.putIfAbsent(
            com.reater.app.data.remote.MediaDedup.normalizeKey(m.remoteUrl),
            m
        )
    }
    fun lookup(url: String): com.reater.app.data.local.entity.MediaEntity? {
        byUrlExact[url]?.let { return it }
        return byUrlNorm[com.reater.app.data.remote.MediaDedup.normalizeKey(url)]
    }
    try {
        val raw = item.item.rawJsonMin
        if (raw.isNotBlank() && raw.contains("chainMedia")) {
            val root = org.json.JSONObject(raw)
            val chainArr = root.optJSONArray("chainMedia")
            val mainArr = root.optJSONArray("mainMedia")
            if (chainArr != null) {
                val out = ArrayList<List<com.reater.app.data.local.entity.MediaEntity>>(blocks.size)
                // 祖先塊：blocks[0..n-2] ← chainMedia[0..]
                for (i in 0 until blocks.size - 1) {
                    val urls = chainArr.optJSONObject(i)?.optJSONArray("media")
                    val list = ArrayList<com.reater.app.data.local.entity.MediaEntity>()
                    if (urls != null) {
                        for (j in 0 until urls.length()) {
                            val u = urls.optString(j).trim()
                            if (u.isBlank()) continue
                            lookup(u)?.let { list.add(it) }
                                ?: run {
                                    // 離線檔遺失仍用遠端顯示，避免整塊消失
                                    list.add(
                                        com.reater.app.data.local.entity.MediaEntity(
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
                val mainList = ArrayList<com.reater.app.data.local.entity.MediaEntity>()
                if (mainArr != null) {
                    for (j in 0 until mainArr.length()) {
                        val u = mainArr.optString(j).trim()
                        if (u.isBlank()) continue
                        lookup(u)?.let { mainList.add(it) }
                            ?: run {
                                mainList.add(
                                    com.reater.app.data.local.entity.MediaEntity(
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
                val deduped = ArrayList<List<com.reater.app.data.local.entity.MediaEntity>>(out.size)
                val seen = LinkedHashSet<String>()
                for (block in out) {
                    val kept = ArrayList<com.reater.app.data.local.entity.MediaEntity>(block.size)
                    for (m in com.reater.app.data.remote.MediaDedup.distinctEntities(block)) {
                        val key = com.reater.app.data.remote.MediaDedup.normalizeKey(m.remoteUrl)
                            .ifBlank { m.remoteUrl.trim() }
                        if (key.isBlank() || !seen.add(key)) continue
                        kept.add(m)
                    }
                    deduped.add(kept)
                }
                // 容錯：解析成功但全空、而 item.media 非空（去重/寫入異常）→ 回退舊邏輯
                if (deduped.flatten().isEmpty() && item.media.isNotEmpty()) {
                    return listOf(
                        com.reater.app.data.remote.MediaDedup.distinctEntities(
                            item.media.sortedBy { it.position }
                        )
                    ) +
                        List(blocks.size - 1) { emptyList<com.reater.app.data.local.entity.MediaEntity>() }
                }
                return deduped
            }
        }
    } catch (_: Exception) {
        // 落到舊資料相容
    }
    // 舊資料相容：全部歸還母文（blocks[0]），子文清空（顯示前先去重，避免已存雙份）
    val sorted = com.reater.app.data.remote.MediaDedup.distinctEntities(item.media.sortedBy { it.position })
    return listOf(sorted) + List(blocks.size - 1) { emptyList<com.reater.app.data.local.entity.MediaEntity>() }
}

/** 是否為舊合併資料（無 chainMedia 映射、卻有多塊 + 有媒體）：需顯示歸位提示 */
private fun isLegacyMergedMedia(item: ItemDetail, blocks: List<ThreadPostBlock>): Boolean {
    if (blocks.size <= 1 || item.media.isEmpty()) return false
    return !item.item.rawJsonMin.contains("chainMedia")
}

private val AVATAR_PALETTE = listOf(
    Color(0xFF8B5D34),
    Color(0xFF386A20),
    Color(0xFF006874),
    Color(0xFF984061),
    Color(0xFF7D5260),
    Color(0xFF1E88E5),
    Color(0xFFD81B60),
    Color(0xFF8E24AA),
    Color(0xFF00897B),
    Color(0xFFF4511E)
)

private fun getAvatarColor(name: String): Color {
    val hash = abs(name.hashCode())
    return AVATAR_PALETTE[hash % AVATAR_PALETTE.size]
}


@OptIn(ExperimentalFoundationApi::class)
@Composable
fun DetailDialog(
    item: ItemDetail,
    categories: List<CategoryEntity>,
    viewModel: MainViewModel,
    onDismiss: () -> Unit,
    onMoveToTrash: () -> Unit
) {
    val context = LocalContext.current
    val liveItem by viewModel.observePostDetail(item.item.id).collectAsState(initial = item)
    val currentItem = liveItem ?: item

    // 進入詳細檢視時，強制暫停背景 Feed 的所有影片播放；關閉詳細檢視時亦確保詳細檢視內的影片全部暫停銷毀
    DisposableEffect(Unit) {
        VideoPlaybackManager.pauseAll()
        onDispose {
            VideoPlaybackManager.pauseAll()
        }
    }
    var isSummarizing by remember { mutableStateOf(false) }
    val currentSummary = currentItem.aiSummary
    var manualNote by rememberSaveable(item.item.id) { mutableStateOf(currentItem.manualNote) }
    val latestNote by rememberUpdatedState(manualNote)
    val lifecycleOwner = LocalLifecycleOwner.current
    val detailScroll = rememberScrollState()
    val dismissCallback by rememberUpdatedState(onDismiss)
    val dragState = remember(item.item.id) { DetailDragState(detailScroll) { dismissCallback() } }
    DisposableEffect(lifecycleOwner, item.item.id) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) viewModel.updateManualNote(item.item.id, latestNote)
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            viewModel.updateManualNote(item.item.id, latestNote)
        }
    }
    var showAiConsent by remember { mutableStateOf(false) }
    val aiConsent by viewModel.aiTransmissionConsent.collectAsState()
    val isPro by viewModel.isProUnlocked.collectAsState()
    val coroutineScope = rememberCoroutineScope()
    val category = categories.firstOrNull { it.id == currentItem.userEdit?.categoryId }
    // 詳細檢視內建新建分類：與 PRO Tab / 儲存頁共用 CategoryCreateDialog（本地狀態，避免搶全域 Dialog）
    var showDetailCreateDialog by remember { mutableStateOf(false) }
    var detailCreatePrefill by remember { mutableStateOf("") }
    // 全螢幕媒體檢視器下標（null = 關閉；索引對應「祖先在前、主文在後」的扁平有序，與存檔合併順序一致）
    var viewerIndex by rememberSaveable(item.item.id) { mutableStateOf<Int?>(null) }
    var selectedMediaUrl by rememberSaveable(item.item.id) { mutableStateOf("") }
    // 左上 ... 溢位選單 + 改分類編輯器
    var showOverflow by remember { mutableStateOf(false) }
    var showCategoryEditor by remember { mutableStateOf(false) }
    // 檢視器数据源：按 position 排序並正規化去重，避免已存雙份在全螢幕左右滑出現重複
    val viewerSortedMedia = remember(item.media) {
        com.reater.app.data.remote.MediaDedup.distinctEntities(item.media.sortedBy { it.position })
    }
    // 音訊 metadata（曲名/歌手/封面/歌詞，AudioMetaStore 注入 rawJsonMin）keyed by
    // MediaDedup.normalizeKey(remoteUrl)：歌詞卡顯示與全螢幕匯出（音樂版/影片版）共用
    val audioMetaJsonByUrl = remember(item.item.rawJsonMin) {
        com.reater.app.domain.AudioMetaStore.toJsonUrlMap(item.item.rawJsonMin)
    }
    // 舊存檔可能沒有 audio_meta（歌詞卡/匯出用不到）：偵測到 AUDIO 媒體但查無 meta 時，
    // 重抓貼文一次，把新 metadata 合併進記憶體映射（不寫 DB），歌詞卡與匯出立即受惠。
    var refreshedMetaJsonByUrl by remember(item.item.id) {
        mutableStateOf<Map<String, String>>(emptyMap())
    }
    LaunchedEffect(item.media, item.item.rawJsonMin) {
        val audioMedia = item.media.firstOrNull { it.kind.equals("AUDIO", true) } ?: return@LaunchedEffect
        val missing = audioMetaJsonByUrl[com.reater.app.data.remote.MediaDedup.normalizeKey(audioMedia.remoteUrl)].isNullOrBlank()
        if (!missing || refreshedMetaJsonByUrl.isNotEmpty()) return@LaunchedEffect
        val fresh = viewModel.refreshAudioPostSources(item.item.canonicalUrl, item.item.shortcode) ?: return@LaunchedEffect
        if (fresh.audioMetaJson.isNotBlank()) {
            refreshedMetaJsonByUrl = mapOf(
                com.reater.app.data.remote.MediaDedup.normalizeKey(audioMedia.remoteUrl) to fresh.audioMetaJson,
                com.reater.app.data.remote.MediaDedup.normalizeKey(fresh.audioUrl) to fresh.audioMetaJson
            )
        }
    }
    val mergedAudioMetaJsonByUrl = remember(audioMetaJsonByUrl, refreshedMetaJsonByUrl) {
        audioMetaJsonByUrl + refreshedMetaJsonByUrl
    }
    /** 匯出用重抓：回傳新鮮的音訊網址/封面/歌詞（fbcdn 網址具時效性，過期後以此回復） */
    val refreshAudioSourcesForExport: suspend () -> com.reater.app.data.repository.ThreadPostRepository.RefreshedAudioSources? = {
        viewModel.refreshAudioPostSources(item.item.canonicalUrl, item.item.shortcode)
    }

    val aiActiveItemIds by viewModel.aiActiveItemIds.collectAsState()
    val isItemAiRunning = aiActiveItemIds.contains(item.item.id)

    // 留言內建圖片/影片的全螢幕檢視器（點留言圖片放大）
    var commentViewerMedia by remember { mutableStateOf<List<ViewerMedia>?>(null) }
    var commentViewerIndex by remember { mutableStateOf(0) }
    fun runAiSummary() {
        viewModel.startBackgroundAiAnalysis(context, item, manualNote)
        Toast.makeText(context, context.getString(R.string.detail_ai_started_background), Toast.LENGTH_SHORT).show()
    }

    if (showAiConsent) {
        Dialog(onDismissRequest = { showAiConsent = false }) {
            Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface) {
                Column(Modifier.padding(20.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(stringResource(R.string.detail_ai_consent_title), fontWeight = FontWeight.Bold, fontSize = 18.sp)
                        IconButton(onClick = { showAiConsent = false }, modifier = Modifier.size(32.dp)) {
                            Icon(Icons.Default.Close, contentDescription = stringResource(R.string.detail_accessibility_close), modifier = Modifier.size(20.dp))
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(stringResource(R.string.detail_ai_consent_message))
                    Spacer(Modifier.height(16.dp))
                    Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(onClick = { showAiConsent = false }) { Text(stringResource(R.string.detail_ai_consent_cancel)) }
                        Spacer(Modifier.width(8.dp))
                        Button(onClick = {
                            viewModel.setAiTransmissionConsent(true)
                            showAiConsent = false
                            runAiSummary()
                        }) { Text(stringResource(R.string.detail_ai_consent_confirm)) }
                    }
                }
            }
        }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(
        usePlatformDefaultWidth = false, decorFitsSystemWindows = false
    )) {
        val view = LocalView.current
        val dialogWindow = remember(view) { findDialogWindow(view) }
        // 與全螢幕檢視器同一套 Safe Insets 計算：
        // systemBarsPadding() 依賴 Dialog 子視窗「單次 insets 分發」，
        // One UI 上首幀 nav inset 常為 0 → 卡片底部延伸進導覽列被遮擋；
        // 共用計算式會在旋轉與系統列顯隱時重算，並含資源保底。
        val safeInsets = rememberMediaViewerSafeInsets(dialogWindow, view, controlsVisible = true)
        val noteFocusManager = LocalFocusManager.current
        val noteKeyboard = LocalSoftwareKeyboardController.current
        val noteImeOpen = WindowInsets.ime.getBottom(LocalDensity.current) > 0
        SideEffect {
            applyDialogWindowImmersive(dialogWindow, view)
        }
        Box(Modifier.fillMaxSize().background(Color.Black.copy(
            alpha = (0.6f * (1f - abs(dragState.offset) / dragState.containerHeight)).coerceIn(0f, 0.6f)
        )).padding(
            top = safeInsets.top,
            bottom = safeInsets.bottom + 8.dp,
            start = safeInsets.left,
            end = safeInsets.right
        ).imePadding().padding(horizontal = 12.dp).dismissFocusOnTap(noteFocusManager), contentAlignment = Alignment.Center) {
        BackHandler(enabled = noteImeOpen) {
            noteFocusManager.clearFocus()
            noteKeyboard?.hide()
        }
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.96f)
                .onSizeChanged { dragState.containerHeight = it.height.toFloat().coerceAtLeast(1f) }
                .graphicsLayer { translationY = dragState.offset }
                .nestedScroll(dragState)
                .clip(RoundedCornerShape(16.dp)),
            color = MaterialTheme.colorScheme.surface
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // 固定頂欄：左上 ... 溢位選單 + 分類徽章（左）+ 分享 + X 關閉（最右）
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box {
                        IconButton(
                            onClick = { showOverflow = true },
                            modifier = Modifier.size(40.dp)
                        ) {
                            Icon(
                                Icons.Default.MoreVert,
                                contentDescription = stringResource(R.string.detail_accessibility_more),
                                tint = MaterialTheme.colorScheme.outline,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                        DropdownMenu(
                            expanded = showOverflow,
                            onDismissRequest = { showOverflow = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.detail_action_copy_url_summary)) },
                                leadingIcon = {
                                    Icon(Icons.Default.Share, contentDescription = null)
                                },
                                onClick = {
                                    showOverflow = false
                                    val shareText = formatPostShareText(item)
                                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    clipboard.setPrimaryClip(ClipData.newPlainText("Reater Share", shareText))
                                    Toast.makeText(context, context.getString(R.string.detail_toast_copied), Toast.LENGTH_SHORT).show()
                                }
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.detail_action_change_category)) },
                                leadingIcon = {
                                    Icon(Icons.Default.Edit, contentDescription = null)
                                },
                                onClick = {
                                    showOverflow = false
                                    showCategoryEditor = !showCategoryEditor
                                }
                            )
                            DropdownMenuItem(
                                text = {
                                    Column {
                                        Text(stringResource(R.string.detail_ai_summary_section))
                                        Text(
                                            text = stringResource(R.string.detail_ai_button),
                                            fontSize = 11.sp,
                                            color = MaterialTheme.colorScheme.outline
                                        )
                                    }
                                },
                                leadingIcon = {
                                    Icon(Icons.Default.AutoAwesome, contentDescription = null)
                                },
                                enabled = !isItemAiRunning,
                                onClick = {
                                    showOverflow = false
                                    if (aiConsent) runAiSummary() else showAiConsent = true
                                }
                            )
                        }
                    }
                    Box(modifier = Modifier.weight(1f, fill = false)) {
                        CategoryBadge(
                            category = category,
                            modifier = Modifier.clickable {
                                showCategoryEditor = !showCategoryEditor
                            }.padding(vertical = 12.dp)
                        )
                        if (showCategoryEditor) {
                            // 分類編輯器懸浮在頂欄錨點上，不佔用詳細內容的捲動高度。
                            Popup(
                                onDismissRequest = { showCategoryEditor = false },
                                alignment = Alignment.TopCenter
                            ) {
                                Surface(
                                    modifier = Modifier
                                        .widthIn(min = 280.dp, max = 340.dp)
                                        .padding(top = 48.dp),
                                    shape = RoundedCornerShape(12.dp),
                                    tonalElevation = 8.dp,
                                    shadowElevation = 8.dp
                                ) {
                                    CategoryDropdown(
                                        categories = categories,
                                        selectedCategoryId = item.userEdit?.categoryId,
                                        onSelect = {
                                            viewModel.updateCategory(item.item.id, it)
                                            showCategoryEditor = false
                                            Toast.makeText(
                                                context,
                                                if (it == null) context.getString(R.string.detail_toast_set_uncategorized)
                                                else context.getString(R.string.detail_toast_category_updated),
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        },
                                        onRequestCreate = { prefill ->
                                            detailCreatePrefill = prefill
                                            showDetailCreateDialog = true
                                            showCategoryEditor = false
                                        },
                                        modifier = Modifier.padding(8.dp)
                                    )
                                }
                            }
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (item.item.canonicalUrl.isNotBlank()) {
                            IconButton(onClick = {
                                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW,
                                    Uri.parse(com.reater.app.domain.UrlParser.stripTrackingParams(item.item.canonicalUrl)))) }
                            }, modifier = Modifier.size(40.dp)) {
                                Icon(Icons.AutoMirrored.Filled.OpenInNew, stringResource(R.string.detail_accessibility_open_in_browser), modifier = Modifier.size(20.dp))
                            }
                        }
                        IconButton(
                            onClick = {
                                val shareText = formatPostShareText(item)
                                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                clipboard.setPrimaryClip(ClipData.newPlainText("Reater Share", shareText))
                                Toast.makeText(context, context.getString(R.string.detail_toast_copied), Toast.LENGTH_SHORT).show()
                            },
                            modifier = Modifier.size(40.dp)
                        ) {
                            Icon(
                                Icons.Default.Share,
                                contentDescription = stringResource(R.string.detail_accessibility_copy_share),
                                tint = MaterialTheme.colorScheme.outline,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        IconButton(onClick = onDismiss, modifier = Modifier.size(40.dp)) {
                            Icon(
                                Icons.Default.Close,
                                contentDescription = stringResource(R.string.detail_accessibility_close),
                                tint = MaterialTheme.colorScheme.outline,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                    }
                }
                HorizontalDivider(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.fillMaxWidth()
                )
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(detailScroll)
                        .dismissFocusOnTap(noteFocusManager)
                        .padding(horizontal = 20.dp, vertical = 12.dp)
                ) {
                // 詳細檢視內建新建分類 Dialog（與 PRO Tab / 儲存頁同源：圖示選擇 + 配額提示 + Done 建完即套用）
                if (showDetailCreateDialog) {
                    val customCount = categories.count { !it.isDefault }
                    val quotaText = if (!isPro) {
                        val remaining = com.reater.app.domain.OnDeviceClassifier.FREE_CUSTOM_CATEGORY_LIMIT - customCount
                        if (remaining > 0) context.getString(R.string.detail_free_category_limit_remaining, remaining, customCount, com.reater.app.domain.OnDeviceClassifier.FREE_CUSTOM_CATEGORY_LIMIT)
                        else context.getString(R.string.detail_free_category_limit_full, com.reater.app.domain.OnDeviceClassifier.FREE_CUSTOM_CATEGORY_LIMIT, com.reater.app.domain.OnDeviceClassifier.FREE_CUSTOM_CATEGORY_LIMIT)
                    } else null
                    androidx.compose.runtime.key(detailCreatePrefill) {
                        com.reater.app.ui.components.CategoryCreateDialog(
                            initialName = detailCreatePrefill,
                            quotaText = quotaText,
                            isPro = isPro,
                            onProIconLocked = {
                                Toast.makeText(context, context.getString(R.string.detail_toast_pro_icon), Toast.LENGTH_SHORT).show()
                            },
                            onDismiss = {
                                detailCreatePrefill = ""
                                showDetailCreateDialog = false
                            },
                            onConfirm = { name, avatar ->
                                viewModel.createCategoryAndAssign(item.item.id, name, avatar)
                                detailCreatePrefill = ""
                                showDetailCreateDialog = false
                                showCategoryEditor = false
                                Toast.makeText(context, context.getString(R.string.detail_toast_category_updated), Toast.LENGTH_SHORT).show()
                            }
                        )
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))

                // 拆解螺紋鏈：母文 →(中間分享/回覆層)…→ 主文；留言的留言會展開成 N 個區塊
                val threadChain = remember(item.displayBody, item.item.authorHandle) {
                    parseThreadChain(item.displayBody, item.item.authorHandle)
                }
                val mainBlock = threadChain.last()
                val ancestorBlocks = threadChain.dropLast(1)
                val textAttachment = remember(item.item.rawJsonMin) {
                    TextAttachmentStore.read(item.item.rawJsonMin)
                }

                // 各區塊媒體歸屬（圖3/圖4 修正：母文圖歸母文，子文圖歸子文；舊資料自動歸位到母文）
                val blockMediaLists = remember(item.media, item.item.rawJsonMin, threadChain) {
                    resolveThreadBlockMedia(item, threadChain)
                }
                val mainMediaList = blockMediaLists.lastOrNull().orEmpty()
                // 全螢幕檢視下標基準統一用 viewerSortedMedia（頂層 Dialog 同源），此處扁平去重供判空
                val viewerFlatMedia = remember(blockMediaLists) {
                    com.reater.app.data.remote.MediaDedup.distinctEntities(blockMediaLists.flatten())
                }
                val hasAnyBlockMedia = viewerFlatMedia.isNotEmpty()
                val legacyMoved = remember(item.item.rawJsonMin, threadChain, item.media) {
                    isLegacyMergedMedia(item, threadChain)
                }

                val hasComments = item.comments.isNotEmpty()

                // 舊資料歸位提示（僅留言鏈 + 有媒體 + 無映射時顯示一次）
                if (legacyMoved) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(
                                MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.6f),
                                RoundedCornerShape(8.dp)
                            )
                            .padding(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Info,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onTertiaryContainer,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.detail_notice_comment_chain),
                            fontSize = 11.sp,
                            lineHeight = 16.sp,
                            color = MaterialTheme.colorScheme.onTertiaryContainer
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                }

                // 1. 祖先區塊（母文 + 中間分享/回覆層）：每塊皆向下連線到下一塊
                ancestorBlocks.forEachIndexed { ai, ancestor ->
                    val aMedia = blockMediaLists.getOrNull(ai).orEmpty()
                    Row(modifier = Modifier.fillMaxWidth()) {
                        // 左側軌道：頭像 + 向下垂直螺紋線連到下一區塊
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.width(42.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .background(getAvatarColor(ancestor.author)),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = ancestor.author.take(1).uppercase(),
                                    color = Color.White,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 15.sp
                                )
                            }
                            // 垂直貫穿連接線（祖先塊下方必有下一塊，一律繪製）
                            Box(
                                modifier = Modifier
                                    .width(2.dp)
                                    .height(if (ancestor.body.length > 50) 60.dp else 40.dp)
                                    .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f))
                            )
                        }

                        Spacer(modifier = Modifier.width(10.dp))

                        // 右側內容：帳號 + 內文 + 互動列
                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = "@${ancestor.author}",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 15.sp,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Surface(
                                    shape = RoundedCornerShape(4.dp),
                                    color = MaterialTheme.colorScheme.surfaceVariant
                                ) {
                                    Text(
                                        text = blockLabelText(ancestor.label),
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.height(4.dp))
                            LinkifiedText(
                                text = ancestor.body.ifBlank { stringResource(R.string.detail_empty_body) },
                                fontSize = 14.sp,
                                lineHeight = 20.sp,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.fillMaxWidth()
                            )

                            // 祖先區塊媒體（母文圖歸母文：銀晝戰績/裝備/排行在此顯示，不再掛到子文下）
                            if (aMedia.isNotEmpty()) {
                                Spacer(modifier = Modifier.height(8.dp))
                                DetailMediaPager(aMedia, selectedMediaUrl, { selectedMediaUrl = it }, { dragState.pagerDragging = it }, mergedAudioMetaJsonByUrl) { media ->
                                    val key = com.reater.app.data.remote.MediaDedup.normalizeKey(media.remoteUrl)
                                    viewerIndex = viewerSortedMedia.indexOfFirst {
                                        com.reater.app.data.remote.MediaDedup.normalizeKey(it.remoteUrl) == key
                                    }.takeIf { it >= 0 }
                                }
                                // 音訊（音樂貼文）：Threads 跳動歌詞文字卡
                                Spacer(modifier = Modifier.height(6.dp))
                                BlockAudioLyricsCard(aMedia, mergedAudioMetaJsonByUrl)
                            }

                            // 互動圖示列（Threads 原生四件套，共用模組）
                            Spacer(modifier = Modifier.height(6.dp))
                            ThreadsStatsRow(
                                modifier = Modifier.padding(vertical = 4.dp)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                }

                // 2. 主文 / 分享貼文區塊
                Row(modifier = Modifier.fillMaxWidth()) {
                    // 左側軌道：頭像 + 向下螺紋線（若有留言則延伸連到留言，無留言則到底）
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.width(42.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .background(getAvatarColor(mainBlock.author)),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = mainBlock.author.take(1).uppercase(),
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.sp
                            )
                        }
                        if (hasComments) {
                            Box(
                                modifier = Modifier
                                    .width(2.dp)
                                    .height(if (mainMediaList.isNotEmpty()) 120.dp else 40.dp)
                                    .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f))
                            )
                        }
                    }

                    Spacer(modifier = Modifier.width(10.dp))

                    // 右側內容：帳號 + 認證 + 時間 + 內文 + 媒體 + 數據列
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "@${mainBlock.author}",
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.sp,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            // 單一母文塊（無分享分隔的舊資料）：保留「母文」標籤
                            if (mainBlock.label != null) {
                                Spacer(modifier = Modifier.width(6.dp))
                                Surface(
                                    shape = RoundedCornerShape(4.dp),
                                    color = MaterialTheme.colorScheme.surfaceVariant
                                ) {
                                    Text(
                                        text = blockLabelText(mainBlock.label),
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                                    )
                                }
                            }
                            if (item.item.authorVerified) {
                                Spacer(modifier = Modifier.width(4.dp))
                                Icon(
                                    Icons.Default.Verified,
                                    contentDescription = "Verified",
                                    tint = Color(0xFF1DA1F2),
                                    modifier = Modifier.size(14.dp)
                                )
                            }
                        }
                        Text(
                            text = formatSavedTime(LocalContext.current, item.item.sourceFetchedAt),
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        Spacer(modifier = Modifier.height(4.dp))

                        // 內文渲染
                        val rawBody = mainBlock.body.trim()
                        val isUrlOnly = rawBody.startsWith("http", ignoreCase = true) &&
                            rawBody.lines().size == 1 && rawBody.length < 500 &&
                            (rawBody.contains("threads.com") || rawBody.contains("threads.net"))
                        if (isUrlOnly) {
                            Text(
                                text = stringResource(R.string.detail_empty_body),
                                fontSize = 14.sp,
                                lineHeight = 20.sp,
                                color = MaterialTheme.colorScheme.outline,
                                modifier = Modifier.fillMaxWidth()
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            LinkifiedText(
                                text = rawBody,
                                fontSize = 12.sp,
                                lineHeight = 16.sp,
                                softWrap = true,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                color = MaterialTheme.colorScheme.outline,
                                modifier = Modifier.fillMaxWidth()
                            )
                        } else {
                            LinkifiedText(
                                text = rawBody.ifBlank { stringResource(R.string.detail_empty_body) },
                                fontSize = 14.sp,
                                lineHeight = 21.sp,
                                softWrap = true,
                                color = if (rawBody.isBlank()) MaterialTheme.colorScheme.outline
                                else MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        if (textAttachment.isNotBlank()) {
                            Spacer(modifier = Modifier.height(8.dp))
                            CopyableTextBlock(
                                text = textAttachment,
                                label = stringResource(R.string.detail_label_text_attachment),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }

                        // 貼文媒體預覽（只顯示屬於本區塊的圖；母文圖已在上方母文塊顯示，不再重複）
                        if (mainMediaList.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(8.dp))
                            DetailMediaPager(mainMediaList, selectedMediaUrl, { selectedMediaUrl = it }, { dragState.pagerDragging = it }, mergedAudioMetaJsonByUrl) { media ->
                                val key = com.reater.app.data.remote.MediaDedup.normalizeKey(media.remoteUrl)
                                viewerIndex = viewerSortedMedia.indexOfFirst {
                                    com.reater.app.data.remote.MediaDedup.normalizeKey(it.remoteUrl) == key
                                }.takeIf { it >= 0 }
                            }
                            // 音訊（音樂貼文）：Threads 跳動歌詞文字卡
                            Spacer(modifier = Modifier.height(6.dp))
                            BlockAudioLyricsCard(mainMediaList, mergedAudioMetaJsonByUrl)
                        }

                        if (mainMediaList.isEmpty() && !hasAnyBlockMedia &&
                            item.item.lastFetchStatus == "PARTIAL") {
                            Spacer(modifier = Modifier.height(6.dp))
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(
                                        MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.6f),
                                        RoundedCornerShape(8.dp)
                                    )
                                    .padding(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Info,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onTertiaryContainer,
                                    modifier = Modifier.size(15.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = stringResource(R.string.detail_media_not_downloaded),
                                    fontSize = 11.sp,
                                    lineHeight = 16.sp,
                                    color = MaterialTheme.colorScheme.onTertiaryContainer
                                )
                            }
                        }

                        // 貼文互動數據列（Threads 原生四件套：愛心/留言/轉發/分享，共用模組；0 則只顯示圖示）
                        Spacer(modifier = Modifier.height(6.dp))
                        ThreadsStatsRow(
                            likeCount = item.item.likeCount,
                            replyCount = item.item.replyCount,
                            repostCount = item.item.repostCount,
                            modifier = Modifier.padding(vertical = 4.dp)
                        )
                    }
                }

                // 人工筆記與 AI 輸出使用不同欄位，編輯即交由 ViewModel 持久化。
                Spacer(Modifier.height(14.dp))
                Text(stringResource(R.string.detail_section_note), fontWeight = FontWeight.Bold, fontSize = 14.sp)
                val noteBringIntoView = remember { BringIntoViewRequester() }
                var noteFocused by remember { mutableStateOf(false) }
                // 筆記高度限制為精巧可見高度（上限 160.dp，約 5-6 行），超出版面在框內滑動捲動，不撐爆對話框
                val maxNoteHeight = 160.dp
                val imeBottom = WindowInsets.ime.getBottom(LocalDensity.current)
                LaunchedEffect(imeBottom, noteFocused) {
                    if (noteFocused) noteBringIntoView.bringIntoView()
                }
                OutlinedTextField(
                    value = manualNote,
                    onValueChange = {
                        manualNote = it
                        viewModel.updateManualNote(item.item.id, it)
                    },
                    placeholder = { Text(stringResource(R.string.detail_note_placeholder)) },
                    singleLine = false,
                    minLines = 3,
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Sentences,
                        autoCorrectEnabled = true,
                        keyboardType = KeyboardType.Text,
                        imeAction = ImeAction.Default
                    ),
                    keyboardActions = KeyboardActions(
                        onDone = {
                            // 攔截輸入法完成/送出動作，絕不呼叫 clearFocus()，避免鍵盤縮回；保持純換行行為
                        },
                        onSend = {},
                        onGo = {},
                        onNext = {},
                        onPrevious = {}
                    ),
                    shape = RoundedCornerShape(10.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                        focusedBorderColor = MaterialTheme.colorScheme.primary,
                        unfocusedBorderColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.6f),
                        focusedTextColor = MaterialTheme.colorScheme.onSurface,
                        unfocusedTextColor = MaterialTheme.colorScheme.onSurface
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 88.dp, max = maxNoteHeight)
                        .bringIntoViewRequester(noteBringIntoView)
                        .onFocusChanged { state ->
                            noteFocused = state.isFocused
                            if (state.isFocused) coroutineScope.launch { noteBringIntoView.bringIntoView() }
                            else viewModel.updateManualNote(item.item.id, manualNote)
                        }
                )

                // AI 摘要
                if (currentSummary.isNotBlank()) {
                    Spacer(modifier = Modifier.height(14.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(8.dp))
                            .padding(10.dp)
                    ) {
                        Column {
                            Text(
                                text = "AI 摘要",
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = currentSummary,
                                fontSize = 13.sp,
                                lineHeight = 19.sp,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                    }
                }

                // 3. 精華留言區塊（以圖3 串文風格：左側頭像軌＋垂直連接線，右側帳號＋內容＋媒體＋讚數列）
                if (item.comments.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(16.dp))
                    Text(
                        text = stringResource(R.string.detail_section_comments, item.comments.size),
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(modifier = Modifier.height(10.dp))

                    item.comments.forEachIndexed { index, c ->
                        val isLastComment = (index == item.comments.size - 1)
                        // 留言媒體顯示前先正規化去重，避免同圖多變體存成雙份
                        val commentMedia = remember(c.mediaJson) {
                            com.reater.app.data.remote.MediaDedup.distinctFetched(
                                FetchedMediaJson.decode(c.mediaJson)
                            )
                        }
                        // 已存舊資料可能混入顯示名/時間/數字列（DOM 未清洗版），顯示時再洗一次免重抓
                        val commentParts = remember(c.text) {
                            c.text.split(TextAttachmentStore.INLINE_MARKER, limit = 2)
                        }
                        val ownCommentText = remember(c.text, c.author) {
                            val body = commentParts.firstOrNull().orEmpty()
                            runCatching {
                                if (commentParts.size > 1) body else
                                    com.reater.app.data.remote.threads.ThreadsWebResolver
                                        .sanitizeDomCommentText(body, c.author).text.ifBlank { body }
                            }.getOrDefault(body)
                        }
                        val sharedCommentText = commentParts.getOrNull(1).orEmpty()

                        Row(modifier = Modifier.fillMaxWidth()) {
                            // 左側頭像 + 連接線
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.width(42.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(34.dp)
                                        .clip(CircleShape)
                                        .background(getAvatarColor(c.author)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = c.author.take(1).uppercase(),
                                        color = Color.White,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 14.sp
                                    )
                                    val avatarSource = c.authorProfileLocalPath
                                        .takeIf { it.isNotBlank() && java.io.File(it).isFile }
                                        ?.let { java.io.File(it) } ?: c.authorProfileUrl.takeIf { it.isNotBlank() }
                                    if (avatarSource != null) AsyncImage(
                                        model = avatarSource,
                                        contentDescription = "@${c.author} 頭像",
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                }
                                if (!isLastComment) {
                                    Box(
                                        modifier = Modifier
                                            .width(2.dp)
                                            .weight(1f, fill = false)
                                            .height(if (commentMedia.isNotEmpty()) 140.dp else 46.dp)
                                            .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f))
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.width(10.dp))

                            // 右側內容
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(bottom = if (isLastComment) 8.dp else 14.dp)
                            ) {
                                Text(
                                    text = "@${c.author}",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 14.sp,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                if (ownCommentText.isNotBlank()) {
                                    LinkifiedText(
                                        text = ownCommentText,
                                        fontSize = 13.sp,
                                        lineHeight = 19.sp,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                                if (sharedCommentText.isNotBlank()) {
                                    if (ownCommentText.isNotBlank()) Spacer(modifier = Modifier.height(6.dp))
                                    CopyableTextBlock(
                                        text = sharedCommentText,
                                        label = stringResource(R.string.detail_label_text_attachment),
                                        fontSize = 13.sp,
                                        lineHeight = 19.sp,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }

                                // 留言媒體
                                if (commentMedia.isNotEmpty()) {
                                    Spacer(modifier = Modifier.height(6.dp))
                                    val entries = remember(commentMedia) {
                                        commentMedia.mapIndexed { position, media ->
                                            com.reater.app.data.local.entity.MediaEntity(
                                                itemId = item.item.id, kind = media.kind,
                                                remoteUrl = media.remoteUrl, localPath = media.localPath,
                                                position = position
                                            )
                                        }
                                    }
                                    DetailMediaPager(entries, selectedMediaUrl, { selectedMediaUrl = it },
                                        { dragState.pagerDragging = it }, mergedAudioMetaJsonByUrl) { selected ->
                                        commentViewerMedia = commentMedia.map {
                                            ViewerMedia(it.kind, it.remoteUrl, it.localPath)
                                        }
                                        commentViewerIndex = entries.indexOf(selected).coerceAtLeast(0)
                                    }
                                    Spacer(modifier = Modifier.height(4.dp))
                                    BlockAudioLyricsCard(entries, mergedAudioMetaJsonByUrl)
                                }

                                // 留言互動數值列（Threads 原生四件套，共用模組；小一號圖示）
                                Spacer(modifier = Modifier.height(4.dp))
                                ThreadsStatsRow(
                                    likeCount = c.likeCount,
                                    iconSize = 15.dp,
                                    modifier = Modifier.padding(vertical = 2.dp)
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(20.dp))

                // 底部操作列：方形按鈕、左右均分不再擠壓換行
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(
                        onClick = onMoveToTrash,
                        modifier = Modifier.weight(1f).height(46.dp),
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)
                    ) {
                        Icon(Icons.Default.DeleteOutline, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(stringResource(R.string.detail_action_move_to_trash), fontSize = 13.sp, maxLines = 1, softWrap = false)
                    }

                    Button(
                        onClick = {
                            if (aiConsent) runAiSummary() else showAiConsent = true
                        },
                        enabled = !isSummarizing && !isItemAiRunning,
                        modifier = Modifier.weight(1f).height(46.dp),
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp)
                    ) {
                        if (isSummarizing || isItemAiRunning) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(stringResource(R.string.detail_button_processing), fontSize = 13.sp, maxLines = 1, softWrap = false)
                        } else {
                            Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("AI 摘要", fontSize = 13.sp, maxLines = 1, softWrap = false)
                        }
                    }
                }
                }
            }
        }
    }
    }

    if (viewerIndex != null) {
        MediaViewerDialog(
            media = viewerSortedMedia.map { ViewerMedia(kind = it.kind, remoteUrl = it.remoteUrl, localPath = it.localPath) },
            startIndex = (viewerIndex ?: 0).coerceIn(0, maxOf(0, viewerSortedMedia.size - 1)),
            onPageChanged = { index -> selectedMediaUrl = viewerSortedMedia[index].remoteUrl },
            audioMetaJsonByUrl = mergedAudioMetaJsonByUrl,
            refreshAudioSources = refreshAudioSourcesForExport,
            onDismiss = { viewerIndex = null }
        )
    }

    if (commentViewerMedia != null) {
        MediaViewerDialog(
            media = commentViewerMedia ?: emptyList(),
            startIndex = commentViewerIndex,
            onPageChanged = { page -> commentViewerMedia?.getOrNull(page)?.let { selectedMediaUrl = it.remoteUrl } },
            audioMetaJsonByUrl = mergedAudioMetaJsonByUrl,
            refreshAudioSources = refreshAudioSourcesForExport,
            onDismiss = { commentViewerMedia = null }
        )
    }

}

/**
 * 音訊（音樂貼文）動態歌詞卡：
 * - 播放中（卡拉OK 模式）：依 PlaybackStateBus 的播放進度，當前行淡入高亮、
 *   離開淡出，並自動捲動置中；播放時自動展開，隱藏展開／收合鈕。
 * - 未播放（靜態模式）：[mm:ss] 逐行時間軸文字，超過 8 行預設收合可展開捲動。
 * 媒體內無 AUDIO 或無歌詞時不顯示。
 */
@Composable
private fun BlockAudioLyricsCard(
    media: List<com.reater.app.data.local.entity.MediaEntity>,
    audioMetaJsonByUrl: Map<String, String>
) {
    val audio = remember(media) { media.firstOrNull { it.kind.equals("AUDIO", true) } }
    val metaJson = audio?.let { com.reater.app.domain.AudioMetaStore.pickJson(audioMetaJsonByUrl, it.remoteUrl) }.orEmpty()
    val meta = remember(metaJson) { com.reater.app.domain.AudioMetaStore.decode(metaJson) }
    if (meta == null || meta.lyrics.isEmpty()) return

    // 播放進度同步：PlaybackStateBus（InlineVideoPlayer／FullscreenVideoViewer 每 300~400ms 回報）
    val playbackStates by com.reater.app.ui.player.PlaybackStateBus.states.collectAsState()
    val playbackKey = remember(audio) {
        com.reater.app.data.remote.MediaDedup.normalizeKey(audio?.remoteUrl.orEmpty())
    }
    val snapshot = playbackStates[playbackKey]
    // 歌詞帶逐行時間軸才啟用卡拉OK（無時間資訊只能靜態顯示）
    val hasTimeline = remember(meta) { meta.lyrics.any { it.endMs > it.startMs || it.startMs > 0L } }
    val karaoke = snapshot != null && snapshot.positionMs > 0L && hasTimeline
    val positionMs = snapshot?.positionMs ?: 0L
    // 當前行：最後一個 startMs <= 播放位置的行（歌詞依時間排序；第一行開始前高亮第 0 行）
    val activeIndex = if (karaoke) {
        meta.lyrics.indexOfLast { it.startMs <= positionMs }.takeIf { it >= 0 } ?: 0
    } else {
        -1
    }

    var expanded by remember(metaJson) { mutableStateOf(meta.lyrics.size <= 8) }
    // 播放時自動展開成卡拉OK 模式，結束後維持展開由使用者自行收合
    LaunchedEffect(karaoke) { if (karaoke) expanded = true }

    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = !karaoke && meta.lyrics.size > 8) { expanded = !expanded }
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_music_note),
                    contentDescription = stringResource(R.string.detail_accessibility_lyrics),
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(14.dp)
                )
                Spacer(modifier = Modifier.width(5.dp))
                Text(
                    text = meta.title.ifBlank { stringResource(R.string.detail_lyrics_title) } +
                        meta.artist.takeIf { it.isNotBlank() }?.let { " — $it" }.orEmpty(),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (!karaoke && meta.lyrics.size > 8) {
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (expanded) stringResource(R.string.detail_button_collapse) else stringResource(R.string.detail_button_expand),
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
            Spacer(modifier = Modifier.height(6.dp))
            if (karaoke) {
                KaraokeLyricsList(meta, activeIndex)
            } else if (expanded) {
                Column(
                    modifier = Modifier
                        .heightIn(max = 240.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    for (line in meta.lyrics) {
                        val sec = (line.startMs.coerceAtLeast(0)) / 1000
                        Text(
                            text = "[${sec / 60}:${(sec % 60).toString().padStart(2, '0')}] ${line.text}",
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            } else {
                Text(
                    text = meta.lyrics.take(6).joinToString("\n") { it.text },
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 6,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

/**
 * 卡拉OK 歌詞列表：當前行淡入高亮、離開淡出（已過行最暗、未來行半透明），
 * 行變化時自動捲動讓當前行置中（貼近中央則不打擾，避免抖動）。
 */
@Composable
private fun KaraokeLyricsList(
    meta: com.reater.app.domain.AudioMetaStore.AudioMeta,
    activeIndex: Int
) {
    val listState = rememberLazyListState()
    LaunchedEffect(activeIndex) {
        if (activeIndex < 0) return@LaunchedEffect
        runCatching {
            val info = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == activeIndex }
            if (info == null) {
                // 畫面外：先捲到該行（下一輪行變化再置中）
                listState.animateScrollToItem(activeIndex)
            } else {
                val viewport = listState.layoutInfo.viewportEndOffset - listState.layoutInfo.viewportStartOffset
                if (viewport <= 0) return@runCatching
                val distance = (info.offset + info.size / 2) - viewport / 2
                if (abs(distance) <= viewport / 5) return@runCatching
                listState.animateScrollBy(distance.toFloat(), tween(360))
            }
        }
    }
    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxWidth()
            .height(220.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        itemsIndexed(meta.lyrics) { index, line ->
            val targetAlpha = when {
                index == activeIndex -> 1f
                index < activeIndex -> 0.32f
                else -> 0.55f
            }
            // 淡入淡出：進入當前行快速亮起（260ms）、離開慢慢退暗（520ms）
            val alpha by animateFloatAsState(
                targetValue = targetAlpha,
                animationSpec = tween(durationMillis = if (index == activeIndex) 260 else 520),
                label = "lyricsAlpha$index"
            )
            val targetColor = if (index == activeIndex) MaterialTheme.colorScheme.onSurface
            else MaterialTheme.colorScheme.onSurfaceVariant
            val color by animateColorAsState(
                targetValue = targetColor,
                animationSpec = tween(durationMillis = 400),
                label = "lyricsColor$index"
            )
            Text(
                text = line.text,
                fontSize = 13.sp,
                lineHeight = 18.sp,
                fontWeight = if (index == activeIndex) FontWeight.SemiBold else FontWeight.Normal,
                color = color,
                modifier = Modifier
                    .fillMaxWidth()
                    .graphicsLayer { this.alpha = alpha }
            )
        }
    }
}
