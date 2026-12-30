package top.yogiczy.mytv.ui.theme

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp

/**
 * 全局统一 TV 焦点高亮底座（唯一视觉真源）
 *
 * - [leanbackFocusHighlight]：按钮 / 卡片 / 列表项 / 弹窗按钮，高对比度主色填充 + 发光描边 + 微缩放；
 * - [leanbackFocusOutline]：海报卡片 / 输入框等不能遮挡内容的场景，仅发光描边 + 微缩放。
 *
 * 只有 focused 状态驱动视觉，未聚焦时三件套全部透明/1f，
 * 严禁在控件里再手写 border/background/scale 焦点样式造成双重描边或底色叠加。
 */
enum class LeanbackFocusVariant { FILL, OUTLINE }

@Composable
fun Modifier.leanbackFocusHighlight(
    focused: Boolean,
    shape: Shape = RoundedCornerShape(10.dp),
): Modifier = leanbackFocusDecoration(focused, shape, LeanbackFocusVariant.FILL)

@Composable
fun Modifier.leanbackFocusOutline(
    focused: Boolean,
    shape: Shape = RoundedCornerShape(10.dp),
): Modifier = leanbackFocusDecoration(focused, shape, LeanbackFocusVariant.OUTLINE)

@Composable
private fun Modifier.leanbackFocusDecoration(
    focused: Boolean,
    shape: Shape,
    variant: LeanbackFocusVariant,
): Modifier {
    val tokens = LocalLeanbackFocusTokens.current
    val scale by animateFloatAsState(
        targetValue = if (focused) tokens.scale else 1f,
        animationSpec = tween(tokens.animationMs),
        label = "leanbackFocusScale",
    )

    return this
        .scale(scale)
        .clip(shape)
        .then(
            if (focused && variant == LeanbackFocusVariant.FILL) {
                Modifier.background(tokens.fill, shape)
            } else {
                Modifier
            }
        )
        .then(
            if (focused) {
                Modifier
                    // 发光描边：半透明主色宽描边打底 + 亮色 2dp 细描边，API 26 也可用
                    .drawBehind {
                        val corner = 10.dp.toPx()
                        drawRoundRect(
                            color = tokens.glow.copy(alpha = 0.45f),
                            cornerRadius = CornerRadius(corner, corner),
                            style = Stroke(width = tokens.glowWidth.toPx()),
                        )
                    }
                    .border(tokens.outlineWidth, tokens.border, shape)
            } else {
                Modifier
            }
        )
}

/** 焦点态内容色：聚焦时用高亮底色上的对比色，否则用调用方的常规内容色 */
@Composable
fun leanbackFocusedContentColor(focused: Boolean, normal: Color): Color =
    if (focused) LocalLeanbackFocusTokens.current.border else normal
