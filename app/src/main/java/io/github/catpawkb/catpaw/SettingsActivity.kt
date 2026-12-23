package io.github.catpawkb.catpaw

import android.app.Activity
import android.content.Intent
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView

/** 設定頁：啟用步驟、試打區、震動和外觀調整 */
class SettingsActivity : Activity() {

    private lateinit var prefs: Prefs
    private lateinit var haptics: Haptics
    private lateinit var root: LinearLayout
    private var status: TextView? = null
    private lateinit var customMsRow: View
    private var preview: CatKeyboardView? = null
    private val stickerThumbs = HashMap<StickerSlot, android.widget.ImageView>()

    /** 設定一改，預覽就重畫（要存成欄位，不然會被系統回收掉） */
    private val previewListener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        preview?.let {
            it.reloadPrefs()
            it.quickItems = if (prefs.quickBar) prefs.quickList() else emptyList()
        }
    }

    override fun onDestroy() {
        prefs.sp.unregisterOnSharedPreferenceChangeListener(previewListener)
        super.onDestroy()
    }

    // ---------- 功能鍵貼圖 ----------

    private fun stickerRow(slot: StickerSlot) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, (4 * dp).toInt(), 0, (4 * dp).toInt())
        }
        val thumb = android.widget.ImageView(this).apply {
            scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
            setBackgroundColor(0x11000000)
        }
        stickerThumbs[slot] = thumb
        refreshThumb(slot)
        row.addView(thumb, LinearLayout.LayoutParams((48 * dp).toInt(), (48 * dp).toInt()))
        row.addView(TextView(this).apply {
            text = slot.title
            textSize = 15f
            setPadding((12 * dp).toInt(), 0, 0, 0)
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(Button(this).apply {
            text = "選圖片"
            isAllCaps = false
            setOnClickListener {
                val i = ImagePicker.intent()
                @Suppress("DEPRECATION")
                startActivityForResult(i, REQ_STICKER + slot.ordinal)
            }
        })
        row.addView(Button(this).apply {
            text = "移除"
            isAllCaps = false
            setOnClickListener {
                Stickers.remove(prefs, slot)
                refreshThumb(slot)
                bumpStickers()
            }
        })
        root.addView(row)
    }

    private fun refreshThumb(slot: StickerSlot) {
        val f = Stickers.file(this, prefs, slot)
        stickerThumbs[slot]?.setImageBitmap(f?.let { android.graphics.BitmapFactory.decodeFile(it.path) })
    }

    /** 通知鍵盤重新讀貼圖 */
    private fun bumpStickers() = prefs.sp.edit().putLong("stickers_ver", System.currentTimeMillis()).apply()

    @Deprecated("startActivityForResult 在這裡夠用")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (Eyedropper.onResult(this, requestCode, resultCode, data)) return
        if (requestCode == REQ_MY_STICKER) {
            if (resultCode != RESULT_OK || data == null) return
            val uris = ArrayList<android.net.Uri>()
            data.clipData?.let { cd -> for (i in 0 until cd.itemCount) uris.add(cd.getItemAt(i).uri) }
            if (uris.isEmpty()) data.data?.let { uris.add(it) }
            var ok = 0
            var bad = 0
            for (u in uris) {
                val name = try {
                    contentResolver.openInputStream(u)?.use { input ->
                        val bytes = input.readBytes()
                        if (bytes.size > 40 * 1024 * 1024) null else MyStickers.add(this, bytes)
                    }
                } catch (_: Exception) { null }
                if (name != null) ok++ else bad++
            }
            prefs.sp.edit().putLong("my_stickers_ver", System.currentTimeMillis()).apply() // 讓鍵盤重新整理
            android.widget.Toast.makeText(this, "加了 $ok 張貼圖" + if (bad > 0) "（$bad 張讀不出來）" else "", android.widget.Toast.LENGTH_LONG).show()
            showPage("mystickers")
            return
        }
        if (requestCode == REQ_EXPORT) {
            val uri = data?.data
            val content = pendingExport
            pendingExport = null
            if (resultCode != RESULT_OK || uri == null || content == null) return
            try {
                val bytes = content.toByteArray(Charsets.UTF_8)
                contentResolver.openOutputStream(uri, "wt")?.use { it.write(bytes) }
                android.widget.Toast.makeText(this, "主題已匯出（${mb(bytes.size.toLong())}），可以把檔案傳給別人了", android.widget.Toast.LENGTH_LONG).show()
            } catch (e: Exception) {
                android.widget.Toast.makeText(this, "存檔失敗：${e.message}", android.widget.Toast.LENGTH_LONG).show()
            }
            return
        }
        if (requestCode == REQ_IMPORT) {
            val uri = data?.data
            if (resultCode == RESULT_OK && uri != null) handleImport(uri)
            return
        }
        if (requestCode == REQ_FONT) {
            val uri = data?.data
            if (resultCode != RESULT_OK || uri == null) return
            val r = Fonts.import(this, uri)
            android.widget.Toast.makeText(this, r.message, android.widget.Toast.LENGTH_LONG).show()
            if (r.id != null) recreate() // 重新整理字體清單
            return
        }
        val slot = StickerSlot.values().getOrNull(requestCode - REQ_STICKER) ?: return
        val uri = data?.data
        if (resultCode != RESULT_OK || uri == null) return
        if (Stickers.import(this, prefs, slot, uri) != null) {
            refreshThumb(slot)
            bumpStickers()
        } else {
            android.widget.Toast.makeText(this, "這張圖讀不出來，換一張試試", android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    // ---------- 自訂配色 ----------

    /** 色票：每一行是一個色系，由淺到深 */
    private val paletteFamilies = listOf(
        "粉" to listOf("#FFE4EC", "#F9C9D6", "#F48FB1", "#D8577E"),
        "橘" to listOf("#FFE8D9", "#FFC9A8", "#FFA06E", "#E07A45"),
        "黃" to listOf("#FFF7CC", "#FFE98A", "#FFD54F", "#E0B12E"),
        "綠" to listOf("#E3F5EA", "#B9E4C9", "#7FCFA0", "#3F9E6C"),
        "藍" to listOf("#E3F0FF", "#B8D6FA", "#7BAAF0", "#3F72C8"),
        "紫" to listOf("#EEE6FA", "#D5C4F2", "#B39CF0", "#7A5CC8"),
        "棕" to listOf("#F3E8DC", "#DCC3A8", "#B08B68", "#6B4F3A"),
        "灰" to listOf("#FFFFFF", "#D9D9DE", "#8E8E99", "#2E2E38"),
    )

    /** 整組配色：名稱、背景、按鍵、文字、小字、強調色 */
    private class ColorPreset(val name: String, val bg: String, val key: String, val text: String, val sub: String, val accent: String)

    private val colorPresets = listOf(
        ColorPreset("🌸 粉色", "#FFE8EF", "#FFFFFF", "#8C4A5E", "#D08AA0", "#F48FB1"),
        ColorPreset("🫐 藍色", "#E6F0FF", "#FFFFFF", "#3E5A86", "#8AA6CF", "#7BAAF0"),
        ColorPreset("🌿 綠色", "#E5F5EC", "#FFFFFF", "#3D6B55", "#84B89D", "#6CC59A"),
        ColorPreset("💜 紫色", "#EEE7FA", "#FFFFFF", "#5C4A85", "#A08CC8", "#B39CF0"),
        ColorPreset("🍑 蜜桃", "#FFEDE2", "#FFFFFF", "#8A5038", "#D2957A", "#FFA987"),
        ColorPreset("🍋 檸檬", "#FFF8D6", "#FFFFFF", "#7A6420", "#C2A64A", "#F5CF4A"),
        ColorPreset("🍫 奶茶", "#F1E6DA", "#FFFAF3", "#6B4F3A", "#B0937A", "#C9A27E"),
        ColorPreset("🌙 夜空", "#23243A", "#34365A", "#E8E6FF", "#9A98C8", "#A58CFF"),
    )

    private fun swatch(color: Int, sizeDp: Int) = View(this).apply {
        background = android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.OVAL
            setColor(color)
            setStroke((1 * dp).toInt(), 0x33000000)
        }
        layoutParams = LinearLayout.LayoutParams((sizeDp * dp).toInt(), (sizeDp * dp).toInt()).apply {
            setMargins((4 * dp).toInt(), (4 * dp).toInt(), (4 * dp).toInt(), (4 * dp).toInt())
        }
    }

    /** 一個可以調的顏色（背景、按鍵…）：目前的顏色、名稱、選色按鈕；點這一列＝選它當色票要套用的對象 */
    private class ColorSlot(val label: String, val get: () -> Int, val set: (Int) -> Unit) {
        lateinit var row: LinearLayout
        lateinit var chip: View
    }

    /**
     * 調了自訂配色：
     * - 正在用「我的主題」：這個主題的底色改成自訂配色
     * - 正在用其他內建主題：換到內建的「自訂配色」主題（剛調的顏色帶過去）
     */
    private fun switchToCustom() {
        if (prefs.theme == "custom") return
        val active = ThemeStore.activeId(prefs)
        if (!ThemeStore.isBuiltIn(active)) {
            prefs.theme = "custom"
            return
        }
        val keep = listOf(prefs.customBg, prefs.customKey, prefs.customText, prefs.customSub, prefs.customAccent)
        ThemeStore.applyTheme(this, prefs, "custom")
        prefs.customBg = keep[0]; prefs.customKey = keep[1]; prefs.customText = keep[2]
        prefs.customSub = keep[3]; prefs.customAccent = keep[4]
    }

    /** 選色器視窗：大色塊＋彩虹條、新舊顏色對照、色碼欄 */
    private fun showColorPicker(label: String, initial: Int, onPick: (Int) -> Unit) =
        ColorDialog.show(this, label, initial, onPick = onPick)

    companion object {
        /** 隱私權政策（商店頁填的也是這個網址；HEAD = repo 的預設分支） */
        const val PRIVACY_URL = "https://github.com/catpawkb/catpaw-keyboard/blob/HEAD/docs/privacy-policy.md"
        private const val REQ_STICKER = 100
        private const val REQ_FONT = 200
        private const val REQ_EXPORT = 300
        private const val REQ_IMPORT = 301
        /** 主題下載區（GitHub Pages，網站原始檔在 repo 的 store/） */
        const val STORE_URL = "https://catpawkb.github.io/catpaw-keyboard/"
        private const val REQ_MY_STICKER = 400
    }
    private val dp get() = resources.displayMetrics.density

    // ---------- 分頁 ----------

    /**
     * 設定的分類：代號、標題、說明、要不要在上面放預覽鍵盤、
     * 按返回要回到哪一頁、要不要列在首頁
     */
    private class PageInfo(
        val id: String, val title: String, val desc: String, val preview: Boolean,
        val parent: String = "home", val listed: Boolean = true,
        /** 首頁上放在哪一區 */
        val group: String = "",
    )

    /** 首頁的幾區（照這個順序） */
    private val groups = listOf("外觀", "打字", "版面", "其他")

    private val pages = listOf(
        PageInfo("look", "🎨 主題", "換主題、匯入、下載區；目前主題的按鍵高度、功能鍵貼圖", true, group = "外觀"),
        PageInfo("studio", "🖌️ 主題工作室", "點按鍵改樣子：底圖、顏色、圖案、背景（也可以加到桌面）", false, group = "外觀"),
        PageInfo("font", "🔤 字體", "跟著主題：中文、注音、英文各用不同字體，也可以上傳自己的", true, group = "外觀"),
        PageInfo("effect", "✨ 按鍵動畫", "跟著主題：彈一下、愛心、蝴蝶、魔法火花…", true, group = "外觀"),
        PageInfo("haptic", "🎵 手感", "震動、長按時間、按下時放大的字", false, group = "打字"),
        PageInfo("candidate", "📝 選字與記憶", "組字方式、簡體／繁體、英文建議字、清除學習紀錄", false, group = "打字"),
        PageInfo("quick", "⌨ 快捷符號列", "一鍵打出成對符號、移動游標", true, group = "打字"),
        PageInfo("clip", "📋 剪貼簿", "剪貼簿紀錄開關、留多久、釘選的順序、清除", false, group = "打字"),
        PageInfo("mystickers", "🖼️ 我的貼圖", "上傳自己的圖片，在表情鍵盤裡用", false, group = "打字"),
        PageInfo("layout", "📐 鍵盤大小與位置", "按鍵高度、最下面留空間、導覽列底色、平板和橫放", true, group = "版面"),
        PageInfo("tips", "💡 小提示", "打字的小技巧、桌面小工具", false, group = "其他"),
        PageInfo("privacy", "🔒 隱私權", "打的字只留在手機裡：存了什麼、怎麼刪", false, group = "其他"),
        PageInfo("licenses", "📜 開放原始碼授權", "注音詞庫、繁簡對照表、表情符號、字體的授權", false, group = "其他"),
        PageInfo("dev", "🛠 開發者區域", "閃退紀錄、版本資訊：幫忙測試、回報問題時用", false, group = "其他"),
        // 從「主題」頁跳進來，不列在首頁
        PageInfo("color", "🖌 自訂配色", "自己調鍵盤的 5 個顏色", true, parent = "look", listed = false),
        PageInfo("stickers", "🖼️ 功能鍵貼圖", "Enter、刪除、空白、?123、表情 換成圖片", true, parent = "look", listed = false),
        // 從「開發者區域」點進來，不列在首頁
        PageInfo("crash", "🐞 閃退紀錄", "App 閃退時的錯誤訊息：只存在手機裡，可以複製給開發者", false, parent = "dev", listed = false),
    )

    /** 從別頁的捷徑點進來的（例如主題頁的「字體」）：按返回回到那一頁，不回首頁 */
    private var backTo: Pair<String, String>? = null

    private fun parentOf(id: String) = backTo?.takeIf { it.first == id }?.second ?: pages.firstOrNull { it.id == id }?.parent ?: "home"
    private var scroll: ScrollView? = null

    /** 每一頁滑到哪裡（按返回回到上一層、同一頁重新整理時，接著停在原本的位置） */
    private val scrollMemory = HashMap<String, Int>()

    internal var page = "home"
        private set

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.autoSpaceButtons(this)
        prefs = Prefs(this)
        prefs.migrate()
        haptics = Haptics(this)
        prefs.sp.registerOnSharedPreferenceChangeListener(previewListener)
        savedInstanceState?.getString("page")?.let { scrollMemory[it] = savedInstanceState.getInt("scrollY") }
        showPage(savedInstanceState?.getString("page") ?: intent?.getStringExtra("page") ?: "home", restoreScroll = savedInstanceState != null)
        // 從下載通知、檔案管理員點主題檔打開（轉螢幕重建時不要再匯入一次）
        if (savedInstanceState == null) openThemeFile(intent)
        addStudioShortcut()
    }

    /** 長按桌面上的貓爪鍵盤圖示：多一個「主題工作室」可以直接打開 */
    private fun addStudioShortcut() {
        try {
            val sm = getSystemService(android.content.pm.ShortcutManager::class.java) ?: return
            val s = android.content.pm.ShortcutInfo.Builder(this, "studio")
                .setShortLabel(getString(R.string.studio_short))
                .setLongLabel(getString(R.string.studio_name))
                .setIcon(android.graphics.drawable.Icon.createWithResource(this, R.mipmap.ic_studio))
                .setIntent(Intent(this, StudioActivity::class.java).setAction(Intent.ACTION_VIEW))
                .build()
            sm.dynamicShortcuts = listOf(s)
        } catch (_: Exception) {
        }
    }

    /** 別的 App 叫我們打開一個主題檔：到主題頁、照平常匯入的流程問一次 */
    private fun openThemeFile(i: Intent?) {
        if (i?.action != Intent.ACTION_VIEW) return
        val uri = i.data ?: return
        showPage("look")
        handleImport(uri)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("page", page) // 換字體會重新整理畫面，要記得停在哪一頁
        scroll?.let { outState.putInt("scrollY", it.scrollY) }
    }

    /**
     * 返回鍵：在子頁面按返回，回上一層；在首頁按返回才離開。
     *
     * Android 13 以後用 OnBackInvokedCallback（Android 16 起 targetSdk 36 的 App
     * 不會再收到 onBackPressed）。只在子頁面註冊，首頁不註冊，
     * 系統才會播「縮回桌面」的預測返回動畫。Android 12 還是走 onBackPressed。
     */
    private val backCallback: Any? =
        if (android.os.Build.VERSION.SDK_INT >= 33) android.window.OnBackInvokedCallback { showPage(parentOf(page)) } else null
    internal var backRegistered = false
        private set

    private fun updateBackCallback() {
        if (android.os.Build.VERSION.SDK_INT < 33) return
        val cb = backCallback as android.window.OnBackInvokedCallback
        val want = page != "home"
        if (want == backRegistered) return
        if (want) onBackInvokedDispatcher.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, cb)
        else onBackInvokedDispatcher.unregisterOnBackInvokedCallback(cb)
        backRegistered = want
    }

    /** 測試用：模擬按一下返回 */
    internal fun pressBack() {
        if (backRegistered) (backCallback as android.window.OnBackInvokedCallback).onBackInvoked() else finish()
    }

    @Deprecated("Android 12 的返回鍵處理；13 以後走 backCallback")
    override fun onBackPressed() {
        if (page != "home") showPage(parentOf(page))
        else @Suppress("DEPRECATION") super.onBackPressed()
    }

    override fun onOptionsItemSelected(item: android.view.MenuItem): Boolean {
        if (item.itemId == android.R.id.home) { showPage(parentOf(page)); return true }
        return super.onOptionsItemSelected(item)
    }

    /**
     * 換頁：有需要的頁面，預覽鍵盤固定在最上面，下面的設定可以捲動。
     * 回到上一層、或同一頁重新整理（例如刪了一個主題）時，停在原本滑到的地方；點進新的一頁從最上面開始。
     */
    private fun showPage(id: String, restoreScroll: Boolean = false) {
        val old = if (::root.isInitialized) page else null
        old?.let { o -> scroll?.let { scrollMemory[o] = it.scrollY } }
        val goingBack = restoreScroll || id == old || (old != null && id == parentOf(old))
        if (!goingBack) scrollMemory.remove(id)
        // 捷徑的返回只用一次：離開那一頁（回去或去別頁）就恢復平常的上一層
        if (backTo != null && id != backTo!!.first) backTo = null
        page = id
        val info = pages.firstOrNull { it.id == id }
        val outer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        preview = null
        status = null
        enableButton = null
        switchButton = null
        if (info?.preview == true) {
            val v = CatKeyboardView(this, prefs, haptics)
            // 預覽裡放幾個選字，才看得到「選字字體」
            v.reading = "ㄇㄠ ㄓㄠˇ"
            v.candidates = listOf("貓爪", "毛", "貓", "帽子", "冒")
            v.quickItems = if (prefs.quickBar) prefs.quickList() else emptyList()
            outer.addView(v, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            preview = v
        }
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = (20 * dp).toInt()
            setPadding(p, ((if (info?.preview == true) 8 else 20) * dp).toInt(), p, p * 3)
        }
        val sv = ScrollView(this).apply { addView(root) }
        scroll = sv
        outer.addView(sv, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        Ui.fitSystemBars(outer)
        setContentView(outer)
        Ui.matchSystemBarIcons(this)
        updateBackCallback()
        actionBar?.title = info?.title?.substringAfter(' ') ?: getString(R.string.app_name)
        actionBar?.setDisplayHomeAsUpEnabled(info != null)
        when (id) {
            "haptic" -> pageHaptic()
            "look" -> pageTheme()
            "font" -> pageFont()
            "effect" -> pageEffect()
            "color" -> pageColor()
            "quick" -> pageQuick()
            "candidate" -> pageCandidate()
            "clip" -> pageClip()
            "mystickers" -> pageMyStickers()
            "tips" -> pageTips()
            "licenses" -> pageLicenses()
            "privacy" -> pagePrivacy()
            "dev" -> pageDev()
            "crash" -> pageCrash()
            "layout" -> pageLayout()
            "stickers" -> pageStickers()
            else -> pageHome()
        }
        updateStatus()
        scrollMemory[id]?.takeIf { goingBack && it > 0 }?.let { y -> sv.post { sv.scrollTo(0, y) } }
    }

    private fun pageHome() {
        title("🐾 貓爪鍵盤")

        // 上次閃退了：提醒一下（看過紀錄就不再顯示）
        if (CrashLog.hasUnseen(this)) {
            note("⚠️ 貓爪鍵盤上次閃退了，抱歉！如果你在幫忙測試，可以把閃退紀錄複製給開發者，幫忙找出問題。")
            button("🐞 看閃退紀錄") { showPage("crash") }
        }

        // 開始使用：已經在用就只留一行；還沒啟用、還沒切換過去才顯示 ① ②
        section("開始使用")
        status = note("")
        enableButton = Button(this).apply {
            text = "① 到系統設定啟用「${getString(R.string.ime_name)}」"
            isAllCaps = false
            setOnClickListener { startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)) }
        }.also { root.addView(it) }
        switchButton = Button(this).apply {
            text = "② 切換成貓爪鍵盤"
            isAllCaps = false
            setOnClickListener { getSystemService(InputMethodManager::class.java).showInputMethodPicker() }
        }.also { root.addView(it) }

        section("試打區")
        root.addView(EditText(this).apply {
            hint = "在這裡打字試手感…"
            minLines = 2
            gravity = Gravity.TOP
        })

        for (g in groups) {
            section(g)
            for (p in pages.filter { it.listed && it.group == g }) menuItem(p)
        }

        // 版本號：回報問題、確認有沒有更新到最新版時看這裡
        root.addView(TextView(this).apply {
            text = versionText()
            textSize = 13f
            alpha = 0.55f
            gravity = Gravity.CENTER
            setTextIsSelectable(true)
            setPadding(0, (24 * dp).toInt(), 0, 0)
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
    }

    /** 「貓爪鍵盤 測試版　版本 0.51.0（建置 111）」 */
    internal fun versionText(): String {
        val info = packageManager.getPackageInfo(packageName, 0)
        return "${getString(R.string.app_name)}　版本 ${info.versionName}（建置 ${info.longVersionCode}）"
    }

    private fun openStudio() =
        startActivity(Intent(this, StudioActivity::class.java).putExtra(StudioActivity.EXTRA_FROM_SETTINGS, true))

    /** 首頁的分類按鈕：標題＋一行說明，點下去進到那一頁 */
    private fun menuItem(p: PageInfo) {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            val pad = (14 * dp).toInt()
            setPadding(pad, pad, pad, pad)
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = 14 * dp
                setColor(0x0F000000)
            }
            isClickable = true
            setOnClickListener { if (p.id == "studio") openStudio() else showPage(p.id) }
        }
        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(TextView(this).apply {
            text = p.title
            textSize = 17f
            setTypeface(typeface, Typeface.BOLD)
        })
        texts.addView(TextView(this).apply {
            text = p.desc
            textSize = 13f
            alpha = 0.7f
        })
        box.addView(texts, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        box.addView(TextView(this).apply { text = "›"; textSize = 24f; alpha = 0.5f })
        root.addView(box, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = (8 * dp).toInt()
        })
    }

    private fun pageHaptic() {
        val modes = listOf(
            "click" to "清脆",
            "tick" to "輕點（更短更輕）",
            "custom" to "自訂長度（推薦：強度 70、12 毫秒）",
            "system" to "跟隨系統設定",
            "off" to "關閉震動",
        )
        radios(modes, prefs.hapticMode) {
            prefs.hapticMode = it
            customMsRow.visibility = if (it == "custom") View.VISIBLE else View.GONE
            haptics.perform(root, prefs)
        }
        slider("強度", 1, 100, prefs.strength, "") { prefs.strength = it }
        customMsRow = slider("長度", 1, 60, prefs.vibrateMs, " 毫秒") { prefs.vibrateMs = it }
        customMsRow.visibility = if (prefs.hapticMode == "custom") View.VISIBLE else View.GONE
        button("試震一下") { haptics.perform(it, prefs) }

        section("按鍵")
        slider("長按時間", 200, 700, prefs.longPressMs, " 毫秒") { prefs.longPressMs = it }
        root.addView(Switch(this).apply {
            text = "按下時顯示放大的字"
            isChecked = prefs.preview
            setOnCheckedChangeListener { _, b -> prefs.preview = b }
            setPadding(0, (8 * dp).toInt(), 0, (8 * dp).toInt())
        })
    }

    /** 鍵盤大小與位置：按鍵高度（跟著主題）、最下面留空間、導覽列底色、平板和橫放 */
    private fun pageLayout() {
        subTitle("按鍵高度")
        themeBanner("按鍵高度")
        slider("按鍵高度", 36, 64, prefs.keyHeightDp, " dp（一般手機鍵盤約 45）") { prefs.keyHeightDp = it }

        subTitle("最下面")
        slider("鍵盤最下面多留空間", 0, 40, prefs.bottomPadDp, " dp") { prefs.bottomPadDp = it }
        note("把手勢提示條關掉之後，如果左下的「切換輸入法」、右下的「收起鍵盤」按鈕蓋到按鍵，把這個調高一點（大約 20～30）。一般不用動。")
        root.addView(Switch(this).apply {
            text = "最下面的導覽列也塗上鍵盤底色"
            isChecked = prefs.navBarKeyboardBg
            setOnCheckedChangeListener { _, b -> prefs.navBarKeyboardBg = b }
            setPadding(0, (8 * dp).toInt(), 0, (8 * dp).toInt())
        })
        note("關掉（預設）＝導覽列用系統原本的顏色，跟其他鍵盤一樣。")

        subTitle("平板、手機橫放")
        note("螢幕很寬時，鍵盤跟手機直放一樣大、放在中間，兩邊露出鍵盤背景，主題的圖不會被拉扁。想在平板上大一點，把上面的「按鍵高度」調高，整個鍵盤會等比例放大。")
    }

    /**
     * 跟著主題存的設定（字體、按鍵動畫、按鍵高度、功能鍵貼圖）：頁面上寫清楚是存在哪個主題，
     * 免得換了主題以為設定不見了
     */
    private fun themeBanner(what: String) {
        val name = ThemeStore.nameOf(this, ThemeStore.activeId(prefs))
        root.addView(TextView(this).apply {
            text = "🎨 ${what}存在目前的主題「$name」裡，換主題會用那個主題自己的。"
            textSize = 13f
            val pad = (10 * dp).toInt()
            setPadding(pad, (8 * dp).toInt(), pad, (8 * dp).toInt())
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = 10 * dp
                setColor(0x14E8628E)
            }
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = (8 * dp).toInt()
        })
    }

    // ---------- 主題匯入／匯出 ----------

    /** 匯出時先把內容準備好，等使用者選好存檔位置再寫進去 */
    private var pendingExport: String? = null

    private fun mb(bytes: Long) = String.format("%.1f MB", bytes / 1024.0 / 1024.0)

    /** 選一個主題檔來匯入 */
    private fun pickImportFile() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*" // 從 LINE 存下來的 .json 常常不會被標成 application/json
        }
        @Suppress("DEPRECATION")
        startActivityForResult(i, REQ_IMPORT)
    }

    /** 主題檔變成一個新的「我的主題」（不動到任何現有的主題），回傳 id 和警告 */
    internal fun importAsTheme(o: org.json.JSONObject, name: String): Pair<String, List<String>> {
        ThemeStore.syncActive(this, prefs)
        val (snap, warnings) = ThemeStore.withTemp(this, ThemeStore.factory(o.optString("theme"))) { tmp ->
            val w = ThemeIO.apply(this, tmp, o)
            ThemeStore.snapshot(tmp) to w
        }
        return ThemeStore.create(this, prefs, name, snap, originKind = "import") to warnings
    }

    private fun showExportDialog(themeId: String = ThemeStore.activeId(prefs)) {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = (20 * dp).toInt()
            setPadding(p, (8 * dp).toInt(), p, 0)
        }
        val name = EditText(this).apply {
            hint = "主題名稱，例如：奶油黃貓爪"
            isSingleLine = true
            setText(ThemeStore.nameOf(this@SettingsActivity, themeId))
        }
        box.addView(name)
        box.addView(TextView(this).apply {
            text = "一定會包含主題和配色，另外要放："
            setPadding(0, (10 * dp).toInt(), 0, 0)
        })
        val checks = ThemeIO.Part.values().associateWith { part ->
            android.widget.CheckBox(this).apply { text = part.title; isChecked = true }.also { box.addView(it) }
        }
        android.app.AlertDialog.Builder(this)
            .setTitle("匯出主題")
            .setView(box)
            .setPositiveButton("下一步：選存檔位置") { _, _ ->
                val parts = checks.filterValues { it.isChecked }.keys
                val n = name.text.toString().trim().ifEmpty { "我的貓爪鍵盤" }
                ThemeStore.syncActive(this, prefs)
                pendingExport = if (themeId == ThemeStore.activeId(prefs)) ThemeIO.export(this, prefs, n, parts)
                else ThemeStore.withTemp(this, ThemeStore.load(this, prefs, themeId)) { ThemeIO.export(this, it, n, parts) }
                val i = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "application/json"
                    putExtra(Intent.EXTRA_TITLE, "貓爪鍵盤主題_" + n.replace(Regex("[\\\\/:*?\"<>|]"), "_") + ".json")
                }
                @Suppress("DEPRECATION")
                startActivityForResult(i, REQ_EXPORT)
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun handleImport(uri: android.net.Uri) {
        fun fail(msg: String) = android.widget.Toast.makeText(this, msg, android.widget.Toast.LENGTH_LONG).show()
        val size = try {
            contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else -1L
            } ?: -1L
        } catch (_: Exception) { -1L }
        if (size > ThemeIO.MAX_BYTES) {
            return fail("主題檔太大（${mb(size)}），最多 ${mb(ThemeIO.MAX_BYTES.toLong())}。匯出時可以少勾一些圖片再試試")
        }
        val text = try {
            contentResolver.openInputStream(uri)?.use { input ->
                val bytes = input.readBytes()
                if (bytes.size > ThemeIO.MAX_BYTES) "" else String(bytes, Charsets.UTF_8)
            }
        } catch (_: OutOfMemoryError) {
            return fail("主題檔太大，手機記憶體不夠讀進來。匯出時可以少勾一些圖片再試試")
        } catch (e: Exception) {
            return fail("讀不到這個檔案：${e.message ?: e.javaClass.simpleName}")
        }
        if (text == null) return fail("讀不到這個檔案")
        if (text.isEmpty()) return fail("主題檔太大，最多 ${mb(ThemeIO.MAX_BYTES.toLong())}。匯出時可以少勾一些圖片再試試")
        val o = ThemeIO.parse(text)
        if (o == null) {
            fail("這不是貓爪鍵盤的主題檔")
            return
        }
        val (name, parts) = ThemeIO.describe(o)
        android.app.AlertDialog.Builder(this)
            .setTitle("匯入「$name」？")
            .setMessage("包含：" + parts.joinToString("、") + "\n\n會加進主題清單，原本的主題都不會動。")
            .setPositiveButton("加入") { _, _ ->
                val (id, warnings) = importAsTheme(o, name)
                showPage("look")
                val added = ThemeStore.nameOf(this, id)
                val msg = "已加入「$added」🎉" + if (warnings.isEmpty()) "" else "\n\n" + warnings.joinToString("\n")
                android.app.AlertDialog.Builder(this)
                    .setMessage("$msg\n\n要現在套用到鍵盤嗎？")
                    .setPositiveButton("套用") { _, _ ->
                        ThemeStore.applyTheme(this, prefs, id)
                        showPage("look")
                    }
                    .setNegativeButton("先不要", null)
                    .show()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun pageTheme() {
        val active = ThemeStore.activeId(prefs)
        // 1. 目前主題：最常用的（在工作室編輯、按鍵高度）放最上面，包成一張卡片
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (14 * dp).toInt()
            setPadding(pad, (4 * dp).toInt(), pad, pad)
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = 14 * dp
                setColor(0x14E8628E)
            }
        }
        root.addView(card, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = (8 * dp).toInt()
        })
        val outerRoot = root
        root = card // 下面這幾個加到卡片裡
        section("目前主題：" + ThemeStore.nameOf(this, active))
        note("這個主題記得自己的配色、按鍵高度、字體、按鍵動畫、功能鍵貼圖，還有在工作室做的設計。")
        button("🖌️ 在主題工作室編輯 ›") { openStudio() }
        if (prefs.theme == "custom") button("🖌 調整自訂配色 ›") { showPage("color") }
        slider("按鍵高度", 36, 64, prefs.keyHeightDp, " dp（一般手機鍵盤約 45）") { prefs.keyHeightDp = it }
        val links = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, (6 * dp).toInt(), 0, 0) }
        for ((label, id) in listOf("🔤 字體" to "font", "✨ 按鍵動畫" to "effect", "🖼️ 功能鍵貼圖" to "stickers")) {
            links.addView(Button(this).apply {
                text = label
                isAllCaps = false
                textSize = 13f
                minWidth = 0
                minimumWidth = 0
                setPadding((6 * dp).toInt(), 0, (6 * dp).toInt(), 0)
                // 從這裡點進去的，按返回回到主題頁
                setOnClickListener { backTo = id to "look"; showPage(id) }
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
        root.addView(links)
        root = outerRoot

        // 2. 換主題、加主題
        section("換主題")
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun topBtn(label: String, onClick: () -> Unit) = top.addView(Button(this).apply {
            text = label
            isAllCaps = false
            setOnClickListener { onClick() }
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        topBtn("📥 匯入主題檔") { pickImportFile() }
        topBtn("＋ 新增主題") {
            askName("新增主題", ThemeStore.nameOf(this, active) + " 的副本") { name ->
                ThemeStore.syncActive(this, prefs)
                val id = ThemeStore.create(this, prefs, name, ThemeStore.load(this, prefs, active))
                ThemeStore.applyTheme(this, prefs, id)
                showPage("look")
            }
        }
        root.addView(top)
        root.addView(Button(this).apply {
            text = "🛍️ 主題下載區（用瀏覽器打開）"
            isAllCaps = false
            setOnClickListener { openStore() }
        })
        note("點一下套用。每個主題各自記得自己的樣子，換來換去不會互相影響。按「⋯」可以編輯、複製、匯出、改名、刪除。")
        val all = ThemeStore.list(this, prefs)
        val radios = ArrayList<RadioButton>()
        fun row(t: ThemeStore.Info) {
            val line = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val rb = RadioButton(this).apply {
                text = t.name + if (t.modified) "（改過）" else ""
                tag = t.id
                isChecked = t.id == active
                setOnClickListener {
                    if (t.id != ThemeStore.activeId(prefs)) {
                        ThemeStore.applyTheme(this@SettingsActivity, prefs, t.id)
                        showPage("look")
                    }
                }
            }
            radios.add(rb)
            line.addView(rb, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            line.addView(Button(this).apply {
                text = "⋯"
                isAllCaps = false
                minWidth = 0
                minimumWidth = 0
                setOnClickListener { themeMenu(t) }
            }, LinearLayout.LayoutParams((52 * dp).toInt(), LinearLayout.LayoutParams.WRAP_CONTENT))
            root.addView(line)
        }
        // 不分內建、自己做的：一份清單（自己做的、匯入的放前面）
        (all.filter { !it.builtIn } + all.filter { it.builtIn }).forEach { row(it) }
        val hidden = ThemeStore.BUILT_IN.map { it.first }.filter { it in ThemeStore.hiddenBuiltIns(prefs) }
        if (hidden.isNotEmpty()) root.addView(Button(this).apply {
            text = "↩️ 加回刪掉的內建主題（${hidden.size} 個）"
            isAllCaps = false
            setOnClickListener { restoreBuiltInDialog(hidden) }
        })

        // 3. 進階：主題圖片的存法（所有主題共用，不跟著主題換）
        section("進階")
        subTitle("圖片存法")
        radios(
            listOf(
                "png" to "原圖畫質（PNG，檔案比較大）",
                "webp" to "省空間（WebP，檔案小很多）",
            ),
            if (prefs.imageCompact) "webp" else "png",
        ) { prefs.imageCompact = it == "webp" }
        note("影響之後在主題工作室上傳的圖（背景、按鍵底圖、圖案、動畫圖），還有匯出的主題檔；已經存的圖不會動。\n" +
            "省空間：大張的圖用品質 95 的 WebP，放大看也幾乎看不出差別，照片類大約小 5～6 倍；小圖案用無損 WebP，畫質完全不變。\n" +
            "我的貼圖、功能鍵貼圖一律用 PNG。")
    }

    /**
     * 主題下載區：一個網頁（GitHub Pages），用瀏覽器打開。
     * 鍵盤本身不連網；下載好的主題檔點一下就會回到這裡匯入（manifest 的 VIEW application/json）。
     */
    private fun openStore() {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(STORE_URL)))
        } catch (_: android.content.ActivityNotFoundException) {
            android.widget.Toast.makeText(this, "找不到瀏覽器，請手動打開 $STORE_URL", android.widget.Toast.LENGTH_LONG).show()
        }
    }

    /** 刪掉的內建主題：勾想要的加回來（原本的樣子） */
    private fun restoreBuiltInDialog(hidden: List<String>) {
        val names = hidden.map { ThemeStore.builtInTitle(it) }.toTypedArray()
        val checked = BooleanArray(hidden.size)
        android.app.AlertDialog.Builder(this)
            .setTitle("加回內建主題")
            .setMultiChoiceItems(names, checked) { _, i, on -> checked[i] = on }
            .setPositiveButton("加回來") { _, _ ->
                hidden.filterIndexed { i, _ -> checked[i] }.forEach { ThemeStore.restoreBuiltIn(this, prefs, it) }
                showPage("look")
            }
            .setNegativeButton("取消", null)
            .show()
    }

    /** 主題的「⋯」選單 */
    private fun themeMenu(t: ThemeStore.Info) {
        val items = ArrayList<Pair<String, () -> Unit>>()
        items.add("✏️ 在主題工作室編輯" to {
            ThemeStore.syncActive(this, prefs)
            startActivity(
                Intent(this, StudioActivity::class.java)
                    .putExtra(StudioActivity.EXTRA_THEME, t.id)
                    .putExtra(StudioActivity.EXTRA_FROM_SETTINGS, true),
            )
        })
        items.add("📄 複製一份" to {
            askName("複製主題", t.name + " 的副本") { name ->
                ThemeStore.syncActive(this, prefs)
                ThemeStore.create(this, prefs, name, ThemeStore.load(this, prefs, t.id))
                showPage("look")
            }
        })
        items.add("📤 匯出成主題檔" to { showExportDialog(t.id) })
        items.add("✍️ 重新命名" to {
            askName("重新命名", t.name) { name ->
                ThemeStore.rename(this, prefs, t.id, name)
                showPage("look")
            }
        })
        if (t.builtIn && t.modified) items.add("↩️ 恢復成原本的樣子" to {
            android.app.AlertDialog.Builder(this)
                .setTitle("「${t.name}」恢復成原本的樣子？")
                .setMessage("這個主題改過的地方（按鍵圖片、圖案、配色、字體…）會全部清掉。")
                .setPositiveButton("恢復") { _, _ ->
                    ThemeStore.resetBuiltIn(this, prefs, t.id)
                    showPage("look")
                }
                .setNegativeButton("取消", null)
                .show()
        })
        if (!t.builtIn) {
            val origin = ThemeStore.origin(this, t.id)
            if (origin != null && ThemeStore.differsFromOrigin(ThemeStore.load(this, prefs, t.id), origin)) {
                val kind = if (ThemeStore.originKind(this, t.id) == "import") "匯入時" else "建立時"
                items.add("↩️ 恢復成${kind}的樣子" to {
                    android.app.AlertDialog.Builder(this)
                        .setTitle("「${t.name}」恢復成${kind}的樣子？")
                        .setMessage("之後改過的地方（按鍵、圖案、背景、配色、字體…）都會變回${kind}的樣子。")
                        .setPositiveButton("恢復") { _, _ ->
                            ThemeStore.resetToOrigin(this, prefs, t.id)
                            showPage("look")
                        }
                        .setNegativeButton("取消", null)
                        .show()
                })
            }
        }
        items.add("🗑 刪除" to {
            if (!ThemeStore.canDelete(this, prefs)) {
                android.app.AlertDialog.Builder(this)
                    .setTitle("至少要留一個主題")
                    .setMessage("鍵盤需要一個主題才能顯示。想換掉它的話，先新增或匯入另一個主題，再刪這個。")
                    .setPositiveButton("知道了", null)
                    .show()
            } else android.app.AlertDialog.Builder(this)
                .setTitle("刪除「${t.name}」？")
                .setMessage(
                    (if (t.id == ThemeStore.activeId(prefs)) "這是正在用的主題，刪掉後鍵盤會換成清單上的第一個主題。\n\n" else "") +
                        if (t.builtIn) "這是內建主題：之後可以在主題清單最下面「加回刪掉的內建主題」找回來，不過會是原本的樣子，改過的地方不會留著。想留著的話，可以先匯出成主題檔。"
                        else "刪掉就救不回來了。想留著的話，可以先匯出成主題檔。",
                )
                .setPositiveButton("刪除") { _, _ ->
                    ThemeStore.delete(this, prefs, t.id)
                    showPage("look")
                }
                .setNegativeButton("取消", null)
                .show()
        })
        android.app.AlertDialog.Builder(this)
            .setTitle(t.name)
            .setItems(items.map { it.first }.toTypedArray()) { _, i -> items[i].second() }
            .show()
    }

    /** 輸入名字的小視窗 */
    private fun askName(title: String, initial: String, onOk: (String) -> Unit) {
        val box = LinearLayout(this).apply {
            val p = (20 * dp).toInt()
            setPadding(p, (8 * dp).toInt(), p, 0)
        }
        val input = EditText(this).apply {
            setText(initial)
            isSingleLine = true
            selectAll()
        }
        box.addView(input, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        android.app.AlertDialog.Builder(this)
            .setTitle(title)
            .setView(box)
            .setPositiveButton("好") { _, _ -> onOk(input.text.toString().trim().ifEmpty { initial }) }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun pageFont() {
        themeBanner("字體選擇")
        note("照文字種類分三組，可以各用不同字體。例如注音鍵上的「ㄅ」用注音字體、下面的小「1」用英文字體。")
        subTitle("中文字體（選字列、中文字、全形標點「」，。）")
        radios(Fonts.options(this), prefs.zhFont) { prefs.zhFont = it }
        subTitle("注音字體（注音鍵、注音小框框、聲調）")
        radios(Fonts.options(this), prefs.zhuyinFont) { prefs.zhuyinFont = it }
        subTitle("英文和符號字體（英文、數字、半形符號）")
        radios(Fonts.options(this), prefs.enFont) { prefs.enFont = it }

        subTitle("我的字體")
        note("可以上傳自己的 .ttf / .otf 字體檔，上傳後會出現在上面三個清單裡。請使用你有權利使用的字體（例如免費授權或自己買的）。")
        button("上傳字體檔") {
            val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*" // 很多檔案管理 App 不會把字體檔標成 font/ttf，所以全部列出來
            }
            @Suppress("DEPRECATION")
            startActivityForResult(i, REQ_FONT)
        }
        for (f in Fonts.userFonts(this)) {
            val id = "user:" + f.name
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            row.addView(TextView(this).apply {
                text = Fonts.displayName(f) + "（" + (f.length() / 1024 / 1024.0).let { String.format("%.1f", it) } + " MB）"
                textSize = 15f
                typeface = Fonts.get(this@SettingsActivity, id)
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(Button(this).apply {
                text = "刪除"
                isAllCaps = false
                setOnClickListener {
                    Fonts.delete(this@SettingsActivity, id)
                    if (prefs.zhFont == id) prefs.zhFont = "system"
                    if (prefs.zhuyinFont == id) prefs.zhuyinFont = "system"
                    if (prefs.enFont == id) prefs.enFont = "system"
                    recreate()
                }
            })
            root.addView(row)
        }
        note("字體授權：jf open 粉圓（justfont）、芫荽 Iansui、霞鶩文楷 TC（LXGW），都是 SIL Open Font License 1.1。芫荽和霞鶩文楷只保留常用字，比較少見的字會用系統字體顯示。")
    }

    private fun pageEffect() {
        themeBanner("按鍵動畫")
        note("選好之後，在上面的預覽鍵盤按按看。")
        radios(PressEffects.ALL, prefs.pressEffect) { prefs.pressEffect = it }
        note("想自己決定動畫怎麼動、飛出什麼、什麼顏色，或只讓某幾顆鍵用特別的動畫，到主題工作室調：")
        button("🎨 打開主題工作室") { startActivity(Intent(this, StudioActivity::class.java).putExtra(StudioActivity.EXTRA_FROM_SETTINGS, true)) }
    }

    private fun pageStickers() {
        themeBanner("功能鍵貼圖")
        note("從相簿選圖片貼在功能鍵上（去背的 PNG 效果最好），圖片會縮放到按鍵裡面。圖片會縮小後存在 App 裡，相簿的原圖刪掉也沒關係。")
        for (slot in StickerSlot.values()) stickerRow(slot)
        note("想要更多變化（圖片超出按鍵、會動的 GIF、Shift 大小寫不同），用主題工作室在那顆鍵上加圖案：")
        button("🖌️ 打開主題工作室") { openStudio() }
    }

    private fun pageColor() {
        val slots = listOf(
            ColorSlot("背景", { prefs.customBg }) { prefs.customBg = it },
            ColorSlot("按鍵", { prefs.customKey }) { prefs.customKey = it },
            ColorSlot("文字", { prefs.customText }) { prefs.customText = it },
            ColorSlot("小字（數字、英文）", { prefs.customSub }) { prefs.customSub = it },
            ColorSlot("強調色（Enter、選取）", { prefs.customAccent }) { prefs.customAccent = it },
        )
        var selected = slots[0]

        fun refreshChips() {
            for (sl in slots) {
                (sl.chip.background as android.graphics.drawable.GradientDrawable).setColor(sl.get())
                sl.row.background = android.graphics.drawable.GradientDrawable().apply {
                    cornerRadius = 12 * dp
                    setColor(if (sl === selected) 0x22F48FB1 else 0x00000000)
                    if (sl === selected) setStroke((1.5f * dp).toInt(), 0x99F48FB1.toInt())
                }
            }
        }

        fun applyTo(sl: ColorSlot, c: Int) {
            sl.set(c)
            switchToCustom()
            refreshChips()
        }

        // 快速套用整組
        subTitle("快速套用整組配色")
        var line: LinearLayout? = null
        colorPresets.forEachIndexed { i, p ->
            if (i % 4 == 0) {
                line = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                root.addView(line)
            }
            line!!.addView(TextView(this).apply {
                text = p.name
                textSize = 14f
                gravity = Gravity.CENTER
                setTextColor(android.graphics.Color.parseColor(p.text))
                val pad = (8 * dp).toInt()
                setPadding(pad / 2, pad, pad / 2, pad)
                background = android.graphics.drawable.GradientDrawable().apply {
                    cornerRadius = 12 * dp
                    setColor(android.graphics.Color.parseColor(p.bg))
                    setStroke((2 * dp).toInt(), android.graphics.Color.parseColor(p.accent))
                }
                setOnClickListener {
                    prefs.customBg = android.graphics.Color.parseColor(p.bg)
                    prefs.customKey = android.graphics.Color.parseColor(p.key)
                    prefs.customText = android.graphics.Color.parseColor(p.text)
                    prefs.customSub = android.graphics.Color.parseColor(p.sub)
                    prefs.customAccent = android.graphics.Color.parseColor(p.accent)
                    switchToCustom()
                    refreshChips()
                }
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                setMargins((3 * dp).toInt(), (3 * dp).toInt(), (3 * dp).toInt(), (3 * dp).toInt())
            })
        }

        // 個別顏色
        subTitle("調整個別顏色")
        note("先點要改的部分，再點下面的色票；或按「選色」自由選。")
        for (sl in slots) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                val pad = (6 * dp).toInt()
                setPadding(pad, pad / 2, pad, pad / 2)
                isClickable = true
                setOnClickListener { selected = sl; refreshChips() }
            }
            val chip = swatch(sl.get(), 26)
            chip.setOnClickListener { selected = sl; refreshChips(); showColorPicker(sl.label, sl.get()) { applyTo(sl, it) } }
            row.addView(chip)
            row.addView(TextView(this).apply {
                text = sl.label
                textSize = 15f
                setPadding((6 * dp).toInt(), 0, 0, 0)
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(Button(this).apply {
                text = "選色"
                isAllCaps = false
                setOnClickListener { selected = sl; refreshChips(); showColorPicker(sl.label, sl.get()) { applyTo(sl, it) } }
            })
            sl.row = row
            sl.chip = chip
            root.addView(row)
        }

        // 色票表：一直行一個色系，由上到下淺到深
        subTitle("色票")
        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for ((name, _) in paletteFamilies) {
            header.addView(TextView(this).apply {
                text = name
                textSize = 13f
                gravity = Gravity.CENTER
                alpha = 0.7f
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
        root.addView(header)
        for (shade in 0 until 4) {
            val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for ((_, colors) in paletteFamilies) {
                val c = android.graphics.Color.parseColor(colors[shade])
                val cell = LinearLayout(this).apply { gravity = Gravity.CENTER }
                cell.addView(swatch(c, 34).apply { setOnClickListener { applyTo(selected, c) } })
                r.addView(cell, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            }
            root.addView(r)
        }
        refreshChips()
    }

    private fun pageCandidate() {
        root.addView(Switch(this).apply {
            text = "注音直接顯示在輸入框裡（關掉＝顯示在鍵盤上方的注音小框框，選了字才送出）"
            isChecked = prefs.inlineComposing
            setOnCheckedChangeListener { _, b -> prefs.inlineComposing = b }
            setPadding(0, (8 * dp).toInt(), 0, (8 * dp).toInt())
        })
        root.addView(Switch(this).apply {
            text = "選字面板左下角放「簡」切換鍵"
            isChecked = prefs.showScToggle
            setOnCheckedChangeListener { _, b ->
                prefs.showScToggle = b
                if (!b) prefs.simplified = false // 拿掉切換鍵就回到繁體，不會卡在簡體
            }
            setPadding(0, (8 * dp).toInt(), 0, (8 * dp).toInt())
        })
        note("打字時把選字面板展開（選字列右邊的箭頭），左下角的「簡」按一下就切換簡體／繁體，面板上的字會馬上換。選字一樣用繁體詞庫，只有顯示和打出去的字變簡體（對照表來自 OpenCC）。關掉這個開關會拿掉切換鍵，並回到繁體。")
        subTitle("英文")
        root.addView(Switch(this).apply {
            text = "英文打字時顯示建議字"
            isChecked = prefs.enSuggest
            setOnCheckedChangeListener { _, b -> prefs.enSuggest = b }
            setPadding(0, (8 * dp).toInt(), 0, (8 * dp).toInt())
        })
        note("打到一半會猜你要打的字（hel → hello），小錯字也會猜（teh → the、dont → don't），點一下換上去、後面自動加空白。只建議，不會自己改掉你打的字。常打的字會排前面，字典裡沒有的字（名字、自創字）打過兩次也會出現。密碼欄不會出現建議。")
        subTitle("學習紀錄")
        note("記憶選字：你從選字列挑的字，下次會排第一個；同一次打字裡分段挑的字（例如先選「妳」再選「好」）會記成新詞「妳好」。直接按空白／Enter 接受預設的不算。英文常打的字也會記住。都只存在這支手機裡。不小心選錯被記住的話：打字時長按選字列（或展開面板）上的那個詞，按「移除」就會忘掉，排序回到原本的樣子。")
        button("清除學習紀錄") {
            java.io.File(filesDir, "user_scores.txt").delete()
            java.io.File(filesDir, CatImeService.EN_USER_FILE).delete()
            prefs.sp.edit().putLong("clear_learning", System.currentTimeMillis()).apply()
            android.widget.Toast.makeText(this, "已清除", android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // 從鍵盤上按「上傳貼圖」：直接跳到那一頁
        intent.getStringExtra("page")?.let { showPage(it) }
        openThemeFile(intent)
    }

    /** 我的貼圖：上傳、刪除。用的時候在表情鍵盤的 🖼️ 分類 */
    private fun pageMyStickers() {
        root.addView(Switch(this).apply {
            text = "在表情鍵盤顯示「🖼️ 我的貼圖」分類"
            isChecked = prefs.myStickers
            setOnCheckedChangeListener { _, b -> prefs.myStickers = b }
            setPadding(0, (8 * dp).toInt(), 0, (8 * dp).toInt())
        })
        button("＋ 上傳圖片（可以一次選好幾張）") {
            val i = ImagePicker.intent(multiple = true)
            @Suppress("DEPRECATION")
            startActivityForResult(i, REQ_MY_STICKER)
        }
        val names = MyStickers.list(this)
        subTitle(if (names.isEmpty()) "還沒有貼圖" else "目前有 ${names.size} 張")
        // 一排 4 張：縮圖＋刪除
        var row: LinearLayout? = null
        names.forEachIndexed { i, name ->
            if (i % 4 == 0) row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }.also { root.addView(it) }
            val cell = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding((4 * dp).toInt(), (6 * dp).toInt(), (4 * dp).toInt(), (6 * dp).toInt())
            }
            cell.addView(android.widget.ImageView(this).apply {
                setImageBitmap(MyStickers.bitmap(this@SettingsActivity, name))
                scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
                background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = 12 * dp; setColor(0x14888888) }
                setPadding((6 * dp).toInt(), (6 * dp).toInt(), (6 * dp).toInt(), (6 * dp).toInt())
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, (76 * dp).toInt()))
            // 往前、往後（排列順序）
            val arrows = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            fun arrow(label: String, dir: Int, enabled: Boolean) = arrows.addView(Button(this).apply {
                text = label
                isAllCaps = false
                textSize = 13f
                minWidth = 0
                minimumWidth = 0
                // 一格只有螢幕的 1/4 寬：三星按鈕預設左右留白很多，箭頭會被擠到只剩一個點
                setPadding(0, paddingTop, 0, paddingBottom)
                isEnabled = enabled
                alpha = if (enabled) 1f else 0.35f
                contentDescription = if (dir < 0) "往前" else "往後"
                setOnClickListener {
                    if (MyStickers.move(this@SettingsActivity, name, dir)) {
                        prefs.sp.edit().putLong("my_stickers_ver", System.currentTimeMillis()).apply()
                        showPage("mystickers")
                    }
                }
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            arrow("◀", -1, i > 0)
            arrow("▶", +1, i < names.size - 1)
            cell.addView(arrows, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            cell.addView(Button(this).apply {
                text = "刪除"
                isAllCaps = false
                textSize = 13f
                setOnClickListener {
                    MyStickers.delete(this@SettingsActivity, name)
                    prefs.sp.edit().putLong("my_stickers_ver", System.currentTimeMillis()).apply()
                    showPage("mystickers")
                }
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            row!!.addView(cell, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
        // 最後一排不滿 4 張：補空位，縮圖才不會被拉大
        val rest = names.size % 4
        if (rest != 0) repeat(4 - rest) { row!!.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f)) }

        subTitle("怎麼用")
        note("・在表情鍵盤的「🖼️」分類，點一下就送出去（GIF 也可以）；長按看放大版，放開就關掉、不會送出。\n・聊天 App 不支援直接放圖的話，會先幫你複製好，長按輸入框選「貼上」就行。\n・◀ ▶ 調整順序，新上傳的排在最前面。關掉上面的開關，分類會藏起來，圖片照樣留著。")
    }

    private fun pageClip() {
        root.addView(Switch(this).apply {
            text = "記錄複製過的文字（鍵盤上方的剪貼簿按鈕）"
            isChecked = prefs.clipboardHistory
            setOnCheckedChangeListener { _, b -> prefs.clipboardHistory = b }
            setPadding(0, (8 * dp).toInt(), 0, (8 * dp).toInt())
        })
        note("只存在這支手機裡；密碼管理 App 複製的密碼不會被記錄。\n關掉的話：鍵盤上方的剪貼簿按鈕會藏起來，也不會再記新的；已經記下的（含釘選的）先留著，再打開就回來。想一起刪掉可以用最下面的「清除」。")

        // 沒釘選的留多久（釘選的一直留著）
        subTitle("沒釘選的留多久")
        radios(
            ClipHistory.KEEP_HOURS.map { it.toString() to ClipHistory.keepLabel(it) + if (it == 1) "（預設）" else "" },
            prefs.clipKeepHours.toString(),
        ) { prefs.clipKeepHours = it.toInt() }
        note("超過這個時間，沒釘選的紀錄會自動刪掉；想一直留著的就長按釘選。沒釘選的最多留 ${ClipHistory.MAX_ITEMS} 筆，更多的話先刪最舊的。")

        // 釘選的順序：鍵盤上照這個順序排在最前面
        subTitle("釘選的順序")
        val pinned = ClipHistory.open(this).all().filter { it.pinned }
        if (pinned.isEmpty()) {
            note("還沒有釘選的。在鍵盤的剪貼簿長按一筆，手指滑到「釘選」再放開。")
        } else {
            note("用 ↑ ↓ 調整順序，鍵盤的剪貼簿會照這個順序排在最前面。")
            // 每次按都重新讀檔再改：鍵盤那邊剛記下的新紀錄才不會被蓋掉
            fun change(action: String, text: String) {
                ClipHistory.open(this).action(action, text)
                prefs.sp.edit().putLong("clips_changed", System.currentTimeMillis()).apply()
                showPage("clip")
            }
            pinned.forEachIndexed { i, item ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, (2 * dp).toInt(), 0, (2 * dp).toInt())
                }
                row.addView(TextView(this).apply {
                    text = item.text.replace(Regex("\\s+"), " ").trim()
                    textSize = 15f
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                fun small(label: String, desc: String, enabled: Boolean, onClick: () -> Unit) = row.addView(Button(this).apply {
                    text = label
                    isAllCaps = false
                    textSize = 13f
                    minWidth = 0
                    minimumWidth = (44 * dp).toInt()
                    setPadding((8 * dp).toInt(), paddingTop, (8 * dp).toInt(), paddingBottom)
                    isEnabled = enabled
                    alpha = if (enabled) 1f else 0.35f
                    contentDescription = desc
                    setOnClickListener { onClick() }
                })
                small("↑", "往前", i > 0) { change("up", item.text) }
                small("↓", "往後", i < pinned.size - 1) { change("down", item.text) }
                small("解除", "解除釘選", true) { change("unpin", item.text) }
                root.addView(row)
            }
        }

        subTitle("清除")
        button("清除剪貼簿紀錄（包含釘選的）") {
            java.io.File(filesDir, "clips.json").delete()
            prefs.sp.edit().putLong("clear_clips", System.currentTimeMillis()).apply()
            android.widget.Toast.makeText(this, "已清除", android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    private fun pageTips() {
        subTitle("打字")
        note("・不打聲調也可以：ㄋㄧㄏㄠ → 你好\n・選錯被記住的字：打字時長按選字列上那個詞，按「移除」就會忘掉\n・選字列可以左右滑，按右邊的箭頭可以展開全部選項\n・分段選字：選好的字會先留在注音小框框，全部選完才送出；按刪除鍵會先把選好的字退回成注音\n・長按注音鍵會跳出選單，一開始停在注音本身；手指左右滑選大寫、小寫或數字，放開就直接打出來\n・不打聲調也可以連著打：ㄌㄧㄉㄢㄋㄧㄦ → 李丹尼爾（第一次選了「李」之後會記住）\n・長按空白鍵可以切換到其他輸入法\n・按住刪除鍵會連續刪除\n・英文模式點兩下 Shift 會鎖定大寫\n・符號鍵盤可以左右滑換頁；剪貼簿上下滑看更多紀錄")
        subTitle("主題工作室")
        note("・想從桌面直接打開：長按桌面空白處 →「小工具」→ 找「貓爪鍵盤」，把「主題工作室」拉到桌面上\n・也可以長按桌面上貓爪鍵盤的圖示，選「主題工作室」\n・手機轉橫時，鍵盤預覽在左、設定在右，編輯區比較大")
        subTitle("平板、手機橫放")
        note("・鍵盤跟手機直放一樣大、放在中間，主題的圖不會被拉扁\n・想大一點：「鍵盤大小與位置」裡把按鍵高度調高，整個鍵盤等比例放大")
    }

    // ---------- 快捷符號列（一個按鈕一行） ----------

    private fun pageQuick() {
        // 下面的編輯區：開關關著時變淡（還是可以先改好）
        val editor = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val offNote = TextView(this).apply {
            text = "快捷符號列現在關著，打開上面的開關才會顯示在鍵盤上（下面可以先改好）。"
            textSize = 13f
            setPadding(0, 0, 0, (6 * dp).toInt())
        }
        fun dim(on: Boolean) {
            editor.alpha = if (on) 1f else 0.45f
            offNote.visibility = if (on) View.GONE else View.VISIBLE
        }
        root.addView(Switch(this).apply {
            text = "在按鍵上面多一排快捷符號"
            isChecked = prefs.quickBar
            setOnCheckedChangeListener { _, b -> prefs.quickBar = b; dim(b) }
            setPadding(0, (8 * dp).toInt(), 0, (8 * dp).toInt())
        })
        root.addView(offNote)
        root.addView(editor)
        dim(prefs.quickBar)
        val outerRoot = root
        root = editor // 下面的東西都放進編輯區
        root.addView(Switch(this).apply {
            text = "放在選字列上面（選字列貼著按鍵）"
            isChecked = prefs.quickOnTop
            setOnCheckedChangeListener { _, b -> prefs.quickOnTop = b }
            setPadding(0, (4 * dp).toInt(), 0, (8 * dp).toInt())
        })
        note("每一行是一個按鈕，最多 ${Prefs.MAX_QUICK} 個：\n・兩個字（像 () 或 「」）：一次打出一組，游標停在中間；先選取文字再按會把它包起來\n・用 | 標游標位置，例如 **|**\n・⇤ 跳到最前面、⇥ 跳到最後面、◀ ▶ 游標左右移一格\n・取消勾選＝暫時不顯示，不用刪掉")

        val items = prefs.quickEntries().toMutableList()
        // 改了就存（跟其他頁一樣，不用按儲存）；還沒填字的空白按鈕先不存
        fun persist() = prefs.setQuickEntries(items.filter { it.text.isNotBlank() })
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(list)
        lateinit var addButton: Button
        lateinit var render: () -> Unit

        fun smallButton(label: String, onClick: () -> Unit) = Button(this).apply {
            text = label
            isAllCaps = false
            minWidth = 0
            minimumWidth = 0
            setPadding((10 * dp).toInt(), 0, (10 * dp).toInt(), 0)
            setOnClickListener { onClick() }
        }

        render = {
            list.removeAllViews()
            items.forEachIndexed { i, q ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                row.addView(android.widget.CheckBox(this).apply {
                    isChecked = q.on
                    setOnCheckedChangeListener { _, b -> items[i] = items[i].copy(on = b); persist() }
                })
                row.addView(EditText(this).apply {
                    setText(q.text)
                    textSize = 18f
                    isSingleLine = true
                    hint = "例如 「」"
                    addTextChangedListener(object : android.text.TextWatcher {
                        override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                        override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                        override fun afterTextChanged(s: android.text.Editable?) {
                            items[i] = items[i].copy(text = s?.toString()?.replace(" ", "") ?: "")
                            persist()
                        }
                    })
                }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                row.addView(smallButton("↑") {
                    if (i > 0) { items.add(i - 1, items.removeAt(i)); persist(); render() }
                })
                row.addView(smallButton("↓") {
                    if (i < items.size - 1) { items.add(i + 1, items.removeAt(i)); persist(); render() }
                })
                row.addView(smallButton("刪除") { items.removeAt(i); persist(); render() })
                list.addView(row)
            }
            addButton.isEnabled = items.size < Prefs.MAX_QUICK
            addButton.text = if (items.size < Prefs.MAX_QUICK) "＋ 新增按鈕" else "最多 ${Prefs.MAX_QUICK} 個"
        }

        addButton = Button(this).apply {
            isAllCaps = false
            setOnClickListener { if (items.size < Prefs.MAX_QUICK) { items.add(Prefs.QuickEntry("", true)); render() } }
        }
        root.addView(addButton)

        subTitle("快速加入游標按鈕")
        val chips = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for ((sym, desc) in listOf("⇤" to "最前", "⇥" to "最後", "◀" to "左移", "▶" to "右移")) {
            chips.addView(smallButton("$sym $desc") {
                if (items.size < Prefs.MAX_QUICK) { items.add(Prefs.QuickEntry(sym, true)); persist(); render() }
                else android.widget.Toast.makeText(this, "最多 ${Prefs.MAX_QUICK} 個", android.widget.Toast.LENGTH_SHORT).show()
            })
        }
        root.addView(chips)

        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, (16 * dp).toInt(), 0, 0)
        }
        actions.addView(Button(this).apply {
            text = "↺ 恢復預設的按鈕"
            isAllCaps = false
            setOnClickListener { items.clear(); items.addAll(Prefs.defaultQuickEntries()); persist(); render() }
        })
        root.addView(actions)
        note("改了就會存，不用按儲存。")
        root = outerRoot
        render()
    }

    override fun onResume() {
        super.onResume()
        updateStatus()
    }

    override fun onPause() {
        super.onPause()
        // 外觀頁上改的東西（字體、按鍵高度、功能鍵貼圖…）算在正在用的主題裡：存回它的檔案
        ThemeStore.syncActive(this, prefs)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) updateStatus() // 從輸入法選單回來時更新
    }

    /** 首頁的 ①、② 按鈕（用不到的時候藏起來） */
    private var enableButton: Button? = null
    private var switchButton: Button? = null

    private fun updateStatus() {
        val status = status ?: return
        val imm = getSystemService(InputMethodManager::class.java)
        val enabled = imm.enabledInputMethodList.any { it.packageName == packageName }
        val current = Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
            ?.startsWith("$packageName/") == true
        status.text = when {
            current -> "✅ 貓爪鍵盤使用中！"
            enabled -> "已啟用，再按 ② 切換過去就可以用了"
            else -> "還沒啟用，先按 ①，在清單裡打開「${getString(R.string.ime_name)}」"
        }
        enableButton?.visibility = if (enabled) View.GONE else View.VISIBLE
        switchButton?.visibility = if (current) View.GONE else View.VISIBLE
    }

    // ---------- 小工具 ----------

    private fun title(s: String) = root.addView(TextView(this).apply {
        text = s
        textSize = 26f
        setTypeface(typeface, Typeface.BOLD)
    })

    private fun section(s: String) = root.addView(TextView(this).apply {
        text = s
        textSize = 18f
        setTypeface(typeface, Typeface.BOLD)
        setPadding(0, (24 * dp).toInt(), 0, (8 * dp).toInt())
    })

    // ---------- 開放原始碼授權 ----------

    /** 隱私權：App 裡的簡短版，完整版在 docs/privacy-policy.md（商店頁填的也是那個網址） */
    private fun pagePrivacy() {
        note("🐾 貓爪鍵盤沒有網路權限，不能連上網路，所以你打的字、設定和圖片都只留在這支手機裡，不會傳給任何人（包括我們）。沒有廣告、沒有追蹤、不用註冊。")
        note("手機裡會存的東西：\n・選字記憶（你挑過的字、英文常打的字）\n・剪貼簿紀錄（最多 20 筆，沒釘選的預設 1 小時後自動刪掉，可以在剪貼簿頁改）\n・最近用過的符號、表情\n・設定、主題，還有你自己選的圖片和字體\n・閃退紀錄（App 閃退時的錯誤訊息，最多 5 筆，不會有你打的字）\n・卡頓紀錄（只有在開發者區域打開時才記：慢的按鍵花了多久、在哪個 App 打字，不會有你打的字）")
        note("特別不記的：\n・密碼欄位\n・無痕模式（例如瀏覽器的無痕分頁）\n・標成機密的剪貼簿內容（例如密碼管理 App 複製的）")
        note("Android 的系統備份可能會把設定、主題和選字記憶備份到你自己的 Google 帳號（我們看不到），剪貼簿紀錄、閃退紀錄和卡頓紀錄不會備份。解除安裝貓爪鍵盤，所有資料都會一起刪掉。")
        button("清除學習紀錄…") { showPage("candidate") }
        button("剪貼簿紀錄開關、清除…") { showPage("clip") }
        button("看完整的隱私權政策（開啟網頁）") {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(PRIVACY_URL)))
            } catch (_: Exception) {
                android.widget.Toast.makeText(this, PRIVACY_URL, android.widget.Toast.LENGTH_LONG).show()
            }
        }
    }

    /** 版本資訊＋手機資訊（開發者區域，回報問題時用） */
    internal fun deviceInfoText(): String =
        versionText() + "\n套件：$packageName\nAndroid ${Build.VERSION.RELEASE}（API ${Build.VERSION.SDK_INT}）\n手機：${Build.MANUFACTURER} ${Build.MODEL}"

    /** 開發者區域：給幫忙測試的人用的工具（閃退紀錄、版本資訊），平常用不到 */
    private fun pageDev() {
        note("這裡是給幫忙測試、回報問題用的。平常用鍵盤不需要動這裡的東西。")
        section("版本資訊")
        val info = deviceInfoText()
        root.addView(TextView(this).apply {
            text = info
            textSize = 14f
            typeface = Typeface.MONOSPACE
            setTextIsSelectable(true)
            setPadding(0, (4 * dp).toInt(), 0, (4 * dp).toInt())
        })
        button("📋 複製版本資訊") {
            getSystemService(android.content.ClipboardManager::class.java)
                .setPrimaryClip(android.content.ClipData.newPlainText("貓爪鍵盤版本", info))
            android.widget.Toast.makeText(this, "已複製", android.widget.Toast.LENGTH_SHORT).show()
        }
        section("閃退紀錄")
        val n = CrashLog.list(this).size
        note(if (n == 0) "目前沒有閃退紀錄 🎉" else "有 $n 筆閃退紀錄" + if (CrashLog.hasUnseen(this)) "（有新的）" else "")
        button("🐞 看閃退紀錄") { showPage("crash") }

        section("卡頓紀錄")
        note("打字覺得「按下去卡一下，字才出來」的時候用。開著時，慢的按鍵會被記下來：花了多久、慢在哪一步（處理按鍵、送字給 App、存學習紀錄、畫鍵盤），還有當時在哪一頁、組了幾個音、有沒有動畫、用哪個主題、在哪個 App 打字。不會記你打的字。")
        val on = LagLog.enabled
        button(if (on) "⏹ 停止記錄卡頓" else "▶ 開始記錄卡頓") {
            LagLog.setEnabled(this, !on)
            android.widget.Toast.makeText(this, if (!on) "開始記錄了，照平常打字就好" else "停止記錄了", android.widget.Toast.LENGTH_SHORT).show()
            showPage("dev")
        }
        val lag = LagLog.lines(this)
        note(if (lag.isEmpty()) (if (on) "記錄中，目前還沒有慢的按鍵 🎉" else "目前沒有卡頓紀錄") else "有 ${lag.size} 筆卡頓紀錄（最多留 ${LagLog.MAX_LINES} 筆）")
        if (lag.isNotEmpty()) {
            root.addView(TextView(this).apply {
                text = lag.takeLast(5).reversed().joinToString("\n\n")
                textSize = 11f
                typeface = Typeface.MONOSPACE
                setTextIsSelectable(true)
                setPadding(0, (4 * dp).toInt(), 0, (4 * dp).toInt())
            })
            button("📋 複製卡頓紀錄") {
                val text = "貓爪鍵盤 卡頓紀錄\n" + deviceInfoText() + "\n\n" + lag.joinToString("\n")
                getSystemService(android.content.ClipboardManager::class.java)
                    .setPrimaryClip(android.content.ClipData.newPlainText("貓爪鍵盤卡頓紀錄", text))
                android.widget.Toast.makeText(this, "已複製，貼給開發者就可以了", android.widget.Toast.LENGTH_SHORT).show()
            }
            button("🗑 刪除卡頓紀錄") {
                LagLog.clear(this)
                showPage("dev")
            }
        }
    }

    /** 閃退紀錄：看、複製、清除（紀錄只存在手機裡，要自己複製才會給別人） */
    private fun pageCrash() {
        CrashLog.markSeen(this)
        note("App 閃退時，會把錯誤訊息存在這支手機裡（最多 5 筆）。貓爪鍵盤沒有網路權限，紀錄不會自動傳給任何人。")
        note("如果你在幫忙測試，可以按「複製」，再貼給開發者。紀錄裡有：時間、App 和 Android 的版本、手機型號、當時在哪個畫面，還有程式的錯誤訊息；不會有你打的字。傳出去之前也可以先看一下內容。")
        val logs = CrashLog.list(this)
        if (logs.isEmpty()) {
            section("目前沒有閃退紀錄 🎉")
            return
        }
        for (f in logs) {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                val p = (14 * dp).toInt()
                setPadding(p, (12 * dp).toInt(), p, (12 * dp).toInt())
                background = android.graphics.drawable.GradientDrawable().apply {
                    cornerRadius = 14 * dp
                    setColor(0x0F888888)
                    setStroke((1 * dp).toInt(), 0x22888888)
                }
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                    .apply { topMargin = (10 * dp).toInt() }
            }
            card.addView(TextView(this).apply { text = CrashLog.timeText(CrashLog.timeOf(f)); textSize = 16f; setTypeface(typeface, Typeface.BOLD) })
            card.addView(TextView(this).apply { text = CrashLog.summary(f); textSize = 13f; alpha = 0.75f })
            val full = TextView(this).apply {
                textSize = 11f
                typeface = Typeface.MONOSPACE
                setTextIsSelectable(true)
                visibility = View.GONE
                setPadding(0, (8 * dp).toInt(), 0, 0)
            }
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            row.addView(Button(this).apply {
                text = "📋 複製"
                isAllCaps = false
                setOnClickListener {
                    val cm = getSystemService(android.content.ClipboardManager::class.java)
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("貓爪鍵盤閃退紀錄", f.readText()))
                    android.widget.Toast.makeText(this@SettingsActivity, "已複製，貼給開發者就可以了", android.widget.Toast.LENGTH_SHORT).show()
                }
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(Button(this).apply {
                text = "看內容"
                isAllCaps = false
                setOnClickListener {
                    if (full.visibility == View.GONE) { full.text = f.readText(); full.visibility = View.VISIBLE; text = "收起來" }
                    else { full.visibility = View.GONE; text = "看內容" }
                }
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            card.addView(row)
            card.addView(full)
            root.addView(card)
        }
        section("清除")
        button("🗑 刪除全部閃退紀錄") {
            CrashLog.clear(this)
            android.widget.Toast.makeText(this, "閃退紀錄都刪掉了", android.widget.Toast.LENGTH_SHORT).show()
            showPage("crash")
        }
    }

    private fun pageLicenses() {
        note("貓爪鍵盤用到下面這些開放原始碼的資料和字體，感謝每一位作者。點「看授權全文」可以看完整的授權條款。")
        for (e in OpenSource.ENTRIES) {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                val p = (14 * dp).toInt()
                setPadding(p, (12 * dp).toInt(), p, (12 * dp).toInt())
                background = android.graphics.drawable.GradientDrawable().apply {
                    cornerRadius = 14 * dp
                    setColor(0x0F888888)
                    setStroke((1 * dp).toInt(), 0x22888888)
                }
            }
            card.addView(TextView(this).apply { text = e.name; textSize = 16f; setTypeface(typeface, Typeface.BOLD) })
            card.addView(TextView(this).apply { text = e.usage; textSize = 13f; alpha = 0.75f; setPadding(0, (2 * dp).toInt(), 0, (6 * dp).toInt()) })
            card.addView(TextView(this).apply { text = e.license; textSize = 14f })
            card.addView(TextView(this).apply { text = e.copyright; textSize = 12f; alpha = 0.75f })
            card.addView(TextView(this).apply {
                text = e.url
                textSize = 12f
                setTextIsSelectable(true)
                setPadding(0, (2 * dp).toInt(), 0, 0)
            })
            // 授權全文：點了才展開（不然整頁會很長）
            val full = TextView(this).apply {
                textSize = 11f
                typeface = Typeface.MONOSPACE
                setTextIsSelectable(true)
                visibility = View.GONE
                setPadding(0, (8 * dp).toInt(), 0, 0)
            }
            card.addView(Button(this).apply {
                text = "看授權全文"
                isAllCaps = false
                setOnClickListener {
                    if (full.visibility == View.VISIBLE) {
                        full.visibility = View.GONE
                        text = "看授權全文"
                    } else {
                        full.text = e.files.joinToString("\n\n────────\n\n") { f -> OpenSource.text(this@SettingsActivity, f)?.let { OpenSource.reflow(it) } ?: "（找不到 $f）" }
                        full.visibility = View.VISIBLE
                        text = "收起來"
                    }
                }
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = (6 * dp).toInt() })
            card.addView(full)
            root.addView(card, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = (10 * dp).toInt()
            })
        }
        subTitle("其他來源")
        note(OpenSource.OTHER_SOURCES)
    }

    private fun subTitle(s: String) = root.addView(TextView(this).apply {
        text = s
        textSize = 15f
        setTypeface(typeface, Typeface.BOLD)
        setPadding(0, (10 * dp).toInt(), 0, (2 * dp).toInt())
    })

    private fun note(s: String): TextView = TextView(this).apply {
        text = s
        textSize = 14f
        setPadding(0, (4 * dp).toInt(), 0, (4 * dp).toInt())
        root.addView(this)
    }

    private fun button(s: String, onClick: (View) -> Unit) = root.addView(Button(this).apply {
        text = s
        isAllCaps = false
        setOnClickListener(onClick)
    })

    private fun radios(options: List<Pair<String, String>>, current: String, onPick: (String) -> Unit): RadioGroup {
        val group = RadioGroup(this)
        options.forEachIndexed { i, (key, label) ->
            group.addView(RadioButton(this).apply {
                id = View.generateViewId()
                text = label
                tag = key
                isChecked = key == current
            })
        }
        group.setOnCheckedChangeListener { g, id -> onPick(g.findViewById<View>(id).tag as String) }
        root.addView(group)
        return group
    }

    private fun slider(label: String, min: Int, max: Int, value: Int, unit: String, onChange: (Int) -> Unit): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, (8 * dp).toInt(), 0, 0)
        }
        val tv = TextView(this).apply { text = "$label：$value$unit" }
        val sb = SeekBar(this).apply {
            this.min = min
            this.max = max
            progress = value
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar, p: Int, fromUser: Boolean) {
                    tv.text = "$label：$p$unit"
                    if (fromUser) onChange(p)
                }
                override fun onStartTrackingTouch(s: SeekBar) {}
                override fun onStopTrackingTouch(s: SeekBar) {
                    haptics.perform(s, prefs) // 放開時震一下讓你感受
                }
            })
        }
        box.addView(tv)
        box.addView(sb)
        root.addView(box)
        return box
    }
}
