package com.reater.app.data.local

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.first

private val Context.videoPrefsDataStore by preferencesDataStore(name = "video_playback_prefs")

/**
 * 影片播放偏好設定（DataStore 持久化播放倍速）。
 */
object PlaybackPrefs {
    private val KEY_SPEED = floatPreferencesKey("video_playback_speed")

    suspend fun getSpeed(context: Context): Float {
        return runCatching {
            context.videoPrefsDataStore.data.first()[KEY_SPEED] ?: 1.0f
        }.getOrDefault(1.0f)
    }

    suspend fun setSpeed(context: Context, speed: Float) {
        runCatching {
            context.videoPrefsDataStore.edit { prefs ->
                prefs[KEY_SPEED] = speed
            }
        }
    }
}
