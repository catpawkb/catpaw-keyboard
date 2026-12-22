package io.github.catpawkb.catpaw.engine

/** 選字列上的一個選項 */
class Candidate(
    val text: String,
    /** 選了它會用掉前面幾個音節 */
    val length: Int,
    /** 組成這個選項的詞（學習用） */
    val entries: List<Entry>,
)

/** 整句轉換的一段 */
class Segment(val text: String, val entry: Entry?)

/**
 * 注音轉中文的引擎（不依賴 Android，可以直接在電腦上測試）。
 *
 * 打字的規則：
 * - 按聲調鍵（ˊˇˋ˙）或空白（一聲）把目前這個字的注音結束
 * - 不打聲調也可以：打到下一個字的聲母時，會自動切開，前一個字當作「哪一聲都可以」
 * - 只打聲母也行（ㄒㄒ → 謝謝）
 */
class ZhuyinEngine(private val dict: ZhuyinDict, private val user: UserScores) {
    /** false = 不記新的選字（無痕模式的輸入框） */
    var learning: Boolean
        get() = !user.paused
        set(v) { user.paused = !v }


    private val done = ArrayList<Pattern>()
    private val current = StringBuilder()
    private var currentSlot = -1
    private val cache = HashMap<String, List<Entry>>()

    /** 這一次打字（從開始組字到全部送出）用到的詞，用來學「分段選的字」 */
    private val session = ArrayList<Entry?>()
    private var sessionPicked = false

    /**
     * 分段選字開始前，整段讀音的第一名（讀音, 字）。
     * 分段選完的結果跟它不一樣，就算是自己挑的，要記住：
     * 例如第一名是「塞淂」，先選「塞」再選「的」，兩段剛好都是各自的第一名，但整段是自己挑的「塞的」。
     */
    private var sessionFirst: Pair<String, String>? = null

    private fun readingKey(p: List<Pattern>) = p.joinToString("|") { it.body + "/" + (it.tone ?: "*") }

    /** 分段選完（或選了一段後直接送出）：整段跟一開始的第一名不一樣，就要學 */
    private fun learnIfChangedFromFirst(finalText: String, allPatterns: List<Pattern>) {
        val f = sessionFirst ?: return
        if (locked.isNotEmpty() && f.first == readingKey(allPatterns) && f.second != finalText) sessionPicked = true
    }

    init {
        dict.setUserPhrases(user.userPhrases())
    }

    /**
     * 已經選好、但還沒送出的字（分段選字時）。
     * 例如打了「ㄓㄜˋ ㄅㄧˇ」先選了「這」：「這」放在這裡，等後面的也選完才一起送出。
     */
    private class Locked(val text: String, val patterns: List<Pattern>, val entries: List<Entry>)

    private val locked = ArrayList<Locked>()

    val isEmpty: Boolean get() = done.isEmpty() && current.isEmpty() && locked.isEmpty()

    /** 正在組的字有幾個音節（卡頓紀錄用：組越長，整句轉換越花時間） */
    val syllableCount: Int get() = locked.sumOf { it.patterns.size } + done.size + (if (current.isEmpty()) 0 else 1)

    private val lockedText: String get() = locked.joinToString("") { it.text }

    /** 放棄目前組的字（不學習） */
    fun clear() {
        session.clear()
        sessionPicked = false
        sessionFirst = null
        locked.clear()
        clearInput()
    }

    private fun clearInput() {
        done.clear()
        current.setLength(0)
        currentSlot = -1
    }

    /** 打一個注音符號（聲母／介音／韻母） */
    fun typeSymbol(c: Char) {
        val slot = Bpmf.slot(c)
        if (slot < 0) return
        // 前一個字結束（沒打聲調）：
        // 1. 例如 ㄋㄧ 之後打 ㄏ（聲母只會在一個音的最前面）
        // 2. 例如 ㄋㄧ 之後打 ㄦ：「ㄋㄧㄦ」不是一個音，ㄦ 是下一個字（李丹尼爾 不打聲調也打得出來）
        if (current.isNotEmpty() && (slot <= currentSlot || !dict.isSyllablePrefix(current.toString() + c))) {
            done.add(Pattern(current.toString(), null))
            current.setLength(0)
        }
        current.append(c)
        currentSlot = slot
    }

    /** 打聲調。一聲請傳 ""。回傳 false 代表沒有東西可以加聲調 */
    fun typeTone(tone: String): Boolean {
        if (current.isNotEmpty()) {
            done.add(Pattern(current.toString(), tone))
            current.setLength(0)
            currentSlot = -1
            return true
        }
        // 剛剛被自動切開、還沒打聲調的字，補上聲調
        val last = done.lastOrNull() ?: return false
        if (last.tone != null) return false
        done[done.size - 1] = last.copy(tone = tone)
        return true
    }

    /** 目前正在打、還沒結束的注音 */
    val hasPartial: Boolean get() = current.isNotEmpty()

    fun backspace(): Boolean {
        // 有選好還沒送出的字：先把最後選的那段退回成注音
        val last = locked.removeLastOrNull()
        if (last != null) {
            done.addAll(0, last.patterns)
            repeat(minOf(last.entries.size, session.size)) { session.removeAt(session.size - 1) }
            cache.clear()
            return true
        }
        if (current.isNotEmpty()) {
            current.setLength(current.length - 1)
            if (current.isEmpty()) {
                // 正在打的字刪光了：前一個字如果是被自動切開的（沒打聲調），接回來繼續打
                // （例如 ㄐ 後面多按了 ㄉ 又刪掉，再打 ㄩㄝ 要是「ㄐㄩㄝ」，不是「ㄐ」「ㄩㄝ」兩個字）
                val prev = done.lastOrNull()
                if (prev != null && prev.tone == null) {
                    done.removeAt(done.size - 1)
                    current.append(prev.body)
                }
            }
            currentSlot = current.lastOrNull()?.let { Bpmf.slot(it) } ?: -1
            return true
        }
        val lastDone = done.removeLastOrNull() ?: return false
        // 把上一個字拿回來繼續編輯：有聲調就先拿掉聲調，沒有就刪掉最後一個符號
        val body = if (lastDone.tone != null) lastDone.body else lastDone.body.dropLast(1)
        current.append(body)
        currentSlot = current.lastOrNull()?.let { Bpmf.slot(it) } ?: -1
        return true
    }

    private fun allPatterns(): List<Pattern> =
        if (current.isNotEmpty()) done + Pattern(current.toString(), null) else done.toList()

    private fun scoreOf(e: Entry) = e.score + user.bonus(e)

    private fun lookup(p: List<Pattern>): List<Entry> {
        val key = p.joinToString("|") { it.body + "/" + (it.tone ?: "*") }
        return cache.getOrPut(key) {
            if (cache.size > 2000) cache.clear()
            dict.lookup(p)
        }
    }

    private fun best(p: List<Pattern>): Entry? = lookup(p).maxByOrNull { scoreOf(it) }

    /**
     * 學過的、剛好是整段讀音的詞（自己組出來的詞、或從選字列挑過的詞），排好順序：
     * 分數高的在前（最近學的會被調到最高），一樣高的話最近學的在前。
     * 這些要排在「用有記憶的單字臨時拼出來的整句」前面。
     */
    private fun learnedWhole(p: List<Pattern>): List<Entry> =
        lookup(p).filter { it.user || user.bonus(it) > 0f }
            .sortedWith(compareByDescending<Entry> { scoreOf(it) }.thenByDescending { user.learnedOrder(it) })

    /** 整句轉換：整段剛好是學過的詞就用它（跟選字列的第一個一樣），不然找分數加起來最高的切法 */
    fun convert(patterns: List<Pattern> = allPatterns()): List<Segment> {
        if (patterns.size >= 2) learnedWhole(patterns).firstOrNull()?.let { return listOf(Segment(it.phrase, it)) }
        return bestPath(patterns)
    }

    /** 找出分數加起來最高的切法（選字列上「整句」那個選項也用這個，學過的詞另外列） */
    private fun bestPath(patterns: List<Pattern>): List<Segment> {
        val n = patterns.size
        if (n == 0) return emptyList()
        val bestScore = FloatArray(n + 1) { Float.NEGATIVE_INFINITY }
        val backLen = IntArray(n + 1)
        val backEntry = arrayOfNulls<Entry>(n + 1)
        bestScore[0] = 0f
        for (i in 0 until n) {
            if (bestScore[i] == Float.NEGATIVE_INFINITY) continue
            for (len in 1..minOf(ZhuyinDict.MAX_PHRASE_LEN, n - i)) {
                val e = best(patterns.subList(i, i + len))
                val s = when {
                    e != null -> bestScore[i] + scoreOf(e)
                    len == 1 -> bestScore[i] - 20f // 查不到的音，就直接顯示注音
                    else -> continue
                }
                if (s > bestScore[i + len]) {
                    bestScore[i + len] = s
                    backLen[i + len] = len
                    backEntry[i + len] = e
                }
            }
        }
        val out = ArrayList<Segment>()
        var j = n
        while (j > 0) {
            val len = backLen[j]
            val e = backEntry[j]
            out.add(Segment(e?.phrase ?: patterns[j - 1].toString(), e))
            j -= len
        }
        out.reverse()
        return out
    }

    /** 編輯區要顯示的字：已經結束的字轉成中文，正在打的那個字顯示注音 */
    fun composingText(): String = lockedText + convert(done).joinToString("") { it.text } + current

    /** 目前打的注音（顯示在鍵盤上方的小框框），音節之間空一格 */
    fun readingText(): String =
        lockedText + (done.map { it.toString() } + if (current.isNotEmpty()) listOf(current.toString()) else emptyList())
            .joinToString(" ")

    /** 全部轉成中文（按 Enter 或空白送出時用） */
    fun commitAll(): String {
        val segs = convert()
        // 直接接受預設的轉換不算「學習」，只拿來組合分段選的詞
        session.addAll(segs.map { it.entry })
        val text = lockedText + segs.joinToString("") { it.text }
        val typed = locked.flatMap { it.patterns } + allPatterns()
        learnIfChangedFromFirst(text, typed)
        locked.clear()
        clearInput()
        finishSession(typed)
        return text
    }

    /** 一次打字結束：如果中間有自己挑過字，就把整段記成一個自訂詞 */
    private fun finishSession(typed: List<Pattern>) {
        if (sessionPicked && session.size >= 2 && session.none { it == null }) {
            val phrase = session.joinToString("") { it!!.phrase }
            val reading = session.joinToString(" ") { it!!.reading }
            val n = reading.count { it == ' ' } + 1
            if (n in 2..MAX_LEARN_LEN) {
                if (user.addPhrase(phrase, reading)) dict.addUserPhrase(phrase, reading)
                promoteLearned(phrase, reading, typed)
            }
        }
        session.clear()
        sessionPicked = false
        sessionFirst = null
        cache.clear()
    }

    /**
     * 剛學會的詞排到同一串注音（不管聲調，因為打字常常不打聲調）裡其他學過的詞前面，
     * 下次打一樣的注音，第一個就是它；刪掉它的記憶，前一個學的就補上來。
     */
    private fun promoteLearned(phrase: String, reading: String, typed: List<Pattern>) {
        cache.clear()
        val loose = reading.split(' ').map { Pattern(Bpmf.split(it).first, null) }
        val all = dict.lookup(loose)
        val me = all.firstOrNull { it.user && it.phrase == phrase && it.reading == reading } ?: return
        // 也要跟「實際打的注音」比：只打聲母（ㄕ ㄐㄧㄝ）時，世界、生解這些也都在同一串選字裡
        val rivals = if (typed.size == loose.size) all + dict.lookup(typed) else all
        val top = rivals.filter { it !== me && (it.user || user.bonus(it) > 0f) }.maxOfOrNull { scoreOf(it) } ?: return
        if (scoreOf(me) <= top) user.pick(me, top)
    }

    /**
     * 選字列：
     * 1. 學過的、剛好是整段注音的詞（最近學的在前）
     * 2. 整句轉換的結果
     * 3. 從第一個字開始、由長到短的詞（例如打了 3 個字：三字詞 → 兩字詞 → 單字）
     */
    fun candidates(): List<Candidate> {
        val p = allPatterns()
        if (p.isEmpty()) return emptyList()
        val out = ArrayList<Candidate>()
        val seen = HashSet<String>()
        if (p.size >= 2) {
            for (e in learnedWhole(p)) if (seen.add(e.phrase)) out.add(Candidate(e.phrase, p.size, listOf(e)))
            val segs = bestPath(p)
            if (segs.size > 1) {
                val text = segs.joinToString("") { it.text }
                if (seen.add(text)) out.add(Candidate(text, p.size, segs.mapNotNull { it.entry }))
            }
        }
        for (len in minOf(ZhuyinDict.MAX_PHRASE_LEN, p.size) downTo 1) {
            for (e in lookup(p.subList(0, len)).sortedByDescending { scoreOf(it) }) {
                if (seen.add(e.phrase)) out.add(Candidate(e.phrase, len, listOf(e)))
            }
        }
        return out
    }

    /** 這個選項有沒有選字記憶可以刪（長按選字時用） */
    fun hasMemory(c: Candidate): Boolean =
        c.entries.any { user.remembers(it) } || user.hasPhraseText(c.text)

    /** 刪掉這個選項的選字記憶：排序回到原本的樣子，自己組的詞也拿掉 */
    fun forget(c: Candidate): Boolean {
        val changed = user.forget(c.entries, c.text)
        if (changed) {
            dict.setUserPhrases(user.userPhrases())
            cache.clear()
        }
        return changed
    }

    /**
     * 選了一個選項。
     * 全部選完會回傳要送出的整段文字；只選了前半段會回傳 ""（選好的字先留在組字區）。
     */
    fun select(c: Candidate): String {
        val p = allPatterns()
        if (locked.isEmpty()) sessionFirst = readingKey(p) to (candidates().firstOrNull()?.text ?: "")
        // 選的不是畫面上的第一個（例如第一個是用有記憶的單字臨時拼出來的整句）：一樣要記住，下次排第一
        val notFirst = c.length == p.size && candidates().firstOrNull()?.text.let { it != null && it != c.text }
        if (c.entries.size == 1 && c.length <= p.size) {
            // 自己從選字列挑的：如果不是原本的第一名，就讓它下次變第一名
            val e = c.entries[0]
            val top = lookup(p.subList(0, c.length)).filter { it !== e }.maxOfOrNull { scoreOf(it) } ?: scoreOf(e)
            if (scoreOf(e) < top || notFirst) {
                user.pick(e, maxOf(top, scoreOf(e)))
                sessionPicked = true
            }
        } else if (c.entries.size >= 2 && notFirst) {
            // 選了排在後面的整句組合（例如「比入」）：整段記成一個詞（finishSession 會記），下次排第一
            sessionPicked = true
        }
        session.addAll(c.entries)
        cache.clear()
        if (c.length >= p.size) {
            // 全部選完：連同前面選好的一起送出
            val text = lockedText + c.text
            val typed = locked.flatMap { it.patterns } + p
            learnIfChangedFromFirst(text, typed)
            locked.clear()
            clearInput()
            finishSession(typed)
            return text
        }
        // 只選了前半段：先留著，不送出
        locked.add(Locked(c.text, done.subList(0, c.length).toList(), c.entries))
        repeat(c.length) { done.removeAt(0) }
        return ""
    }

    companion object {
        /** 分段選字最多記幾個字的詞 */
        private const val MAX_LEARN_LEN = 6
    }
}
