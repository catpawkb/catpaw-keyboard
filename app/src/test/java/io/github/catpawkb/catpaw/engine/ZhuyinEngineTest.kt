package io.github.catpawkb.catpaw.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import java.io.File

class ZhuyinEngineTest {

    companion object {
        lateinit var dict: ZhuyinDict

        @BeforeClass
        @JvmStatic
        fun load() {
            val t = System.currentTimeMillis()
            val boosts = ZhuyinDict.parseBoosts(File("src/main/assets/boost.txt").readText())
            dict = File("src/main/assets/zhuyin.dict").inputStream().use { ZhuyinDict.load(it, boosts) }
            println("dict loaded: ${dict.size} entries in ${System.currentTimeMillis() - t} ms")
        }
    }

    private fun engine() = ZhuyinEngine(dict, UserScores(null))

    /** 模擬打字：空白鍵 = 一聲 */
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

    private fun convert(keys: String) = engine().type(keys).commitAll()

    @Test fun singleChar() = assertEquals("你", convert("ㄋㄧˇ"))

    /**
     * 卡頓紀錄抓到的：打字時第一次判斷「注音能不能接成一個音」要先整理整份詞庫（手機上卡了 0.66 秒）。
     * 現在載入詞庫（在背景）時就整理好，打字時只是查表。
     */
    @Test fun syllablePrefixReadyAfterLoad() {
        val d = File("src/main/assets/zhuyin.dict").inputStream().use { ZhuyinDict.load(it) }
        val t0 = System.nanoTime()
        val yes = d.isSyllablePrefix("ㄋㄧ")
        val ms = (System.nanoTime() - t0) / 1e6
        println("first isSyllablePrefix: $ms ms")
        assertTrue(yes)
        assertTrue(d.isSyllablePrefix("ㄋ"))
        assertTrue(d.isSyllablePrefix("ㄦ"))
        assertTrue(!d.isSyllablePrefix("ㄋㄧㄦ"))
        assertTrue("第一次查要很快（$ms ms）", ms < 20)
        assertEquals(setOf("ㄋ", "ㄋㄧ", "ㄏ", "ㄏㄠ"), ZhuyinDict.prefixesOf(listOf("ㄋㄧˇ ㄏㄠˇ", "ㄋㄧ")))
    }

    @Test fun phrase() = assertEquals("你好", convert("ㄋㄧˇㄏㄠˇ"))

    @Test fun firstToneWithSpace() = assertEquals("今天", convert("ㄐㄧㄣ ㄊㄧㄢ "))

    @Test fun sentence() = assertEquals("今天天氣很好", convert("ㄐㄧㄣ ㄊㄧㄢ ㄊㄧㄢ ㄑㄧˋㄏㄣˇㄏㄠˇ"))

    @Test fun sentence2() = assertEquals("我們去看電影", convert("ㄨㄛˇㄇㄣ˙ㄑㄩˋㄎㄢˋㄉㄧㄢˋㄧㄥˇ"))

    @Test fun withoutTones() = assertEquals("你好", convert("ㄋㄧㄏㄠ"))

    @Test fun withoutTonesSentence() = assertEquals("我們去看電影", convert("ㄨㄛㄇㄣㄑㄩㄎㄢㄉㄧㄢㄧㄥ"))

    @Test fun abbreviation() {
        // 有口語加分表，ㄒㄒ 第一個就是「謝謝」
        val c = engine().type("ㄒㄒ").candidates().map { it.text }
        assertEquals("謝謝", c[0])
        assertTrue("學校 still offered: ${c.take(10)}", "學校" in c.take(10))
    }

    @Test fun colloquialParticle() = assertEquals("你好嗎", convert("ㄋㄧㄏㄠㄇㄚ"))

    @Test fun goodNightWithoutTones() = assertEquals("晚安", convert("ㄨㄢㄢ"))

    @Test fun sentenceStillWorksWithBoosts() = assertEquals("今天天氣很好", convert("ㄐㄧㄣ ㄊㄧㄢ ㄊㄧㄢ ㄑㄧˋㄏㄣˇㄏㄠˇ"))

    @Test fun composingShowsChineseAndRawCurrent() {
        val e = engine().type("ㄋㄧˇㄏㄠ")
        assertEquals("你ㄏㄠ", e.composingText())
    }

    @Test fun backspaceReopensLastSyllable() {
        val e = engine().type("ㄋㄧˇㄏㄠˇ")
        e.backspace() // 拿掉 ˇ
        assertEquals("你ㄏㄠ", e.composingText())
        e.backspace() // 拿掉 ㄠ
        assertEquals("你ㄏ", e.composingText())
    }

    @Test fun candidatesStartWithSentenceThenPhrases() {
        val c = engine().type("ㄐㄧㄣ ㄊㄧㄢ ㄊㄧㄢ ㄑㄧˋ").candidates().map { it.text }
        assertEquals("今天天氣", c[0])
        assertTrue("今天 should be offered: $c", "今天" in c.take(10))
        assertTrue("今 should be offered", "今" in c)
    }

    @Test fun selectingPartialKeepsItUntilEverythingIsChosen() {
        val e = engine().type("ㄐㄧㄣ ㄊㄧㄢ ㄊㄧㄢ ㄑㄧˋ")
        // 先選「今天」：還不送出，留在組字區
        assertEquals("", e.select(e.candidates().first { it.text == "今天" }))
        assertEquals("今天天氣", e.composingText())
        assertEquals("今天ㄊㄧㄢ ㄑㄧˋ", e.readingText())
        // 選字列只剩後面的
        assertEquals("天氣", e.candidates()[0].text)
        // 後面也選完：一起送出
        assertEquals("今天天氣", e.select(e.candidates().first { it.text == "天氣" }))
        assertTrue(e.isEmpty)
    }

    @Test fun backspaceFirstTurnsChosenWordsBackIntoZhuyin() {
        val e = engine().type("ㄐㄧㄣ ㄊㄧㄢ ㄊㄧㄢ ㄑㄧˋ")
        e.select(e.candidates().first { it.text == "今" })
        e.select(e.candidates().first { it.text == "天" })
        assertEquals("今天ㄊㄧㄢ ㄑㄧˋ", e.readingText())
        e.backspace() // 「天」退回成注音
        assertEquals("今ㄊㄧㄢ ㄊㄧㄢ ㄑㄧˋ", e.readingText())
        e.backspace() // 「今」退回成注音
        assertEquals("ㄐㄧㄣ ㄊㄧㄢ ㄊㄧㄢ ㄑㄧˋ", e.readingText())
        e.backspace() // 沒有選好的字了：刪最後一個注音（拿掉聲調）
        assertEquals("ㄐㄧㄣ ㄊㄧㄢ ㄊㄧㄢ ㄑㄧ", e.readingText())
    }

    @Test fun enterCommitsChosenAndConvertedTogether() {
        val e = engine().type("ㄐㄧㄣ ㄊㄧㄢ ㄊㄧㄢ ㄑㄧˋ")
        e.select(e.candidates().first { it.text == "金" })
        assertEquals("金天天氣", e.commitAll())
        assertTrue(e.isEmpty)
    }

    @Test fun learningMovesPickedCandidateUp() {
        val e = engine().type("ㄋㄧˇ")
        val first = e.candidates()[0].text
        val other = e.candidates().first { it.text != first && it.text == "妳" }
        e.select(other)
        e.type("ㄋㄧˇ")
        e.select(e.candidates().first { it.text == "妳" })
        assertEquals("妳", engine().let { it }.let { e.type("ㄋㄧˇ"); e.candidates()[0].text })
    }

    // ---------- 記憶選字 ----------

    @Test fun onePickIsEnoughToBecomeFirst() {
        val e = engine()
        e.type("ㄋㄧˇ")
        assertTrue(e.candidates()[0].text != "擬")
        e.select(e.candidates().first { it.text == "擬" })
        e.type("ㄋㄧˇ")
        assertEquals("擬", e.candidates()[0].text)
    }

    @Test fun acceptingTheDefaultDoesNotChangeRanking() {
        val e = engine()
        repeat(5) { e.type("ㄋㄧˇ"); e.commitAll() }
        e.type("ㄋㄧˇ")
        e.select(e.candidates().first { it.text == "妳" })
        e.type("ㄋㄧˇ")
        assertEquals("妳", e.candidates()[0].text)
    }

    @Test fun picksInARowBecomeAPhrase() {
        val e = engine()
        e.type("ㄋㄧˇㄏㄠˇ")
        e.select(e.candidates().first { it.text == "妳" })   // 先選「妳」
        e.select(e.candidates().first { it.text == "好" })   // 再選「好」
        assertEquals("妳好", e.type("ㄋㄧˇㄏㄠˇ").commitAll()) // 下次整句就是「妳好」
    }

    @Test fun learnedPhraseWorksInsideASentence() {
        val e = engine()
        e.type("ㄋㄧˇㄏㄠˇ")
        e.select(e.candidates().first { it.text == "妳" })
        e.select(e.candidates().first { it.text == "好" })
        assertEquals("妳好嗎", e.type("ㄋㄧˇㄏㄠˇㄇㄚ˙").commitAll())
    }

    @Test fun memorySurvivesRestart() {
        val f = File.createTempFile("mem", ".txt")
        f.delete()
        val e1 = ZhuyinEngine(dict, UserScores(f))
        e1.type("ㄋㄧˇㄏㄠˇ")
        e1.select(e1.candidates().first { it.text == "妳" })
        e1.select(e1.candidates().first { it.text == "好" })
        val e2 = ZhuyinEngine(dict, UserScores(f))
        assertEquals("妳好", e2.type("ㄋㄧˇㄏㄠˇ").commitAll())
        f.delete()
        ZhuyinEngine(dict, UserScores(null)) // 還原詞庫裡的使用者詞
    }

    @Test fun associated() {
        val a = dict.associated('天')
        assertTrue("天 → 氣/空/下 expected in $a", a.any { it == "氣" || it == "空" || it == "下" })
    }

    /** 不打聲調連著打：「ㄋㄧㄦ」不是一個音，ㄦ 自動變成下一個字 */
    @Test fun tonelessNameWithEr() {
        val e = engine().type("ㄌㄧㄉㄢㄋㄧㄦ")
        assertEquals("ㄌㄧ ㄉㄢ ㄋㄧ ㄦ", e.readingText())
        assertTrue(e.candidates().first().text.endsWith("丹尼爾"))
        e.clear()
        assertEquals("丹尼爾", convert("ㄉㄢㄋㄧㄦ"))
    }

    /** 第一次選了「李」，之後 ㄌㄧㄉㄢㄋㄧㄦ 直接就是「李丹尼爾」 */
    @Test fun tonelessNameLearnsSurname() {
        val e = engine().type("ㄌㄧㄉㄢㄋㄧㄦ")
        e.select(e.candidates().first { it.text == "李" })
        assertEquals("李丹尼爾", e.select(e.candidates().first { it.text == "丹尼爾" }))
        assertEquals("李丹尼爾", e.type("ㄌㄧㄉㄢㄋㄧㄦ").commitAll())
    }

    /**
     * 使用者回報：多按了一個鍵又刪掉，後面打的字被分成兩個（ㄐ、ㄩㄝ → 九月）。
     * 刪掉多打的字之後，前一個沒打完的字要接回來繼續打。
     */
    @Test fun deletingExtraKeyKeepsSyllable() {
        val e = engine().type("ㄐㄉ")
        assertEquals("ㄐ ㄉ", e.readingText())
        e.backspace()
        e.type("ㄩㄝ")
        assertEquals("ㄐㄩㄝ", e.readingText())
        assertTrue(e.candidates().take(5).map { it.text }.any { it == "覺" || it == "決" })
        // 先選字、退回注音之後也一樣
        val f = engine().type("ㄐㄩㄝㄉㄧㄥ")
        f.select(f.candidates().first { it.length == 1 })
        f.backspace() // 選好的字退回注音
        f.type("ㄐ"); f.backspace() // 多按一個鍵又刪掉
        assertEquals("ㄐㄩㄝ ㄉㄧㄥ", f.readingText())
    }
}
