package io.github.catpawkb.catpaw

import android.app.Activity
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.Button
import android.widget.CompoundButton

/** 小工具：畫面排版共用的東西 */
object Ui {
    /**
     * 三星（One UI）的預設按鈕沒有留邊，上下兩顆放在一起會黏住。
     * 這裡在每次畫面要畫之前檢查一遍：沒有設定邊距的按鈕，四周補一點空隙。
     * 已經自己設了邊距的按鈕不會動到。
     */
    fun autoSpaceButtons(a: Activity) {
        val root = a.window.decorView
        val gap = (3 * a.resources.displayMetrics.density).toInt()
        root.viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean = !spaceButtons(root, gap)
        })
    }

    /**
     * 滿版之後狀態列是透明的，直接疊在淺色的標題列上；系統不知道底下是淺色，
     * 時間、電量還是畫白色，幾乎看不到。淺色模式時跟系統說「底下是淺色」，圖示改畫深色。
     */
    fun matchSystemBarIcons(a: Activity) {
        val night = (a.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
        val both = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
            android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
        a.window.insetsController?.setSystemBarsAppearance(if (night) 0 else both, both)
    }

    /**
     * Android 15 以後（targetSdk ≥ 35）畫面一律「滿版」：App 會畫到狀態列、導覽列（手勢條）、
     * 瀏海和鍵盤底下。這裡讓這個 view 自動往內縮，內容不會被它們蓋住。
     *
     * 用的是「系統傳給這個 view 的」距離：上面有標題列的話，系統已經把標題列算進去了，
     * 這裡收到的上方距離就是 0，不會多空一截。原本設好的 padding 會保留，再加上去。
     */
    fun fitSystemBars(v: View) {
        val l = v.paddingLeft
        val t = v.paddingTop
        val r = v.paddingRight
        val b = v.paddingBottom
        v.setOnApplyWindowInsetsListener { view, insets ->
            val i = insets.getInsets(
                android.view.WindowInsets.Type.systemBars() or
                    android.view.WindowInsets.Type.displayCutout() or
                    android.view.WindowInsets.Type.ime(),
            )
            view.setPadding(l + i.left, t + i.top, r + i.right, b + i.bottom)
            android.view.WindowInsets.CONSUMED
        }
        if (v.isAttachedToWindow) v.requestApplyInsets()
        else v.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) {
                view.removeOnAttachStateChangeListener(this)
                view.requestApplyInsets()
            }
            override fun onViewDetachedFromWindow(view: View) {}
        })
    }

    /** @return 有沒有改到東西（改了就先不畫，等重新排版） */
    fun spaceButtons(v: View, gap: Int): Boolean {
        var changed = false
        if (v is Button && v !is CompoundButton) {
            val lp = v.layoutParams as? ViewGroup.MarginLayoutParams
            if (lp != null && lp.leftMargin == 0 && lp.topMargin == 0 && lp.rightMargin == 0 && lp.bottomMargin == 0) {
                lp.setMargins(gap, gap, gap, gap)
                v.layoutParams = lp
                changed = true
            }
        }
        if (v is ViewGroup) {
            // 先把子 view 抄一份再一個一個看：補邊距會讓畫面重新排版，途中如果有東西把子 view 拿掉
            // （例如主題工作室的面板重建），照原本的數量去拿會拿到不存在的，App 就閃退了（Android 17 上遇過）
            val kids = ArrayList<View>(v.childCount)
            for (i in 0 until v.childCount) v.getChildAt(i)?.let { kids.add(it) }
            for (c in kids) changed = spaceButtons(c, gap) or changed
        }
        return changed
    }
}
