package io.github.catpawkb.catpaw

import android.content.ClipboardManager
import android.inputmethodservice.InputMethodService
import android.text.InputType
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.TextView
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper
import java.io.File
import java.util.concurrent.TimeUnit

/** 卡頓紀錄：開發者區域打開才記；只記慢的按鍵、慢在哪一步，不記打的字 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-420dpi")
class LagLogTest {
    private val ctx = RuntimeEnvironment.getApplication()

    @Before fun setUp() { LagLog.clear(ctx); LagLog.setEnabled(ctx, false) }
    @After fun tearDown() { LagLog.clear(ctx); LagLog.setEnabled(ctx, false) }

    /** 按完之後一秒內的畫面都跑完 */
    private fun frames() = ShadowLooper.idleMainLooper(1200, TimeUnit.MILLISECONDS)

    @Test fun offByDefaultRecordsNothing() {
        LagLog.load(ctx)
        assertFalse(LagLog.enabled)
        LagLog.track(ctx, "注音鍵", 0L, { "情況" }) { Thread.sleep(200) }
        frames()
        assertTrue(LagLog.lines(ctx).isEmpty())
        assertFalse(LagLog.file(ctx).exists())
    }

    @Test fun slowKeyIsRecordedWithSteps() {
        LagLog.setEnabled(ctx, true)
        val r = LagLog.track(ctx, "空白鍵", 0L, { "頁：注音" }) {
            LagLog.ic(120_000_000L) // 送字給 App 120ms
            LagLog.learn { Thread.sleep(160) }
            42
        }
        assertEquals("原本的處理照常回傳", 42, r)
        frames()
        val lines = LagLog.lines(ctx)
        assertEquals(1, lines.size)
        val l = lines[0]
        assertTrue(l, l.contains("｜空白鍵｜"))
        assertTrue(l, l.contains("送字給 App 120ms"))
        assertTrue(l, Regex("""存學習紀錄 1[6-9]\dms""").containsMatchIn(l))
        assertTrue(l, l.endsWith("｜頁：注音"))
    }

    @Test fun fastKeyIsNotRecorded() {
        LagLog.setEnabled(ctx, true)
        var asked = false
        LagLog.track(ctx, "注音鍵", 0L, { asked = true; "情況" }) { }
        frames()
        assertTrue(LagLog.lines(ctx).isEmpty())
        assertFalse("快的不用問當時的情況", asked)
    }

    @Test fun keepsNewestLines() {
        repeat(LagLog.MAX_LINES + 5) { i ->
            LagLog.record(ctx, "第$i", 200, 0, 0, 0, 0, 0, 0, "x")
        }
        val lines = LagLog.lines(ctx)
        assertEquals(LagLog.MAX_LINES, lines.size)
        assertTrue(lines.last().contains("｜第${LagLog.MAX_LINES + 4}｜"))
        assertFalse(lines.any { it.contains("｜第0｜") })
    }

    /** 對方 App 收字很慢：鍵盤裡真的按一下，看得出是「送字給 App」慢，而且不記打了什麼 */
    @Test fun slowTargetAppInRealKeyboard() {
        Prefs(ctx).chinese = false
        LagLog.setEnabled(ctx, true)
        val s = Robolectric.buildService(CatImeService::class.java).create().get()
        s.onCreateInputView()
        val slow = object : BaseInputConnection(View(ctx), true) {
            override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean { Thread.sleep(200); return super.commitText(text, newCursorPosition) }
            override fun setComposingText(text: CharSequence?, newCursorPosition: Int): Boolean { Thread.sleep(200); return super.setComposingText(text, newCursorPosition) }
        }
        InputMethodService::class.java.getDeclaredField("mStartedInputConnection").apply { isAccessible = true }.set(s, slow)
        s.onStartInputView(EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT; packageName = "com.example.chat" }, false)
        assertTrue("開著時送字通道有包一層", s.currentInputConnection is LagLog.TimedConnection)
        s.onKey(Key("q"), false)
        frames()
        assertEquals("字照樣送出去", "q", slow.editable.toString())
        val l = LagLog.lines(ctx).single()
        assertTrue(l, l.contains("｜字鍵｜"))
        assertTrue(l, Regex("""送字給 App [2-9]\d\dms""").containsMatchIn(l))
        assertTrue(l, l.contains("頁：英文"))
        assertTrue(l, l.contains("App：com.example.chat"))
        assertFalse("不記打的字", l.contains("q"))

        // 關掉：不包、不記
        LagLog.setEnabled(ctx, false)
        assertFalse(s.currentInputConnection is LagLog.TimedConnection)
        s.onKey(Key("q"), false)
        frames()
        assertEquals(1, LagLog.lines(ctx).size)
    }

    @Test fun developerAreaTurnsOnCopiesAndClears() {
        val a = Robolectric.buildActivity(SettingsActivity::class.java, android.content.Intent().putExtra("page", "dev")).setup().get()
        fun texts() = views(a.window.decorView).filterIsInstance<TextView>().map { it.text.toString() }
        fun click(t: String) { (views(a.window.decorView).first { it is Button && it.text == t } as Button).performClick(); ShadowLooper.idleMainLooper() }
        assertTrue(texts().any { it == "目前沒有卡頓紀錄" })
        assertTrue("說明不記打的字", texts().any { it.contains("不會記你打的字") })
        click("▶ 開始記錄卡頓")
        assertTrue(LagLog.enabled)
        assertTrue(Prefs(ctx).sp.getBoolean(LagLog.PREF, false))
        assertTrue(texts().any { it == "記錄中，目前還沒有慢的按鍵 🎉" })
        LagLog.record(ctx, "注音鍵", 300, 0, 0, 0, 0, 0, 0, "頁：注音")
        click("⏹ 停止記錄卡頓")
        assertFalse(LagLog.enabled)
        assertTrue(texts().any { it == "有 1 筆卡頓紀錄（最多留 ${LagLog.MAX_LINES} 筆）" })
        click("📋 複製卡頓紀錄")
        val clip = ctx.getSystemService(ClipboardManager::class.java).primaryClip!!.getItemAt(0).text.toString()
        assertTrue(clip, clip.startsWith("貓爪鍵盤 卡頓紀錄\n貓爪鍵盤"))
        assertTrue(clip, clip.contains("手機："))
        assertTrue(clip, clip.contains("｜注音鍵｜放開到畫好 300ms"))
        click("🗑 刪除卡頓紀錄")
        assertTrue(LagLog.lines(ctx).isEmpty())
        assertTrue(texts().any { it == "目前沒有卡頓紀錄" })
    }

    @Test fun notBackedUpAndInPrivacyPolicy() {
        val xml = File("src/main/res/xml/data_extraction_rules.xml").readText()
        assertEquals("雲端備份、換手機都不帶", 2, Regex("""<exclude domain="file" path="lag/" />""").findAll(xml).count())
        assertEquals("lag", LagLog.DIR)
        val policy = File("../docs/privacy-policy.md").readText()
        assertTrue(policy.contains("卡頓紀錄"))
        assertTrue(policy.contains("Lag logs"))
    }
}
