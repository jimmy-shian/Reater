package com.reater.app.ui.settings.sections

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccessTime
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reater.app.R
import com.reater.app.ui.components.ReaterDropdownNumberInput
import com.reater.app.ui.components.ReaterDropdownOption
import com.reater.app.ui.components.ReaterDropdownPanel
import com.reater.app.ui.components.ReaterDropdownTrigger

@Composable
fun SettingsNotificationsSection(
    notifGranted: Boolean,
    onRequestNotificationPermission: () -> Unit,
    nudgeEnabled: Boolean,
    onNudgeEnabledChange: (Boolean) -> Unit,
    nudgeDelay: Int,
    onNudgeDelayChange: (Int) -> Unit,
    digestEnabled: Boolean,
    onDigestEnabledChange: (Boolean) -> Unit,
    digestHour: Int,
    onDigestHourChange: (Int) -> Unit
) {
    SettingsSectionTitle(stringResource(R.string.settings_section_notifications))
    Spacer(modifier = Modifier.height(8.dp))
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = if (notifGranted) stringResource(R.string.settings_notification_permission_granted)
            else stringResource(R.string.settings_notification_permission_denied),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.outline,
            modifier = Modifier.weight(1f)
        )
        if (!notifGranted) {
            OutlinedButton(
                onClick = onRequestNotificationPermission,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                modifier = Modifier.height(32.dp),
                shape = RoundedCornerShape(8.dp)
            ) {
                Text(stringResource(R.string.settings_notification_button_grant), style = MaterialTheme.typography.labelMedium)
            }
        }
    }

    Spacer(modifier = Modifier.height(10.dp))

    // 1. 未讀提醒區塊（重新設計專屬時間操作元件）
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp)
        ) {
            Text(
                text = stringResource(R.string.settings_notification_unread_title),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = stringResource(R.string.settings_notification_unread_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.outline
            )
        }
        Switch(
            checked = nudgeEnabled,
            onCheckedChange = onNudgeEnabledChange
        )
    }

    AnimatedVisibility(
        visible = nudgeEnabled,
        enter = expandVertically(animationSpec = tween(250, easing = FastOutSlowInEasing)) + fadeIn(),
        exit = shrinkVertically(animationSpec = tween(200, easing = FastOutSlowInEasing)) + fadeOut()
    ) {
        var delayExpanded by remember { mutableStateOf(false) }
        var customDelay by remember(nudgeEnabled) { mutableStateOf("") }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ReaterDropdownTrigger(
                expanded = delayExpanded,
                onClick = { delayExpanded = !delayExpanded },
                title = stringResource(R.string.settings_notification_delay_title),
                value = "$nudgeDelay ${stringResource(R.string.settings_notification_delay_suffix)}",
                leading = {
                    Icon(
                        Icons.Default.NotificationsActive,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            )
            ReaterDropdownPanel(expanded = delayExpanded) {
                listOf(10, 15, 30, 45, 60, 120).forEach { mins ->
                    ReaterDropdownOption(
                        text = "$mins ${stringResource(R.string.settings_notification_delay_suffix)}",
                        selected = nudgeDelay == mins,
                        onClick = {
                            onNudgeDelayChange(mins)
                            customDelay = ""
                            delayExpanded = false
                        }
                    )
                }
                ReaterDropdownNumberInput(
                    value = customDelay,
                    onValueChange = { customDelay = it },
                    label = stringResource(R.string.settings_notification_delay_custom_label),
                    suffix = stringResource(R.string.settings_notification_delay_suffix),
                    hint = stringResource(R.string.settings_notification_delay_hint),
                    onApply = {
                        customDelay.toIntOrNull()?.let {
                            onNudgeDelayChange(it)
                            delayExpanded = false
                        }
                    }
                )
            }
        }
    }

    Spacer(modifier = Modifier.height(14.dp))

    // 2. 每日回顧區塊（重新設計專屬時間操作元件）
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp)
        ) {
            Text(
                text = stringResource(R.string.settings_notification_daily_title),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = stringResource(R.string.settings_notification_daily_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.outline
            )
        }
        Switch(
            checked = digestEnabled,
            onCheckedChange = onDigestEnabledChange
        )
    }

    AnimatedVisibility(
        visible = digestEnabled,
        enter = expandVertically(animationSpec = tween(250, easing = FastOutSlowInEasing)) + fadeIn(),
        exit = shrinkVertically(animationSpec = tween(200, easing = FastOutSlowInEasing)) + fadeOut()
    ) {
        val periodLabel = when (digestHour) {
            in 5..10 -> stringResource(R.string.settings_notification_daily_period_morning)
            in 11..13 -> stringResource(R.string.settings_notification_daily_period_noon)
            in 14..17 -> stringResource(R.string.settings_notification_daily_period_afternoon)
            in 18..22 -> stringResource(R.string.settings_notification_daily_period_evening)
            else -> stringResource(R.string.settings_notification_daily_period_late_night)
        }
        var timeExpanded by remember { mutableStateOf(false) }
        var customHour by remember(digestEnabled) { mutableStateOf("") }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ReaterDropdownTrigger(
                expanded = timeExpanded,
                onClick = { timeExpanded = !timeExpanded },
                title = stringResource(R.string.settings_notification_daily_push_time_title),
                value = String.format("%02d:00", digestHour),
                leading = {
                    Icon(
                        Icons.Default.AccessTime,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                },
                badge = {
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.8f)
                    ) {
                        Text(
                            text = periodLabel,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
            )
            ReaterDropdownPanel(expanded = timeExpanded) {
                listOf(
                    8 to "08:00 晨讀",
                    12 to "12:00 午間",
                    18 to "18:00 下班",
                    21 to "21:00 晚間",
                    23 to "23:00 睡前"
                ).forEach { (hr, label) ->
                    ReaterDropdownOption(
                        text = label,
                        selected = digestHour == hr,
                        onClick = {
                            onDigestHourChange(hr)
                            customHour = ""
                            timeExpanded = false
                        }
                    )
                }
                ReaterDropdownNumberInput(
                    value = customHour,
                    onValueChange = { customHour = it },
                    label = stringResource(R.string.settings_notification_daily_custom_hour_label),
                    suffix = stringResource(R.string.settings_notification_daily_custom_hour_suffix),
                    hint = stringResource(R.string.settings_notification_daily_custom_hour_hint),
                    onApply = {
                        customHour.toIntOrNull()?.let {
                            onDigestHourChange(it)
                            timeExpanded = false
                        }
                    }
                )
            }
        }
    }
}
