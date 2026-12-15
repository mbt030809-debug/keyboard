package com.mbt.keyboard.ime

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Path
import android.graphics.Shader
import android.graphics.Paint
import android.graphics.PointF
import android.graphics.Rect
import android.graphics.RectF
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.TextPaint
import android.text.TextUtils
import android.util.SparseArray
import android.view.MotionEvent
import android.view.View
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.mbt.keyboard.hangul.Jamo
import com.mbt.keyboard.hangul.TypoGuard
import com.mbt.keyboard.layout.Key
import com.mbt.keyboard.layout.KeyType
import com.mbt.keyboard.layout.KeyboardLayout
import com.mbt.keyboard.layout.Layouts
import com.mbt.keyboard.layout.Split
import com.mbt.keyboard.settings.Timing
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

enum class ShiftState { OFF, ON, LOCK }

/**
 * 키 둘레 여백(키보드 바깥 프레임)과 키 사이 간격. 단위 dp.
 * 기본값은 예전 고정값(둘레 4dp, 키 사이 6dp)과 같다.
 */
data class KeyboardFrame(
    val leftDp: Int = 4,
    val topDp: Int = 4,
    val rightDp: Int = 4,
    val bottomDp: Int = 4,
    val keyGapDp: Int = 6,
    /** 줄과 줄 사이 세로 여백. 넓혀도 키 크기는 그대로고 키보드가 그만큼 세로로 길어진다 */
    val rowGapDp: Int = 6,
    /** 맨 윗줄(전체·복사·붙임·숫자) 키 높이: 일반 키 높이 대비 배율 (기본 0.8) */
    val numberRowScale: Float = 0.8f,
    /** 숫자 줄과 그 아래 첫 글자 줄 사이 세로 여백 (키 크기는 그대로) */
    val numberGapDp: Int = 6,
    /** 숫자 줄과 글자 줄 3개, 줄 4개 각각의 아래 경계를 이만큼(dp) 아래로 옮겨 인식한다. 눈에 보이는 키는 그대로다 */
    val hitShiftDp: List<Int> = listOf(0, 0, 0, 0),
    /** 맨 아래 줄(스페이스바 줄) 키 높이: 일반 줄 대비 배율 (1 = 같음). 전체 크기는 고정이라 다른 줄이 그만큼 줄거나 늘어난다 */
    val spaceRowScale: Float = 1f,
)

/**
 * 자판 데이터를 Canvas로 그리고 터치를 키 이벤트로 변환하는 뷰.
 *
 * 터치는 손가락(pointer)마다 독립적으로 처리한다. 앞 키를 떼기 전에 다음 키를 눌러도(양손·빠른 타자)
 * 입력이 빠지지 않는다.
 *
 * 제스처
 * - 탭: 키 입력 (백스페이스는 누르는 즉시 + 길게 누르면 반복)
 * - 글자 키 꾹: 후보(숫자·특수기호) 말풍선 → 손가락 밀어서 선택, 떼면 입력
 * - 엔터 꾹: 상용문구 목록 → 손가락을 올려 선택, 떼면 입력 (선택 없이 떼면 취소)
 * - 스페이스 좌우 스와이프: 한/영 전환
 */
@SuppressLint("ViewConstructor")
class KeyboardView(context: Context) : View(context) {

    interface Listener {
        fun onKey(key: Key)
        /** 꾹 누르기 팝업에서 선택된 문자열 (특수기호, 상용문구) */
        fun onText(text: String)
        /** 스페이스바 스와이프 */
        fun onSwipeSpace()
        /** 빨콩 좌우 이동: 커서 이동 (음수=왼쪽, 양수=오른쪽, 절댓값=글자 수) */
        fun onCursorMove(steps: Int)
        /** 빨콩 상하 이동: 커서를 줄 단위로 이동 (음수=위, 양수=아래) */
        fun onCursorMoveVertical(steps: Int) {}
        /** 커서 이동 제스처(스와이프)가 끝남 */
        fun onCursorMoveEnd()
        /** 쉬프트 키를 누름(true)/뗌(false). 누른 채로 다른 키를 치면 그 동안만 쉬프트 */
        fun onShiftPress(down: Boolean)
        /** 엔터 꾹 누르기: 상용문구·최근기록 패널 열기 */
        fun onEnterLongPress()
        /** 지우기 키를 왼쪽으로 밀기: 지운 글자 되돌리기 */
        fun onUndoDelete() {}
        /** 모아키: 자음 [key]를 누른 채 모음 [vowel] 방향으로 밀었다 */
        fun onMoaki(key: Key, vowel: Char) {}
    }

    var listener: Listener? = null

    /**
     * 오타 줄이기: 한글 자모 키 [Key]를 지금 치면 그럴듯한지([TypoGuard.PRED]) 어색한지([TypoGuard.BAD]) 알려준다.
     * null이면 예전처럼 줄 경계 + 가장 가까운 키로만 판정한다
     */
    var typoAdvisor: ((Key) -> Int)? = null

    /** 진동 피드백 (키 누를 때, 꾹 누르기, 스와이프) */
    var haptics: Haptics? = null

    /** 키 둘레 여백·키 사이 간격 (크기 조정 설정) */
    var frame: KeyboardFrame = KeyboardFrame()
        set(v) {
            if (field == v) return
            field = v
            computeCells()
            requestLayout()
            invalidate()
        }

    /** 나눠쓰기 틈: 키보드 가로폭 대비 비율 (크기 조정 설정의 "갈라진 정도") */
    var splitGapFraction: Float = 0.18f
        set(v) {
            if (field == v) return
            field = v
            computeCells()
            invalidate()
        }

    /** 키보드 세로 길이 배율 (크기 조정 설정). 1.0 = 기본 */
    var heightScale: Float = 1f
        set(v) {
            if (field == v) return
            field = v
            computeCells()
            requestLayout()
            invalidate()
        }

    /** 키 글자 크기 배율 (1 = 기본) */
    var fontScale: Float = 1f
        set(v) { if (field != v) { field = v; invalidate() } }
    /** 단모음 개선판: ㄱㄷㅂㅅㅈ ㅏㅓㅗㅜㅐㅔ 키를 상하좌우로 밀면 ㄲㄸㅃㅆㅉ ㅑㅕㅛㅠㅒㅖ (연타 변환 대신) */
    var swipeDouble: Boolean = false

    /** 빨콩: 키보드 가운데의 동그란 커서 이동 버튼 (길게 누른 채 밀면 커서 이동) */
    var trackNub: Boolean = false
        set(v) { if (field != v) { field = v; invalidate() } }
    /** 빨콩 속도 방식(조이스틱): true면 빨콩 중심에서 멀수록 커서가 빠르게 연속 이동 (그림은 그대로라 다시 그리지 않는다) */
    var nubVelocity: Boolean = false
    /** 빨콩 커서 감도(%) (커서 이동 속도만 바뀌므로 다시 그리지 않는다) */
    var nubSensPct: Int = 100

    /** 빨콩 위치 보정(dp): 기본 위치에서 옮긴 만큼 (설정의 크기·위치 > 보조키) */
    var nubOffsetXDp: Int = 0
        set(v) { if (field != v) { field = v; invalidate() } }
    var nubOffsetYDp: Int = 0
        set(v) { if (field != v) { field = v; invalidate() } }

    /** 꾹 누르기로 인식하는 시간 (설정 화면에서 변경) */
    var longPressMs: Long = Timing.LONG_PRESS_DEFAULT_MS

    /** 지우기 키를 꾹 누를 때 한 글자씩 지우는 간격 (설정 화면에서 변경) */
    var repeatIntervalMs: Long = Timing.repeatIntervalMs(Timing.REPEAT_CPS_DEFAULT)

    var theme: KeyboardTheme = KeyboardTheme.system(context)
        set(v) { field = v; requestLayout(); invalidate() }

    /**
     * 숫자를 맨 위 줄이 아니라 왼쪽 세로 띠(2열)로 옮긴다 (모아키처럼). 단모음·두벌식·영어에 적용되고,
     * 전체·복사·붙임은 맨 아래 줄로 내려간다. "숫자 줄 크기" 설정은 이때 띠의 가로 길이가 된다.
     */
    var numberLeft: Boolean = false
        set(v) {
            if (field == v) return
            field = v
            dropGestures(); computeCells(); requestLayout(); invalidate()
        }

    /**
     * 전체·복사·붙임을 키보드 위 반투명 탭(FnTab)으로 따로 띄운다. 켜면 숫자 띠가 있는 자판의 맨 아래 줄에서 그 세 키를 뺀다.
     */
    var fnTab: Boolean = false
        set(v) {
            if (field == v) return
            field = v
            dropGestures(); computeCells(); requestLayout(); invalidate()
        }

    /** 지금 자판에 왼쪽 숫자 띠가 있는가 (모아키 또는 숫자 왼쪽 옵션) */
    val hasSideStrip: Boolean get() = effective()?.sideKeys?.isNotEmpty() == true

    /** 숫자가 상단 배치일 때 전복붙+숫자(1~0)를 상단 탭으로 띄우는 자판인가 (단모음·두벌식·영어에서 숫자 좌측 OFF) */
    val hasTopNumberRow: Boolean
        get() {
            val base = keyboardLayout ?: return false
            return !numberLeft && !base.moaki && base.sideKeys.isEmpty() &&
                base.rows.firstOrNull()?.any { it.type == KeyType.SELECT_ALL } == true
        }

    /** 상단 탭(FnTab)에 들어갈 키 목록: 좌측 숫자 띠면 3키(전·복·붙), 상단 숫자면 13키(전·복·붙 + 1~0) */
    fun fnTabKeys(): List<Key> = when {
        hasSideStrip -> listOf(Key("전체", KeyType.SELECT_ALL), Key("복사", KeyType.COPY), Key("붙임", KeyType.PASTE))
        hasTopNumberRow -> keyboardLayout?.rows?.firstOrNull().orEmpty()
        else -> emptyList()
    }

    /** 사용자 지정 특수문자 배치 (키 라벨 -> 꾹 누르기 기호 묶음; 빈 리스트면 기호 제거) */
    var symbolOverrides: Map<String, List<String>> = emptyMap()
        set(v) {
            if (field == v) return
            field = v
            effCacheKey = null
            computeCells()
            invalidate()
        }

    /** 특수문자 드래그앤드롭 중 현재 가리키는 대상 키 강조 */
    var highlightKeyLabel: String? = null
        set(v) {
            if (field != v) {
                field = v
                invalidate()
            }
        }

    /** (x, y) 위치에 특수문자 배치가 가능한 키(문자키·숫자키·,·.)가 있으면 그 라벨을 반환 */
    fun charKeyLabelAt(x: Float, y: Float): String? {
        val c = cells.firstOrNull { it.rect.contains(x, y) } ?: return null
        return if (c.key.type == KeyType.CHAR) c.key.label else null
    }

    /** 현재 자판에 배치된 모든 CHAR 키의 라벨 -> 기호 묶음 맵 */
    fun assignedSymbols(): Map<String, List<String>> {
        val eff = effective() ?: return emptyMap()
        val out = LinkedHashMap<String, List<String>>()
        eff.rows.flatten().forEach { if (it.type == KeyType.CHAR) out[it.label] = it.hints }
        eff.sideKeys.forEach { if (it.type == KeyType.CHAR) out[it.label] = it.hints }
        return out
    }

    private var effCacheKey: Triple<KeyboardLayout?, Boolean, Boolean>? = null
    private var effCache: KeyboardLayout? = null

    /**
     * 실제로 그리는 본판 자판:
     * - [numberLeft]가 켜지면 숫자를 왼쪽 띠로, 전복붙을 맨 아래 줄(또는 상단 탭)로 옮긴 4줄
     * - [numberLeft]가 꺼지면 전복붙+숫자 줄을 상단 탭으로 빼고 문자 3줄 + 하단 1줄 = 동일한 4줄
     */
    private fun effective(): KeyboardLayout? {
        val base = keyboardLayout ?: return null
        val key = Triple(base, numberLeft, fnTab)
        if (effCacheKey == key) return effCache
        val numRow = base.rows.firstOrNull()
        val hasNumRow = !base.moaki && base.sideKeys.isEmpty() && numRow?.any { it.type == KeyType.SELECT_ALL } == true
        val conv = if (!hasNumRow) {
            base
        } else if (numberLeft) {
            val digits = numRow!!.filter { it.type == KeyType.CHAR && it.label.length == 1 && it.label[0].isDigit() }
            val fn = numRow.filter { it.type in FN_TYPES }
            val rows = base.rows.drop(1).toMutableList()
            rows[rows.lastIndex] = fn + rows.last()
            base.copy(rows = rows, rowHeights = List(rows.size) { 1f }, splitAt = base.splitAt.drop(1), sideKeys = digits)
        } else {
            val rows = base.rows.drop(1)
            base.copy(rows = rows, rowHeights = List(rows.size) { 1f }, splitAt = base.splitAt.drop(1))
        }
        val baseEff = if (!fnTab || conv.sideKeys.isEmpty()) conv
        else conv.copy(rows = conv.rows.dropLast(1) + listOf(conv.rows.last().filter { it.type !in FN_TYPES }))
        val eff = if (symbolOverrides.isEmpty()) {
            baseEff
        } else {
            fun applyKey(k: Key): Key = if (k.type == KeyType.CHAR && k.label in symbolOverrides) {
                k.copy(hints = symbolOverrides[k.label].orEmpty())
            } else k
            baseEff.copy(
                rows = baseEff.rows.map { row -> row.map(::applyKey) },
                sideKeys = baseEff.sideKeys.map(::applyKey),
            )
        }
        effCacheKey = key; effCache = eff
        return eff
    }

    var keyboardLayout: KeyboardLayout? = null
        set(v) { field = v; dropGestures(); reloadNubOffset(); computeCells(); requestLayout(); invalidate() }

    /** 쉬프트 상태. 저장해 둔 그림이 쉬프트 상태마다 따로 있어 바꿀 때 전체를 다시 그리지 않는다 */
    var shiftState: ShiftState = ShiftState.OFF
        set(v) { if (field != v) { field = v; redrawPress() } }

    /** 나눠쓰기(갈라진 자판): 폴드를 펼친 넓은 화면에서 가운데를 비우고 양손으로 나눈다 */
    var split: Boolean = false
        set(v) {
            if (field == v) return
            field = v
            dropGestures()
            computeCells()
            invalidate()
        }

    /**
     * 영어 갈라진 자판에서 안쪽 가장자리에 반대편 손의 첫 글자를 한 개씩 복제해 보여준다 (Gboard식).
     * 엄지가 닿기 어려운 가운데 글자(t·y, g·h, b·n)를 양쪽에서 칠 수 있다. 한글 자판은 해당 없음.
     */
    var splitDuplicate: Boolean = false
        set(v) {
            if (field == v) return
            field = v
            dropGestures()
            computeCells()
            invalidate()
        }

    /** 음성인식 듣는 중: 마이크 키를 강조색으로 표시 */
    var voiceListening: Boolean = false
        set(v) { if (field != v) { field = v; invalidate() } }

    private var message: String? = null
    private val clearMessage = Runnable { message = null; redrawPress() }

    /**
     * 키보드 위쪽에 잠깐 결과 문구를 띄운다 (맞춤법 결과, 음성인식 오류 등).
     * 토스트는 키보드에 가리거나 꺼져 있으면 안 보이므로 키보드 안에서 확실히 보여준다.
     */
    fun showMessage(text: String, durationMs: Long = 3500L) {
        message = text
        handler.removeCallbacks(clearMessage)
        handler.postDelayed(clearMessage, durationMs)
        redrawPress()
    }

    private var undoMark = false
    private val clearUndoMark = Runnable { undoMark = false; redrawPress() }

    /** 지운 글자를 되돌렸을 때: 글자 없이 불투명한 ↶ 표시만 잠깐 보여준다 */
    fun showUndoMark(durationMs: Long = UNDO_MARK_MS) {
        undoMark = true
        handler.removeCallbacks(clearUndoMark)
        handler.postDelayed(clearUndoMark, durationMs)
        redrawPress()
    }

    /** [rect]는 터치 판정 영역, [inner]는 그려지는 영역(키 사이 틈 제외, 미리 계산해 그릴 때 객체를 만들지 않음) */
    private class Cell(val key: Key, val rect: RectF, val inner: RectF, val duplicate: Boolean = false) {
        /** 눌림 진행도 0(안 눌림)~1(완전히 눌림): 눌림·뗌 전환을 부드럽게 그리기 위한 값 */
        var press = 0f
    }

    /** 꾹 누르기 팝업(후보 가로 나열). [rects]는 항목별 영역 */
    private class Popup(
        val items: List<String>,
        val rects: List<RectF>,
        var selected: Int,
    )

    /** 손가락 하나의 제스처 상태 */
    private inner class Pointer(val downX: Float, val downY: Float) {
        var cell: Cell? = null
        var popup: Popup? = null
        /** 모아키: 지금 미는 방향이 가리키는 모음 (아직 안 밀었으면 null) */
        var moaVowel: Char? = null
        /** 모아키: 첫 획의 각도 (화면 기준, 아래가 +90°). 안내 칸 강조에 쓴다 */
        var moaDeg = 0f
        /** 모아키 여러 획 제스처: 지금 획의 시작점(a)·가장 먼 점(far), 끝난 획들 */
        var moaInit = false
        var moaAx = 0f; var moaAy = 0f; var moaFx = 0f; var moaFy = 0f
        val moaStrokes = StringBuilder()
        /** 단모음 개선판: 이 키를 밀어서 쌍자음·ㅑㅕㅛㅠ 로 바꿨다 */
        var swipeDoubleDone = false
        /** 빨콩을 눌렀다 (키가 아니라 커서 이동 버튼에서 시작한 터치) */
        var nub = false
        /** 빨콩이 활성화돼 커서 이동 중 */
        var cursorDrag = false
        var dragAnchorX = 0f
        var dragAnchorY = 0f
        var nubAccumX = 0f
        var nubAccumY = 0f
        var nubLastTickMs = 0L
        var lastX = 0f
        var lastY = 0f
        /** 쉬프트 키를 누르고 있음 */
        var shiftHeld = false
        /** 자판이 바뀌는 등으로 손가락을 뗄 때까지 무시 */
        var ignore = false

        val longPress = Runnable {
            if (nub) {
                // 빨콩 꾹: 활성화 → 이후 손가락을 밀면 커서 이동
                cursorDrag = true
                dragAnchorX = lastX
                dragAnchorY = lastY
                if (nubVelocity) {
                    nubAccumX = 0f
                    nubAccumY = 0f
                    nubLastTickMs = SystemClock.uptimeMillis()
                    handler.postDelayed(nubTick, NUB_TICK_MS)
                }
                haptics?.longPress()
                invalidate()
                return@Runnable
            }
            val c = cell ?: return@Runnable
            if (c.key.type == KeyType.ENTER) {
                // 엔터 꾹: 상용문구·최근기록 패널을 연다. 손가락을 뗄 때 엔터가 입력되지 않도록 이 제스처는 무시
                ignore = true
                haptics?.longPress()
                invalidateCell(c)
                listener?.onEnterLongPress()
                return@Runnable
            }
            val pop = buildPopup(c) ?: return@Runnable
            popup = pop
            haptics?.longPress()
            redrawPress()
        }

        val repeat = object : Runnable {
            override fun run() {
                cell?.let { listener?.onKey(it.key) }
                handler.postDelayed(this, repeatIntervalMs)
            }
        }

        val nubTick = object : Runnable {
            override fun run() {
                if (!cursorDrag || !nub || !nubVelocity) return
                val now = SystemClock.uptimeMillis()
                val dt = ((now - nubLastTickMs).coerceIn(1L, 100L)) / 1000f
                nubLastTickMs = now
                tickNubVelocity(this@Pointer, dt)
                handler.postDelayed(this, NUB_TICK_MS)
            }
        }

        fun cancelTimers() {
            handler.removeCallbacks(longPress)
            handler.removeCallbacks(repeat)
            handler.removeCallbacks(nubTick)
        }
    }

    private var cells: List<Cell> = emptyList()
    private var rowCells: List<List<Cell>> = emptyList()
    private val pointers = SparseArray<Pointer>()
    private var rowTops = FloatArray(0)

    /** 왼쪽 세로 띠(모아키 숫자)의 폭과 키들, 띠가 끝나는 y (맨 아래 줄의 윗경계) */
    private var stripPx = 0f
    private var sideCells: List<Cell> = emptyList()
    private var sideBottomPx = 0f
    private var sideTopPx = 0f
    private var sideHalfGapPx = 0f
    private var sidePitchPx = 1f

    /** 터치가 어느 줄인지 가를 때 쓰는 줄 윗경계. 줄별 인식 영역 이동이 반영된다 (눈에 보이는 위치는 [rowTops]) */
    private var hitTops = FloatArray(0)
    /**
     * 본판 첫 줄의 인식 경계 번호 (0=숫자 줄(모아키는 쌍자음 줄), 1=첫 글자 줄). -1이면 경계를 옮길 수 없는 자판.
     * 숫자 왼쪽/상단탭 자판은 본판에 숫자 줄이 없어 첫 글자 줄이 1번이다. 크기 조절 화면도 같은 값을 쓴다
     */
    private val hitShiftFirst: Int
        get() {
            val l = effective() ?: return -1
            if (!(isNumberRow(0) || l.moaki || l.sideKeys.isNotEmpty() || hasTopNumberRow)) return -1
            return if ((l.sideKeys.isNotEmpty() || hasTopNumberRow) && !l.moaki) 1 else 0
        }

    /** 설정 화면 미리보기에서 인식 영역 경계를 점선으로 보여준다 */
    var showHitZones: Boolean = false
        set(v) { field = v; invalidate() }
    private var bottomInset = 0

    /** 하단 내비게이션 바 여백 (이모지 패널이 같은 여백을 쓰도록 공개) */
    val bottomInsetPx: Int get() = bottomInset

    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val handler = Handler(Looper.getMainLooper())
    private val exclusionRects = listOf(Rect(), Rect())

    init {
        // Android 15+ edge-to-edge: 하단 내비게이션 바 영역만큼 여백 확보
        ViewCompat.setOnApplyWindowInsetsListener(this) { _, insets ->
            val b = insets.getInsets(WindowInsetsCompat.Type.systemBars()).bottom
            if (b != bottomInset) { bottomInset = b; requestLayout() }
            insets
        }
    }

    private val rowCount get() = effective()?.rows?.size ?: 0
    private val keyHeightPx get() = theme.keyHeightDp * density * heightScale
    private val padL get() = frame.leftDp * density
    private val padT get() = frame.topDp * density
    private val padR get() = frame.rightDp * density
    private val padB get() = frame.bottomDp * density

    /** 맨 윗줄이 전체·복사·붙임 + 숫자 줄인가 (글자 자판만. 키패드는 해당 없음) */
    private fun isNumberRow(r: Int) = r == 0 && effective()?.rows?.getOrNull(0)?.any { it.type == KeyType.SELECT_ALL } == true

    /** 전체 높이의 기준이 되는 기본 설정 (여백 4·줄 여백 6·숫자 줄 80%·숫자 아래 6). 사용자가 무엇을 바꿔도 전체 크기는 이 기준에서 안 변한다 */
    private val ref = KeyboardFrame()

    /**
     * 줄마다의 "자연스러운" 키 높이(일반 키 = 키 높이 − 옛 간격 6dp, 줄마다 배율). 줄끼리의 비율만 뜻이 있고,
     * 실제 높이는 [bodyFit]이 전체 높이에 맞춰 늘이고 줄인다.
     */
    private fun naturalBodyPx(r: Int, f: KeyboardFrame): Float {
        val base = (keyHeightPx - LEGACY_GAP_DP * density).coerceAtLeast(1f)
        val eff = effective()
        if (eff != null && (eff.sideKeys.isNotEmpty() || hasTopNumberRow)) {
            // 숫자 좌측이든 상단(탭)이든 본판 4줄(문자 3줄 + 하단 1줄)의 세로 크기와 줄 높이는 완전히 동일하다
            val n = eff.rows.size
            val single = base * DEFAULT_NUMBER_ROW_SCALE + 4f * base + DEFAULT_NUMBER_GAP_DP * density + 4f * ref.rowGapDp * density
            return ((single - n * ref.rowGapDp * density) / n).coerceAtLeast(1f) * spaceRowFactor(r, f)
        }
        val scale = if (isNumberRow(r)) f.numberRowScale else (eff?.rowHeights?.getOrNull(r) ?: 1f)
        return base * scale * spaceRowFactor(r, f)
    }

    /** 맨 아래 줄(스페이스바 줄)만 설정한 배율, 나머지는 1 */
    private fun spaceRowFactor(r: Int, f: KeyboardFrame) = if (r == rowCount - 1) f.spaceRowScale else 1f

    private fun refGapBelowPx(r: Int) = (if (isNumberRow(r) && r + 1 < rowCount) ref.numberGapDp else ref.rowGapDp) * density

    /** 기준 설정으로 계산한 키보드 전체 높이(내비게이션 바 여백 제외). 이 값이 곧 "전체 크기"다 */
    private fun referenceTotalPx(): Float {
        var t = (ref.topDp + ref.bottomDp) * density
        for (r in 0 until rowCount) {
            val above = if (r == 0) ref.rowGapDp * density else refGapBelowPx(r - 1)
            t += naturalBodyPx(r, ref) + above / 2f + refGapBelowPx(r) / 2f
        }
        return t
    }

    /**
     * 전체 높이를 고정하고 키 높이를 맞추는 배율: (전체 − 위·아래 여백 − 줄 사이 여백 합) ÷ 자연스러운 키 높이 합.
     * 그래서 여백·간격·숫자 줄 크기를 바꾸면 키가 그만큼 커지거나 작아질 뿐 키보드 전체 크기는 그대로다.
     */
    private fun bodyFit(): Float {
        var nat = 0f; var gaps = 0f
        for (r in 0 until rowCount) { nat += naturalBodyPx(r, frame); gaps += gapAbovePx(r) / 2f + gapBelowPx(r) / 2f }
        if (nat <= 0f) return 1f
        return ((referenceTotalPx() - padT - padB - gaps) / nat).coerceAtLeast(0.05f)
    }

    private fun keyBodyPx(r: Int): Float = (naturalBodyPx(r, frame) * bodyFit()).coerceAtLeast(1f)

    /**
     * [r]줄과 그 아랫줄 사이 세로 여백(px). 숫자 줄 바로 아래는 따로 정한 값, 나머지는 줄 사이 여백.
     * 맨 아랫줄 아래는 0: 키보드 가장자리 여백은 위·아래·왼·오른쪽 여백 설정만으로 정해진다.
     */
    private fun gapBelowPx(r: Int): Float {
        if (r >= rowCount - 1) return 0f
        val dp = if (isNumberRow(r)) frame.numberGapDp else frame.rowGapDp
        return dp * density
    }

    private fun gapAbovePx(r: Int) = if (r == 0) 0f else gapBelowPx(r - 1)

    /** 한 줄이 차지하는 세로 길이 = 키 높이 + 위아래 여백의 절반씩 (이웃 줄과 여백을 반반 나눠 가진다) */
    private fun rowHeightPx(r: Int) = keyBodyPx(r) + gapAbovePx(r) / 2f + gapBelowPx(r) / 2f

    private fun contentHeight() = (0 until rowCount).sumOf { rowHeightPx(it).toDouble() }.toFloat()

    /** 키 사이 가로 간격의 절반 (키마다 양쪽으로 비우는 폭) */
    private val halfKeyGapPx get() = frame.keyGapDp / 2f * density

    private fun stripWidthFor(w: Int) = (w - padL - padR + 2 * halfKeyGapPx) * (SIDE_STRIP_FRACTION * frame.numberRowScale / 0.8f).coerceIn(0.05f, 0.30f)

    /** 가장 최근에 정해진 가로 폭. 폴드를 접고 펼칠 때 아직 배치 전이어도 방금 잰 값(measuredWidth)을 먼저 쓴다 */
    private fun layoutWidth() = if (measuredWidth > 0) measuredWidth else width

    /**
     * 이 키보드의 크기·설정이 바뀌어 다시 배치될 때 같이 불린다. 전복붙 탭은 키보드와 형제 뷰라 따로 알려 주지 않으면
     * 예전 크기 그대로 남는다(폴드를 접고 펼치면 탭 크기가 어긋나던 원인).
     */
    var onRelayoutRequested: (() -> Unit)? = null

    override fun requestLayout() {
        super.requestLayout()
        onRelayoutRequested?.invoke()
    }

    /** 탭 버튼 가로 배율 (기본 1 = 숫자 키와 같음) */
    var fnTabWidthScale: Float = 1f
        set(v) { if (field != v) { field = v; requestLayout(); invalidate() } }

    /** 반투명 탭 버튼 하나의 가로 길이: 좌측 숫자 띠면 숫자 키 한 칸, 상단 통합 탭이면 본판 전체 폭 ÷ 13 */
    fun fnKeyWidthPx(): Float {
        if (hasTopNumberRow) {
            val usableW = (layoutWidth() - padL - padR + 2 * halfKeyGapPx).coerceAtLeast(1f)
            return (usableW / fnTabKeys().size.coerceAtLeast(1)) * fnTabWidthScale.coerceAtMost(1f)
        }
        return (stripWidthFor(layoutWidth()) / 2f) * fnTabWidthScale
    }

    /** 미리보기 드래그 오버레이용: 좌측 숫자 띠 오른쪽 끝 X, 스페이스바 줄 윗변 Y, 줄 인식 경계 배열 */
    fun stripRightPx(): Float = if (hasSideStrip) padL - halfKeyGapPx + stripPx else 0f
    fun spaceRowTopPx(): Float = rowTops.lastOrNull() ?: 0f
    fun hitZoneYs(): FloatArray = hitTops.copyOf()

    /** 탭 버튼 높이 배율 (숫자 키 높이 대비, 1 = 같음) */
    var fnTabHeightScale: Float = 1f
        set(v) { if (field != v) { field = v; requestLayout(); invalidate() } }

    /** 반투명 탭 버튼 높이 = 숫자 키 높이. 좌측 숫자 띠와 상단 통합 탭 모두 동일한 숫자 키 높이를 쓴다 */
    fun fnKeyHeightPx(): Float = digitKeyHeightPx() * fnTabHeightScale

    private fun digitKeyHeightPx(): Float {
        val n = (effective()?.sideKeys?.size ?: 0) / 2
        if (rowCount == 0) return 0f
        if (n == 0) {
            if (!hasTopNumberRow) return keyBodyPx(rowCount - 1)
            val region = (0 until rowCount).sumOf { rowHeightPx(it).toDouble() }.toFloat()
            val rowGap = frame.rowGapDp * density
            return ((region - 4 * rowGap) / 5).coerceAtLeast(1f)
        }
        // 탭이 있으면 숫자 띠가 전체 줄에 걸친다 (computeCells와 같은 식)
        val stripRows = if (fnTab) rowCount else rowCount - 1
        val region = (0 until stripRows).sumOf { rowHeightPx(it).toDouble() }.toFloat()
        val rowGap = frame.rowGapDp * density
        val bottomHalf = if (stripRows == rowCount) 0f else rowGap / 2f
        return ((region - (n - 1) * rowGap - bottomHalf) / n).coerceAtLeast(1f)
    }

    /** 전복붙 탭 바탕이 버튼 둘레로 내미는 폭(dp). 위·아래·왼쪽·오른쪽 모두 같다 (전복붙 설정에서 따로 정한다) */
    var fnTabPadDp: Int = 4
        set(v) { if (field != v) { field = v; requestLayout(); invalidate() } }

    /** 탭 버튼 칸이 시작하는 x (탭 안쪽 기준). 버튼 자체는 여기서 키 간격/2만큼 안쪽 = 탭 여백 위치 */
    fun fnTabLeftPx(): Float = fnTabPadPx() - halfKeyGapPx

    /** 탭 바탕의 둘레 여백 (네 방향 동일): 전복붙 설정의 "탭 여백" */
    fun fnTabPadPx(): Float = fnTabPadDp * density

    /** 탭 바탕의 오른쪽 여백 (키 간격/2는 버튼 칸 안쪽에 이미 들어 있다) */
    fun fnTabRightPx(): Float = fnTabPadPx() - halfKeyGapPx

    /** 탭 버튼 아래 바탕 폭 (네 방향 동일) */
    fun fnTabPadBottomPx(): Float = fnTabPadPx()

    /** 숫자 띠의 왼쪽 끝 x(키보드 기준): 탭 버튼이 이 선에 맞도록 탭을 놓는다 */
    fun fnTabAnchorPx(): Float = padL

    /** 탭과 키보드 사이의 작은 틈 (약 2dp) */
    fun fnTabGapPx(): Float = FN_TAB_GAP_DP * density

    /** 탭 전체 높이 = 위 바탕 + 버튼 + 아래 바탕 */
    fun fnTabHeightPx(): Float = fnTabPadPx() + fnKeyHeightPx() + fnTabPadBottomPx()

    /** 탭 버튼 좌우 여백: 숫자 키와 똑같이 키 사이 간격의 절반씩 */
    fun fnTabInsetPx(): Float = halfKeyGapPx

    /** 탭 글자 크기: 같은 크기의 일반 기능키와 똑같이 */
    fun fnLabelSizePx(kw: Float, kh: Float): Float =
        (min(min(kh, keyHeightPx), kw * LABEL_WIDTH_FACTOR) * 0.34f * theme.textScale + LABEL_BONUS_DP * density) * fontScale

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = (contentHeight() + padT + padB).toInt() + bottomInset
        setMeasuredDimension(w, h)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        computeCells()
        onRelayoutRequested?.invoke()
    }

    private fun computeCells() {
        val layout = effective() ?: run { cells = emptyList(); return }
        if (width == 0) return
        val out = ArrayList<Cell>()
        val rows = ArrayList<List<Cell>>()
        // 가장자리 키의 눈에 보이는 바깥 여백이 정확히 설정값이 되도록, 키 칸은 키 간격/2만큼 바깥까지 편다
        val originX = padL - halfKeyGapPx
        val usableW = width - padL - padR + 2 * halfKeyGapPx
        val hasSide = layout.sideKeys.isNotEmpty()
        // 모아키는 "숫자 줄 높이" 설정이 숫자 띠의 가로 길이가 된다 (기본 80%일 때 줄 폭의 19%)
        stripPx = if (hasSide) stripWidthFor(width) else 0f
        sideCells = emptyList()
        rowTops = FloatArray(layout.rows.size)
        val stripRows = if (fnTab) layout.rows.size else layout.rows.size - 1
        var top = padT
        var upperGapLeft = Float.NaN
        var upperGapRight = Float.NaN
        val letterRowIdx = if (isNumberRow(0)) 1 else 0
        layout.rows.forEachIndexed { r, row ->
            val rowH = rowHeightPx(r)
            // 가로: 키 사이 간격의 절반씩 / 세로: 줄 사이 여백의 절반씩 비운다
            val gapX = frame.keyGapDp / 2f * density
            val gapTop = gapAbovePx(r) / 2f
            val gapBottom = gapBelowPx(r) / 2f
            rowTops[r] = top
            val rowList = ArrayList<Cell>()
            // 나눠쓰기 아닐 때는 틈 0인 한 묶음, 나눠쓰기일 때는 두 묶음 + 가운데 틈. 키 크기 비율은 항상 원래 레이아웃 그대로
            val doSplit = split && layout.splittable
            var halves = if (doSplit) Split.halves(row, layout.splitAt.getOrNull(r))
            else Split.Halves(row.map { Split.Part(it, it.weight) }, emptyList())
            val dups = HashSet<Split.Part>()
            var dupLeft: Split.Part? = null
            var dupRight: Split.Part? = null
            if (doSplit && splitDuplicate && !layout.hangul) {
                val l = halves.left.lastOrNull()
                val rt = halves.right.firstOrNull()
                if (l != null && rt != null && l.key.type == KeyType.CHAR && rt.key.type == KeyType.CHAR) {
                    // 복제 키는 가운데 틈 안에 얹는다: 원래 키들의 크기는 그대로 (복제 때문에 작아지지 않는다)
                    val dl = Split.Part(rt.key, DUPLICATE_WEIGHT)
                    val dr = Split.Part(l.key, DUPLICATE_WEIGHT)
                    dups += dl; dups += dr
                    dupLeft = dl; dupRight = dr
                }
            }
            // 왼쪽 세로 띠(숫자)가 있으면 맨 아래 줄을 뺀 줄들은 그 오른쪽에서 시작한다
            // 탭이 전체·복사·붙임을 맡으면 숫자 띠가 맨 아래 줄까지 이어진다 (숫자 키 높이 = 줄 높이)
            val inStrip = hasSide && r < stripRows
            // 숫자 띠와 글자 키 사이 가로 여백 = "숫자키 글자키 여백" 설정 (키 사이 기본 간격 대신)
            val stripShift = if (inStrip) (frame.numberGapDp - frame.keyGapDp) * density else 0f
            val rowStartX = if (inStrip) originX + stripPx + stripShift else originX
            val rowUsableW = if (inStrip) usableW - stripPx - stripShift else usableW
            val gapW = if (doSplit) rowUsableW * splitGapFraction else 0f
            val isBottomSplit = doSplit && r == layout.rows.size - 1 && !upperGapLeft.isNaN() && !upperGapRight.isNaN()
            val effectiveGapW = if (isBottomSplit) (upperGapRight - upperGapLeft).coerceAtLeast(0f) else gapW
            if (hasSide && r == layout.rows.size - 1) {
                // 모아키·좌측숫자 맨 아래 줄: 폴드 펼침(split) 여부와 무관하게 전체·복사·붙임 키의 가로 폭을 숫자 키 한 칸(띠 폭의 절반)과 똑같이 맞춘다
                val totalRest = (halves.left + halves.right).filter { it.key.type !in FN_TYPES }.sumOf { it.weight.toDouble() }.toFloat()
                val keyBearingW = (rowUsableW - effectiveGapW).coerceAtLeast(1f)
                val f = (stripPx / 2f) / keyBearingW
                val fnWeight = f * totalRest / (1f - 3f * f)
                halves = Split.Halves(halves.left.map { if (it.key.type in FN_TYPES) Split.Part(it.key, fnWeight) else it }, halves.right)
            }
            var rowGapW = gapW
            if (isBottomSplit) {
                // 분할 키보드 맨 아래 줄의 좌·우 스페이스바 틈을 위쪽 글자 줄의 틈에 맞춘다
                val leftSpaceIdx = halves.left.indexOfFirst { it.key.type == KeyType.SPACE }
                val rightSpaceIdx = halves.right.indexOfFirst { it.key.type == KeyType.SPACE }
                if (leftSpaceIdx >= 0 && rightSpaceIdx >= 0) {
                    val total = (halves.left + halves.right).sumOf { it.weight.toDouble() }.toFloat()
                    val keyBearingW = (rowUsableW - effectiveGapW).coerceAtLeast(1f)
                    if (total > 0f) {
                        val unit = keyBearingW / total
                        val leftOtherW = halves.left.filter { it.key.type != KeyType.SPACE }.sumOf { it.weight.toDouble() }.toFloat() * unit
                        val rightOtherW = halves.right.filter { it.key.type != KeyType.SPACE }.sumOf { it.weight.toDouble() }.toFloat() * unit
                        val leftSpaceW = upperGapLeft - (rowStartX + leftOtherW)
                        val rightSpaceW = (rowStartX + rowUsableW - rightOtherW) - upperGapRight
                        if (leftSpaceW >= unit * 0.4f && rightSpaceW >= unit * 0.4f) {
                            // 스페이스바는 좌·우 반반 (같은 크기)
                            val halfSpaceWeight = (leftSpaceW + rightSpaceW) / 2f / unit
                            val newLeft = halves.left.mapIndexed { idx, p -> if (idx == leftSpaceIdx) p.copy(weight = halfSpaceWeight) else p }
                            val newRight = halves.right.mapIndexed { idx, p -> if (idx == rightSpaceIdx) p.copy(weight = halfSpaceWeight) else p }
                            halves = Split.Halves(newLeft, newRight)
                            rowGapW = effectiveGapW
                        }
                    }
                }
            }
            if (doSplit) halves = Split.equalizeSpace(halves)   // 규칙: 갈라진 스페이스바는 좌·우 반반
            val basePlacements = Split.place(halves, rowStartX, rowUsableW, rowGapW)
            val placements = ArrayList(basePlacements)
            val dl0 = dupLeft; val dr0 = dupRight
            if (dl0 != null && dr0 != null && halves.left.isNotEmpty() && halves.right.isNotEmpty()) {
                val leftLast = basePlacements[halves.left.size - 1]
                val rightFirst = basePlacements[halves.left.size]
                val total = (halves.left + halves.right).sumOf { it.weight.toDouble() }.toFloat()
                val unit = if (total > 0f) (rowUsableW - rowGapW) / total else 0f
                val dw = min(DUPLICATE_WEIGHT * unit, (rightFirst.left - leftLast.right).coerceAtLeast(0f) / 2f)
                if (dw > 0f) {
                    placements += Split.Placement(dl0, leftLast.right, leftLast.right + dw)
                    placements += Split.Placement(dr0, rightFirst.left - dw, rightFirst.left)
                }
            }
            if (doSplit && r == letterRowIdx && halves.left.isNotEmpty() && halves.right.isNotEmpty()) {
                val leftCount = halves.left.size
                if (placements.size > leftCount) {
                    upperGapLeft = placements[leftCount - 1].right
                    upperGapRight = placements[leftCount].left
                }
            }
            for (pl in placements) {
                if (pl.part.key.type == KeyType.SPACER) continue
                val rect = RectF(pl.left, top, pl.right, top + rowH)
                val cell = Cell(pl.part.key, rect, RectF(rect.left + gapX, rect.top + gapTop, rect.right - gapX, rect.bottom - gapBottom), pl.part in dups)
                out += cell
                rowList += cell
            }
            rows += rowList
            top += rowH
        }
        if (hasSide) {
            // 왼쪽 띠: 숫자를 줄 수와 같은 높이로 2열에 놓는다. 위·아래 가장자리 키는 바깥 여백 0 (여백은 설정값만)
            val sideTop = rowTops[0]
            val full = stripRows == layout.rows.size
            val sideBottom = if (full) top else rowTops[layout.rows.size - 1]
            val n = layout.sideKeys.size / 2
            val colW = stripPx / 2f
            val gx = halfKeyGapPx
            val gy = frame.rowGapDp / 2f * density
            val rowGap = frame.rowGapDp * density
            val keyH = ((sideBottom - sideTop - (n - 1) * rowGap - (if (full) 0f else gy)) / n).coerceAtLeast(1f)
            val pitch = keyH + rowGap
            sideTopPx = sideTop; sideHalfGapPx = gy; sidePitchPx = pitch
            val side = ArrayList<Cell>()
            layout.sideKeys.forEachIndexed { i, k ->
                val row = i % n; val col = i / n        // 왼쪽 열 1~5, 오른쪽 열 6~0
                val inner = RectF(originX + col * colW + gx, sideTop + row * pitch, originX + (col + 1) * colW - gx, sideTop + row * pitch + keyH)
                val rect = RectF(originX + col * colW, inner.top - gy, originX + (col + 1) * colW, inner.bottom + gy)
                side += Cell(k, rect, inner)
            }
            sideCells = side
            sideBottomPx = sideBottom
            out += side
        }
        cells = out
        rowCells = rows
        typoUnitPx = rows.flatten().filter { isJamoKey(it.key) }.map { it.rect.width() }.sorted()
            .let { if (it.isEmpty()) 0f else it[it.size / 2] }
        hitTops = FloatArray(rowTops.size) { rowTops[it] }
        val first = hitShiftFirst
        if (first >= 0) {
            // 줄 k(0=숫자 줄(모아키는 쌍자음 줄), 1~3=글자 줄)의 아래 경계 = 다음 줄의 윗경계를 hitShiftDp[k]만큼 아래로
            for (r in 1..minOf(4, rowTops.size - 1)) {
                val shift = frame.hitShiftDp.getOrElse(r - 1 + first) { 0 } * density
                hitTops[r] = (rowTops[r] + shift).coerceAtLeast(hitTops[r - 1] + 1f)
            }
        }
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        // 화면 가장자리 키를 누를 때 시스템 뒤로가기 제스처가 터치를 가로채 입력이 씹히는 것을 방지
        val w = right - left
        val h = bottom - top
        val edge = (48 * density).toInt()
        val bandTop = (h - (200 * density).toInt()).coerceAtLeast(0)
        exclusionRects[0].set(0, bandTop, edge, h)
        exclusionRects[1].set(w - edge, bandTop, w, h)
        ViewCompat.setSystemGestureExclusionRects(this, exclusionRects)
    }

    // ---------------------------------------------------------------- 그리기

    private val bgPaint = Paint()
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    /** 유리판 뒤에 깔리는 배경(연한 번짐)을 [w]×[h]에 그린다 */
    private fun drawFrostBackdrop(canvas: Canvas, w: Float, h: Float) {
        bgPaint.shader = theme.backgroundShader(w, h)
        canvas.drawRect(0f, 0f, w, h, bgPaint)
        val blobs = if (!theme.frost) listOf(Blob(0.15f, 0.14f, 0.55f, 0x9EFFFFFF.toInt()), Blob(0.84f, 0.80f, 0.60f, (theme.accent and 0x00FFFFFF) or 0x90000000.toInt()), Blob(0.52f, 0.28f, 0.46f, 0x58FFFFFF), Blob(0.25f, 0.85f, 0.45f, (theme.accent and 0x00FFFFFF) or 0x4C000000)) else when (theme.frostStyle) {
            2 -> NAVY_BLOBS; 3 -> SUNSET_BLOBS; 4 -> PINK_BLOBS
            7 -> TAUPE_OPTICAL_BLOBS
            18 -> listOf(Blob(0.18f, 0.28f, 0.26f, 0xFFFF5E2E.toInt()), Blob(0.82f, 0.74f, 0.24f, 0xFFFF8F3D.toInt()), Blob(0.62f, 0.22f, 0.12f, 0xFFFF70A6.toInt()))
            19 -> listOf(Blob(0.22f, 0.24f, 0.30f, 0xFF42A5FF.toInt()), Blob(0.80f, 0.76f, 0.30f, 0xFFFF4FB8.toInt()), Blob(0.42f, 0.56f, 0.16f, 0xFF6B5CFF.toInt()))
            20 -> listOf(Blob(0.24f, 0.30f, 0.30f, 0xFF4E46FF.toInt()), Blob(0.76f, 0.74f, 0.28f, 0xFFFF8F4A.toInt()), Blob(0.18f, 0.80f, 0.12f, 0xFFFFB266.toInt()))
            21 -> listOf(Blob(0.18f, 0.52f, 0.19f, 0xFFFF8EC4.toInt()), Blob(0.66f, 0.24f, 0.23f, 0xFF72C6FF.toInt()), Blob(0.80f, 0.74f, 0.18f, 0xFFB68EFF.toInt()))
            22 -> listOf(Blob(0.22f, 0.42f, 0.32f, 0xFFFF6EC7.toInt()), Blob(0.56f, 0.48f, 0.28f, 0xFFFFC870.toInt()), Blob(0.84f, 0.64f, 0.26f, 0xFF5E54FF.toInt()))
            23 -> listOf(Blob(0.48f, 0.48f, 0.32f, 0xFFFF9E54.toInt()), Blob(0.74f, 0.64f, 0.22f, 0xFFFF6E5E.toInt()), Blob(0.26f, 0.32f, 0.22f, 0xFFFFD18A.toInt()))
            24 -> listOf(Blob(0.20f, 0.28f, 0.28f, 0xFF9BB4FF.toInt()), Blob(0.78f, 0.72f, 0.26f, 0xFFC8D4FF.toInt()), Blob(0.52f, 0.48f, 0.16f, 0xFFFFFFFF.toInt()))
            25 -> listOf(Blob(0.22f, 0.30f, 0.28f, 0xFFFFCFA6.toInt()), Blob(0.78f, 0.74f, 0.26f, 0xFFE8B490.toInt()), Blob(0.55f, 0.42f, 0.16f, 0xFFFFF7EB.toInt()))
            26 -> listOf(Blob(0.18f, 0.28f, 0.28f, 0xFF8EA2FF.toInt()), Blob(0.80f, 0.72f, 0.26f, 0xFFB89EFF.toInt()), Blob(0.50f, 0.50f, 0.15f, 0xFFFFFFFF.toInt()))
            27 -> listOf(Blob(0.20f, 0.30f, 0.28f, 0xFF7CE0C3.toInt()), Blob(0.78f, 0.72f, 0.26f, 0xFF9AD8C8.toInt()), Blob(0.54f, 0.45f, 0.15f, 0xFFF4FFFB.toInt()))
            28 -> listOf(Blob(0.22f, 0.28f, 0.28f, 0xFFFFA6C4.toInt()), Blob(0.78f, 0.74f, 0.26f, 0xFFE89BB8.toInt()), Blob(0.50f, 0.44f, 0.16f, 0xFFFFF5F8.toInt()))
            29 -> listOf(Blob(0.20f, 0.28f, 0.28f, 0xFFB894FF.toInt()), Blob(0.80f, 0.72f, 0.26f, 0xFFD8A8FF.toInt()), Blob(0.50f, 0.46f, 0.16f, 0xFFFAF7FF.toInt()))
            else -> HOLO_BLOBS
        }
        if (theme.frost && theme.frostStyle in 18..29) {
            // 참고 이미지(19195~19190)처럼 선명한 3D 발광 구체·오브를 배치해 유리가 투과·굴절할 때 또렷하게 비치게 함
            for ((fx, fy, rr, c) in blobs) {
                val r = max(w, h) * rr
                val cx = w * fx; val cy = h * fy
                bgPaint.shader = gradients.radial(
                    cx - r * 0.22f, cy - r * 0.22f, r,
                    intArrayOf(0xFFFFFFFF.toInt(), c, c, (c and 0x00FFFFFF) or 0xCC000000.toInt(), c and 0x00FFFFFF),
                    floatArrayOf(0f, 0.28f, 0.68f, 0.84f, 1f),
                    Shader.TileMode.CLAMP,
                )
                canvas.drawCircle(cx, cy, r, bgPaint)
            }
        } else {
            for ((fx, fy, rr, c) in blobs) {
                val r = max(w, h) * rr
                bgPaint.shader = gradients.radial(w * fx, h * fy, r, c, c and 0x00FFFFFF, Shader.TileMode.CLAMP)
                canvas.drawRect(0f, 0f, w, h, bgPaint)
            }
        }
        bgPaint.shader = null
    }

    private var frostBlur: Bitmap? = null
    private var frostKeyBlur: Bitmap? = null
    private var frostKey: Triple<Int, Int, KeyboardTheme>? = null

    /** 유리판에 비치는 "흐린 뒷배경". 크기·테마가 바뀔 때만 다시 만든다 (작게 줄였다 늘리면 부드럽게 흐려진다) */
    private fun ensureFrostBitmaps() {
        val total = height + frostExtraTopPx().toInt()
        val key = Triple(width, total, theme)
        if (frostKey == key && frostBlur != null && frostKeyBlur != null) return
        frostBlur?.recycle(); frostKeyBlur?.recycle(); frostBlur = null; frostKeyBlur = null
        val sharp = Bitmap.createBitmap(max(width, 1), max(total, 1), Bitmap.Config.ARGB_8888)
        drawFrostBackdrop(Canvas(sharp), sharp.width.toFloat(), sharp.height.toFloat())
        val div = if (theme.frostStyle == 7) 5 else FROST_BLUR_DIV
        val small = Bitmap.createScaledBitmap(sharp, max(sharp.width / div, 1), max(sharp.height / div, 1), true)
        val smallBlur = boxBlur(small, 2); if (smallBlur !== small) small.recycle()
        val blur = Bitmap.createScaledBitmap(smallBlur, sharp.width, sharp.height, true); if (smallBlur !== blur) smallBlur.recycle()
        val ks = Bitmap.createScaledBitmap(sharp, max(sharp.width / 14, 1), max(sharp.height / 14, 1), true)
        val ksBlur = boxBlur(ks, 3); if (ksBlur !== ks) ks.recycle()
        val keyBlur = Bitmap.createScaledBitmap(ksBlur, sharp.width, sharp.height, true); if (ksBlur !== keyBlur) ksBlur.recycle()
        sharp.recycle()
        frostBlur = blur; frostKeyBlur = keyBlur; frostKey = key
        staticGen++      // 유리 배경이 바뀌었으니 저장해 둔 키보드 그림도 다시 그린다
    }
    

    private fun boxBlur(bmp: Bitmap, passes: Int): Bitmap {
        val w = bmp.width; val h = bmp.height
        if (w < 3 || h < 3) return bmp
        val px = IntArray(w * h)
        val tmp = IntArray(w * h)
        bmp.getPixels(px, 0, w, 0, 0, w, h)
        repeat(passes) {
            for (y in 0 until h) {
                val row = y * w
                for (x in 0 until w) {
                    var a = 0; var r = 0; var g = 0; var b = 0; var c = 0
                    for (dx in -2..2) {
                        val nx = (x + dx).coerceIn(0, w - 1)
                        val p = px[row + nx]
                        a += (p ushr 24) and 0xFF; r += (p ushr 16) and 0xFF; g += (p ushr 8) and 0xFF; b += p and 0xFF; c++
                    }
                    tmp[row + x] = ((a / c) shl 24) or ((r / c) shl 16) or ((g / c) shl 8) or (b / c)
                }
            }
            for (y in 0 until h) {
                val row = y * w
                for (x in 0 until w) {
                    var a = 0; var r = 0; var g = 0; var b = 0; var c = 0
                    for (dy in -2..2) {
                        val ny = (y + dy).coerceIn(0, h - 1)
                        val p = tmp[ny * w + x]
                        a += (p ushr 24) and 0xFF; r += (p ushr 16) and 0xFF; g += (p ushr 8) and 0xFF; b += p and 0xFF; c++
                    }
                    px[row + x] = ((a / c) shl 24) or ((r / c) shl 16) or ((g / c) shl 8) or (b / c)
                }
            }
        }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }

    private val glassPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val gradients = GradientCache()
    private val optics = GlassOptics(density, glassPaint, gradients)
    private val backdropSaturation = android.graphics.ColorMatrixColorFilter(android.graphics.ColorMatrix().apply { setSaturation(BACKDROP_SATURATION) })
    private var lastPressFrameMs = 0L

    private fun easeOut(t: Float): Float = 1f - (1f - t) * (1f - t)

    private fun lerpColor(a: Int, b: Int, t: Float): Int {
        fun ch(sh: Int) = ((((a ushr sh) and 0xFF) * (1f - t)) + (((b ushr sh) and 0xFF) * t) + 0.5f).toInt().coerceIn(0, 255)
        return (ch(24) shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }
    private val glassPath = Path()
    private val rimBaseColors = intArrayOf(
        0xFFFFFFFF.toInt(),
        0xE0FFFFFF.toInt(),
        0x22FFFFFF,
        0x22FFFFFF,
        0xD8FFFFFF.toInt(),
        0xFAFFFFFF.toInt(),
    )
    private val innerRimBaseColors = intArrayOf(
        0x98FFFFFF.toInt(),
        0x52FFFFFF,
        0x08FFFFFF,
        0x08FFFFFF,
        0x4EFFFFFF,
        0x90FFFFFF.toInt(),
    )
    private val rimBaseStops = floatArrayOf(0f, 0.28f, 0.46f, 0.54f, 0.72f, 1f)

    /** 사용자 설정 키 모서리 둥글기(dp). 음수면 기본값(일반 7dp, 글래스 7*1.15dp)을 쓴다 */
    var keyRadiusDp: Float = -1f
        set(v) { if (field != v) { field = v; invalidate(); onRelayoutRequested?.invoke() } }

    /** 사용자 설정 배경·보조탭 모서리 둥글기(dp). 음수면 키 둥글기/기본값을 따른다 */
    var bgRadiusDp: Float = -1f
        set(v) { if (field != v) { field = v; invalidate(); onRelayoutRequested?.invoke() } }

    /** 글래스 테마의 키 모서리 반지름 (판 모서리와 동심원을 이루도록 한곳에서 정한다) */
    fun frostKeyRadiusPx(): Float = if (keyRadiusDp >= 0f) keyRadiusDp * density else 7 * density * FROST_KEY_RADIUS_SCALE

    /** 키 크기(가로·세로 중 작은 쪽)에 비례한 % 라운드 반지름 (작은 키는 곡률도 비례해서 작아진다) */
    fun keyRadiusFor(w: Float, h: Float, frost: Boolean = false): Float {
        val baseDp = if (keyRadiusDp >= 0f) keyRadiusDp else if (frost) 7f * FROST_KEY_RADIUS_SCALE else 7f
        val ratio = (baseDp / 40f).coerceIn(0f, 0.5f)
        return min(w, h) * ratio
    }

    fun keyRadiusFor(r: RectF, frost: Boolean = false): Float = keyRadiusFor(r.width(), r.height(), frost)

    /**
     * 유리판 위쪽 두 모서리 반지름(왼쪽·오른쪽) = 키 모서리 + 키가 판 가장자리에서 떨어진 거리.
     * 같은 중심의 곡선이라 모서리의 키가 판 밖으로 삐져나오지 않고, 여백이 0이면 키 모서리와 딱 맞는다.
     */
    fun frostPlateRadiiPx(): Pair<Float, Float> {
        val k = frostKeyRadiusPx()
        val cap = 10 * density
        return (k + minOf(padL, padT, cap)) to (k + minOf(padR, padT, cap))
    }

    /** 키보드 배경판 및 보조탭용 크기 비례(%) 둥글기 반지름 */
    fun plateRadiusFor(w: Float, h: Float, frost: Boolean = theme.frost || bgGlassOn || keyGlassOn): Float {
        val baseDp = if (bgRadiusDp >= 0f) bgRadiusDp else if (keyRadiusDp >= 0f) keyRadiusDp else if (frost) 7f * FROST_KEY_RADIUS_SCALE else 7f
        val ratio = (baseDp / 40f).coerceIn(0f, 0.5f)
        return min(w, h) * ratio
    }

    /** 보조탭용 배경 둥글기: 키보드 본판과 비슷한 체감 곡률이 되도록 보조탭 높이(약 44dp)에 맞춰 0~22dp 전체를 0~50%로 매핑 */
    fun tabRadiusFor(w: Float, h: Float, frost: Boolean = theme.frost || bgGlassOn || keyGlassOn): Float {
        val baseDp = if (bgRadiusDp >= 0f) bgRadiusDp else if (keyRadiusDp >= 0f) keyRadiusDp else if (frost) 7f * FROST_KEY_RADIUS_SCALE else 7f
        val ratio = (baseDp / com.mbt.keyboard.settings.Prefs.KEY_RADIUS_MAX * 0.5f).coerceIn(0f, 0.5f)
        return min(w, h) * ratio
    }

    /** 판 맨 위에서 뒤 앱 화면이 비치는 띠의 높이 (아래로 갈수록 불투명해져 판과 이어진다) */
    fun frostFadePx(): Float = FROST_FADE_DP * density

    /** 위 띠의 시작 불투명도(0~1). 탭 불투명도 설정과는 무관하다 */
    var frostFadeAlpha: Float = 0.5f
        set(v) { if (field != v) { field = v; invalidate() } }

    /** 모든 테마의 키 불투명도 비율 (0.2f ~ 1.0f) */
    var keyOpacity: Float = 1f
        set(v) { if (field != v) { field = v; invalidate() } }

    /** 숫자 키가 왼쪽 세로 띠에 있을 때 숫자 키 배경을 추가로 어둡게 하는 강도 (0f ~ 1f) */
    var leftNumberDarkStrength: Float = 0f
        set(v) { if (field != v) { field = v; invalidate() } }

    /** 모든 테마의 키보드 배경 판 불투명도 비율 (0f ~ 1f) */
    var bgOpacity: Float = 1f
        set(v) { if (field != v) { field = v; invalidate() } }

    private fun withBgOpacity(color: Int): Int {
        if (bgOpacity >= 0.999f) return color
        val a = (((color ushr 24) and 0xFF) * bgOpacity + 0.5f).toInt().coerceIn(0, 255)
        return (color and 0x00FFFFFF) or (a shl 24)
    }

    fun withKeyOpacity(color: Int): Int {
        if (keyOpacity >= 0.999f) return color
        val a = (((color ushr 24) and 0xFF) * keyOpacity + 0.5f).toInt().coerceIn(0, 255)
        return (color and 0x00FFFFFF) or (a shl 24)
    }

    /** 유리 종류. 옛 종류(일반·리드·무광)는 맑은 유리(블러)로 통합됐으므로 들어오면 블러로 바꾼다. -1 = 테마 기본 */
    var glassType: Int = -1
        set(v) {
            val n = if (v == com.mbt.keyboard.settings.Prefs.GLASS_NORMAL || v == com.mbt.keyboard.settings.Prefs.GLASS_REED ||
                v == com.mbt.keyboard.settings.Prefs.GLASS_MATTE) com.mbt.keyboard.settings.Prefs.GLASS_BLUR else v
            if (field != n) { field = n; invalidate() }
        }
    var keyGlassStrength: Float = 0.85f
        set(v) { if (field != v) { field = v; invalidate() } }
    var bgGlassStrength: Float = 0.85f
        set(v) { if (field != v) { field = v; invalidate() } }
    val effectiveGlassType: Int get() = effGlass
    private val effGlass: Int get() = if (glassType >= 0) glassType else if (theme.frost) 1 else 0
    private val glassNone get() = glassType == com.mbt.keyboard.settings.Prefs.GLASS_NONE
    val bgGlassOn: Boolean get() = if (glassType >= 0) !glassNone && bgGlassStrength > 0.01f else theme.frost
    val keyGlassOn: Boolean get() = if (glassType >= 0) !glassNone && keyGlassStrength > 0.01f else theme.frost

    private val fadeMaskPaint = Paint().apply { xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_IN) }

    /**
     * 글래스 상태에서 전복붙 탭이 판과 "같은 유리 표면"을 쓰는가 (탭이 켜져 있고 보일 때. [KeyboardHost]가 정한다).
     * 탭은 판과 떨어진 둥근 알약 그대로이고, 번짐 배경·빛·림 반사가 판과 같은 재질로 이어진다.
     */
    var frostTabAttached: Boolean = false
        set(v) { if (field != v) { field = v; invalidate() } }
    var fnTabDocked: Boolean = false
        set(v) { if (field != v) { field = v; invalidate() } }

    /** 이어 붙은 탭의 왼쪽 x (키보드 기준, 키보드 밖이면 음수). [KeyboardHost]가 정한다 */
    var frostTabLeftPx: Float = 0f
        set(v) { if (field != v) { field = v; if (fnTabDocked) invalidate() } }
    var frostTabOffsetYpx: Float = 0f
        set(v) { if (field != v) { field = v; if (fnTabDocked) invalidate() } }

    /** 탭 전체 폭 (탭 뷰의 onMeasure와 같은 식) */
    fun fnTabWidthPx(): Float {
        val count = fnTabKeys().size.let { if (it > 0) it else 3 }
        return fnTabLeftPx() + count * fnKeyWidthPx() + fnTabRightPx()
    }

    /** 판 위쪽에 놓인 탭(과 그 아래 틈)이 차지하는 높이(px). 같은 표면을 쓰지 않으면 0 */
    private fun frostExtraTopPx(): Float = if (fnTab && bgGlassOn) fnTabHeightPx() + fnTabGapPx() else 0f

    /**
     * 유리 표면(맑은 유리·3D)을 판 좌표계의 [l,t,r,b] 칸에 그린다.
     * 모든 셰이더 호출 직전에 glassPaint.color = 0xFFFFFFFF.toInt() (alpha=255)를 보장해
     * 유리 광택과 사선 반사가 정확한 강도로 그려진다.
     */
    private fun drawFrostSurface(canvas: Canvas, l: Float, t: Float, r: Float, b: Float) {
        val w = width.toFloat(); val h = height.toFloat()
        val bgG = if (glassType >= 0) bgGlassStrength.coerceIn(0f, 1f) else 1f
        val gType = effGlass
        val extra = frostExtraTopPx()
        glassPaint.style = Paint.Style.FILL; glassPaint.shader = null; glassPaint.color = 0xFFFFFFFF.toInt()
        // 가우시안 블러 배경 + 유리 틴트
        val bmp = frostBlur
        if (bmp != null) {
            val sl = l.coerceIn(0f, bmp.width.toFloat()); val sr = r.coerceIn(0f, bmp.width.toFloat())
            val st = (t + extra).coerceIn(0f, (bmp.height - 2).coerceAtLeast(0).toFloat()); val sb = (b + extra).coerceIn((st + 1f).coerceAtMost(bmp.height.toFloat()), bmp.height.toFloat())
            glassPaint.color = 0xFFFFFFFF.toInt()
            glassPaint.alpha = (bgOpacity * 255f).toInt().coerceIn(0, 255)
            if (sr > sl && sb > st) canvas.drawBitmap(bmp, Rect(sl.toInt(), st.toInt(), sr.toInt(), sb.toInt()), RectF(l, t, r, b), glassPaint)
        }
        glassPaint.shader = null
        val tintBase = withBgOpacity(theme.frostTint)
        val tintA = (((tintBase ushr 24) and 0xFF) * bgG * (if (theme.frost) 0.55f else 0.35f)).toInt().coerceIn(0, 255)
        glassPaint.color = (tintA shl 24) or (tintBase and 0x00FFFFFF)
        canvas.drawRect(l, t, r, b, glassPaint)

        // 글래스 효과 적용 시 바탕을 한 톤 어둡게 눌러 순수 흰빛 유리 반사 대비를 극대화
        if (bgG > 0.01f) {
            val effOp = if (t >= 0f) (0.35f + 0.65f * bgOpacity.coerceIn(0f, 1f)) else 1f
            val darkA = (0x1C * bgG * effOp).toInt().coerceIn(0, 255)
            glassPaint.shader = null
            glassPaint.color = (darkA shl 24) or 0x000000
            canvas.drawRect(l, t, r, b, glassPaint)
        }

        // 모든 셰이더 렌더링 전 alpha=255 복원 (이전 color 설정의 낮은 알파가 셰이더에 곱해지지 않도록)
        glassPaint.color = 0xFFFFFFFF.toInt()

        if (gType == 1) {
            // 2. 블러: 서리 낀 젖빛 유리 확산 광택 (좌상단 + 우하단 부드러운 블룸)
            val bHi = (0x44 * bgG).toInt().coerceIn(0, 255)
            val bMid = (0x20 * bgG).toInt().coerceIn(0, 255)
            glassPaint.shader = gradients.radial(
                w * 0.25f, -extra + h * 0.22f, max(w, h) * 0.68f,
                intArrayOf((bHi shl 24) or 0xFFFFFF, (bMid shl 24) or 0xFFFFFF, 0x00FFFFFF),
                floatArrayOf(0f, 0.48f, 1f),
                Shader.TileMode.CLAMP,
            )
            canvas.drawRect(l, t, r, b, glassPaint)
            val b2 = (0x32 * bgG).toInt().coerceIn(0, 255)
            glassPaint.shader = gradients.radial(
                w * 0.78f, h * 0.78f, max(w, h) * 0.58f,
                intArrayOf((b2 shl 24) or (theme.accent and 0x00FFFFFF), 0x00FFFFFF),
                floatArrayOf(0f, 1f),
                Shader.TileMode.CLAMP,
            )
            canvas.drawRect(l, t, r, b, glassPaint)
        }

        // 유리판 전체를 비스듬히 가로지르는 대각선 유리창 빛반사면 (3D 제외, 기존 대비 70% 강도)
        if (gType != 3) {
        glassPaint.color = 0xFFFFFFFF.toInt()
        val diagScale = bgG * 0.70f
        val diagTopA = (0x3A * diagScale).toInt().coerceIn(0, 255)
        val diagMidA = (0x22 * diagScale).toInt().coerceIn(0, 255)
        val diagEdgeA = (0x4A * diagScale).toInt().coerceIn(0, 255)
        glassPaint.shader = gradients.linear(
            0f, -extra, w * 0.65f, h * 0.95f,
            intArrayOf(
                (diagTopA shl 24) or 0xFFFFFF,
                (diagMidA shl 24) or 0xFFFFFF,
                (diagEdgeA shl 24) or 0xFFFFFF,
                0x00FFFFFF,
                0x00FFFFFF,
            ),
            floatArrayOf(0f, 0.42f, 0.488f, 0.512f, 0.60f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawRect(l, t, r, b, glassPaint)

        // 좌상단 테두리와 우하단 테두리를 따라 흐르는 가장자리 유리 광택
        val topA1 = ((if (gType == 3) 0x58 else 0x44) * bgG).toInt().coerceIn(0, 255)
        val topA2 = ((if (gType == 3) 0x1E else 0x14) * bgG).toInt().coerceIn(0, 255)
        glassPaint.shader = gradients.linear(
            0f, -extra, 0f, h * 0.34f,
            intArrayOf((topA1 shl 24) or 0xFFFFFF, (topA2 shl 24) or 0xFFFFFF, 0x00FFFFFF),
            floatArrayOf(0f, 0.45f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawRect(l, t, r, b, glassPaint)

        val brA1 = ((if (gType == 3) 0x1E else 0x14) * bgG).toInt().coerceIn(0, 255)
        val brA2 = ((if (gType == 3) 0x52 else 0x3E) * bgG).toInt().coerceIn(0, 255)
        glassPaint.shader = gradients.linear(
            w * 0.38f, h * 0.66f, w, h,
            intArrayOf(0x00FFFFFF, (brA1 shl 24) or 0xFFFFFF, (brA2 shl 24) or 0xFFFFFF),
            floatArrayOf(0f, 0.62f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawRect(l, t, r, b, glassPaint)
        }
        glassPaint.shader = null
    }

    /**
     * 이어 붙은 전복붙 탭의 유리 바탕. 판과 같은 표면을 [alpha](0~255)만큼 투명하게 그리고,
     * 테두리를 따라 흐르는 안쪽 림 반사는 유리 강도 그대로 선명하게 유지한다.
     */
    fun drawFrostTabSurface(canvas: Canvas, tabW: Float, tabH: Float, rlb: Float = tabRadiusFor(tabW, tabH), rrb: Float = tabRadiusFor(tabW, tabH)) {
        ensureFrostBitmaps()
        val shift = if (frostTabOffsetYpx > 0f) frostTabOffsetYpx else tabH + fnTabGapPx()
        canvas.save()
        canvas.translate(-frostTabLeftPx, shift)
        drawFrostSurface(canvas, frostTabLeftPx, -shift, frostTabLeftPx + tabW, -shift + tabH)
        canvas.restore()
        if (glassType >= 0 && bgGlassStrength > 0.01f) {
            val bgG = bgGlassStrength.coerceIn(0f, 1f)
            val r = tabRadiusFor(tabW, tabH)
            if (effGlass == 3) {
                optics.draw3dDomeOptics(canvas, RectF(0f, 0f, tabW, tabH), r, r, rrb, rlb, bgG, isPlate = true, skipBottom = fnTabDocked)
            } else {
                val ins = 1.6f * density
                glassPaint.style = Paint.Style.STROKE
                glassPaint.color = 0xFFFFFFFF.toInt()
                glassPaint.strokeWidth = 1.4f * density
                glassPaint.shader = frostInnerRimShader(tabW, tabH, bgG)
                val ir = (r - ins).coerceAtLeast(0f)
                val irbL = if (rlb <= 0.5f) 0f else (rlb - ins).coerceAtLeast(0f)
                val irbR = if (rrb <= 0.5f) 0f else (rrb - ins).coerceAtLeast(0f)
                if (kotlin.math.abs(irbL - ir) < 0.5f && kotlin.math.abs(irbR - ir) < 0.5f) {
                    canvas.drawRoundRect(ins, ins, tabW - ins, tabH - ins, ir, ir, glassPaint)
                } else {
                    canvas.save()
                    if (fnTabDocked) {
                        canvas.clipOutRect(0f, tabH - 0.5f * density, tabW, tabH + 1f)
                    }
                    val innerPath = Path().apply {
                        addRoundRect(
                            RectF(ins, ins, tabW - ins, tabH - ins),
                            floatArrayOf(ir, ir, ir, ir, irbR, irbR, irbL, irbL),
                            Path.Direction.CW,
                        )
                    }
                    canvas.drawPath(innerPath, glassPaint)
                    canvas.restore()
                }
                glassPaint.shader = null
                glassPaint.style = Paint.Style.FILL
            }
        }
    }

    /** 가장자리 바깥 림 그라데이션: 좌상단 테두리와 우하단 테두리를 따라 흐르는 빛반사 */
    fun frostRimShader(w: Float, h: Float, strength: Float = if (glassType >= 0) bgGlassStrength else 1f): Shader {
        val s = strength.coerceIn(0f, 1f)
        val cols = IntArray(rimBaseColors.size) { scaleAlpha(rimBaseColors[it], s) }
        return gradients.linear(0f, 0f, w, h, cols, rimBaseStops, Shader.TileMode.CLAMP)
    }

    /** 가장자리 안쪽 부드러운 림 그라데이션: 테두리 곡선을 따라 은은하게 감싸는 빛반사 */
    fun frostInnerRimShader(w: Float, h: Float, strength: Float = if (glassType >= 0) bgGlassStrength else 1f): Shader {
        val s = strength.coerceIn(0f, 1f)
        val cols = IntArray(innerRimBaseColors.size) { scaleAlpha(innerRimBaseColors[it], s) }
        return gradients.linear(0f, 0f, w, h, cols, rimBaseStops, Shader.TileMode.CLAMP)
    }

    private fun drawFrostPlate(canvas: Canvas) {
        ensureFrostBitmaps()
        val w = width.toFloat(); val h = height.toFloat()
        val bgG = if (glassType >= 0) bgGlassStrength.coerceIn(0f, 1f) else 1f
        val layer = canvas.saveLayer(0f, 0f, w, h, null)
        val rPlate = plateRadiusFor(w, h); val rl = rPlate; val rr = rPlate
        glassPath.rewind()
        glassPath.addRoundRect(RectF(0f, 0f, w, h), floatArrayOf(rl, rl, rr, rr, 0f, 0f, 0f, 0f), Path.Direction.CW)
        canvas.save()
        canvas.clipPath(glassPath)
        drawFrostSurface(canvas, 0f, 0f, w, h)
        canvas.restore()
        // 맨 위 띠는 반투명(뒤 앱이 비침) → 아래로 부드럽게 불투명해져 판과 이어진다 (단, 보조탭이 이어진 구간은 이어진 유리로 유지)
        if (!(fnTabDocked && fnTab)) {
            fadeMaskPaint.shader = gradients.linear(0f, 0f, 0f, frostFadePx(), ((frostFadeAlpha * 255f).toInt().coerceIn(0, 255) shl 24) or 0x00FFFFFF, 0xFFFFFFFF.toInt(), Shader.TileMode.CLAMP)
            canvas.drawRect(0f, 0f, w, h, fadeMaskPaint)
        }
        canvas.restoreToCount(layer)
        // 테두리를 따라 빛나는 이중 림 (셰이더 설정 전 반드시 color=0xFFFFFFFF로 alpha=255 복원)
        canvas.save()
        if (fnTabDocked && fnTab && bgGlassOn) {
            val tw = fnTabWidthPx()
            val th = fnTabHeightPx()
            val ty = -frostTabOffsetYpx
            val tr = tabRadiusFor(tw, th, true)
            val tabClipPath = Path().apply {
                addRoundRect(
                    RectF(frostTabLeftPx + 0.5f * density, ty, frostTabLeftPx + tw - 0.5f * density, ty + th),
                    floatArrayOf(tr, tr, tr, tr, tr, tr, tr, tr),
                    Path.Direction.CW,
                )
            }
            canvas.clipOutPath(tabClipPath)
        }
        glassPaint.style = Paint.Style.STROKE
        glassPaint.shader = null

        if (effGlass == 3) {
            // 3D 모드: fadeMaskPaint 이후에 그려 판 테두리 림과 상·하단 돔 반사가 지워지지 않고 선명하게 유지됨
            optics.draw3dDomeOptics(canvas, RectF(0f, 0f, w, h), rl, rr, 0f, 0f, bgG, isPlate = true)
        } else {
            glassPaint.color = 0xFFFFFFFF.toInt()
            glassPaint.strokeWidth = 2.0f * density
            glassPaint.shader = frostRimShader(w, h, bgG)
            canvas.drawPath(glassPath, glassPaint)
            glassPaint.strokeWidth = 1.4f * density
            glassPaint.shader = frostInnerRimShader(w, h, bgG)
            canvas.save()
            val ins = 2.2f * density
            canvas.translate(ins, ins)
            canvas.scale((w - 2 * ins) / w, (h - 2 * ins) / h)
            canvas.drawPath(glassPath, glassPaint)
            canvas.restore()
        }
        canvas.restore()
        glassPaint.shader = null
        glassPaint.style = Paint.Style.FILL
    }


    private val refractPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val refractMask = Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT) }
    private val refractCh = arrayOf(
        ColorMatrixColorFilter(ColorMatrix(floatArrayOf(1f,0f,0f,0f,0f, 0f,0f,0f,0f,0f, 0f,0f,0f,0f,0f, 0f,0f,0f,0f,255f))),
        ColorMatrixColorFilter(ColorMatrix(floatArrayOf(0f,0f,0f,0f,0f, 0f,1f,0f,0f,0f, 0f,0f,0f,0f,0f, 0f,0f,0f,0f,255f))),
        ColorMatrixColorFilter(ColorMatrix(floatArrayOf(0f,0f,0f,0f,0f, 0f,0f,0f,0f,0f, 0f,0f,1f,0f,0f, 0f,0f,0f,0f,255f))),
    )
    private val refractRect = RectF()

    /** 3D 키 가장자리 굴절: 키 안쪽 8dp 띠에 뒷배경을 1.28배 확대해 비추고 R·B 채널을 2dp 어긋나게 해 색수차를 낸다 (시안 2단계) */
    private val refractAdd = PorterDuffXfermode(PorterDuff.Mode.ADD)

    private fun drawEdgeRefraction(canvas: Canvas, r: RectF, radius: Float, strength: Float, tabShiftX: Float, tabShiftY: Float) {
        val bmp = frostBlur ?: return
        if (strength <= 0.01f || r.width() < 16f * density || r.height() < 16f * density) return
        val gain = 1.28f
        val band = 8f * density
        val shift = 2f * density
        if (band < 1f) return
        val cx = r.centerX(); val cy = r.centerY()
        val bx = cx + tabShiftX; val by = cy + frostExtraTopPx() + tabShiftY
        val layer = canvas.saveLayerAlpha(r, (strength * 255f).toInt().coerceIn(0, 255))
        for (i in 0..2) {
            val dx = when (i) { 0 -> shift; 2 -> -shift; else -> 0f }
            refractPaint.colorFilter = refractCh[i]
            refractPaint.xfermode = if (i == 0) null else refractAdd
            canvas.save()
            canvas.translate(cx + dx, cy)
            canvas.scale(gain, gain)
            canvas.translate(-bx, -by)
            canvas.drawBitmap(bmp, 0f, 0f, refractPaint)
            canvas.restore()
        }
        refractPaint.colorFilter = null; refractPaint.xfermode = null
        // 안쪽은 지워 가장자리 띠만 남긴다 (여러 겹으로 안쪽 경계를 부드럽게)
        val steps = 4
        for (k in 0 until steps) {
            val inset = band * (0.55f + 0.45f * k / (steps - 1))
            refractMask.alpha = if (k == steps - 1) 255 else 255 / steps * (k + 1)
            refractRect.set(r.left + inset, r.top + inset, r.right - inset, r.bottom - inset)
            val rr = (radius - inset).coerceAtLeast(2f)
            canvas.drawRoundRect(refractRect, rr, rr, refractMask)
        }
        canvas.restoreToCount(layer)
    }

    private val keyPath = Path()
    private val icons = KeyIcons(density, paint)

    /**
     * 판 위의 키(및 전복붙 탭 버튼): 맑은 유리·3D 유리 효과를 그린다.
     * 모든 셰이더 호출 전 glassPaint.color = 0xFFFFFFFF.toInt() (alpha=255)를 보장해
     * 키 투명도(keyOpacity)가 낮거나 반투명 기능키여도 유리 질감이 100% 선명하게 표현된다.
     */
    internal fun drawFrostKey(canvas: Canvas, r: RectF, radius: Float, tint: Int, pressed: Boolean, tabShiftX: Float = 0f, tabShiftY: Float = 0f, pressT: Float = if (pressed) 1f else 0f) {
        val keyG = if (glassType >= 0) keyGlassStrength.coerceIn(0f, 1f) else 1f
        val gType = effGlass
        keyPath.rewind()
        keyPath.addRoundRect(r, radius, radius, Path.Direction.CW)
        glassPaint.shader = null
        glassPaint.style = Paint.Style.FILL
        // ① 그림자: 3D 모드는 아래쪽 어두운 음영을 없애고 맑은 유리 외곽 윤곽만 은은하게 둔다
        canvas.save()
        canvas.clipOutPath(keyPath)
        if (gType == 3) {
            // 3D 모드: 바깥쪽에도 검정·회색 음영 없이 순수 유리 테두리로만 분리
        } else if (theme.frostStyle == 7) {
            glassPaint.color = scaleAlpha(0x2873685C, keyG)
            canvas.drawRoundRect(r.left + density, r.top + 1.8f * density, r.right - density, r.bottom + 1.8f * density, radius, radius, glassPaint)
        } else {
            glassPaint.color = scaleAlpha(0x1A000000, keyG)
            canvas.drawRoundRect(r.left - density, r.top + 2 * density, r.right + density, r.bottom + 4 * density, radius + density, radius + density, glassPaint)
            glassPaint.color = scaleAlpha(0x36000000, keyG)
            canvas.drawRoundRect(r.left, r.top + density, r.right, r.bottom + 1.5f * density, radius, radius, glassPaint)
        }
        canvas.restore()

        // ② 색입힌 투명 면 (뒷배경 굴절 블러를 투과. 테마 기본 유리(-1)는 단색 면)
        val useBlurRefract = glassType >= 0
        if (useBlurRefract) {
            canvas.save()
            canvas.clipPath(keyPath)
            frostKeyBlur?.let { kb ->
                val et = frostExtraTopPx()
                val ox = 2.8f * density
                val oy = 2.2f * density
                val sx = (r.left + tabShiftX + ox).toInt().coerceIn(0, kb.width - 1)
                val sy = (r.top + et + tabShiftY + oy).toInt().coerceIn(0, kb.height - 1)
                val ex = (r.right + tabShiftX + ox).toInt().coerceIn(sx + 1, kb.width)
                val ey = (r.bottom + et + tabShiftY + oy).toInt().coerceIn(sy + 1, kb.height)
                val src = Rect(sx, sy, ex, ey)
                if (src.width() > 0 && src.height() > 0) {
                    glassPaint.color = 0xFFFFFFFF.toInt()
                    glassPaint.alpha = (keyG * 175f).toInt().coerceIn(0, 205)
                    glassPaint.colorFilter = backdropSaturation      // 뒷배경 색을 키가 머금도록 채도를 올린다 (Liquid Glass tint)
                    canvas.drawBitmap(kb, src, r, glassPaint)
                    glassPaint.colorFilter = null
                }
            }
            val base = if (pressed) withKeyOpacity(theme.keyPressed) else tint
            val baseA = (base ushr 24) and 0xFF
            val cr = (base ushr 16) and 0xFF
            val cg = (base ushr 8) and 0xFF
            val cb = base and 0xFF
            val rgb = base and 0x00FFFFFF
            val lr = (cr * 0.78f + 255 * 0.22f).toInt().coerceIn(0, 255)
            val lg = (cg * 0.78f + 255 * 0.22f).toInt().coerceIn(0, 255)
            val lb = (cb * 0.78f + 255 * 0.22f).toInt().coerceIn(0, 255)
            val liftRgb = (lr shl 16) or (lg shl 8) or lb
            val glassTrans = if (glassType >= 0 && keyOpacity < 0.99f) (1f - 0.24f * keyG) else 1f
            if (gType == 3) {
                val uniA = (baseA * glassTrans).toInt().coerceIn(0, 255)
                glassPaint.shader = null
                glassPaint.color = (uniA shl 24) or rgb
                canvas.drawRoundRect(r, radius, radius, glassPaint)
            } else {
                val aTop = (baseA * 1.02f * glassTrans).toInt().coerceIn(0, 255)
                val aMid = (baseA * 0.74f * glassTrans).toInt().coerceIn(0, 255)
                val aBot = (baseA * 0.90f * glassTrans).toInt().coerceIn(0, 255)
                glassPaint.color = 0xFFFFFFFF.toInt()
                glassPaint.shader = gradients.linear(
                    r.left, r.top, r.right, r.bottom,
                    intArrayOf((aTop shl 24) or liftRgb, (aMid shl 24) or rgb, (aBot shl 24) or rgb),
                    floatArrayOf(0f, 0.5f, 1f),
                    Shader.TileMode.CLAMP,
                )
                canvas.drawRoundRect(r, radius, radius, glassPaint)
                glassPaint.shader = null
            }
            canvas.restore()
        } else {
            glassPaint.color = if (pressed) withKeyOpacity(theme.keyPressed) else tint
            canvas.drawRoundRect(r, radius, radius, glassPaint)
        }

        // 글래스 효과 적용 시 키 본체를 한 톤 어둡게 눌러 유리 림·돔 반사 대비 강화 (keyOpacity=0%면 투명 유지)
        if (keyG > 0.01f && keyOpacity > 0.01f) {
            val darkKeyA = (0x18 * keyG * keyOpacity.coerceIn(0f, 1f)).toInt().coerceIn(0, 255)
            if (darkKeyA > 0) {
                glassPaint.shader = null
                glassPaint.color = (darkKeyA shl 24) or 0x000000
                canvas.drawRoundRect(r, radius, radius, glassPaint)
            }
        }

        // ③④ 면 위의 유리 질감 (셰이더 호출 전 반드시 color=0xFFFFFFFF로 alpha=255 복원!)
        glassPaint.color = 0xFFFFFFFF.toInt()
        canvas.save()
        canvas.clipPath(keyPath)
        val h = r.height(); val w = r.width()
        if (gType != 3) {
            val topA = (0x5E * keyG).toInt().coerceIn(0, 255)
            val topMidA = (0x1A * keyG).toInt().coerceIn(0, 255)
            val botMidA = (0x18 * keyG).toInt().coerceIn(0, 255)
            val botA = (0x46 * keyG).toInt().coerceIn(0, 255)
            glassPaint.shader = gradients.linear(
                0f, r.top, 0f, r.bottom,
                intArrayOf(
                    (topA shl 24) or 0xFFFFFF,
                    (topMidA shl 24) or 0xFFFFFF,
                    0x00FFFFFF,
                    0x00FFFFFF,
                    (botMidA shl 24) or 0xFFFFFF,
                    (botA shl 24) or 0xFFFFFF,
                ),
                floatArrayOf(0f, 0.22f, 0.36f, 0.64f, 0.78f, 1f),
                Shader.TileMode.CLAMP,
            )
            canvas.drawRect(r, glassPaint)

            val tlEdgeA = (0x4C * keyG).toInt().coerceIn(0, 255)
            val brEdgeA = (0x54 * keyG).toInt().coerceIn(0, 255)
            glassPaint.shader = gradients.linear(
                r.left, r.top, r.right, r.bottom,
                intArrayOf(
                    (tlEdgeA shl 24) or 0xFFFFFF,
                    0x00FFFFFF,
                    0x00FFFFFF,
                    (brEdgeA shl 24) or 0xFFFFFF,
                ),
                floatArrayOf(0f, 0.26f, 0.74f, 1f),
                Shader.TileMode.CLAMP,
            )
            canvas.drawRect(r, glassPaint)
        }

        if (gType == 1) {
            // 블러: 서리 낀 젖빛 확산 광택을 키캡 내부에 은은하게 추가
            val frostInnerA = (0x34 * keyG).toInt().coerceIn(0, 255)
            glassPaint.shader = gradients.radial(
                r.centerX(), r.centerY(), max(w, h) * 0.65f,
                intArrayOf(0x08FFFFFF, (frostInnerA shl 24) or 0xFFFFFF),
                floatArrayOf(0.2f, 1f),
                Shader.TileMode.CLAMP,
            )
            canvas.drawRoundRect(r, radius, radius, glassPaint)
        } else if (gType == 3) {
            // 3D: 좌상단 사선 곡면 경계 반사면 + 상·하단 테두리 응축 후 소멸 효과
            drawEdgeRefraction(canvas, r, radius, keyG, tabShiftX, tabShiftY)
            optics.draw3dDomeOptics(canvas, r, radius, radius, radius, radius, keyG, isPlate = false)
        }
        // 인터랙티브 글래스: 누르는 동안 유리가 은은하게 밝아진다 (번쩍이는 효과 없이 자연스럽게)
        if (pressT > 0.001f) {
            glassPaint.shader = null
            glassPaint.color = ((0x2E * pressT * keyG.coerceAtLeast(0.4f)).toInt().coerceIn(0, 255) shl 24) or 0xFFFFFF
            canvas.drawRoundRect(r, radius, radius, glassPaint)
        }
        glassPaint.shader = null
        canvas.restore()

        // ⑤ 테두리를 따라 빛나는 이중 유리 림 (3D는 4면이 균일하게 밝은 유리 베벨 테두리 + 얇은 어두운 외곽선)
        glassPaint.style = Paint.Style.STROKE
        if (gType == 3) {
            // 3D 모드: 테두리가 내부 광학 함수에서 0dp 경계 안쪽으로 통합되어 그려지므로 별도 외곽 림 생략
        } else {
            glassPaint.color = 0xFFFFFFFF.toInt()
            val innerIns = 1.2f * density
            glassPaint.strokeWidth = 1.25f * density
            glassPaint.shader = gradients.linear(
                r.left, r.top, r.right, r.bottom,
                intArrayOf(
                    scaleAlpha(0x9CFFFFFF.toInt(), keyG),
                    scaleAlpha(0x50FFFFFF, keyG),
                    scaleAlpha(0x0AFFFFFF, keyG),
                    scaleAlpha(0x0AFFFFFF, keyG),
                    scaleAlpha(0x54FFFFFF, keyG),
                    scaleAlpha(0xA8FFFFFF.toInt(), keyG),
                ),
                floatArrayOf(0f, 0.28f, 0.46f, 0.54f, 0.72f, 1f),
                Shader.TileMode.CLAMP,
            )
            val ir = (radius - innerIns).coerceAtLeast(0f)
            canvas.drawRoundRect(r.left + innerIns, r.top + innerIns, r.right - innerIns, r.bottom - innerIns, ir, ir, glassPaint)

            val rimW = 1.15f * density
            glassPaint.strokeWidth = rimW
            glassPaint.shader = gradients.linear(
                r.left, r.top, r.right, r.bottom,
                intArrayOf(
                    scaleAlpha(0xFFFFFFFF.toInt(), keyG),
                    scaleAlpha(0xDCFFFFFF.toInt(), keyG),
                    scaleAlpha(0x34FFFFFF, keyG),
                    scaleAlpha(0x34FFFFFF, keyG),
                    scaleAlpha(0xDCFFFFFF.toInt(), keyG),
                    scaleAlpha(0xFFFFFFFF.toInt(), keyG),
                ),
                floatArrayOf(0f, 0.26f, 0.45f, 0.55f, 0.74f, 1f),
                Shader.TileMode.CLAMP,
            )
            val hh = rimW / 2f
            canvas.drawRoundRect(r.left + hh, r.top + hh, r.right - hh, r.bottom - hh, radius, radius, glassPaint)
        }
        glassPaint.shader = null
        glassPaint.style = Paint.Style.FILL
    }

    /** 비글래스/글래스0% 테마에서도 보조탭 배경이 키보드 본판의 그라데이션·색상과 자연스럽게 이어지도록 그린다 */
    fun drawPlainTabSurface(canvas: Canvas, tabW: Float, tabH: Float, platePath: Path) {
        val kbW = width.toFloat().coerceAtLeast(tabW)
        val kbH = height.toFloat().coerceAtLeast(tabH)
        val shader = theme.backgroundShader(kbW, kbH)
        if (shader == null) {
            bgPaint.shader = null
            bgPaint.color = withBgOpacity(if (theme.frost) theme.backgroundMid else theme.background)
            canvas.drawPath(platePath, bgPaint)
        } else {
            val shift = if (frostTabOffsetYpx > 0f) frostTabOffsetYpx else tabH + fnTabGapPx()
            val m = android.graphics.Matrix().apply { setTranslate(-frostTabLeftPx, shift) }
            shader.setLocalMatrix(m)
            bgPaint.color = 0xFFFFFFFF.toInt()
            bgPaint.shader = shader
            bgPaint.alpha = 255
            canvas.drawPath(platePath, bgPaint)
            bgPaint.alpha = (bgOpacity * 255f).toInt().coerceIn(0, 255)
            bgPaint.shader = null
        }
    }

    /** 왼쪽 숫자 띠(1~0) 뒷배경에 옆·아래 키와의 여백 중간까지 부드럽게 번지는 그라데이션 음영을 그린다 */
    private fun drawLeftNumberStripShade(canvas: Canvas) {
        val alpha = (leftNumberDarkStrength.coerceIn(0f, 1f) * 185f + 0.5f).toInt().coerceIn(0, 185)
        if (alpha <= 0) return
        val w = width.toFloat(); val h = height.toFloat()
        val rPlate = plateRadiusFor(w, h, theme.frost || bgGlassOn || keyGlassOn)
        val sideRightInner = sideCells.maxOf { it.inner.right }
        val letterLeftInner = rowCells.firstOrNull()?.firstOrNull()?.inner?.left
        val right = (if (letterLeftInner != null && letterLeftInner > sideRightInner) {
            (sideRightInner + letterLeftInner) / 2f
        } else {
            stripRightPx()
        }).coerceIn(0f, w)
        val sideBottomInner = sideCells.maxOf { it.inner.bottom }
        val bottomRowTopInner = rowCells.lastOrNull()?.firstOrNull()?.inner?.top
        val fullHeight = fnTab || bottomRowTopInner == null || bottomRowTopInner <= sideBottomInner
        val bottom = (if (fullHeight) h else (sideBottomInner + bottomRowTopInner!!) / 2f).coerceIn(0f, h)
        if (right <= 1f || bottom <= 1f) return

        val rShade = min(rPlate, min(right, bottom) / 2f)
        keyPath.rewind()
        keyPath.addRoundRect(RectF(0f, 0f, right, bottom), rShade, rShade, Path.Direction.CW)
        canvas.save()
        canvas.clipPath(keyPath)

        // 좌상단→우하단 은은한 그라데이션 (끝에서도 65% 농도를 유지해 4방향 둥근 모서리가 또렷하게 보이도록)
        val aMid = (alpha * 0.85f + 0.5f).toInt().coerceIn(0, 255)
        val aEdge = (alpha * 0.65f + 0.5f).toInt().coerceIn(0, 255)
        bgPaint.color = 0xFFFFFFFF.toInt()
        bgPaint.shader = gradients.linear(
            0f, 0f, right, bottom,
            intArrayOf(alpha shl 24, aMid shl 24, aEdge shl 24),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawRect(0f, 0f, right, bottom, bgPaint)
        bgPaint.shader = null
        canvas.restore()
    }

    private val keysClipPath = Path()
    private val nubGapPath = Path()

    /** 키 클립 경로를 마지막으로 만든 조건 (같으면 다시 만들지 않는다: 매 프레임 Path.op를 피함) */
    private var clipForCells: List<Cell>? = null
    private var clipForNub: PointF? = null
    private var clipForGlass = false
    private var clipForRadiusDp = Float.NaN

    private fun buildKeysClipPath() {
        val nubNow = if (trackNub) nubCenter()?.let { PointF(it.x, it.y) } else null
        if (clipForCells === cells && clipForNub == nubNow && clipForGlass == keyGlassOn && clipForRadiusDp == keyRadiusDp) return
        clipForCells = cells
        clipForNub = nubNow
        clipForGlass = keyGlassOn
        clipForRadiusDp = keyRadiusDp
        keysClipPath.rewind()
        val useFrostKey = keyGlassOn
        for (cell in cells) {
            val r = cell.inner
            val rad = keyRadiusFor(r, useFrostKey)
            keysClipPath.addRoundRect(r, rad, rad, Path.Direction.CW)
        }
        nubNow?.let { c ->
            val nr = NUB_R_DP * density
            nubGapPath.rewind()
            nubGapPath.addCircle(c.x, c.y, nr + NUB_GAP_DP * density, Path.Direction.CW)
            keysClipPath.op(nubGapPath, Path.Op.DIFFERENCE)
            keysClipPath.addCircle(c.x, c.y, nr, Path.Direction.CW)
        }
    }

    private fun drawPlainPlate(canvas: Canvas, w: Float, h: Float, rPlate: Float) {
        glassPath.rewind()
        glassPath.addRoundRect(RectF(0f, 0f, w, h), floatArrayOf(rPlate, rPlate, rPlate, rPlate, 0f, 0f, 0f, 0f), Path.Direction.CW)
        val shader = theme.backgroundShader(w, h)
        if (shader == null) {
            bgPaint.shader = null
            bgPaint.color = withBgOpacity(theme.background)
            canvas.drawPath(glassPath, bgPaint)
        } else {
            bgPaint.color = 0xFFFFFFFF.toInt()
            bgPaint.shader = shader
            bgPaint.alpha = (bgOpacity * 255f).toInt().coerceIn(0, 255)
            canvas.drawPath(glassPath, bgPaint)
            bgPaint.alpha = 255
            bgPaint.shader = null
        }
    }

    private fun drawBackground(canvas: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        if (bgGlassOn) {
            if (cells.isNotEmpty()) {
                buildKeysClipPath()
                val rPlate = plateRadiusFor(w, h)
                // 키 영역 안에는 유리효과 없는 순수 배경만 깔아 배경 유리 패턴이 키에 비치지 않게 차단
                canvas.save()
                canvas.clipPath(keysClipPath)
                drawPlainPlate(canvas, w, h, rPlate)
                canvas.restore()
                // 키 영역 바깥(여백·테두리)에만 배경 유리효과를 그린다
                val sc = canvas.save()
                canvas.clipOutPath(keysClipPath)
                drawFrostPlate(canvas)
                canvas.restoreToCount(sc)
            } else {
                drawFrostPlate(canvas)
            }
            return
        }
        val rPlate = plateRadiusFor(w, h, theme.frost || keyGlassOn)
        drawPlainPlate(canvas, w, h, rPlate)
    }

    /** 키 아래에 깔리는 것: 배경, 왼쪽 숫자 띠 그늘, 터치 인식 칸 */
    private fun drawBase(canvas: Canvas) {
        drawBackground(canvas)
        if (leftNumberDarkStrength > 0.001f && hasSideStrip && sideCells.isNotEmpty()) {
            drawLeftNumberStripShade(canvas)
        }
        if (showHitZones) drawHitZones(canvas)
    }

    /** 배경과 모든 키(빨콩 포함)를 그린다. [idle]이면 눌림 없이(저장해 둘 그림), 아니면 지금 눌림 정도대로 */
    private fun drawKeyboard(canvas: Canvas, idle: Boolean) {
        drawBase(canvas)
        drawKeys(canvas, idle)
    }

    /** 모든 키(빨콩 포함). 배경은 그리지 않는다 */
    private fun drawKeys(canvas: Canvas, idle: Boolean) {
        val nubLayer = if (trackNub && nubCenter() != null) canvas.saveLayer(null, null) else -1
        for (cell in cells) drawKey(canvas, cell, if (idle) 0f else cell.press)
        if (nubLayer >= 0) drawNubCarved(canvas, nubLayer)
    }

    /** 눌림 애니메이션 진행: 누를 때 빠르게(≈70ms), 뗄 때 조금 느리게(≈130ms). 아직 움직이는 키가 있으면 true */
    private fun advancePress(): Boolean {
        val nowMs = SystemClock.uptimeMillis()
        val dtMs = (nowMs - lastPressFrameMs).coerceIn(1L, 32L).toFloat()
        lastPressFrameMs = nowMs
        var animating = false
        for (cell in cells) {
            val target = if (isPressed(cell)) 1f else 0f
            if (cell.press != target) {
                cell.press = if (target > cell.press) (cell.press + dtMs / PRESS_IN_MS).coerceAtMost(1f)
                else (cell.press - dtMs / PRESS_OUT_MS).coerceAtLeast(0f)
                if (cell.press != target) animating = true
            }
        }
        return animating
    }

    override fun onDraw(canvas: Canvas) {
        if (bgGlassOn || keyGlassOn) ensureFrostBitmaps()
        val pressAnimating = advancePress()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && canvas.isHardwareAccelerated) drawCached(canvas)
        else drawKeyboard(canvas, idle = false)
        for (i in 0 until pointers.size()) pointers.valueAt(i).popup?.let { drawPopup(canvas, it) }
        for (i in 0 until pointers.size()) {
            val p = pointers.valueAt(i)
            drawMoaGuide(canvas, p)
            drawSwipeDouble(canvas, p)
        }
        message?.let { drawMessage(canvas, it) }
        if (undoMark) drawUndoMark(canvas)
        if (pressAnimating && !pressFramePosted) {      // 눌림 애니메이션이 끝날 때까지 다음 프레임 예약 (저장해 둔 그림은 그대로)
            pressFramePosted = true
            postOnAnimation(pressFrame)
        }
    }

    // ---------------------------------------------------------------- 저장해 둔 키보드 그림
    // 키를 누를 때마다 유리 효과까지 키 40여 개를 매 프레임 새로 그리면 느려진다.
    // 안 눌린 키보드 전체를 한 번 그려 GPU에 저장해 두고, 매 프레임은 그 그림 + 눌림이 움직이는 키 자리만 새로 그린다.
    // 움직이는 키 자리의 배경도 저장해 둔 배경 그림(유리판)을 그대로 쓴다 (유리판을 매 프레임 다시 그리지 않게).
    // 키 글자는 쉬프트에 따라 바뀌므로 키보드 그림은 쉬프트 상태마다 따로 저장한다 (쉬프트를 켜고 끌 때 전체를 다시 그리지 않게).
    // 그림이 바뀌는 설정·상태 변화는 모두 invalidate()를 부르므로 그때 다시 그린다. 눌림·쉬프트만 바뀔 때는 [redrawPress]를 쓴다.

    /** 저장해 둔 그림 하나와, 그 그림을 그린 때의 상태 */
    @androidx.annotation.RequiresApi(Build.VERSION_CODES.Q)
    private class Pic(val node: android.graphics.RenderNode) {
        var gen = -1
        var cells: List<Cell>? = null
        /** 키보드 창이 숨겨지면 시스템이 그린 내용을 버릴 수 있다(hasDisplayList = false). 그때도 다시 그린다 */
        fun stale(gen: Int, cells: List<Cell>, w: Int, h: Int) =
            !node.hasDisplayList() || this.gen != gen || this.cells !== cells || node.width != w || node.height != h
    }

    /** invalidate() 때마다 1씩 오른다: 저장해 둔 그림이 이 값과 다르면 다시 그린다 */
    private var staticGen = 0
    private var basePic: Pic? = null
    private val keyboardPics = HashMap<ShiftState, Pic>()
    private val regions = ArrayList<RectF>()
    private val regionTmp = RectF()
    private var pressFramePosted = false
    private val pressFrame = Runnable { pressFramePosted = false; redrawPress() }

    /** 저장해 둔 그림은 그대로 두고 화면만 다시 그린다 (눌림·말풍선·안내처럼 저장한 그림 위에 얹히는 것만 바뀔 때) */
    private fun redrawPress() = invalidate(0, 0, width, height)

    override fun invalidate() {
        staticGen++
        super.invalidate()
    }

    /** 키 [c]를 다시 그릴 때 덮어야 하는 자리: 터치 칸 + 그림자까지 (정수 픽셀로 맞춰 저장한 그림과 틈 없이 맞물리게) */
    private fun regionOf(c: Cell, out: RectF) {
        out.set(c.inner.left - 2f * density, c.inner.top - density, c.inner.right + 2f * density, c.inner.bottom + 5f * density)
        out.union(c.rect)
        out.set(kotlin.math.floor(out.left), kotlin.math.floor(out.top), kotlin.math.ceil(out.right), kotlin.math.ceil(out.bottom))
    }

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.Q)
    private fun layerPic(name: String) = Pic(android.graphics.RenderNode(name).also { it.setUseCompositingLayer(true, null) })

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.Q)
    private fun drawCached(canvas: Canvas) {
        val w = width; val h = height
        if (w <= 0 || h <= 0) return
        val base = basePic ?: layerPic("keyboard-base").also { basePic = it }
        if (base.stale(staticGen, cells, w, h)) {
            base.node.setPosition(0, 0, w, h)
            val bc = base.node.beginRecording(w, h)
            try { drawBase(bc) } finally { base.node.endRecording() }
            base.gen = staticGen; base.cells = cells
        }
        val pic = keyboardPics.getOrPut(shiftState) { layerPic("keyboard") }
        val node = pic.node
        if (pic.stale(staticGen, cells, w, h)) {
            node.setPosition(0, 0, w, h)
            val rc = node.beginRecording(w, h)
            try { rc.drawRenderNode(base.node); drawKeys(rc, idle = true) } finally { node.endRecording() }
            pic.gen = staticGen; pic.cells = cells
        }
        var n = 0
        for (cell in cells) {
            if (cell.press <= 0f) continue
            if (regions.size <= n) regions.add(RectF())
            regionOf(cell, regions[n++])
        }
        if (n == 0) { canvas.drawRenderNode(node); return }
        canvas.save()
        for (i in 0 until n) canvas.clipOutRect(regions[i])
        canvas.drawRenderNode(node)
        canvas.restore()
        // 움직이는 키 자리: 겹치는 곳은 앞 자리에만 속하게 해서 한 번씩만 그린다
        val nub = if (trackNub) nubCenter() else null
        val nubReach = (NUB_R_DP * 1.15f + NUB_GAP_DP + 4f) * density
        for (i in 0 until n) {
            val r = regions[i]
            canvas.save()
            canvas.clipRect(r)
            for (j in 0 until i) canvas.clipOutRect(regions[j])
            canvas.drawRenderNode(base.node)
            val nubHere = nub != null && r.intersects(nub.x - nubReach, nub.y - nubReach, nub.x + nubReach, nub.y + nubReach)
            val layer = if (nubHere) canvas.saveLayer(r, null) else -1
            for (cell in cells) {
                regionOf(cell, regionTmp)
                if (RectF.intersects(regionTmp, r)) drawKey(canvas, cell, cell.press)
            }
            if (layer >= 0) drawNubCarved(canvas, layer)
            canvas.restore()
        }
    }

    /** 키 하나 (눌림 정도 [pressT] 0~1) */
    private fun drawKey(canvas: Canvas, cell: Cell, pressT: Float) {
        val key = cell.key
        val isSpecial = key.type !in NORMAL_STYLE_TYPES || key.type == KeyType.VOICE      // 음성인식 키도 쉬프트·이모티콘 키와 같은 배경색
        val idleColor = when {
            key.type == KeyType.VOICE && voiceListening -> theme.accent
            key.type == KeyType.SHIFT && shiftState != ShiftState.OFF -> theme.keyPressed
            key.type == KeyType.ENTER -> theme.enterKey
            // 규칙: 전체·복사·붙임 키는 쉬프트 등과 같은 기능키 색 (테마마다 다르게 보이지 않게)
            key.type == KeyType.SPACE || key.type == KeyType.BACKSPACE || key.type == KeyType.SHIFT || key.type == KeyType.EMOJI || key.type == KeyType.VOICE ||
                key.type in FN_TYPES ||
                (keyboardLayout != Layouts.numberPad && cell.rect.top >= spaceRowTopPx() - 1f && (key.label == "," || key.label == ".")) ->
                if (theme.spaceKey != 0) theme.spaceKey else theme.specialKey
            isDigitKey(key) -> if (theme.spaceKey != 0) theme.spaceKey else theme.numberKey
            isSpecial || cell.duplicate -> theme.specialKey
            else -> theme.key
        }
        paint.color = withKeyOpacity(if (pressT > 0f) lerpColor(idleColor, theme.keyPressed, easeOut(pressT)) else idleColor)
        // 눌림 피드백(ui-ux-pro-max: active scale 0.95~0.97): 누르는 순간 키가 살짝 작아져 즉각 반응이 보인다 (쉬프트는 크기 유지)
        val r = if (pressT > 0.001f && key.type != KeyType.SHIFT) RectF(cell.inner).apply {
            val k = PRESS_SCALE_INSET * easeOut(pressT)
            inset(cell.inner.width() * k, cell.inner.height() * k)
        } else cell.inner
        val useFrostKey = keyGlassOn
        val radius = keyRadiusFor(r, useFrostKey)
        if (useFrostKey) {
            drawFrostKey(canvas, r, radius, paint.color, false, pressT = easeOut(pressT))
        } else if (theme.keyShadow) {
            val keep = paint.color
            paint.color = 0x26000000
            canvas.drawRoundRect(r.left, r.top + 1.5f * density, r.right, r.bottom + 1.5f * density, radius, radius, paint)
            paint.color = keep
        }
        if (!useFrostKey) canvas.drawRoundRect(r.left, r.top, r.right, r.bottom, radius, radius, paint)
        if (theme.keyBorder != 0 && !useFrostKey) {
            borderPaint.strokeWidth = density
            borderPaint.color = theme.keyBorder
            val h = density / 2f
            canvas.drawRoundRect(r.left + h, r.top + h, r.right - h, r.bottom - h, radius, radius, borderPaint)
        }
        if (highlightKeyLabel != null && key.type == KeyType.CHAR && key.label == highlightKeyLabel) {
            borderPaint.strokeWidth = 2.5f * density
            borderPaint.color = theme.accent
            val h = 1.25f * density
            canvas.drawRoundRect(r.left + h, r.top + h, r.right - h, r.bottom - h, radius, radius, borderPaint)
        }

        // 스페이스바: 글자 대신 언어 표시. 나눠쓰기에서 스페이스바가 둘로 갈라져도 왼쪽에만 그린다
        if (key.type == KeyType.SPACE) {
            if (cell.rect.left < width / 2f) drawLanguageIndicator(canvas, r)
            return
        }
        val label = when {
            key.type == KeyType.SHIFT && shiftState == ShiftState.LOCK -> "⇪"
            else -> key.labelFor(shiftState != ShiftState.OFF)
        }
        if (label.isEmpty()) return
        paint.color = if (key.type == KeyType.VOICE && voiceListening) theme.onAccent else theme.text
        val size = when {
            key.type == KeyType.SPACE -> 0.26f
            key.type in TOOLBAR_ACTION_TYPES -> 0.34f
            isSpecial -> 0.30f
            else -> 0.40f
        }
        // 글자 크기는 키 높이를 따르되, 줄이 높아진 자판(숫자 왼쪽·모아키)에서 글자가 너무 커지지 않게 기본 키 높이까지만
        // 글자 크기는 키의 가로·세로 중 작은 쪽을 따른다 (높이는 기본 키 높이까지만, 가로는 1.35배로 환산). 기본 크기는 1dp 키웠다
        paint.textSize = (labelRefPx(cell) * size * theme.textScale + LABEL_BONUS_DP * density) * fontScale
        if (key.type in FN_TYPES || key.type == KeyType.VOICE || key.type == KeyType.EMOJI) {
            paint.textSize *= 0.70f
        }
        if (key.type == KeyType.SPACE || cell.duplicate) paint.alpha = 140
        if (useFrostKey && effGlass == 3) {
            paint.setShadowLayer(1.6f * density, 0f, 0.9f * density, 0x48000000)
        }
        if (key.type == KeyType.EMOJI) {
            icons.drawEmojiIcon(canvas, r, paint.textSize, paint.color)
        } else if (key.type == KeyType.VOICE) {
            icons.drawMicIcon(canvas, r, paint.textSize, paint.color)
        } else if (key.type == KeyType.SHIFT) {
            icons.drawShiftIcon(canvas, r, paint.textSize, paint.color, shiftState == ShiftState.LOCK)
        } else {
            drawCentered(canvas, label, r)
        }
        if (useFrostKey && effGlass == 3) paint.clearShadowLayer()
        paint.alpha = 255

        // 꾹 누르기 후보가 있는 글자 키: 오른쪽 위에 작은 힌트 (키 둥글기가 커질수록 45° 대각선 안쪽으로 이동해 둥근 모서리 밖으로 벗어나지 않게 함)
        if (key.type == KeyType.CHAR && key.hints.isNotEmpty() && key.hints[0].length <= 2) {
            paint.color = theme.text
            paint.alpha = 110
            paint.textSize = labelRefPx(cell) * 0.24f * fontScale
            paint.textAlign = Paint.Align.RIGHT
            val effRad = radius.coerceAtMost(min(r.width(), r.height()) / 2f)
            val diagInset = ((effRad - 6f * density).coerceAtLeast(0f) * 0.28f).coerceAtMost(min(r.width(), r.height()) * 0.14f)
            canvas.drawText(
                key.hints[0],
                r.right - 5f * density - diagInset,
                r.top + paint.textSize + 3f * density + diagInset,
                paint,
            )
            paint.textAlign = Paint.Align.CENTER
            paint.alpha = 255
        }
    }

    /**
     * 모아키: 자음을 누르면 바로 모음 안내가 키 둘레에 뜬다 (위 ㅗ, 아래 ㅜ, 오른쪽 ㅏ, 왼쪽 ㅓ, 대각선 ㅡ·ㅣ).
     * 미는 방향의 칸은 강조색으로 바뀌고 완성될 글자(예: "가")를 보여준다. 기호 말풍선이 열리면 숨긴다.
     */
    private fun drawMoaGuide(canvas: Canvas, p: Pointer) {
        val c = p.cell ?: return
        if (keyboardLayout?.moaki != true || !isMoaConsonant(c.key) || p.popup != null || p.ignore || p.cursorDrag) return
        val cons = c.key.output[0]
        val d = keyHeightPx * 0.78f                       // 안내 칸 크기
        val rad = max(c.rect.width(), keyHeightPx) * 1.05f // 키 중심에서 안내 칸까지 거리
        val spots = listOf(          // (각도°, 모음): 3시 ㅏ, 9시 ㅓ, 12시 ㅗ, 6시 ㅜ, 11시·1시 ㅣ, 5시·7시 ㅡ
            0f to 'ㅏ', 180f to 'ㅓ', -90f to 'ㅗ', 90f to 'ㅜ',
            -135f to 'ㅣ', -45f to 'ㅣ', 45f to 'ㅡ', 135f to 'ㅡ',
        )
        val cx = c.rect.centerX(); val cy = c.rect.centerY()
        for ((deg, v) in spots) {
            val rad2 = Math.toRadians(deg.toDouble())
            val x = (cx + rad * kotlin.math.cos(rad2)).toFloat().coerceIn(d / 2f, width - d / 2f)
            val y = (cy + rad * kotlin.math.sin(rad2)).toFloat().coerceAtLeast(d / 2f)
            val box = RectF(x - d / 2f, y - d / 2f, x + d / 2f, y + d / 2f)
            // 미는 각도가 이 칸의 45° 안이면 강조 (같은 ㅣ·ㅡ가 두 칸이라 모음이 아니라 각도로 가린다)
            var diff = abs(deg - p.moaDeg) % 360f
            if (diff > 180f) diff = 360f - diff
            val chosen = p.moaVowel != null && diff <= 22.5f
            paint.style = Paint.Style.FILL
            paint.color = if (chosen) theme.accent else theme.solid(theme.key)
            canvas.drawRoundRect(box, d * 0.3f, d * 0.3f, paint)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 1.5f * density
            paint.color = theme.solid(theme.keyPressed)
            canvas.drawRoundRect(box, d * 0.3f, d * 0.3f, paint)
            paint.style = Paint.Style.FILL
            paint.color = if (chosen) theme.onAccent else theme.text
            paint.textSize = d * (if (chosen) 0.62f else 0.5f)
            drawCentered(canvas, v.toString(), box)
        }
        // 지금 긋고 있는 모음으로 완성될 글자(예: ㄱ + ㅘ → "과")를 눌린 키 자리에 보여준다
        p.moaVowel?.let { mv ->
            val syl = com.mbt.keyboard.hangul.HangulComposer().let { it.input(cons); it.input(mv); it.composing }
            paint.style = Paint.Style.FILL
            paint.color = theme.accent
            canvas.drawRoundRect(c.inner, 7 * density, 7 * density, paint)
            paint.color = theme.onAccent
            paint.textSize = c.inner.height() * 0.62f
            drawCentered(canvas, syl, c.inner)
        }
    }


    /** 단모음 개선판: 밀어서 바뀔 글자(예: ㄱ → ㄲ)를 눌린 키 자리에 강조색으로 보여준다 */
    private fun drawSwipeDouble(canvas: Canvas, p: Pointer) {
        if (!p.swipeDoubleDone) return
        val c = p.cell ?: return
        val to = swipeDoubleTarget(c.key) ?: return
        paint.style = Paint.Style.FILL
        paint.color = theme.accent
        canvas.drawRoundRect(c.inner, 7 * density, 7 * density, paint)
        paint.color = theme.onAccent
        paint.textSize = c.inner.height() * 0.5f
        drawCentered(canvas, to.toString(), c.inner)
    }

    /** 키보드 위쪽 가운데의 둥근 ↶ 표시. 완전히 불투명하고 글자는 없다 */
    private fun drawUndoMark(canvas: Canvas) {
        val d = UNDO_MARK_DP * density
        val cx = width / 2f
        val cy = padT + d / 2f + 4 * density
        paint.style = Paint.Style.FILL
        paint.color = theme.accent                    // 불투명 (알파 255)
        canvas.drawCircle(cx, cy, d / 2f, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2 * density
        paint.color = theme.onAccent
        canvas.drawCircle(cx, cy, d / 2f - 1.5f * density, paint)
        paint.style = Paint.Style.FILL
        paint.textSize = d * 0.6f
        drawCentered(canvas, "↶", RectF(cx - d / 2f, cy - d / 2f, cx + d / 2f, cy + d / 2f))
    }

    /** 줄 인식 경계(점선). 키 위에 겹쳐 보이도록 키를 그린 뒤가 아니라 배경 바로 위에 그려 가볍게 표시 */
    private fun drawHitZones(canvas: Canvas) {
        borderPaint.color = theme.accent
        borderPaint.strokeWidth = 1.5f * density
        borderPaint.pathEffect = android.graphics.DashPathEffect(floatArrayOf(6 * density, 4 * density), 0f)
        for (r in 1 until hitTops.size) {
            canvas.drawLine(padL, hitTops[r], width - padR, hitTops[r], borderPaint)
        }
        borderPaint.pathEffect = null
    }

    private fun drawMessage(canvas: Canvas, text: String) {
        val h = max(rowHeightPx(0), 40 * density)
        val r = RectF(padL + 3 * density, padT + 3 * density, width - padR - 3 * density, padT + h)
        paint.color = theme.accent
        canvas.drawRoundRect(r, 8 * density, 8 * density, paint)
        paint.color = theme.onAccent
        paint.textSize = 14 * density * theme.textScale
        val shown = TextUtils.ellipsize(text, TextPaint(paint), r.width() - 20 * density, TextUtils.TruncateAt.END)
        drawCentered(canvas, shown.toString(), r)
    }

    /**
     * 터치 자동 보정용: 아래 인식 경계를 옮길 수 있는 줄마다 (경계 번호 0~3, 그 줄 글자 키의 라벨과 영역).
     * 경계 번호는 [KeyboardFrame.hitShiftDp]의 순서와 같다
     */
    internal fun hitRowsForCalibration(): List<Pair<Int, List<Pair<String, RectF>>>> {
        if (hitShiftFirst < 0) return emptyList()
        return (1..minOf(4, rowTops.size - 1)).mapNotNull { r ->
            val keys = rowCells.getOrNull(r - 1)?.filter { it.key.type == KeyType.CHAR && !it.duplicate }?.map { it.key.label to RectF(it.inner) }
            if (keys.isNullOrEmpty()) null else (r - 1 + hitShiftFirst) to keys
        }
    }

    /** 터치 인식 선 r(1부터)이 [KeyboardFrame.hitShiftDp]의 몇 번인지: r - 1 + 이 값. -1이면 이 자판은 경계를 옮기지 않는다 */
    internal val hitLineFirst: Int get() = hitShiftFirst

    /** 키 위치 확인용 (테스트) */
    internal fun keyRects(): List<Pair<Key, RectF>> = cells.map { it.key to RectF(it.rect) }

    /** 실제로 그려지는 키 영역(키 사이 간격을 뺀 것) (테스트) */
    internal fun keyInnerRects(): List<Pair<Key, RectF>> = cells.map { it.key to RectF(it.inner) }

    private fun isPressed(cell: Cell): Boolean {
        for (i in 0 until pointers.size()) if (pointers.valueAt(i).cell === cell) return true
        return false
    }

    /**
     * 스페이스바 가운데의 언어 표시: `한` `EN` 두 토큰, 지금 쓰는 언어만 알약 배경 + 강조색.
     * 스와이프로 바꿀 수 있다는 걸 글자 없이 보여준다.
     */
    private fun drawLanguageIndicator(canvas: Canvas, r: RectF) {
        val korean = keyboardLayout?.hangul == true
        val tokens = listOf("한" to korean, "EN" to !korean)
        paint.textSize = r.height() * 0.34f * theme.textScale - ICON_SHRINK_DP * density
        val padH = 9 * density
        val between = 4 * density
        val boxH = paint.textSize * 1.75f
        val widths = tokens.map { paint.measureText(it.first) + 2 * padH }
        val total = widths.sum() + between
        if (total > r.width()) {
            // 칸이 좁으면(나눠쓰기 등) 지금 언어만
            val (text, _) = tokens.first { it.second }
            paint.color = theme.accent
            paint.isFakeBoldText = true
            drawCentered(canvas, text, r)
            paint.isFakeBoldText = false
            return
        }
        var x = r.centerX() - total / 2f
        tokens.forEachIndexed { i, (text, active) ->
            val box = RectF(x, r.centerY() - boxH / 2f, x + widths[i], r.centerY() + boxH / 2f)
            if (active) {
                paint.color = theme.accent
                paint.alpha = 56
                canvas.drawRoundRect(box, boxH / 2f, boxH / 2f, paint)
                paint.alpha = 255
                paint.color = theme.accent
                paint.isFakeBoldText = true
            } else {
                paint.color = theme.text
                paint.alpha = 105
            }
            drawCentered(canvas, text, box)
            paint.isFakeBoldText = false
            paint.alpha = 255
            x += widths[i] + between
        }
    }

    private fun drawCentered(canvas: Canvas, text: String, r: RectF) {
        val y = r.centerY() - (paint.fontMetrics.ascent + paint.fontMetrics.descent) / 2
        canvas.drawText(text, r.centerX(), y, paint)
    }

    private fun drawPopup(canvas: Canvas, p: Popup) {
        val gap = 3 * density
        val radius = 8 * density
        val bounds = RectF(p.rects.first())
        p.rects.forEach { bounds.union(it) }
        bounds.inset(-gap, -gap)

        // 배경 + 테두리
        paint.color = theme.solid(theme.key)            // 말풍선은 뒤가 비치지 않게 불투명하게
        canvas.drawRoundRect(bounds, radius + gap, radius + gap, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1.5f * density
        paint.color = theme.solid(theme.keyPressed)
        canvas.drawRoundRect(bounds, radius + gap, radius + gap, paint)
        paint.style = Paint.Style.FILL

        p.rects.forEachIndexed { i, rect ->
            val r = RectF(rect).apply { inset(gap, gap) }
            val sel = i == p.selected
            if (sel) {
                paint.color = theme.accent
                canvas.drawRoundRect(r, radius, radius, paint)
            }
            paint.color = if (sel) theme.onAccent else theme.text
            paint.textSize = keyHeightPx * 0.42f * theme.textScale
            drawCentered(canvas, p.items[i], r)
        }
    }

    // ---------------------------------------------------------------- 터치

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val i = e.actionIndex
                onDown(e.getPointerId(i), e.getX(i), e.getY(i))
            }
            MotionEvent.ACTION_MOVE -> {
                for (i in 0 until e.pointerCount) {
                    val p = pointers.get(e.getPointerId(i)) ?: continue
                    onMove(p, e.getX(i), e.getY(i))
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> onUp(e.getPointerId(e.actionIndex))
            MotionEvent.ACTION_CANCEL -> cancelAll()
        }
        return true
    }

    private fun onDown(id: Int, x: Float, y: Float) {
        pointers.get(id)?.let { finish(it, fire = false) }   // 비정상적으로 남은 상태 정리
        commitHeldKeys()   // 누른 순서대로 입력: 새 손가락의 키를 보기 전에 (자판이 바뀔 수 있다) 앞 손가락의 키를 확정
        val p = Pointer(x, y)
        pointers.put(id, p)
        if (trackNub && nubHit(x, y)) {
            p.nub = true
            p.lastX = x; p.lastY = y
            haptics?.key()
            handler.postDelayed(p.longPress, longPressMs)
            invalidate()
            return
        }
        p.cell = hitTyped(x, y)
        if (p.cell != null) haptics?.key()
        invalidateCell(p.cell)
        onPressedChanged(p, isDown = true)
    }

    /** 아직 누르고 있는 키(쉬프트 제외)를 지금 입력하고, 그 손가락은 뗄 때까지 무시한다 */
    private fun commitHeldKeys() {
        for (i in 0 until pointers.size()) {
            val p = pointers.valueAt(i)
            val c = p.cell ?: continue
            if (p.ignore || p.shiftHeld || c.key.type == KeyType.SHIFT) continue
            finish(p, fire = true)
            p.ignore = true
        }
    }

    /** 새로 눌린 키에 맞게 쉬프트·반복·꾹 누르기 처리 시작 */
    private fun onPressedChanged(p: Pointer, isDown: Boolean) {
        val c = p.cell ?: return
        when {
            c.key.type == KeyType.SHIFT -> if (isDown) {
                p.shiftHeld = true
                listener?.onShiftPress(true)
            }
            c.key.type in REPEAT_TYPES -> {
                listener?.onKey(c.key)
                handler.postDelayed(p.repeat, REPEAT_DELAY_MS)
            }
            hasLongPress(c.key) -> handler.postDelayed(p.longPress, longPressMs)
        }
    }

    private fun onMove(p: Pointer, x: Float, y: Float) {
        if (p.nub) { moveNub(p, x, y); return }
        if (p.ignore || p.shiftHeld) return
        // 팝업이 열린 상태: 선택 항목만 갱신
        p.popup?.let {
            updateSelection(p, it, x, y)
            redrawPress()
            return
        }
        // 스페이스바: 좌우로 충분히 밀면 한/영 전환 (한 제스처에 1회)
        if (p.cell?.key?.type == KeyType.SPACE) {
            if (abs(x - p.downX) > SPACE_SWIPE_DP * density) {
                p.ignore = true               // 자판이 바뀌면 셀이 교체되므로 이후 터치는 무시
                p.cancelTimers()
                invalidateCell(p.cell)
                haptics?.tick()
                listener?.onSwipeSpace()
            }
            return
        }
        // 지우기 키: 왼쪽으로 충분히 밀면 지운 글자 되돌리기 (한 제스처에 1회)
        if (p.cell?.key?.type == KeyType.BACKSPACE) {
            if (p.downX - x > SWIPE_THRESHOLD_DP * density) {
                p.ignore = true
                p.cancelTimers()              // 꾹 눌러 반복 삭제 중이었다면 멈춘다
                invalidateCell(p.cell)
                haptics?.tick()
                listener?.onUndoDelete()
            }
            return
        }
        // 모아키: 자음·모음 키 위의 밀기는 커서 이동이 아니라 모음 입력
        if (keyboardLayout?.moaki == true) {
            val c = p.cell
            if (c != null && isMoaConsonant(c.key)) {
                trackMoaStrokes(p, c, x, y)
                return
            }
        }
        // 단모음 개선판: 쌍자음·ㅑㅕㅛㅠ 가 되는 키는 위·아래로 밀면 바뀐 글자가 입력된다 (커서 이동보다 먼저)
        // 위·아래로만 민다 (좌우 밀기는 커서 이동용으로 남겨 둔다)
        if (swipeDoubleTarget(p.cell?.key) != null) {
            if (p.swipeDoubleDone) return
            val dx = x - p.downX
            val dy = y - p.downY
            if (abs(dy) >= abs(dx)) {
                val dist = kotlin.math.hypot(dx, dy)
                if (dist >= max(p.cell!!.rect.width() * 0.30f, 12 * density)) {
                    p.swipeDoubleDone = true
                    p.cancelTimers()                 // 꾹 누르기(기호 말풍선)는 취소
                    haptics?.tick()
                    redrawPress()
                }
                return
            }
            // 가로 우세: 아래 커서 이동으로 넘어간다
        }
        val h = hitTyped(x, y)
        if (h !== p.cell) {
            p.cancelTimers()
            invalidateCell(p.cell)
            p.cell = h
            invalidateCell(h)
            onPressedChanged(p, isDown = false)
        }
    }

    /** 단모음 개선판에서 밀면 바뀔 글자 (해당 없으면 null). 쉬프트가 켜져 있으면 이미 쌍자음이라 해당 없음 */
    private fun swipeDoubleTarget(key: Key?): Char? {
        if (!swipeDouble || keyboardLayout?.doubleTap != true || key == null) return null
        if (key.type != KeyType.CHAR || shiftState != ShiftState.OFF || key.output.length != 1) return null
        return com.mbt.keyboard.hangul.Jamo.DOUBLE[key.output[0]]
    }

    /** 키 글자 크기의 기준 길이: 키 높이(기본 키 높이까지)와 가로×[LABEL_WIDTH_FACTOR] 중 작은 쪽 */
    private fun labelRefPx(cell: Cell) = min(min(cell.rect.height(), keyHeightPx), cell.rect.width() * LABEL_WIDTH_FACTOR)

    /** 글자 자판의 숫자 키 (숫자·전화번호 키패드의 큰 숫자 키는 제외) */
    private fun isDigitKey(key: Key) =
        key.type == KeyType.CHAR && key.label.length == 1 && key.label[0].isDigit() &&
            keyboardLayout?.id.let { it != Layouts.NUM && it != Layouts.PHONE }

    private fun isMoaConsonant(key: Key) =
        key.type == KeyType.CHAR && key.output.length == 1 && com.mbt.keyboard.hangul.Jamo.isConsonant(key.output[0])

    /**
     * 모아키 자음 위의 긋기를 "획"으로 나눈다. 같은 방향으로 가는 동안은 한 획이고, 가장 먼 점에서
     * 60° 넘게 꺾여 키 폭의 30% 이상 움직이면 그 획이 끝나고 새 획이 시작된다 (돌아오기도 한 획).
     * 획 순서를 [MoakiGesture]로 해석한다: → ㅏ, ↑→ ㅘ, ↑↓ ㅚ, →←→ ㅑ …
     */
    private fun trackMoaStrokes(p: Pointer, c: Cell, x: Float, y: Float) {
        val t = max(c.rect.width() * 0.30f, 12 * density)       // 첫 획의 최소 길이
        val tn = max(c.rect.width() * 0.20f, 9 * density)       // 이어지는 획(겹모음·왕복)은 조금 짧아도 인정
        if (!p.moaInit) {
            p.moaInit = true
            p.moaAx = p.downX; p.moaAy = p.downY; p.moaFx = p.downX; p.moaFy = p.downY
        }
        val fa = kotlin.math.hypot(p.moaFx - p.moaAx, p.moaFy - p.moaAy)
        if (fa < t * 0.5f) {
            p.moaFx = x; p.moaFy = y                          // 아직 방향이 정해지기 전: 따라간다
        } else {
            val ux = (p.moaFx - p.moaAx) / fa
            val uy = (p.moaFy - p.moaAy) / fa
            val vx = x - p.moaFx; val vy = y - p.moaFy
            val vl = kotlin.math.hypot(vx, vy)
            val cos = if (vl > 0f) (vx * ux + vy * uy) / vl else 1f
            if (vl < 3 * density || cos >= 0.8f) {
                // 같은 방향(약 37° 안)으로 이어지는 중: 가장 먼 점을 따라간다. 단, 뒤로 물러난 경우는 건드리지 않는다
                val proj = (x - p.moaAx) * ux + (y - p.moaAy) * uy
                if (proj > fa) { p.moaFx = x; p.moaFy = y }
            } else {
                val minFa = if (p.moaStrokes.isEmpty()) t else tn
                // 방향이 37° 넘게 꺾였다(위로 가다 대각선으로 꺾는 정도도 포함). 꺾은 뒤 길이가 충분하면 앞 획이 끝난다.
                // 끝에서 살짝 튀는 정도는 무시하려고 앞 획 길이의 35% 이상을 요구한다
                if (fa >= minFa && vl >= max(tn, fa * 0.35f)) {
                    p.moaStrokes.append(MoakiGesture.token(degOf(p.moaFx - p.moaAx, p.moaFy - p.moaAy)))
                    p.moaAx = p.moaFx; p.moaAy = p.moaFy; p.moaFx = x; p.moaFy = y
                }
            }
        }
        val s = StringBuilder(p.moaStrokes)
        val cur = kotlin.math.hypot(p.moaFx - p.moaAx, p.moaFy - p.moaAy)
        if (cur >= (if (p.moaStrokes.isEmpty()) t else tn)) {
            val d = degOf(p.moaFx - p.moaAx, p.moaFy - p.moaAy)
            if (p.moaStrokes.isEmpty()) p.moaDeg = d
            s.append(MoakiGesture.token(d))
        }
        val v = MoakiGesture.decode(s.toString())
        if (v != p.moaVowel) {
            p.moaVowel = v
            if (v != null) { p.cancelTimers(); haptics?.tick() }   // 긋기 시작하면 꾹 누르기(기호 말풍선)는 취소
            redrawPress()
        }
    }

    private fun degOf(dx: Float, dy: Float) =
        Math.toDegrees(kotlin.math.atan2(dy.toDouble(), dx.toDouble())).toFloat()

    /** 빨콩 위의 터치인가 (눈에 보이는 원보다 조금 넉넉하게) */
    private fun nubHit(x: Float, y: Float): Boolean {
        val c = nubCenter() ?: return false
        return hypot(x - c.x, y - c.y) <= NUB_HIT_DP * density
    }

    /**
     * 빨콩 위치: 글자 키 3~4개가 만나는 모서리 (쿼티의 G·H·B 사이 같은 곳).
     * 글자 키 줄 가운데쯤의 줄 경계 y, 그 윗줄에서 가로 중앙에 가장 가까운 키 사이 틈 x. 글자 키가 없으면 null
     */
    private fun nubCenter(): PointF? {
        // 기준점은 키 배치(cells)로만 정해지므로 배치가 바뀔 때만 다시 계산한다 (그리기·터치마다 정렬하지 않게)
        if (nubBaseCells !== cells) {
            nubBaseCells = cells
            nubBaseOk = computeNubBase()
        }
        return if (nubBaseOk) setNubPt(nubBaseX, nubBaseY) else null
    }

    private var nubBaseCells: List<Cell>? = null
    private var nubBaseOk = false
    private var nubBaseX = 0f
    private var nubBaseY = 0f

    private fun computeNubBase(): Boolean {
        val letters = cells.filter { it.key.type == KeyType.CHAR && !it.duplicate }
        if (letters.isEmpty()) return false
        val rows = letters.groupBy { Math.round(it.inner.top) }.toSortedMap().values.map { row -> row.sortedBy { it.inner.left } }
        var l = Float.MAX_VALUE; var r = -Float.MAX_VALUE
        for (c in letters) { l = min(l, c.inner.left); r = max(r, c.inner.right) }
        val midX = (l + r) / 2f
        if (rows.size < 2) {
            nubBaseX = midX; nubBaseY = rows[0].first().inner.centerY()
            return true
        }
        // 3줄이면 가운데 줄과 아래 줄 사이(G·H·B), 그 외엔 첫 두 줄 사이
        val upperIdx = if (rows.size >= 3) 1 else 0
        val upper = rows[upperIdx]
        val lower = rows[upperIdx + 1]
        val y = (upper.maxOf { it.inner.bottom } + lower.minOf { it.inner.top }) / 2f
        var bestX = midX
        var bestD = Float.MAX_VALUE
        for (i in 0 until upper.size - 1) {
            val gx = (upper[i].inner.right + upper[i + 1].inner.left) / 2f
            val d = abs(gx - midX)
            if (d < bestD) { bestD = d; bestX = gx }
        }
        nubBaseX = bestX; nubBaseY = y
        return true
    }

    /** 빨콩 터치: 길게 누르기 전에 움직이면 취소, 활성화 뒤에는 미는 방향으로 커서 이동 */
    private fun moveNub(p: Pointer, x: Float, y: Float) {
        p.lastX = x; p.lastY = y
        if (!p.cursorDrag) {
            if (hypot(x - p.downX, y - p.downY) > NUB_SLOP_DP * density) p.cancelTimers()
            return
        }
        if (nubVelocity) return
        // 아이폰 스페이스바 트랙패드처럼 가로·세로를 동시에 따로 누적 (남은 거리는 보존)
        val k = 100f / nubSensPct
        val stepX = DRAG_STEP_DP * density * k
        val stepY = NUB_STEP_Y_DP * density * k
        val sx = ((x - p.dragAnchorX) / stepX).toInt()
        val sy = ((y - p.dragAnchorY) / stepY).toInt()
        if (sx != 0) { p.dragAnchorX += sx * stepX; listener?.onCursorMove(sx) }
        if (sy != 0) { p.dragAnchorY += sy * stepY; listener?.onCursorMoveVertical(sy) }
    }

    /** 속도 방식(조이스틱): 빨콩 중심에서 손가락까지의 거리에 따라 연속으로 커서 이동 */
    private fun tickNubVelocity(p: Pointer, dtSec: Float) {
        val c = nubCenter() ?: return
        val dxDp = (p.lastX - c.x) / density
        val dyDp = (p.lastY - c.y) / density
        val sens = nubSensPct / 100f

        val effX = (abs(dxDp) - NUB_DEAD_X_DP).coerceAtLeast(0f)
        if (effX == 0f) {
            p.nubAccumX = 0f
        } else {
            val nx = (effX / (NUB_MAX_DIST_DP - NUB_DEAD_X_DP)).coerceIn(0f, 1f)
            val rateX = (NUB_VEL_MIN_X + (NUB_VEL_MAX_X - NUB_VEL_MIN_X) * nx * nx) * sens
            p.nubAccumX += (if (dxDp > 0f) 1f else -1f) * rateX * dtSec
            val sx = p.nubAccumX.toInt()
            if (sx != 0) { p.nubAccumX -= sx; listener?.onCursorMove(sx) }
        }

        val effY = (abs(dyDp) - NUB_DEAD_Y_DP).coerceAtLeast(0f)
        if (effY == 0f) {
            p.nubAccumY = 0f
        } else {
            val ny = (effY / (NUB_MAX_DIST_DP - NUB_DEAD_Y_DP)).coerceIn(0f, 1f)
            val rateY = (NUB_VEL_MIN_Y + (NUB_VEL_MAX_Y - NUB_VEL_MIN_Y) * ny * ny) * sens
            p.nubAccumY += (if (dyDp > 0f) 1f else -1f) * rateY * dtSec
            val sy = p.nubAccumY.toInt()
            if (sy != 0) { p.nubAccumY -= sy; listener?.onCursorMoveVertical(sy) }
        }
    }

    private val nubDimPaint = Paint().apply {
        color = 0x55000000   // 키 레이어 알파를 약 33%로
        xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_IN)
    }
    private val nubPt = PointF()

    /** 기본 위치에 설정 보정을 더하되, 키보드 전체 영역(뷰 안) 어디든 갈 수 있고 밖으로는 나가지 않는다 */
    private fun setNubPt(baseX: Float, baseY: Float): PointF {
        val m = NUB_R_DP * density
        val x = (baseX + nubOffsetXDp * density).coerceIn(m, max(m, width - m))
        val y = (baseY + nubOffsetYDp * density).coerceIn(m, max(m, height - m))
        nubPt.set(x, y)
        return nubPt
    }

    private val nubClearPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.CLEAR)
    }

    /** 키들이 그려진 레이어에 빨콩보다 한 겹 큰 원형 구멍을 뚫어 배경이 보이게 하고, 그 안에 원형 빨콩을 그린다 */
    private fun drawNubCarved(canvas: Canvas, layer: Int) {
        val c = nubCenter()
        if (c == null) { canvas.restoreToCount(layer); return }
        var active = false
        for (i in 0 until pointers.size()) { val q = pointers.valueAt(i); if (q.nub && q.cursorDrag) active = true }
        val r = NUB_R_DP * density * (if (active) 1.15f else 1f)
        if (active) canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), nubDimPaint)   // 트랙패드 모드: 키 글자·키를 흐리게
        canvas.drawCircle(c.x, c.y, r + NUB_GAP_DP * density, nubClearPaint)   // 키 레이어에 원형 구멍 (빨콩 둘레 여백)
        canvas.restoreToCount(layer)                                           // 키 레이어를 배경 위에 합성
        val base = withKeyOpacity(theme.enterKey)
        val rgb = theme.enterKey and 0x00FFFFFF
        val nubRect = RectF(c.x - r, c.y - r, c.x + r, c.y + r)
        if (keyGlassOn) {
            drawFrostKey(canvas, nubRect, r, base, false, pressT = if (active) 1f else 0f)
        } else {
            if (theme.keyShadow) {
                paint.color = 0x26000000
                canvas.drawCircle(c.x, c.y + 1.5f * density, r, paint)
            }
            paint.color = base
            canvas.drawCircle(c.x, c.y, r, paint)
            if (theme.keyBorder != 0) {
                borderPaint.strokeWidth = density
                borderPaint.color = theme.keyBorder
                canvas.drawCircle(c.x, c.y, r - density / 2f, borderPaint)
            }
        }
        if (active) {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 2f * density
            paint.color = rgb or (0x99 shl 24)
            canvas.drawCircle(c.x, c.y, r + NUB_GAP_DP * density + 2f * density, paint)
            paint.style = Paint.Style.FILL
        }
    }

    /** 테스트용: 빨콩 중심 (꺼져 있으면 null) */
    internal fun nubCenterOrNull(): PointF? = if (trackNub) nubCenter()?.let { PointF(it.x, it.y) } else null

    private fun onUp(id: Int) {
        val p = pointers.get(id) ?: return
        finish(p, fire = true)
        pointers.remove(id)
    }

    /** 손가락 하나의 제스처를 끝낸다. [fire]가 true면 키 입력·팝업 선택을 실행 */
    private fun finish(p: Pointer, fire: Boolean) {
        p.cancelTimers()
        val cell = p.cell
        val pop = p.popup
        p.cell = null
        p.popup = null
        if (pop != null) redrawPress() else invalidateCell(cell)

        val shiftWasHeld = p.shiftHeld
        if (shiftWasHeld) {
            p.shiftHeld = false
            listener?.onShiftPress(false)
        }
        if (fire && !p.ignore) {
            when {
                pop != null -> if (pop.selected >= 0) listener?.onText(pop.items[pop.selected])
                cell != null && cell.key.type == KeyType.SHIFT -> if (!shiftWasHeld) {
                    // 다른 키에서 쉬프트 위로 미끄러져 뗀 경우만: 한 번 누른 것으로 처리
                    // (쉬프트를 직접 눌렀다 뗀 경우는 위에서 이미 처리했으므로 다시 보내면 안 된다)
                    listener?.onShiftPress(true)
                    listener?.onShiftPress(false)
                }
                cell != null && p.swipeDoubleDone && swipeDoubleTarget(cell.key) != null ->
                    listener?.onText(swipeDoubleTarget(cell.key)!!.toString())
                cell != null && keyboardLayout?.moaki == true && isMoaConsonant(cell.key) && p.moaVowel != null ->
                    listener?.onMoaki(cell.key, p.moaVowel!!)
                cell != null && cell.key.type !in REPEAT_TYPES -> listener?.onKey(cell.key)
            }
        }
        if (p.cursorDrag) {
            p.cursorDrag = false
            listener?.onCursorMoveEnd()
        }
        if (p.nub) invalidate()
    }

    private fun cancelAll() {
        val all = (0 until pointers.size()).map { pointers.valueAt(it) }
        pointers.clear()
        all.forEach { finish(it, fire = false) }
    }

    /** 자판이 바뀌었을 때: 진행 중인 모든 손가락은 뗄 때까지 무시 (셀이 교체돼 의미가 없어짐) */
    private fun dropGestures() {
        for (i in 0 until pointers.size()) {
            val p = pointers.valueAt(i)
            p.cancelTimers()
            p.cell = null
            p.popup = null
            p.ignore = true
        }
        invalidate()
    }

    /** 키 하나만 다시 그리기 (전체를 다시 그리지 않아 반응이 빠르다) */
    private fun invalidateCell(c: Cell?) {
        if (c == null) return
        invalidate(
            c.rect.left.toInt(), c.rect.top.toInt(),
            kotlin.math.ceil(c.rect.right).toInt(), kotlin.math.ceil(c.rect.bottom).toInt(),
        )
    }

    override fun performClick(): Boolean { super.performClick(); return true }

        private fun hasLongPress(key: Key) = when (key.type) {
        KeyType.CHAR -> key.hints.isNotEmpty()
        KeyType.ENTER -> true
        else -> false
    }

    // ---------------------------------------------------------------- 팝업

    private fun buildPopup(cell: Cell): Popup? {
        val key = cell.key
        val keyH = cell.rect.height()
        return when (key.type) {
            KeyType.CHAR -> {
                if (key.hints.isEmpty()) return null
                val n = key.hints.size
                // 칸 너비: 키 너비·최소 44dp, 그리고 가장 긴 후보(예: ".com")가 들어갈 만큼
                paint.textSize = keyHeightPx * 0.42f * theme.textScale
                val widest = key.hints.maxOf { paint.measureText(it) } + 16 * density
                var cellW = max(max(cell.rect.width(), 44 * density), widest)
                cellW = min(cellW, (width - padL - padR) / n)
                val total = cellW * n
                // 화면 오른쪽 절반의 키는 기본(대표) 기호를 맨 오른쪽에 놓는다: 손가락을 안쪽(왼쪽)으로 밀어 다른 기호를 고른다.
                // 왼쪽 절반은 지금처럼 대표 기호가 맨 왼쪽이고 오른쪽으로 민다
                val rightSide = cell.rect.centerX() > width / 2f
                val left = if (rightSide) (cell.rect.right - total).coerceAtMost(width - padR - total).coerceAtLeast(padL)
                else cell.rect.left.coerceAtMost(width - padR - total).coerceAtLeast(padL)
                val top = (cell.rect.top - keyH).coerceAtLeast(0f)
                val rects = List(n) { RectF(left + it * cellW, top, left + (it + 1) * cellW, top + keyH) }
                if (rightSide) Popup(key.hints.reversed(), rects, selected = n - 1) else Popup(key.hints, rects, selected = 0)
            }
            else -> null
        }
    }

    private fun updateSelection(ptr: Pointer, p: Popup, x: Float, y: Float) {
        if (abs(x - ptr.downX) > SLOP_DP * density) {
            val first = p.rects.first().left
            val w = p.rects.first().width()
            p.selected = ((x - first) / w).toInt().coerceIn(0, p.rects.size - 1)
        }
    }

    /** 한글 자모 키의 대표 폭 (가운데값). 오타 줄이기의 거리 단위 */
    private var typoUnitPx = 0f

    private fun isJamoKey(k: Key) = k.type == KeyType.CHAR && k.output.length == 1 && Jamo.isJamo(k.output[0])

    /**
     * 오타 줄이기(②①③): 한글 자판에서 자모 키를 눌렀을 때, 경계 가까이면 옆 자모 키와 견줘 더 그럴듯한 쪽을 고른다.
     * - ③ 거리 점수: 키 가운데에서 멀수록 낮다 (줄별 인식 영역 이동(자동 보정 포함)은 그대로 반영)
     * - ① 지금 차례에 올 만한 키는 점수를 더한다, ② 치면 어색해지는 키는 점수를 뺀다
     * - 후보는 눌린 키 둘레 [TYPO_REACH] 안에 걸치는 자모 키만. 지우기·스페이스 같은 키로는 절대 바꾸지 않는다
     */
    private fun hitTyped(x: Float, y: Float): Cell? {
        val base = hit(x, y) ?: return null
        val advisor = typoAdvisor ?: return base
        val lay = keyboardLayout ?: return base
        if (!lay.hangul || lay.moaki || !isJamoKey(base.key) || typoUnitPx <= 0f) return base
        if (sideCells.isNotEmpty() && sideCells.contains(base)) return base
        val row = hitTops.indexOfLast { it <= y }.coerceAtLeast(0)
        val vy = visualY(y, row)
        val unit = typoUnitPx
        var best = base
        var bestScore = Float.NEGATIVE_INFINITY
        for (r in (row - 1).coerceAtLeast(0)..(row + 1).coerceAtMost(rowCells.size - 1)) {
            for (c in rowCells[r]) {
                if (!isJamoKey(c.key)) continue
                val rc = c.rect
                val reachX = TYPO_REACH * unit
                val reachY = TYPO_REACH * rc.height()
                if (c !== base && (x < rc.left - reachX || x > rc.right + reachX || vy < rc.top - reachY || vy > rc.bottom + reachY)) continue
                // 넓은 키는 가운데 선분까지 거리: 넓다고 더 끌어오지 않게
                val half = max(0f, (rc.width() - unit) / 2f)
                val dx = max(0f, abs(x - rc.centerX()) - half) / (TYPO_SIGMA * unit)
                val dy = (vy - rc.centerY()) / (TYPO_SIGMA * rc.height())
                var score = -0.5f * (dx * dx + dy * dy)
                val flags = advisor(c.key)
                if (flags and TypoGuard.PRED != 0) score += TYPO_PRIOR_PRED
                if (flags and TypoGuard.BAD != 0) score += TYPO_PRIOR_BAD
                if (score > bestScore || (score == bestScore && c === base)) { bestScore = score; best = c }
            }
        }
        return best
    }

    /** 줄별 인식 경계([hitTops])로 옮겨진 터치 y를 눈에 보이는 줄 위치([rowTops]) 기준으로 되돌린다 */
    private fun visualY(y: Float, r: Int): Float {
        if (r >= rowTops.size || r >= hitTops.size) return y
        val shiftTop = hitTops[r] - rowTops[r]
        if (r + 1 >= rowTops.size) return y - shiftTop
        val hSpan = hitTops[r + 1] - hitTops[r]
        val vSpan = rowTops[r + 1] - rowTops[r]
        if (hSpan <= 0f) return y - shiftTop
        return rowTops[r] + (y - hitTops[r]) * vSpan / hSpan
    }

    /** 정확히 맞는 키가 없으면 같은 행에서 가장 가까운 키 (키 사이 틈 터치 보정) */
    private fun hit(x: Float, y: Float): Cell? {
        if (rowCells.isEmpty()) return null
        if (sideCells.isNotEmpty() && x < padL - halfKeyGapPx + stripPx && y < sideBottomPx) {
            // 왼쪽 띠: 가로 2열·세로 N칸 중 터치가 속한 칸 (줄 경계와 상관없이 띠 안에서 직접 찾는다)
            val colW = stripPx / 2f
            val col = ((x - (padL - halfKeyGapPx)) / colW).toInt().coerceIn(0, 1)
            val n = sideCells.size / 2
            val row = ((y - sideTopPx + sideHalfGapPx) / sidePitchPx).toInt().coerceIn(0, n - 1)
            return sideCells[col * n + row]
        }
        var row = hitTops.indexOfLast { it <= y }
        if (row < 0) row = 0
        var best: Cell? = null
        var bestDist = Float.MAX_VALUE
        for (c in rowCells[row]) {           // 객체를 만들지 않고 가장 가까운 키를 찾는다
            val d = abs(x - x.coerceIn(c.rect.left, c.rect.right))
            if (d < bestDist) { bestDist = d; best = c }
        }
        return best
    }

    /** 공통 외관·배치 설정(Prefs)을 키보드 뷰에 한 번에 반영한다 (미리보기·편집 화면 중복 제거) */
    fun applyAppearancePrefs(ctx: Context) {
        theme = KeyboardTheme.current(ctx)
        splitDuplicate = com.mbt.keyboard.settings.Prefs.splitDuplicateKeys(ctx)
        applyViewPrefs(ctx)
    }

    /**
     * 키보드 화면에 바로 반영되는 설정을 한곳에서 읽는다 (실제 키보드와 설정 미리보기가 같이 쓴다).
     * 테마·갈라진 자판 복제 키는 키보드에서 따로 맞추므로 여기 없다. 목록은 [com.mbt.keyboard.settings.Prefs.VIEW_PREF_KEYS]와 맞출 것
     */
    fun applyViewPrefs(ctx: Context) {
        val P = com.mbt.keyboard.settings.Prefs
        longPressMs = P.longPressMs(ctx)
        repeatIntervalMs = Timing.repeatIntervalMs(P.repeatCps(ctx))
        swipeDouble = P.singleSwipeDouble(ctx)
        numberLeft = P.numberKeysLeft(ctx)
        leftNumberDarkStrength = P.leftNumberDarkPercent(ctx) / 100f
        fontScale = P.fontScalePercent(ctx) / 100f
        keyOpacity = P.keyOpacityPercent(ctx) / 100f
        bgOpacity = P.bgOpacityPercent(ctx) / 100f
        glassType = P.glassType(ctx)
        keyGlassStrength = P.keyGlassStrengthPercent(ctx) / 100f
        bgGlassStrength = keyGlassStrength                  // 유리 강도는 키·배경 같은 값 하나
        keyRadiusDp = P.keyRadiusDp(ctx).toFloat()
        bgRadiusDp = P.bgRadiusDp(ctx).toFloat()
        trackNub = P.trackNubEnabled(ctx)
        nubSensPct = P.nubSens(ctx)
        nubVelocity = P.nubVelocityMode(ctx)
        reloadNubOffset()
    }

    /** 빨콩 위치: 지금 언어(한/영) × 펼침/접힘 × 세로/가로에 저장된 값 */
    fun reloadNubOffset() {
        val ctx = context
        val english = keyboardLayout?.hangul == false
        val large = com.mbt.keyboard.settings.ScreenProfile.isLarge(ctx)
        val land = com.mbt.keyboard.settings.ScreenProfile.isLandscape(ctx)
        nubOffsetXDp = com.mbt.keyboard.settings.Prefs.nubOffsetX(ctx, english, large, land)
        nubOffsetYDp = com.mbt.keyboard.settings.Prefs.nubOffsetY(ctx, english, large, land)
    }

    override fun onDetachedFromWindow() {
        handler.removeCallbacksAndMessages(null)
        for (i in 0 until pointers.size()) pointers.valueAt(i).cancelTimers()
        super.onDetachedFromWindow()
    }

    private companion object {
        /** 왼쪽 세로 띠(숫자 2열)가 줄 폭에서 차지하는 비율 */
        const val SIDE_STRIP_FRACTION = 0.19f
        val FN_TYPES = setOf(KeyType.SELECT_ALL, KeyType.COPY, KeyType.PASTE)
        const val DEFAULT_NUMBER_ROW_SCALE = 0.8f
        const val LABEL_WIDTH_FACTOR = 1.35f
        const val FROST_BLUR_DIV = 10
        const val FROST_KEY_RADIUS_SCALE = 1.15f
        const val FROST_FADE_DP = 6f
        const val FN_TAB_GAP_DP = 2f

        /** 오타 줄이기: 거리 점수의 폭(키 한 칸 기준), 옆 키를 후보로 보는 범위, 예측·어색함 가중치 (시안과 같은 값) */
        const val TYPO_SIGMA = 0.42f
        const val TYPO_REACH = 0.35f
        const val TYPO_PRIOR_PRED = 0.916f   // ln 2.5
        const val TYPO_PRIOR_BAD = -2.5f

        /** 유리판 위 빛띠: (투명 → 옅은 넓은 띠 → 좁고 밝은 띠 → …) 비스듬한 방향 */
        private val GLASS_BAND_COLORS = intArrayOf(
            0x00FFFFFF, 0x52FFFFFF, 0x00FFFFFF, 0x00FFFFFF, 0x38FFFFFF, 0x8CFFFFFF.toInt(), 0x38FFFFFF, 0x00FFFFFF, 0x00FFFFFF, 0x38FFFFFF, 0x00FFFFFF,
        )
        private val GLASS_BAND_STOPS = floatArrayOf(0.00f, 0.10f, 0.20f, 0.36f, 0.43f, 0.455f, 0.48f, 0.56f, 0.72f, 0.80f, 0.90f)

        /** 번짐 배경 한 덩어리: (가로 위치, 세로 위치, 반지름 비율, 색) */
        private data class Blob(val fx: Float, val fy: Float, val r: Float, val color: Int)

        /** 홀로그램 파스텔: 라벤더·하늘·연노랑·핑크, 오른쪽 위와 왼쪽 아래에 하얀 빛 */
        private val HOLO_BLOBS = listOf(
            Blob(0.04f, 0.10f, 0.45f, 0xE6B9AFE8.toInt()), Blob(0.34f, 0.28f, 0.42f, 0xE6B6D6EA.toInt()),
            Blob(0.50f, 0.52f, 0.34f, 0xCCD6EBD2.toInt()), Blob(0.66f, 0.50f, 0.30f, 0xE6F4F0C4.toInt()),
            Blob(0.26f, 0.95f, 0.42f, 0xE6FCDCE6.toInt()), Blob(0.86f, 0.96f, 0.42f, 0xE6B5ADE3.toInt()),
            Blob(0.94f, 0.00f, 0.34f, 0xF2FFFFFF.toInt()), Blob(0.00f, 0.78f, 0.28f, 0xE6FFFFFF.toInt()),
        )

        /** 웜 그레이지: 따뜻한 회갈색에 밝은 모래빛과 푸른 회색 */

        private val TAUPE_OPTICAL_BLOBS = listOf(Blob(0.18f, 0.28f, 0.42f, 0xF2FFF6E6.toInt()), Blob(0.42f, 0.22f, 0.36f, 0xE6DFC39D.toInt()), Blob(0.32f, 0.72f, 0.40f, 0xE6C8A378.toInt()), Blob(0.76f, 0.32f, 0.42f, 0xE6EEF3FF.toInt()), Blob(0.80f, 0.74f, 0.46f, 0xE6859AD4.toInt()), Blob(0.12f, 0.88f, 0.32f, 0xCC7B8399.toInt()))

        /** 선셋 글로우: 노을빛 살구·핑크·보라 */
        private val SUNSET_BLOBS = listOf(
            Blob(0.15f, 0.12f, 0.45f, 0xE6FFC896.toInt()), Blob(0.88f, 0.20f, 0.42f, 0xD9FF96AA.toInt()),
            Blob(0.70f, 0.95f, 0.50f, 0xE6B79CFF.toInt()),
        )

        /** 핑크 클라우드: 솜사탕 핑크·라벤더에 하얀 구름빛 */
        private val PINK_BLOBS = listOf(
            Blob(0.12f, 0.10f, 0.38f, 0xE6FFFFFF.toInt()), Blob(0.90f, 0.85f, 0.50f, 0xF2E1D3FF.toInt()),
            Blob(0.50f, 0.50f, 0.30f, 0x99FFB6D8.toInt()),
        )

        /** 딥 네이비: 어두운 남색에 보랏빛·청록빛 */
        private val NAVY_BLOBS = listOf(
            Blob(0.20f, 0.15f, 0.55f, 0xCC5A5FA8.toInt()), Blob(0.85f, 0.80f, 0.55f, 0xCC3B7FA0.toInt()),
            Blob(0.60f, 0.20f, 0.30f, 0x663A4A9A.toInt()),
        )
        const val LABEL_BONUS_DP = 1f
        const val DEFAULT_NUMBER_GAP_DP = 6f
        const val UNDO_MARK_DP = 52f
        const val UNDO_MARK_MS = 900L
        const val DUPLICATE_WEIGHT = 0.85f

        /** 눌렸을 때 키 한 변의 줄어드는 비율(양쪽 합쳐 약 4% → scale 0.96) */
        const val PRESS_SCALE_INSET = 0.02f

        /** 눌림 애니메이션 길이(ms): 누를 때는 즉각적으로, 뗄 때는 조금 더 부드럽게 */
        const val PRESS_IN_MS = 70f
        const val PRESS_OUT_MS = 130f

        /** 글래스 키가 비추는 뒷배경의 채도 배율 (1 = 그대로) */
        const val BACKDROP_SATURATION = 1.45f
        /** 옛 고정 간격(키 높이에서 빼던 값) */
        const val LEGACY_GAP_DP = 6f
        const val REPEAT_DELAY_MS = 400L
        const val SWIPE_THRESHOLD_DP = 40f
        /** 스페이스바를 밀어 한/영을 바꾸는 거리: 예전 40dp보다 30% 짧게 */
        const val SPACE_SWIPE_DP = 28f
        const val SLOP_DP = 8f
        /** 스페이스바의 "한 EN" 표시와 🎤 아이콘을 이만큼(dp) 작게 */
        const val ICON_SHRINK_DP = 1f

        const val DRAG_STEP_DP = 14f
        const val NUB_R_DP = 10f
        const val NUB_GAP_DP = 4f
        const val NUB_HIT_DP = 18f
        const val NUB_SLOP_DP = 10f
        const val NUB_STEP_Y_DP = 28f
        const val NUB_TICK_MS = 16L
        const val NUB_DEAD_X_DP = 10f
        const val NUB_DEAD_Y_DP = 14f
        const val NUB_MAX_DIST_DP = 120f
        const val NUB_VEL_MIN_X = 2.0f
        const val NUB_VEL_MAX_X = 36f
        const val NUB_VEL_MIN_Y = 1.2f
        const val NUB_VEL_MAX_Y = 14f

        /** 누르고 있으면 반복되는 키 */
        val REPEAT_TYPES = setOf(KeyType.BACKSPACE)
        /** 상단 편집 줄: 일반 키 색, 작은 글씨 */
        val TOOLBAR_ACTION_TYPES =
            setOf(KeyType.SELECT_ALL, KeyType.COPY, KeyType.PASTE, KeyType.VOICE)
        /** 일반 키 배경색을 쓰는 키 */
        val NORMAL_STYLE_TYPES = TOOLBAR_ACTION_TYPES + setOf(KeyType.CHAR, KeyType.SPACE)
    }
}
