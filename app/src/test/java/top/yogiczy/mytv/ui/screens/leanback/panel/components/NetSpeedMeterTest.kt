package top.yogiczy.mytv.ui.screens.leanback.panel.components

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 面板网速展示的判定测试
 *
 * 背景：旧实现直接用 Android 的 TrafficStats.getTotalRxBytes() 每秒差分，
 * 目标机（TCL / Android 11）固件不开放该统计时返回 TrafficStats.UNSUPPORTED（-1），
 * `(-1) - (-1) = 0` 于是永远显示 0KB/s；且 Δbytes/Δms 先整除再乘 1000 会截断低速率。
 */
class NetSpeedMeterTest {

    @Test
    fun `固件不支持流量统计时显示暂不支持而不是 0KB每秒`() {
        // TrafficStats.UNSUPPORTED = -1，单测不引用 android.jar 桩，直接用字面量
        val state = NetSpeedMeter.nextState(
            prev = NetSpeedMeter.Sample(totalRxBytes = -1L, timestampMs = 0L),
            now = NetSpeedMeter.Sample(totalRxBytes = -1L, timestampMs = 1000L),
        )

        assertEquals(NetSpeedMeter.State.Unsupported, state)
        assertEquals("网速：—（暂不支持）", NetSpeedMeter.formatText(state))

        // 首次采样就是 -1 也要立刻判定为不支持（此时还没有上一次采样）
        assertEquals(
            NetSpeedMeter.State.Unsupported,
            NetSpeedMeter.nextState(prev = null, now = NetSpeedMeter.Sample(-1L, 1000L)),
        )
    }

    @Test
    fun `首次采样显示占位符而不是 0KB每秒`() {
        val state = NetSpeedMeter.nextState(
            prev = null,
            now = NetSpeedMeter.Sample(totalRxBytes = 123456L, timestampMs = 1000L),
        )

        assertEquals(NetSpeedMeter.State.Pending, state)
        assertEquals("网速：—", NetSpeedMeter.formatText(state))
    }

    @Test
    fun `正常差分先乘后除不再截断低速率`() {
        // 1500ms 内收到 3400 字节：真实速率 2266 B/s；旧的 3400/1500*1000 会被截成 2000 B/s
        val state = NetSpeedMeter.nextState(
            prev = NetSpeedMeter.Sample(totalRxBytes = 1_000_000L, timestampMs = 1_000L),
            now = NetSpeedMeter.Sample(totalRxBytes = 1_003_400L, timestampMs = 2_500L),
        )

        assertEquals(NetSpeedMeter.State.Available(2266L), state)
        assertEquals("网速：2KB/s", NetSpeedMeter.formatText(state))
    }

    @Test
    fun `确实没有流量时显示 0KB每秒 以区别于暂不支持`() {
        val state = NetSpeedMeter.nextState(
            prev = NetSpeedMeter.Sample(totalRxBytes = 5_000_000L, timestampMs = 0L),
            now = NetSpeedMeter.Sample(totalRxBytes = 5_000_000L, timestampMs = 1_000L),
        )

        assertEquals(NetSpeedMeter.State.Available(0L), state)
        assertEquals("网速：0KB/s", NetSpeedMeter.formatText(state))
    }

    @Test
    fun `采样异常时回到占位符`() {
        val prev = NetSpeedMeter.Sample(totalRxBytes = 5_000_000L, timestampMs = 2_000L)

        // 时间戳没有前进（同毫秒采样）
        assertEquals(
            NetSpeedMeter.State.Pending,
            NetSpeedMeter.nextState(prev, NetSpeedMeter.Sample(5_000_100L, 2_000L)),
        )
        // 累计字节回退（网卡重置 / 计数器回绕）
        assertEquals(
            NetSpeedMeter.State.Pending,
            NetSpeedMeter.nextState(prev, NetSpeedMeter.Sample(4_999_000L, 3_000L)),
        )
    }

    @Test
    fun `高速率走 MB每秒 文案`() {
        val state = NetSpeedMeter.nextState(
            prev = NetSpeedMeter.Sample(totalRxBytes = 0L, timestampMs = 0L),
            now = NetSpeedMeter.Sample(totalRxBytes = 2L * 1024 * 1024, timestampMs = 1_000L),
        )

        assertEquals("网速：2MB/s", NetSpeedMeter.formatText(state))
    }
}
