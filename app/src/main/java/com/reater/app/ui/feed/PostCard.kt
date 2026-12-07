package com.reater.app.ui.feed

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.MarkEmailRead
import androidx.compose.material.icons.filled.MarkEmailUnread
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.reater.app.R
import com.reater.app.data.local.entity.CategoryEntity
import com.reater.app.data.local.entity.ItemDetail
import com.reater.app.domain.TextAttachmentStore
import com.reater.app.ui.AvatarIcons
import com.reater.app.ui.components.LinkifiedText
import com.reater.app.ui.components.CopyableTextBlock
import com.reater.app.ui.components.formatSavedTime
import com.reater.app.ui.player.InlineVideoPlayer
import com.reater.app.ui.player.VideoPlaybackManager
import java.io.File

/**
 * 格式化單一貼文分享文字：
 * "網址 我的說明摘要 or AI摘要"
 * 網址一律去除 ?xmt= / ?slof= 等追蹤參數後再輸出。
 */
fun formatPostShareText(itemDetail: ItemDetail): String {
    val url = com.reater.app.domain.UrlParser.stripTrackingParams(itemDetail.item.canonicalUrl)
    val summary = itemDetail.manualSummary.ifBlank { itemDetail.manualNote }.trim()
    return if (summary.isNotBlank()) "$url $summary" else url
}

@Composable
fun PostCard(
    itemDetail: ItemDetail,
    categories: List<CategoryEntity>,
    onClick: () -> Unit,
    onToggleRead: () -> Unit,
    onToggleFavorite: () -> Unit,
    onDelete: () -> Unit
) {
    val context = LocalContext.current
    val category = categories.firstOrNull { it.id == itemDetail.userEdit?.categoryId }
    val firstMedia = itemDetail.media.firstOrNull()
    val textAttachment = remember(itemDetail.item.rawJsonMin) {
        TextAttachmentStore.read(itemDetail.item.rawJsonMin)
    }
    var showMenu by remember { mutableStateOf(false) }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable {
                VideoPlaybackManager.pauseAll()
                onClick()
            },
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        ),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            // Header Row: 左側讀取狀態選單 + 作者/分類，右側操作按鈕
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 4.dp)
                ) {
                    // 左上方已/未讀狀態選單（未讀：選取標籤背景+強調字；已讀：次級容器背景+次要字）
                    Box {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(
                                    if (!itemDetail.isRead) MaterialTheme.colorScheme.primaryContainer
                                    else MaterialTheme.colorScheme.surfaceVariant
                                )
                                .clickable { showMenu = true }
                                .padding(horizontal = 6.dp, vertical = 3.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(
                                        if (!itemDetail.isRead) MaterialTheme.colorScheme.primary
                                        else MaterialTheme.colorScheme.outline
                                    )
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = if (!itemDetail.isRead) stringResource(R.string.post_card_status_unread) else stringResource(R.string.post_card_status_read),
                                fontSize = 11.sp,
                                fontWeight = if (!itemDetail.isRead) FontWeight.Bold else FontWeight.Medium,
                                color = if (!itemDetail.isRead) MaterialTheme.colorScheme.onPrimaryContainer
                                else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        DropdownMenu(
                            expanded = showMenu,
                            onDismissRequest = { showMenu = false }
                        ) {
                            DropdownMenuItem(
                                text = {
                                    Text(if (itemDetail.isRead) stringResource(R.string.post_card_action_mark_unread) else stringResource(R.string.post_card_action_mark_read))
                                },
                                leadingIcon = {
                                    Icon(
                                        imageVector = if (itemDetail.isRead) Icons.Default.MarkEmailUnread else Icons.Default.MarkEmailRead,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                },
                                onClick = {
                                    showMenu = false
                                    onToggleRead()
                                }
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.post_card_action_copy_url_summary)) },
                                leadingIcon = {
                                    Icon(
                                        Icons.Default.ContentCopy,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                },
                                onClick = {
                                    showMenu = false
                                    val shareText = formatPostShareText(itemDetail)
                                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    clipboard.setPrimaryClip(ClipData.newPlainText("Reater Share", shareText))
                                    Toast.makeText(context, context.getString(R.string.post_card_toast_copied_url_summary), Toast.LENGTH_SHORT).show()
                                }
                            )
                        }
                    }

                    Spacer(modifier = Modifier.width(8.dp))

                    Text(
                        text = "@${itemDetail.item.authorHandle.ifBlank { "threads_user" }}",
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        softWrap = false,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (itemDetail.item.authorVerified) {
                        Spacer(modifier = Modifier.width(4.dp))
                        Icon(
                            Icons.Default.Verified,
                            contentDescription = "Verified",
                            tint = Color(0xFF1DA1F2),
                            modifier = Modifier.size(14.dp)
                        )
                    }
                    if (category != null) {
                        Spacer(modifier = Modifier.width(8.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(6.dp))
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        ) {
                            Icon(
                                painter = painterResource(id = AvatarIcons.getDrawableRes(category.avatarIcon)),
                                contentDescription = null,
                                modifier = Modifier.size(13.dp),
                                tint = Color.Unspecified
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = category.name,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    // 一鍵複製分享單一網址 ("網址: 摘要")
                    IconButton(
                        onClick = {
                            val shareText = formatPostShareText(itemDetail)
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            clipboard.setPrimaryClip(ClipData.newPlainText("Reater Share", shareText))
                            Toast.makeText(context, context.getString(R.string.post_card_toast_copied_post), Toast.LENGTH_SHORT).show()
                        },
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Share,
                            contentDescription = stringResource(R.string.post_card_accessibility_copy_share),
                            tint = MaterialTheme.colorScheme.outline,
                            modifier = Modifier.size(17.dp)
                        )
                    }

                    // Open in external browser（去除追蹤參數後再開啟）
                    IconButton(
                        onClick = {
                            runCatching {
                                val url = com.reater.app.domain.UrlParser.stripTrackingParams(itemDetail.item.canonicalUrl)
                                if (url.isNotBlank()) {
                                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
                                    context.startActivity(intent)
                                }
                            }
                        },
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                            contentDescription = stringResource(R.string.post_card_accessibility_open_external),
                            tint = MaterialTheme.colorScheme.outline,
                            modifier = Modifier.size(17.dp)
                        )
                    }

                    // Favorite Toggle
                    IconButton(
                        onClick = onToggleFavorite,
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            imageVector = if (itemDetail.isFavorite) Icons.Default.Bookmark else Icons.Default.BookmarkBorder,
                            contentDescription = stringResource(R.string.post_card_accessibility_favorite),
                            tint = if (itemDetail.isFavorite) Color(0xFFFFB300) else MaterialTheme.colorScheme.outline,
                            modifier = Modifier.size(18.dp)
                        )
                    }

                    // Move to Trash
                    IconButton(
                        onClick = onDelete,
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.DeleteOutline,
                            contentDescription = stringResource(R.string.post_card_accessibility_trash),
                            tint = MaterialTheme.colorScheme.outline,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Body Text — 點內文即展開詳情（像 Threads）；URL 仍可點擊外部跳轉
            val emptyBodyText = stringResource(R.string.post_card_empty_body)
            val postInlineStickers = remember(itemDetail.item.rawJsonMin) {
                com.reater.app.domain.InlineStickerStore.readPostStickers(itemDetail.item.rawJsonMin)
            }
            LinkifiedText(
                text = remember(itemDetail.displayBody) {
                    itemDetail.displayBody.trim()
                        .replace(Regex("\n{3,}"), "\n\n")
                        .ifBlank { emptyBodyText }
                },
                fontSize = 14.sp,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
                softWrap = true,
                lineHeight = 20.sp,
                color = MaterialTheme.colorScheme.onSurface,
                inlineStickers = postInlineStickers,
                modifier = Modifier.fillMaxWidth(),
                onNeutralClick = onClick
            )

            if (textAttachment.isNotBlank()) {
                Spacer(modifier = Modifier.height(8.dp))
                CopyableTextBlock(
                    text = textAttachment,
                    label = stringResource(R.string.post_card_label_text_attachment),
                    modifier = Modifier.fillMaxWidth()
                )
            }

            // 未展開卡片：圖片縮圖 + 影片直接顯示播放器；點圖片/影片/內文皆展開詳情
            if (firstMedia != null) {
                Spacer(modifier = Modifier.height(10.dp))
                if (firstMedia.kind.equals("IMAGE", ignoreCase = true)) {
                    val imageSource = if (firstMedia.localPath.isNotBlank() && File(firstMedia.localPath).exists()) {
                        File(firstMedia.localPath)
                    } else {
                        firstMedia.remoteUrl
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(180.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                            .clickable(onClick = onClick)
                    ) {
                        AsyncImage(
                            model = imageSource,
                            imageLoader = com.reater.app.ui.player.rememberMediaImageLoader(),
                            contentDescription = "Post Media",
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Crop
                        )
                    }
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(200.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color.Black)
                    ) {
                        InlineVideoPlayer(
                            remoteUrl = firstMedia.remoteUrl,
                            localPath = firstMedia.localPath,
                            autoPlay = false,
                            // 音訊（無畫面）：以同篇封面圖當海報
                            posterUrl = if (firstMedia.kind.equals("AUDIO", ignoreCase = true)) {
                                itemDetail.media.firstOrNull { it.kind.equals("IMAGE", ignoreCase = true) }
                                    ?.let { if (it.localPath.isNotBlank() && File(it.localPath).exists()) it.localPath else it.remoteUrl }
                                    .orEmpty()
                            } else "",
                            // 音訊 metadata（曲名/歌手/歌詞）：全螢幕匯出用
                            audioMetaJson = remember(itemDetail.item.rawJsonMin) {
                                com.reater.app.domain.AudioMetaStore.toJsonUrlMap(itemDetail.item.rawJsonMin)
                            }.let { map ->
                                if (firstMedia.kind.equals("AUDIO", ignoreCase = true)) {
                                    com.reater.app.domain.AudioMetaStore.pickJson(map, firstMedia.remoteUrl)
                                } else ""
                            },
                            modifier = Modifier.fillMaxSize()
                        )
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopStart)
                                .padding(8.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(Color.Black.copy(alpha = 0.6f))
                                .clickable {
                                    VideoPlaybackManager.pauseAll()
                                    onClick()
                                }
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Text(stringResource(R.string.post_card_button_detail), fontSize = 11.sp, color = Color.White, maxLines = 1)
                        }
                    }
                }
            }

            if (itemDetail.manualSummary.isNotBlank()) {
                Spacer(modifier = Modifier.height(8.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f), RoundedCornerShape(6.dp))
                        .padding(8.dp)
                ) {
                    Text(
                        text = "✨ AI 摘要: ${itemDetail.manualSummary}",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (itemDetail.manualNote.isNotBlank()) {
                Spacer(modifier = Modifier.height(6.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.4f), RoundedCornerShape(6.dp))
                        .padding(8.dp)
                ) {
                    Text(
                        text = stringResource(R.string.post_card_label_note, itemDetail.manualNote),
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onTertiaryContainer,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (itemDetail.comments.isNotEmpty()) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = stringResource(R.string.post_card_label_comments, itemDetail.comments.size),
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            // 儲存時間記錄
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = formatSavedTime(LocalContext.current, itemDetail.item.sourceFetchedAt),
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
