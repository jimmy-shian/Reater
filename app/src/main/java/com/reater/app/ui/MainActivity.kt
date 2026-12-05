package com.reater.app.ui

import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.hilt.navigation.compose.hiltViewModel
import com.reater.app.data.remote.StudioAnnouncement
import com.reater.app.data.remote.StudioAnnouncementClient
import com.reater.app.notify.NotifyCenter
import com.reater.app.ui.main.MainScreen
import com.reater.app.ui.main.MainViewModel
import com.reater.app.ui.theme.LocalReaterExtendedColors
import com.reater.app.ui.theme.ReaterTheme
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.MutableStateFlow

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // Pro 一鍵開通 Deep Link：冷啟動時先收下，Compose 端 LaunchedEffect 會自動驗證解鎖
        parseProUnlock(intent?.data)?.let { proDeepLinkFlow.value = it }
        val openId = intent?.getLongExtra(NotifyCenter.EXTRA_OPEN_ITEM_ID, -1L) ?: -1L
        if (openId > 0) {
            pendingOpenItemIdFlow.value = openId
        }
        setContent {
            MainThemedScreen()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        // singleTask 熱啟動（App 已在前景）：同樣丟進 Flow，Compose 端會接著處理
        parseProUnlock(intent.data)?.let { proDeepLinkFlow.value = it }
        val openId = intent.getLongExtra(NotifyCenter.EXTRA_OPEN_ITEM_ID, -1L)
        if (openId > 0) {
            pendingOpenItemIdFlow.value = openId
        }
    }

    data class ProUnlockDeepLink(val email: String, val code: String)

    companion object {
        /** 待處理的一鍵開通連結（冷/熱啟動共用，Compose 消費後清 null）。 */
        val proDeepLinkFlow = MutableStateFlow<ProUnlockDeepLink?>(null)

        /** 待跳轉並開啟詳細檢視的文章 ID（點擊通知時傳入）。 */
        val pendingOpenItemIdFlow = MutableStateFlow<Long?>(null)

        /**
         * 解析 reater://pro-unlock?email=..&code=..（code 也接受 key 別名）
         * 與 https://reater.app/pro-unlock?email=..&code=.. 備用格式。
         */
        fun parseProUnlock(uri: Uri?): ProUnlockDeepLink? {
            if (uri == null) return null
            val scheme = uri.scheme?.lowercase() ?: return null
            val host = uri.host?.lowercase()
            val path = uri.path.orEmpty()
            val isCustom = scheme == "reater" && host == "pro-unlock"
            val isLegacyHttps = scheme == "https" && host == "reater.app" &&
                path.startsWith("/pro-unlock")
            val isStudioHttps = scheme == "https" && host == "home.yesolve-studio.workers.dev" &&
                path.startsWith("/api/reater/pro-unlock")
            if (!isCustom && !isLegacyHttps && !isStudioHttps) return null
            val email = uri.getQueryParameter("email")?.trim().orEmpty()
            val code = (uri.getQueryParameter("code") ?: uri.getQueryParameter("key"))?.trim().orEmpty()
            if (email.isBlank() || code.isBlank()) return null
            return ProUnlockDeepLink(email = email, code = code)
        }
    }
}

@Composable
private fun MainThemedScreen(
    viewModel: MainViewModel = hiltViewModel()
) {
    val themeMode by viewModel.themeMode.collectAsState()
    val fontScale by viewModel.fontScale.collectAsState()
    ReaterTheme(themeMode = themeMode, fontScale = fontScale) {
        // 系統列跟隨深淺：以 enableEdgeToEdge 動態切換透明系統列與圖示明暗，
        // 由根畫面背景色自然延伸至邊緣，不再手動呼叫已淘汰的 statusBarColor / navigationBarColor
        val context = LocalContext.current
        val isDark = LocalReaterExtendedColors.current.isDark
        DisposableEffect(isDark) {
            val activity = context as? ComponentActivity
            if (activity != null) {
                val barStyle = if (isDark) {
                    SystemBarStyle.dark(Color.TRANSPARENT)
                } else {
                    SystemBarStyle.light(
                        Color.TRANSPARENT,
                        Color.TRANSPARENT
                    )
                }
                activity.enableEdgeToEdge(
                    statusBarStyle = barStyle,
                    navigationBarStyle = barStyle
                )
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    activity.window.isNavigationBarContrastEnforced = false
                }
            }
            onDispose {}
        }
        var showSplashAd by remember { mutableStateOf(true) }
        var activeAnnouncement by remember {
            mutableStateOf<StudioAnnouncement?>(null)
        }
        LaunchedEffect(Unit) {
            activeAnnouncement = StudioAnnouncementClient.fetchActiveAnnouncement(context)
        }
        Box(modifier = Modifier.fillMaxSize()) {
            MainScreen(viewModel = viewModel)
            if (!showSplashAd) {
                activeAnnouncement?.let { notice ->
                    StudioAnnouncementOverlay(
                        announcement = notice,
                        onDismiss = {
                            StudioAnnouncementClient.markDismissed(context, notice)
                            activeAnnouncement = null
                        }
                    )
                }
            }
            if (showSplashAd) {
                SplashAdOverlay(onDismiss = { showSplashAd = false })
            }
        }
    }
}
