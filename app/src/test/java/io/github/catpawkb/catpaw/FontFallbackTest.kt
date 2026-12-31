package io.github.catpawkb.catpaw

import android.graphics.Typeface
import android.inputmethodservice.InputMethodService
import android.text.InputType
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper

/**
 * 罕用字（打 ㄨㄛ 展開選字會看到）：
 * - 選的字型沒有（芫荽、霞鶩文楷只留常用字）→ 用 App 內建的粉圓補（例如 𣁳）
 * - 所有字型（含手機系統的）都沒有（例如 𣇫）→ 候選字不顯示，不會變成方塊
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-420dpi")
class FontFallbackTest {
    private val ctx = RuntimeEnvironment.getApplication()
    private val inFallbackOnly = "𣁳"   // 只有粉圓有
    private val inNoFont = "𣇫"         // 哪個字型都沒有

    @Test fun bundledFontFillsMissingGlyph() {
        val iansui = Fonts.get(ctx, "iansui")
        val huninn = Fonts.get(ctx, "huninn")
        assertFalse("芫荽（加上系統字型）沒有這個字", Fonts.has(iansui, inFallbackOnly.codePointAt(0)))
        assertTrue(Fonts.has(huninn, inFallbackOnly.codePointAt(0)))
        val set = FontSet(iansui, iansui, iansui, Fonts.fallbacks(ctx))
        val runs = set.runs("我${inFallbackOnly}你")
        assertEquals(listOf("我", inFallbackOnly, "你"), runs.map { it.first })
        assertTrue("常用字照樣用選的字型", runs[0].second === iansui && runs[2].second === iansui)
        assertTrue("缺的字用粉圓補", runs[1].second === huninn)
        // 沒有備援字型（舊的用法）：照舊一整段
        assertEquals(1, FontSet(iansui, iansui, iansui).runs("我${inFallbackOnly}你").size)
    }

    @Test fun canShowOnlyWhenSomeFontHasIt() {
        assertTrue(Fonts.canShow(ctx, "我握"))
        assertTrue("粉圓有", Fonts.canShow(ctx, inFallbackOnly))
        assertFalse("哪個字型都沒有", Fonts.canShow(ctx, inNoFont))
        assertFalse("詞裡有一個字畫不出來也不行", Fonts.canShow(ctx, "我$inNoFont"))
    }

    @Test fun candidatesHideCharsNoFontHas() {
        Prefs(ctx).chinese = true
        Prefs(ctx).zhFont = "iansui"
        val s = Robolectric.buildService(CatImeService::class.java).create().get()
        s.onCreateInputView()
        val f = { n: String -> CatImeService::class.java.getDeclaredField(n).apply { isAccessible = true } }
        val end = System.currentTimeMillis() + 20_000
        while (f("engine").get(s) == null && System.currentTimeMillis() < end) { Thread.sleep(20); ShadowLooper.idleMainLooper() }
        val ic = BaseInputConnection(View(ctx), true)
        InputMethodService::class.java.getDeclaredField("mStartedInputConnection").apply { isAccessible = true }.set(s, ic)
        s.onStartInputView(EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT }, false)
        for (c in "ㄨㄛ") s.onKey(Layouts.ZHUYIN.flatten().first { it.act == Act.ZHUYIN && it.text == c.toString() }, false)
        val texts = (f("candidates").get(s) as List<*>).map { it!!.javaClass.getDeclaredField("text").apply { isAccessible = true }.get(it) as String }
        assertTrue(texts.contains("我"))
        assertTrue("粉圓補得上的罕用字照樣有", texts.contains(inFallbackOnly))
        assertFalse("哪個字型都沒有的字不顯示", texts.contains(inNoFont))
        assertTrue("剩下的每個都畫得出來", texts.all { Fonts.canShow(ctx, it) })
    }
}
