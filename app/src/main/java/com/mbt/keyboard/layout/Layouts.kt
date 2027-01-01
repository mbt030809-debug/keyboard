package com.mbt.keyboard.layout

/** 자판 정의 (데이터 기반). 새 자판은 여기에 행 목록만 추가하면 된다. */
object Layouts {
    /** 한글 두벌식 */
    const val KO = "ko"
    /** 한글 단모음 (자음 + 단모음 8개, 연타로 쌍자음·ㅑㅕㅛㅠ) */
    const val KOS = "kos"
    const val EN = "en"

    /** 글자 줄이 시작되는 행 번호 (맨 위 한 줄은 [전체 복사 붙임 1~0]) */
    const val LETTER_ROW_START = 1

    /**
     * 쌍으로 입력되는 기호. 입력 후 커서가 두 글자 사이에 놓인다. (예: "()" → (|))
     */
    val PAIRS = setOf("()", "[]", "{}", "<>", "\"\"", "''")

    /**
     * 꾹 누르기 기호 묶음 (총 26개). 실제 키 배치는 아래 [wideRow1Groups]~[wideRow3Groups] 및
     * [singleRow1Groups]~[singleRow3Groups]에서 PC 키보드 위치에 가깝게 지정한다.
     * 각 묶음의 첫 항목이 기본값(꾹 누르고 그대로 떼면 입력), 나머지는 밀어서 선택.
     * 괄호·따옴표는 쌍이 기본이며, 숫자는 맨 윗줄에 있으므로 제외한다.
     */
    val SYMBOL_GROUPS: List<List<String>> = listOf(
        listOf("()", "(", ")"),
        listOf("[]", "[", "]"),
        listOf("{}", "{", "}"),
        listOf("<>", "<", ">"),
        listOf("\"\"", "\"", "''", "'"),
        listOf("^"),
        listOf("~"),
        listOf("→", "←", "↑", "↓", "↗", "↖", "↘", "↙"),   // 대각선 화살표도 (모아키 제스처 설명 등)
        listOf("#"),
        listOf("&"),
        listOf("%", "°"),
        listOf("+", "=", "±"),             // ± 는 + 의 하위 후보
        listOf("*", "×"),
        listOf(":", ";"),
        listOf("/", "|", "\\"),             // | \ 는 / 의 하위 후보
        listOf("❤\uFE0F", "♡", "💕", "💖", "💙", "💔"),   // 하트 6개 (한 줄 말풍선)
        listOf("$", "₩", "€", "£", "¥"),   // 금액 단위는 $ 의 하위 후보
        listOf("`"),
        listOf("@", "@naver.com", "@gmail.com"),   // 이메일 주소 뒷부분 (예: id@naver.com)
        listOf("-", "_", "—"),            // _ 는 - 의 하위 후보
        listOf("!"),
        listOf("?"),
        // 이하 4개는 두벌식·영어(글자 키 26개)의 보조 키에 두고, 단모음(22키)에서는 비슷한 키의 하위 후보로 병합한다
        listOf("★", "☆"),
        listOf("■", "□", "◆", "◇", "▶"),   // 문서 글머리 기호
        listOf("※"),
        listOf("♪", "♩", "♫", "♬", "🎵", "🎶"),   // 음표
    )

    private val symbolGroupByPrimary: Map<String, List<String>> = SYMBOL_GROUPS.associateBy { it[0] }
    private val EXTRA_GROUPS = SYMBOL_GROUPS.subList(22, 26)

    private fun groups(vararg primaries: String): List<List<String>> =
        primaries.map { symbolGroupByPrimary.getValue(it) }

    /**
     * 단모음(22키)에는 보조 4키 자리가 없으니 기존 규칙대로 비슷한 키의 하위 후보로 병합한다:
     * ~ → 음표, ^ → 글머리 기호(■ □ ◆ ◇ ▶), * → ※ ★ ☆
     */
    private fun foldForSingle(list: List<List<String>>) = list.map {
        when (it[0]) {
            "~" -> it + EXTRA_GROUPS[3]
            "^" -> it + EXTRA_GROUPS[1]
            "*" -> it + EXTRA_GROUPS[2] + EXTRA_GROUPS[0]
            else -> it
        }
    }

    // PC 키보드 위치 기준 재배치 (기존 26개 특문 유지, 숫자 키 1~0 미배치)
    // 1줄: 숫자줄 1~0 아래 순서 (! @ # $ % ^ & * () [])
    // 2줄: 좌측 ~ ` - + · 중앙 ■ ※ · 우측 {} : ""
    // 3줄: 좌측 ★ ♪ ❤️ → · 우측 <> / ?
    private val wideRow1Groups = groups("!", "@", "#", "$", "%", "^", "&", "*", "()", "[]")
    private val wideRow2Groups = groups("~", "`", "-", "+", "■", "※", "{}", ":", "\"\"")
    private val wideRow3Groups = groups("★", "♪", "❤\uFE0F", "→", "<>", "/", "?")

    private val singleRow1Groups = foldForSingle(groups("!", "@", "#", "$", "%", "^", "()", "[]"))
    private val singleRow2Groups = foldForSingle(groups("~", "`", "-", "+", "&", "{}", ":", "\"\""))
    private val singleRow3Groups = foldForSingle(groups("*", "❤\uFE0F", "→", "<>", "/", "?"))

    private fun spacer(w: Float) = Key(label = "", type = KeyType.SPACER, weight = w)

    private val shift = Key("⇧", KeyType.SHIFT, weight = 1.5f)

    /** 맨 윗줄 한 줄 (13칸, 모두 같은 폭): 전체 · 복사 · 붙임 + 숫자 1~0 */
    private val numberRow = listOf(
        Key("전체", KeyType.SELECT_ALL),
        Key("복사", KeyType.COPY),
        Key("붙임", KeyType.PASTE),
    ) + "1234567890".map { Key(it.toString()) }

    /** 맨 윗줄(전체·복사·붙임·숫자)은 낮게 */
    private val rowHeights = listOf(0.8f, 1f, 1f, 1f, 1f)

    /** 엔터 키 폭: 예전 1.3의 1.25배 (작다는 의견). 줄 전체 10칸에서 늘어난 만큼 스페이스가 줄어든다 */
    private const val ENTER_WEIGHT = 1.3f * 1.25f

    /** 녹음(음성인식)은 맨 왼쪽(이모지 왼쪽)이라 스페이스 주변을 거치적거리지 않는다. 🎤·마침표·쉼표는 같은 폭(1칸). 폭 합계 10 */
    private fun bottom() = listOf(
        Key("🎤", KeyType.VOICE, weight = 1.0f),
        Key("😊", KeyType.EMOJI, weight = 1.0f),
        Key(",", hints = listOf("'", "\"")),
        Key("", KeyType.SPACE, output = " ", weight = 10f - 1.0f - 1.0f - 1.0f - 1.0f - ENTER_WEIGHT),
        Key(".", hints = listOf("…", ".com", "·")),   // · 는 . 의 하위 후보
        Key("⏎", KeyType.ENTER, weight = ENTER_WEIGHT),
    )

    /**
     * 단모음 자판의 쉬프트·지우기 (ㅋㅌㅊㅍㅜㅡ 줄의 양 끝).
     * - 지우기는 1.25칸 (예전 1.5칸과 일반 키 1칸의 중간), 줄의 오른쪽 끝
     * - 쉬프트는 1칸보다 작게 0.75칸
     * - 그 사이 글자 6개는 남는 폭을 똑같이 나눠 가진다. 줄 전체 8칸을 유지하므로 위 줄들과 오른쪽 끝이 맞고,
     *   이 폭 구성에서는 글자 키가 정확히 1칸이라 위 줄 키들과 폭도 같다
     * 쉬프트: 쌍자음·ㅑㅕㅛㅠ·ㅒㅖ
     */
    private const val SHIFT_NARROW = 0.75f
    private const val BACKSPACE_WEIGHT = 1.3f
    private const val SINGLE_ROW_TOTAL = 8f
    private val shiftNarrow = Key("⇧", KeyType.SHIFT, weight = SHIFT_NARROW)
    private val backspaceMid = Key("⌫", KeyType.BACKSPACE, weight = BACKSPACE_WEIGHT)
    private val singleRowLetterWeight = (SINGLE_ROW_TOTAL - SHIFT_NARROW - BACKSPACE_WEIGHT) / 6f

    /**
     * 두벌식·영어의 마지막 글자 줄: 쉬프트 1.5 + 글자 7개 + 지우기 1.25 = 10칸 (다른 줄과 같은 전체 폭).
     * 지우기를 1.25칸으로 줄이고 남는 폭은 글자 7개가 똑같이 나눠 가진다.
     */
   private const val WIDE_BACKSPACE_WEIGHT = 1.5f
   private val backspaceWide = Key("⌫", KeyType.BACKSPACE, weight = WIDE_BACKSPACE_WEIGHT)
    private val wideRowLetterWeight = (10f - 1.5f - WIDE_BACKSPACE_WEIGHT) / 7f

    /**
     * 글자 줄 생성.
     * @param shifted 쉬프트 상태 글자 (없으면 null)
     * @param groups 키마다 꾹 누르기 기호 묶음 (글자 개수와 같아야 한다)
     */
    private fun letters(chars: List<String>, shifted: List<String?>, groups: List<List<String>>, weight: Float = 1f): List<Key> {
        require(groups.size == chars.size) { "기호 묶음 ${groups.size}개 != 글자 ${chars.size}개" }
        return chars.mapIndexed { i, c -> Key(label = c, shifted = shifted[i], hints = groups[i], weight = weight) }
    }

    /** 한글 두벌식. 쉬프트: ㅃㅉㄸㄲㅆ ㅒ ㅖ */
    val korean = KeyboardLayout(
        KO, "한글",
        listOf(
            numberRow,
            letters(
                listOf("ㅂ", "ㅈ", "ㄷ", "ㄱ", "ㅅ", "ㅛ", "ㅕ", "ㅑ", "ㅐ", "ㅔ"),
                listOf("ㅃ", "ㅉ", "ㄸ", "ㄲ", "ㅆ", null, null, null, "ㅒ", "ㅖ"),
                wideRow1Groups,
            ),
            listOf(spacer(0.5f)) +
                letters(
                    listOf("ㅁ", "ㄴ", "ㅇ", "ㄹ", "ㅎ", "ㅗ", "ㅓ", "ㅏ", "ㅣ"),
                    List(9) { null },
                    wideRow2Groups,
                ) + spacer(0.5f),
            listOf(shift) +
                letters(
                    listOf("ㅋ", "ㅌ", "ㅊ", "ㅍ", "ㅠ", "ㅜ", "ㅡ"),
                    List(7) { null },
                    wideRow3Groups,
                    weight = wideRowLetterWeight,
                ) + backspaceWide,
            bottom(),
        ),
        rowHeights,
        hangul = true,
        // 나눠쓰기: 왼쪽=자음, 오른쪽=모음. 마지막 글자 줄은 ⇧ㅋㅌㅊㅍ | ㅠㅜㅡ⌫ (ㅠ는 모음이라 오른쪽)
        splitAt = listOf(null, null, null, 5, null),
    )

    /**
     * 한글 단모음. 자음 + 단모음(ㅏㅓㅗㅜㅡㅣㅐㅔ) 8개만 배치하고
     * 같은 키를 연달아 두 번 치거나 쉬프트를 누르면 ㄱ→ㄲ, ㅏ→ㅑ 처럼 바뀐다.
     * 꾹 누르기는 기호.
     */
    val koreanSingle = KeyboardLayout(
        KOS, "한글 단모음",
        listOf(
            numberRow,
            // 쉬프트: 쌍자음(ㅃㅉㄸㄲㅆ), 쌍모음(ㅛ ㅒ ㅖ ㅕ ㅑ ㅠ)
            letters(
                listOf("ㅂ", "ㅈ", "ㄷ", "ㄱ", "ㅅ", "ㅗ", "ㅐ", "ㅔ"),
                listOf("ㅃ", "ㅉ", "ㄸ", "ㄲ", "ㅆ", "ㅛ", "ㅒ", "ㅖ"),
                singleRow1Groups,
            ),
            letters(
                listOf("ㅁ", "ㄴ", "ㅇ", "ㄹ", "ㅎ", "ㅓ", "ㅏ", "ㅣ"),
                listOf(null, null, null, null, null, "ㅕ", "ㅑ", null),
                singleRow2Groups,
            ),
            // 쉬프트는 이 줄의 맨 왼쪽 (예전 하단 왼쪽에서 한 줄 위로)
            listOf(shiftNarrow) +
                letters(
                    listOf("ㅋ", "ㅌ", "ㅊ", "ㅍ", "ㅜ", "ㅡ"),
                    listOf(null, null, null, null, "ㅠ", null),
                    singleRow3Groups,
                    weight = singleRowLetterWeight,
                ) + backspaceMid,
            bottom(),
        ),
        rowHeights,
        hangul = true,
        doubleTap = true,
        // 나눠쓰기: 왼쪽=자음(ㅂㅈㄷㄱㅅ / ㅁㄴㅇㄹㅎ / ㅋㅌㅊㅍ), 오른쪽=모음(ㅗㅐㅔ / ㅓㅏㅣ / ㅜㅡ⌫)
        // 3번째 줄은 맨 앞의 쉬프트가 왼쪽 묶음에 들어가므로 5개 (⇧ㅋㅌㅊㅍ | ㅜㅡ⌫)
        // 맨 윗줄은 전체·복사·붙임 + 1~5 | 6~0
        splitAt = listOf(8, 5, 5, 5, null),
    )

    val english = KeyboardLayout(
        EN, "English",
        listOf(
            numberRow,
            letters("qwertyuiop".map { it.toString() }, "qwertyuiop".map { it.uppercase() }, wideRow1Groups),
            listOf(spacer(0.5f)) +
                letters("asdfghjkl".map { it.toString() }, "asdfghjkl".map { it.uppercase() }, wideRow2Groups) +
                spacer(0.5f),
            listOf(shift) +
                letters(
                    "zxcvbnm".map { it.toString() }, "zxcvbnm".map { it.uppercase() }, wideRow3Groups,
                    weight = wideRowLetterWeight,
                ) + backspaceWide,
            bottom(),
        ),
        rowHeights,
        // 마지막 글자 줄: ⇧zxcv | bnm⌫  (b는 오른쪽으로)
        splitAt = listOf(null, null, null, 5, null),
    )

    /** 모아키 자판 (한글 자판 선택지) */
    const val MOA = "moa"

    private fun moaSymbol(c: String, hints: List<String> = emptyList()) = Key(c, hints = hints)

    /** 모아키의 자음 키: 같은 자음의 꾹 누르기 기호는 단모음과 똑같이 둔다 (일관성) */
    private fun moaConsonant(c: String) =
        Key(c, hints = koreanSingle.rows.flatten().firstOrNull { it.label == c && it.type == KeyType.CHAR }?.hints.orEmpty())

    /** 모아키 쌍자음 키: ~ ^ ; : 는 꾹 누르면 나온다 (왼쪽 기호 줄을 없앤 대신) */
    private fun moaDouble(c: String, hint: String) = Key(c, hints = listOf(hint))

    /**
     * 한글 모아키. 삼성 모아키 배열: 윗줄 쌍자음(ㅃㅉㄸㄲㅆ), 그 아래 ㅂㅈㄷㄱㅅ / ㅁㄴㅇㄹㅎ / ㅋㅌㅊㅍ, 오른쪽에 ! ? .
     * 왼쪽 세로 띠에 숫자 2열(1 2 / 3 4 / … / 9 0), 맨 아래 가로줄에 전체·복사·붙임·🎤·😊·,·스페이스·⏎.
     * ~ ^ ; : 는 쌍자음 키(ㅃ ㅉ ㄸ ㄲ)를 꾹 누르면 나온다.
     * 자음 키를 누른 채 긋기: → ㅏ, ← ㅓ, ↑ ㅗ, ↓ ㅜ, 위 대각선 ㅣ, 아래 대각선 ㅡ, 꺾어 긋기로 겹모음 ([MoakiGesture]).
     */
    val moaki: KeyboardLayout by lazy {
        KeyboardLayout(
            MOA, "모아키",
            listOf(
                listOf(moaDouble("ㅃ", "~"), moaDouble("ㅉ", "^"), moaDouble("ㄸ", ";"), moaDouble("ㄲ", ":"), Key("ㅆ")) + moaSymbol("!"),
                "ㅂㅈㄷㄱㅅ".map { moaConsonant(it.toString()) } + moaSymbol("?"),
                "ㅁㄴㅇㄹㅎ".map { moaConsonant(it.toString()) } + moaSymbol(".", listOf("…", ".com", "·")),
                "ㅋㅌㅊㅍ".map { moaConsonant(it.toString()) } + Key("⌫", KeyType.BACKSPACE, weight = 2f),
                listOf(
                    Key("전체", KeyType.SELECT_ALL),
                    Key("복사", KeyType.COPY),
                    Key("붙임", KeyType.PASTE),
                    Key("🎤", KeyType.VOICE),
                    Key("😊", KeyType.EMOJI),
                    Key(",", hints = listOf("'", "\"")),
                    Key("", KeyType.SPACE, output = " ", weight = 2.6f),
                    Key("⏎", KeyType.ENTER, weight = 1.3f),
                ),
            ),
            List(5) { 1f },
            hangul = true,
            splittable = false,
            moaki = true,
            sideKeys = "1234567890".map { Key(it.toString()) },
        )
    }

    /** 숫자 입력칸(숫자·날짜) 전용 키패드 */
    const val NUM = "num"
    /** 전화번호 입력칸 전용 키패드 */
    const val PHONE = "phone"

    private val padRowHeights = List(4) { 1f }

    /** 숫자 키패드: 1~9, 0, 소수점·쉼표·부호, 지우기, 엔터, 글자 자판 복귀(ABC) */
    val numberPad = KeyboardLayout(
        NUM, "숫자",
        listOf(
            listOf(Key("1"), Key("2"), Key("3"), Key("⌫", KeyType.BACKSPACE)),
            listOf(Key("4"), Key("5"), Key("6"), Key(".", hints = listOf("/", ":"))),
            listOf(Key("7"), Key("8"), Key("9"), Key("-")),
            listOf(Key("ABC", KeyType.LETTERS), Key("0", hints = listOf("+")), Key(","), Key("⏎", KeyType.ENTER)),
        ),
        padRowHeights,
        splittable = false,
    )

    /** 전화번호 키패드: 1~9, 0(꾹 누르면 +), * # -, 지우기, 엔터, 글자 자판 복귀 */
    val phonePad = KeyboardLayout(
        PHONE, "전화번호",
        listOf(
            listOf(Key("1"), Key("2"), Key("3"), Key("⌫", KeyType.BACKSPACE)),
            listOf(Key("4"), Key("5"), Key("6"), Key("-", hints = listOf("(", ")"))),
            listOf(Key("7"), Key("8"), Key("9"), Key("*")),
            listOf(Key("ABC", KeyType.LETTERS), Key("0", hints = listOf("+")), Key("#"), Key("⏎", KeyType.ENTER)),
        ),
        padRowHeights,
        splittable = false,
    )

    /** 글자 자판 (한글 단모음·두벌식·영어). 한/영 전환 대상이 되는 것들 */
    val all = listOf(koreanSingle, korean, english)

    /** 입력칸 종류에 따라 자동으로 뜨는 키패드 */
    val pads = listOf(numberPad, phonePad)

    /** 키를 누를 때마다 불리므로 목록을 매번 합치지 않고 한 번 만든 표에서 찾는다 */
    private val byIdTable by lazy { (all + pads + moaki).associateBy { it.id } }

    fun byId(id: String) = byIdTable[id] ?: throw NoSuchElementException("layout $id")

    fun isPad(id: String) = id == NUM || id == PHONE
}
