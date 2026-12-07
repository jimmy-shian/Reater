package com.reater.app.ui.player

import android.media.MediaPlayer
import android.net.Uri
import android.widget.VideoView
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.reater.app.R
import kotlinx.coroutines.delay
import java.io.File

/**
 * 內嵌式與全螢幕影片播放器（依循 Android 系統規範與 YouTube Mobile 播放器規範設計）
 *
 * 核心規範與設計點：
 * 1. 放大全螢幕時以真實轉向切換（Activity.requestedOrientation），直/橫向影片皆依比例完整顯示；
 *    Manifest 有 configChanges，不會重建 Activity。關閉還原進入前方向。
 * 2. 全螢幕內部提供直橫向切換按鈕，可自由在「直向全螢幕」與「橫向全螢幕」間切換。
 * 3. 安全邊界採 Compose 狀態化 insets（Dialog attach 後自動重算）：
 *    頂部貼緊狀態列，底部控制列保證位於系統導覽列之上。
 * 4. 仿 YouTube 播放體驗：
 *    - 點選畫面叫出控制列，播放中 3.5 秒自動淡出。
 *    - 中央支援：快退 10 秒、大圓形播放/暫停、快進 10 秒；左/右半部雙擊快退/快進 10 秒。
 *    - 底部高對比紫/白進度條，拖曳時顯示精確時間氣泡。
 *    - 支援 0.75x ~ 2.0x 播放倍速切換與靜音一鍵切換。
 */
@Composable
fun InlineVideoPlayer(
    remoteUrl: String,
    localPath: String = "",
    autoPlay: Boolean = false,
    /** 音訊（無畫面）來源的海報圖：緩衝中與整段播放期間顯示，看起來像影片封面 */
    posterUrl: String = "",
    /** AUDIO 媒體附帶的 metadata JSON（AudioMetaStore.encode 格式；匯出時嵌入曲名/歌手/歌詞） */
    audioMetaJson: String = "",
    modifier: Modifier = Modifier
) {
    val playerId = remember { java.util.UUID.randomUUID().toString() }
    var isPlaying by rememberSaveable(remoteUrl, localPath) { mutableStateOf(false) }
    var isBuffering by remember { mutableStateOf(true) }
    var isPrepared by remember { mutableStateOf(false) }
    var playbackError by remember { mutableStateOf(false) }
    var retryAttempt by remember { mutableIntStateOf(0) }
    var fallbackToRemote by remember(remoteUrl, localPath) { mutableStateOf(false) }
    var isFullscreen by rememberSaveable(remoteUrl, localPath) { mutableStateOf(false) }
    var fullscreenWasPlaying by rememberSaveable(remoteUrl, localPath) { mutableStateOf(false) }
    var isMuted by rememberSaveable(remoteUrl, localPath) { mutableStateOf(false) }
    var videoView by remember { mutableStateOf<VideoView?>(null) }
    var mediaPlayerRef by remember { mutableStateOf<MediaPlayer?>(null) }
    // audio-only mp4（Threads 音訊貼文等）：videoWidth 永遠為 0 → 顯示海報代替黑畫面
    var isAudioOnly by remember { mutableStateOf(false) }
    val showPoster = posterUrl.isNotBlank() && (isAudioOnly || !isPrepared)
    var position by rememberSaveable(remoteUrl, localPath) { mutableIntStateOf(0) }
    var duration by remember { mutableIntStateOf(0) }
    // 是否實際播放過：未播放過的播放器不回報暫停狀態，
    // 避免同 URL 的另一個播放中實例（清單卡↔詳情頁）被快照互相覆蓋造成歌詞卡閃爍
    var hasPlayed by remember { mutableStateOf(false) }

    // 預先取得本機影片真實尺寸（含旋轉校正）
    val fileDims = remember(localPath) { getVideoDimensions(localPath) }
    var videoWidth by remember(localPath) { mutableIntStateOf(fileDims?.first ?: 0) }
    var videoHeight by remember(localPath) { mutableIntStateOf(fileDims?.second ?: 0) }

    fun applyInlineMute(mp: MediaPlayer?, muted: Boolean) {
        runCatching {
            if (muted) mp?.setVolume(0f, 0f) else mp?.setVolume(1f, 1f)
        }
    }

    fun toggleInlinePlay() {
        val vv = videoView ?: return
        if (!isPrepared) return
        if (vv.isPlaying) {
            vv.pause()
            position = vv.currentPosition
            isPlaying = false
            VideoPlaybackManager.onPlayStopped(playerId)
        } else {
            isBuffering = false
            VideoPlaybackManager.onPlayStarted(playerId) {
                videoView?.let { if (it.isPlaying) it.pause() }
                isPlaying = false
            }
            vv.start()
            hasPlayed = true
            isPlaying = true
        }
    }

    fun toggleInlineMute() {
        isMuted = !isMuted
        applyInlineMute(mediaPlayerRef, isMuted)
    }

    // 播放中定時更新位置（同時回報 PlaybackStateBus：詳情頁動態歌詞卡同步用）
    LaunchedEffect(isPlaying, isPrepared) {
        while (isPlaying && isPrepared) {
            val vv = videoView
            if (vv != null) {
                val d = vv.duration
                val p = vv.currentPosition
                if (d > 0) {
                    duration = d
                    position = p
                }
                PlaybackStateBus.update(remoteUrl, p.toLong(), d.toLong(), true)
            }
            delay(400)
        }
    }

    // 暫停／停止時回報一次最後進度（歌詞卡凍結在當前行；從未播放過的實例不回報，
    // 以免蓋掉同一媒體正在播放中實例的快照）
    LaunchedEffect(isPlaying, isPrepared, hasPlayed) {
        if (isPrepared && !isPlaying && hasPlayed) {
            val vv = videoView
            PlaybackStateBus.update(
                remoteUrl,
                (vv?.currentPosition ?: position).toLong(),
                (vv?.duration ?: duration).toLong(),
                false
            )
        }
    }

    DisposableEffect(playerId) {
        onDispose {
            VideoPlaybackManager.unregister(playerId)
            videoView?.stopPlayback()
            videoView = null
            mediaPlayerRef = null
            PlaybackStateBus.clear(remoteUrl)
        }
    }

    // 全螢幕彈窗（自動依影片比例決定預設直或橫向，關閉自動還原直向）
    if (isFullscreen) {
        Dialog(
            onDismissRequest = { isFullscreen = false },
            properties = DialogProperties(
                usePlatformDefaultWidth = false,
                decorFitsSystemWindows = false
            )
        ) {
            fun closeFullscreen(finalPos: Int = position, finalPlaying: Boolean = isPlaying, finalMuted: Boolean = isMuted) {
                isFullscreen = false
                position = finalPos
                isMuted = finalMuted
                applyInlineMute(mediaPlayerRef, finalMuted)
                videoView?.let { vv ->
                    runCatching { vv.seekTo(finalPos) }
                    if (finalPlaying) {
                        VideoPlaybackManager.onPlayStarted(playerId) {
                            videoView?.let { if (it.isPlaying) it.pause() }
                            isPlaying = false
                        }
                        vv.start()
                        hasPlayed = true
                        isPlaying = true
                    } else {
                        if (vv.isPlaying) vv.pause()
                        isPlaying = false
                        VideoPlaybackManager.onPlayStopped(playerId)
                    }
                }
            }

            DismissibleFullscreenContainer(onDismiss = { closeFullscreen() }) { dismissState ->
                FullscreenVideoViewer(
                    remoteUrl = remoteUrl,
                    localPath = localPath,
                    startPosition = position,
                    startPlaying = fullscreenWasPlaying,
                    startMuted = isMuted,
                    initialVideoWidth = videoWidth,
                    initialVideoHeight = videoHeight,
                    // 音訊（無畫面）必須把海報帶進全螢幕，否則開全螢幕只剩黑畫面
                    posterUrl = posterUrl,
                    // 音訊 metadata（曲名/歌手/歌詞）：匯出「音樂版/影片版」時嵌入用
                    audioMetaJson = audioMetaJson,
                    onDismissDrag = dismissState::updateDrag,
                    onDismissEnd = dismissState::endDrag,
                    onClose = { finalPos, finalPlaying, finalMuted ->
                        closeFullscreen(finalPos, finalPlaying, finalMuted)
                    }
                )
            }
        }
    }

    Box(
        modifier = modifier
            .background(Color.Black)
            .clickable { toggleInlinePlay() },
        contentAlignment = Alignment.Center
    ) {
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
                            isPrepared = true
                            playbackError = false
                            isBuffering = false
                            duration = mp.duration
                            if (remoteUrl.contains("/tweet_video/", ignoreCase = true)) {
                                runCatching { mp.isLooping = true }
                            }
                            val w = mp.videoWidth
                            val h = mp.videoHeight
                            isAudioOnly = w == 0 || h == 0
                            if (fileDims == null && w > 0 && h > 0) {
                                videoWidth = w
                                videoHeight = h
                            }
                            runCatching {
                                mp.setOnVideoSizeChangedListener { _, newW, newH ->
                                    if (fileDims == null && newW > 0 && newH > 0) {
                                        videoWidth = newW
                                        videoHeight = newH
                                    }
                                }
                            }
                            applyInlineMute(mp, isMuted)
                            if (position > 0) runCatching { seekTo(position) }
                            if (autoPlay || isPlaying) {
                                VideoPlaybackManager.onPlayStarted(playerId) {
                                    videoView?.let { if (it.isPlaying) it.pause() }
                                    isPlaying = false
                                }
                                mp.start()
                                hasPlayed = true
                                isPlaying = true
                            } else {
                                if (mp.duration > 100) {
                                    runCatching { seekTo(position.coerceAtLeast(1)) }
                                }
                                isPlaying = false
                            }
                        }
                        setOnInfoListener { _, what, _ ->
                            if (what == MediaPlayer.MEDIA_INFO_BUFFERING_START && !isPrepared) {
                                isBuffering = true
                            } else if (what == MediaPlayer.MEDIA_INFO_BUFFERING_END) {
                                isBuffering = false
                            }
                            false
                        }
                        setOnCompletionListener {
                            isPlaying = false
                            position = 0
                            seekTo(0)
                            PlaybackStateBus.update(remoteUrl, 0L, duration.toLong(), false)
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
                                isBuffering = false
                                isPlaying = false
                            }
                            true
                        }
                        videoView = this
                    }
                },
                update = { vv ->
                    if (isPrepared && position > 0 && vv.currentPosition == 0 && !vv.isPlaying && isPlaying) {
                        runCatching { vv.seekTo(position) }
                    }
                },
                modifier = Modifier.fillMaxSize(),
                onRelease = { released ->
                    runCatching { position = released.currentPosition }
                    released.stopPlayback()
                }
            )
        }
        // 海報層：音訊（無畫面）或尚未 prepare 時顯示封面，避免純黑畫面
        if (showPoster) {
            AsyncImage(
                model = posterUrl,
                contentDescription = stringResource(R.string.video_poster_desc),
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Fit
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
            }
        }

        if (isBuffering && !isPrepared) {
            CircularProgressIndicator(
                color = Color.White,
                modifier = Modifier.size(48.dp)
            )
        }
        // 中央大播放鍵已移除：底部控制列左下已有播放／暫停鍵，
        // 同時顯示兩顆播放鍵屬重複（點擊畫面本身也可切換播放）。

        // 小圖底部控制列：左下播放/暫停、右下靜音
        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(start = 8.dp, end = 8.dp, bottom = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = { toggleInlinePlay() },
                modifier = Modifier
                    .size(48.dp)
                    .background(Color.Black.copy(alpha = 0.6f), CircleShape)
            ) {
                Icon(
                    imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                    contentDescription = if (isPlaying) stringResource(R.string.video_pause_desc) else stringResource(R.string.video_play_desc),
                    tint = Color.White,
                    modifier = Modifier.size(20.dp)
                )
            }
            IconButton(
                onClick = { toggleInlineMute() },
                modifier = Modifier
                    .size(48.dp)
                    .background(Color.Black.copy(alpha = 0.6f), CircleShape)
            ) {
                Icon(
                    imageVector = if (isMuted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                    contentDescription = if (isMuted) stringResource(R.string.video_unmute_desc) else stringResource(R.string.video_mute_desc),
                    tint = Color.White,
                    modifier = Modifier.size(20.dp)
                )
            }
        }

        // 放大全螢幕按鈕（右上角，點擊放大轉橫向）
        IconButton(
            onClick = {
                fullscreenWasPlaying = isPlaying
                videoView?.let { vv ->
                    position = vv.currentPosition
                    if (vv.isPlaying) {
                        vv.pause()
                    }
                }
                isPlaying = false
                VideoPlaybackManager.pauseAll()
                isFullscreen = true
            },
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(8.dp)
                .size(48.dp)
                .background(Color.Black.copy(alpha = 0.6f), CircleShape)
        ) {
            Icon(
                imageVector = Icons.Default.Fullscreen,
                contentDescription = stringResource(R.string.video_fullscreen_desc),
                tint = Color.White,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}
