package io.github.catpawkb.catpaw

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.View
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * 相同的圖只存一份：
 * - 存圖時手機裡已經有一模一樣的，就用那一張
 * - 匯出主題檔時，內容一樣的圖只放一份，用到的地方都指向它
 * 大小、位置、裁切記在用到它的地方，所以共用一份畫出來完全一樣；改其中一顆也不會動到其他顆。
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-420dpi")
class ImageDedupeTest {
    private val ctx = RuntimeEnvironment.getApplication()

    private fun picture(color: Int, w: Int = 120, h: Int = 90): Bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
        val c = Canvas(this)
        c.drawColor(color)
        c.drawCircle(w / 3f, h / 2f, h / 4f, android.graphics.Paint().apply { this.color = Color.WHITE })
    }

    private fun files() = Decals.dir(ctx).listFiles()!!.map { it.name }.toSet()

    @Test fun samePictureIsStoredOnce() {
        val a = Decals.storeBitmap(ctx, picture(Color.MAGENTA))
        val b = Decals.storeBitmap(ctx, picture(Color.MAGENTA))
        assertEquals("同一張圖選兩次：用同一個檔案", a, b)
        val c = Decals.storeBitmap(ctx, picture(Color.CYAN))
        assertNotEquals("不一樣的圖：另外存", a, c)
        assertEquals(2, files().size)
        // 從位元組存（匯入主題檔時）也一樣
        val bytes = File(Decals.dir(ctx), a).readBytes()
        assertEquals(a, Decals.storeBytes(ctx, bytes))
    }

    /** 以前存的：內容一樣、檔名不同的好幾份（直接寫檔，模擬舊版存下來的） */
    private fun legacyCopies(bytes: ByteArray, n: Int, tag: String): List<String> =
        (1..n).map { i -> "decal_17000000000${tag}_$i.png".also { File(Decals.dir(ctx), it).writeBytes(bytes) } }

    private fun render(p: Prefs): Bitmap {
        val kv = CatKeyboardView(ctx, p, Haptics(ctx))
        kv.rows = Layouts.ZHUYIN
        kv.measure(View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED)
        kv.layout(0, 0, kv.measuredWidth, kv.measuredHeight)
        return Bitmap.createBitmap(kv.width, kv.height, Bitmap.Config.ARGB_8888).also { kv.draw(Canvas(it)) }
    }

    private fun fill(img: String, zoom: Double, cx: Double, nine: Boolean = false) =
        JSONObject().put("img", img).put("zoom", zoom).put("cx", cx).put("cy", 0.5).put("nine", nine)

    @Test fun exportKeepsOneCopyAndLooksTheSame() {
        val keyPng = Decals.toBytes(picture(Color.rgb(255, 214, 220), 200, 200))
        val pawPng = Decals.toBytes(picture(Color.rgb(203, 112, 135), 64, 64))
        val keys = legacyCopies(keyPng, 4, "1")   // 4 份一樣的按鍵底圖
        val paws = legacyCopies(pawPng, 3, "2")   // 3 份一樣的小貓爪
        val p = Prefs(ctx)
        p.theme = "classic"
        // 同一張圖用在不同地方，大小、位置、九宮格都不一樣
        KeyStyles.save(p, KeyStyles.fromJson(JSONObject()
            .put("@zhuyin", JSONObject().put("bgImage", fill(keys[0], 1.0, 0.5, nine = true)))
            .put("enter", JSONObject().put("bgImage", fill(keys[1], 1.6, 0.3)))
            .put("backspace", JSONObject().put("bgImage", fill(keys[2], 0.8, 0.7)))
            .put("@quick", JSONObject().put("frame", JSONObject().put("img", keys[3]).put("sx", 0.3).put("sy", 0.3)))))
        Decals.save(p, listOf(
            Decal("a", "zy:ㄆ", Decal.FILE + paws[0], x = 0.2f, y = 0.7f, size = 0.3f, rotation = -11f),
            Decal("b", "zy:ㄑ", Decal.FILE + paws[1], x = 0.7f, y = 0.7f, size = 0.4f, rotation = 12f),
        ))
        p.pressEffect = "custom"
        p.customEffect = CustomEffect(particle = Decal.FILE + paws[2])
        val before = render(p)

        val text = ThemeIO.export(ctx, p, "共用測試", ThemeIO.Part.values().toSet())
        val o = JSONObject(text)
        val effectImgs = o.getJSONObject("effectImages")
        val decalImgs = o.getJSONObject("decals").getJSONObject("images")
        assertEquals("按鍵、快捷列、按鍵動畫用的圖：只剩 2 份（底圖、貓爪各一）", 2, effectImgs.length())
        assertEquals("貼上的圖案：只剩 1 份", 1, decalImgs.length())
        // 每個用到圖的地方都指向還在的那一份
        val ks = o.getJSONObject("keyStyles")
        for (k in listOf("@zhuyin", "enter", "backspace")) assertTrue(k, effectImgs.has(ks.getJSONObject(k).getJSONObject("bgImage").getString("img")))
        assertTrue(effectImgs.has(ks.getJSONObject("@quick").getJSONObject("frame").getString("img")))
        assertTrue(effectImgs.has(o.getJSONObject("customEffect").getString("particle").removePrefix(Decal.FILE)))
        val items = o.getJSONObject("decals").getJSONArray("items")
        for (i in 0 until items.length()) assertTrue(decalImgs.has(items.getJSONObject(i).getString("img").removePrefix(Decal.FILE)))
        // 大小、位置、角度照舊
        assertEquals(1.6, ks.getJSONObject("enter").getJSONObject("bgImage").getDouble("zoom"), 1e-6)
        assertEquals(0.7, ks.getJSONObject("backspace").getJSONObject("bgImage").getDouble("cx"), 1e-6)
        assertEquals(12.0, items.getJSONObject(1).getDouble("rotation"), 1e-6)

        // 匯入另一份設定：沒有警告、畫出來跟原本一模一樣
        val q = Prefs(ctx, "dedupe_import")
        q.sp.edit().clear().commit()
        val warnings = ThemeIO.apply(ctx, q, ThemeIO.parse(text)!!)
        assertTrue(warnings.toString(), warnings.isEmpty())
        assertTrue("畫出來一樣", before.sameAs(render(q)))
        // 匯入的圖也沒有多存：按鍵底圖、貓爪在手機裡各只有原本那一份（被拿來共用）
        val used = ThemeStore.imagesOf(q)
        assertEquals("匯入後用到的圖只有 2 個檔案：$used", 2, used.size)
    }

    @Test fun changingOneKeyLeavesTheOthersAlone() {
        val shared = Decals.storeBitmap(ctx, picture(Color.rgb(255, 241, 228), 200, 200))
        val p = Prefs(ctx)
        p.theme = "classic"
        KeyStyles.save(p, KeyStyles.fromJson(JSONObject()
            .put("@zhuyin", JSONObject().put("bgImage", fill(shared, 1.0, 0.5)))
            .put("enter", JSONObject().put("bgImage", fill(shared, 1.2, 0.4)))))
        val zhuyinBefore = render(p)
        // 只把 Enter 換成另一張圖
        val other = Decals.storeBitmap(ctx, picture(Color.BLUE, 200, 200))
        val ks = KeyStyles.load(p)
        KeyStyles.save(p, ks.with("enter", ks.map["enter"]!!.copy(bgImage = ks.map["enter"]!!.bgImage!!.copy(img = other))))
        ThemeStore.cleanupImages(ctx)
        assertTrue("注音鍵還在用的圖沒被刪", File(Decals.dir(ctx), shared).exists())
        assertEquals(shared, KeyStyles.load(p).map["@zhuyin"]!!.bgImage!!.img)
        // 注音鍵那一區畫出來沒變（只有 Enter 變了）
        val after = render(p)
        val row = (after.height * 0.45f).toInt()
        val zhKeyX = (1080 * 0.05f).toInt()
        assertEquals("注音鍵還是同一張圖", zhuyinBefore.getPixel(zhKeyX, row), after.getPixel(zhKeyX, row))
        // Enter 換成另一張後，原本那張只剩注音鍵在用；連注音鍵也換掉，清理時才會被刪
        KeyStyles.save(p, KeyStyles.load(p).with("@zhuyin", null))
        ThemeStore.cleanupImages(ctx)
        assertTrue("沒有人用了才刪", !File(Decals.dir(ctx), shared).exists())
    }

    @Test fun nothingToMergeLeavesFileAsIs() {
        val o = JSONObject().put("effectImages", JSONObject().put("decal_1_a.png", "AAAA").put("decal_2_b.png", "BBBB"))
            .put("keyStyles", JSONObject().put("enter", JSONObject().put("bgImage", JSONObject().put("img", "decal_2_b.png"))))
        ThemeIO.dedupeImages(o)
        assertEquals(2, o.getJSONObject("effectImages").length())
        assertEquals("decal_2_b.png", o.getJSONObject("keyStyles").getJSONObject("enter").getJSONObject("bgImage").getString("img"))
    }
}
