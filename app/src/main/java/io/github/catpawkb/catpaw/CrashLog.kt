package io.github.catpawkb.catpaw

import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Build
import android.os.Bundle
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 閃退紀錄：App 閃退時，把錯誤訊息存成一個文字檔（只存在手機裡，App 沒有網路權限，傳不出去）。
 * 使用者可以在設定的「開發者區域」→「閃退紀錄」看、複製給開發者、清除。
 *
 * 記的東西：時間、App 版本、Android 版本、手機型號、當時在哪個畫面、錯誤訊息和程式的呼叫順序。
 * 不記打的字、剪貼簿、設定內容。
 */
object CrashLog {
    const val DIR = "crash"
    /** 最多留幾筆（舊的自動刪掉） */
    const val MAX_FILES = 5
    /** 一筆最多多長（太長的錯誤訊息截掉，免得複製時太大） */
    const val MAX_CHARS = 16_000
    private const val SEEN_KEY = "crash_seen"

    fun dir(ctx: Context) = File(ctx.filesDir, DIR)

    /** 最近的在最前面 */
    fun list(ctx: Context): List<File> =
        dir(ctx).listFiles { f -> f.isFile && f.name.startsWith("crash_") && f.name.endsWith(".txt") }
            ?.sortedByDescending { it.name } ?: emptyList()

    fun clear(ctx: Context) { dir(ctx).listFiles()?.forEach { it.delete() } }

    /** 有沒有還沒看過的閃退紀錄（首頁要不要提醒） */
    fun hasUnseen(ctx: Context): Boolean {
        val newest = list(ctx).firstOrNull() ?: return false
        return timeOf(newest) > Prefs(ctx).sp.getLong(SEEN_KEY, 0L)
    }

    fun markSeen(ctx: Context) {
        val newest = list(ctx).firstOrNull() ?: return
        Prefs(ctx).sp.edit().putLong(SEEN_KEY, timeOf(newest)).apply()
    }

    /** 檔名裡的時間（毫秒） */
    fun timeOf(f: File): Long = f.name.removePrefix("crash_").substringBefore('_').substringBefore('.').toLongOrNull() ?: 0L

    /** 給人看的時間 */
    fun timeText(ms: Long): String = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.TAIWAN).format(Date(ms))

    /** 錯誤的第一行（列表上顯示用） */
    fun summary(f: File): String = f.useLines { lines -> lines.firstOrNull { it.startsWith("錯誤：") }?.removePrefix("錯誤：") } ?: ""

    /** 寫一筆紀錄，回傳檔案 */
    fun write(ctx: Context, thread: Thread, e: Throwable, now: Long = System.currentTimeMillis()): File {
        val d = dir(ctx).apply { mkdirs() }
        var f = File(d, "crash_$now.txt")
        var n = 1
        while (f.exists()) f = File(d, "crash_${now}_${n++}.txt")
        f.writeText(format(ctx, thread, e, now))
        // 只留最新的幾筆
        list(ctx).drop(MAX_FILES).forEach { it.delete() }
        return f
    }

    fun format(ctx: Context, thread: Thread, e: Throwable, now: Long): String {
        val ver = try {
            val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
            "${pi.versionName} (${if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode else @Suppress("DEPRECATION") pi.versionCode.toLong()})"
        } catch (_: Exception) {
            "?"
        }
        val trace = StringWriter().also { e.printStackTrace(PrintWriter(it)) }.toString()
        val text = buildString {
            append("貓爪鍵盤 閃退紀錄\n")
            append("時間：").append(timeText(now)).append('\n')
            append("App：").append(ctx.packageName).append(' ').append(ver).append('\n')
            append("Android：").append(Build.VERSION.RELEASE).append("（API ").append(Build.VERSION.SDK_INT).append("）\n")
            append("手機：").append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append('\n')
            append("畫面：").append(lastScreen ?: "（不在設定或主題工作室，可能是鍵盤本身）").append('\n')
            append("執行緒：").append(thread.name).append('\n')
            append("錯誤：").append(e.javaClass.name).append(e.message?.let { "：" + it.lineSequence().first().take(200) } ?: "").append("\n\n")
            append(trace)
        }
        return if (text.length <= MAX_CHARS) text else text.take(MAX_CHARS) + "\n…（太長，後面省略）"
    }

    /** 最後停在哪個畫面（設定、主題工作室…），閃退時一起記下來 */
    @Volatile var lastScreen: String? = null

    @Volatile private var appCtx: Context? = null
    @Volatile private var installed = false

    /** App 一啟動就掛上（設定、主題工作室、鍵盤都在同一個行程，都會記到） */
    fun install(app: Application) {
        appCtx = app.applicationContext
        if (installed) return
        installed = true
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try { appCtx?.let { write(it, t, e) } } catch (_: Throwable) { }
            // 照原本的方式結束（系統的「App 已停止運作」）
            prev?.uncaughtException(t, e)
        }
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityResumed(a: Activity) {
                val page = (a as? SettingsActivity)?.page?.let { "（$it）" } ?: ""
                lastScreen = a.javaClass.simpleName + page
            }
            override fun onActivityPaused(a: Activity) { lastScreen = null }
            override fun onActivityCreated(a: Activity, b: Bundle?) {}
            override fun onActivityStarted(a: Activity) {}
            override fun onActivityStopped(a: Activity) {}
            override fun onActivitySaveInstanceState(a: Activity, b: Bundle) {}
            override fun onActivityDestroyed(a: Activity) {}
        })
    }
}

/** 整個 App 的入口：一啟動就掛上閃退紀錄 */
class CatApp : Application() {
    override fun onCreate() {
        super.onCreate()
        CrashLog.install(this)
    }
}
