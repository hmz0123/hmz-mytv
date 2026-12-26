package top.yogiczy.mytv.ui.screens.leanback.settings.components

import android.content.Context
import android.view.inputmethod.InputMethodManager
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import top.yogiczy.mytv.data.repositories.BatchSourceImportResult
import top.yogiczy.mytv.data.repositories.SourceBatchImporter
import top.yogiczy.mytv.ui.screens.leanback.components.LeanbackActionButton
import top.yogiczy.mytv.ui.screens.leanback.toast.LeanbackToastState

/** 软键盘按键：普通字符 / 退格 / 换行 */
private sealed interface BatchSourceKey {
    val label: String

    class CharKey(val value: String) : BatchSourceKey {
        override val label: String get() = value
    }

    object Backspace : BatchSourceKey {
        override val label: String = "退格"
    }

    object Newline : BatchSourceKey {
        override val label: String = "换行"
    }
}

/**
 * 批量添加源的遥控器软键盘布局（每行 9 键，和电视端搜索页的按键习惯保持一致）
 * 前 4 行是 A-Z + 0-9，第 5 行是 URL 里最常敲的符号与退格/换行；
 * 更生僻的符号（#、&、中文等）走「键盘图标 → 系统输入法」这条显式通道。
 */
private val BATCH_KEYBOARD_ROWS: List<List<BatchSourceKey>> = listOf(
    "ABCDEFGHI",
    "JKLMNOPQR",
    "STUVWXYZ0",
    "123456789",
).map { row -> row.map { BatchSourceKey.CharKey(it.toString()) } } + listOf(
    listOf(
        BatchSourceKey.Backspace,
        BatchSourceKey.Newline,
        BatchSourceKey.CharKey(":"),
        BatchSourceKey.CharKey("/"),
        BatchSourceKey.CharKey("."),
        BatchSourceKey.CharKey("-"),
        BatchSourceKey.CharKey("_"),
        BatchSourceKey.CharKey("?"),
        BatchSourceKey.CharKey("="),
    ),
)

/**
 * 批量添加源弹窗（电视设置页）
 * 支持一次粘贴多行地址，或粘贴 TXT 清单地址；由 [SourceBatchImporter] 逐条识别格式后分别入库，
 * 完成后在弹窗内给出「成功 / 重复 / 不支持」汇总与不支持原因。
 *
 * 焦点链（遥控器最高优先级）：
 * 输入框（导航态） ⇄ 软键盘区 ⇄ 操作按钮，三段之间用焦点锚点显式跳转，不依赖几何搜索，
 * 也不依赖系统输入法窗口；系统输入法只在用户显式要求文本输入时拉起。
 */
@Composable
fun LeanbackSettingsBatchSourceDialog(
    modifier: Modifier = Modifier,
    showDialogProvider: () -> Boolean = { false },
    onDismissRequest: () -> Unit = {},
    onImported: () -> Unit = {},
) {
    if (!showDialogProvider()) return

    val coroutineScope = rememberCoroutineScope()
    val context = LocalContext.current
    val view = LocalView.current

    var textState by remember { mutableStateOf(TextFieldValue("")) }
    var importing by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<BatchSourceImportResult?>(null) }

    /**
     * 是否处于「系统输入法文本输入态」。
     * 默认 false：输入框以 readOnly 方式持焦，Compose 不会为它建立输入法会话，
     * 遥控器方向键因此不会被系统输入法窗口（独立窗口，App 抢不回焦点）吞掉；
     * 只有用户按「键盘图标」或在输入框上按确定时才切到 true 并拉起输入法。
     */
    var imeMode by remember { mutableStateOf(false) }

    val inputFocusRequester = remember { FocusRequester() }
    val startFocusRequester = remember { FocusRequester() }
    // 软键盘每个按键一个焦点锚点：所有方向键跳转都走锚点，落点确定、不越界、不丢焦点
    val keyFocusRequesters = remember {
        BATCH_KEYBOARD_ROWS.map { row -> List(row.size) { FocusRequester() } }
    }

    /** 收起系统输入法，退回「遥控器导航态」 */
    fun exitImeMode() {
        imeMode = false
        runCatching {
            val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.hideSoftInputFromWindow(view.windowToken, 0)
        }
    }

    /** 焦点交给输入框并拉起系统输入法：键盘图标按钮与「输入框上按确定」都走这里 */
    fun requestImeOnInput() {
        imeMode = true
        runCatching { inputFocusRequester.requestFocus() }
        // 输入法会话是在成为可编辑态之后才建立的，等一帧再 showSoftInput，避免「唤不起键盘」
        coroutineScope.launch {
            delay(80)
            runCatching {
                val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE)
                        as? InputMethodManager
                imm?.showSoftInput(view, InputMethodManager.SHOW_IMPLICIT)
            }
        }
    }

    /** 焦点从输入框下移到软键盘首行首键 */
    fun focusKeyboardFromInput() {
        exitImeMode()
        runCatching { keyFocusRequesters.first().first().requestFocus() }
    }

    /** 焦点精确落到软键盘的 (row, col)，超出范围时收敛到最近的合法按键 */
    fun focusKeyboardKey(row: Int, col: Int) {
        val safeRow = row.coerceIn(0, keyFocusRequesters.lastIndex)
        val safeCol = col.coerceIn(0, keyFocusRequesters[safeRow].lastIndex)
        runCatching { keyFocusRequesters[safeRow][safeCol].requestFocus() }
    }

    /**
     * 软键盘方向键跳转（返回 true 表示已消费，不再触发默认焦点搜索）
     * 左右在行内循环、上下跨行落同列；首行向上回到输入框，末行向下落到「开始添加」，
     * 保证任何方向键都有明确落点，不会出现「按了没反应 / 焦点跑到弹窗外」。
     */
    fun navigateKeyboard(row: Int, col: Int, key: Key): Boolean {
        val rowKeys = keyFocusRequesters[row]

        when (key) {
            Key.DirectionLeft -> focusKeyboardKey(row, if (col == 0) rowKeys.lastIndex else col - 1)
            Key.DirectionRight -> focusKeyboardKey(
                row,
                if (col >= rowKeys.lastIndex) 0 else col + 1,
            )

            Key.DirectionUp -> if (row == 0) {
                // 键盘首行按上：回到上方多行输入框（导航态，不弹输入法）
                exitImeMode()
                runCatching { inputFocusRequester.requestFocus() }
            } else {
                focusKeyboardKey(row - 1, col)
            }

            Key.DirectionDown -> if (row == keyFocusRequesters.lastIndex) {
                runCatching { startFocusRequester.requestFocus() }
            } else {
                focusKeyboardKey(row + 1, col)
            }

            else -> return false
        }

        return true
    }

    // 打开弹窗后焦点落在输入框（导航态，不弹输入法），按「下」即可进键盘区；
    // 首帧节点可能还没挂载，重试几帧再交焦点，避免「弹窗打开却没有光标」
    LaunchedEffect(Unit) {
        repeat(4) {
            if (runCatching { inputFocusRequester.requestFocus() }.isSuccess) {
                return@LaunchedEffect
            }
            delay(40)
        }
    }

    /** 开始批量识别：全程 runCatching 兜底，失败只提示，不闪退 */
    fun startImport() {
        if (importing) return

        val text = textState.text
        if (text.isBlank()) {
            LeanbackToastState.I.showToast("请先粘贴源地址，每行一个")
            return
        }

        importing = true
        coroutineScope.launch {
            val importResult = runCatching { SourceBatchImporter.importBatch(text) }
                .getOrElse { ex ->
                    if (ex is CancellationException) throw ex
                    BatchSourceImportResult(message = "添加失败：${ex.message ?: "未知错误"}")
                }
            importing = false
            result = importResult
            if (importResult.successCount > 0) onImported()
            LeanbackToastState.I.showToast(importResult.message)
        }
    }

    AlertDialog(
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = modifier,
        onDismissRequest = {
            // 退出弹窗时先收起输入法，避免它残留到设置页上继续吃方向键
            exitImeMode()
            if (!importing) onDismissRequest()
        },
        confirmButton = { Text("每行一个地址；# 或 // 开头的行会被忽略") },
        title = { Text("批量添加源") },
        text = {
            // 内容可滚动：小屏电视上「说明 + 输入框 + 键盘 + 汇总」可能超出弹窗高度，
            // 滚动容器会把获得焦点的控件自动带入可视区，焦点高亮始终可见
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "支持直播 m3u、#genre# 直播列表、点播 m3u、苹果CMS JSON/XML、TVBox 单仓/多仓；" +
                            "也可粘贴 TXT 清单地址，应用会下载后按行解析；重复地址自动跳过。",
                    style = MaterialTheme.typography.bodySmall,
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    BatchSourceTextField(
                        modifier = Modifier.weight(1f),
                        value = textState,
                        onValueChange = { textState = it },
                        focusRequester = inputFocusRequester,
                        imeMode = imeMode,
                        onRequestIme = { requestImeOnInput() },
                        onMoveDown = { focusKeyboardFromInput() },
                    )

                    // 键盘图标按钮：语义是「把焦点交给输入框并拉起输入法」，
                    // 不是在键盘区内部循环，也不是切换键盘页
                    BatchSourceImeButton(
                        imeMode = imeMode,
                        onSelect = { requestImeOnInput() },
                    )
                }

                BatchSourceKeyboard(
                    keyFocusRequesters = keyFocusRequesters,
                    onKey = { textState = textState.insertText(it) },
                    onBackspace = { textState = textState.deleteBackward() },
                    onNewline = { textState = textState.insertText("\n") },
                    onNavigate = { row, col, key -> navigateKeyboard(row, col, key) },
                )

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .onPreviewKeyEvent { event ->
                            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false

                            when (event.key) {
                                // 操作按钮向上回到键盘末行；向下没有控件，消费掉避免焦点丢失
                                Key.DirectionUp -> {
                                    focusKeyboardKey(keyFocusRequesters.lastIndex, 1)
                                    true
                                }

                                Key.DirectionDown -> true
                                else -> false
                            }
                        },
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        LeanbackActionButton(
                            text = if (importing) "正在识别…" else "开始添加",
                            focusRequester = startFocusRequester,
                            onSelect = { startImport() },
                        )
                        LeanbackActionButton(
                            text = "清空",
                            onSelect = { textState = TextFieldValue("") },
                        )
                        LeanbackActionButton(
                            text = "关闭",
                            onSelect = { if (!importing) onDismissRequest() },
                        )
                    }
                }

                if (importing) {
                    Text("正在逐条识别，请稍候…", style = MaterialTheme.typography.bodySmall)
                }

                result?.let { BatchSourceImportSummary(it) }
            }
        },
    )
}

/**
 * 批量地址输入框（多行文本）
 *
 * 遥控器规则：
 * - 导航态（[imeMode] = false）下用 readOnly 持焦：Compose 不会为只读输入框建立输入法会话，
 *   系统输入法窗口就不会抢走方向键——这正是原来「焦点进了键盘区就回不到输入框」的根因之一；
 * - 「下」永远离开输入框进入键盘区（不再受「光标是否已在最后一行」限制），
 *   「上」留在输入框（上方无可聚焦控件），确认键进入文本输入态并拉起输入法。
 */
@Composable
private fun BatchSourceTextField(
    modifier: Modifier = Modifier,
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    focusRequester: FocusRequester,
    imeMode: Boolean,
    onRequestIme: () -> Unit,
    onMoveDown: () -> Unit,
) {
    var isFocused by remember { mutableStateOf(false) }

    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        // 只读态 = 不建立输入法会话，方向键可在 App 内自由移动；可编辑态 = 显式文本输入
        readOnly = !imeMode,
        textStyle = MaterialTheme.typography.bodySmall.copy(
            color = MaterialTheme.colorScheme.onSurface,
        ),
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        modifier = modifier
            .heightIn(min = 72.dp, max = 120.dp)
            .focusRequester(focusRequester)
            .onFocusChanged { isFocused = it.isFocused }
            .background(
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = RoundedCornerShape(8.dp),
            )
            .border(
                width = 2.dp,
                color = if (isFocused) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.outline,
                shape = RoundedCornerShape(8.dp),
            )
            .padding(10.dp)
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false

                when (event.key) {
                    Key.DirectionDown -> {
                        onMoveDown()
                        true
                    }

                    // 上方没有可聚焦控件：消费掉，焦点留在输入框，不会「按了没反应」地丢焦点
                    Key.DirectionUp -> true

                    // 确认键进入文本输入态并拉起输入法（与键盘图标按钮同义）
                    Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> {
                        onRequestIme()
                        true
                    }

                    else -> false
                }
            },
        decorationBox = { innerTextField ->
            if (value.text.isEmpty()) {
                Text(
                    text = "每行粘贴一个直播源或点播源地址",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            innerTextField()
        },
    )
}

/**
 * 键盘图标按钮
 * 按下即：把焦点交给输入框 + 拉起系统输入法（文本框进入可编辑态），
 * 高亮用主色背景 + 亮色描边，让用户清楚当前是否处于文本输入态。
 */
@Composable
private fun BatchSourceImeButton(
    imeMode: Boolean,
    modifier: Modifier = Modifier,
    onSelect: () -> Unit = {},
) {
    var isFocused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        targetValue = if (isFocused) 1.06f else 1f,
        label = "batchImeButtonScale",
    )
    val active = isFocused || imeMode

    Box(
        modifier = modifier
            .scale(scale)
            .size(48.dp)
            .onFocusChanged { isFocused = it.isFocused }
            .clip(RoundedCornerShape(8.dp))
            .background(
                if (active) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.surfaceVariant
            )
            .border(
                width = 2.dp,
                color = if (isFocused) MaterialTheme.colorScheme.onPrimary else Color.Transparent,
                shape = RoundedCornerShape(8.dp),
            )
            .focusable()
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false

                when (event.key) {
                    // 按下即生效：一次确认就切到文本输入态，不需要再按一次
                    Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> {
                        onSelect()
                        true
                    }

                    else -> false
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.Filled.Keyboard,
            contentDescription = "调起输入法",
            tint = if (active) MaterialTheme.colorScheme.onPrimary
            else MaterialTheme.colorScheme.onSurface,
        )
    }
}

/**
 * 遥控器软键盘
 * 所有按键可聚焦并带高亮；方向键由 [onNavigate] 统一按「锚点」跳转，不做几何搜索，
 * 因此左右不会跑出键盘区、上下可以稳定到达输入框（首行）与操作按钮（末行）。
 */
@Composable
private fun BatchSourceKeyboard(
    keyFocusRequesters: List<List<FocusRequester>>,
    onKey: (String) -> Unit = {},
    onBackspace: () -> Unit = {},
    onNewline: () -> Unit = {},
    onNavigate: (row: Int, col: Int, key: Key) -> Boolean = { _, _, _ -> false },
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        BATCH_KEYBOARD_ROWS.forEachIndexed { rowIndex, rowKeys ->
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                rowKeys.forEachIndexed { colIndex, keySpec ->
                    BatchSourceKeyButton(
                        modifier = Modifier
                            .weight(1f)
                            .height(32.dp),
                        text = keySpec.label,
                        focusRequester = keyFocusRequesters[rowIndex][colIndex],
                        onSelect = {
                            when (keySpec) {
                                is BatchSourceKey.CharKey -> onKey(keySpec.value)
                                BatchSourceKey.Backspace -> onBackspace()
                                BatchSourceKey.Newline -> onNewline()
                            }
                        },
                        onNavigate = { key -> onNavigate(rowIndex, colIndex, key) },
                    )
                }
            }
        }
    }
}

/** 软键盘单个按键：可聚焦 + 焦点高亮 + 确认键按下即触发 */
@Composable
private fun BatchSourceKeyButton(
    text: String,
    focusRequester: FocusRequester,
    modifier: Modifier = Modifier,
    onSelect: () -> Unit = {},
    onNavigate: (Key) -> Boolean = { false },
) {
    var isFocused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        targetValue = if (isFocused) 1.08f else 1f,
        label = "batchKeyScale",
    )

    Box(
        modifier = modifier
            .scale(scale)
            .focusRequester(focusRequester)
            .onFocusChanged { isFocused = it.isFocused }
            .clip(RoundedCornerShape(6.dp))
            .background(
                if (isFocused) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.surfaceVariant
            )
            .border(
                width = 2.dp,
                color = if (isFocused) MaterialTheme.colorScheme.onPrimary else Color.Transparent,
                shape = RoundedCornerShape(6.dp),
            )
            .focusable()
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false

                when (event.key) {
                    // 确认键在 ACTION_DOWN 立即触发，保证一次按键即生效（不再等 UP）
                    Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> {
                        onSelect()
                        true
                    }

                    else -> onNavigate(event.key)
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = if (isFocused) MaterialTheme.colorScheme.onPrimary
            else MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
        )
    }
}

/** 在光标处插入软键盘字符，光标停在插入内容之后 */
private fun TextFieldValue.insertText(text: String): TextFieldValue {
    val start = selection.start.coerceIn(0, this.text.length)
    val end = selection.end.coerceIn(0, this.text.length)
    val from = minOf(start, end)
    val to = maxOf(start, end)
    val newText = this.text.replaceRange(from, to, text)
    return TextFieldValue(newText, TextRange(from + text.length))
}

/** 退格：有选区时删选区，否则删光标前一个字符 */
private fun TextFieldValue.deleteBackward(): TextFieldValue {
    val start = selection.start.coerceIn(0, text.length)
    val end = selection.end.coerceIn(0, text.length)
    val from = minOf(start, end)
    val to = maxOf(start, end)

    if (from != to) {
        return TextFieldValue(text.removeRange(from, to), TextRange(from))
    }
    if (from == 0) return this

    return TextFieldValue(text.removeRange(from - 1, from), TextRange(from - 1))
}

/**
 * 批量添加结果汇总：成功/重复/不支持数量 + 前几条不支持的原因
 */
@Composable
private fun BatchSourceImportSummary(result: BatchSourceImportResult) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(result.message, style = MaterialTheme.typography.bodySmall)

        result.successList.take(3).forEach { item ->
            Text(
                text = "成功 ${item.type} · ${item.url}（${item.detail}）",
                style = MaterialTheme.typography.bodySmall,
                maxLines = 2,
            )
        }

        result.unsupportedList.take(5).forEach { item ->
            Text(
                text = "不支持 ${item.url}：${item.reason}",
                style = MaterialTheme.typography.bodySmall,
                maxLines = 2,
            )
        }

        if (result.unsupportedList.size > 5) {
            Text(
                text = "……另有 ${result.unsupportedList.size - 5} 条不支持，可在扫码设置页查看",
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}
