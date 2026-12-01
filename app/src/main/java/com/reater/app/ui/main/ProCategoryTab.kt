package com.reater.app.ui.main

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.reater.app.R
import com.reater.app.data.local.entity.CategoryEntity
import com.reater.app.data.local.entity.ItemDetail
import com.reater.app.data.local.entity.SavedCollectionEntity
import com.reater.app.domain.CollectionRule
import com.reater.app.domain.CustomKeywordRule
import com.reater.app.domain.OnDeviceClassifier
import com.reater.app.ui.components.CategoryDragHandle
import com.reater.app.ui.components.CategoryIcon
import com.reater.app.ui.components.EditCustomKeywordRuleDialog
import com.reater.app.ui.feed.ProUnlockCard
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.Collections

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProCategoryTabContent(
    categories: List<CategoryEntity>,
    isPro: Boolean,
    onAddCategoryClick: () -> Unit,
    collections: List<SavedCollectionEntity> = emptyList(),
    allItems: List<ItemDetail> = emptyList(),
    onOpenUnlock: () -> Unit,
    onEditCategory: (CategoryEntity) -> Unit,
    onMoveCategory: (CategoryEntity, Int) -> Unit,
    onReorderCategories: (List<CategoryEntity>) -> Unit = {},
    onUpdateRule: (SavedCollectionEntity, CollectionRule) -> Unit = { _, _ -> },
    onSaveCollection: (SavedCollectionEntity, String, String, CollectionRule) -> Unit = { _, _, _, _ -> },
    onDeleteCollection: ((SavedCollectionEntity) -> Unit)? = null,
    contentKeywordsRuleEnabled: Boolean = true,
    onToggleContentKeywordsRule: (Boolean) -> Unit = {},
    authorRuleEnabled: Boolean = true,
    onToggleAuthorRule: (Boolean) -> Unit = {},
    customKeywordRules: List<CustomKeywordRule> = emptyList(),
    onSaveCustomKeywordRule: (CustomKeywordRule) -> Unit = {},
    onDeleteCustomKeywordRule: (String) -> Unit = {},
    onApplySmartClassification: () -> Unit = {}
) {
    var editingCustomRule by remember { mutableStateOf<CustomKeywordRule?>(null) }
    var showAddCustomRuleDialog by remember { mutableStateOf(false) }

    var orderedCategories by remember(categories) { mutableStateOf(categories) }
    var draggingCategoryId by remember { mutableStateOf<Long?>(null) }
    var dragOffsetY by remember { mutableFloatStateOf(0f) }
    var settleJob by remember { mutableStateOf<Job?>(null) }
    val coroutineScope = rememberCoroutineScope()
    val density = LocalDensity.current
    val itemSpacingPx = remember(density) { with(density) { 10.dp.toPx() } }
    var measuredItemHeightPx by remember(density) { mutableFloatStateOf(with(density) { 42.dp.toPx() }) }
    val slotPitchPx = measuredItemHeightPx + itemSpacingPx

    fun settleDrag() {
        settleJob?.cancel()
        val residual = dragOffsetY
        if (residual == 0f) {
            draggingCategoryId = null
            settleJob = null
            return
        }
        settleJob = coroutineScope.launch {
            animate(initialValue = residual, targetValue = 0f, animationSpec = tween(150)) { value, _ ->
                dragOffsetY = value
            }
            draggingCategoryId = null
            dragOffsetY = 0f
        }
    }

    LaunchedEffect(categories) {
        if (draggingCategoryId == null) {
            orderedCategories = categories
        }
    }

    if (showAddCustomRuleDialog) {
        EditCustomKeywordRuleDialog(
            initialRule = null,
            categories = categories,
            onDismiss = { showAddCustomRuleDialog = false },
            onSave = { newRule ->
                onSaveCustomKeywordRule(newRule)
                showAddCustomRuleDialog = false
            }
        )
    }

    editingCustomRule?.let { rule ->
        EditCustomKeywordRuleDialog(
            initialRule = rule,
            categories = categories,
            onDismiss = { editingCustomRule = null },
            onSave = { updatedRule ->
                onSaveCustomKeywordRule(updatedRule)
                editingCustomRule = null
            },
            onDelete = { ruleId ->
                onDeleteCustomKeywordRule(ruleId)
                editingCustomRule = null
            }
        )
    }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Text(stringResource(R.string.main_category_management), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(
                if (isPro) stringResource(R.string.main_category_count_summary, categories.size)
                else stringResource(R.string.main_category_free_limit_summary, categories.count { !it.isDefault }, OnDeviceClassifier.FREE_CUSTOM_CATEGORY_LIMIT),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(4.dp))
            OutlinedButton(onClick = onAddCategoryClick, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.main_category_add_new)) }
        }
        items(orderedCategories, key = { "category_${it.id}" }) { category ->
            val isDragging = draggingCategoryId == category.id
            val dragScale by animateFloatAsState(
                targetValue = if (isDragging) 1.03f else 1f,
                animationSpec = tween(150),
                label = "categoryDragScale"
            )
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(42.dp)
                    .zIndex(if (isDragging) 10f else 1f)
                    .graphicsLayer {
                        if (isDragging) {
                            translationY = dragOffsetY
                        }
                        scaleX = dragScale
                        scaleY = dragScale
                    },
                shape = RoundedCornerShape(10.dp),
                elevation = CardDefaults.cardElevation(defaultElevation = if (isDragging) 8.dp else 1.dp),
                border = if (isDragging) BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary) else null
            ) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .height(42.dp)
                        .padding(start = 10.dp, end = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CategoryDragHandle(
                        id = category.id,
                        modifier = Modifier.size(32.dp),
                        onDragStart = {
                            settleJob?.cancel()
                            settleJob = null
                            draggingCategoryId = category.id
                            dragOffsetY = 0f
                        },
                        onDrag = { deltaY ->
                            dragOffsetY += deltaY
                            var currentIndex = orderedCategories.indexOfFirst { it.id == category.id }
                            while (currentIndex != -1 && dragOffsetY > slotPitchPx / 2f && currentIndex < orderedCategories.lastIndex) {
                                val mutable = orderedCategories.toMutableList()
                                Collections.swap(mutable, currentIndex, currentIndex + 1)
                                orderedCategories = mutable
                                dragOffsetY -= slotPitchPx
                                currentIndex += 1
                            }
                            while (currentIndex != -1 && dragOffsetY < -slotPitchPx / 2f && currentIndex > 0) {
                                val mutable = orderedCategories.toMutableList()
                                Collections.swap(mutable, currentIndex, currentIndex - 1)
                                orderedCategories = mutable
                                dragOffsetY += slotPitchPx
                                currentIndex -= 1
                            }
                            if (currentIndex == 0 && dragOffsetY < 0f) dragOffsetY = 0f
                            if (currentIndex == orderedCategories.lastIndex && dragOffsetY > 0f) dragOffsetY = 0f
                        },
                        onDragEnd = {
                            if (orderedCategories != categories) {
                                onReorderCategories(orderedCategories)
                            }
                            settleDrag()
                        },
                        onDragCancel = {
                            if (orderedCategories != categories) {
                                onReorderCategories(orderedCategories)
                            }
                            settleDrag()
                        },
                        onAccessibilityMove = { direction ->
                            val currentIndex = orderedCategories.indexOfFirst { it.id == category.id }
                            val target = currentIndex + direction
                            if (currentIndex != -1 && target in orderedCategories.indices) {
                                val mutable = orderedCategories.toMutableList()
                                Collections.swap(mutable, currentIndex, target)
                                orderedCategories = mutable
                                onReorderCategories(mutable)
                            }
                        }
                    )
                    Spacer(Modifier.width(4.dp))
                    CategoryIcon(category, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = category.name,
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    IconButton(
                        onClick = { onEditCategory(category) },
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(Icons.Default.Edit, stringResource(R.string.main_category_edit), modifier = Modifier.size(16.dp))
                    }
                }
            }
        }

        item {
            Spacer(Modifier.height(8.dp))
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(R.string.main_smart_rules_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(
                    stringResource(R.string.main_smart_rules_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        if (!isPro) {
            item {
                ProUnlockCard(onUnlockClick = onOpenUnlock)
            }
        }

        // 規則 1：自動根據內文關鍵字去分類（開關）
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = if (contentKeywordsRuleEnabled) 0.45f else 0.22f)
                )
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f),
                        modifier = Modifier.size(38.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                painter = painterResource(R.drawable.ic_rule_filter),
                                contentDescription = null,
                                modifier = Modifier.size(20.dp),
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    }

                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.main_smart_rule_keyword_title),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = stringResource(R.string.main_smart_rule_keyword_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    Switch(
                        checked = contentKeywordsRuleEnabled,
                        onCheckedChange = { if (isPro) onToggleContentKeywordsRule(it) else onOpenUnlock() }
                    )
                }
            }
        }

        // 規則 2：根據作者名稱去分類（開關）
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = if (authorRuleEnabled) 0.45f else 0.22f)
                )
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f),
                        modifier = Modifier.size(38.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                painter = painterResource(R.drawable.ic_rule_sparkles),
                                contentDescription = null,
                                modifier = Modifier.size(20.dp),
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    }

                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.main_smart_rule_author_title),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = stringResource(R.string.main_smart_rule_author_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    Switch(
                        checked = authorRuleEnabled,
                        onCheckedChange = { if (isPro) onToggleAuthorRule(it) else onOpenUnlock() }
                    )
                }
            }
        }

        // 規則 3：根據特定關鍵字分類到指定標籤/分類（客製化輸入比對）
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                )
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = stringResource(R.string.main_smart_rule_custom_title),
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold
                                )
                                Surface(
                                    shape = RoundedCornerShape(4.dp),
                                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.15f)
                                ) {
                                    Text(
                                        text = stringResource(R.string.main_smart_rule_custom_priority),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                            }
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = stringResource(R.string.main_smart_rule_custom_desc),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    // 規則清單
                    if (customKeywordRules.isEmpty()) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.5f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = stringResource(R.string.main_smart_rule_custom_empty),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.outline,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                            )
                        }
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            customKeywordRules.forEach { rule ->
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = MaterialTheme.colorScheme.surface,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            if (isPro) editingCustomRule = rule
                                            else onOpenUnlock()
                                        }
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 10.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        // 1:1 左側：比對文字（單行超過用"..."）
                                        Surface(
                                            modifier = Modifier.weight(1f),
                                            shape = RoundedCornerShape(6.dp),
                                            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)
                                        ) {
                                            Text(
                                                text = "「${rule.keyword}」",
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.Bold,
                                                color = MaterialTheme.colorScheme.primary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                            )
                                        }

                                        Text(
                                            text = "➔",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.outline
                                        )

                                        // 1:1 右側：目標分類（使用原本的分類圖示，單行超過用"..."）
                                        Surface(
                                            modifier = Modifier.weight(1f),
                                            shape = RoundedCornerShape(6.dp),
                                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f)
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                            ) {
                                                val cat = categories.firstOrNull { it.id == rule.targetCategoryId }
                                                if (cat != null) {
                                                    CategoryIcon(cat, modifier = Modifier.size(16.dp))
                                                    Spacer(Modifier.width(6.dp))
                                                    Text(
                                                        text = cat.name,
                                                        style = MaterialTheme.typography.labelMedium,
                                                        fontWeight = FontWeight.Medium,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                        modifier = Modifier.weight(1f, fill = false)
                                                    )
                                                } else {
                                                    Text(
                                                        text = rule.targetCategoryName.ifBlank { stringResource(R.string.main_smart_rule_target_category_fallback) },
                                                        style = MaterialTheme.typography.labelMedium,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                        modifier = Modifier.weight(1f, fill = false)
                                                    )
                                                }
                                                if (rule.targetTagName.isNotBlank()) {
                                                    Spacer(Modifier.width(4.dp))
                                                    Text(
                                                        text = "(${rule.targetTagName})",
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                }
                                            }
                                        }

                                        IconButton(
                                            onClick = {
                                                if (isPro) editingCustomRule = rule
                                                else onOpenUnlock()
                                            },
                                            modifier = Modifier.size(28.dp)
                                        ) {
                                            Icon(Icons.Default.Edit, contentDescription = stringResource(R.string.icon_gallery_edit), modifier = Modifier.size(16.dp))
                                        }
                                        IconButton(
                                            onClick = {
                                                if (isPro) onDeleteCustomKeywordRule(rule.id)
                                                else onOpenUnlock()
                                            },
                                            modifier = Modifier.size(28.dp)
                                        ) {
                                            Icon(
                                                Icons.Default.DeleteOutline,
                                                contentDescription = stringResource(R.string.delete),
                                                modifier = Modifier.size(16.dp),
                                                tint = MaterialTheme.colorScheme.error
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // ＋ 新增特定關鍵字比對按鈕
                    OutlinedButton(
                        onClick = {
                            if (isPro) showAddCustomRuleDialog = true
                            else onOpenUnlock()
                        },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.main_smart_rule_add_rule))
                    }
                }
            }
        }

        // 重新套用智慧分類按鈕
        item {
            Button(
                onClick = onApplySmartClassification,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(10.dp)
            ) {
                Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.main_smart_rule_reapply_hint))
            }
        }
    }
}
