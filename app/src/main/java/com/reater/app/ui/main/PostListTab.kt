package com.reater.app.ui.main

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reater.app.data.local.entity.CategoryEntity
import com.reater.app.data.local.entity.ItemDetail
import com.reater.app.domain.UrlParser
import com.reater.app.ui.components.CategoryFilterBar
import com.reater.app.ui.feed.PostCard

@Composable
fun PostListTab(
    posts: List<ItemDetail>,
    categories: List<CategoryEntity>,
    emptyMessage: String,
    onSelectDetail: (ItemDetail) -> Unit,
    onToggleRead: (ItemDetail) -> Unit,
    onToggleFavorite: (ItemDetail) -> Unit,
    onDelete: (ItemDetail) -> Unit,
    selectedFilter: Long? = null,
    onFilterSelect: (Long?) -> Unit = {},
    /** 平台篩選："ALL" | UrlParser.PLATFORM_THREADS | PLATFORM_INSTAGRAM | PLATFORM_X */
    selectedPlatform: String = "ALL",
    onPlatformSelect: (String) -> Unit = {},
    platformCounts: Map<String, Int>? = null,
    active: Boolean = true
) {
    // 依據本分頁文章清單獨立計算各平台數量（完全獨立，不與其他分頁混雜）
    val tabPlatformCounts = remember(posts, platformCounts) {
        platformCounts ?: mapOf(
            "ALL" to posts.size,
            UrlParser.PLATFORM_THREADS to posts.count { it.item.platform == UrlParser.PLATFORM_THREADS },
            UrlParser.PLATFORM_INSTAGRAM to posts.count { it.item.platform == UrlParser.PLATFORM_INSTAGRAM },
            UrlParser.PLATFORM_X to posts.count { it.item.platform == UrlParser.PLATFORM_X },
            UrlParser.PLATFORM_FACEBOOK to posts.count { it.item.platform == UrlParser.PLATFORM_FACEBOOK },
            UrlParser.PLATFORM_YOUTUBE to posts.count { it.item.platform == UrlParser.PLATFORM_YOUTUBE }
        )
    }

    // 當此分頁中選取的平台數量歸零時，該分頁自動退回 "ALL"，不影響其他分頁
    LaunchedEffect(tabPlatformCounts, selectedPlatform) {
        if (selectedPlatform != "ALL" && (tabPlatformCounts[selectedPlatform] ?: 0) == 0) {
            onPlatformSelect("ALL")
        }
    }

    // 雙重篩選第一層：平台（全部 / Threads / IG / X）
    val platformFiltered = if (selectedPlatform == "ALL") posts
    else posts.filter { it.item.platform == selectedPlatform }
    val filtered = platformFiltered.filter { detail ->
        when (selectedFilter) {
            null -> true
            -1L -> detail.userEdit?.categoryId == null
            else -> detail.userEdit?.categoryId == selectedFilter
        }
    }
    Column(Modifier.fillMaxSize()) {
        CategoryFilterBar(
            categories = categories,
            selectedId = selectedFilter,
            counts = platformFiltered.groupingBy { it.userEdit?.categoryId ?: -1L }.eachCount(),
            totalCount = platformFiltered.size,
            onSelect = onFilterSelect,
            selectedPlatform = selectedPlatform,
            onPlatformSelect = onPlatformSelect,
            platformCounts = tabPlatformCounts,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
            active = active
        )
        if (filtered.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(32.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = emptyMessage,
                    color = MaterialTheme.colorScheme.outline,
                    fontSize = 15.sp,
                    lineHeight = 22.sp,
                    textAlign = TextAlign.Center
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                items(filtered, key = { it.item.id }) { itemDetail ->
                    PostCard(
                        itemDetail = itemDetail,
                        categories = categories,
                        onClick = { onSelectDetail(itemDetail) },
                        onToggleRead = { onToggleRead(itemDetail) },
                        onToggleFavorite = { onToggleFavorite(itemDetail) },
                        onDelete = { onDelete(itemDetail) }
                    )
                }
            }
        }
    }
}
