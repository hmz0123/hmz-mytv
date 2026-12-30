package top.yogiczy.mytv.ui.screens.leanback.components

import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.unit.dp
import top.yogiczy.mytv.ui.theme.leanbackFocusHighlight
import top.yogiczy.mytv.ui.theme.leanbackFocusedContentColor
import top.yogiczy.mytv.ui.utils.handleLeanbackKeyEvents

/**
 * 遥控器可聚焦按钮（详情页、空态重试、清空记录等共用）
 * 焦点高亮统一由 leanbackFocusHighlight 驱动：主色填充 + 发光描边 + 微缩放
 */
@Composable
fun LeanbackActionButton(
    text: String,
    modifier: Modifier = Modifier,
    focusRequester: FocusRequester = remember { FocusRequester() },
    onSelect: () -> Unit = {},
    diagTag: String = "",
) {
    var isFocused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(10.dp)

    Box(
        modifier = modifier
            // 常规态底色（非焦点样式），聚焦时由统一修饰器的高亮填充覆盖
            .background(MaterialTheme.colorScheme.surfaceVariant, shape)
            .focusRequester(focusRequester)
            .onFocusChanged { isFocused = it.isFocused }
            .leanbackFocusHighlight(isFocused, shape)
            .focusable()
            .padding(horizontal = 22.dp, vertical = 12.dp)
            .handleLeanbackKeyEvents(diagTag = diagTag, onSelect = onSelect),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.titleSmall,
            color = leanbackFocusedContentColor(isFocused, MaterialTheme.colorScheme.onSurface),
            maxLines = 1,
        )
    }
}
