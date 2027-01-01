package top.yogiczy.mytv.ui.screens.leanback.video

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import top.yogiczy.mytv.ui.utils.SP

/**
 * 画面比例纯策略（纯函数，无 Android 依赖，便于单测）
 *
 * 渲染层用 `Modifier.aspectRatio(state.aspectRatio)` 约束 SurfaceView 容器（宽/高），
 * 因此这里所有结果都必须是“宽 / 高”方向的比例：
 * - 原始：按片源真实宽高比（未知时回退 16:9），比例不符时自动留黑边
 * - 16:9 / 4:3：固定容器比例，画面被拉伸到该比例
 * - 自动拉伸：屏幕宽度 / 屏幕高度（修正历史实现误用高度/宽度导致竖屏画幅的问题）
 */
object VideoAspectRatioPolicy {
    /** 四档循环顺序：原始 → 16:9 → 4:3 → 自动拉伸 → 原始 */
    fun next(current: SP.VideoPlayerAspectRatio): SP.VideoPlayerAspectRatio {
        val modes = SP.VideoPlayerAspectRatio.entries
        val index = modes.indexOf(current)
        return modes[(if (index < 0) 0 else index + 1) % modes.size]
    }

    /** 当前档位的中文展示名 */
    fun label(mode: SP.VideoPlayerAspectRatio): String = when (mode) {
        SP.VideoPlayerAspectRatio.ORIGINAL -> "原始"
        SP.VideoPlayerAspectRatio.SIXTEEN_NINE -> "16:9"
        SP.VideoPlayerAspectRatio.FOUR_THREE -> "4:3"
        SP.VideoPlayerAspectRatio.AUTO -> "自动拉伸"
    }

    /**
     * 计算 SurfaceView 容器宽高比（宽/高）
     * @param videoAspectRatio 片源真实宽高比（未知为 null），切回「原始」立即据此恢复
     */
    fun resolve(
        mode: SP.VideoPlayerAspectRatio,
        videoAspectRatio: Float?,
        screenWidthDp: Int,
        screenHeightDp: Int,
    ): Float {
        val sourceRatio = videoAspectRatio
            ?.takeIf { it.isFinite() && it > 0f }
            ?: (16f / 9f)
        val screenRatio = if (screenWidthDp > 0 && screenHeightDp > 0) {
            screenWidthDp.toFloat() / screenHeightDp.toFloat()
        } else {
            16f / 9f
        }
        return when (mode) {
            SP.VideoPlayerAspectRatio.ORIGINAL -> sourceRatio
            SP.VideoPlayerAspectRatio.SIXTEEN_NINE -> 16f / 9f
            SP.VideoPlayerAspectRatio.FOUR_THREE -> 4f / 3f
            SP.VideoPlayerAspectRatio.AUTO -> screenRatio
        }
    }
}

/**
 * 画面比例单真源：全局设置页、直播快捷面板、点播暂停栏、点播选集面板共用同一份状态
 * 每次切换立即写入 SP 并更新 StateFlow，播放器与各入口文案实时同步
 */
object VideoAspectRatioStore {
    private val _mode = MutableStateFlow(SP.videoPlayerAspectRatio)
    val mode: StateFlow<SP.VideoPlayerAspectRatio> = _mode.asStateFlow()

    /** 写入指定档位并落 SP */
    fun set(mode: SP.VideoPlayerAspectRatio) {
        SP.videoPlayerAspectRatio = mode
        _mode.value = mode
    }

    /** 循环切到下一档（原始 → 16:9 → 4:3 → 自动拉伸 → 原始），返回新档位 */
    fun cycle(): SP.VideoPlayerAspectRatio {
        val next = VideoAspectRatioPolicy.next(_mode.value)
        set(next)
        return next
    }
}
