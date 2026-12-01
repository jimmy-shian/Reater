package com.reater.app.ui.detail

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reater.app.R
import com.reater.app.data.local.entity.MediaEntity
import com.reater.app.data.remote.MediaDedup
import com.reater.app.domain.AudioMetaStore
import com.reater.app.ui.components.formatDurationSeconds
import com.reater.app.ui.player.PlaybackStateBus
import kotlin.math.abs

/**
 * 音訊（音樂貼文）動態歌詞卡：
 * - 播放中（卡拉OK 模式）：依 PlaybackStateBus 的播放進度，當前行淡入高亮、
 *   離開淡出，並自動捲動置中；播放時自動展開，隱藏展開／收合鈕。
 * - 未播放（靜態模式）：[mm:ss] 逐行時間軸文字，超過 8 行預設收合可展開捲動。
 * 媒體內無 AUDIO 或無歌詞時不顯示。
 */
@Composable
fun BlockAudioLyricsCard(
    media: List<MediaEntity>,
    audioMetaJsonByUrl: Map<String, String>
) {
    val audio = remember(media) { media.firstOrNull { it.kind.equals("AUDIO", true) } }
    val metaJson = audio?.let { AudioMetaStore.pickJson(audioMetaJsonByUrl, it.remoteUrl) }.orEmpty()
    val meta = remember(metaJson) { AudioMetaStore.decode(metaJson) }
    if (meta == null || meta.lyrics.isEmpty()) return

    // 播放進度同步：PlaybackStateBus（InlineVideoPlayer／FullscreenVideoViewer 每 300~400ms 回報）
    val playbackStates by PlaybackStateBus.states.collectAsState()
    val playbackKey = remember(audio) {
        MediaDedup.normalizeKey(audio?.remoteUrl.orEmpty())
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
                            text = "[${formatDurationSeconds(sec)}] ${line.text}",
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
    meta: AudioMetaStore.AudioMeta,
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
