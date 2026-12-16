package io.github.catpawkb.catpaw

import android.content.ClipboardManager
import android.content.Intent
import android.widget.Button
import android.widget.TextView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.io.File

/** 閃退紀錄：閃退時存在手機裡，設定可以看、複製、清除；不備份 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-420dpi")
class CrashLogTest {
    private val ctx = RuntimeEnvironment.getApplication()

    private fun boom(msg: String = "測試用的錯誤") = IllegalStateException(msg)

    @Test fun writesVersionDeviceAndStackTrace() {
        val f = CrashLog.write(ctx, Thread.currentThread(), boom(), now = 1_800_000_000_000L)
        val t = f.readText()
        assertTrue(t, t.startsWith("貓爪鍵盤 閃退紀錄"))
        assertTrue(t, t.contains("App：" + ctx.packageName))
        assertTrue("App 版本", Regex("""App：\S+ \d+\.\d+\.\d+""").containsMatchIn(t))
        assertTrue(t.contains("Android："))
        assertTrue(t.contains("手機："))
        assertTrue(t.contains("錯誤：java.lang.IllegalStateException：測試用的錯誤"))
        assertTrue("有程式的呼叫順序", t.contains("at io.github.catpawkb.catpaw.CrashLogTest"))
        assertEquals("java.lang.IllegalStateException：測試用的錯誤", CrashLog.summary(f))
        assertEquals(1_800_000_000_000L, CrashLog.timeOf(f))
    }

    @Test fun keepsOnlyNewestFive() {
        for (i in 1..7) CrashLog.write(ctx, Thread.currentThread(), boom("第 $i 次"), now = 1_800_000_000_000L + i * 1000L)
        val logs = CrashLog.list(ctx)
        assertEquals(CrashLog.MAX_FILES, logs.size)
        assertTrue("最新的在最前面", CrashLog.summary(logs.first()).endsWith("第 7 次"))
        assertTrue("最舊的兩筆刪掉了", logs.none { CrashLog.summary(it).endsWith("第 1 次") || CrashLog.summary(it).endsWith("第 2 次") })
        // 同一毫秒閃退兩次：兩筆都留著
        CrashLog.write(ctx, Thread.currentThread(), boom("A"), now = 1_900_000_000_000L)
        CrashLog.write(ctx, Thread.currentThread(), boom("B"), now = 1_900_000_000_000L)
        assertEquals(2, CrashLog.list(ctx).count { CrashLog.timeOf(it) == 1_900_000_000_000L })
    }

    @Test fun veryLongErrorIsCut() {
        val t = CrashLog.write(ctx, Thread.currentThread(), boom("x".repeat(50_000))).readText()
        assertTrue(t.length < CrashLog.MAX_CHARS + 100)
        assertTrue(t.endsWith("（太長，後面省略）"))
        assertTrue("錯誤那一行也不會太長", t.lines().first { it.startsWith("錯誤：") }.length < 300)
    }

    @Test fun installedAtStartupAndRecordsUncaughtCrash() {
        assertTrue("App 啟動時掛上", ctx is CatApp)
        val h = Thread.getDefaultUncaughtExceptionHandler()!!
        val before = CrashLog.list(ctx).size
        try { h.uncaughtException(Thread.currentThread(), boom("沒接住的錯誤")) } catch (_: Throwable) { }
        val logs = CrashLog.list(ctx)
        assertEquals(before + 1, logs.size)
        assertEquals("java.lang.IllegalStateException：沒接住的錯誤", CrashLog.summary(logs.first()))
    }

    @Test fun homeRemindsOnceAndPageCopiesAndClears() {
        CrashLog.write(ctx, Thread.currentThread(), boom("首頁提醒"))
        assertTrue(CrashLog.hasUnseen(ctx))
        val home = Robolectric.buildActivity(SettingsActivity::class.java).setup().get()
        fun texts(a: SettingsActivity) = views(a.window.decorView).filterIsInstance<TextView>().map { it.text.toString() }
        assertTrue("首頁提醒上次閃退", texts(home).any { it.startsWith("⚠️ 貓爪鍵盤上次閃退了") })
        // 點「看閃退紀錄」：看過了，回首頁就不再提醒
        (views(home.window.decorView).first { it is Button && it.text == "🐞 看閃退紀錄" } as Button).performClick()
        ShadowLooper.idleMainLooper()
        assertEquals("crash", home.page)
        assertFalse(CrashLog.hasUnseen(ctx))
        assertTrue(texts(home).any { it.contains("首頁提醒") })
        // 複製：整筆紀錄進剪貼簿
        (views(home.window.decorView).first { it is Button && it.text == "📋 複製" } as Button).performClick()
        val clip = ctx.getSystemService(ClipboardManager::class.java).primaryClip!!.getItemAt(0).text.toString()
        assertTrue(clip.startsWith("貓爪鍵盤 閃退紀錄"))
        assertTrue(clip.contains("首頁提醒"))
        val again = Robolectric.buildActivity(SettingsActivity::class.java).setup().get()
        assertFalse(texts(again).any { it.startsWith("⚠️ 貓爪鍵盤上次閃退了") })
        // 全部刪除
        (views(home.window.decorView).first { it is Button && it.text == "🗑 刪除全部閃退紀錄" } as Button).performClick()
        ShadowLooper.idleMainLooper()
        assertTrue(CrashLog.list(ctx).isEmpty())
        assertTrue(texts(home).any { it == "目前沒有閃退紀錄 🎉" })
    }

    @Test fun crashLogLivesInDeveloperArea() {
        CrashLog.write(ctx, Thread.currentThread(), boom("開發者區域"))
        CrashLog.markSeen(ctx)
        val a = Robolectric.buildActivity(SettingsActivity::class.java).setup().get()
        fun texts() = views(a.window.decorView).filterIsInstance<TextView>().map { it.text.toString() }
        // 首頁「其他」只有開發者區域，閃退紀錄藏在裡面
        assertTrue(texts().any { it.contains("🛠 開發者區域") })
        assertFalse(texts().any { it.contains("🐞 閃退紀錄") })
        a.javaClass.getDeclaredMethod("showPage", String::class.java, Boolean::class.javaPrimitiveType)
            .apply { isAccessible = true }.invoke(a, "dev", false)
        ShadowLooper.idleMainLooper()
        assertEquals("dev", a.page)
        assertTrue("版本資訊", texts().any { it.startsWith("貓爪鍵盤") && it.contains("版本") && it.contains("手機：") })
        assertTrue(texts().any { it == "有 1 筆閃退紀錄" })
        (views(a.window.decorView).first { it is Button && it.text == "🐞 看閃退紀錄" } as Button).performClick()
        ShadowLooper.idleMainLooper()
        assertEquals("crash", a.page)
        assertTrue(texts().any { it == "java.lang.IllegalStateException：開發者區域" })
        // 返回：回到開發者區域，不是首頁
        assertEquals("dev", a.javaClass.getDeclaredMethod("parentOf", String::class.java).apply { isAccessible = true }.invoke(a, "crash"))
    }

    @Test fun pageWithoutLogs() {
        val a = Robolectric.buildActivity(SettingsActivity::class.java, Intent().putExtra("page", "crash")).setup().get()
        assertTrue(views(a.window.decorView).filterIsInstance<TextView>().any { it.text == "目前沒有閃退紀錄 🎉" })
    }

    @Test fun notBackedUpAndInPrivacyPolicy() {
        val xml = File("src/main/res/xml/data_extraction_rules.xml").readText()
        assertEquals("雲端備份、換手機都不帶", 2, Regex("""<exclude domain="file" path="crash/" />""").findAll(xml).count())
        assertTrue(File("src/main/java/io/github/catpawkb/catpaw/CrashLog.kt").readText().contains("const val DIR = \"crash\""))
        val policy = File("../docs/privacy-policy.md").readText()
        assertTrue(policy.contains("閃退紀錄"))
        assertTrue(policy.contains("Crash logs"))
        assertTrue(File("src/main/AndroidManifest.xml").readText().contains("android:name=\".CatApp\""))
    }
}
