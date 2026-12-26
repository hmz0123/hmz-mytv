package top.yogiczy.mytv.utils

import android.util.Log
import kotlinx.serialization.Serializable
import top.yogiczy.mytv.data.utils.Constants
import java.util.concurrent.CopyOnWriteArrayList

/**
 * 日志工具类
 */
class Logger private constructor(
    private val tag: String
) {
    fun d(message: String, throwable: Throwable? = null) {
        Log.d(tag, message, throwable)
        // addHistoryItem(HistoryItem(LevelType.DEBUG, tag, message, throwable?.message))
    }

    fun i(message: String, throwable: Throwable? = null) {
        Log.i(tag, message, throwable)
        addHistoryItem(HistoryItem(LevelType.INFO, tag, message, throwable?.message))
    }

    fun w(message: String, throwable: Throwable? = null) {
        Log.w(tag, message, throwable)
        addHistoryItem(HistoryItem(LevelType.WARN, tag, message, throwable?.message))
    }

    fun e(message: String, throwable: Throwable? = null) {
        Log.e(tag, message, throwable)
        addHistoryItem(HistoryItem(LevelType.ERROR, tag, message, throwable?.message))
    }

    fun wtf(message: String, throwable: Throwable? = null) {
        Log.wtf(tag, message, throwable)
        addHistoryItem(HistoryItem(LevelType.ERROR, tag, message, throwable?.message))
    }

    companion object {
        fun create(tag: String) = Logger(tag)

        /**
         * 日志环形缓冲
         * 用 CopyOnWriteArrayList 保证线程安全：日志会同时从 IO 协程、OkHttp 回调、探活协程写入，
         * 普通 ArrayList 并发 add/remove 会抛 ArrayIndexOutOfBoundsException / ConcurrentModificationException
         */
        private val _history = CopyOnWriteArrayList<HistoryItem>()

        /** 返回快照，序列化（HTTP 日志页）时不会被并发写入干扰 */
        val history: List<HistoryItem>
            get() = _history.toList()

        fun addHistoryItem(item: HistoryItem) {
            _history.add(item)
            while (_history.size > Constants.LOG_HISTORY_MAX_SIZE) {
                _history.removeAt(0)
            }
        }
    }

    enum class LevelType {
        DEBUG, INFO, WARN, ERROR
    }

    @Serializable
    data class HistoryItem(
        val level: LevelType,
        val tag: String,
        val message: String,
        val cause: String? = null,
        val time: Long = System.currentTimeMillis(),
    )
}

/**
 * 注入日志
 */
abstract class Loggable(private val tag: String? = null) {
    protected val log: Logger
        get() = Logger.create(tag ?: javaClass.simpleName)
}