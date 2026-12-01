package com.reater.app.ui.settings.sections

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reater.app.R
import com.reater.app.ui.components.AnimatedDropdownPopup
import kotlin.math.roundToInt

@Composable
fun SettingsAiServiceSection(
    aiExpanded: Boolean,
    imeVisible: Boolean,
    onHeaderClick: () -> Unit,
    apiKeyInput: String,
    onApiKeyChange: (String) -> Unit,
    hasSavedApiKey: Boolean,
    showApiKey: Boolean,
    onToggleShowApiKey: () -> Unit,
    baseUrlInput: String,
    onBaseUrlChange: (String) -> Unit,
    modelInput: String,
    onModelInputChange: (String) -> Unit,
    currentModel: String,
    availableModels: List<String>,
    showModelDropdown: Boolean,
    onShowModelDropdownChange: (Boolean) -> Unit,
    onSelectModel: (String) -> Unit,
    aiConsent: Boolean,
    onAiConsentChange: (Boolean) -> Unit,
    aiAnalyzeOnSave: Boolean,
    onAiAnalyzeOnSaveChange: (Boolean) -> Unit,
    onKeyboardDone: () -> Unit,
    onCardPositioned: (Int) -> Unit,
    onApiKeyFieldPositioned: (LayoutCoordinates) -> Unit,
    onBaseUrlFieldPositioned: (LayoutCoordinates) -> Unit,
    onModelFieldPositioned: (LayoutCoordinates) -> Unit,
    onModelBoxRootY: (Int) -> Unit,
    onModelFieldFocusChanged: (Boolean) -> Unit
) {
    val keyConfigured = apiKeyInput.isNotBlank() || hasSavedApiKey
    val providerLabel = if (baseUrlInput.contains("openai.com")) "OpenAI" else stringResource(R.string.settings_ai_provider_custom)
    val modelLabel = if (modelInput.isNotBlank()) modelInput else stringResource(R.string.settings_ai_model_not_specified)
    val keyStatusText = if (keyConfigured) stringResource(R.string.settings_ai_key_configured) else stringResource(R.string.settings_ai_key_not_configured)

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .onGloballyPositioned { onCardPositioned(it.positionInRoot().y.roundToInt()) },
        shape = RoundedCornerShape(10.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
        ),
        border = BorderStroke(
            1.dp,
            if (aiExpanded) MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)
            else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
        )
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { onHeaderClick() }
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    SettingsSectionTitle("AI 服務 (BYOK)")
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "$providerLabel · $modelLabel ($keyStatusText)",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.outline,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                val arrowRotation by animateFloatAsState(
                    targetValue = if (aiExpanded) 180f else 0f,
                    animationSpec = tween(250),
                    label = "aiArrow"
                )
                Icon(
                    imageVector = Icons.Default.KeyboardArrowDown,
                    contentDescription = if (aiExpanded) stringResource(R.string.settings_ai_expand_desc) else stringResource(R.string.settings_ai_collapse_desc),
                    modifier = Modifier.graphicsLayer { rotationZ = arrowRotation },
                    tint = MaterialTheme.colorScheme.outline
                )
            }

            AnimatedVisibility(
                visible = aiExpanded,
                enter = expandVertically(tween(250)) + fadeIn(tween(250)),
                exit = shrinkVertically(tween(200)) + fadeOut(tween(200))
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp)
                ) {
                    Text(
                        text = "API Key",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Medium
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    OutlinedTextField(
                        value = apiKeyInput,
                        onValueChange = onApiKeyChange,
                        placeholder = {
                            Text(
                                text = if (hasSavedApiKey) "•••••••••••••••• (已保存)" else "sk-...",
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        visualTransformation = if (showApiKey) VisualTransformation.None else PasswordVisualTransformation('•'),
                        trailingIcon = {
                            if (apiKeyInput.isNotEmpty()) {
                                IconButton(onClick = onToggleShowApiKey) {
                                    Icon(
                                        imageVector = if (showApiKey) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                        contentDescription = if (showApiKey) "隱藏 API Key" else "顯示 API Key",
                                        tint = MaterialTheme.colorScheme.outline
                                    )
                                }
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 56.dp)
                            .onGloballyPositioned(onApiKeyFieldPositioned),
                        shape = RoundedCornerShape(8.dp),
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Password,
                            imeAction = ImeAction.Done
                        ),
                        keyboardActions = KeyboardActions(onDone = { onKeyboardDone() }),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = MaterialTheme.colorScheme.surface,
                            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.25f),
                            focusedBorderColor = MaterialTheme.colorScheme.primary,
                            unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                        )
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    Text(
                        text = "API Base URL",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Medium
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    OutlinedTextField(
                        value = baseUrlInput,
                        onValueChange = onBaseUrlChange,
                        placeholder = {
                            Text(
                                "https://api.openai.com/v1",
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 56.dp)
                            .onGloballyPositioned(onBaseUrlFieldPositioned),
                        shape = RoundedCornerShape(8.dp),
                        singleLine = false,
                        minLines = 1,
                        maxLines = 3,
                        textStyle = MaterialTheme.typography.bodyMedium,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { onKeyboardDone() }),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = MaterialTheme.colorScheme.surface,
                            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.25f),
                            focusedBorderColor = MaterialTheme.colorScheme.primary,
                            unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                        )
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    Text(
                        text = "Model ID",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Medium
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .onGloballyPositioned { coords ->
                                onModelBoxRootY(coords.positionInRoot().y.roundToInt())
                            }
                    ) {
                        OutlinedTextField(
                            value = modelInput,
                            onValueChange = onModelInputChange,
                            placeholder = {
                                Text(
                                    stringResource(R.string.settings_ai_model_id_hint),
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis
                                )
                            },
                            trailingIcon = {
                                IconButton(
                                    enabled = availableModels.isNotEmpty(),
                                    onClick = { onShowModelDropdownChange(!showModelDropdown) }
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.ArrowDropDown,
                                        contentDescription = stringResource(R.string.settings_ai_fetch_models),
                                        tint = MaterialTheme.colorScheme.outline
                                    )
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 56.dp)
                                .onGloballyPositioned(onModelFieldPositioned)
                                .onFocusChanged { onModelFieldFocusChanged(it.isFocused) },
                            shape = RoundedCornerShape(8.dp),
                            singleLine = false,
                            minLines = 1,
                            maxLines = 3,
                            textStyle = MaterialTheme.typography.bodyMedium,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                            keyboardActions = KeyboardActions(onDone = {
                                onShowModelDropdownChange(false)
                                onKeyboardDone()
                            }),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedContainerColor = MaterialTheme.colorScheme.surface,
                                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.25f),
                                focusedBorderColor = MaterialTheme.colorScheme.primary,
                                unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                            )
                        )
                        val configuration = LocalConfiguration.current
                        val modelListMaxHeight = (configuration.screenHeightDp * 0.55f).dp.coerceIn(240.dp, 440.dp)
                        // 比對規則：
                        // - 預設以「整段輸入」在型號字串中比對（等同 %關鍵字% 子字串包含，不分大小寫）
                        // - 僅允許以空白 " " 切分關鍵字；多段關鍵字各自整串比對後取 OR
                        val modelQuery = modelInput.trim()
                        val filteredModels = if (modelQuery.isBlank()) {
                            availableModels
                        } else {
                            val tokens = modelQuery.split(' ').map { it.trim() }.filter { it.isNotEmpty() }
                            if (tokens.size <= 1) {
                                availableModels.filter { it.contains(modelQuery, ignoreCase = true) }
                            } else {
                                availableModels.filter { model -> tokens.any { model.contains(it, ignoreCase = true) } }
                            }
                        }
                        AnimatedDropdownPopup(
                            expanded = showModelDropdown,
                            onDismiss = { onShowModelDropdownChange(false) },
                            focusable = false,
                            maxHeight = modelListMaxHeight
                        ) {
                            if (filteredModels.isEmpty()) {
                                Text(
                                    text = if (availableModels.isEmpty()) {
                                        stringResource(R.string.settings_ai_no_models)
                                    } else {
                                        stringResource(R.string.settings_ai_no_matching_models, modelQuery)
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.outline,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 14.dp, vertical = 10.dp)
                                )
                            } else {
                                filteredModels.forEachIndexed { index, modelId ->
                                    val isCurrent = modelId == currentModel
                                    if (index > 0) {
                                        // 每一項之間以分隔線做出視覺區隔
                                        HorizontalDivider(
                                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f),
                                            modifier = Modifier.padding(horizontal = 10.dp)
                                        )
                                    }
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .background(
                                                if (isCurrent) {
                                                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                                                } else {
                                                    MaterialTheme.colorScheme.surface
                                                }
                                            )
                                            .clickable { onSelectModel(modelId) }
                                            .padding(horizontal = 14.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        // 名稱換行完整顯示（同輸入框樣式），不做單行截斷
                                        Text(
                                            text = modelId,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = if (isCurrent) {
                                                MaterialTheme.colorScheme.onPrimaryContainer
                                            } else {
                                                MaterialTheme.colorScheme.onSurface
                                            },
                                            modifier = Modifier.weight(1f)
                                        )
                                        if (isCurrent) {
                                            Spacer(modifier = Modifier.width(8.dp))
                                            Icon(
                                                imageVector = Icons.Default.Check,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(6.dp))
                            .clickable { onAiConsentChange(!aiConsent) }
                    ) {
                        Checkbox(
                            checked = aiConsent,
                            onCheckedChange = onAiConsentChange
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = stringResource(R.string.settings_ai_allow_transfer),
                            style = MaterialTheme.typography.bodySmall,
                            lineHeight = 16.sp,
                            modifier = Modifier.weight(1f)
                        )
                    }

                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(6.dp))
                            .clickable { onAiAnalyzeOnSaveChange(!aiAnalyzeOnSave) }
                    ) {
                        Checkbox(
                            checked = aiAnalyzeOnSave,
                            onCheckedChange = onAiAnalyzeOnSaveChange
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.settings_ai_auto_analyze_on_save),
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = stringResource(R.string.settings_ai_auto_analyze_desc),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.outline
                            )
                        }
                    }
                }
            }
        }
    }
}
