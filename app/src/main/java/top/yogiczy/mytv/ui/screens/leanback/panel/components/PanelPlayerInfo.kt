package top.yogiczy.mytv.ui.screens.leanback.panel.components

import android.net.TrafficStats
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import top.yogiczy.mytv.ui.screens.leanback.video.player.LeanbackVideoPlayer
import top.yogiczy.mytv.ui.theme.LeanbackTheme
import java.text.DecimalFormat

@Composable
fun LeanbackPanelPlayerInfo(
    modifier: Modifier = Modifier,
    metadataProvider: () -> LeanbackVideoPlayer.Metadata = { LeanbackVideoPlayer.Metadata() },
) {
    CompositionLocalProvider(
        LocalTextStyle provides MaterialTheme.typography.bodyLarge,
        LocalContentColor provides MaterialTheme.colorScheme.onBackground
    ) {
        Row(modifier = modifier, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            PanelPlayerInfoResolution(
                resolutionProvider = {
                    val metadata = metadataProvider()
                    metadata.videoWidth to metadata.videoHeight
                }
            )

            PanelPlayerInfoNetSpeed()
        }
    }
}

@Composable
private fun PanelPlayerInfoResolution(
    modifier: Modifier = Modifier,
    resolutionProvider: () -> Pair<Int, Int> = { 0 to 0 },
) {
    val resolution = resolutionProvider()

    Text(
        text = "分辨率：${resolution.first}×${resolution.second}",
        modifier = modifier,
    )
}

@Composable
private fun PanelPlayerInfoNetSpeed(
    modifier: Modifier = Modifier,
    netSpeedState: NetSpeedMeter.State = rememberNetSpeedState(),
) {
    Text(
        text = NetSpeedMeter.formatText(netSpeedState),
        modifier = modifier,
    )
}

/**
 * 每秒采样一次「整机网卡累计接收字节」并差分出速率
 *
 * 注意：这里采样的是 [TrafficStats.getTotalRxBytes]，即整机网卡累计接收字节（含系统内所有进程的下行），
 * 只是播放中与片源码率近似，**并不等于播放码率**，不要把这里的数字当码率用。
 *
 * 目标机（TCL 固件）很可能不开放该统计，直接返回 [TrafficStats.UNSUPPORTED]（-1）。
 * 旧实现不做判断，`(-1) - (-1) = 0`，于是恒定显示 0KB/s 且没有任何异常提示。
 * 现在一旦判定为不支持就停表（不再每秒轮询），界面显示「暂不支持」。
 */
@Composable
private fun rememberNetSpeedState(): NetSpeedMeter.State {
    var state by remember { mutableStateOf<NetSpeedMeter.State>(NetSpeedMeter.State.Pending) }

    LaunchedEffect(Unit) {
        var prev: NetSpeedMeter.Sample? = null

        while (true) {
            val now = NetSpeedMeter.Sample(
                totalRxBytes = TrafficStats.getTotalRxBytes(),
                timestampMs = System.currentTimeMillis(),
            )
            val next = NetSpeedMeter.nextState(prev, now)
            state = next

            // 固件不支持整机流量统计：立刻结束循环，别做无意义的每秒唤醒
            if (next == NetSpeedMeter.State.Unsupported) break

            // 首次采样只作为基准，等第二次采样拿到 Δtime / Δbytes 后才显示速率
            prev = now
            delay(NetSpeedMeter.SAMPLE_INTERVAL_MS)
        }
    }

    return state
}

/**
 * 网速采样与文案计算（纯 Kotlin，不依赖 Android API，可直接单测）
 *
 * 数据源是整机网卡流量，不是播放器码率，详见 [rememberNetSpeedState] 的说明。
 */
internal object NetSpeedMeter {
    /** 采样间隔（毫秒） */
    const val SAMPLE_INTERVAL_MS = 1000L

    /** 一次整机网卡累计接收字节采样 */
    data class Sample(val totalRxBytes: Long, val timestampMs: Long)

    sealed interface State {
        /** 固件不开放流量统计（[TrafficStats.UNSUPPORTED] 或异常负值），已停止采样 */
        data object Unsupported : State

        /** 采样不足（首次采样 / 时间差异常 / 计数回绕），速率未知 */
        data object Pending : State

        /** 正常速率，单位 B/s；0 表示这段时间确实没有下行流量 */
        data class Available(val bytesPerSecond: Long) : State
    }

    /**
     * 根据上一次与本次采样算出展示状态
     *
     * - 本次采样为负（[TrafficStats.UNSUPPORTED] = -1，或厂商返回的异常值）：判为不支持
     * - 上一次采样缺失 / 时间差 <= 0 / 字节数回退：数据不足，回到 [State.Pending]（显示「—」而不是 0）
     * - 正常差分先乘 1000 再除时间差，避免先整除把低速率截断成 0
     */
    fun nextState(prev: Sample?, now: Sample): State = when {
        now.totalRxBytes < 0 -> State.Unsupported
        prev == null || prev.totalRxBytes < 0 -> State.Pending
        else -> {
            val elapsedMs = now.timestampMs - prev.timestampMs
            val deltaBytes = now.totalRxBytes - prev.totalRxBytes
            if (elapsedMs <= 0 || deltaBytes < 0) State.Pending
            else State.Available(deltaBytes * 1000 / elapsedMs)
        }
    }

    /** 展示文案：「暂不支持」与「当前无流量（0KB/s）」用不同文案区分 */
    fun formatText(state: State): String = when (state) {
        State.Unsupported -> "网速：—（暂不支持）"
        State.Pending -> "网速：—"
        is State.Available -> "网速：" + formatSpeed(state.bytesPerSecond)
    }

    private fun formatSpeed(bytesPerSecond: Long): String =
        if (bytesPerSecond < 1024 * 999) "${bytesPerSecond / 1024}KB/s"
        else "${DecimalFormat("#.#").format(bytesPerSecond / 1024 / 1024f)}MB/s"
}

@Preview
@Composable
private fun LeanbackPanelPlayerInfoPreview() {
    LeanbackTheme {
        LeanbackPanelPlayerInfo(
            metadataProvider = {
                LeanbackVideoPlayer.Metadata(
                    videoWidth = 1920,
                    videoHeight = 1080,
                )
            },
        )
    }
}

@Preview
@Composable
private fun LeanbackPanelPlayerInfoNetSpeedPreview() {
    LeanbackTheme {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            PanelPlayerInfoNetSpeed()
            PanelPlayerInfoNetSpeed(netSpeedState = NetSpeedMeter.State.Available(0))
            PanelPlayerInfoNetSpeed(netSpeedState = NetSpeedMeter.State.Available(54321))
            PanelPlayerInfoNetSpeed(netSpeedState = NetSpeedMeter.State.Available(1222L * 1222))
            PanelPlayerInfoNetSpeed(netSpeedState = NetSpeedMeter.State.Unsupported)
        }
    }
}
