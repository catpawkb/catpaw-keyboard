package io.github.catpawkb.catpaw

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper
import java.io.File

/**
 * 快捷符號列在最上面：快捷列 → 上方列（中／En、選字）→ 按鍵。
 * 選字貼著按鍵；展開選字面板時，快捷列在面板上面、不會被蓋住也不會疊上去。
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-420dpi")
class PanelQuickBarTest {
    private val ctx = RuntimeEnvironment.getApplication()
    private val p = Prefs(ctx)
    private val d = 2.625f
    private val floatH = 34 * d
    private val topH = 40 * d
    private val quickH = kotlin.math.round(49 * d) // 快捷列按鈕 40dp＋下面的縫 9dp（約 1.5mm），對齊整數像素
    private val quick = mutableListOf<String>()
    private val picked = mutableListOf<Int>()

    private fun kv(withQuick: Boolean, theme: String = "classic", expanded: Boolean = false): CatKeyboardView {
        p.theme = theme
        val v = CatKeyboardView(ctx, p, Haptics(ctx))
        v.listener = object : TestListener() {
            override fun onQuick(item: String) { quick += item }
            override fun onCandidate(index: Int) { picked += index }
        }
        v.quickItems = if (withQuick) listOf("()", "「」", "『』", "⇥") else emptyList()
        v.candidates = listOf("玉", "浴", "遇", "育", "預", "域", "愈", "欲", "籲", "慾", "譽", "裕")
        v.measure(View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED)
        v.layout(0, 0, v.measuredWidth, v.measuredHeight)
        if (expanded) CatKeyboardView::class.java.getDeclaredField("expanded").apply { isAccessible = true }.set(v, true)
        return v
    }

    private fun draw(v: CatKeyboardView, name: String): Bitmap {
        val b = Bitmap.createBitmap(v.measuredWidth, v.measuredHeight, Bitmap.Config.ARGB_8888)
        v.draw(Canvas(b))
        File("build/renders").mkdirs()
        File("build/renders/$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return b
    }

    private fun sameRow(a: Bitmap, ya: Float, b: Bitmap, yb: Float): Boolean =
        (0 until a.width step 2).all { x -> a.getPixel(x, ya.toInt()) == b.getPixel(x, yb.toInt()) }

    private fun tap(v: CatKeyboardView, x: Float, y: Float) {
        val t = SystemClock.uptimeMillis()
        v.dispatchTouchEvent(MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, x, floatH + y, 0))
        v.dispatchTouchEvent(MotionEvent.obtain(t, t + 50, MotionEvent.ACTION_UP, x, floatH + y, 0))
        ShadowLooper.idleMainLooper()
    }

    @Test fun quickBarOnTopCandidatesNextToKeys() {
        for (theme in listOf("classic", "classic_light")) {
            val off = draw(kv(false, theme), "quick-off-$theme")
            val on = draw(kv(true, theme), "quick-on-top-$theme")
            assertEquals("多一條快捷列", (off.height + quickH).toDouble(), on.height.toDouble(), 1.0)
            // 上方列（選字）：快捷列下面那條，跟沒有快捷列時的上方列一模一樣
            assertTrue(sameRow(off, floatH + topH / 2, on, floatH + quickH + topH / 2))
            // 按鍵：整個往下一條
            for (y in listOf(150f, 300f, 500f)) assertTrue(sameRow(off, floatH + topH + y, on, floatH + topH + quickH + y))
            // 最上面那條是快捷列（不是上方列）
            assertFalse(sameRow(off, floatH + topH / 2, on, floatH + quickH / 2))
        }
    }

    @Test fun touchesFollowTheBars() {
        val v = kv(true)
        tap(v, 400f, quickH / 2) // 最上面：快捷列第 2 顆
        assertEquals(listOf("「」"), quick)
        tap(v, 40 * d, quickH + topH / 2) // 下面那條：第一個候選字
        assertEquals(listOf(0), picked)
        // 快捷列按鈕下面的縫（約 1.5mm）：算選字列，不會打出符號
        tap(v, 40 * d, 44 * d)
        assertEquals(listOf(0, 0), picked)
        assertEquals(listOf("「」"), quick)
    }

    @Test fun expandedPanelKeepsQuickBarOnTop() {
        val open = draw(kv(true, expanded = true), "panel-with-quickbar")
        val closed = draw(kv(true), "panel-closed-quickbar")
        // 展開面板蓋不到最上面的快捷列，按了照樣有用
        assertTrue(sameRow(closed, floatH + quickH / 2, open, floatH + quickH / 2))
        val v = kv(true, expanded = true)
        tap(v, 400f, quickH / 2)
        assertEquals(listOf("「」"), quick)
        // 面板從上方列下面開始：跟沒有快捷列時的面板一模一樣（往下一條）
        val noQuick = draw(kv(false, expanded = true), "panel-no-quickbar")
        for (y in listOf(30f, 200f, 400f)) assertTrue(sameRow(noQuick, floatH + topH + y, open, floatH + topH + quickH + y))
    }

    @Test fun noQuickSwitchInSettings() {
        val a = org.robolectric.Robolectric.buildActivity(SettingsActivity::class.java, android.content.Intent().putExtra("page", "quick")).setup().get()
        val texts = views(a.window.decorView).filterIsInstance<android.widget.TextView>().map { it.text.toString() }
        assertFalse("位置固定，不用選", texts.any { it.contains("放在選字列上面") })
        assertTrue(texts.any { it == "在鍵盤最上面多一排快捷符號" })
    }
}
