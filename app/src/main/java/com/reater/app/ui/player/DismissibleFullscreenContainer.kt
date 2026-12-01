package com.reater.app.ui.player

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * 全螢幕媒體檢視器共用的上下滑動關閉手勢狀態機。
 * 收斂 MediaViewerDialog 與 InlineVideoPlayer 原本重複的阻力位移、速度門檻與回彈/關閉動畫。
 */
@Stable
class FullscreenDismissState(
    private val scope: CoroutineScope,
    private val onDismissProvider: () -> () -> Unit
) {
    var offsetY by mutableFloatStateOf(0f)
        private set

    var heightPx by mutableIntStateOf(1)
        private set

    var isSettling by mutableStateOf(false)
        private set

    val isIdle: Boolean
        get() = !isSettling && offsetY == 0f

    val dismissAlpha: Float
        get() = (1f - abs(offsetY) / heightPx.toFloat() * 1.6f).coerceIn(0f, 1f)

    val dismissScale: Float
        get() = (1f - abs(offsetY) / heightPx.toFloat() * 0.12f).coerceIn(0.88f, 1f)

    fun updateHeight(height: Int) {
        heightPx = height.coerceAtLeast(1)
    }

    fun updateDrag(delta: Float) {
        if (isSettling) return
        val resistance = 1f + abs(offsetY) / (heightPx * 0.5f).coerceAtLeast(1f)
        offsetY += delta / resistance
    }

    fun endDrag(velocityY: Float = 0f) {
        if (isSettling) return
        // 支援「向上」與「向下」滑動關閉檢視器
        val shouldDismissDown = offsetY > heightPx * 0.18f ||
            (offsetY > heightPx * 0.06f && velocityY > 1200f)
        val shouldDismissUp = offsetY < -heightPx * 0.18f ||
            (offsetY < -heightPx * 0.06f && velocityY < -1200f)
        val shouldDismiss = shouldDismissDown || shouldDismissUp

        if (!shouldDismiss && abs(offsetY) <= 0.5f) {
            offsetY = 0f
            return
        }
        isSettling = true
        scope.launch {
            try {
                val anim = Animatable(offsetY)
                if (shouldDismiss) {
                    val target = if (shouldDismissDown) heightPx.toFloat() else -heightPx.toFloat()
                    anim.animateTo(target, tween(220)) { offsetY = value }
                    onDismissProvider()()
                } else {
                    anim.animateTo(0f, spring(dampingRatio = 0.82f)) { offsetY = value }
                }
            } finally {
                isSettling = false
            }
        }
    }
}

@Composable
fun rememberFullscreenDismissState(onDismiss: () -> Unit): FullscreenDismissState {
    val scope = rememberCoroutineScope()
    val dismissCallback by rememberUpdatedState(onDismiss)
    return remember(scope) {
        FullscreenDismissState(scope = scope, onDismissProvider = { dismissCallback })
    }
}

/**
 * 將上下滑動關閉的位移／微縮／透明度變換套用至指定內容層。
 */
fun Modifier.dismissibleContentGraphicsLayer(state: FullscreenDismissState): Modifier =
    this.graphicsLayer {
        translationY = state.offsetY
        // 下滑/上滑時微微縮小，提示可放手關閉
        val s = state.dismissScale
        scaleX = s
        scaleY = s
        alpha = state.dismissAlpha
    }

/**
 * 全螢幕媒體檢視器的可上下滑動關閉容器。
 *
 * @param applyTransformToContent 為 true 時直接對容器本體套用 graphicsLayer（適用單一播放器）；
 *   為 false 時僅套用背景淡出，讓呼叫端可把 graphicsLayer 單獨套在 Pager 上而保留頂/底控制列位置。
 */
@Composable
fun DismissibleFullscreenContainer(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    applyTransformToContent: Boolean = true,
    content: @Composable BoxScope.(FullscreenDismissState) -> Unit
) {
    val state = rememberFullscreenDismissState(onDismiss = onDismiss)
    Box(
        modifier = modifier
            .fillMaxSize()
            .onSizeChanged { state.updateHeight(it.height) }
            .background(Color.Black.copy(alpha = state.dismissAlpha))
            .then(
                if (applyTransformToContent) Modifier.dismissibleContentGraphicsLayer(state)
                else Modifier
            )
    ) {
        content(state)
    }
}
