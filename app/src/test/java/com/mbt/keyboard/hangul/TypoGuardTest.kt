package com.mbt.keyboard.hangul

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TypoGuardTest {

    private fun composer(jamo: String) = HangulComposer().also { c -> jamo.forEach { c.input(it) } }

    private fun pred(before: String, j: Char, dbl: Boolean = false) =
        TypoGuard.hints(composer(before), j, dbl) and TypoGuard.PRED != 0

    private fun bad(before: String, j: Char) =
        TypoGuard.hints(composer(before), j, false) and TypoGuard.BAD != 0

    @Test fun predictsConsonantAtStart() {
        assertTrue(pred("", 'ㄱ'))
        assertFalse(pred("", 'ㅏ'))
    }

    @Test fun predictsVowelAfterLoneConsonant() {
        assertTrue(pred("ㄱ", 'ㅏ'))
        assertFalse(pred("ㄱ", 'ㄴ'))
    }

    @Test fun predictsFinalOrCompoundVowelAfterOpenSyllable() {
        assertTrue(pred("ㄱㅏ", 'ㄴ'))
        assertTrue(pred("ㄱㅗ", 'ㅏ'))   // 과
        assertFalse(pred("ㄱㅏ", 'ㅓ'))
        assertFalse(pred("ㄱㅏㄴ", 'ㄱ'))  // 받침 뒤는 예측 없음
    }

    @Test fun doubleTapIsPredicted() {
        assertTrue(pred("ㄱㅏ", 'ㅏ', dbl = true))
    }

    @Test fun flagsMissingVowel() {
        assertTrue(bad("ㄱ", 'ㅎ'))
        assertFalse(bad("ㅋ", 'ㅋ'))      // ㅋㅋ
        assertFalse(bad("ㄱ", 'ㅏ'))
        assertFalse(bad("ㄱㅏ", 'ㄴ'))
    }

    @Test fun flagsLoneVowel() {
        assertTrue(bad("ㄱㅏ", 'ㅓ'))     // 가 + ㅓ
        assertTrue(bad("", 'ㅏ'))
        assertFalse(bad("", 'ㅜ'))         // ㅜㅜ
        assertFalse(bad("ㅠ", 'ㅠ'))
        assertFalse(bad("ㄱㅏㄴ", 'ㅏ'))  // 받침이 다음 글자로 넘어감 (가나)
    }

    @Test fun doesNotChangeComposer() {
        val c = composer("ㄱㅏ")
        TypoGuard.hints(c, 'ㄴ', false)
        TypoGuard.hints(c, 'ㅓ', false)
        assertEquals("ㄱㅏ", c.pending)
        assertEquals("가", c.composing)
    }
}
