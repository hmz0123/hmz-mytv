package top.yogiczy.mytv.ui.screens.leanback.toast

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.consumeAsFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import top.yogiczy.mytv.ui.screens.leanback.toast.LeanbackToastProperty.Companion.toMs
import java.util.UUID

@Stable
class LeanbackToastState(private val coroutineScope: CoroutineScope) {
    private var _visible by mutableStateOf(false)
    val visible get() = _visible

    private var _current by mutableStateOf(LeanbackToastProperty())
    val current get() = _current

    private fun showToast(toast: LeanbackToastProperty) {
        coroutineScope.launch {
            if (_visible && _current.id != toast.id) {
                _visible = false
                delay(300)
            }

            _current = toast
            _visible = true
            channel.trySend(toast.duration.toMs())
        }
    }

    fun showToast(
        message: String,
        duration: LeanbackToastProperty.Duration = LeanbackToastProperty.Duration.Default,
        id: String = UUID.randomUUID().toString(),
    ) {
        showToast(LeanbackToastProperty(message = message, duration = duration, id = id))
    }

    private val channel = Channel<Int>(Channel.CONFLATED)

    @OptIn(FlowPreview::class)
    suspend fun observe() {
        channel.consumeAsFlow().debounce { it.toLong() }.collect { _visible = false }
    }

    companion object {
        // TODO 这种方法可能违反了 Compose 的规则
        lateinit var I: LeanbackToastState
            private set

        /** 早于首次组合的回调（如 HttpServer）暂存的提示，避免访问未初始化单例崩溃 */
        private val pendingToasts = mutableListOf<Pair<String, String>>()

        /** 供早于 Compose 组合的后台服务安全弹提示：未就绪时暂存，组合完成后回放 */
        fun showToastIfReady(message: String, id: String = UUID.randomUUID().toString()) {
            if (::I.isInitialized) {
                I.showToast(message, id = id)
            } else {
                synchronized(pendingToasts) { pendingToasts.add(message to id) }
            }
        }

        /** 首次组合出 ToastState 时绑定单例并回放暂存提示 */
        internal fun attach(state: LeanbackToastState) {
            I = state
            synchronized(pendingToasts) {
                pendingToasts.forEach { (message, id) -> state.showToast(message, id = id) }
                pendingToasts.clear()
            }
        }
    }
}

@Composable
fun rememberLeanbackToastState(): LeanbackToastState {
    val coroutineScope = rememberCoroutineScope()

    return remember {
        LeanbackToastState(coroutineScope)
    }.also {
        LeanbackToastState.attach(it)
        LaunchedEffect(it) { it.observe() }
    }
}

data class LeanbackToastProperty(
    val message: String = "",
    val duration: Duration = Duration.Default,
    val id: String = UUID.randomUUID().toString(),
) {
    sealed interface Duration {
        data object Default : Duration
        data class Custom(val duration: Int) : Duration
    }

    companion object {
        fun Duration.toMs(): Int = when (val it = this) {
            is Duration.Default -> 2300
            is Duration.Custom -> it.duration
        }
    }
}