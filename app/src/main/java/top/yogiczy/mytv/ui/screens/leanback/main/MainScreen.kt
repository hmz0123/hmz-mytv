package top.yogiczy.mytv.ui.screens.leanback.main

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewmodel.compose.viewModel
import top.yogiczy.mytv.data.entities.VodPlaybackRequest
import top.yogiczy.mytv.ui.screens.leanback.main.components.LeanbackMainContent

@Composable
fun LeanbackMainScreen(
    modifier: Modifier = Modifier,
    onBackPressed: () -> Unit = {},
    pendingVodPlayback: VodPlaybackRequest? = null,
    onPendingVodPlaybackConsumed: () -> Unit = {},
    /** 点播是否来自首页：true 时退出点播回首页（详情页），false 时恢复直播 */
    vodExitToHome: Boolean = false,
    onExitVodToHome: () -> Unit = {},
    mainViewModel: LeanbackMainViewModel = viewModel(),
) {
    val uiState by mainViewModel.uiState.collectAsState()

    // 启动阶段不加载直播源、也不叠加任何提示文案，
    // 屏幕上只保留播放器与原有界面元素；源加载仅在用户进入选台/快捷面板或换台时按需触发
    LeanbackMainContent(
        modifier = modifier,
        iptvGroupList = uiState.iptvGroupList,
        epgList = uiState.epgList,
        onRequestIptvSource = mainViewModel::loadIptvSource,
        onRequestIptvSourceRefresh = mainViewModel::refreshIptvSource,
        onBackPressed = onBackPressed,
        pendingVodPlayback = pendingVodPlayback,
        onPendingVodPlaybackConsumed = onPendingVodPlaybackConsumed,
        vodExitToHome = vodExitToHome,
        onExitVodToHome = onExitVodToHome,
    )
}
