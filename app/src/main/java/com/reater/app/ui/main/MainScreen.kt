package com.reater.app.ui.main

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRowDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.app.ActivityCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.reater.app.R
import com.reater.app.data.backup.BackupProgress
import com.reater.app.data.local.entity.ItemDetail
import com.reater.app.domain.OnDeviceClassifier
import com.reater.app.notify.NotifyCenter
import com.reater.app.ui.MainActivity
import com.reater.app.ui.analytics.AnalyticsScreen
import com.reater.app.ui.components.CategoryCreateDialog
import com.reater.app.ui.components.CategoryEditDialog
import com.reater.app.ui.components.DialogHeader
import com.reater.app.ui.components.IconGalleryDialog
import com.reater.app.ui.components.PasscodeUnlockDialog
import com.reater.app.ui.components.UserAvatarView
import com.reater.app.ui.components.dismissFocusOnTap
import com.reater.app.ui.detail.DetailDialog
import com.reater.app.ui.feed.formatPostShareText
import com.reater.app.ui.player.VideoPlaybackManager
import com.reater.app.ui.settings.SettingsDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(
    viewModel: MainViewModel = hiltViewModel()
) {
    val posts by viewModel.posts.collectAsState()
    val allPosts by viewModel.allPosts.collectAsState()
    val unreadPosts by viewModel.unreadPosts.collectAsState()
    val favoritePosts by viewModel.favoritePosts.collectAsState()
    val trashPosts by viewModel.trashPosts.collectAsState()
    val searchQuery by viewModel.searchQuery.collectAsState()
    val currentTab by viewModel.tabIndex.collectAsState()
    val isPro by viewModel.isProUnlocked.collectAsState()
    val contentKeywordsRuleEnabled by viewModel.smartRuleContentKeywordsEnabled.collectAsState()
    val authorRuleEnabled by viewModel.smartRuleAuthorEnabled.collectAsState()
    val customKeywordRules by viewModel.smartRuleCustomKeywords.collectAsState()
    val collections by viewModel.smartCollections.collectAsState()
    val categories by viewModel.categories.collectAsState()
    val proCategoryFilter by viewModel.proCategoryFilter.collectAsState()
    val proFilteredPosts = remember(posts, proCategoryFilter, searchQuery, allPosts) {
        val base = if (searchQuery.isNotBlank()) posts else allPosts
        when (proCategoryFilter) {
            null -> base
            -1L -> base.filter { it.userEdit?.categoryId == null }
            else -> base.filter { it.userEdit?.categoryId == proCategoryFilter }
        }
    }
    // 收藏、未讀、全部：三者的平台篩選與分類篩選各自獨立，數量與選取狀態互不混雜
    var allPlatformFilter by rememberSaveable { mutableStateOf("ALL") }
    var unreadPlatformFilter by rememberSaveable { mutableStateOf("ALL") }
    var favoritePlatformFilter by rememberSaveable { mutableStateOf("ALL") }

    var allCategoryFilter by rememberSaveable { mutableStateOf<Long?>(null) }
    var unreadCategoryFilter by rememberSaveable { mutableStateOf<Long?>(null) }
    var favoriteCategoryFilter by rememberSaveable { mutableStateOf<Long?>(null) }

    // 當從外部（如 PRO 分類點擊 openCategory）切換過來時，同步至「全部」分類篩選
    LaunchedEffect(proCategoryFilter) {
        if (proCategoryFilter != null) {
            allCategoryFilter = proCategoryFilter
        }
    }

    // 分類被刪除時，自動清除各分頁無效的篩選
    LaunchedEffect(categories) {
        val validIds = categories.map { it.id }.toSet()
        if (allCategoryFilter != null && allCategoryFilter != -1L && allCategoryFilter !in validIds) allCategoryFilter = null
        if (unreadCategoryFilter != null && unreadCategoryFilter != -1L && unreadCategoryFilter !in validIds) unreadCategoryFilter = null
        if (favoriteCategoryFilter != null && favoriteCategoryFilter != -1L && favoriteCategoryFilter !in validIds) favoriteCategoryFilter = null
    }

    // 與畫面各分頁獨立篩選一致的雙重篩選（平台 + 分類），供上方分享鍵複製當前畫面上看到的清單
    fun applyTabFilters(base: List<ItemDetail>, platform: String, categoryId: Long?): List<ItemDetail> {
        return base.filter { detail ->
            platform == "ALL" || detail.item.platform == platform
        }.filter { detail ->
            when (categoryId) {
                null -> true
                -1L -> detail.userEdit?.categoryId == null
                else -> detail.userEdit?.categoryId == categoryId
            }
        }
    }

    val context = LocalContext.current
    val focusManager = LocalFocusManager.current

    // 通知開關與系統權限確認：App 內預設開啟；若 App 內開啟但系統未授權，每次打開 App 主動詢問；若 App 內關閉則不詢問。
    val reviewDigestEnabled by viewModel.reviewDigestEnabled.collectAsState()
    val unreadNudgeEnabled by viewModel.unreadNudgeEnabled.collectAsState()
    val appNotifyWanted = reviewDigestEnabled || unreadNudgeEnabled

    var showNotifPermissionDialog by rememberSaveable { mutableStateOf(false) }
    var hasPromptedNotifThisSession by rememberSaveable { mutableStateOf(false) }

    val notifPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (!isGranted) {
            val canNotifyNow = NotifyCenter.canNotify(context)
            if (!canNotifyNow) {
                showNotifPermissionDialog = true
            }
        }
    }

    val checkAndPromptNotificationPermission = remember(appNotifyWanted, context) {
        {
            if (appNotifyWanted && !hasPromptedNotifThisSession) {
                val systemGranted = NotifyCenter.canNotify(context)
                if (!systemGranted) {
                    hasPromptedNotifThisSession = true
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        val activity = context as? Activity
                        val shouldShowRationale = activity?.let {
                            ActivityCompat.shouldShowRequestPermissionRationale(it, Manifest.permission.POST_NOTIFICATIONS)
                        } ?: false
                        if (shouldShowRationale) {
                            showNotifPermissionDialog = true
                        } else {
                            notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    } else {
                        showNotifPermissionDialog = true
                    }
                }
            }
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, checkAndPromptNotificationPermission) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                checkAndPromptNotificationPermission()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val ioScope = rememberCoroutineScope()

    val customAvatarId by viewModel.customAvatarId.collectAsState()
    val customAvatarUri by viewModel.customAvatarUri.collectAsState()
    var showIconGallery by remember { mutableStateOf(false) }

    var backupProgress by remember { mutableStateOf<BackupProgress?>(null) }

    val reaterExportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
        if (uri != null) ioScope.launch {
            backupProgress = BackupProgress(0, 1, context.getString(R.string.main_export_preparing))
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        viewModel.exportJson(out) { prog ->
                            backupProgress = prog
                        }
                    } ?: error(context.getString(R.string.main_error_open_export_file))
                }
            }
            backupProgress = null
            Toast.makeText(
                context,
                if (result.isSuccess) context.getString(R.string.main_export_done)
                else context.getString(R.string.main_export_failed, result.exceptionOrNull()?.localizedMessage ?: ""),
                Toast.LENGTH_LONG
            ).show()
        }
    }
    val reaterImportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) ioScope.launch {
            backupProgress = BackupProgress(0, 1, context.getString(R.string.main_import_reading))
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    // 自動過濾：僅接受 .reater 專屬格式（檔名 + 內容雙重校驗，詳見 BackupManager）
                    val displayName = runCatching {
                        var name: String? = null
                        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                            val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                            if (idx >= 0 && cursor.moveToFirst()) name = cursor.getString(idx)
                        }
                        name
                    }.getOrNull()
                    if (displayName != null &&
                        !displayName.endsWith(".reater", ignoreCase = true) &&
                        !displayName.endsWith(".json", ignoreCase = true)
                    ) {
                        error(context.getString(R.string.main_error_invalid_file_type))
                    }
                    context.contentResolver.openInputStream(uri)?.use { inp ->
                        viewModel.importJson(inp) { prog ->
                            backupProgress = prog
                        }.getOrThrow()
                    } ?: error(context.getString(R.string.main_error_open_backup_file))
                }
            }
            backupProgress = null
            Toast.makeText(
                context,
                result.fold(
                    { context.getString(R.string.main_restore_done, it) },
                    { context.getString(R.string.main_restore_failed, it.localizedMessage ?: "") }
                ),
                Toast.LENGTH_LONG
            ).show()
        }
    }

    backupProgress?.let { prog ->
        Dialog(
            onDismissRequest = {},
            properties = DialogProperties(
                dismissOnBackPress = false,
                dismissOnClickOutside = false
            )
        ) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 8.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = prog.stage,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "${(prog.fraction * 100).toInt()}%",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    LinearProgressIndicator(
                        progress = { prog.fraction },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(8.dp)
                            .clip(RoundedCornerShape(4.dp))
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (prog.detail.isNotBlank()) {
                            Text(
                                text = prog.detail,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                        } else {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                        prog.etaText(LocalContext.current)?.let { etaText ->
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = etaText,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }
            }
        }
    }

    var selectedItemForDetail by remember { mutableStateOf<ItemDetail?>(null) }
    var showSettingsDialog by remember { mutableStateOf(false) }
    var showUnlockDialog by remember { mutableStateOf(false) }
    var itemToDelete by remember { mutableStateOf<ItemDetail?>(null) }
    var showEmptyTrashConfirm by remember { mutableStateOf(false) }
    // Deep Link 帶入的預填值（一鍵開通失敗時讓用戶直接按驗證重試）
    var unlockPrefillEmail by remember { mutableStateOf("") }
    var unlockPrefillCode by remember { mutableStateOf("") }

    // 通知點擊帶入 ID：自動尋找該文章並展開詳細檢視（避免 LaunchedEffect 監聽 key 變更時自消取消協程）
    LaunchedEffect(Unit) {
        MainActivity.pendingOpenItemIdFlow.collect { id ->
            if (id != null && id > 0) {
                val target = viewModel.getItemDetailById(id)
                if (target != null) {
                    showSettingsDialog = false
                    showUnlockDialog = false
                    selectedItemForDetail = target
                    viewModel.markAsRead(target)
                    viewModel.recordOpen(target)
                }
                MainActivity.pendingOpenItemIdFlow.value = null
            }
        }
    }

    // Pro 一鍵開通：reater://pro-unlock?email=..&code=.. 點開即自動驗證解鎖
    val deepLink by MainActivity.proDeepLinkFlow.collectAsState()
    LaunchedEffect(deepLink) {
        val pending = deepLink ?: return@LaunchedEffect
        MainActivity.proDeepLinkFlow.value = null
        unlockPrefillEmail = pending.email
        unlockPrefillCode = pending.code
        val success = viewModel.unlockWithPasscode(pending.code, pending.email)
        Toast.makeText(
            context,
            if (success) context.getString(R.string.main_pro_unlock_success)
            else context.getString(R.string.main_pro_deeplink_failed),
            Toast.LENGTH_LONG
        ).show()
        if (!success) showUnlockDialog = true
    }

    if (showNotifPermissionDialog) {
        AlertDialog(
            onDismissRequest = { showNotifPermissionDialog = false },
            title = {
                Text(
                    text = stringResource(R.string.main_notif_permission_dialog_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Text(
                    text = stringResource(R.string.main_notif_permission_dialog_body),
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showNotifPermissionDialog = false
                        val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                            }
                        } else {
                            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                                data = Uri.fromParts("package", context.packageName, null)
                            }
                        }
                        try {
                            context.startActivity(intent)
                        } catch (_: Exception) {
                            try {
                                val fallback = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                                    data = Uri.fromParts("package", context.packageName, null)
                                }
                                context.startActivity(fallback)
                            } catch (_: Exception) {
                            }
                        }
                    }
                ) {
                    Text(stringResource(R.string.main_button_go_settings), fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showNotifPermissionDialog = false }) {
                    Text(stringResource(R.string.main_button_later))
                }
            }
        )
    }

    if (itemToDelete != null) {
        AlertDialog(
            onDismissRequest = { itemToDelete = null },
            title = { Text(stringResource(R.string.main_trash_move_dialog_title)) },
            text = { Text(stringResource(R.string.main_trash_move_dialog_message)) },
            confirmButton = {
                Button(
                    onClick = {
                        itemToDelete?.let { viewModel.moveToTrash(it) }
                        itemToDelete = null
                        Toast.makeText(context, context.getString(R.string.main_trash_moved_with_retention), Toast.LENGTH_SHORT).show()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) {
                    Text(stringResource(R.string.detail_action_move_to_trash))
                }
            },
            dismissButton = {
                OutlinedButton(onClick = { itemToDelete = null }) {
                    Text(stringResource(R.string.cancel))
                }
            }
        )
    }

    if (showEmptyTrashConfirm) {
        AlertDialog(
            onDismissRequest = { showEmptyTrashConfirm = false },
            title = { Text(stringResource(R.string.main_trash_clear_title)) },
            text = { Text(stringResource(R.string.main_trash_clear_message)) },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.emptyTrash()
                        showEmptyTrashConfirm = false
                        Toast.makeText(context, context.getString(R.string.main_trash_cleared), Toast.LENGTH_SHORT).show()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) {
                    Text(stringResource(R.string.main_trash_clear_button))
                }
            },
            dismissButton = {
                OutlinedButton(onClick = { showEmptyTrashConfirm = false }) {
                    Text(stringResource(R.string.cancel))
                }
            }
        )
    }

    if (selectedItemForDetail != null) {
        // 以最新 Flow 資料解析，改分類 / AI 摘要後徽章與內容即時更新
        val liveDetail = posts.firstOrNull { it.item.id == selectedItemForDetail!!.item.id }
            ?.takeIf { it.aiSummary.isNotBlank() || selectedItemForDetail!!.aiSummary.isBlank() }
            ?: selectedItemForDetail!!
        DetailDialog(
            item = liveDetail,
            categories = categories,
            viewModel = viewModel,
            onDismiss = {
                VideoPlaybackManager.pauseAll()
                selectedItemForDetail = null
            },
            onMoveToTrash = {
                VideoPlaybackManager.pauseAll()
                viewModel.moveToTrash(liveDetail)
                selectedItemForDetail = null
                Toast.makeText(context, context.getString(R.string.main_moved_to_trash), Toast.LENGTH_SHORT).show()
            }
        )
    }

    if (showSettingsDialog) {
        SettingsDialog(
            viewModel = viewModel,
            onDismiss = { showSettingsDialog = false },
            onExportJson = {
                val defaultName = "reater_backup_${SimpleDateFormat("yyyyMMdd_HHmm", Locale.getDefault()).format(Date())}.reater"
                reaterExportLauncher.launch(defaultName)
            },
            onImportJson = { reaterImportLauncher.launch(arrayOf("application/json", "application/octet-stream", "text/plain")) },
            onOpenIconGallery = { showIconGallery = true },
            onOpenUnlock = { showUnlockDialog = true }
        )
    }

    if (showIconGallery) {
        IconGalleryDialog(
            isPro = isPro,
            currentAvatarId = customAvatarId,
            currentAvatarUri = customAvatarUri,
            onSelectCustomAvatar = { viewModel.setCustomAvatarUri(it) },
            onSelectAvatar = { id ->
                viewModel.setCustomAvatarId(id)
                Toast.makeText(context, context.getString(R.string.main_avatar_changed), Toast.LENGTH_SHORT).show()
                showIconGallery = false
            },
            onOpenUnlock = {
                showIconGallery = false
                showUnlockDialog = true
            },
            onDismiss = { showIconGallery = false }
        )
    }

    if (showUnlockDialog) {
        PasscodeUnlockDialog(
            viewModel = viewModel,
            onDismiss = { showUnlockDialog = false },
            initialEmail = unlockPrefillEmail,
            initialCode = unlockPrefillCode
        )
    }

    // PRO Tab 建分類 Dialog（鍵盤友善版：按鈕不被鍵盤蓋、返回不丟稿、Done 直接建立）
    val showCreateCat by viewModel.showCreateCategoryDialog.collectAsState()
    val createPrefill by viewModel.createCategoryPrefill.collectAsState()
    if (showCreateCat) {
        val customCount = categories.count { !it.isDefault }
        val quotaText = if (!isPro) {
            val remaining = OnDeviceClassifier.FREE_CUSTOM_CATEGORY_LIMIT - customCount
            if (remaining > 0) stringResource(
                R.string.free_category_limit_remaining, remaining, customCount,
                OnDeviceClassifier.FREE_CUSTOM_CATEGORY_LIMIT
            )
            else stringResource(
                R.string.free_category_limit_full,
                OnDeviceClassifier.FREE_CUSTOM_CATEGORY_LIMIT,
                OnDeviceClassifier.FREE_CUSTOM_CATEGORY_LIMIT
            )
        } else null
        // key 帶 prefill：從下拉「新增 xxx」進來時帶入關鍵字；返回捨棄後草稿不殘留
        key(createPrefill) {
            CategoryCreateDialog(
                initialName = createPrefill,
                quotaText = quotaText,
                isPro = isPro,
                onProIconLocked = { showUnlockDialog = true },
                onDismiss = { viewModel.setShowCreateCategoryDialog(false) },
                onConfirm = { name, avatar -> viewModel.createCategory(name, avatar) }
            )
        }
    }

    // 分類編輯 Dialog（入口：PRO 分類頁 → 自訂分類 → ✎；內建分類可改名不可刪除）
    val editingCategory by viewModel.editingCategory.collectAsState()
    editingCategory?.let { editing ->
        // 取最新 entity，避免改名後顯示舊值
        val live = categories.firstOrNull { it.id == editing.id } ?: editing
        CategoryEditDialog(
            category = live,
            isPro = isPro,
            onProIconLocked = { showUnlockDialog = true },
            onDismiss = { viewModel.setEditingCategory(null) },
            onSave = { name, avatar ->
                viewModel.renameCategory(live.id, name, avatar)
                Toast.makeText(context, context.getString(R.string.detail_toast_category_updated), Toast.LENGTH_SHORT).show()
            },
            onDelete = {
                viewModel.deleteCategory(live.id)
                Toast.makeText(context, context.getString(R.string.main_category_deleted), Toast.LENGTH_SHORT).show()
            }
        )
    }

    // PRO 配額滿額提示（與 ProCopy 同文案；確認即轉解鎖）
    val showLimit by viewModel.showProLimitNotice.collectAsState()
    if (showLimit) {
        Dialog(onDismissRequest = { viewModel.setShowProLimitNotice(false) }) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 6.dp
            ) {
                Column(modifier = Modifier.padding(20.dp)) {
                    DialogHeader(
                        title = stringResource(R.string.pro_share_limit_title),
                        onClose = { viewModel.setShowProLimitNotice(false) }
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = stringResource(R.string.pro_share_limit_body, OnDeviceClassifier.FREE_CUSTOM_CATEGORY_LIMIT),
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        OutlinedButton(onClick = { viewModel.setShowProLimitNotice(false) }) {
                            Text(stringResource(R.string.ok))
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Button(onClick = {
                            viewModel.setShowProLimitNotice(false)
                            showUnlockDialog = true
                        }) {
                            Text(stringResource(R.string.pro_lock_cta))
                        }
                    }
                }
            }
        }
    }

    // 貼文清單分頁共用的卡片互動回呼（全部／未讀／收藏）
    val onSelectPostDetail: (ItemDetail) -> Unit = { detail ->
        selectedItemForDetail = detail
        viewModel.markAsRead(detail)
        viewModel.recordOpen(detail)
    }
    val onTogglePostRead: (ItemDetail) -> Unit = { detail ->
        val willBeRead = !detail.isRead
        viewModel.toggleRead(detail)
        Toast.makeText(
            context,
            if (willBeRead) context.getString(R.string.main_marked_read) else context.getString(R.string.main_marked_unread),
            Toast.LENGTH_SHORT
        ).show()
    }
    val onTogglePostFavorite: (ItemDetail) -> Unit = { detail ->
        val willFav = !detail.isFavorite
        viewModel.toggleFavorite(detail)
        Toast.makeText(
            context,
            if (willFav) context.getString(R.string.main_favorited) else context.getString(R.string.main_unfavorited),
            Toast.LENGTH_SHORT
        ).show()
    }

    Scaffold(
        contentWindowInsets = WindowInsets.systemBars.union(WindowInsets.displayCutout),
        topBar = {
            Surface(
                color = MaterialTheme.colorScheme.background,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .windowInsetsPadding(
                            WindowInsets.statusBars
                                .union(WindowInsets.displayCutout)
                                .only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
                        )
                        .height(44.dp)
                        .padding(start = 16.dp, end = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { showIconGallery = true }
                            .padding(vertical = 4.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.app_name),
                            fontWeight = FontWeight.Bold,
                            fontSize = 20.sp,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1
                        )
                        if (isPro) {
                            Spacer(modifier = Modifier.width(8.dp))
                            Box(
                                modifier = Modifier
                                    .background(Color(0xFFFFB300), RoundedCornerShape(4.dp))
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                            ) {
                                Text(
                                    text = "PRO",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.Black
                                )
                            }
                        }
                    }

                    IconButton(
                        onClick = {
                            val activePosts = when (currentTab) {
                                3 -> proFilteredPosts
                                0 -> applyTabFilters(if (searchQuery.isNotBlank()) posts else allPosts, allPlatformFilter, allCategoryFilter)
                                1 -> applyTabFilters(if (searchQuery.isNotBlank()) posts.filter { !it.isRead } else unreadPosts, unreadPlatformFilter, unreadCategoryFilter)
                                2 -> applyTabFilters(if (searchQuery.isNotBlank()) posts.filter { it.isFavorite } else favoritePosts, favoritePlatformFilter, favoriteCategoryFilter)
                                else -> emptyList()
                            }
                            if (activePosts.isNotEmpty()) {
                                val shareText = activePosts.joinToString("\n") { detail ->
                                    formatPostShareText(detail)
                                }
                                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                clipboard.setPrimaryClip(ClipData.newPlainText("Reater Group Share", shareText))
                                Toast.makeText(context, context.getString(R.string.main_copied_filter_with_count, activePosts.size), Toast.LENGTH_SHORT).show()
                            } else {
                                Toast.makeText(context, context.getString(R.string.main_no_posts_in_filter), Toast.LENGTH_SHORT).show()
                            }
                        },
                        modifier = Modifier.size(40.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Share,
                            contentDescription = stringResource(R.string.main_accessibility_copy_filter),
                            tint = MaterialTheme.colorScheme.outline,
                            modifier = Modifier.size(20.dp)
                        )
                    }

                    IconButton(
                        onClick = {
                            if (isPro) showIconGallery = true
                            else showUnlockDialog = true
                        },
                        modifier = Modifier.size(40.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            UserAvatarView(
                                avatarId = customAvatarId,
                                avatarUri = customAvatarUri,
                                size = 30.dp
                            )
                            if (!isPro) {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.BottomEnd)
                                        .size(13.dp)
                                        .background(Color(0xFFFFB300), CircleShape)
                                        .border(1.dp, MaterialTheme.colorScheme.surface, CircleShape),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Lock,
                                        contentDescription = null,
                                        tint = Color.Black,
                                        modifier = Modifier.size(8.dp)
                                    )
                                }
                            }
                        }
                    }

                    IconButton(
                        onClick = { showSettingsDialog = true },
                        modifier = Modifier.size(40.dp)
                    ) {
                        Icon(
                            Icons.Default.Settings,
                            contentDescription = "Settings",
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .consumeWindowInsets(padding)
                .imePadding()
                .dismissFocusOnTap(focusManager)
        ) {
            // 緊湊搜尋列：佔位小（38dp，垂直外距 4dp），為下方列表保留最大閱讀空間
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 2.dp)
                    .height(36.dp),
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.Search,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                        if (searchQuery.isEmpty()) {
                            Text(
                                text = stringResource(R.string.search_hint),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.outline,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        BasicTextField(
                            value = searchQuery,
                            onValueChange = { viewModel.onSearchQueryChanged(it) },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodySmall.copy(
                                color = MaterialTheme.colorScheme.onSurface
                            ),
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    if (searchQuery.isNotEmpty()) {
                        IconButton(
                            onClick = {
                                viewModel.onSearchQueryChanged("")
                                focusManager.clearFocus()
                            },
                            modifier = Modifier.size(24.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = stringResource(R.string.main_accessibility_clear_search),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }

            val pagerState = rememberPagerState(
                initialPage = currentTab.coerceIn(0, 5),
                pageCount = { 6 }
            )
            val pagerScope = rememberCoroutineScope()
            var programmaticTargetPage by remember { mutableStateOf<Int?>(null) }
            var tabScrollJob by remember { mutableStateOf<Job?>(null) }

            // 手勢滑動即時同步 currentPage 至 ViewModel，點擊切頁動畫期間不反寫。
            LaunchedEffect(pagerState) {
                snapshotFlow {
                    Pair(pagerState.currentPage, programmaticTargetPage)
                }.collect { (page, targetPage) ->
                    if (targetPage == null) {
                        if (viewModel.tabIndex.value != page) {
                            viewModel.onTabChanged(page)
                        }
                        if (page == 5) {
                            viewModel.loadAnalytics()
                        }
                    }
                }
            }

            LaunchedEffect(currentTab) {
                if (currentTab == 5) {
                    viewModel.loadAnalytics()
                }
                if (programmaticTargetPage == null &&
                    !pagerState.isScrollInProgress &&
                    pagerState.currentPage != currentTab
                ) {
                    programmaticTargetPage = currentTab
                    try {
                        pagerState.animateScrollToPage(currentTab)
                    } finally {
                        if (programmaticTargetPage == currentTab) {
                            programmaticTargetPage = null
                        }
                    }
                }
            }

            fun selectTab(index: Int) {
                programmaticTargetPage = index
                viewModel.onTabChanged(index)
                if (index == 5) {
                    viewModel.loadAnalytics()
                }
                tabScrollJob?.cancel()
                tabScrollJob = pagerScope.launch {
                    try {
                        pagerState.animateScrollToPage(index)
                    } finally {
                        if (programmaticTargetPage == index) {
                            programmaticTargetPage = null
                        }
                    }
                }
            }

            // Tab 標籤列：點擊切換；左右滑動切換時標籤與底線指示器即時跟手同步
            val selectedTab = (programmaticTargetPage ?: pagerState.currentPage).coerceIn(0, 5)
            ScrollableTabRow(
                selectedTabIndex = selectedTab,
                edgePadding = 16.dp,
                containerColor = MaterialTheme.colorScheme.background,
                contentColor = MaterialTheme.colorScheme.primary,
                indicator = { tabPositions ->
                    if (tabPositions.isNotEmpty()) {
                        val maxIndex = tabPositions.lastIndex
                        val exactPage = (pagerState.currentPage + pagerState.currentPageOffsetFraction)
                            .coerceIn(0f, maxIndex.toFloat())
                        val leftIndex = exactPage.toInt().coerceIn(0, maxIndex)
                        val rightIndex = (leftIndex + 1).coerceAtMost(maxIndex)
                        val fraction = (exactPage - leftIndex).coerceIn(0f, 1f)
                        val indicatorLeft = lerp(
                            tabPositions[leftIndex].left,
                            tabPositions[rightIndex].left,
                            fraction
                        )
                        val indicatorRight = lerp(
                            tabPositions[leftIndex].right,
                            tabPositions[rightIndex].right,
                            fraction
                        )
                        TabRowDefaults.SecondaryIndicator(
                            modifier = Modifier
                                .fillMaxWidth()
                                .wrapContentSize(Alignment.BottomStart)
                                .offset(x = indicatorLeft)
                                .width((indicatorRight - indicatorLeft).coerceAtLeast(0.dp))
                        )
                    }
                }
            ) {
                Tab(
                    modifier = Modifier.height(38.dp),
                    selected = selectedTab == 0,
                    onClick = { selectTab(0) },
                    text = { Text(stringResource(R.string.tab_all)) }
                )
                val isUnreadSelected = selectedTab == 1
                val unreadCount = unreadPosts.size
                val unreadBadgeText = when {
                    unreadCount <= 0 -> null
                    unreadCount > 99 -> "99+"
                    else -> unreadCount.toString()
                }
                Tab(
                    modifier = Modifier.height(38.dp),
                    selected = isUnreadSelected,
                    onClick = { selectTab(1) },
                    text = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.tab_unread),
                                fontWeight = if (isUnreadSelected) FontWeight.Bold else FontWeight.Medium
                            )
                            if (unreadBadgeText != null) {
                                Box(
                                    modifier = Modifier
                                        .defaultMinSize(minWidth = 22.dp)
                                        .height(20.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(
                                            if (isUnreadSelected) MaterialTheme.colorScheme.primary
                                            else MaterialTheme.colorScheme.surfaceVariant
                                        )
                                        .padding(horizontal = 6.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = unreadBadgeText,
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            lineHeight = 11.sp
                                        ),
                                        color = if (isUnreadSelected) MaterialTheme.colorScheme.onPrimary
                                        else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                )
                Tab(
                    modifier = Modifier.height(38.dp),
                    selected = selectedTab == 2,
                    onClick = { selectTab(2) },
                    text = { Text(stringResource(R.string.tab_favorite)) }
                )
                Tab(
                    modifier = Modifier.height(38.dp),
                    selected = selectedTab == 3,
                    onClick = { selectTab(3) },
                    text = { Text(stringResource(R.string.tab_pro_categories)) }
                )
                Tab(
                    modifier = Modifier.height(38.dp),
                    selected = selectedTab == 4,
                    onClick = { selectTab(4) },
                    text = { Text(stringResource(R.string.tab_trash)) }
                )
                Tab(
                    modifier = Modifier.height(38.dp),
                    selected = selectedTab == 5,
                    onClick = { selectTab(5) },
                    text = { Text(stringResource(R.string.tab_analytics)) }
                )
            }

            // 支援主畫面內容左右滑動切換頁面
            HorizontalPager(
                state = pagerState,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) { page ->
                when (page) {
                    0 -> {
                        val displayList = if (searchQuery.isNotBlank()) posts else allPosts
                        PostListTab(
                            posts = displayList,
                            categories = categories,
                            selectedFilter = allCategoryFilter,
                            onFilterSelect = {
                                allCategoryFilter = it
                                viewModel.setProCategoryFilter(it)
                            },
                            selectedPlatform = allPlatformFilter,
                            onPlatformSelect = { allPlatformFilter = it },
                            active = currentTab == page,
                            emptyMessage = if (searchQuery.isNotBlank()) stringResource(R.string.main_search_no_match, searchQuery)
                            else stringResource(R.string.main_empty_all_hint),
                            onSelectDetail = onSelectPostDetail,
                            onToggleRead = onTogglePostRead,
                            onToggleFavorite = onTogglePostFavorite,
                            onDelete = { itemToDelete = it }
                        )
                    }
                    1 -> {
                        val displayList = if (searchQuery.isNotBlank()) posts.filter { !it.isRead } else unreadPosts
                        PostListTab(
                            posts = displayList,
                            categories = categories,
                            selectedFilter = unreadCategoryFilter,
                            onFilterSelect = { unreadCategoryFilter = it },
                            selectedPlatform = unreadPlatformFilter,
                            onPlatformSelect = { unreadPlatformFilter = it },
                            active = currentTab == page,
                            emptyMessage = if (searchQuery.isNotBlank()) stringResource(R.string.main_search_no_match_unread, searchQuery)
                            else stringResource(R.string.main_all_read_congrats),
                            onSelectDetail = onSelectPostDetail,
                            onToggleRead = onTogglePostRead,
                            onToggleFavorite = onTogglePostFavorite,
                            onDelete = { itemToDelete = it }
                        )
                    }
                    2 -> {
                        val displayList = if (searchQuery.isNotBlank()) posts.filter { it.isFavorite } else favoritePosts
                        PostListTab(
                            posts = displayList,
                            categories = categories,
                            selectedFilter = favoriteCategoryFilter,
                            onFilterSelect = { favoriteCategoryFilter = it },
                            selectedPlatform = favoritePlatformFilter,
                            onPlatformSelect = { favoritePlatformFilter = it },
                            active = currentTab == page,
                            emptyMessage = if (searchQuery.isNotBlank()) stringResource(R.string.main_search_no_match_favorite, searchQuery)
                            else stringResource(R.string.main_empty_favorite_hint),
                            onSelectDetail = onSelectPostDetail,
                            onToggleRead = onTogglePostRead,
                            onToggleFavorite = onTogglePostFavorite,
                            onDelete = { itemToDelete = it }
                        )
                    }
                    3 -> {
                        ProCategoryTabContent(
                            categories = categories,
                            isPro = isPro,
                            onAddCategoryClick = {
                                if (!isPro && categories.count { !it.isDefault } >= OnDeviceClassifier.FREE_CUSTOM_CATEGORY_LIMIT)
                                    showUnlockDialog = true
                                else viewModel.setShowCreateCategoryDialog(true)
                            },
                            collections = collections,
                            allItems = allPosts,
                            onOpenUnlock = { showUnlockDialog = true },
                            onEditCategory = { viewModel.setEditingCategory(it) },
                            onMoveCategory = viewModel::moveCategory,
                            onReorderCategories = viewModel::reorderAllCategories,
                            onUpdateRule = viewModel::updateCollectionRule,
                            onSaveCollection = viewModel::updateCollection,
                            onDeleteCollection = viewModel::deleteCollection,
                            contentKeywordsRuleEnabled = contentKeywordsRuleEnabled,
                            onToggleContentKeywordsRule = viewModel::setSmartRuleContentKeywordsEnabled,
                            authorRuleEnabled = authorRuleEnabled,
                            onToggleAuthorRule = viewModel::setSmartRuleAuthorEnabled,
                            customKeywordRules = customKeywordRules,
                            onSaveCustomKeywordRule = viewModel::saveCustomKeywordRule,
                            onDeleteCustomKeywordRule = viewModel::deleteCustomKeywordRule,
                            onApplySmartClassification = {
                                viewModel.applySmartClassification { count ->
                                    Toast.makeText(context, context.getString(R.string.main_smart_rule_applied, count), Toast.LENGTH_SHORT).show()
                                }
                            }
                        )
                    }
                    4 -> {
                        TrashTabContent(
                            trashPosts = trashPosts,
                            onEmptyTrash = { showEmptyTrashConfirm = true },
                            onRestore = { detail ->
                                viewModel.restoreFromTrash(detail)
                                Toast.makeText(context, context.getString(R.string.main_restore_success), Toast.LENGTH_SHORT).show()
                            },
                            onDeletePermanently = { detail ->
                                viewModel.deletePermanently(detail)
                                Toast.makeText(context, context.getString(R.string.main_deleted_permanently), Toast.LENGTH_SHORT).show()
                            }
                        )
                    }
                    5 -> {
                        AnalyticsScreen(
                            viewModel = viewModel,
                            isPro = isPro,
                            onOpenUnlock = { showUnlockDialog = true }
                        )
                    }
                }
            }
        }
    }
}
