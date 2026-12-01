package com.reater.app.data.local

import android.content.Context
import android.content.SharedPreferences
import kotlinx.serialization.json.Json

/**
 * 集中封裝散落於各模組的輕量級 SharedPreferences 存取，
 * 保留既有檔名與鍵值以確保既有使用者資料完整相容。
 */

object ReviewDigestPrefs {
    private const val PREF_NAME = "reater_review_digest_state"
    private const val KEY_LAST_DIGEST_LOCAL_DATE = "last_digest_local_date"

    private fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    fun getLastDispatchedDate(context: Context): String? =
        prefs(context).getString(KEY_LAST_DIGEST_LOCAL_DATE, null)

    fun setLastDispatchedDate(context: Context, localDateIso: String) {
        prefs(context).edit().putString(KEY_LAST_DIGEST_LOCAL_DATE, localDateIso).apply()
    }
}

object AdBypassPrefs {
    private const val PREF_NAME = "yesolve_prefs"
    private const val KEY_AD_BYPASS = "yesolve_ad_bypass"
    private const val KEY_AD_BYPASS_RESET_TOKEN = "yesolve_ad_bypass_reset_token"

    private fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    fun isBypassedWithResetCheck(context: Context, resetToken: String): Boolean {
        val sp = prefs(context)
        if (resetToken.isNotEmpty() && sp.getString(KEY_AD_BYPASS_RESET_TOKEN, "") != resetToken) {
            sp.edit()
                .putBoolean(KEY_AD_BYPASS, false)
                .putString(KEY_AD_BYPASS_RESET_TOKEN, resetToken)
                .apply()
        }
        return sp.getBoolean(KEY_AD_BYPASS, false)
    }

    fun enableBypass(context: Context) {
        prefs(context).edit().putBoolean(KEY_AD_BYPASS, true).apply()
    }
}

object StudioAnnouncementPrefs {
    private const val PREF_NAME = "yesolve_announcements"
    private const val KEY_SEEN_IDS = "seen_ids"
    private const val KEY_DAILY_LAST_SHOWN = "daily_last_shown_json"

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    fun isSeen(context: Context, id: String): Boolean {
        val seen = prefs(context).getStringSet(KEY_SEEN_IDS, emptySet()) ?: emptySet()
        return id in seen
    }

    fun markSeen(context: Context, id: String) {
        val sp = prefs(context)
        val seen = sp.getStringSet(KEY_SEEN_IDS, emptySet())?.toMutableSet() ?: mutableSetOf()
        seen.add(id)
        sp.edit().putStringSet(KEY_SEEN_IDS, seen).apply()
    }

    fun getDailyLastShownDate(context: Context, id: String): String? {
        val map = parseDailyMap(prefs(context).getString(KEY_DAILY_LAST_SHOWN, null))
        return map[id]
    }

    fun markDailyShown(context: Context, id: String, localDateKey: String) {
        val sp = prefs(context)
        val map = parseDailyMap(sp.getString(KEY_DAILY_LAST_SHOWN, null)).toMutableMap()
        map[id] = localDateKey
        val serialized = map.entries.joinToString(prefix = "{", postfix = "}", separator = ",") { (k, v) ->
            "\"${escapeJson(k)}\":\"${escapeJson(v)}\""
        }
        sp.edit().putString(KEY_DAILY_LAST_SHOWN, serialized).apply()
    }

    private fun parseDailyMap(raw: String?): Map<String, String> {
        if (raw.isNullOrBlank()) return emptyMap()
        return runCatching {
            json.decodeFromString<Map<String, String>>(raw)
        }.getOrDefault(emptyMap())
    }

    private fun escapeJson(value: String): String =
        value.replace("\\", "\\\\").replace("\"", "\\\"")
}
