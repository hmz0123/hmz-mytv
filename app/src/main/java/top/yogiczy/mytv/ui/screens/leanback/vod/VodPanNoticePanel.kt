package top.yogiczy.mytv.ui.screens.leanback.vod

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import top.yogiczy.mytv.data.entities.VodPlaybackRequest
import top.yogiczy.mytv.ui.rememberLeanbackChildPadding
import top.yogiczy.mytv.ui.screens.leanback.components.LeanbackActionButton

/**
 * 网盘资源说明面板（点播起播前拦截）
 *
 * 为什么需要它：网盘站（百度网盘 / 夸克 / 阿里云盘 …）的播放地址是「网盘内的文件引用」，
 * 必须先在该网盘 App 内登录授权、再由站点换取真实直链，Media3 拿到这种地址只会在 16 个解复用器
 * 全部识别失败后抛出 `UnrecognizedInputFormatException`。用户看到的就是一个技术味很重的播放失败，
 * 还会以为是片子/线路坏了。
 *
 * 因此播放链路在**起播前**就拦下这类线路（线路级判定：只有分享链接/私有协议/空地址才拦，
 * 网盘站点给出的 http 直链照常播放），用这块面板把三件事讲清楚：
 * 1. 这是哪家网盘（识别结果来自站点类名 / ext 配置 / 站点名，面板里一并给出依据）；
 * 2. 需要做什么（在该网盘 App 内登录授权），以及本应用当前不支持；
 * 3. 还能怎么办（换一条直链线路 / 返回详情换片源），并明确「这不是线路故障」。
 *
 * 遥控器焦点：面板出现即请求焦点；有备用线路时落在「换其他线路」——候选线路由调用方（MainContentState）
 * 按线路级判定提前排除（只排除需要网盘授权的线路），因此这一项属于安全项，不会再次撞上需要授权的线路；
 * 没有备用线路时落在「返回详情」，确保任何情况下焦点都有落点、不会停在不可交互的画面上。
 */
@Composable
fun LeanbackVodPanNoticePanel(
    request: VodPlaybackRequest,
    hasAlternativeLine: Boolean,
    onSwitchLine: () -> Unit = {},
    onBack: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val childPadding = rememberLeanbackChildPadding()
    val switchLineFocusRequester = remember { FocusRequester() }
    val backFocusRequester = remember { FocusRequester() }

    // 焦点锚点：节点要等布局完成才存在，重试若干帧（与失败面板保持同一套做法）
    LaunchedEffect(request.title, request.lineName, hasAlternativeLine) {
        val target = if (hasAlternativeLine) switchLineFocusRequester else backFocusRequester
        for (i in 0 until 8) {
            if (runCatching { target.requestFocus() }.isSuccess) break
            delay(40)
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xE6000000)),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.padding(
                start = childPadding.start,
                end = childPadding.end,
                top = childPadding.top,
                bottom = childPadding.bottom,
            ),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                text = "这条线路需要网盘授权",
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.primary,
            )

            Text(
                text = "《${request.title.ifBlank { "该影片" }}》" +
                        "线路：${request.lineName.ifBlank { "未知" }}" +
                        " · 站点类型：${request.pan.providerTitle.ifBlank { "未知网盘" }}",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )

            Text(
                text = "该线路拿到的是网盘分享链接（或网盘私有协议 / 空地址），" +
                        "不是 http 直链视频；需在网盘 App 内登录授权后由站点换取直链，" +
                        "本应用当前不支持直接播放网盘文件。",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )

            val evidenceText = request.pan.evidence.let {
                if (it.isBlank()) "" else "（识别依据：$it）"
            }
            Text(
                text = "这不是线路故障：本应用在起播前就拦下了这条线路，没有计入线路失败次数。" +
                        "同一站点只要某条线路给出的是 http 直链（.m3u8/.mp4 等）仍会照常播放，" +
                        "换一条直链线路通常可以直接看。$evidenceText",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )

            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                // 有备用线路时才提供「换其他线路」：没有候选线路的按钮点了也只会再弹一句提示
                if (hasAlternativeLine) {
                    LeanbackActionButton(
                        text = "换其他线路",
                        focusRequester = switchLineFocusRequester,
                        onSelect = onSwitchLine,
                    )
                }
                LeanbackActionButton(
                    text = "返回详情",
                    focusRequester = backFocusRequester,
                    onSelect = onBack,
                )
            }

            Text(
                text = "提示：网盘资源需在对应网盘 App 内登录后，由站点换取直链才能播放；" +
                        "返回键同样可以回到详情页换片源",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
