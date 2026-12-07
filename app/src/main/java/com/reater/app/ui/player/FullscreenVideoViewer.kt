package com.reater.app.ui.player

import android.content.pm.ActivityInfo
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.widget.VideoView
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.ScreenRotation
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import coil.compose.AsyncImage
import com.reater.app.R
import com.reater.app.data.local.PlaybackPrefs
import com.reater.app.data.media.MediaExportManager
import com.reater.app.ui.components.formatDurationMs
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.abs

/**
 * 仿 YouTube 全螢幕播放檢視器（真實轉向版）
 * - 放大進入時依影片比例選擇方向（改 Activity.requestedOrientation），關閉還原進入前方向
 * - Manifest 已宣告 configChanges，不會重建 Activity，只會重算版面
 * - 直向 / 橫向影片皆依比例完整呈現，不再用假旋轉（graphicsLayer）避免裁切與觸控錯位
 * - 底部控制列保證位於系統導覽列之上，完全避開遮擋
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FullscreenVideoViewer(
    remoteUrl: String,
    localPath: String,
    startPosition: Int,
    startPlaying: Boolean,
    startMuted: Boolean = false,
    initialVideoWidth: Int = 0,
    initialVideoHeight: Int = 0,
    /** 音訊（無畫面）來源的海報圖：顯示封面代替黑畫面 */
    posterUrl: String = "",
    /** AUDIO 媒體 metadata JSON（AudioMetaStore.encode 格式；空字串=無，匯出用） */
    audioMetaJson: String = "",
    /** 匯出來源失效（fbcdn 網址過期）時重抓貼文換新網址/歌詞；null=不重抓 */
    refreshAudioSources: (suspend () -> com.reater.app.data.repository.ThreadPostRepository.RefreshedAudioSources?)? = null,
    onDismissDrag: (Float) -> Unit = {},
    onDismissEnd: (Float) -> Unit = {},
    onClose: (finalPosition: Int, isPlaying: Boolean, isMuted: Boolean) -> Unit
) {
    val view = LocalView.current

    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    val fullscreenPlayerId = remember { java.util.UUID.randomUUID().toString() }
    var isPlaying by rememberSaveable(remoteUrl, localPath) { mutableStateOf(startPlaying) }
    var isMuted by rememberSaveable(remoteUrl, localPath) { mutableStateOf(startMuted) }
    var isPrepared by remember { mutableStateOf(false) }
    var playbackError by remember { mutableStateOf(false) }
    var retryAttempt by remember { mutableIntStateOf(0) }
    var fallbackToRemote by remember(remoteUrl, localPath) { mutableStateOf(false) }
    var hasAudioTrack by remember(remoteUrl, localPath) { mutableStateOf(true) }
    var isBuffering by remember { mutableStateOf(true) }
    var duration by remember { mutableIntStateOf(0) }
    var position by rememberSaveable(remoteUrl, localPath) { mutableIntStateOf(startPosition) }
    var progress by remember { mutableFloatStateOf(0f) }
    var scrubbing by remember { mutableStateOf(false) }
    var scrubValue by remember { mutableFloatStateOf(0f) }
    var controlsVisible by remember { mutableStateOf(true) }
    var showSpeedMenu by remember { mutableStateOf(false) }
    var lastInteractionTime by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var lastTapTime by remember { mutableLongStateOf(0L) }
    var lastTapPosition by remember { mutableStateOf(Offset.Zero) }
    var pendingSingleTapJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    // 是否實際播放過：從未播放過的實例不回報暫停狀態，避免蓋掉播放中實例的快照
    var hasPlayed by remember { mutableStateOf(startPlaying) }

    // 預設方向：依影片實際寬高比自動判斷（寬 >= 高 → 橫向，寬 < 高 → 直向）。
    // 若初進入時尺寸未知，預設為 false (直向全螢幕)，避免手機縱向瀏覽時突然強行橫置。
    val initialLandscape = remember {
        if (initialVideoWidth > 0 && initialVideoHeight > 0) {
            initialVideoWidth > initialVideoHeight
        } else {
            getVideoDimensions(localPath)?.let { (w, h) -> w > h }
        }
    }
    var orientationDecided by rememberSaveable(remoteUrl, localPath) { mutableStateOf(initialLandscape != null) }
    var isLandscape by rememberSaveable(remoteUrl, localPath) { mutableStateOf<Boolean?>(initialLandscape ?: false) }
    var playbackSpeed by rememberSaveable(remoteUrl, localPath) { mutableFloatStateOf(1.0f) }
    var mediaPlayerRef by remember { mutableStateOf<MediaPlayer?>(null) }
    var vvRef by remember { mutableStateOf<VideoView?>(null) }
    // audio-only mp4（Threads 音訊貼文等）：videoWidth 永遠為 0 → 顯示海報代替黑畫面
    var isAudioOnly by remember { mutableStateOf(false) }
    val showPoster = posterUrl.isNotBlank() && (isAudioOnly || !isPrepared)

    // 真實轉向：切換 Activity.requestedOrientation（Manifest 有 configChanges，不會重建）
    val activity = context.findPlayerActivity()
    val previousOrientation = remember(activity) { activity?.requestedOrientation }
    LaunchedEffect(isLandscape) {
        if (isLandscape == null) return@LaunchedEffect
        runCatching {
            activity?.requestedOrientation = if (isLandscape == true) {
                ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            } else {
                ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            }
        }
    }

    // 載入記憶中的倍速設定
    LaunchedEffect(Unit) {
        val savedSpeed = PlaybackPrefs.getSpeed(context)
        playbackSpeed = savedSpeed
    }

    fun applySpeed(speed: Float) {
        playbackSpeed = speed
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && hasAudioTrack) {
            mediaPlayerRef?.let { mp ->
                runCatching {
                    val wasPlaying = isPlaying
                    mp.playbackParams = mp.playbackParams.setSpeed(speed)
                    if (!wasPlaying) mp.pause()
                }
            }
        }
    }

    // 設定 Dialog Window 透明系統列
    val dialogWindow = remember(view) { findDialogWindow(view) }
    val safeInsets = rememberMediaViewerSafeInsets(dialogWindow, view, controlsVisible)
    SideEffect {
        applyDialogWindowImmersive(dialogWindow, view)
        setFullscreenSystemBarsVisible(dialogWindow, controlsVisible || playbackError, activity)
    }

    // 退出時釋放播放器並還原直向
    DisposableEffect(fullscreenPlayerId) {
        onDispose {
            setFullscreenSystemBarsVisible(dialogWindow, true, activity)
            VideoPlaybackManager.unregister(fullscreenPlayerId)
            // 回報最後進度（暫停態），讓詳情頁歌詞卡與內嵌播放器位置一致
            vvRef?.let { last ->
                runCatching {
                    PlaybackStateBus.update(remoteUrl, last.currentPosition.toLong(), last.duration.toLong(), false)
                }
            }
            vvRef?.stopPlayback()
            vvRef = null
            mediaPlayerRef = null
            runCatching {
                activity?.requestedOrientation = previousOrientation ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
        }
    }

    // 自動隱藏控制器（播放中 3.5 秒自動淡出；拖動進度條或開啟倍速選單時不自動隱藏）
    LaunchedEffect(controlsVisible, isPlaying, scrubbing, showSpeedMenu, lastInteractionTime) {
        if (controlsVisible && isPlaying && !scrubbing && !showSpeedMenu) {
            delay(3500)
            controlsVisible = false
        }
    }

    // 播放計時器更新（同時回報 PlaybackStateBus：詳情頁動態歌詞卡同步用）
    LaunchedEffect(isPlaying, isPrepared) {
        while (isPlaying && isPrepared) {
            val vv = vvRef
            if (vv != null && !scrubbing) {
                val d = vv.duration
                val p = vv.currentPosition
                if (d > 0) {
                    duration = d
                    position = p
                    progress = p.toFloat() / d
                }
                PlaybackStateBus.update(remoteUrl, p.toLong(), d.toLong(), true)
            }
            delay(300)
        }
    }

    // 暫停／停止時回報一次最後進度（歌詞卡凍結在當前行；從未播放過的實例不回報）
    LaunchedEffect(isPlaying, isPrepared, hasPlayed) {
        if (isPrepared && !isPlaying && hasPlayed) {
            val vv = vvRef
            PlaybackStateBus.update(
                remoteUrl,
                (vv?.currentPosition ?: position).toLong(),
                (vv?.duration ?: duration).toLong(),
                false
            )
        }
    }

    fun seekRelative(deltaMs: Int) {
        val currentD = if (duration > 0) duration else 1
        val newPos = (position + deltaMs).coerceIn(0, currentD)
        vvRef?.seekTo(newPos)
        position = newPos
        progress = newPos.toFloat() / currentD
        controlsVisible = true
        lastInteractionTime = System.currentTimeMillis()
        // 暫停中快轉／倒轉：回報新位置讓動態歌詞卡跟著跳行
        if (!isPlaying && hasPlayed) {
            PlaybackStateBus.update(remoteUrl, newPos.toLong(), currentD.toLong(), false)
        }
    }

    fun toggleFullscreenMute() {
        isMuted = !isMuted
        runCatching {
            if (isMuted) mediaPlayerRef?.setVolume(0f, 0f)
            else mediaPlayerRef?.setVolume(1f, 1f)
        }
        controlsVisible = true
        lastInteractionTime = System.currentTimeMillis()
    }

    fun handleClose() {
        val finalPosition = vvRef?.let { runCatching { it.currentPosition }.getOrNull() } ?: position
        onClose(finalPosition, isPlaying, isMuted)
    }
    BackHandler { handleClose() }

    // 音訊（無畫面）匯出：先問「影片版還是音樂版」，選定後於背景執行並推播通知，不阻斷檢閱操作
    var showAudioExportChooser by remember { mutableStateOf(false) }
    if (showAudioExportChooser) {
        AlertDialog(
            onDismissRequest = { showAudioExportChooser = false },
            title = { Text(stringResource(R.string.video_export_format_title)) },
            text = {
                // 可捲動：橫向螢幕內容超過對話框高度時不被截斷
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    Text(stringResource(R.string.video_export_format_message), fontSize = 14.sp)
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(verticalAlignment = Alignment.Top) {
                        Icon(
                            painter = painterResource(R.drawable.ic_music_note),
                            contentDescription = stringResource(R.string.video_music_desc),
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Column {
                            Text(stringResource(R.string.video_export_music_title), fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                            Text(
                                stringResource(R.string.video_export_music_desc),
                                fontSize = 13.sp,
                                lineHeight = 18.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(verticalAlignment = Alignment.Top) {
                        Icon(
                            painter = painterResource(R.drawable.ic_movie),
                            contentDescription = stringResource(R.string.video_movie_desc),
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Column {
                            Text(stringResource(R.string.video_export_video_title), fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                            Text(
                                stringResource(R.string.video_export_video_desc),
                                fontSize = 13.sp,
                                lineHeight = 18.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = {
                        showAudioExportChooser = false
                        MediaExportManager.startBackgroundAudioExport(
                            context = context,
                            isVideo = false,
                            localPath = localPath,
                            remoteUrl = remoteUrl,
                            posterUrl = posterUrl,
                            audioMetaJson = audioMetaJson,
                            refreshSources = refreshAudioSources
                        )
                    }) { Text(stringResource(R.string.video_export_music)) }
                    Spacer(modifier = Modifier.width(4.dp))
                    TextButton(onClick = {
                        showAudioExportChooser = false
                        MediaExportManager.startBackgroundAudioExport(
                            context = context,
                            isVideo = true,
                            localPath = localPath,
                            remoteUrl = remoteUrl,
                            posterUrl = posterUrl,
                            audioMetaJson = audioMetaJson,
                            refreshSources = refreshAudioSources
                        )
                    }) { Text(stringResource(R.string.video_export_video)) }
                }
            },
            dismissButton = {
                TextButton(onClick = { showAudioExportChooser = false }) { Text(stringResource(R.string.cancel)) }
            }
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black),
        contentAlignment = Alignment.Center
    ) {
        // 影片本體 B方案動態：縮到安全區，導覽列出現/隱藏時自動變化，橫向左右不再被蓋
        key(retryAttempt, localPath, remoteUrl, fallbackToRemote) {
            AndroidView(
                factory = { ctx ->
                    VideoView(ctx).apply {
                        val useLocal = !fallbackToRemote && localPath.isNotBlank() && File(localPath).exists()
                        val src: Any = if (useLocal) File(localPath) else remoteUrl
                        when (src) {
                            is File -> setVideoPath(src.absolutePath)
                            is String -> if (src.isNotBlank()) {
                                setVideoURI(
                                    Uri.parse(src),
                                    mapOf("User-Agent" to "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36")
                                )
                            } else {
                                playbackError = true
                                isBuffering = false
                            }
                        }
                        setOnPreparedListener { mp ->
                            mediaPlayerRef = mp
                            duration = mp.duration
                            isPrepared = true
                            playbackError = false
                            isBuffering = false
                            hasAudioTrack = runCatching {
                                mp.trackInfo.any { it.trackType == MediaPlayer.TrackInfo.MEDIA_TRACK_TYPE_AUDIO }
                            }.getOrDefault(false)
                            if (remoteUrl.contains("/tweet_video/", ignoreCase = true)) {
                                runCatching { mp.isLooping = true }
                            }
                            val w0 = mp.videoWidth
                            val h0 = mp.videoHeight
                            isAudioOnly = w0 == 0 || h0 == 0
                            if (!orientationDecided) {
                                val w = mp.videoWidth
                                val h = mp.videoHeight
                                if (w > 0 && h > 0) {
                                    orientationDecided = true
                                    isLandscape = (w > h)
                                }
                            }
                            runCatching {
                                mp.setOnVideoSizeChangedListener { _, w, h ->
                                    if (!orientationDecided && w > 0 && h > 0) {
                                        orientationDecided = true
                                        isLandscape = (w > h)
                                    }
                                }
                            }
                            runCatching {
                                if (isMuted) mp.setVolume(0f, 0f) else mp.setVolume(1f, 1f)
                            }
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && hasAudioTrack && playbackSpeed != 1.0f) {
                                runCatching {
                                    mp.playbackParams = mp.playbackParams.setSpeed(playbackSpeed)
                                }
                            }
                            if (position > 0) {
                                runCatching { seekTo(position) }
                            }
                            if (isPlaying) {
                                VideoPlaybackManager.onPlayStarted(fullscreenPlayerId) {
                                    vvRef?.let { if (it.isPlaying) it.pause() }
                                    isPlaying = false
                                }
                                mp.start()
                                hasPlayed = true
                                isPlaying = true
                            } else {
                                runCatching { mp.pause() }
                            }
                        }
                        setOnInfoListener { _, what, _ ->
                            if (what == MediaPlayer.MEDIA_INFO_BUFFERING_START) isBuffering = true
                            else if (what == MediaPlayer.MEDIA_INFO_BUFFERING_END) isBuffering = false
                            false
                        }
                        setOnCompletionListener {
                            isPlaying = false
                            controlsVisible = true
                        }
                        setOnErrorListener { _, _, _ ->
                            if (useLocal && remoteUrl.startsWith("http", ignoreCase = true)) {
                                fallbackToRemote = true
                                isPrepared = false
                                isBuffering = true
                                playbackError = false
                            } else {
                                playbackError = true
                                isPrepared = false
                                isPlaying = false
                                isBuffering = false
                            }
                            true
                        }
                        vvRef = this
                    }
                },
                modifier = Modifier.fillMaxSize(),
                onRelease = { released ->
                    runCatching { position = released.currentPosition }
                    released.stopPlayback()
                }
            )
        }

        // 海報層：音訊（無畫面）顯示封面代替黑畫面（控制列/手勢層在其上）
        if (showPoster) {
            AsyncImage(
                model = posterUrl,
                contentDescription = stringResource(R.string.video_poster_desc),
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Fit
            )
        }

        // 觸控手勢感應層：垂直主導手勢觸發上下滑動關閉檢視器；無拖曳時觸發單擊切換控制列與左右雙擊快退/快進
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(onDismissDrag, onDismissEnd) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        var totalPan = Offset.Zero
                        var isDragging = false
                        var velocityY = 0f
                        var lastTime = System.currentTimeMillis()
                        val downPoint = down.position

                        do {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val pan = event.calculatePan()
                            val pointers = event.changes.count { it.pressed }
                            totalPan += pan

                            if (!isDragging && pointers == 1) {
                                if (abs(totalPan.y) > viewConfiguration.touchSlop &&
                                    abs(totalPan.y) > abs(totalPan.x) * 1.2f
                                ) {
                                    isDragging = true
                                    lastTime = System.currentTimeMillis()
                                    velocityY = 0f
                                    pendingSingleTapJob?.cancel()
                                    pendingSingleTapJob = null
                                }
                            }

                            if (isDragging && pointers == 1) {
                                val now = System.currentTimeMillis()
                                val dt = (now - lastTime).coerceAtLeast(1)
                                velocityY = (pan.y / dt * 1000f * 0.6f + velocityY * 0.4f).coerceIn(-6000f, 6000f)
                                lastTime = now
                                onDismissDrag(pan.y)
                                event.changes.forEach { it.consume() }
                            }
                        } while (event.changes.any { it.pressed })

                        if (isDragging) {
                            onDismissEnd(velocityY)
                        } else if (totalPan.getDistance() < viewConfiguration.touchSlop) {
                            val now = System.currentTimeMillis()
                            val isDoubleTap = (now - lastTapTime < 300) &&
                                (downPoint - lastTapPosition).getDistance() < viewConfiguration.touchSlop * 2.5f

                            if (isDoubleTap) {
                                pendingSingleTapJob?.cancel()
                                pendingSingleTapJob = null
                                lastTapTime = 0L
                                val halfWidth = size.width / 2f
                                if (downPoint.x < halfWidth) seekRelative(-10000) else seekRelative(10000)
                            } else {
                                lastTapTime = now
                                lastTapPosition = downPoint
                                pendingSingleTapJob?.cancel()
                                pendingSingleTapJob = coroutineScope.launch {
                                    delay(260)
                                    controlsVisible = !controlsVisible
                                    lastInteractionTime = System.currentTimeMillis()
                                }
                            }
                        }
                    }
                }
        )

        // 中央緩衝中指示器
        if (isBuffering) {
            CircularProgressIndicator(
                color = Color.White,
                modifier = Modifier.size(48.dp)
            )
        }
        if (playbackError) {
            Column(
                Modifier
                    .background(Color.Black.copy(alpha = .85f))
                    .padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(stringResource(R.string.video_play_failed), color = Color.White)
                Button(onClick = {
                    isPrepared = false; isBuffering = true; playbackError = false; isPlaying = true
                    retryAttempt++
                }) { Text(stringResource(R.string.video_retry)) }
                Button(onClick = { handleClose() }) { Text(stringResource(R.string.close)) }
            }
        }

        // 控制器覆蓋層（YouTube 風格平滑淡入淡出）
        AnimatedVisibility(
            visible = controlsVisible && !playbackError,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.fillMaxSize()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.42f))
            ) {
                // 1. 頂部列：關閉按鈕、狀態標題、直橫向旋轉切換
                Row(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .then(fullscreenTopBarModifier(safeInsets)),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = { handleClose() },
                            modifier = Modifier
                                .size(48.dp)
                                .background(Color.Black.copy(alpha = 0.5f), CircleShape)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = stringResource(R.string.video_fullscreen_close_desc),
                                tint = Color.White
                            )
                        }
                    }

                    // 頂部旋轉切換膠囊按鈕
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = Color.White.copy(alpha = 0.22f),
                        modifier = Modifier.clickable {
                            orientationDecided = true
                            isLandscape = !(isLandscape ?: true)
                            controlsVisible = true
                            lastInteractionTime = System.currentTimeMillis()
                        }
                    ) {
                        Row(
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.ScreenRotation,
                                contentDescription = stringResource(R.string.video_rotate_desc),
                                tint = Color.White,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(modifier = Modifier.width(5.dp))
                            Text(
                                text = stringResource(R.string.video_rotate_button),
                                color = Color.White,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }

                // 2. 中央控制組：快退 10s、播放/暫停、快進 10s
                Row(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalArrangement = Arrangement.spacedBy(28.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = { seekRelative(-10000) },
                        modifier = Modifier
                            .size(48.dp)
                            .background(Color.Black.copy(alpha = 0.5f), CircleShape)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Replay10,
                            contentDescription = stringResource(R.string.video_rewind_10_desc),
                            tint = Color.White,
                            modifier = Modifier.size(28.dp)
                        )
                    }

                    Box(
                        modifier = Modifier
                            .size(68.dp)
                            .background(Color.Black.copy(alpha = 0.65f), CircleShape)
                            .clickable {
                                val vv = vvRef ?: return@clickable
                                if (vv.isPlaying) {
                                    vv.pause()
                                    isPlaying = false
                                    VideoPlaybackManager.onPlayStopped(fullscreenPlayerId)
                                } else {
                                    VideoPlaybackManager.onPlayStarted(fullscreenPlayerId) {
                                        vvRef?.let { if (it.isPlaying) it.pause() }
                                        isPlaying = false
                                    }
                                    vv.start()
                                    hasPlayed = true
                                    isPlaying = true
                                }
                                controlsVisible = true
                                lastInteractionTime = System.currentTimeMillis()
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                            contentDescription = if (isPlaying) stringResource(R.string.video_pause_desc) else stringResource(R.string.video_play_desc),
                            tint = Color.White,
                            modifier = Modifier.size(48.dp)
                        )
                    }

                    IconButton(
                        onClick = { seekRelative(10000) },
                        modifier = Modifier
                            .size(48.dp)
                            .background(Color.Black.copy(alpha = 0.5f), CircleShape)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Forward10,
                            contentDescription = stringResource(R.string.video_forward_10_desc),
                            tint = Color.White,
                            modifier = Modifier.size(28.dp)
                        )
                    }
                }

                // 3. 底部 YouTube 風格進度條與資訊按鈕列
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .then(fullscreenBottomBarModifier(safeInsets))
                ) {
                    // 拖曳中時間預覽懸浮提示
                    if (scrubbing) {
                        val scrubMs = (scrubValue * duration).toInt()
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 6.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = Color.Black.copy(alpha = 0.85f)
                            ) {
                                Text(
                                    text = "${formatDurationMs(scrubMs)} / ${formatDurationMs(duration)}",
                                    color = Color.White,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }

                    // YouTube 紅色進度拉條
                    Slider(
                        value = (if (scrubbing) scrubValue else progress).coerceIn(0f, 1f),
                        onValueChange = {
                            scrubbing = true
                            scrubValue = it
                            lastInteractionTime = System.currentTimeMillis()
                        },
                        onValueChangeFinished = {
                            vvRef?.let { vv ->
                                val target = (scrubValue * duration).toInt()
                                runCatching { vv.seekTo(target) }
                                position = target
                            }
                            progress = scrubValue
                            scrubbing = false
                            lastInteractionTime = System.currentTimeMillis()
                            // 暫停中拖曳進度：回報新位置讓動態歌詞卡跟著跳行
                            if (!isPlaying && hasPlayed) {
                                PlaybackStateBus.update(remoteUrl, position.toLong(), duration.toLong(), false)
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(26.dp),
                        colors = SliderDefaults.colors(
                            thumbColor = MaterialTheme.colorScheme.primary,
                            activeTrackColor = MaterialTheme.colorScheme.primary,
                            inactiveTrackColor = Color.White.copy(alpha = 0.28f)
                        )
                    )

                    Spacer(modifier = Modifier.height(6.dp))

                    // 一般字級同列；小螢幕或大字級自動換行，避免擠壓控制按鈕。
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        // 左側：時間顯示 (01:23 / 03:45)
                        Text(
                            text = "${formatDurationMs(if (scrubbing) (scrubValue * duration).toInt() else position)} / ${formatDurationMs(duration)}",
                            color = Color.White,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium
                        )

                        // 右側按鈕：靜音、下載、倍速與轉向切換
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            // 靜音切換按鈕
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = Color.White.copy(alpha = 0.2f),
                                modifier = Modifier
                                    .height(48.dp)
                                    .clickable {
                                        toggleFullscreenMute()
                                    }
                            ) {
                                Row(
                                    modifier = Modifier
                                        .height(48.dp)
                                        .padding(horizontal = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = if (isMuted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                                        contentDescription = if (isMuted) stringResource(R.string.video_unmute_desc) else stringResource(R.string.video_mute_desc),
                                        tint = Color.White,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }

                            // 下載按鈕（將影片儲存到系統相簿，仿圖片檢視器）
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = Color.White.copy(alpha = 0.2f),
                                modifier = Modifier
                                    .height(48.dp)
                                    .clickable {
                                        controlsVisible = true
                                        lastInteractionTime = System.currentTimeMillis()
                                        if (isAudioOnly) {
                                            // 音訊（音樂）貼文：先選「影片版/音樂版」再匯出
                                            showAudioExportChooser = true
                                        } else {
                                            coroutineScope.launch {
                                                MediaExportManager.saveMediaToGalleryWithFeedback(
                                                    context = context,
                                                    isVideo = true,
                                                    localPath = localPath,
                                                    remoteUrl = remoteUrl,
                                                    isAudio = false
                                                )
                                            }
                                        }
                                    }
                            ) {
                                Row(
                                    modifier = Modifier
                                        .height(48.dp)
                                        .padding(horizontal = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Download,
                                        contentDescription = stringResource(R.string.video_download_desc),
                                        tint = Color.White,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = stringResource(R.string.video_download_button),
                                        color = Color.White,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                            }

                            // 倍速切換按鈕（點擊彈出倍速選單卡片）
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = if (showSpeedMenu) Color.White.copy(alpha = 0.38f) else Color.White.copy(alpha = 0.2f),
                                modifier = Modifier
                                    .height(48.dp)
                                    .clickable {
                                        showSpeedMenu = !showSpeedMenu
                                        controlsVisible = true
                                        lastInteractionTime = System.currentTimeMillis()
                                    }
                            ) {
                                Box(
                                    modifier = Modifier
                                        .height(48.dp)
                                        .padding(horizontal = 8.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = "${playbackSpeed}x",
                                        color = Color.White,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
                    }
                }

                // 4. 倍速選單（置中彈窗卡片，避免 Popup 在旋轉容器中位置偏位）
                if (showSpeedMenu) {
                    val availableSpeeds = listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f)
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black.copy(alpha = 0.5f))
                            .clickable {
                                showSpeedMenu = false
                                lastInteractionTime = System.currentTimeMillis()
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = Color(0xFF202020),
                            shadowElevation = 8.dp,
                            modifier = Modifier
                                .width(220.dp)
                                .clickable(enabled = false) {}
                        ) {
                            Column(
                                modifier = Modifier.padding(vertical = 12.dp, horizontal = 8.dp)
                            ) {
                                Text(
                                    text = stringResource(R.string.video_speed_title),
                                    color = Color.White,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 15.sp,
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .padding(horizontal = 12.dp, vertical = 6.dp)
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                availableSpeeds.forEach { speed ->
                                    val isSelected = (playbackSpeed == speed)
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(
                                                if (isSelected) Color.White.copy(alpha = 0.15f)
                                                else Color.Transparent
                                            )
                                            .clickable {
                                                applySpeed(speed)
                                                coroutineScope.launch {
                                                    PlaybackPrefs.setSpeed(context, speed)
                                                }
                                                showSpeedMenu = false
                                                lastInteractionTime = System.currentTimeMillis()
                                            }
                                            .padding(horizontal = 12.dp, vertical = 10.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = if (speed == 1.0f) stringResource(R.string.video_speed_normal) else "${speed}x",
                                            color = if (isSelected) MaterialTheme.colorScheme.primary else Color.White,
                                            fontSize = 14.sp,
                                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal
                                        )
                                        if (isSelected) {
                                            Icon(
                                                imageVector = Icons.Default.Check,
                                                contentDescription = stringResource(R.string.video_speed_selected_desc),
                                                tint = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
