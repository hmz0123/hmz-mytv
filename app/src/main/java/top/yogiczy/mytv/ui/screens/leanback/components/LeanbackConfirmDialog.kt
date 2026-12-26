package top.yogiczy.mytv.ui.screens.leanback.components

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.Button
import top.yogiczy.mytv.ui.utils.handleLeanbackKeyEvents

/**
 * 遥控器二次确认弹窗
 *
 * 用于敏感操作（例如网页推送的安装包安装）：确认按钮默认持有焦点，
 * 遥控器「确定」执行确认、「返回/取消」执行取消，焦点链与视觉反馈遵循 TV 规范。
 */
@Composable
fun LeanbackConfirmDialog(
    modifier: Modifier = Modifier,
    showDialogProvider: () -> Boolean = { false },
    titleProvider: () -> String = { "" },
    textProvider: () -> String = { "" },
    confirmText: String = "确认",
    dismissText: String = "取消",
    onConfirm: () -> Unit = {},
    onDismiss: () -> Unit = {},
) {
    if (!showDialogProvider()) return

    val focusRequester = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        runCatching { focusRequester.requestFocus() }
    }

    AlertDialog(
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = modifier,
        onDismissRequest = onDismiss,
        confirmButton = {
            Button(
                onClick = {},
                modifier = Modifier
                    .focusRequester(focusRequester)
                    .handleLeanbackKeyEvents(onSelect = onConfirm),
            ) {
                androidx.tv.material3.Text(text = confirmText)
            }
        },
        dismissButton = {
            Button(
                onClick = {},
                modifier = Modifier.handleLeanbackKeyEvents(onSelect = onDismiss),
            ) {
                androidx.tv.material3.Text(text = dismissText)
            }
        },
        title = { Text(text = titleProvider()) },
        text = { Text(text = textProvider()) },
    )
}
