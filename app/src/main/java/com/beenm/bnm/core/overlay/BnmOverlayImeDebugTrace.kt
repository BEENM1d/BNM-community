package com.beenm.bnm.core.overlay

import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import android.view.inputmethod.CompletionInfo
import android.view.inputmethod.CorrectionInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputConnectionWrapper
import com.beenm.bnm.BuildConfig
import java.util.concurrent.atomic.AtomicInteger

/**
 * 仅调试包启用的 IME 回调追踪机制（core 层通用工具，任何悬浮窗插件都能用）。
 *
 * 华为 + 搜狗“点候选词没反应”要区分三种情况：
 *  - 输入法根本没往这个 InputConnection 发 commitText / setComposingText；
 *  - 发了，但我们的 EditText 没接收（返回 false / 抛异常）；
 *  - 输入法在给一个已经 closeConnection 的旧会话发消息。
 * 每个连接都带自增 id + 输入框标签，日志里能直接看出输入法到底在跟谁说话。
 *
 * release 构建里 [enabled] 恒为 false，[wrap] 原样返回，不产生任何额外对象。
 */
object BnmOverlayImeDebugTrace {
    val enabled: Boolean get() = BuildConfig.DEBUG

    @Volatile
    private var sink: ((String) -> Unit)? = null

    private val nextConnectionId = AtomicInteger(1)

    private val eventCounter = AtomicInteger(0)

    /** 已经收到的 InputConnection 回调总数；长时间不增长说明输入法根本没连上输入框。 */
    val eventCount: Int get() = eventCounter.get()

    internal fun noteEvent() {
        eventCounter.incrementAndGet()
    }

    /** 由宿主安装日志出口；不安装时退回 logcat（tag=BNM_IME_TRACE）。 */
    fun installSink(logger: ((String) -> Unit)?) {
        sink = logger
    }

    fun log(message: String) {
        if (!enabled) return
        val target = sink
        if (target != null) {
            runCatching { target(message) }
                .onFailure { Log.w("BNM_IME_TRACE", "sink failed: ${it.message}", it) }
        } else {
            Log.i("BNM_IME_TRACE", message)
        }
    }

    fun wrap(base: InputConnection?, label: String): InputConnection? {
        if (!enabled || base == null) return base
        return TracingInputConnection(
            base = base,
            connectionId = nextConnectionId.getAndIncrement(),
            label = label
        )
    }

    fun previewText(value: CharSequence?): String {
        if (value == null) return "null"
        val text = value.toString().replace('\n', ' ').replace('\r', ' ')
        return "len=${value.length} preview=" + text.take(120)
    }
}

private class TracingInputConnection(
    base: InputConnection,
    private val connectionId: Int,
    private val label: String
) : InputConnectionWrapper(base, false) {

    private val tag: String = "ic#$connectionId[$label]"

    private inline fun <T> trace(name: String, detail: () -> String, block: () -> T): T {
        val start = SystemClock.uptimeMillis()
        BnmOverlayImeDebugTrace.noteEvent()
        BnmOverlayImeDebugTrace.log("ime.ic.$name enter $tag ${detail()}")
        val result = runCatching(block)
        BnmOverlayImeDebugTrace.log(
            "ime.ic.$name exit $tag result=${result.getOrNull()} ok=${result.isSuccess} " +
                "elapsedMs=${SystemClock.uptimeMillis() - start} detail=${detail()}"
        )
        return result.getOrThrow()
    }

    override fun setComposingText(text: CharSequence?, newCursorPosition: Int): Boolean =
        trace("setComposingText", { "text=${BnmOverlayImeDebugTrace.previewText(text)} cursor=$newCursorPosition" }) {
            super.setComposingText(text, newCursorPosition)
        }

    override fun setComposingRegion(start: Int, end: Int): Boolean =
        trace("setComposingRegion", { "start=$start end=$end" }) {
            super.setComposingRegion(start, end)
        }

    override fun finishComposingText(): Boolean =
        trace("finishComposingText", { "" }) { super.finishComposingText() }

    override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean =
        trace("commitText", { "text=${BnmOverlayImeDebugTrace.previewText(text)} cursor=$newCursorPosition" }) {
            super.commitText(text, newCursorPosition)
        }

    override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean =
        trace("deleteSurroundingText", { "before=$beforeLength after=$afterLength" }) {
            super.deleteSurroundingText(beforeLength, afterLength)
        }

    override fun deleteSurroundingTextInCodePoints(beforeLength: Int, afterLength: Int): Boolean =
        trace("deleteSurroundingTextInCodePoints", { "before=$beforeLength after=$afterLength" }) {
            super.deleteSurroundingTextInCodePoints(beforeLength, afterLength)
        }

    override fun sendKeyEvent(event: KeyEvent?): Boolean =
        trace("sendKeyEvent", { "event=$event" }) {
            super.sendKeyEvent(event)
        }

    override fun performEditorAction(editorAction: Int): Boolean =
        trace("performEditorAction", { "action=$editorAction" }) {
            super.performEditorAction(editorAction)
        }

    override fun performContextMenuAction(id: Int): Boolean =
        trace("performContextMenuAction", { "id=$id" }) {
            super.performContextMenuAction(id)
        }

    override fun setSelection(start: Int, end: Int): Boolean =
        trace("setSelection", { "start=$start end=$end" }) {
            super.setSelection(start, end)
        }

    override fun beginBatchEdit(): Boolean =
        trace("beginBatchEdit", { "" }) { super.beginBatchEdit() }

    override fun endBatchEdit(): Boolean =
        trace("endBatchEdit", { "" }) { super.endBatchEdit() }

    override fun requestCursorUpdates(cursorUpdateMode: Int): Boolean =
        trace("requestCursorUpdates", { "mode=$cursorUpdateMode" }) {
            super.requestCursorUpdates(cursorUpdateMode)
        }

    override fun commitCompletion(text: CompletionInfo?): Boolean =
        trace("commitCompletion", { "text=$text" }) {
            super.commitCompletion(text)
        }

    override fun commitCorrection(correctionInfo: CorrectionInfo?): Boolean =
        trace("commitCorrection", { "info=$correctionInfo" }) {
            super.commitCorrection(correctionInfo)
        }

    override fun getTextBeforeCursor(length: Int, flags: Int): CharSequence? =
        trace("getTextBeforeCursor", { "length=$length flags=$flags" }) {
            super.getTextBeforeCursor(length, flags)
        }

    override fun getTextAfterCursor(length: Int, flags: Int): CharSequence? =
        trace("getTextAfterCursor", { "length=$length flags=$flags" }) {
            super.getTextAfterCursor(length, flags)
        }

    override fun getSelectedText(flags: Int): CharSequence? =
        trace("getSelectedText", { "flags=$flags" }) {
            super.getSelectedText(flags)
        }

    override fun getCursorCapsMode(reqModes: Int): Int =
        trace("getCursorCapsMode", { "reqModes=$reqModes" }) {
            super.getCursorCapsMode(reqModes)
        }

    override fun closeConnection() {
        BnmOverlayImeDebugTrace.noteEvent()
        BnmOverlayImeDebugTrace.log("ime.ic.closeConnection enter $tag")
        BnmOverlayImeDebugTrace.log(
            "ime.ic.closeConnection stack $tag=" + Throwable().stackTrace.take(12).joinToString(" <- ") {
                it.className.substringAfterLast('.') + "." + it.methodName + ":" + it.lineNumber
            }
        )
        runCatching { super.closeConnection() }
            .onFailure {
                BnmOverlayImeDebugTrace.log(
                    "ime.ic.closeConnection error $tag=${it.javaClass.simpleName}:${it.message.orEmpty()}"
                )
            }
        BnmOverlayImeDebugTrace.log("ime.ic.closeConnection exit $tag")
    }
}
