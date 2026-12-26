package top.yogiczy.mytv.ui

import androidx.annotation.IntRange
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.consumeAsFlow
import kotlinx.coroutines.flow.debounce
import top.yogiczy.mytv.data.entities.VodPlaybackRequest
import top.yogiczy.mytv.ui.screens.leanback.components.LeanbackPadding
import top.yogiczy.mytv.ui.screens.leanback.home.LeanbackHomeNavState
import top.yogiczy.mytv.ui.screens.leanback.home.LeanbackHomeScreen
import top.yogiczy.mytv.ui.screens.leanback.LeanbackSplashOverlay
import top.yogiczy.mytv.ui.screens.leanback.rememberSplashVisible
import top.yogiczy.mytv.ui.screens.leanback.main.LeanbackMainScreen
import top.yogiczy.mytv.ui.screens.leanback.toast.LeanbackToastScreen
import top.yogiczy.mytv.ui.screens.leanback.toast.LeanbackToastState

@Composable
fun LeanbackApp(
    modifier: Modifier = Modifier,
    onBackPressed: () -> Unit = {},
) {
    val doubleBackPressedExitState = rememberLeanbackDoubleBackPressedExitState()

    // 首屏为豆瓣海报墙；进入「直播」时切换到原有的直播播放器界面（复用 MainContent 播放链路）
    var isLiveVisible by remember { mutableStateOf(false) }

    // 点播线路播放：把播放请求（含分集与断点位置）交给直播界面的播放器后立即切过去
    var pendingVodPlayback by remember { mutableStateOf<VodPlaybackRequest?>(null) }

    // 本次进入播放界面是「从首页点播」还是「用户主动看直播」：
    // 决定退出点播后回到哪里 —— 从首页来的必须回首页（详情页/搜索页），绝不默认回落到直播画面
    var vodFromHome by remember { mutableStateOf(false) }

    // 首页导航状态提升到这里持有：点播退出返回首页时仍停留在原来的详情页/搜索页
    val homeNavState = remember { LeanbackHomeNavState() }

    LeanbackToastScreen()

    // 启动占位层：首屏（海报墙/直播源）就绪前显示 Logo + 「正在加载」，消除进入 Compose 后的一瞬黑屏
    val splashVisible = rememberSplashVisible()

    Box(modifier = modifier) {
        if (isLiveVisible) {
            // 直播界面返回键交还给首页海报墙，不直接退出应用
            LeanbackMainScreen(
                modifier = Modifier.fillMaxSize(),
                pendingVodPlayback = pendingVodPlayback,
                onPendingVodPlaybackConsumed = { pendingVodPlayback = null },
                onBackPressed = { isLiveVisible = false },
                // 点播退出（返回键 / 失败页「返回详情」）后：从首页来的回首页，否则留在这里恢复直播
                vodExitToHome = vodFromHome,
                onExitVodToHome = { isLiveVisible = false },
            )
        } else {
            LeanbackHomeScreen(
                modifier = Modifier.fillMaxSize(),
                navState = homeNavState,
                onOpenLive = {
                    // 用户主动进入直播：此时退出点播应回到直播，而不是首页
                    vodFromHome = false
                    isLiveVisible = true
                },
                onPlayVod = { request ->
                    if (request.playUrl.isNotBlank()) {
                        vodFromHome = true
                        pendingVodPlayback = request
                        isLiveVisible = true
                    } else {
                        // 播放请求没有地址时不吞掉：明确告知线路不可用，避免「点了没反应」
                        LeanbackToastState.I.showToast("该线路暂无可用剧集/直链，请换一条线路")
                    }
                },
                onBackPressed = {
                    if (doubleBackPressedExitState.allowExit) {
                        onBackPressed()
                    } else {
                        doubleBackPressedExitState.backPress()
                        // 退出应用需要二次确认，避免误触
                        LeanbackToastState.I.showToast("再按一次退出应用")
                    }
                },
            )
        }

        // 占位层始终盖在最上，首屏就绪后自动淡出
        LeanbackSplashOverlay(visible = splashVisible)
    }
}


/**
 * 退出应用二次确认
 */
class LeanbackDoubleBackPressedExitState internal constructor(
    @IntRange(from = 0)
    private val resetSeconds: Int,
) {
    private var _allowExit by mutableStateOf(false)
    val allowExit get() = _allowExit

    fun backPress() {
        _allowExit = true
        channel.trySend(resetSeconds)
    }

    private val channel = Channel<Int>(Channel.CONFLATED)

    @OptIn(FlowPreview::class)
    suspend fun observe() {
        channel.consumeAsFlow()
            .debounce { it.toLong() * 1000 }
            .collect { _allowExit = false }
    }
}

/**
 * 退出应用二次确认状态
 */
@Composable
fun rememberLeanbackDoubleBackPressedExitState(@IntRange(from = 0) resetSeconds: Int = 2) =
    remember { LeanbackDoubleBackPressedExitState(resetSeconds = resetSeconds) }
        .also { LaunchedEffect(it) { it.observe() } }

val LeanbackParentPadding = PaddingValues(vertical = 12.dp, horizontal = 24.dp)

@Composable
fun rememberLeanbackChildPadding(direction: LayoutDirection = LocalLayoutDirection.current) =
    remember {
        LeanbackPadding(
            start = LeanbackParentPadding.calculateStartPadding(direction) + 8.dp,
            top = LeanbackParentPadding.calculateTopPadding(),
            end = LeanbackParentPadding.calculateEndPadding(direction) + 8.dp,
            bottom = LeanbackParentPadding.calculateBottomPadding()
        )
    }
