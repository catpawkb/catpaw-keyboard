package io.github.catpawkb.catpaw

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * 自動補按鈕邊距：檢查途中有按鈕被拿掉（例如主題工作室的面板重建）也不能閃退。
 * 測試者在 Android 17 按主題工作室的「微調」時遇過：getChildAt(...) must not be null
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SpaceButtonsTest {
    private val ctx = RuntimeEnvironment.getApplication()

    /** 第一次被要求重新排版時，把最後一個子 view 拿掉 */
    private class Shrinking(c: Context) : LinearLayout(c) {
        var armed = false
        override fun requestLayout() {
            super.requestLayout()
            if (armed && childCount > 1) {
                armed = false
                removeViewAt(childCount - 1)
            }
        }
    }

    @Test fun childRemovedWhileSpacingDoesNotCrash() {
        val root = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val group = Shrinking(ctx).apply { orientation = LinearLayout.VERTICAL }
        val buttons = (1..3).map { i -> Button(ctx).apply { text = "按鈕 $i" } }
        buttons.forEach { group.addView(it, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)) }
        root.addView(group)
        // 先排版一次：之後補邊距才會一路要求上層重新排版（跟手機上一樣）
        root.measure(View.MeasureSpec.makeMeasureSpec(1000, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(2000, View.MeasureSpec.AT_MOST))
        root.layout(0, 0, root.measuredWidth, root.measuredHeight)
        group.armed = true
        assertTrue("有補到邊距", Ui.spaceButtons(root, 5))
        assertEquals("途中真的有按鈕被拿掉", 2, group.childCount)
        assertEquals(5, (buttons[0].layoutParams as ViewGroup.MarginLayoutParams).topMargin)
        assertEquals(5, (buttons[1].layoutParams as ViewGroup.MarginLayoutParams).topMargin)
        // 再跑一次：都補過了，什麼都不改
        assertTrue(!Ui.spaceButtons(root, 5))
    }
}
