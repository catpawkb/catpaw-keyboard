package io.github.catpawkb.catpaw

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.widget.Switch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper
import java.io.File

/** 設定：快捷符號列放在選字列上面（選字列貼著按鍵） */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-420dpi")
class QuickOnTopTest {
    private val ctx = RuntimeEnvironment.getApplication()
    private val p = Prefs(ctx)
    private val d = 2.625f
    private val floatH = 34 * d
    private val topH = 40 * d
    private val quickH = 40 * d

    @After fun reset() { p.quickOnTop = false }

    private val quick = mutableListOf<String>()
    private val picked = mutableListOf<Int>()

    private fun kv(swap: Boolean, theme: String = "classic", studio: Boolean = false): CatKeyboardView {
        p.theme = theme
        p.quickOnTop = swap
        val v = CatKeyboardView(ctx, p, Haptics(ctx))
        if (studio) v.followQuickPosition = false
        v.listener = object : TestListener() {
            override fun onQuick(item: String) { quick += item }
            override fun onCandidate(index: Int) { picked += index }
        }
        v.quickItems = listOf("()", "「」", "『』", "⇥")
        v.candidates = listOf("貓爪", "毛", "貓", "帽子", "冒")
        v.measure(View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED)
        v.layout(0, 0, v.measuredWidth, v.measuredHeight)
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

    @Test fun barsSwapPlacesKeysStay() {
        for (theme in listOf("classic", "classic_light")) {
            val a = draw(kv(false, theme), "quick-below-$theme")
            val b = draw(kv(true, theme), "quick-on-top-$theme")
            assertEquals("高度不變", a.height, b.height)
            // 快捷列：平常在上方列下面，對調後在最上面；長得一模一樣
            assertTrue(sameRow(a, floatH + topH + quickH / 2, b, floatH + quickH / 2))
            // 選字列（上方列）：往下一條，一模一樣
            assertTrue(sameRow(a, floatH + topH / 2, b, floatH + quickH + topH / 2))
            assertFalse("真的有對調", sameRow(a, floatH + topH / 2, b, floatH + topH / 2))
            // 按鍵不動
            for (y in listOf(150f, 300f, 500f)) assertTrue(sameRow(a, floatH + topH + quickH + y, b, floatH + topH + quickH + y))
        }
    }

    @Test fun touchesFollowTheBars() {
        val v = kv(true)
        tap(v, 400f, quickH / 2) // 最上面：快捷列第 2 顆
        assertEquals(listOf("「」"), quick)
        tap(v, 40 * d, quickH + topH / 2) // 下面那條：第一個候選字
        assertEquals(listOf(0), picked)
        // 平常的排法：一樣的位置是上方列
        quick.clear(); picked.clear()
        val n = kv(false)
        tap(n, 40 * d, topH / 2)
        assertEquals(listOf(0), picked)
        tap(n, 400f, topH + quickH / 2)
        assertEquals(listOf("「」"), quick)
    }

    @Test fun expandedPanelKeepsQuickBarOnTop() {
        val v = kv(true)
        CatKeyboardView::class.java.getDeclaredField("expanded").apply { isAccessible = true }.set(v, true)
        val b = draw(v, "quick-on-top-expanded")
        val a = draw(kv(true), "quick-on-top-closed")
        // 展開面板蓋不到最上面的快捷列，按了照樣有用
        assertTrue(sameRow(a, floatH + quickH / 2, b, floatH + quickH / 2))
        tap(v, 400f, quickH / 2)
        assertEquals(listOf("「」"), quick)
    }

    @Test fun studioAlwaysUsesNormalOrder() {
        val a = draw(kv(false), "studio-normal")
        val b = draw(kv(true, studio = true), "studio-swap-pref")
        for (y in listOf(topH / 2, topH + quickH / 2, topH + quickH + 200f)) assertTrue(sameRow(a, floatH + y, b, floatH + y))
    }

    @Test fun settingSwitch() {
        val a = Robolectric.buildActivity(SettingsActivity::class.java, Intent().putExtra("page", "quick")).setup().get()
        val sw = views(a.window.decorView).filterIsInstance<Switch>().first { it.text.startsWith("放在選字列上面") }
        assertFalse(sw.isChecked)
        sw.performClick()
        assertTrue(p.quickOnTop)
        assertNotEquals(null, sw)
    }
}
