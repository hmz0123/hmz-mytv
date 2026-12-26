package top.yogiczy.mytv.ui.screens.leanback

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import top.yogiczy.mytv.R

/**
 * 启动占位层：进 Compose 后、首屏（豆瓣海报墙/直播源）真正渲染完成前，
 * 显示「Logo + 应用名 + 正在加载」，避免系统启动窗口消失后又出现一瞬黑屏。
 *
 * 与 windowBackground 启动图层配合：系统层先画出静态 Logo，这里用淡入承接、
 * 首屏就绪后整体淡出，让「点击图标 → 内容出现」全程都有可感知的反馈。
 */
@Composable
fun LeanbackSplashOverlay(
    visible: Boolean,
    modifier: Modifier = Modifier,
) {
    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = fadeIn(tween(120)),
        exit = fadeOut(tween(320)),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Image(
                    painter = painterResource(R.drawable.splash_logo),
                    contentDescription = "我的电视",
                    modifier = Modifier.size(120.dp),
                )
                Spacer(modifier = Modifier.height(24.dp))
                Text(
                    text = "我的电视",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Spacer(modifier = Modifier.height(12.dp))
                CircularProgressIndicator(
                    modifier = Modifier.size(28.dp),
                    color = MaterialTheme.colorScheme.primary,
                    strokeWidth = 3.dp,
                )
                Spacer(modifier = Modifier.height(16.dp))
                Text(
                    text = "正在加载…",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/**
 * 首屏就绪判定：最短展示一小段时间（保证不会一闪而过），并至少等待一帧布局完成，
 * 随后置为 false 让占位层淡出。真实内容在占位层下方同步渲染，淡出后自然显露。
 */
@Composable
fun rememberSplashVisible(minDurationMs: Long = 600): Boolean {
    var visible by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) {
        // 先保证启动画面至少可见 minDurationMs，避免「刚画上就立刻消失」的闪烁
        delay(minDurationMs)
        visible = false
    }
    return visible
}
