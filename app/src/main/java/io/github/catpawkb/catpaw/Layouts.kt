package io.github.catpawkb.catpaw

/** 按下去要做的事 */
enum class Act { TEXT, ZHUYIN, BACKSPACE, ENTER, SPACE, SHIFT, TO_SYMBOL, TO_EMOJI, TO_MAIN, GAP, CLIP, CLIP_CLEAR, TO_NUMPAD, STICKER, OPEN_STICKERS }

/** 按鍵外觀類型：主題會依這個決定怎麼畫 */
enum class Style { CHAR, FUNC, SPACE, ENTER, CLIP }

/** 用線條畫的圖示（不靠字型，免得不同手機顯示不一樣） */
enum class Icon { BACKSPACE, ENTER, SHIFT, EMOJI, CLOCK, CLIPBOARD }

data class Key(
    val label: String,
    val act: Act = Act.TEXT,
    val text: String = label,
    /** 長按會打出的字（也會小小地顯示在按鍵上） */
    val sub: String? = null,
    val weight: Float = 1f,
    val style: Style = Style.CHAR,
    val icon: Icon? = null,
    /** true = 照原樣打出來，不管大寫開沒開（長按選單選的字） */
    val exact: Boolean = false,
    /**
     * 在哪一頁（見 KeyStyles.PAGES）："" = 注音，"en" 英文，"sym" 符號、"emo" 表情…
     * 每一頁的按鍵樣式分開存（代號前面加「頁/」），所以符號頁不會借到注音鍵盤的樣式。
     */
    val page: String = "",
) {
    /** 長按的字畫在主字下面（注音鍵、英文字母鍵）；其他（標點）畫在上面 */
    val subBelow: Boolean
        get() = sub != null && (act == Act.ZHUYIN || (act == Act.TEXT && label.length == 1 && label[0].isLetter()))
}

object Layouts {

    /** "q1" → 字母 q、長按 1（常見的手機英文鍵盤的做法） */
    private fun letterRow(s: String) = s.split(" ").map { Key(it.substring(0, 1), sub = it.substring(1)) }

    /** "ㄅ1" → 主字 ㄅ、長按 1 */
    private fun zhuyinRow(s: String) = s.split(" ").map {
        Key(it.substring(0, 1), Act.ZHUYIN, sub = it.substring(1))
    }

    private val backspace = Key("", Act.BACKSPACE, weight = 1.5f, style = Style.FUNC, icon = Icon.BACKSPACE)
    private val enter = Key("", Act.ENTER, weight = 1.5f, style = Style.ENTER, icon = Icon.ENTER)
    private val emoji = Key("", Act.TO_EMOJI, style = Style.FUNC, icon = Icon.EMOJI)
    private val toSymbol = Key("?123", Act.TO_SYMBOL, weight = 1.5f, style = Style.FUNC)
    private val toMain = Key("返回", Act.TO_MAIN, weight = 1.5f, style = Style.FUNC)
    private fun gap(w: Float) = Key("", Act.GAP, weight = w)

    /** 標準的大千式注音排列（直式手機鍵盤常見的 4 排、每排 10 鍵，聲調放在最上排） */
    val ZHUYIN: List<List<Key>> = listOf(
        zhuyinRow("ㄅ1 ㄉ2 ˇ3 ˋ4 ㄓ5 ˊ6 ˙7 ㄚ8 ㄞ9 ㄢ0"),
        zhuyinRow("ㄆq ㄊw ㄍe ㄐr ㄔt ㄗy ㄧu ㄛi ㄟo ㄣp"),
        zhuyinRow("ㄇa ㄋs ㄎd ㄑf ㄕg ㄘh ㄨj ㄜk ㄠl ㄤ:"),
        zhuyinRow("ㄈz ㄌx ㄏc ㄒv ㄖb ㄙn ㄩm ㄝ… ㄡ! ㄥ?"),
        listOf(
            toSymbol,
            Key("，", sub = "。"),
            emoji,
            Key("注音", Act.SPACE, text = " ", weight = 2.5f, style = Style.SPACE),
            Key("ㄦ", Act.ZHUYIN),
            backspace,
            enter,
        ),
    )

    /** 英文鍵盤：沒有數字列，數字和符號都在字母的長按裡（版面參考常見的手機注音鍵盤的英文頁） */
    val ENGLISH: List<List<Key>> = listOf(
        letterRow("q1 w2 e3 r4 t5 y6 u7 i8 o9 p0"),
        listOf(gap(0.5f)) + letterRow("a@ s* d+ f- g= h/ j# k( l)") + listOf(gap(0.5f)),
        listOf(Key("", Act.SHIFT, weight = 1.5f, style = Style.FUNC, icon = Icon.SHIFT)) +
            letterRow("z' x: c\" v? b! n~ m…") + listOf(backspace),
        listOf(
            toSymbol,
            Key(",", sub = "?"),
            emoji,
            Key("English", Act.SPACE, text = " ", weight = 4f, style = Style.SPACE),
            Key(".", sub = "!"),
            enter,
        ),
    )

    private val pageBottom = listOf(
        toMain,
        Key("，", sub = "。"),
        emoji,
        Key("空白", Act.SPACE, text = " ", weight = 2.5f, style = Style.SPACE),
        Key("。"),
        backspace,
        enter,
    )

    /**
     * 數字鍵盤（版面參考常見的手機注音鍵盤）：中間大大的 1–9，左右兩排是常用符號，
     * 底下是返回、@?#（回符號鍵盤）和 0。
     */
    val NUMPAD: List<List<Key>> = run {
        fun d(s: String) = Key(s, weight = 7f / 3)
        fun side(s: String) = Key(s, weight = 1.5f, style = Style.FUNC)
        listOf(
            listOf(side("+"), d("1"), d("2"), d("3"), side("#")),
            listOf(side("-"), d("4"), d("5"), d("6"), Key("␣", Act.SPACE, text = " ", weight = 1.5f, style = Style.FUNC)),
            listOf(side("*"), d("7"), d("8"), d("9"), backspace.copy(weight = 1.5f)),
            listOf(
                Key("返回", Act.TO_MAIN, weight = 1.5f, style = Style.FUNC),
                Key(",", weight = 0.85f),
                Key("@?#", Act.TO_SYMBOL, weight = 1.3f, style = Style.FUNC),
                Key("/", weight = 0.85f),
                Key("0", weight = 2.3f),
                Key("=", weight = 0.85f),
                Key(".", weight = 0.85f),
                enter,
            ),
        )
    }

    /** 剪貼簿：一頁 4 筆，一筆佔一整排 */
    const val CLIPS_PER_PAGE = 4

    private val clipBottom = listOf(
        Key("返回", Act.TO_MAIN, weight = 2f, style = Style.FUNC),
        Key("清除未釘選", Act.CLIP_CLEAR, weight = 3f, style = Style.FUNC),
        Key("空白", Act.SPACE, text = " ", weight = 2.5f, style = Style.SPACE),
        backspace.copy(weight = 1.25f),
        enter.copy(weight = 1.25f),
    )

    /** 剪貼簿：整份清單（鍵盤上一次看得到 CLIPS_PER_PAGE 筆，上下捲動看其他的） */
    fun clipRows(items: List<ClipHistory.Item>): List<List<Key>> = clipRowsOf(items)

    /** 只拿某一頁（主題範本、測試用） */
    fun clipRows(items: List<ClipHistory.Item>, page: Int): List<List<Key>> =
        clipRowsOf(items.drop(page * CLIPS_PER_PAGE).take(CLIPS_PER_PAGE))

    private fun clipRowsOf(pageItems: List<ClipHistory.Item>): List<List<Key>> {
        val rows = pageItems.map { item ->
            val oneLine = item.text.replace(Regex("\\s+"), " ").trim()
            listOf(Key((if (item.pinned) "📌 " else "") + oneLine, Act.CLIP, text = item.text, weight = 10f, style = Style.CLIP))
        }.toMutableList()
        if (rows.isEmpty()) {
            rows.add(listOf(Key("還沒有複製過的文字。複製之後會出現在這裡", Act.CLIP, text = "", weight = 10f, style = Style.CLIP)))
        }
        while (rows.size < CLIPS_PER_PAGE) rows.add(listOf(Key("", Act.GAP, weight = 10f)))
        return rows + listOf(clipBottom)
    }

    /** 表情符號鍵盤最下面那排（表情鍵換成「符號」）；上面的表情見 Emojis */
    val emojiBottom: List<Key> = pageBottom.map { if (it.act == Act.TO_EMOJI) toSymbol.copy(weight = 1f, label = "符號") else it }
}

/** 這幾排按鍵都標成在某一頁（同一份清單、同一頁會拿到同一份結果，不會每次都重新複製） */
fun List<List<Key>>.onPage(page: String): List<List<Key>> {
    if (page.isEmpty()) return this
    synchronized(onPageCache) {
        val byPage = onPageCache.getOrPut(this) { HashMap() }
        byPage[page]?.let { return it }
        val out = map { row -> row.map { it.copy(page = page) } }
        if (onPageCache.size > 200) onPageCache.clear() // 剪貼簿、我的貼圖這種每次都是新清單的，不要一直累積
        byPage[page] = out
        return out
    }
}

/** onPage 的結果：用清單本身（不是內容）當 key */
private val onPageCache = java.util.IdentityHashMap<List<List<Key>>, HashMap<String, List<List<Key>>>>()
