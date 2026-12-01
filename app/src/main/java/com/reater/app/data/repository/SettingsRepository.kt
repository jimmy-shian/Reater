package com.reater.app.data.repository

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.google.crypto.tink.Aead
import com.google.crypto.tink.KeyTemplates
import com.google.crypto.tink.aead.AeadConfig
import com.google.crypto.tink.integration.android.AndroidKeysetManager
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.nio.charset.StandardCharsets
import java.util.Base64
import javax.inject.Inject
import javax.inject.Singleton
import com.reater.app.R
import com.reater.app.ui.AvatarStorage
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val Context.dataStore by preferencesDataStore(name = "reater_settings")

@Singleton
class SettingsRepository @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val KEY_ENCRYPTED_API_KEY = stringPreferencesKey("openai_api_key_enc")
    private val KEY_BASE_URL = stringPreferencesKey("custom_base_url")
    private val KEY_SELECTED_MODEL = stringPreferencesKey("selected_ai_model")
    private val KEY_AUTO_FETCH_ENABLED = booleanPreferencesKey("auto_fetch_enabled")
    private val KEY_AI_CONSENT = booleanPreferencesKey("ai_transmission_consent")
    private val KEY_AI_ANALYZE_ON_SAVE = booleanPreferencesKey("ai_analyze_on_save")
    private val KEY_PRO_UNLOCKED = booleanPreferencesKey("pro_unlocked")
    // Pro 雙軌授權：Play 購買與離線啟用碼各自獨立，isPro = 任一為 true。
    // 舊版只有單一 pro_unlocked，每次 Play 對帳無購買就會寫 false 蓋掉啟用碼，
    // 造成「更新/重開 App 就掉 Pro」。新版 Play 只寫自己的旗標，不再清啟用碼。
    // KEY_PRO_UNLOCKED 保留為 legacy 遷移用（舊已解鎖用戶直接沿用）。
    private val KEY_PRO_PLAY = booleanPreferencesKey("pro_play_owned")
    private val KEY_PRO_LICENSED = booleanPreferencesKey("pro_licensed")
    private val KEY_PRO_EMAIL = stringPreferencesKey("pro_license_email")
    private val KEY_PRO_CODE = stringPreferencesKey("pro_license_code")
    // 外觀
    private val KEY_THEME_MODE = stringPreferencesKey("theme_mode") // system / light / dark
    private val KEY_FONT_SCALE = floatPreferencesKey("font_scale")
    // 通知：儲存後未讀提醒 / 每日回顧
    private val KEY_UNREAD_NUDGE_ENABLED = booleanPreferencesKey("unread_nudge_enabled")
    private val KEY_UNREAD_NUDGE_DELAY_MIN = intPreferencesKey("unread_nudge_delay_min")
    private val KEY_REVIEW_DIGEST_ENABLED = booleanPreferencesKey("review_digest_enabled")
    private val KEY_REVIEW_DIGEST_HOUR = intPreferencesKey("review_digest_hour")
    private val KEY_LAST_CATEGORY_ID = androidx.datastore.preferences.core.longPreferencesKey("last_selected_category_id")
    private val KEY_CUSTOM_AVATAR_ID = stringPreferencesKey("custom_avatar_id")
    private val KEY_CUSTOM_AVATAR_URI = stringPreferencesKey("custom_avatar_uri")

    // 智慧分類規則三項：
    // 1. 自動根據內文關鍵字去分類（開關，預設開）
    // 2. 根據作者名稱去分類（開關，預設開）
    // 3. 根據特定關鍵字分類到指定標籤/分類（客製化比對清單 JSON）
    private val KEY_SMART_RULE_CONTENT_KEYWORDS = booleanPreferencesKey("smart_rule_content_keywords")
    private val KEY_SMART_RULE_AUTHOR = booleanPreferencesKey("smart_rule_author")
    private val KEY_SMART_RULE_CUSTOM_KEYWORDS_JSON = stringPreferencesKey("smart_rule_custom_keywords_json")

    private val aead: Aead by lazy {
        AeadConfig.register()
        fun buildKeyset(): Aead {
            val keysetHandle = AndroidKeysetManager.Builder()
                .withSharedPref(context, "tink_keyset", "reater_key_prefs")
                .withKeyTemplate(KeyTemplates.get("AES256_GCM"))
                .withMasterKeyUri("android-keystore://reater_master_key")
                .build()
                .keysetHandle
            return keysetHandle.getPrimitive(Aead::class.java)
        }
        try {
            buildKeyset()
        } catch (_: Exception) {
            // 舊 keyset 與 Android Keystore 不一致（例如系統還原後）時重建，避免後續無法儲存新 Key
            context.getSharedPreferences("reater_key_prefs", Context.MODE_PRIVATE).edit().clear().apply()
            buildKeyset()
        }
    }

    val selectedModel: Flow<String> = context.dataStore.data.map { prefs ->
        prefs[KEY_SELECTED_MODEL] ?: ""
    }

    val customBaseUrl: Flow<String> = context.dataStore.data.map { prefs ->
        prefs[KEY_BASE_URL] ?: "https://api.openai.com/v1"
    }

    val autoFetchEnabled: Flow<Boolean> = context.dataStore.data.map { prefs ->
        prefs[KEY_AUTO_FETCH_ENABLED] ?: true
    }

    val aiTransmissionConsent: Flow<Boolean> = context.dataStore.data.map { prefs ->
        prefs[KEY_AI_CONSENT] ?: false
    }

    val aiAnalyzeOnSave: Flow<Boolean> = context.dataStore.data.map { prefs ->
        prefs[KEY_AI_ANALYZE_ON_SAVE] ?: false
    }

    val isProUnlocked: Flow<Boolean> = context.dataStore.data.map { prefs ->
        (prefs[KEY_PRO_PLAY] ?: false) ||
            (prefs[KEY_PRO_LICENSED] ?: false) ||
            (prefs[KEY_PRO_UNLOCKED] ?: false)
    }

    /** 啟用碼綁定的 Email（供 Deep Link / 除錯顯示，不影響驗證）。 */
    val proLicenseEmail: Flow<String?> = context.dataStore.data.map { prefs ->
        prefs[KEY_PRO_EMAIL]
    }

    val proLicenseCode: Flow<String?> = context.dataStore.data.map { prefs ->
        prefs[KEY_PRO_CODE]
    }

    suspend fun restoreProLicense(email: String?, code: String?) {
        context.dataStore.edit { prefs ->
            prefs[KEY_PRO_LICENSED] = true
            prefs[KEY_PRO_UNLOCKED] = true
            if (!email.isNullOrBlank()) prefs[KEY_PRO_EMAIL] = email
            if (!code.isNullOrBlank()) prefs[KEY_PRO_CODE] = code
        }
    }

    val themeMode: Flow<String> = context.dataStore.data.map { prefs ->
        prefs[KEY_THEME_MODE] ?: "system"
    }

    val fontScale: Flow<Float> = context.dataStore.data.map { prefs ->
        prefs[KEY_FONT_SCALE] ?: 1f
    }

    val unreadNudgeEnabled: Flow<Boolean> = context.dataStore.data.map { prefs ->
        prefs[KEY_UNREAD_NUDGE_ENABLED] ?: true
    }

    val unreadNudgeDelayMin: Flow<Int> = context.dataStore.data.map { prefs ->
        prefs[KEY_UNREAD_NUDGE_DELAY_MIN] ?: 10
    }

    val reviewDigestEnabled: Flow<Boolean> = context.dataStore.data.map { prefs ->
        prefs[KEY_REVIEW_DIGEST_ENABLED] ?: true
    }

    val reviewDigestHour: Flow<Int> = context.dataStore.data.map { prefs ->
        prefs[KEY_REVIEW_DIGEST_HOUR] ?: 21
    }

    val lastSelectedCategoryId: Flow<Long?> = context.dataStore.data.map { prefs ->
        prefs[KEY_LAST_CATEGORY_ID]
    }

    suspend fun setLastSelectedCategoryId(categoryId: Long?) {
        context.dataStore.edit { prefs ->
            if (categoryId != null) {
                prefs[KEY_LAST_CATEGORY_ID] = categoryId
            } else {
                prefs.remove(KEY_LAST_CATEGORY_ID)
            }
        }
    }

    val customAvatarId: Flow<String> = context.dataStore.data.map { prefs ->
        prefs[KEY_CUSTOM_AVATAR_ID] ?: "life"
    }

    val customAvatarUri: Flow<String?> = context.dataStore.data.map { prefs ->
        prefs[KEY_CUSTOM_AVATAR_URI]
    }

    // 智慧分類規則 Flow
    val smartRuleContentKeywordsEnabled: Flow<Boolean> = context.dataStore.data.map { prefs ->
        prefs[KEY_SMART_RULE_CONTENT_KEYWORDS] ?: true
    }

    val smartRuleAuthorEnabled: Flow<Boolean> = context.dataStore.data.map { prefs ->
        prefs[KEY_SMART_RULE_AUTHOR] ?: true
    }

    val smartRuleCustomKeywordsJson: Flow<String> = context.dataStore.data.map { prefs ->
        prefs[KEY_SMART_RULE_CUSTOM_KEYWORDS_JSON] ?: "[]"
    }

    suspend fun setSmartRuleContentKeywordsEnabled(enabled: Boolean) {
        context.dataStore.edit { it[KEY_SMART_RULE_CONTENT_KEYWORDS] = enabled }
    }

    suspend fun setSmartRuleAuthorEnabled(enabled: Boolean) {
        context.dataStore.edit { it[KEY_SMART_RULE_AUTHOR] = enabled }
    }

    suspend fun setSmartRuleCustomKeywordsJson(jsonString: String) {
        context.dataStore.edit { it[KEY_SMART_RULE_CUSTOM_KEYWORDS_JSON] = jsonString }
    }

    suspend fun setCustomAvatarId(id: String) {
        context.dataStore.edit { prefs ->
            prefs[KEY_CUSTOM_AVATAR_ID] = id
            prefs.remove(KEY_CUSTOM_AVATAR_URI)
        }
    }

    suspend fun setCustomAvatarUri(uri: String?) {
        val persistentPath = if (uri?.startsWith("content://") == true) {
            withContext(Dispatchers.IO) {
                val ts = System.currentTimeMillis()
                val original = AvatarStorage.saveOriginal(context, Uri.parse(uri), ts)
                    ?: error(context.getString(R.string.avatar_error_copy_failed))
                val image = AvatarStorage.decodeFile(original) ?: error(context.getString(R.string.avatar_error_read_failed))
                try {
                    AvatarStorage.saveCroppedWithTs(context, image, ts)?.also {
                        AvatarStorage.saveCropTransform(context, ts, 1f, 0f, 0f)
                    } ?: error(context.getString(R.string.avatar_error_save_failed))
                } finally { image.recycle() }
            }
        } else uri
        context.dataStore.edit { prefs ->
            if (persistentPath != null) {
                prefs[KEY_CUSTOM_AVATAR_URI] = persistentPath
            } else {
                prefs.remove(KEY_CUSTOM_AVATAR_URI)
            }
        }
    }

    suspend fun setOpenAiApiKey(apiKey: String) {
        val trimmed = apiKey.trim()
        val encryptedBase64 = withContext(Dispatchers.IO) {
            if (trimmed.isNotBlank()) {
                val ciphertext = aead.encrypt(trimmed.toByteArray(StandardCharsets.UTF_8), null)
                Base64.getEncoder().encodeToString(ciphertext)
            } else {
                ""
            }
        }
        context.dataStore.edit { prefs ->
            prefs[KEY_ENCRYPTED_API_KEY] = encryptedBase64
        }
    }

    suspend fun getOpenAiApiKey(): String? {
        val encrypted = context.dataStore.data.first()[KEY_ENCRYPTED_API_KEY]
            ?.takeIf(String::isNotBlank) ?: return null
        return withContext(Dispatchers.IO) {
            runCatching {
                val rawBytes = Base64.getDecoder().decode(encrypted)
                val decrypted = aead.decrypt(rawBytes, null)
                String(decrypted, StandardCharsets.UTF_8)
            }.getOrNull()
        }
    }

    suspend fun setCustomBaseUrl(url: String) {
        context.dataStore.edit { it[KEY_BASE_URL] = url.trim() }
    }

    suspend fun setSelectedModel(model: String) {
        context.dataStore.edit { it[KEY_SELECTED_MODEL] = model }
    }

    suspend fun setAutoFetchEnabled(enabled: Boolean) {
        context.dataStore.edit { it[KEY_AUTO_FETCH_ENABLED] = enabled }
    }

    suspend fun setAiTransmissionConsent(enabled: Boolean) {
        context.dataStore.edit { it[KEY_AI_CONSENT] = enabled }
    }

    suspend fun setAiAnalyzeOnSave(enabled: Boolean) {
        context.dataStore.edit { it[KEY_AI_ANALYZE_ON_SAVE] = enabled }
    }

    suspend fun setProEntitlementFromPlay(owned: Boolean) {
        context.dataStore.edit { it[KEY_PRO_PLAY] = owned }
    }

    /**
     * 舊版遷移：pro_unlocked=true 但新旗標皆 false（啟用碼用戶升級上來），
     * 補寫 pro_licensed=true，避免未來移除 legacy key 時掉授權。
     * App 啟動時呼叫一次即可。
     */
    suspend fun migrateLegacyProIfNeeded() {
        context.dataStore.edit { prefs ->
            val legacy = prefs[KEY_PRO_UNLOCKED] ?: false
            val play = prefs[KEY_PRO_PLAY] ?: false
            val licensed = prefs[KEY_PRO_LICENSED] ?: false
            if (legacy && !play && !licensed) {
                prefs[KEY_PRO_LICENSED] = true
            }
        }
    }

    suspend fun setThemeMode(mode: String) {
        val safe = when (mode) {
            "light", "dark" -> mode
            else -> "system"
        }
        context.dataStore.edit { it[KEY_THEME_MODE] = safe }
    }

    suspend fun setFontScale(scale: Float) {
        context.dataStore.edit { it[KEY_FONT_SCALE] = scale.coerceIn(0.85f, 1.3f) }
    }

    suspend fun setUnreadNudgeEnabled(enabled: Boolean) {
        context.dataStore.edit { it[KEY_UNREAD_NUDGE_ENABLED] = enabled }
    }

    suspend fun setUnreadNudgeDelayMin(min: Int) {
        context.dataStore.edit { it[KEY_UNREAD_NUDGE_DELAY_MIN] = min.coerceIn(1, 120) }
    }

    suspend fun setReviewDigestEnabled(enabled: Boolean) {
        context.dataStore.edit { it[KEY_REVIEW_DIGEST_ENABLED] = enabled }
    }

    suspend fun setReviewDigestHour(hour: Int) {
        context.dataStore.edit { it[KEY_REVIEW_DIGEST_HOUR] = hour.coerceIn(0, 23) }
    }

    fun verifyPasscode(code: String, email: String = ""): Boolean {
        // 新制:委派給 LicenseVerifier (HMAC 離線驗證)。
        // 舊的萬用明文密碼與 salt 雜湊已全部移除,此處不再出現任何密碼字串。
        return LicenseVerifier.verify(email, code)
    }

    suspend fun unlockProWithPasscode(code: String, email: String = ""): Boolean {
        if (verifyPasscode(code, email)) {
            val mail = LicenseVerifier.canonicalizeEmail(email)
            val normalized = LicenseVerifier.normalize(code)
            context.dataStore.edit { prefs ->
                prefs[KEY_PRO_LICENSED] = true
                prefs[KEY_PRO_UNLOCKED] = true // legacy 相容：舊版讀此 key 的裝置也認得
                if (mail != null) prefs[KEY_PRO_EMAIL] = mail
                if (normalized.isNotBlank()) prefs[KEY_PRO_CODE] = normalized
            }
            return true
        }
        return false
    }
}
