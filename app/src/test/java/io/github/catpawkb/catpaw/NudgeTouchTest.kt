package io.github.catpawkb.catpaw

import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ScrollView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper
import java.util.concurrent.TimeUnit

/**
 * 主題工作室「微調」：像真的手指一樣從整個畫面送觸控進去（會經過外層，面板重建時外層會送「取消」給按著的鍵）。
 * 以前放開時重建面板 → 按鍵收到取消又重建一次 → 面板裡的按鈕清單壞掉 → 畫畫面時閃退（Android 17 測試者回報）
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-420dpi")
class NudgeTouchTest {
    private val ctx = RuntimeEnvironment.getApplication()

    /** 每一層的子 view 都不能有空的（壞掉的話 Android 畫畫面時會閃退） */
    private fun assertNoNullChildren(v: View) {
        if (v !is ViewGroup) return
        for (i in 0 until v.childCount) {
            val c: View? = v.getChildAt(i)
            assertTrue("${v.javaClass.simpleName} 第 $i 個子 view 是空的", c != null)
            assertNoNullChildren(c!!)
        }
    }

    /** 從整個畫面的最外層送觸控：按下、按住、放開 */
    private fun pressLikeAFinger(root: View, b: View, holdMs: Long) {
        val xy = IntArray(2).also { b.getLocationInWindow(it) }
        val x = xy[0] + b.width / 2f
        val y = xy[1] + b.height / 2f
        val t = SystemClock.uptimeMillis()
        root.dispatchTouchEvent(MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, x, y, 0))
        ShadowLooper.idleMainLooper(holdMs, TimeUnit.MILLISECONDS)
        root.dispatchTouchEvent(MotionEvent.obtain(t, t + holdMs, MotionEvent.ACTION_UP, x, y, 0))
        ShadowLooper.idleMainLooper()
    }

    private fun scrollTo(b: View) {
        var p = b.parent
        var top = b.top
        var child: View = b
        while (p != null && p !is ScrollView) { child = p as View; top += child.top; p = p.parent }
        (p as? ScrollView)?.let { sv ->
            sv.scrollTo(0, (top - sv.height / 3).coerceAtLeast(0))
            ShadowLooper.idleMainLooper()
        }
    }

    private fun run(group: Boolean) {
        val p = Prefs(ctx)
        p.theme = "magic_yellow"
        val xKey = Layouts.ZHUYIN[3][3]
        val a = Robolectric.buildActivity(StudioActivity::class.java).setup().visible().get()
        val kv = StudioActivity::class.java.getDeclaredField("kv").apply { isAccessible = true }.get(a) as CatKeyboardView
        kv.editPicker!!.invoke(xKey)
        ShadowLooper.idleMainLooper()
        if (group) {
            StudioActivity::class.java.getDeclaredField("groupScope").apply { isAccessible = true }.set(a, true)
        } else {
            StudioActivity::class.java.getDeclaredField("decalSel").apply { isAccessible = true }.set(a, "label:main")
        }
        StudioActivity::class.java.getDeclaredMethod("refresh").apply { isAccessible = true }.invoke(a)
        ShadowLooper.idleMainLooper()
        val root = a.window.decorView
        fun arrow() = views(root).first { it is Button && it.contentDescription == "往右移" }
        val id = if (group) KeyStyles.groupIdOf(xKey) else KeyStyles.idOf(xKey)
        fun dx() = KeyStyles.load(Prefs(ctx, ThemeStore.WORK)).map[id]?.labels?.get("main")?.dx ?: 0f
        for (round in 1..3) {
            scrollTo(arrow())
            val before = dx()
            pressLikeAFinger(root, arrow(), 600)
            assertTrue("第 $round 次：有移動 (${dx()} > $before)", dx() > before)
            assertNoNullChildren(root)
            // 放開之後畫一次畫面（手機上就是在這裡閃退的）
            root.draw(android.graphics.Canvas(android.graphics.Bitmap.createBitmap(root.width.coerceAtLeast(1), root.height.coerceAtLeast(1), android.graphics.Bitmap.Config.ARGB_8888)))
        }
        assertEquals("微調鍵還在（面板正常重建）", true, views(root).any { it is Button && it.contentDescription == "往右移" })
    }

    @Test fun holdAndReleaseGroupNudge() = run(group = true)
    @Test fun holdAndReleaseSingleKeyNudge() = run(group = false)
}
