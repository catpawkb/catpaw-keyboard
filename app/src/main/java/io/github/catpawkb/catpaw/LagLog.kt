package io.github.catpawkb.catpaw

import android.content.Context
import android.os.SystemClock
import android.view.Choreographer
import android.view.KeyEvent
import android.view.inputmethod.ExtractedText
import android.view.inputmethod.ExtractedTextRequest
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputConnectionWrapper
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 卡頓紀錄（開發者區域裡開關，預設關）：打字覺得「按下去卡一下字才出來」時，找出慢在哪裡。
 *
 * 每按一下：從手指放開開始算，到鍵盤下一次畫好為止花多久，分成
 * 處理按鍵（組字、選字）、送字給 App（等對方 App 收字）、存學習紀錄、畫鍵盤。
 * 按完一秒內畫面有卡住（兩格畫面隔太久）也記。只記慢的，最多留 [MAX_LINES] 筆。
 *
 * 記的是時間和情況（哪一頁、組了幾個音、有沒有動畫、哪個主題、在哪個 App 打字），不記打的字。
 * 只存在手機裡（App 沒有網路權限），要自己複製才會給別人。
 */
object LagLog {
    const val PREF = "lag_log"
    const val DIR = "lag"
    const val FILE = "lag.txt"
    const val MAX_LINES = 200
    /** 超過這麼久才記（毫秒） */
    const val SLOW_MS = 150L
    /** 按完之後看多久的畫面（毫秒） */
    private const val WATCH_MS = 1000L

    @Volatile var enabled = false

    fun file(ctx: Context) = File(File(ctx.filesDir, DIR), FILE)

    fun load(ctx: Context) { enabled = Prefs(ctx).sp.getBoolean(PREF, false) }

    fun setEnabled(ctx: Context, on: Boolean) {
        Prefs(ctx).sp.edit().putBoolean(PREF, on).apply()
        enabled = on
    }

    fun lines(ctx: Context): List<String> = file(ctx).takeIf { it.exists() }?.readLines()?.filter { it.isNotBlank() } ?: emptyList()

    fun clear(ctx: Context) { file(ctx).delete() }

    // ---------- 這一下按鍵的分段時間（奈秒） ----------

    private var icNs = 0L
    private var learnNs = 0L
    private var drawMaxNs = 0L
    private var draws = 0

    /** 送字給 App（InputConnection）花的時間 */
    fun ic(ns: Long) { if (enabled) icNs += ns }

    /** 存學習紀錄：量 block 花多久 */
    inline fun <T> learn(block: () -> T): T {
        if (!enabled) return block()
        val t0 = System.nanoTime()
        try { return block() } finally { learned(System.nanoTime() - t0) }
    }

    fun learned(ns: Long) { learnNs += ns }

    /** 鍵盤畫了一次 */
    fun drew(ns: Long) {
        draws++
        if (ns > drawMaxNs) drawMaxNs = ns
    }

    /**
     * 量一下按鍵（或選字、快捷列）：block 是原本的處理。
     * @param eventTime 手指放開的時間（SystemClock.uptimeMillis）；太舊的話（不是剛剛按的）就從現在算
     * @param context 當時的情況（哪一頁、組了幾個音…），有慢的才問
     */
    fun <T> track(ctx: Context, what: String, eventTime: Long, context: () -> String, block: () -> T): T {
        if (!enabled) return block()
        val now = SystemClock.uptimeMillis()
        val start = if (eventTime in (now - 1000)..now) eventTime else now
        icNs = 0; learnNs = 0; drawMaxNs = 0; draws = 0
        val t0 = System.nanoTime()
        val result = block()
        val handleNs = System.nanoTime() - t0
        val ic = icNs
        val learn = learnNs
        // 等畫面：下一格畫好才算「字出來了」；之後一秒內看有沒有卡住
        val app = ctx.applicationContext
        val ch = Choreographer.getInstance()
        var firstDone = -1L
        var last = -1L
        var maxGap = 0L
        val watch = object : Choreographer.FrameCallback {
            override fun doFrame(frameNs: Long) {
                val t = SystemClock.uptimeMillis()
                if (last >= 0) maxGap = maxOf(maxGap, t - last)
                // 第二格開始時，第一格（按完之後的那次重畫）已經畫好了
                if (last >= 0 && firstDone < 0) firstDone = t
                last = t
                if (t - start < WATCH_MS) { ch.postFrameCallback(this); return }
                val total = (if (firstDone >= 0) firstDone else t) - start
                if (total >= SLOW_MS || maxGap >= SLOW_MS || handleNs / 1_000_000 >= SLOW_MS) {
                    record(app, what, total, handleNs, ic, learn, drawMaxNs, draws, maxGap, context())
                }
            }
        }
        ch.postFrameCallback(watch)
        return result
    }

    private fun ms(ns: Long) = (ns + 500_000) / 1_000_000

    internal fun record(ctx: Context, what: String, totalMs: Long, handleNs: Long, icNs: Long, learnNs: Long,
                        drawMaxNs: Long, draws: Int, maxGapMs: Long, context: String) {
        val time = SimpleDateFormat("MM-dd HH:mm:ss", Locale.TAIWAN).format(Date())
        val line = "$time｜$what｜放開到畫好 ${totalMs}ms｜處理 ${ms(handleNs)}ms" +
            "（送字給 App ${ms(icNs)}ms、存學習紀錄 ${ms(learnNs)}ms）｜畫鍵盤最久 ${ms(drawMaxNs)}ms（畫了 $draws 次）" +
            "｜畫面最久卡 ${maxGapMs}ms｜$context"
        try {
            val f = file(ctx).apply { parentFile?.mkdirs() }
            val old = if (f.exists()) f.readLines().filter { it.isNotBlank() } else emptyList()
            f.writeText((old + line).takeLast(MAX_LINES).joinToString("\n") + "\n")
        } catch (_: Exception) {
        }
    }

    /** 包住送字的通道：量每一次跟對方 App 溝通花多久 */
    class TimedConnection(target: InputConnection) : InputConnectionWrapper(target, false) {
        private inline fun <T> t(block: () -> T): T {
            val t0 = System.nanoTime()
            try { return block() } finally { ic(System.nanoTime() - t0) }
        }
        override fun commitText(text: CharSequence?, newCursorPosition: Int) = t { super.commitText(text, newCursorPosition) }
        override fun setComposingText(text: CharSequence?, newCursorPosition: Int) = t { super.setComposingText(text, newCursorPosition) }
        override fun finishComposingText() = t { super.finishComposingText() }
        override fun deleteSurroundingText(beforeLength: Int, afterLength: Int) = t { super.deleteSurroundingText(beforeLength, afterLength) }
        override fun getTextBeforeCursor(n: Int, flags: Int) = t { super.getTextBeforeCursor(n, flags) }
        override fun getTextAfterCursor(n: Int, flags: Int) = t { super.getTextAfterCursor(n, flags) }
        override fun getSelectedText(flags: Int) = t { super.getSelectedText(flags) }
        override fun getExtractedText(request: ExtractedTextRequest?, flags: Int): ExtractedText? = t { super.getExtractedText(request, flags) }
        override fun sendKeyEvent(event: KeyEvent?) = t { super.sendKeyEvent(event) }
        override fun setSelection(start: Int, end: Int) = t { super.setSelection(start, end) }
        override fun performEditorAction(editorAction: Int) = t { super.performEditorAction(editorAction) }
        override fun beginBatchEdit() = t { super.beginBatchEdit() }
        override fun endBatchEdit() = t { super.endBatchEdit() }
    }
}
