package io.github.catpawkb.catpaw

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream

/**
 * 主題匯入／匯出（像酒館的主題檔）：把外觀相關的設定存成一個 JSON 檔，
 * 傳給別人匯入就能套用一模一樣的鍵盤。
 *
 * 檔案格式：
 * {
 *   "format": "catpaw-keyboard-theme", "version": 1, "name": "我的奶油黃",
 *   "theme": "macaron_butter",
 *   "colors": { "bg": "#FDF0F5", "key": ..., "text": ..., "sub": ..., "accent": ... },
 *   "keyHeight": 45,
 *   "fonts": { "zh": "wenkai", "zhuyin": "huninn", "en": "system" },   // 選擇性
 *   "effect": "spell",                                                  // 選擇性
 *   "stickers": { "enter": "<PNG base64>", ... },                       // 選擇性
 *   "quickBar": { "on": true, "items": [ { "t": "()", "on": true } ] }, // 選擇性
 *   "keyStyles": { "zy:ㄅ": { "bg": "#FFFFE08A", "radius": 0.5 }, "@enter": {...} } // 選擇性
 * }
 * 自己上傳的字體不會放進檔案（太大，也可能有授權問題），對方沒有的話會換成系統字體。
 */
object ThemeIO {
    const val FORMAT = "catpaw-keyboard-theme"
    const val VERSION = 1
    /** 匯入時最多讀多大的檔案 */
    /**
     * 匯入的檔案最大多大。主題裡有 GIF、按鍵圖片時檔案會很大（圖片轉成文字還會再大三分之一），
     * 以前 10 MB 太小，自己匯出的主題都匯不回來。
     */
    const val MAX_BYTES = 60 * 1024 * 1024

    enum class Part(val title: String) {
        FONTS("字體"),
        EFFECT("按鍵動畫"),
        STICKERS("功能鍵貼圖"),
        QUICK("快捷符號列"),
        KEYS("單顆按鍵樣式、底圖、鍵盤背景圖、上方列和快捷列的顏色（主題工作室）"),
        DECALS("貼上的圖案（主題工作室）"),
    }

    private fun hex(c: Int) = String.format("#%06X", 0xFFFFFF and c)

    // ---------- 匯出 ----------

    fun export(ctx: Context, prefs: Prefs, name: String, parts: Set<Part>): String {
        val o = JSONObject()
        o.put("format", FORMAT)
        o.put("version", VERSION)
        // 2 = 注音、英文分開設計（以前的主題檔，匯入時把共用的設計複製一份給英文頁）
        o.put("pages", 2)
        o.put("name", name.ifBlank { "我的貓爪鍵盤" })
        o.put("theme", prefs.theme)
        o.put("colors", JSONObject()
            .put("bg", hex(prefs.customBg)).put("key", hex(prefs.customKey)).put("text", hex(prefs.customText))
            .put("sub", hex(prefs.customSub)).put("accent", hex(prefs.customAccent)))
        o.put("keyHeight", prefs.keyHeightDp)
        if (Part.FONTS in parts) {
            o.put("fonts", JSONObject().put("zh", prefs.zhFont).put("zhuyin", prefs.zhuyinFont).put("en", prefs.enFont))
        }
        // 按鍵動畫用到的自己的圖（全部按鍵的自訂動畫、單顆鍵的動畫）
        val effectImages = HashSet<String>()
        if (Part.EFFECT in parts) {
            o.put("effect", prefs.pressEffect)
            prefs.pressEffectColor?.let { o.put("effectColor", String.format("#%08X", it)) }
            if (prefs.pressEffect == "custom") {
                val c = prefs.customEffect
                o.put("customEffect", c.toJson())
                if (c.isImage) effectImages.add(c.fileName)
            }
        }
        if (Part.KEYS in parts) {
            val ks = KeyStyles.load(prefs)
            for (st in ks.map.values) st.effect?.custom?.takeIf { it.isImage }?.let { effectImages.add(it.fileName) }
            effectImages += ks.imageFiles // 按鍵底圖、鍵盤背景圖（GIF 照原檔）
        }
        if (effectImages.isNotEmpty()) {
            val imgs = JSONObject()
            for (n in effectImages) Decals.exportBytes(ctx, n)?.let { imgs.put(n, Base64.encodeToString(it, Base64.NO_WRAP)) }
            o.put("effectImages", imgs)
        }
        if (Part.STICKERS in parts) {
            val st = JSONObject()
            for (slot in StickerSlot.values()) {
                val f = Stickers.file(ctx, prefs, slot) ?: continue
                st.put(slot.id, Base64.encodeToString(f.readBytes(), Base64.NO_WRAP))
            }
            if (st.length() > 0) o.put("stickers", st)
        }
        if (Part.QUICK in parts) {
            val items = JSONArray()
            for (q in prefs.quickEntries()) items.put(JSONObject().put("t", q.text).put("on", q.on))
            o.put("quickBar", JSONObject().put("on", prefs.quickBar).put("items", items))
        }
        if (Part.KEYS in parts) {
            val ks = KeyStyles.load(prefs)
            if (ks.map.isNotEmpty() || ks.topBar != null || ks.quick != null || ks.popup != null || ks.pageBar != null) o.put("keyStyles", ks.toJson())
        }
        if (Part.DECALS in parts) {
            val list = Decals.load(prefs)
            if (list.isNotEmpty()) o.put("decals", Decals.exportJson(ctx, list))
        }
        dedupeImages(o)
        // WebP 的圖在主題檔裡改叫 .png：舊版 App 只認得 .png／.gif 的名字，不改的話那些圖匯入時會被丟掉。
        // 只是名字，匯入時看的是檔案內容，新版、舊版都讀得出來
        return WEBP_NAME.replace(o.toString(2), "$1_w.png")
    }

    private val WEBP_NAME = Regex("(decal_[0-9_]+)\\.webp")

    /**
     * 內容一模一樣的圖只放一份進主題檔：其他檔名的那幾份拿掉，用到它們的地方（按鍵底圖、快捷列按鈕圖、
     * 頁數條小圖示、按鍵動畫的圖、貼上的圖案）都改成指向留下來的那一份。
     * 大小、位置、角度、裁切這些都記在「用到它的地方」，不在圖片裡，所以共用一份畫出來完全一樣。
     * 只在同一區（按鍵用的圖、圖案用的圖）裡合併，舊版 App 匯入時找得到。
     */
    internal fun dedupeImages(o: JSONObject) {
        val rename = HashMap<String, String>()
        fun dedupe(imgs: JSONObject?) {
            if (imgs == null) return
            val first = HashMap<String, String>() // 圖片內容 → 留下來的檔名
            for (n in imgs.keys().asSequence().toList().sorted()) {
                val b64 = imgs.optString(n)
                val keep = first[b64]
                if (keep == null) first[b64] = n else { rename[n] = keep; imgs.remove(n) }
            }
        }
        dedupe(o.optJSONObject("effectImages"))
        dedupe(o.optJSONObject("decals")?.optJSONObject("images"))
        if (rename.isEmpty()) return
        fun fix(s: String): String = rename[s]
            ?: s.takeIf { it.startsWith(Decal.FILE) }?.let { rename[it.removePrefix(Decal.FILE)] }?.let { Decal.FILE + it }
            ?: s
        fun walk(v: Any?) {
            when (v) {
                is JSONObject -> for (k in v.keys().asSequence().toList()) {
                    when (val c = v.opt(k)) { is String -> v.put(k, fix(c)); else -> walk(c) }
                }
                is JSONArray -> for (i in 0 until v.length()) {
                    when (val c = v.opt(i)) { is String -> v.put(i, fix(c)); else -> walk(c) }
                }
            }
        }
        walk(o)
    }

    // ---------- 匯入 ----------

    /** 讀檔：不是貓爪鍵盤的主題檔就回傳 null */
    fun parse(text: String): JSONObject? = try {
        JSONObject(text).takeIf { it.optString("format") == FORMAT }
    } catch (_: Exception) {
        null
    }

    /** 給確認視窗看的：主題名稱、包含哪些東西 */
    fun describe(o: JSONObject): Pair<String, List<String>> {
        val parts = mutableListOf("主題與配色")
        if (o.has("fonts")) parts.add("字體")
        if (o.has("effect")) parts.add("按鍵動畫")
        o.optJSONObject("stickers")?.let { if (it.length() > 0) parts.add("功能鍵貼圖 ${it.length()} 張") }
        if (o.has("quickBar")) parts.add("快捷符號列")
        o.optJSONObject("keyStyles")?.let { if (it.length() > 0) parts.add("單顆按鍵樣式 ${it.length()} 組") }
        o.optJSONObject("decals")?.optJSONArray("items")?.let { if (it.length() > 0) parts.add("圖案 ${it.length()} 個") }
        return o.optString("name", "沒有名字的主題") to parts
    }

    private val knownThemes: Set<String> by lazy {
        setOf("classic", "classic_light", "stitch", "catpaw", "custom") +
            MacaronTheme.PALETTES.map { it.id } + MagicTheme.PALETTES.map { it.id }
    }

    /** 套用主題檔，回傳要提醒使用者的事（例如字體沒有） */
    fun apply(ctx: Context, prefs: Prefs, o: JSONObject): List<String> {
        val warnings = ArrayList<String>()

        o.optJSONObject("colors")?.let { c ->
            fun col(k: String, set: (Int) -> Unit) {
                val s = c.optString(k)
                try { if (s.isNotEmpty()) set(Color.parseColor(s)) } catch (_: Exception) {}
            }
            col("bg") { prefs.customBg = it }
            col("key") { prefs.customKey = it }
            col("text") { prefs.customText = it }
            col("sub") { prefs.customSub = it }
            col("accent") { prefs.customAccent = it }
        }
        val theme = o.optString("theme")
        if (theme in knownThemes) {
            prefs.theme = theme
        } else if (theme.isNotEmpty()) {
            prefs.theme = "custom"
            warnings.add("這個主題（$theme）你的版本還沒有，先用檔案裡的配色代替")
        }
        if (o.has("keyHeight")) prefs.keyHeightDp = o.optInt("keyHeight", prefs.keyHeightDp).coerceIn(36, 64)

        o.optJSONObject("fonts")?.let { f ->
            val available = Fonts.options(ctx).map { it.first }.toSet()
            fun font(k: String, label: String, set: (String) -> Unit) {
                val id = f.optString(k)
                if (id.isEmpty()) return
                if (id in available) set(id)
                else {
                    set("system")
                    warnings.add("${label}字體是對方自己上傳的，你這邊沒有，先用系統字體")
                }
            }
            font("zh", "中文") { prefs.zhFont = it }
            font("zhuyin", "注音") { prefs.zhuyinFont = it }
            font("en", "英文") { prefs.enFont = it }
        }

        if (o.has("effect")) {
            val e = o.optString("effect")
            if (PressEffects.ALL.any { it.first == e }) prefs.pressEffect = e
            prefs.pressEffectColor = o.optString("effectColor").takeIf { it.isNotEmpty() }
                ?.let { try { android.graphics.Color.parseColor(it) } catch (_: Exception) { null } }
        }

        o.optJSONObject("stickers")?.let { st ->
            // 主題有帶貼圖：先清掉原本的，再換成檔案裡的
            for (slot in StickerSlot.values()) Stickers.remove(prefs, slot)
            for (slot in StickerSlot.values()) {
                val b64 = st.optString(slot.id)
                if (b64.isEmpty()) continue
                try {
                    val bytes = Base64.decode(b64, Base64.DEFAULT)
                    // 重新解碼再存一次：確定真的是圖片，也順便限制大小
                    // 先看尺寸、縮小再解碼（尺寸超大的圖不會把記憶體吃光）
                    val bmp = Decals.decodeCapped(bytes, 384)
                    if (bmp == null) { warnings.add("${slot.title}的貼圖壞掉了，略過"); continue }
                    val s = minOf(1f, 384f / maxOf(bmp.width, bmp.height))
                    val fixed = if (s < 1f) Bitmap.createScaledBitmap(bmp, (bmp.width * s).toInt(), (bmp.height * s).toInt(), true) else bmp
                    val out = ByteArrayOutputStream()
                    fixed.compress(Bitmap.CompressFormat.PNG, 100, out)
                    Stickers.setBytes(ctx, prefs, slot, out.toByteArray())
                } catch (_: Exception) {
                    warnings.add("${slot.title}的貼圖讀不出來，略過")
                }
            }
            prefs.sp.edit().putLong("stickers_ver", System.currentTimeMillis()).apply()
        }

        o.optJSONObject("quickBar")?.let { q ->
            prefs.quickBar = q.optBoolean("on", prefs.quickBar)
            q.optJSONArray("items")?.let { arr ->
                val list = (0 until arr.length()).mapNotNull { i ->
                    arr.optJSONObject(i)?.let { Prefs.QuickEntry(it.optString("t").replace(" ", ""), it.optBoolean("on", true)) }
                }.filter { it.text.isNotEmpty() }
                if (list.isNotEmpty()) prefs.setQuickEntries(list)
            }
        }
        // 按鍵動畫的圖：存一份新的，再把設定裡的檔名換成新的
        val rename = HashMap<String, String>()
        o.optJSONObject("effectImages")?.let { imgs ->
            for (n in imgs.keys()) {
                val newName = try { Decals.storeBytes(ctx, Base64.decode(imgs.optString(n), Base64.DEFAULT), keepGif = true, maxPx = Decals.FILL_MAX_PX) } catch (_: Exception) { null }
                if (newName != null) rename[n] = newName else warnings.add("有一張按鍵動畫的圖片壞掉了，改用愛心")
            }
        }
        fun fix(c: CustomEffect?): CustomEffect? = when {
            c == null || !c.isImage -> c
            rename[c.fileName] != null -> c.copy(particle = Decal.FILE + rename[c.fileName])
            else -> c.copy(particle = "shape:heart")
        }
        if (o.optString("effect") == "custom") {
            fix(CustomEffect.fromJson(o.optJSONObject("customEffect")) ?: CustomEffect())?.let { prefs.customEffect = it }
        }
        o.optJSONObject("keyStyles")?.let { ks ->
            val loaded = KeyStyles.fromJson(ks)
            var lostImage = false
            KeyStyles.save(prefs, KeyStyles(loaded.map.mapValues { (_, st0) ->
                val st = st0.effect?.custom?.let { st0.copy(effect = st0.effect.copy(custom = fix(it))) } ?: st0
                // 底圖：換成新存的檔名；圖壞掉的話就拿掉底圖（顏色那些設定還是留著）
                st.bgImage?.let { f ->
                    val n = rename[f.img]
                    if (n != null) st.copy(bgImage = f.copy(img = n)) else { lostImage = true; st.copy(bgImage = null) }
                } ?: st
            }.filterValues { !it.isEmpty }, loaded.topBar, loaded.quick?.let { q ->
                // 快捷列按鈕圖片：換成新存的檔名；壞掉就拿掉（其他顏色留著）
                q.frame?.let { f ->
                    val n = rename[f.img]
                    if (n != null) q.copy(frame = f.copy(img = n)) else { lostImage = true; q.copy(frame = null) }
                } ?: q
            }, loaded.pageTops, loaded.popup, loaded.pageBar?.let { b ->
                // 頁數條的小圖示：換成新存的檔名；壞掉就拿掉（顏色留著）
                b.thumb?.let { t ->
                    val n = rename[t]
                    if (n != null) b.copy(thumb = n) else { lostImage = true; b.copy(thumb = null) }
                } ?: b
            }))
            if (lostImage) warnings.add("有底圖的圖片壞掉了，那幾顆鍵先用底色")
        }
        o.optJSONObject("decals")?.let {
            val (list, broken) = Decals.importJson(ctx, it)
            Decals.save(prefs, list)
            if (broken > 0) warnings.add("有 $broken 個圖案的圖片壞掉了，略過")
        }
        // 舊的主題檔：注音和英文以前共用設計，複製一份給英文頁，英文鍵盤才不會變回原本的樣子
        if (o.optInt("pages", 1) < 2) ThemeStore.splitEnglish(prefs)
        return warnings
    }
}
