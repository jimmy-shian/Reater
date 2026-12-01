package com.reater.app.ui.settings

import android.Manifest
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsIgnoringVisibility
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.reater.app.R
import com.reater.app.notify.NotifyCenter
import com.reater.app.ui.components.DialogHeader
import com.reater.app.ui.components.DismissFocusOnScroll
import com.reater.app.ui.components.dismissFocusOnTap
import com.reater.app.ui.main.MainViewModel
import com.reater.app.ui.player.applyDialogWindowImmersive
import com.reater.app.ui.player.findDialogWindow
import com.reater.app.ui.player.getSystemNavigationBarHeightPx
import com.reater.app.ui.player.getSystemStatusBarHeightPx
import com.reater.app.ui.player.rememberMediaViewerSafeInsets
import com.reater.app.ui.settings.sections.SettingsAiServiceSection
import com.reater.app.ui.settings.sections.SettingsAppearanceSection
import com.reater.app.ui.settings.sections.SettingsAvatarSection
import com.reater.app.ui.settings.sections.SettingsBackupSection
import com.reater.app.ui.settings.sections.SettingsNotificationsSection
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsDialog(
    viewModel: MainViewModel,
    onDismiss: () -> Unit,
    onExportJson: () -> Unit,
    onImportJson: () -> Unit,
    onOpenIconGallery: () -> Unit = {},
    onOpenUnlock: () -> Unit = {}
) {
    val context = LocalContext.current
    val outerDensity = LocalDensity.current
    // 注意：不可使用 WindowInsets.safeDrawing.getBottom，因為 safeDrawing 包含 IME 高度，
    // 會在鍵盤彈起時與 imePadding 重複扣除兩次 IME 高度，導致對話框被壓扁成細條。
    val outerStatusTop = with(outerDensity) {
        maxOf(
            WindowInsets.statusBars.getTop(outerDensity),
            WindowInsets.statusBarsIgnoringVisibility.getTop(outerDensity),
            getSystemStatusBarHeightPx(context)
        ).toDp()
    }
    val outerNavBottom = with(outerDensity) {
        maxOf(
            WindowInsets.navigationBars.getBottom(outerDensity),
            WindowInsets.navigationBarsIgnoringVisibility.getBottom(outerDensity),
            getSystemNavigationBarHeightPx(context)
        ).toDp()
    }
    val isPro by viewModel.isProUnlocked.collectAsState()
    val customAvatarId by viewModel.customAvatarId.collectAsState()
    val customAvatarUri by viewModel.customAvatarUri.collectAsState()
    val currentBaseUrl by viewModel.customBaseUrl.collectAsState()
    val currentModel by viewModel.selectedModel.collectAsState()
    val aiConsent by viewModel.aiTransmissionConsent.collectAsState()
    val aiAnalyzeOnSave by viewModel.aiAnalyzeOnSave.collectAsState()
    val themeMode by viewModel.themeMode.collectAsState()
    val fontScale by viewModel.fontScale.collectAsState()
    val nudgeEnabled by viewModel.unreadNudgeEnabled.collectAsState()
    val nudgeDelay by viewModel.unreadNudgeDelayMin.collectAsState()
    val digestEnabled by viewModel.reviewDigestEnabled.collectAsState()
    val digestHour by viewModel.reviewDigestHour.collectAsState()

    var apiKeyInput by remember { mutableStateOf("") }
    var isApiKeyUserEdited by remember { mutableStateOf(false) }
    var showApiKey by remember { mutableStateOf(false) }
    var baseUrlInput by remember { mutableStateOf(currentBaseUrl) }
    var modelInput by remember { mutableStateOf(currentModel) }
    var isBaseUrlUserEdited by remember { mutableStateOf(false) }
    var isModelUserEdited by remember { mutableStateOf(false) }
    var previewScale by remember(fontScale) { mutableStateOf(fontScale) }
    var hasSavedApiKey by remember { mutableStateOf(false) }
    var aiExpanded by rememberSaveable { mutableStateOf(false) }
    var showModelDropdown by remember { mutableStateOf(false) }
    var availableModels by remember { mutableStateOf<List<String>>(emptyList()) }
    var modelFetchError by remember { mutableStateOf<String?>(null) }
    // AI 輸入框矩形與卡片位置（用於點選外部強制收合焦點與展開時自動向下捲動）
    var surfaceRootOffset by remember { mutableStateOf(Offset.Zero) }
    var surfaceCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var apiKeyFieldBounds by remember { mutableStateOf<Rect?>(null) }
    var baseUrlFieldBounds by remember { mutableStateOf<Rect?>(null) }
    var modelFieldBounds by remember { mutableStateOf<Rect?>(null) }
    var apiKeyFieldCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var baseUrlFieldCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var modelFieldCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var aiCardRootY by remember { mutableStateOf(0) }
    // Model ID 欄位聚焦狀態與位置（用於鍵盤彈起時自動捲動到可視區頂部，保留下拉選單顯示空間）
    var modelFieldFocused by remember { mutableStateOf(false) }
    var modelFieldRootY by remember { mutableStateOf(0) }
    var scrollContainerRootY by remember { mutableStateOf(0) }

    LaunchedEffect(currentBaseUrl) {
        if (!isBaseUrlUserEdited && currentBaseUrl.isNotBlank()) {
            baseUrlInput = currentBaseUrl
        }
    }

    LaunchedEffect(currentModel) {
        if (!isModelUserEdited && currentModel.isNotBlank()) {
            modelInput = currentModel
        }
    }

    LaunchedEffect(Unit) {
        val savedKey = viewModel.getSavedApiKey().orEmpty()
        if (savedKey.isNotBlank() && !isApiKeyUserEdited) {
            apiKeyInput = savedKey
            hasSavedApiKey = true
        } else {
            hasSavedApiKey = savedKey.isNotBlank()
        }
    }

    LaunchedEffect(baseUrlInput, apiKeyInput, hasSavedApiKey) {
        availableModels = emptyList()
        showModelDropdown = false
        modelFetchError = null
        if (baseUrlInput.isBlank()) return@LaunchedEffect
        delay(600)
        val key = apiKeyInput.ifBlank { viewModel.getSavedApiKey().orEmpty() }
        viewModel.fetchAvailableModels(key, baseUrlInput)
            .onSuccess { models -> availableModels = models }
            .onFailure { modelFetchError = it.message }
    }

    fun dismissWithApply() {
        if (previewScale != fontScale) viewModel.setFontScale(previewScale)
        val apiKeyToSave = if (isApiKeyUserEdited) apiKeyInput else ""
        if ((isApiKeyUserEdited && apiKeyInput.isNotBlank()) ||
            (isBaseUrlUserEdited && baseUrlInput.isNotBlank() && baseUrlInput != currentBaseUrl) ||
            (isModelUserEdited && modelInput.isNotBlank() && modelInput != currentModel)
        ) {
            viewModel.saveAiConfig(apiKeyToSave, baseUrlInput, modelInput)
        }
        onDismiss()
    }

    var permNonce by remember { mutableStateOf(0) }
    val notifGranted = remember(permNonce) {
        NotifyCenter.canNotify(context)
    }
    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { permNonce++ }

    // 外層捲動狀態提升：垂直滑動即收鍵盤（輸入框內水平拖曳游標不受影響）
    val settingsScrollState = rememberScrollState()

    // 自動儲存 AI 設定變更，免按儲存按鈕（僅在使用者手動修改時儲存，避免覆蓋本地已記憶的值）
    LaunchedEffect(baseUrlInput, modelInput) {
        if ((isBaseUrlUserEdited && baseUrlInput != currentBaseUrl && baseUrlInput.isNotBlank()) ||
            (isModelUserEdited && modelInput != currentModel && modelInput.isNotBlank())
        ) {
            val apiKeyToSave = if (isApiKeyUserEdited) apiKeyInput else ""
            viewModel.saveAiConfig(apiKeyToSave, baseUrlInput, modelInput)
        }
    }
    LaunchedEffect(apiKeyInput, isApiKeyUserEdited) {
        if (isApiKeyUserEdited && apiKeyInput.isNotBlank()) {
            delay(500)
            viewModel.saveAiConfig(apiKeyInput, baseUrlInput, modelInput)
            hasSavedApiKey = true
        }
    }

    Dialog(
        onDismissRequest = { dismissWithApply() },
        properties = DialogProperties(
            dismissOnBackPress = false,
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        // 必須在 Dialog 內部取得專屬於 Dialog 視窗的 FocusManager、KeyboardController 與 View，
        // 否則外層 LocalFocusManager 只會作用於 MainActivity 視窗，無法清除 Dialog 內輸入框的焦點。
        val focusManager = LocalFocusManager.current
        val keyboard = LocalSoftwareKeyboardController.current
        val view = LocalView.current
        val dialogWindow = remember(view) { findDialogWindow(view) }
        val safeInsets = rememberMediaViewerSafeInsets(dialogWindow, view, controlsVisible = true)
        SideEffect {
            applyDialogWindowImmersive(dialogWindow, view)
        }
        DismissFocusOnScroll(settingsScrollState, focusManager)

        val imeVisible = WindowInsets.isImeVisible
        BackHandler {
            if (imeVisible) {
                focusManager.clearFocus(force = true)
                keyboard?.hide()
            } else dismissWithApply()
        }

        val density = LocalDensity.current
        // 展開「AI 服務 (BYOK)」時自動平滑向下捲動，確保展開的輸入欄位直接進入視野
        LaunchedEffect(aiExpanded) {
            if (aiExpanded) {
                delay(280) // 等待 AnimatedVisibility 展開動畫與排版更新 maxValue
                val cardContentOffset = aiCardRootY - scrollContainerRootY + settingsScrollState.value
                val topGapPx = with(density) { 12.dp.roundToPx() }
                val target = (cardContentOffset - topGapPx).coerceIn(0, settingsScrollState.maxValue)
                if (target > settingsScrollState.value) {
                    settingsScrollState.animateScrollTo(target)
                }
            }
        }

        // Model ID 欄位聚焦且鍵盤彈起時，自動把該輸入框捲動到可視區頂部，
        // 讓下拉選單在輸入框與鍵盤之間保有足夠的顯示高度（不被壓縮成一兩項）
        LaunchedEffect(modelFieldFocused, imeVisible) {
            if (modelFieldFocused) {
                delay(80) // 等待 imePadding 位移排版完成後再測量
                val fieldContentOffset = modelFieldRootY - scrollContainerRootY + settingsScrollState.value
                val topGapPx = with(density) { 24.dp.roundToPx() }
                val target = (fieldContentOffset - topGapPx).coerceIn(0, settingsScrollState.maxValue)
                settingsScrollState.animateScrollTo(target)
            }
        }

        val imeBottomDp = with(density) { WindowInsets.ime.getBottom(density).toDp() }
        val navBottomDp = maxOf(
            outerNavBottom,
            with(density) {
                maxOf(
                    WindowInsets.navigationBars.getBottom(density),
                    WindowInsets.navigationBarsIgnoringVisibility.getBottom(density),
                    getSystemNavigationBarHeightPx(context)
                ).toDp()
            },
            24.dp
        )
        val topSafePadding = maxOf(safeInsets.top, outerStatusTop, 24.dp) + 14.dp
        // 底部安全邊距：僅取 max(導覽列高度, 鍵盤高度) 單次扣除，避免 safeInsets.bottom (含 safeDrawing=IME) + imePadding() 雙重扣除鍵盤高度
        val bottomSafePadding = maxOf(navBottomDp, imeBottomDp) + 16.dp

        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(
                    start = maxOf(safeInsets.left, 0.dp) + 12.dp,
                    end = maxOf(safeInsets.right, 0.dp) + 12.dp,
                    top = topSafePadding,
                    bottom = bottomSafePadding
                ),
            contentAlignment = Alignment.Center
        ) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(0.95f)
                    .clip(RoundedCornerShape(16.dp))
                    .onGloballyPositioned {
                        surfaceCoords = it
                        surfaceRootOffset = it.positionInRoot()
                    }
                    .pointerInput(Unit) {
                        fun isInsideAiFields(localPos: Offset): Boolean {
                            if (!aiExpanded) return false
                            val sCoords = surfaceCoords?.takeIf { it.isAttached }
                            val rootPos = sCoords?.localToRoot(localPos) ?: (surfaceRootOffset + localPos)
                            val rects = listOfNotNull(
                                apiKeyFieldCoords?.takeIf { it.isAttached }?.boundsInRoot() ?: apiKeyFieldBounds,
                                baseUrlFieldCoords?.takeIf { it.isAttached }?.boundsInRoot() ?: baseUrlFieldBounds,
                                modelFieldCoords?.takeIf { it.isAttached }?.boundsInRoot() ?: modelFieldBounds
                            )
                            return rects.any { it.contains(rootPos) }
                        }
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                            val downPos = down.position
                            val insideOnDown = isInsideAiFields(downPos)
                            val touchSlop = viewConfiguration.touchSlop
                            var movedTooFar = false
                            var upPos = downPos
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                val change = event.changes.firstOrNull { it.id == down.id }
                                if (change == null || !change.pressed) {
                                    if (change != null) upPos = change.position
                                    break
                                }
                                if ((change.position - downPos).getDistance() > touchSlop) {
                                    movedTooFar = true
                                }
                            }
                            if (!movedTooFar && !insideOnDown && !isInsideAiFields(upPos)) {
                                focusManager.clearFocus(force = true)
                                keyboard?.hide()
                                showModelDropdown = false
                            }
                        }
                    },
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .dismissFocusOnTap(focusManager)
                ) {
                    // 固定頂欄
                    DialogHeader(
                        title = stringResource(R.string.settings_title),
                        onClose = { dismissWithApply() },
                        modifier = Modifier.padding(start = 20.dp, end = 12.dp, top = 12.dp, bottom = 8.dp)
                    )
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .verticalScroll(settingsScrollState)
                            .onGloballyPositioned { scrollContainerRootY = it.positionInRoot().y.roundToInt() }
                            .dismissFocusOnTap(focusManager)
                            .padding(horizontal = 20.dp, vertical = 12.dp)
                    ) {
                        SettingsAppearanceSection(
                            themeMode = themeMode,
                            onSelectThemeMode = viewModel::setThemeMode,
                            previewScale = previewScale,
                            onPreviewScaleChange = { previewScale = it }
                        )

                        Spacer(modifier = Modifier.height(20.dp))

                        SettingsAvatarSection(
                            isPro = isPro,
                            customAvatarId = customAvatarId,
                            customAvatarUri = customAvatarUri,
                            onOpenIconGallery = onOpenIconGallery,
                            onResetCustomAvatar = { viewModel.setCustomAvatarUri(null) },
                            onOpenUnlock = onOpenUnlock
                        )

                        Spacer(modifier = Modifier.height(16.dp))

                        SettingsNotificationsSection(
                            notifGranted = notifGranted,
                            onRequestNotificationPermission = {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                    permLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                }
                            },
                            nudgeEnabled = nudgeEnabled,
                            onNudgeEnabledChange = { viewModel.setUnreadNudgeEnabled(context, it) },
                            nudgeDelay = nudgeDelay,
                            onNudgeDelayChange = viewModel::setUnreadNudgeDelayMin,
                            digestEnabled = digestEnabled,
                            onDigestEnabledChange = { viewModel.setReviewDigestEnabled(context, it) },
                            digestHour = digestHour,
                            onDigestHourChange = { viewModel.setReviewDigestHour(context, it) }
                        )

                        Spacer(modifier = Modifier.height(16.dp))

                        SettingsAiServiceSection(
                            aiExpanded = aiExpanded,
                            imeVisible = imeVisible,
                            onHeaderClick = {
                                if (imeVisible) {
                                    focusManager.clearFocus()
                                    keyboard?.hide()
                                } else {
                                    aiExpanded = !aiExpanded
                                }
                            },
                            apiKeyInput = apiKeyInput,
                            onApiKeyChange = {
                                apiKeyInput = it
                                isApiKeyUserEdited = true
                            },
                            hasSavedApiKey = hasSavedApiKey,
                            showApiKey = showApiKey,
                            onToggleShowApiKey = { showApiKey = !showApiKey },
                            baseUrlInput = baseUrlInput,
                            onBaseUrlChange = {
                                baseUrlInput = it
                                isBaseUrlUserEdited = true
                            },
                            modelInput = modelInput,
                            onModelInputChange = {
                                modelInput = it
                                isModelUserEdited = true
                                showModelDropdown = true
                            },
                            currentModel = currentModel,
                            availableModels = availableModels,
                            showModelDropdown = showModelDropdown,
                            onShowModelDropdownChange = { showModelDropdown = it },
                            onSelectModel = { modelId ->
                                modelInput = modelId
                                isModelUserEdited = true
                                showModelDropdown = false
                            },
                            aiConsent = aiConsent,
                            onAiConsentChange = viewModel::setAiTransmissionConsent,
                            aiAnalyzeOnSave = aiAnalyzeOnSave,
                            onAiAnalyzeOnSaveChange = viewModel::setAiAnalyzeOnSave,
                            onKeyboardDone = {
                                focusManager.clearFocus()
                                keyboard?.hide()
                            },
                            onCardPositioned = { aiCardRootY = it },
                            onApiKeyFieldPositioned = {
                                apiKeyFieldCoords = it
                                apiKeyFieldBounds = it.boundsInRoot()
                            },
                            onBaseUrlFieldPositioned = {
                                baseUrlFieldCoords = it
                                baseUrlFieldBounds = it.boundsInRoot()
                            },
                            onModelFieldPositioned = {
                                modelFieldCoords = it
                                modelFieldBounds = it.boundsInRoot()
                            },
                            onModelBoxRootY = { modelFieldRootY = it },
                            onModelFieldFocusChanged = { focused ->
                                modelFieldFocused = focused
                                if (focused) showModelDropdown = true
                            }
                        )

                        Spacer(modifier = Modifier.height(16.dp))

                        SettingsBackupSection(
                            onExportJson = onExportJson,
                            onImportJson = onImportJson
                        )

                        Spacer(modifier = Modifier.height(32.dp))
                    }
                }
            }
        }
    }
}
