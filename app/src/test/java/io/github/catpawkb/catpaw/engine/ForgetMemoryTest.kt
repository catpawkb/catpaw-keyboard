package io.github.catpawkb.catpaw.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import java.io.File

/** 長按選字 → 移除選字記憶：誤按學到的詞可以刪掉，排序回到原本的樣子 */
class ForgetMemoryTest {
    companion object {
        lateinit var dict: ZhuyinDict

        @BeforeClass
        @JvmStatic
        fun load() {
            val boosts = ZhuyinDict.parseBoosts(File("src/main/assets/boost.txt").readText())
            dict = File("src/main/assets/zhuyin.dict").inputStream().use { ZhuyinDict.load(it, boosts) }
        }
    }

    private fun ZhuyinEngine.type(keys: String): ZhuyinEngine {
        for (c in keys) {
            when {
                c == ' ' -> typeTone("")
                Bpmf.isTone(c) -> typeTone(c.toString())
                else -> typeSymbol(c)
            }
        }
        return this
    }

    @Test fun misPickedWordCanBeForgotten() {
        val file = File.createTempFile("user", ".txt").apply { delete() }
        val e = ZhuyinEngine(dict, UserScores(file))
        // 原本的樣子
        val before = e.type("ㄙㄞˋㄉㄜ˙").candidates().map { it.text }
        e.clear()
        val singlesBefore = e.type("ㄙㄞˋ").candidates().map { it.text }
        e.clear()
        // 誤按：先挑一個排在後面的字，再挑「的」 → 學成一個詞
        val odd = singlesBefore[3]
        e.type("ㄙㄞˋㄉㄜ˙")
        e.select(e.candidates().first { it.text == odd && it.length == 1 })
        e.select(e.candidates().first { it.text == "的" })
        val word = odd + "的"
        val learned = e.type("ㄙㄞˋㄉㄜ˙").candidates()
        assertEquals(word, learned[0].text)
        assertTrue(e.hasMemory(learned[0]))
        // 沒記憶的選項：不能刪
        assertFalse(e.hasMemory(learned.first { it.text == singlesBefore[1] }))
        // 刪掉
        assertTrue(e.forget(learned[0]))
        e.clear()
        val after = e.type("ㄙㄞˋㄉㄜ˙").candidates().map { it.text }
        assertNotEquals(word, after[0])
        assertEquals(before.take(5), after.take(5))
        e.clear()
        // 單字的排序也回到原本（那個字的加分一起拿掉）
        assertEquals(singlesBefore.take(5), e.type("ㄙㄞˋ").candidates().map { it.text }.take(5))
        e.clear()
        // 存檔也刪掉了：重新開也不會回來
        val e2 = ZhuyinEngine(dict, UserScores(file))
        assertEquals(before.take(5), e2.type("ㄙㄞˋㄉㄜ˙").candidates().map { it.text }.take(5))
        file.delete()
    }

    /**
     * 使用者回報的情況：學過「恖得」「賽德」，「淂」也被選過。
     * 刪掉「賽德」之後，第一個要是學過的「恖得」，不能是用有記憶的單字臨時拼出來的「恖淂」。
     */
    @Test fun learnedWordComesBackFirst() {
        val e = ZhuyinEngine(dict, UserScores(null))
        fun learn(first: String, second: String) {
            e.clear(); e.type("ㄙㄞㄉㄜ")
            e.select(e.candidates().first { it.text == first && it.length == 1 })
            e.select(e.candidates().first { it.text == second && it.length == 1 })
            e.clear()
        }
        fun cands(): List<String> { e.clear(); return e.type("ㄙㄞㄉㄜ").candidates().map { it.text }.also { e.clear() } }
        learn("恖", "得")
        // 「淂」也被選過一次
        e.clear(); e.type("ㄉㄜ"); e.select(e.candidates().first { it.text == "淂" }); e.clear()
        learn("賽", "德")
        // 最近學的「賽德」排第一，「恖得」緊接在後
        assertEquals(listOf("賽德", "恖得"), cands().take(2))
        e.clear(); e.type("ㄙㄞㄉㄜ")
        assertTrue(e.forget(e.candidates().first()))
        e.clear()
        // 刪掉之後：學過的「恖得」補上第一個；直接按空白送出也是它
        assertEquals("恖得", cands().first())
        assertEquals("恖得", e.type("ㄙㄞㄉㄜ").commitAll())
    }

    /**
     * 使用者回報：「比」「入」各自有記憶，打 ㄅㄧㄖ 第一個是臨時拼出來的「比入」；
     * 選了「比如」之後，再打一次「比如」要排第一（最後選的優先）。
     */
    @Test fun lastPickedComesFirst() {
        val us = UserScores(null)
        val e = ZhuyinEngine(dict, us)
        // 「比」「入」選過很多次（記憶很強）
        fun boost(keys: String, w: String) {
            e.clear(); e.type(keys)
            us.pick(e.candidates().first { it.text == w && it.length == 1 }.entries[0], 0f)
            e.clear()
        }
        fun cands(): List<String> { e.clear(); return e.type("ㄅㄧㄖ").candidates().map { it.text }.also { e.clear() } }
        boost("ㄅㄧˇ", "比")
        boost("ㄖㄨˋ", "入")
        assertEquals("比入", cands().first())
        assertEquals("比如", cands()[1])
        // 選「比如」
        e.clear(); e.type("ㄅㄧㄖ"); e.select(e.candidates().first { it.text == "比如" }); e.clear()
        assertEquals("比如", cands().first())
        assertEquals("比如", e.type("ㄅㄧㄖ").commitAll())
        // 再選回「比入」：換它第一
        e.clear(); e.type("ㄅㄧㄖ"); e.select(e.candidates().first { it.text == "比入" }); e.clear()
        assertEquals("比入", cands().first())
    }

    /**
     * 使用者回報「刪掉後不會往前遞補」的原因之一：分段選字時，每一段剛好都選到各自的第一個，
     * 但整段跟原本的第一名不一樣（第一名「世界」，選了「是」再選第二個字的第一個）——這也是自己挑的，要記住。
     */
    @Test fun segmentsThatAreEachFirstStillLearn() {
        val e = ZhuyinEngine(dict, UserScores(null))
        fun cands(keys: String): List<Candidate> { e.clear(); return e.type(keys).candidates() }
        val whole = cands("ㄕˋㄐㄧㄝˋ")[0].text
        val a = e.candidates().first { it.length == 1 }
        assertEquals("第一段選的是它那段的第一個", a.text, e.candidates().filter { it.length == 1 }[0].text)
        e.select(a)
        val b = e.candidates().first { it.length == 1 }
        val text = a.text + b.text
        assertNotEquals("整段跟原本的第一名不一樣", whole, text)
        assertEquals(text, e.select(b))
        assertEquals("下次打一樣的，第一個就是自己分段選的", text, cands("ㄕˋㄐㄧㄝˋ")[0].text)
        // 只選一段、剩下的直接送出也一樣
        e.clear()
        val e2 = ZhuyinEngine(dict, UserScores(null))
        e2.type("ㄕˋㄐㄧㄝˋ")
        e2.select(e2.candidates().first { it.length == 1 })
        val sent = e2.commitAll()
        e2.clear()
        assertEquals(sent, e2.type("ㄕˋㄐㄧㄝˋ").candidates()[0].text)
    }

    /**
     * 原因之二：只打聲母（ㄕ ㄐㄧㄝ）時，新學的詞要排到「實際打的注音」裡所有學過的詞前面，
     * 不能只跟自己完整讀音（ㄕㄤˋ ㄐㄧㄝˋ）的詞比。
     */
    @Test fun learnedWordBeatsAllUnderAbbreviatedReading() {
        val e = ZhuyinEngine(dict, UserScores(null))
        fun cands(): List<Candidate> { e.clear(); return e.type("ㄕㄐㄧㄝ").candidates() }
        // 先挑一個排在後面的整詞（例如「商界」），它變第一
        val pick = cands().filter { it.length == 2 }[3]
        e.select(pick)
        assertEquals(pick.text, cands()[0].text)
        // 再分段挑兩個不是第一的字
        val a = e.candidates().filter { it.length == 1 }[2]
        e.select(a)
        val b = e.candidates().filter { it.length == 1 }[1]
        e.select(b)
        assertEquals("最後選的排第一", a.text + b.text, cands()[0].text)
        // 刪掉它：前一個學的補上
        assertTrue(e.forget(e.candidates()[0]))
        assertEquals(pick.text, cands()[0].text)
    }

    /**
     * 隨機模擬很多次「整個選、分段選、刪掉第一個、直接送出」，每一步都檢查：
     * 1. 自己挑的（跟原本第一個不一樣）下次排第一
     * 2. 刪掉第一個的記憶後，換上一個學的補上來
     */
    @Test fun randomPickAndForgetKeepsLastLearnedFirst() {
        for (r in listOf("ㄙㄞㄉㄜ", "ㄕㄐㄧㄝ", "ㄒㄒ")) for (seed in 0 until 200) {
            val rnd = java.util.Random(seed.toLong())
            val e = ZhuyinEngine(dict, UserScores(null))
            val hist = ArrayList<String>()
            val log = ArrayList<String>()
            fun cands(): List<Candidate> { e.clear(); return e.type(r).candidates() }
            fun chose(t: String, first: String) {
                if (t == first) return
                hist.remove(t); hist += t
                assertEquals("$r seed=$seed：選了 $t 要排第一\n" + log.joinToString("\n"), t, cands()[0].text)
            }
            repeat(20) {
                val cs = cands()
                val first = cs[0].text
                when (rnd.nextInt(4)) {
                    0 -> {
                        val singles = cs.filter { it.length == 1 }.take(6)
                        val a = singles[rnd.nextInt(singles.size)]
                        e.select(a)
                        val rest = e.candidates().filter { it.length == 1 }.take(6)
                        val b = rest[rnd.nextInt(rest.size)]
                        e.select(b)
                        log += "分段選 ${a.text}${b.text}"
                        chose(a.text + b.text, first)
                    }
                    1 -> {
                        val full = cs.filter { it.length == 2 }.take(7)
                        val c = full[rnd.nextInt(full.size)]
                        e.select(c)
                        log += "整個選 ${c.text}"
                        chose(c.text, first)
                    }
                    2 -> if (hist.isNotEmpty() && e.hasMemory(cs[0])) {
                        e.forget(cs[0])
                        hist.removeAll { it == cs[0].text }
                        log += "刪掉 ${cs[0].text}"
                        if (hist.isNotEmpty()) assertEquals("$r seed=$seed：刪掉後要補上前一個\n" + log.joinToString("\n"), hist.last(), cands()[0].text)
                    }
                    else -> { e.commitAll(); log += "直接送出 $first" }
                }
            }
        }
    }
}
