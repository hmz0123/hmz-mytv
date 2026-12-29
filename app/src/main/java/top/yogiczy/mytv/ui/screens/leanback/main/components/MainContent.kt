package top.yogiczy.mytv.ui.screens.leanback.main.components

import android.view.KeyEvent
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.launch
import top.yogiczy.mytv.data.entities.EpgList
import top.yogiczy.mytv.data.entities.EpgList.Companion.currentProgrammes
import top.yogiczy.mytv.data.entities.IptvGroupList
import top.yogiczy.mytv.data.entities.IptvGroupList.Companion.iptvIdx
import top.yogiczy.mytv.data.entities.IptvGroupList.Companion.iptvList
import top.yogiczy.mytv.data.entities.VodPlaybackRequest
import top.yogiczy.mytv.data.repositories.FileCacheRepository
import top.yogiczy.mytv.data.utils.Constants
import top.yogiczy.mytv.ui.screens.leanback.classicpanel.LeanbackClassicPanelScreen
import top.yogiczy.mytv.ui.screens.leanback.components.LeanbackConfirmDialog
import top.yogiczy.mytv.ui.screens.leanback.components.LeanbackVisible
import top.yogiczy.mytv.ui.screens.leanback.monitor.LeanbackMonitorScreen
import top.yogiczy.mytv.ui.screens.leanback.panel.LeanbackPanelChannelNoSelectScreen
import top.yogiczy.mytv.ui.screens.leanback.panel.LeanbackPanelChannelListScreen
import top.yogiczy.mytv.ui.screens.leanback.panel.LeanbackPanelDateTimeScreen
import top.yogiczy.mytv.ui.screens.leanback.panel.LeanbackPanelScreen
import top.yogiczy.mytv.ui.screens.leanback.panel.LeanbackPanelTempScreen
import top.yogiczy.mytv.ui.screens.leanback.panel.rememberLeanbackPanelChannelNoSelectState
import top.yogiczy.mytv.ui.screens.leanback.quickpanel.LeanbackQuickPanelScreen
import top.yogiczy.mytv.ui.screens.leanback.settings.LeanbackSettingsScreen
import top.yogiczy.mytv.ui.screens.leanback.settings.LeanbackSettingsViewModel
import top.yogiczy.mytv.ui.screens.leanback.toast.LeanbackToastState
import top.yogiczy.mytv.ui.screens.leanback.update.LeanbackUpdateScreen
import top.yogiczy.mytv.ui.screens.leanback.video.LeanbackVideoScreen
import top.yogiczy.mytv.ui.screens.leanback.video.rememberLeanbackVideoPlayerState
import top.yogiczy.mytv.ui.screens.leanback.vod.LeanbackVodEpisodePanel
import top.yogiczy.mytv.ui.screens.leanback.vod.LeanbackVodPanNoticePanel
import top.yogiczy.mytv.ui.screens.leanback.vod.LeanbackVodPlaybackFailedPanel
import top.yogiczy.mytv.ui.screens.leanback.vod.LeanbackVodSearchScreen
import top.yogiczy.mytv.ui.screens.leanback.vod.LeanbackVodSeekBarOverlay
import top.yogiczy.mytv.ui.screens.leanback.vod.LeanbackVodSeekInputOverlay
import top.yogiczy.mytv.ui.utils.SP
import top.yogiczy.mytv.ui.utils.HttpServer
import top.yogiczy.mytv.ui.utils.handleLeanbackDragGestures
import top.yogiczy.mytv.ui.utils.handleLeanbackKeyEvents
import top.yogiczy.mytv.utils.ApkInstaller

@Composable
fun LeanbackMainContent(
    modifier: Modifier = Modifier,
    onBackPressed: () -> Unit = {},
    iptvGroupList: IptvGroupList = IptvGroupList(),
    epgList: EpgList = EpgList(),
    onRequestIptvSource: () -> Unit = {},
    pendingVodPlayback: VodPlaybackRequest? = null,
    onPendingVodPlaybackConsumed: () -> Unit = {},
    /** 点播是否来自首页：true 时退出点播回首页详情页，false 时恢复直播画面 */
    vodExitToHome: Boolean = false,
    onExitVodToHome: () -> Unit = {},
    settingsViewModel: LeanbackSettingsViewModel = viewModel(),
) {
    val configuration = LocalConfiguration.current
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    val videoPlayerState = rememberLeanbackVideoPlayerState(
        defaultAspectRatioProvider = {
            when (settingsViewModel.videoPlayerAspectRatio) {
                SP.VideoPlayerAspectRatio.ORIGINAL -> null
                SP.VideoPlayerAspectRatio.SIXTEEN_NINE -> 16f / 9f
                SP.VideoPlayerAspectRatio.FOUR_THREE -> 4f / 3f
                SP.VideoPlayerAspectRatio.AUTO -> {
                    configuration.screenHeightDp.toFloat() / configuration.screenWidthDp.toFloat()
                }
            }
        }
    )
    val mainContentState = rememberLeanbackMainContentState(
        videoPlayerState = videoPlayerState,
        iptvGroupList = iptvGroupList,
    )
    val panelChannelNoSelectState = rememberLeanbackPanelChannelNoSelectState(
        onChannelNoConfirm = {
            val channelNo = it.toInt() - 1

            if (channelNo in iptvGroupList.iptvList.indices) {
                mainContentState.changeCurrentIptv(iptvGroupList.iptvList[channelNo])
            }
        }
    )

    // 用户打开选台/快捷面板/全部频道列表时若还没有直播源数据，按需触发一次异步加载（不阻塞界面）
    LaunchedEffect(
        mainContentState.isPanelVisible,
        mainContentState.isQuickPanelVisible,
        mainContentState.isChannelListVisible,
    ) {
        if ((mainContentState.isPanelVisible
                    || mainContentState.isQuickPanelVisible
                    || mainContentState.isChannelListVisible)
            && iptvGroupList.iptvList.isEmpty()
        ) {
            onRequestIptvSource()
        }
    }

    // 从首页点播详情/搜索确认后：用同一个播放器起播点播，进入点播态（键位与直播隔离）
    LaunchedEffect(pendingVodPlayback) {
        val request = pendingVodPlayback ?: return@LaunchedEffect
        mainContentState.playVod(request)
        onPendingVodPlaybackConsumed()
    }

    val focusRequester = remember { FocusRequester() }

    /**
     * 退出点播并按来源返回
     * 从首页点播进来的：不回落到直播，直接交还上层退回详情页/搜索页；
     * 从直播界面点播进来的：恢复直播画面。
     */
    fun exitVodToOrigin() {
        mainContentState.exitVodPlayback(restoreLive = !vodExitToHome)
        if (vodExitToHome) {
            onExitVodToHome()
        } else if (iptvGroupList.iptvList.isEmpty()) {
            // 退出点播后直播间可能是空的（启动零网络直接看点播），补一次按需加载
            onRequestIptvSource()
        }
    }
    // 焦点恢复：只在「遮挡界面关闭」的时机请求一次焦点，
    // 取代原先 while(true)+delay(100) 的无限轮询（每秒 10 次 requestFocus 会持续唤醒主线程，
    // 还会抢走新出现的可聚焦节点，是遥控器「要点两次」的常见根因）
    LaunchedEffect(
        mainContentState.isPanelVisible,
        mainContentState.isSettingsVisible,
        mainContentState.isQuickPanelVisible,
        mainContentState.isVodSearchVisible,
        mainContentState.isVodPanelVisible,
        mainContentState.isChannelListVisible,
        // 点播失败面板出现/关闭时同样要处理焦点：面板关闭后焦点必须回到播放器，否则遥控器失效
        mainContentState.isVodPlayback,
        mainContentState.isVodPlaybackFailed,
        // 网盘说明面板同理：关闭（换线/返回）后焦点要回到播放器
        mainContentState.vodPanBlockedRequest,
        panelChannelNoSelectState.channelNo,
        HttpServer.pendingInstallApkPath,
    ) {
        if (mainContentState.isPanelVisible
            || mainContentState.isSettingsVisible
            || mainContentState.isQuickPanelVisible
            || mainContentState.isVodSearchVisible
            || mainContentState.isVodPanelVisible
            || mainContentState.isVodPlaybackFailed
            || mainContentState.vodPanBlockedRequest != null
            || mainContentState.isChannelListVisible
            || panelChannelNoSelectState.channelNo.isNotEmpty()
            || HttpServer.pendingInstallApkPath != null
        ) {
            return@LaunchedEffect
        }

        // 等一帧，让刚关闭的界面先释放焦点，再请求，避免同帧竞争
        withFrameNanos { }
        runCatching { focusRequester.requestFocus() }
    }

    LeanbackBackPressHandledArea(
        modifier = modifier,
        onBackPressed = {
            // 返回键层级：APK 安装确认 → 数字跳转输入 → 网盘说明面板 → 点播选集面板 → 退出点播（回首页详情页 / 恢复直播）
            // → 直播各面板 → 直播态首次呼出频道列表（方便换台）→ 频道列表态再按退回点播首页（海报墙）
            when {
                HttpServer.pendingInstallApkPath != null -> {
                    HttpServer.clearPendingInstall()
                    LeanbackToastState.I.showToast("已取消安装")
                }

                mainContentState.vodSeekInput.isNotEmpty() -> {
                    mainContentState.cancelVodSeekInput()
                }

                mainContentState.vodPanBlockedRequest != null -> {
                    mainContentState.dismissVodPanNotice()
                    exitVodToOrigin()
                }

                mainContentState.isVodPanelVisible -> mainContentState.isVodPanelVisible = false
                mainContentState.isVodPlayback -> exitVodToOrigin()
                mainContentState.isPanelVisible -> mainContentState.isPanelVisible = false
                mainContentState.isSettingsVisible -> mainContentState.isSettingsVisible = false
                mainContentState.isVodSearchVisible -> {
                    // 搜索页的来源是快捷面板：退出搜索回到快捷面板，而不是直接落到直播画面
                    mainContentState.isVodSearchVisible = false
                    mainContentState.isQuickPanelVisible = true
                }

                mainContentState.isQuickPanelVisible -> mainContentState.isQuickPanelVisible = false
                else -> {
                    if (mainContentState.isChannelListVisible) {
                        // 频道列表态再按返回：收起列表并交上层退回点播首页，保留海报墙入口
                        mainContentState.isChannelListVisible = false
                        onBackPressed()
                    } else {
                        // 直播播放中首次返回：呼出频道列表方便换台，不直接退出直播
                        mainContentState.isChannelListVisible = true
                    }
                }
            }
        },
    ) {
        LeanbackVideoScreen(
            state = videoPlayerState,
            showMetadataProvider = { settingsViewModel.debugShowVideoPlayerMetadata },
            modifier = Modifier
                .focusRequester(focusRequester)
                .focusable()
                // 「全部频道列表」入口：节目单(GUIDE) / 信息(INFO) / 红键(PROG_RED) 单击呼出左侧全部频道，
                // 按下即生效；面板内再按一次同名键、或按返回键关闭
                .handleLeanbackKeyEvents(
                    onKeyTap = mapOf(
                        KeyEvent.KEYCODE_GUIDE to {
                            if (!mainContentState.isVodPlayback) mainContentState.isChannelListVisible = true
                        },
                        KeyEvent.KEYCODE_INFO to {
                            if (!mainContentState.isVodPlayback) mainContentState.isChannelListVisible = true
                        },
                        KeyEvent.KEYCODE_PROG_RED to {
                            if (!mainContentState.isVodPlayback) mainContentState.isChannelListVisible = true
                        },
                    ),
                )
                .handleLeanbackKeyEvents(
                    onUp = {
                        // 点播态：上键切上一集，绝不触发直播换台（避免看剧被直接切到 CCTV）
                        if (mainContentState.isVodPlayback) {
                            mainContentState.changeVodEpisodeToPrev()
                            return@handleLeanbackKeyEvents
                        }
                        // 还没有直播源时，换台键也视为“进入直播界面”，按需触发一次异步加载
                        if (iptvGroupList.iptvList.isEmpty()) onRequestIptvSource()
                        else if (settingsViewModel.iptvChannelChangeFlip) mainContentState.changeCurrentIptvToNext()
                        else mainContentState.changeCurrentIptvToPrev()
                    },
                    onDown = {
                        if (mainContentState.isVodPlayback) {
                            mainContentState.changeVodEpisodeToNext()
                            return@handleLeanbackKeyEvents
                        }
                        if (iptvGroupList.iptvList.isEmpty()) onRequestIptvSource()
                        else if (settingsViewModel.iptvChannelChangeFlip) mainContentState.changeCurrentIptvToPrev()
                        else mainContentState.changeCurrentIptvToNext()
                    },
                    onLeft = {
                        // 点播态：左键快退 10 秒（先停止长按连续快退再单步）
                        if (mainContentState.isVodPlayback) {
                            mainContentState.stopVodSeekRepeat()
                            mainContentState.vodSeekBy(-Constants.VOD_SEEK_STEP)
                            return@handleLeanbackKeyEvents
                        }
                        if (mainContentState.currentIptv.urlList.size > 1) {
                            mainContentState.changeCurrentIptv(
                                iptv = mainContentState.currentIptv,
                                urlIdx = mainContentState.currentIptvUrlIdx - 1,
                            )
                        }
                    },
                    onRight = {
                        // 点播态：右键快进 10 秒（先停止长按连续快进再单步）
                        if (mainContentState.isVodPlayback) {
                            mainContentState.stopVodSeekRepeat()
                            mainContentState.vodSeekBy(Constants.VOD_SEEK_STEP)
                            return@handleLeanbackKeyEvents
                        }
                        if (mainContentState.currentIptv.urlList.size > 1) {
                            mainContentState.changeCurrentIptv(
                                iptv = mainContentState.currentIptv,
                                urlIdx = mainContentState.currentIptvUrlIdx + 1,
                            )
                        }
                    },
                    onLongLeft = {
                        // 点播态：长按左键连续快退（直播态长按左右无动作）
                        if (mainContentState.isVodPlayback) {
                            mainContentState.startVodSeekRepeat(-Constants.VOD_SEEK_STEP)
                        }
                    },
                    onLongRight = {
                        // 点播态：长按右键连续快进
                        if (mainContentState.isVodPlayback) {
                            mainContentState.startVodSeekRepeat(Constants.VOD_SEEK_STEP)
                        }
                    },
                    onLongRelease = {
                        // 松开长按左右键立即停止连续快进/快退，进度条按既定延时隐藏
                        mainContentState.stopVodSeekRepeat()
                    },
                    onSelect = {
                        // 点播态：确认键播放/暂停；已进入失败态时确认键直接换下一条线路；
                        // 正在输入分钟数跳转时，确认键立即执行跳转（不等超时）
                        if (mainContentState.isVodPlayback) {
                            if (mainContentState.vodSeekInput.isNotEmpty()) {
                                mainContentState.confirmVodSeekInput()
                                return@handleLeanbackKeyEvents
                            }
                            if (mainContentState.isVodPlaybackFailed) {
                                mainContentState.retryVodNextLine()
                            } else {
                                mainContentState.toggleVodPlayback()
                            }
                            return@handleLeanbackKeyEvents
                        }
                        // 面板打开时若仍无直播源，直接重试加载（面板已打开时状态不变不会再次触发副作用）
                        if (iptvGroupList.iptvList.isEmpty()) onRequestIptvSource()
                        mainContentState.isPanelVisible = true
                    },
                    onLongSelect = {
                        // 点播态：长按确认呼出选集面板
                        if (mainContentState.isVodPlayback) mainContentState.isVodPanelVisible = true
                        else mainContentState.isQuickPanelVisible = true
                    },
                    onSettings = {
                        if (mainContentState.isVodPlayback) mainContentState.isVodPanelVisible = true
                        else mainContentState.isQuickPanelVisible = true
                    },
                    onNumber = {
                        // 点播态：数字键复用为「输入分钟数跳转」，不再选台
                        if (mainContentState.isVodPlayback) {
                            mainContentState.inputVodSeekDigit(it)
                            return@handleLeanbackKeyEvents
                        }
                        if (settingsViewModel.iptvChannelNoSelectEnable) {
                            panelChannelNoSelectState.input(it)
                        }
                    },
                    onFastForward = {
                        // 点播态：实体快进键大步长快进（60 秒）
                        if (mainContentState.isVodPlayback) {
                            mainContentState.stopVodSeekRepeat()
                            mainContentState.vodSeekByBig(Constants.VOD_SEEK_STEP_BIG)
                            return@handleLeanbackKeyEvents
                        }
                        // 直播态：实体快进键不响应（直播流无 seek 能力）
                    },
                    onRewind = {
                        // 点播态：实体快退键大步长快退（60 秒）
                        if (mainContentState.isVodPlayback) {
                            mainContentState.stopVodSeekRepeat()
                            mainContentState.vodSeekByBig(-Constants.VOD_SEEK_STEP_BIG)
                            return@handleLeanbackKeyEvents
                        }
                    },
                    onLongDown = {
                        if (mainContentState.isVodPlayback) mainContentState.isVodPanelVisible = true
                        else mainContentState.isQuickPanelVisible = true
                    },
                )
                .handleLeanbackDragGestures(
                    onSwipeDown = {
                        if (mainContentState.isVodPlayback) return@handleLeanbackDragGestures
                        if (settingsViewModel.iptvChannelChangeFlip) mainContentState.changeCurrentIptvToNext()
                        else mainContentState.changeCurrentIptvToPrev()
                    },
                    onSwipeUp = {
                        if (mainContentState.isVodPlayback) return@handleLeanbackDragGestures
                        if (settingsViewModel.iptvChannelChangeFlip) mainContentState.changeCurrentIptvToPrev()
                        else mainContentState.changeCurrentIptvToNext()
                    },
                    onSwipeRight = {
                        if (mainContentState.isVodPlayback) return@handleLeanbackDragGestures
                        if (mainContentState.currentIptv.urlList.size > 1) {
                            mainContentState.changeCurrentIptv(
                                iptv = mainContentState.currentIptv,
                                urlIdx = mainContentState.currentIptvUrlIdx - 1,
                            )
                        }
                    },
                    onSwipeLeft = {
                        if (mainContentState.isVodPlayback) return@handleLeanbackDragGestures
                        if (mainContentState.currentIptv.urlList.size > 1) {
                            mainContentState.changeCurrentIptv(
                                iptv = mainContentState.currentIptv,
                                urlIdx = mainContentState.currentIptvUrlIdx + 1,
                            )
                        }
                    },
                ),
        )

        CompositionLocalProvider(
            LocalDensity provides Density(
                density = LocalDensity.current.density * settingsViewModel.uiDensityScaleRatio,
                fontScale = LocalDensity.current.fontScale * settingsViewModel.uiFontScaleRatio,
            )
        ) {
            LeanbackVisible({
                !mainContentState.isTempPanelVisible
                        && !mainContentState.isSettingsVisible
                        && !mainContentState.isPanelVisible
                        && !mainContentState.isQuickPanelVisible
                        && !mainContentState.isChannelListVisible
                        && !mainContentState.isVodSearchVisible
                        // 点播播放时不叠加直播的时钟浮层，避免遮挡画面
                        && !mainContentState.isVodPlayback
                        && panelChannelNoSelectState.channelNo.isEmpty()
            }) {
                LeanbackPanelDateTimeScreen(
                    showModeProvider = { settingsViewModel.uiTimeShowMode }
                )
            }

            LeanbackPanelChannelNoSelectScreen(
                channelNoProvider = { panelChannelNoSelectState.channelNo }
            )

            LeanbackVisible({
                mainContentState.isTempPanelVisible
                        && !mainContentState.isSettingsVisible
                        && !mainContentState.isPanelVisible
                        && !mainContentState.isQuickPanelVisible
                        && !mainContentState.isVodSearchVisible
                        && panelChannelNoSelectState.channelNo.isEmpty()
            }) {
                LeanbackPanelTempScreen(
                    channelNoProvider = { iptvGroupList.iptvIdx(mainContentState.currentIptv) + 1 },
                    currentIptvProvider = { mainContentState.currentIptv },
                    currentIptvUrlIdxProvider = { mainContentState.currentIptvUrlIdx },
                    currentProgrammesProvider = { epgList.currentProgrammes(mainContentState.currentIptv) },
                    showProgrammeProgressProvider = { settingsViewModel.uiShowEpgProgrammeProgress },
                )
            }

            LeanbackVisible({ !settingsViewModel.uiUseClassicPanelScreen && mainContentState.isPanelVisible }) {
                LeanbackPanelScreen(
                    iptvGroupListProvider = { iptvGroupList },
                    epgListProvider = { epgList },
                    currentIptvProvider = { mainContentState.currentIptv },
                    currentIptvUrlIdxProvider = { mainContentState.currentIptvUrlIdx },
                    videoPlayerMetadataProvider = { videoPlayerState.metadata },
                    showProgrammeProgressProvider = { settingsViewModel.uiShowEpgProgrammeProgress },
                    onIptvSelected = { mainContentState.changeCurrentIptv(it) },
                    onIptvFavoriteToggle = {
                        if (!settingsViewModel.iptvChannelFavoriteEnable) return@LeanbackPanelScreen

                        if (settingsViewModel.iptvChannelFavoriteList.contains(it.channelName)) {
                            settingsViewModel.iptvChannelFavoriteList -= it.channelName
                            LeanbackToastState.I.showToast("取消收藏: ${it.channelName}")
                        } else {
                            settingsViewModel.iptvChannelFavoriteList += it.channelName
                            LeanbackToastState.I.showToast("已收藏: ${it.channelName}")
                        }
                    },
                    iptvFavoriteListProvider = { settingsViewModel.iptvChannelFavoriteList.toImmutableList() },
                    iptvFavoriteListVisibleProvider = { settingsViewModel.iptvChannelFavoriteListVisible },
                    onIptvFavoriteListVisibleChange = {
                        settingsViewModel.iptvChannelFavoriteListVisible = it
                    },
                    onClose = { mainContentState.isPanelVisible = false },
                )
            }

            LeanbackVisible({ settingsViewModel.uiUseClassicPanelScreen && mainContentState.isPanelVisible }) {
                LeanbackClassicPanelScreen(
                    iptvGroupListProvider = { iptvGroupList },
                    epgListProvider = { epgList },
                    currentIptvProvider = { mainContentState.currentIptv },
                    showProgrammeProgressProvider = { settingsViewModel.uiShowEpgProgrammeProgress },
                    onIptvSelected = { mainContentState.changeCurrentIptv(it) },
                    onIptvFavoriteToggle = {
                        if (!settingsViewModel.iptvChannelFavoriteEnable) return@LeanbackClassicPanelScreen

                        if (settingsViewModel.iptvChannelFavoriteList.contains(it.channelName)) {
                            settingsViewModel.iptvChannelFavoriteList -= it.channelName
                            LeanbackToastState.I.showToast("取消收藏: ${it.channelName}")
                        } else {
                            settingsViewModel.iptvChannelFavoriteList += it.channelName
                            LeanbackToastState.I.showToast("已收藏: ${it.channelName}")
                        }
                    },
                    iptvFavoriteListProvider = { settingsViewModel.iptvChannelFavoriteList.toImmutableList() },
                    iptvFavoriteListVisibleProvider = { settingsViewModel.iptvChannelFavoriteListVisible },
                    onIptvFavoriteListVisibleChange = {
                        settingsViewModel.iptvChannelFavoriteListVisible = it
                    },
                    onClose = { mainContentState.isPanelVisible = false },
                    iptvFavoriteEnableProvider = { settingsViewModel.iptvChannelFavoriteEnable }
                )
            }

            // 全部频道列表（屏幕左侧）：复用经典面板的频道列，确认切台，返回关闭
            LeanbackVisible({ mainContentState.isChannelListVisible }) {
                LeanbackPanelChannelListScreen(
                    iptvGroupListProvider = { iptvGroupList },
                    epgListProvider = { epgList },
                    currentIptvProvider = { mainContentState.currentIptv },
                    showProgrammeProgressProvider = { settingsViewModel.uiShowEpgProgrammeProgress },
                    onIptvSelected = {
                        mainContentState.isChannelListVisible = false
                        mainContentState.changeCurrentIptv(it)
                    },
                    onClose = { mainContentState.isChannelListVisible = false },
                )
            }
        }

        LeanbackVisible({ mainContentState.isQuickPanelVisible && !mainContentState.isSettingsVisible }) {
            LeanbackQuickPanelScreen(
                currentIptvProvider = { mainContentState.currentIptv },
                currentIptvUrlIdxProvider = { mainContentState.currentIptvUrlIdx },
                currentIptvUrlOrderProvider = { mainContentState.urlOrder },
                currentProgrammesProvider = { epgList.currentProgrammes(mainContentState.currentIptv) },
                currentIptvChannelNoProvider = {
                    (iptvGroupList.iptvIdx(mainContentState.currentIptv) + 1).toString()
                        .padStart(2, '0')
                },
                videoPlayerMetadataProvider = { videoPlayerState.metadata },
                videoPlayerAspectRatioProvider = { videoPlayerState.aspectRatio },
                onChangeVideoPlayerAspectRatio = { videoPlayerState.aspectRatio = it },
                onIptvUrlIdxChange = {
                    mainContentState.changeCurrentIptv(
                        iptv = mainContentState.currentIptv,
                        urlIdx = it,
                    )
                },
                onClearCache = {
                    settingsViewModel.iptvPlayableHostList = emptySet()
                    // 清缓存会递归删盘：必须离开主线程，且只删已知缓存文件（clearAppCache 内部切 IO，
                    // 且不会删 cacheDir 根目录，避免缓存目录失效后再也写不进缓存）
                    coroutineScope.launch {
                        runCatching { FileCacheRepository.clearAppCache() }
                    }
                    LeanbackToastState.I.showToast("缓存已清除，下次加载将重新获取")
                },
                onMoreSettings = { mainContentState.isSettingsVisible = true },
                onVodSearch = {
                    mainContentState.isQuickPanelVisible = false
                    mainContentState.isVodSearchVisible = true
                },
                onClose = { mainContentState.isQuickPanelVisible = false },
            )
        }

        // 点播聚合搜索：从快捷面板进入，退出后回到快捷面板（返回层级见 onBackPressed）
        LeanbackVisible({ mainContentState.isVodSearchVisible }) {
            LeanbackVodSearchScreen(
                onPlayVod = { request ->
                    // 复用当前播放器起播点播线路，并关闭搜索界面回到播放画面
                    mainContentState.isVodSearchVisible = false
                    mainContentState.playVod(request)
                },
            )
        }

        // 点播数字跳转输入浮层：点播态输入分钟数时显示在屏幕右侧，无输入即隐藏
        LeanbackVisible({
            mainContentState.isVodPlayback
                    && mainContentState.vodSeekInput.isNotEmpty()
                    && !mainContentState.isVodPanelVisible
                    && !mainContentState.isVodPlaybackFailed
        }) {
            Box(Modifier.fillMaxSize()) {
                LeanbackVodSeekInputOverlay(
                    seekInputProvider = { mainContentState.vodSeekInput },
                    modifier = Modifier.align(Alignment.CenterEnd).padding(end = 48.dp),
                )
            }
        }

        // 点播快进/快退进度条：跳转时实时显示在屏幕底部，停手后自动隐藏；不参与焦点与返回层级
        val vodSeekBar = mainContentState.vodSeekBar
        LeanbackVisible({
            mainContentState.isVodPlayback
                    && vodSeekBar != null
                    && mainContentState.vodSeekInput.isEmpty()
                    && !mainContentState.isVodPanelVisible
                    && !mainContentState.isVodPlaybackFailed
        }) {
            Box(Modifier.fillMaxSize()) {
                if (vodSeekBar != null) {
                    LeanbackVodSeekBarOverlay(
                        state = vodSeekBar,
                        modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 72.dp),
                    )
                }
            }
        }

        // 点播选集面板：点播态呼出，选集立即起播；返回键先关面板（层级见 onBackPressed）
        LeanbackVisible({ mainContentState.isVodPlayback && mainContentState.isVodPanelVisible }) {
            LeanbackVodEpisodePanel(
                request = mainContentState.vodRequest,
                onEpisodeSelect = { mainContentState.playVodEpisode(it) },
                onRestart = { mainContentState.restartVodEpisode() },
                onCycleSpeed = { mainContentState.cycleVodPlaybackSpeed() },
                speed = mainContentState.vodPlaybackSpeed,
                onExitVod = { exitVodToOrigin() },
            )
        }

        // 网盘资源说明面板：网盘线路在起播前被拦下（需在网盘 App 内登录授权），
        // 提供「换其他线路（自动跳过网盘线路）」与「返回详情」两个出口，
        // 与下面的「播放失败面板」是两回事：这里完全没有尝试播放，也没有计入线路失败次数
        LeanbackVisible({ mainContentState.vodPanBlockedRequest != null }) {
            val blockedRequest = mainContentState.vodPanBlockedRequest
            if (blockedRequest != null) {
                LeanbackVodPanNoticePanel(
                    request = blockedRequest,
                    hasAlternativeLine = mainContentState.vodPanAlternativeLine != null,
                    onSwitchLine = { mainContentState.switchVodLineAfterPan() },
                    onBack = {
                        mainContentState.dismissVodPanNotice()
                        exitVodToOrigin()
                    },
                )
            }
        }

        // 点播失败面板：只有「自动换线也全部失败」后才出现，
        // 提供换线路 / 选集 / 返回详情三个可操作入口，焦点一出现即落在「换线路」上
        LeanbackVisible({
            mainContentState.isVodPlayback
                    && mainContentState.isVodPlaybackFailed
                    && !mainContentState.isVodPanelVisible
        }) {
            LeanbackVodPlaybackFailedPanel(
                request = mainContentState.vodRequest,
                onSwitchLine = { mainContentState.retryVodNextLine() },
                onOpenEpisodePanel = { mainContentState.isVodPanelVisible = true },
                onBackToDetail = { exitVodToOrigin() },
            )
        }

        LeanbackVisible({ mainContentState.isSettingsVisible }) {
            LeanbackSettingsScreen()
        }

        LeanbackVisible({ settingsViewModel.debugShowFps }) {
            LeanbackMonitorScreen()
        }

        // 网页推送的安装包：安装属敏感操作，必须在电视端由用户二次确认后才拉起系统安装器
        LeanbackConfirmDialog(
            showDialogProvider = { HttpServer.pendingInstallApkPath != null },
            titleProvider = { "安装网页推送的安装包？" },
            textProvider = { "安装包已校验包名与签名；仅当这是你自己上传的包时才确认安装。" },
            confirmText = "安装",
            dismissText = "取消",
            onConfirm = {
                val apkPath = HttpServer.pendingInstallApkPath
                HttpServer.clearPendingInstall()
                if (apkPath != null && !ApkInstaller.installApk(context, apkPath)) {
                    LeanbackToastState.I.showToast("安装包校验失败，已拒绝安装")
                }
            },
            onDismiss = {
                HttpServer.clearPendingInstall()
                LeanbackToastState.I.showToast("已取消安装")
            },
        )

        // 启动阶段零网络：版本检查不在启动时执行，等用户进入选台/快捷面板/设置后再静默检查
        LeanbackUpdateScreen(
            checkUpdateTrigger = mainContentState.isPanelVisible
                    || mainContentState.isQuickPanelVisible
                    || mainContentState.isSettingsVisible
        )

    }
}

@Composable
fun LeanbackBackPressHandledArea(
    onBackPressed: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) = Box(
    modifier = Modifier
        .onPreviewKeyEvent {
            if (it.key == Key.Back && it.type == KeyEventType.KeyUp) {
                onBackPressed()
                true
            } else {
                false
            }
        }
        .then(modifier),
    content = content,
)