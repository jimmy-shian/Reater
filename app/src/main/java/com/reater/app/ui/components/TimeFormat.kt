package com.reater.app.ui.components

import android.content.Context
import com.reater.app.R
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

private val savedFmt = SimpleDateFormat("yyyy/M/d HH:mm", Locale.getDefault())
private val dayFmt = SimpleDateFormat("M/d", Locale.getDefault())

/** 儲存時間：sourceFetchedAt 即首次存入 Reater 的時間 */
fun formatSavedTime(context: Context, millis: Long): String {
    if (millis <= 0L) return context.getString(R.string.time_unknown)
    return context.getString(R.string.time_saved_on, savedFmt.format(Date(millis)))
}

/** 今日 00:00（local）millis */
fun startOfToday(): Long {
    return Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis
}

/** 本週一 00:00（local）millis：免費版分析僅看當週 */
fun startOfWeek(): Long {
    return Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
        set(Calendar.DAY_OF_WEEK, firstDayOfWeek)
    }.timeInMillis
}

/** 趨勢圖日標籤 yyyy-MM-dd → M/d */
fun shortDayLabel(day: String): String {
    return runCatching {
        val p = day.split("-")
        "${p[1].trimStart('0')}/${p[2].trimStart('0')}"
    }.getOrDefault(day)
}

/** 毫秒轉 mm:ss（影片／音訊播放進度用） */
fun formatDurationMs(ms: Int): String {
    if (ms <= 0) return "0:00"
    return formatDurationSeconds((ms / 1000).toLong())
}

/** 秒數轉 mm:ss（媒體下載 ETA／倒數計時用） */
fun formatDurationSeconds(seconds: Long): String {
    if (seconds <= 0L) return "0:00"
    val m = seconds / 60L
    val s = seconds % 60L
    return String.format(Locale.US, "%d:%02d", m, s)
}

/** 檔案大小（MB，供下載進度列使用） */
fun formatFileSizeMb(bytes: Long): String {
    if (bytes <= 0L) return "0 MB"
    val mb = bytes / (1024f * 1024f)
    return String.format(Locale.US, "%.1f MB", mb)
}

/** 傳輸速率（KB/s 或 MB/s，供下載進度列使用） */
fun formatTransferSpeed(speedBps: Long): String {
    if (speedBps <= 0L) return ""
    val kb = speedBps / 1024f
    return if (kb >= 1024f) {
        String.format(Locale.US, "%.1f MB/s", kb / 1024f)
    } else {
        String.format(Locale.US, "%.0f KB/s", kb)
    }
}

/** 備份／長任務 ETA 分支選擇（純邏輯：字串資源 ID + 格式參數） */
fun selectEtaFormatRes(seconds: Long): Pair<Int, LongArray> = if (seconds <= 0L) {
    R.string.backup_progress_almost_done to LongArray(0)
} else if (seconds < 60L) {
    R.string.backup_eta_seconds to longArrayOf(seconds)
} else {
    val mins = seconds / 60
    val remSec = seconds % 60
    if (remSec == 0L) R.string.backup_eta_minutes to longArrayOf(mins)
    else R.string.backup_eta_min_sec to longArrayOf(mins, remSec)
}

/** 供 UI 顯示的在地化 ETA 文字 */
fun formatEtaText(context: Context, seconds: Long): String {
    val (res, args) = selectEtaFormatRes(seconds)
    return context.getString(res, *args.toTypedArray())
}
