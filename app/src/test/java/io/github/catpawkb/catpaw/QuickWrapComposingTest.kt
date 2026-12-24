package io.github.catpawkb.catpaw

import android.inputmethodservice.InputMethodService
import android.text.InputType
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import org.junit.Assert.assertEquals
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

/** 選字中按快捷列的成對符號（像『』）：把預設的字直接包進去，變成『比如』 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-420dpi")
class QuickWrapComposingTest {
    private val ctx = RuntimeEnvironment.getApplication()
    private lateinit var s: CatImeService
    private lateinit var ic: BaseInputConnection

    private fun f(n: String) = CatImeService::class.java.getDeclaredField(n).apply { isAccessible = true }

    @Before fun setUp() {
        Prefs(ctx).chinese = true
        s = Robolectric.buildService(CatImeService::class.java).create().get()
        s.onCreateInputView()
        val end = System.currentTimeMillis() + 20_000
        while (f("engine").get(s) == null && System.currentTimeMillis() < end) { Thread.sleep(20); ShadowLooper.idleMainLooper() }
        assertTrue("注音詞庫載好了", f("engine").get(s) != null)
        ic = BaseInputConnection(View(ctx), true)
        InputMethodService::class.java.getDeclaredField("mStartedInputConnection").apply { isAccessible = true }.set(s, ic)
        s.onStartInputView(EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT }, false)
    }

    private fun type(zhuyin: String) = zhuyin.forEach { c -> s.onKey(Layouts.ZHUYIN.flatten().first { it.act == Act.ZHUYIN && it.text == c.toString() }, false) }
    private fun text() = ic.editable.toString()
    @Suppress("UNCHECKED_CAST")
    private fun firstCandidate() = (f("candidates").get(s) as List<*>).first().let { it!!.javaClass.getDeclaredField("text").apply { isAccessible = true }.get(it) as String }

    @Test fun wrapsDefaultCandidate() {
        type("ㄅㄧㄖ")
        val first = firstCandidate()
        assertEquals("比如", first)
        s.onQuick("『』")
        assertEquals("『比如』", text())
        assertEquals("游標在後面的符號後面", text().length, ic.editable.let { android.text.Selection.getSelectionEnd(it) })
        // 接著打字，接在後面
        type("ㄋㄧˇ")
        s.onKey(Layouts.ZHUYIN.flatten().first { it.act == Act.SPACE }, false)
        assertTrue(text(), text().startsWith("『比如』") && text().length == 5)
    }

    @Test fun cursorItemsStillCommitFirst() {
        // 移動游標的按鈕不用包：照舊先送出正在組的字
        type("ㄅㄧㄖ")
        s.onQuick("⇤")
        assertEquals("比如", text())
    }

    @Test fun notComposingStillInsertsPair() {
        s.onQuick("「」")
        assertEquals("「」", text())
        assertEquals("游標在中間", 1, android.text.Selection.getSelectionEnd(ic.editable))
    }
}
