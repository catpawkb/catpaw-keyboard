package io.github.catpawkb.catpaw

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.View
import android.widget.Button
import android.widget.TextView
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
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

/** 快捷符號列可以改顏色：整列底色、按鈕底色、文字、外框、圓角 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-420dpi")
class QuickBarStyleTest {
    private val ctx = RuntimeEnvironment.getApplication()
    private val style = QuickBarStyle(
        strip = Color.parseColor("#FFE3EC"), bg = Color.parseColor("#FF8FB1"),
        text = Color.WHITE, border = Color.parseColor("#E0607E"), radius = 1f,
    )

    private fun save(bmp: Bitmap, name: String) {
        File("build/renders").mkdirs()
        File("build/renders/$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }


    @Test fun jsonRoundTrip() {
        val ks = KeyStyles(mapOf("zy:ㄅ" to KeyStyle(bg = Color.RED)), TopBarStyle(text = Color.BLUE), style)
        val back = KeyStyles.fromJson(JSONObject(ks.toJson().toString()))
        assertEquals(ks, back)
        assertEquals(setOf("zy:ㄅ"), back.map.keys)
        assertEquals(style, back.with("zy:ㄆ", KeyStyle(text = Color.BLUE)).withTopBar(null).quick)
        assertNull(back.withQuick(QuickBarStyle()).quick)
    }

    @Test fun keyboardDrawsQuickBar() {
        val p = Prefs(ctx)
        p.theme = "macaron_butter"
        p.quickBar = true
        KeyStyles.save(p, KeyStyles(quick = style))
        val kv = CatKeyboardView(ctx, p, Haptics(ctx))
        kv.quickItems = p.quickList()
        kv.measure(View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED)
        kv.layout(0, 0, kv.measuredWidth, kv.measuredHeight)
        val b = Bitmap.createBitmap(kv.measuredWidth, kv.measuredHeight, Bitmap.Config.ARGB_8888)
        kv.draw(Canvas(b))
        save(b, "quickbar-colors")
        val top = kv.floatH.toInt() // 快捷列在最上面
        val n = p.quickList().size
        val w = 1080 / n
        // 按鈕中間偏下（避開字）是粉紅色；兩顆按鈕中間的空隙是整列的淡粉色
        val btn = b.getPixel(w / 2, top + (40 * 2.625f * 0.8f).toInt())
        assertTrue(Color.red(btn) > 240 && Color.green(btn) in 120..160)
        assertEquals(style.strip, b.getPixel(w, top + (40 * 2.625f / 2).toInt()))
    }

    /**
     * 有鍵盤背景圖（只鋪按鍵區的那種）：快捷列在最上面、不在背景圖上。
     * 沒設底色＝露出主題原本的背景（跟沒有背景圖時一樣）；設了底色＝整列塗那個顏色
     */
    @Test fun stripOverBackgroundImage() {
        val p = Prefs(ctx)
        p.quickBar = true
        val parchment = Color.parseColor("#F2C48E")
        val img = Decals.storeBitmap(ctx, Bitmap.createBitmap(200, 120, Bitmap.Config.ARGB_8888).apply { eraseColor(parchment) })
        val bg = KeyStyle(bgImage = ImageFill(img))
        fun gap(strip: Int?, withImage: Boolean = true): Int {
            val ks = KeyStyles(quick = strip?.let { QuickBarStyle(strip = it) })
            KeyStyles.save(p, if (withImage) ks.with(KeyStyles.KEYBOARD, bg) else ks)
            val kv = CatKeyboardView(ctx, p, Haptics(ctx))
            kv.quickItems = p.quickList()
            kv.measure(View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED)
            kv.layout(0, 0, kv.measuredWidth, kv.measuredHeight)
            val b = Bitmap.createBitmap(kv.measuredWidth, kv.measuredHeight, Bitmap.Config.ARGB_8888)
            kv.draw(Canvas(b))
            save(b, "quickbar-over-image-" + (if (strip == null) "none" else "dark"))
            val top = kv.floatH.toInt() // 快捷列在最上面
            return b.getPixel(1080 / p.quickList().size, top + (40 * 2.625f / 2).toInt())
        }
        val plain = gap(null, withImage = false)
        assertNotEquals(parchment, plain)
        assertEquals("沒設底色：露出主題原本的背景（背景圖只鋪按鍵區）", plain, gap(null))
        val dark = Color.parseColor("#23262E")
        assertEquals("設了底色：蓋住背景圖", dark, gap(dark))
    }

    @Test fun studioPanelUndoAndExport() {
        val p = Prefs(ctx)
        p.theme = "macaron_butter"
        p.quickBar = false // 設定裡關著也可以改
        val a = Robolectric.buildActivity(StudioActivity::class.java).setup().get()
        val work_p = Prefs(ctx, ThemeStore.WORK) // 工作室改的是工作副本
        val kv = StudioActivity::class.java.getDeclaredField("kv").apply { isAccessible = true }.get(a) as CatKeyboardView
        assertTrue(kv.quickItems.isEmpty())
        kv.onQuickBarPicked!!.invoke()
        ShadowLooper.idleMainLooper()
        val root = a.window.decorView
        assertNotNull(find(root) { it is TextView && it.text == "正在編輯：快捷符號列" })
        assertTrue(kv.quickItems.isNotEmpty()) // 先顯示出來看
        assertTrue(kv.editQuickBar)
        val set = StudioActivity::class.java.declaredMethods.first { it.name == "setQuick" && it.parameterCount == 2 }.apply { isAccessible = true }
        set.invoke(a, { _: QuickBarStyle -> style }, true)
        ShadowLooper.idleMainLooper()
        assertEquals(style, KeyStyles.load(Prefs(ctx, ThemeStore.WORK)).quick)
        Ui.spaceButtons(root, 8)
        root.measure(View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(2340, View.MeasureSpec.EXACTLY))
        root.layout(0, 0, 1080, 2340)
        val bmp = Bitmap.createBitmap(1080, 2340, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bmp))
        save(bmp, "quickbar-studio")

        // 匯出再匯入
        val json = ThemeIO.export(ctx, Prefs(ctx, ThemeStore.WORK), "粉紅快捷列", setOf(ThemeIO.Part.KEYS))
        KeyStyles.save(Prefs(ctx, ThemeStore.WORK), KeyStyles.EMPTY)
        ThemeIO.apply(ctx, Prefs(ctx, ThemeStore.WORK), ThemeIO.parse(json)!!)
        assertEquals(style, KeyStyles.load(Prefs(ctx, ThemeStore.WORK)).quick)

        // 離開這頁：快捷列關著的話就收起來
        StudioActivity::class.java.getDeclaredField("quickSelected").apply { isAccessible = true }.setBoolean(a, false)
        StudioActivity::class.java.getDeclaredMethod("refresh").apply { isAccessible = true }.invoke(a)
        assertTrue(kv.quickItems.isEmpty())

        // 上一步
        StudioActivity::class.java.getDeclaredMethod("undo").apply { isAccessible = true }.invoke(a)
        ShadowLooper.idleMainLooper()
        assertNull(KeyStyles.load(Prefs(ctx, ThemeStore.WORK)).quick)
    }

    /**
     * 鋪滿整個鍵盤的背景圖（上方列透明）：開快捷列時照原樣由上往下一整張，不拆開。
     * 圖最上面那條（例如花邊）在快捷列後面，不會被搬到選字列那邊（使用者的「粉色貓爪」就是這樣設計的）
     */
    @Test fun fullBleedImageStaysInOnePiece() {
        val p = Prefs(ctx)
        p.quickBar = true
        val red = Color.parseColor("#E04050")
        val green = Color.parseColor("#40A060")
        // 很寬的圖：只會裁掉左右，上下整張都在；最上面 10% 是紅的
        val bmp = Bitmap.createBitmap(1000, 100, Bitmap.Config.ARGB_8888).apply {
            eraseColor(green)
            for (y in 0 until 10) for (x in 0 until 1000) setPixel(x, y, red)
        }
        val img = Decals.storeBitmap(ctx, bmp)
        KeyStyles.save(p, KeyStyles(topBar = TopBarStyle(bg = Color.TRANSPARENT)).with(KeyStyles.KEYBOARD, KeyStyle(bgImage = ImageFill(img))))
        val kv = CatKeyboardView(ctx, p, Haptics(ctx))
        kv.quickItems = p.quickList()
        kv.measure(View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED)
        kv.layout(0, 0, kv.measuredWidth, kv.measuredHeight)
        assertEquals("鋪滿整個鍵盤", 0f, kv.keyboardImageFrame().top)
        val b = Bitmap.createBitmap(kv.measuredWidth, kv.measuredHeight, Bitmap.Config.ARGB_8888)
        kv.draw(Canvas(b))
        save(b, "quickbar-full-bleed-image")
        val d = 2.625f
        val gapX = 1080 / p.quickList().size // 兩顆快捷鈕中間的縫
        assertEquals("最上面（快捷列後面）是圖最上面的紅色", red, b.getPixel(gapX, (kv.floatH + 2 * d).toInt()))
        assertEquals("選字列那條是圖下面的綠色（沒有被換位置）", green, b.getPixel(540, (kv.floatH + 40 * d + 38 * d).toInt()))

        // 快捷列有自己的底色：背景圖改從快捷列下面開始鋪，圖最上面的紅色在選字列那條
        val strip = Color.parseColor("#FFF1E0")
        KeyStyles.save(p, KeyStyles(topBar = TopBarStyle(bg = Color.TRANSPARENT), quick = QuickBarStyle(strip = strip))
            .with(KeyStyles.KEYBOARD, KeyStyle(bgImage = ImageFill(img))))
        val kv2 = CatKeyboardView(ctx, p, Haptics(ctx))
        kv2.quickItems = p.quickList()
        kv2.measure(View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED)
        kv2.layout(0, 0, kv2.measuredWidth, kv2.measuredHeight)
        assertEquals("從快捷列（含下面的縫）下面開始鋪", 49 * d, kv2.keyboardImageFrame().top, 0.6f)
        val b2 = Bitmap.createBitmap(kv2.measuredWidth, kv2.measuredHeight, Bitmap.Config.ARGB_8888)
        kv2.draw(Canvas(b2))
        save(b2, "quickbar-full-bleed-image-strip")
        assertEquals("快捷列那條是它自己的底色", strip, b2.getPixel(gapX, (kv2.floatH + 2 * d).toInt()))
        assertEquals("快捷列下面的縫也是快捷列的底色", strip, b2.getPixel(540, (kv2.floatH + 44 * d).toInt()))
        assertEquals("快捷列下面就是圖最上面的紅色", red, b2.getPixel(540, (kv2.floatH + 49 * d + 2 * d).toInt()))
        // 快捷列關掉：一樣鋪滿整個鍵盤
        kv2.quickItems = emptyList()
        kv2.measure(View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED)
        kv2.layout(0, 0, kv2.measuredWidth, kv2.measuredHeight)
        assertEquals(0f, kv2.keyboardImageFrame().top)
    }

    @Test fun stitchBorderOnQuickBar() {
        val st = style.copy(bg = Color.parseColor("#FF8FB1"), border = Color.parseColor("#FFF6E8"), radius = 0.4f,
            borderStyle = "stitch", borderWidth = 2f, borderInset = 4f)
        assertEquals(st, QuickBarStyle.fromJson(JSONObject(st.toJson().toString())))
        assertNull(QuickBarStyle.fromJson(JSONObject().put("borderStyle", "zigzag")))

        val p = Prefs(ctx)
        p.theme = "macaron_butter"
        p.quickBar = true
        KeyStyles.save(p, KeyStyles(quick = st))
        val kv = CatKeyboardView(ctx, p, Haptics(ctx))
        kv.quickItems = p.quickList()
        kv.measure(View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED)
        kv.layout(0, 0, kv.measuredWidth, kv.measuredHeight)
        val b = Bitmap.createBitmap(kv.measuredWidth, kv.measuredHeight, Bitmap.Config.ARGB_8888)
        kv.draw(Canvas(b))
        save(b, "quickbar-stitch")
        // 第一顆按鈕：上緣是底色，往內 4dp 才有縫線（在按鈕上緣中間那一段找）
        val dp = 2.625f
        val n = p.quickList().size
        val w = 1080f / n
        val top = kv.floatH + 3 * dp // 快捷列在最上面：按鈕框從上緣往下 3dp 開始
        val boxTop = top + 4 * dp
        fun hasLine(y: Float): Boolean {
            for (x in (w * 0.35f).toInt()..(w * 0.65f).toInt()) {
                val c = b.getPixel(x, y.toInt())
                if (Color.red(c) > 235 && Color.green(c) > 220 && Color.blue(c) > 205) return true // 米白縫線
            }
            return false
        }
        assertFalse(hasLine(boxTop + 1))
        assertTrue(hasLine(boxTop + 4 * dp))

        // 工作室：快捷列頁有外框樣式，選縫線多一個離邊距離
        val a = Robolectric.buildActivity(StudioActivity::class.java).setup().get()
        val work_p = Prefs(ctx, ThemeStore.WORK) // 工作室改的是工作副本
        val skv = StudioActivity::class.java.getDeclaredField("kv").apply { isAccessible = true }.get(a) as CatKeyboardView
        KeyStyles.save(Prefs(ctx, ThemeStore.WORK), KeyStyles.EMPTY)
        StudioActivity::class.java.getDeclaredField("styles").apply { isAccessible = true }.set(a, KeyStyles.EMPTY)
        skv.onQuickBarPicked!!.invoke()
        ShadowLooper.idleMainLooper()
        val root = a.window.decorView
        assertNotNull(find(root) { it is TextView && it.text == "外框樣式" })
        assertNull(find(root) { it is TextView && it.text.startsWith("縫線離邊距離") })
        (find(root) { it is Button && it.text.toString().endsWith("縫線") } as Button).performClick()
        ShadowLooper.idleMainLooper()
        assertEquals("stitch", KeyStyles.load(Prefs(ctx, ThemeStore.WORK)).quick!!.borderStyle)
        assertNotNull(find(root) { it is TextView && it.text.startsWith("縫線離邊距離") })
    }
}
