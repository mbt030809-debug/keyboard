package com.mbt.keyboard.hangul

/**
 * 오타 줄이기 판단 (② 한글 조합 규칙 검사 + ① 예측). 안드로이드와 상관없는 순수 로직.
 *
 * 키 경계 근처를 눌렀을 때 [com.mbt.keyboard.ime.KeyboardView]가 후보 키마다 이 값을 물어보고
 * 거리 점수(③)에 더해 가장 그럴듯한 키를 고른다.
 * - [PRED]: 지금 조합 상태에서 다음에 올 만한 키 (자음 차례·모음 차례·받침/겹모음 차례, 연타)
 * - [BAD]: 치면 한글 규칙상 어색해지는 키 (모음 빠짐: ㄱ 뒤에 다른 자음 / 홀로 남는 모음)
 */
object TypoGuard {
    const val PRED = 1
    const val BAD = 2

    /** 홀로 쳐도 자연스러운 모음 (ㅜㅜ, ㅠㅠ, ㅡㅡ) */
    private const val EMOTI = "ㅜㅠㅡ"

    /**
     * @param composer 지금 조합 상태 (바뀌지 않는다)
     * @param jamo 이 키가 입력할 자모
     * @param doubleTap 이 키를 치면 연타 변환(ㄱ→ㄲ)이 되는가
     */
    fun hints(composer: HangulComposer, jamo: Char, doubleTap: Boolean): Int {
        var flags = 0
        if (predicted(composer, jamo, doubleTap)) flags = flags or PRED
        if (!doubleTap && suspicious(composer, jamo)) flags = flags or BAD
        return flags
    }

    internal fun predicted(composer: HangulComposer, jamo: Char, doubleTap: Boolean): Boolean {
        if (doubleTap) return true
        val before = composer.pending
        if (before.isEmpty()) return Jamo.isConsonant(jamo)                       // 자음 차례
        if (before.length == 1 && Jamo.isConsonant(before[0])) return Jamo.isVowel(jamo)  // 모음 차례
        val c = composer.composing
        if (c.length != 1 || c[0] !in '가'..'힣') return false
        val code = c[0] - '가'
        if (code % 28 != 0) return false                                          // 받침이 이미 있음
        if (Jamo.isConsonant(jamo)) return true                                   // 받침 차례
        val jung = Jamo.JUNG[(code / 28) % 21]
        return Jamo.JUNG_COMBO["" + jung + jamo] != null                          // 겹모음 차례
    }

    internal fun suspicious(composer: HangulComposer, jamo: Char): Boolean {
        val before = composer.pending
        val sim = composer.copy()
        val out = sim.input(jamo)
        // 모음 빠짐: 자음 하나 뒤에 다른 자음 (ㄱ+ㅎ). ㅋㅋ·ㅎㅎ 같은 반복은 제외
        if (Jamo.isConsonant(jamo) && before.length == 1 && Jamo.isConsonant(before[0]) &&
            before[0] != jamo && out.committed.isNotEmpty()
        ) return true
        // 홀로 남는 모음 (ㅜㅜ·ㅠㅠ·ㅡㅡ는 제외)
        val after = sim.pending
        if (after.isEmpty() || !Jamo.isVowel(after[0])) return false
        return !after.all { it in EMOTI }
    }
}
