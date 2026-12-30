package top.yogiczy.mytv.ui.screens.leanback.video

import top.yogiczy.mytv.ui.screens.leanback.video.player.LeanbackVideoPlayer

/**
 * 进程级播放器注册表（防「幽灵声音」）
 *
 * 背景：TV 端 Activity 可能被系统重建 / 再次拉起（launchMode=singleTask 下同任务复用），
 * 旧实例的 ExoPlayer 若没被释放，会在后台继续出声，形成「界面已经切走但还有声音」的幽灵声音。
 *
 * 这里做两件事：
 * 1. **单实例约束**：新建播放器实例前强制 release 进程内残留的旧实例（同一时刻只允许一个播放器出声）；
 * 2. **生命周期桥**：把当前播放器状态与「退到后台」的收尾动作暴露给 Activity，
 *    onPause 立即暂停（TV 待机只触发 ON_PAUSE）、onStop 落库进度并停掉看门狗/心跳、onDestroy 释放。
 *
 * 全部方法都在主线程调用（Activity 生命周期回调与 Compose 组合都在主线程）。
 */
object LeanbackPlayerRegistry {

    /** 当前进程是否处于前台（RESUMED）。后台态下点播侧不再自动重播/换线，避免后台反复起播 */
    @Volatile
    var isForeground: Boolean = true
        private set

    /** 进程内唯一存活的底层播放器实例 */
    private var currentPlayer: LeanbackVideoPlayer? = null

    /** 当前播放器状态（承载播放意图、暂停标记与各监听器） */
    private var currentState: LeanbackVideoPlayerState? = null

    /** 退到后台（onStop）时的收尾动作：落库点播进度 + 停止看门狗/心跳 */
    private var backgroundStopHook: (() -> Unit)? = null

    /** 回到前台 */
    fun onForeground() {
        isForeground = true
        // 恢复 onStop 停掉的位置心跳：否则回到前台后进度不再落库、卡顿不再判定
        runCatching { currentState?.resumeBackgroundWork() }
    }

    /** 退到后台（onPause / onStop） */
    fun onBackground() {
        isForeground = false
    }

    /**
     * 注册新建的播放器实例：注册前强制释放进程内残留的旧实例
     * 旧实例的宿主状态可能仍在组合中，但继续持有它只会造成幽灵声音，因此直接 release
     */
    fun registerPlayer(player: LeanbackVideoPlayer) {
        val old = currentPlayer
        if (old != null && old !== player) {
            runCatching { old.release() }
        }
        currentPlayer = player
    }

    /** 播放器实例释放后注销（幂等） */
    fun unregisterPlayer(player: LeanbackVideoPlayer) {
        if (currentPlayer === player) currentPlayer = null
    }

    /**
     * 注册播放器状态与后台收尾动作
     * @param onBackgroundStop onStop 时执行（落库进度、停止看门狗与心跳）
     */
    fun registerState(
        state: LeanbackVideoPlayerState,
        onBackgroundStop: () -> Unit,
    ) {
        currentState = state
        backgroundStopHook = onBackgroundStop
    }

    /** 注销播放器状态（幂等） */
    fun unregisterState(state: LeanbackVideoPlayerState) {
        if (currentState === state) {
            currentState = null
            backgroundStopHook = null
        }
    }

    /**
     * onPause：立即暂停
     * TV 待机 / 退到桌面往往只触发 ON_PAUSE 而不触发 ON_STOP，因此暂停必须挂在 onPause 上，
     * 否则后台会继续出声（幽灵声音）。
     */
    fun pauseForBackground() {
        onBackground()
        val state = currentState
        if (state != null) {
            state.pauseForBackground()
        } else {
            runCatching { currentPlayer?.pause() }
        }
    }

    /** onStop：落库进度并停止看门狗 / 心跳（后台不再做卡顿判定与换线） */
    fun stopForBackground() {
        onBackground()
        runCatching { backgroundStopHook?.invoke() }
        val state = currentState
        if (state != null) {
            runCatching { state.stopBackgroundWork() }
        } else {
            runCatching { currentPlayer?.stopBackgroundWork() }
        }
    }

    /** onDestroy：彻底释放播放器，杜绝残留声音 */
    fun releaseForDestroy() {
        onBackground()
        val state = currentState
        currentState = null
        backgroundStopHook = null
        if (state != null) {
            runCatching { state.release() }
        } else {
            runCatching { currentPlayer?.release() }
        }
        currentPlayer = null
    }
}
