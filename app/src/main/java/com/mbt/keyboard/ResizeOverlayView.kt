package com.mbt.keyboard

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import com.mbt.keyboard.ime.FnTab
import com.mbt.keyboard.ime.KeyboardView
import com.mbt.keyboard.settings.KeyboardGeometry
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * 미리보기([previewContainer]) 위에 겹쳐 그려지는 "직접 누르기" 오버레이.
 * - 위쪽 모드 칩(크기·여백·보조키)마다 바꿀 수 있는 곳 3개를 말풍선과 같은 색으로 칠하고, 상관없는 곳은 흐리게 한다
 * - 말풍선에는 이름과 지금 값(dp)이 보인다. 칠해진 곳이나 말풍선을 누른 채 끌면 바로 바뀐다 (−/+ 없음)
 * - 천천히 끌면 손가락의 1/4만, 빠르게 끌면 손가락만큼 움직인다 ([DragGain])
 * - 가운데를 바깥으로 벌리면 자판이 나뉘고, 끝까지 좁히면 합쳐진다. 숫자 말풍선은 누를 때마다 위↔왼쪽
 */
@SuppressLint("ViewConstructor")
class ResizeOverlayView(
    context: Context,
    private val host: FrameLayout,
    private val keyboard: KeyboardView,
    private val fnTab: FnTab,
    private val getGeometry: () -> KeyboardGeometry,
    private val onGeometryChanged: (KeyboardGeometry) -> Unit,
    private val isSplitActive: () -> Boolean,
    private val getContainerWidth: () -> Int,
    private val onTargetSelected: (Target) -> Unit,
    private val onPartSelected: (Part?) -> Unit,
    private val getNubOffset: () -> IntArray,
    private val setNubOffset: (Int, Int) -> Unit,
    /** 자판을 나눌 수 있는 화면인가 (펼침, 또는 접힘 가로) */
    private val canSplit: () -> Boolean = { false },
    /** 펼친 화면인가: 나누기를 스위치 값(켜기/끄기)으로 저장한다 */
    private val isLargeScreen: () -> Boolean = { false },
    private val setLargeSplit: (Boolean) -> Unit = {},
    /** 숫자 위치 위↔왼쪽 */
    private val onFlipNumberPos: () -> Unit = {},
) : View(context) {

    enum class Target {
        NONE,
        KB_HEIGHT, KB_GAP,
        PAD_LEFT, PAD_TOP, PAD_RIGHT, PAD_BOTTOM,
        TAB_MOVE, TAB_WIDTH, TAB_HEIGHT,
        NUM_WIDTH, SPACE_HEIGHT,
        HIT_LINE, NUB_MOVE,
        KEY_GAP, NUM_POS,
    }

    /** 모드 칩: 크기 / 여백 / 보조키 */
    enum class Mode { SIZE, MARGIN, SIDE }

    /** 미리보기에서 누를 수 있는 부위. HIT(터치 인식)는 보이지 않아서 위쪽 칩으로 고른다 */
    enum class Part { FRAME, KEYS, NUM, SPACE, TAB, NUB, SPLIT, HIT, PAD, NUMPOS }

    var mode: Mode = Mode.SIZE
        set(v) {
            field = v
            invalidate()
        }

    var part: Part? = null
        set(v) {
            field = v
            invalidate()
        }

    var selectedTarget: Target = Target.NONE
        set(v) {
            field = v
            invalidate()
        }

    var selectedHitLine: Int = 1
        set(v) {
            field = v
            invalidate()
        }

    private val d = resources.displayMetrics.density
    private val hitAccent = 0x8C9A7058.toInt()
    private val highlightColor = 0xFF7FAEE0.toInt()
    private val highlightHalo = 0x4D7FAEE0.toInt()

    private val dashPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * d
        strokeCap = Paint.Cap.ROUND
        pathEffect = DashPathEffect(floatArrayOf(6 * d, 4.5f * d), 0f)
    }
    private val hiGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 7.5f * d
        strokeCap = Paint.Cap.ROUND
        color = highlightHalo
    }
    private val hiDashPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3.0f * d
        strokeCap = Paint.Cap.ROUND
        color = highlightColor
    }
    private val handleHaloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = highlightHalo
    }
    private val handleFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val handleStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.2f * d
        color = 0xF2FFFFFF.toInt()
    }
    // 칠하기·흐리기·말풍선
    private val scrimPaint = Paint().apply { color = 0x8C1A1D24.toInt() }
    private val zoneFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val zoneStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.5f * d }
    private val tagFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val tagRing = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2f * d; color = 0xFFFFFFFF.toInt() }
    private val tagText = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt(); textSize = 12 * d }
    private val tagBold = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt(); textSize = 12 * d; typeface = Typeface.DEFAULT_BOLD }
    private val gripPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = 0xF2FFFFFF.toInt() }

    private val glowColor = 0xFFFF2E7E.toInt()
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.5f * d
    }
    private val glowHaloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 8f * d
    }
    private var glowStart = -1L

    /** 터치 자동 보정: 줄마다 키 둘을 차례로 누르게 하고, 키 가운데에서 얼마나 아래를 눌렀는지 잰다 */
    private var calTargets: List<Triple<Int, String, RectF>> = emptyList()   // (경계 번호, 키 라벨, 키 영역: 키보드 좌표)
    private var calIndex = 0
    private val calSamples = HashMap<Int, MutableList<Float>>()
    private var calStep: ((String, Int, Int) -> Unit)? = null
    private var calDone: ((Map<Int, Int>) -> Unit)? = null
    private var calMiss: ((String) -> Unit)? = null
    val calibrating: Boolean get() = calTargets.isNotEmpty()

    /** @return 맞출 줄이 없으면 false. [onStep]은 (누를 키, 지금까지 누른 수, 전체 수) */
    fun startCalibration(
        onStep: (String, Int, Int) -> Unit,
        onDone: (Map<Int, Int>) -> Unit,
        onMiss: (String) -> Unit = {},
    ): Boolean {
        val rows = keyboard.hitRowsForCalibration().filter { it.first in 1..3 }
        calTargets = rows.flatMap { (i, keys) ->
            listOf(keys[keys.size / 4], keys[keys.size - 1 - keys.size / 4]).distinct().map { Triple(i, it.first, it.second) }
        }
        if (calTargets.isEmpty()) return false
        calIndex = 0
        calSamples.clear()
        calStep = onStep
        calDone = onDone
        calMiss = onMiss
        onStep(calTargets[0].second, 0, calTargets.size)
        invalidate()
        return true
    }

    fun cancelCalibration() {
        if (!calibrating) return
        calTargets = emptyList()
        invalidate()
    }

    /** 지금 눌러야 할 키 영역 (이 뷰 좌표) */
    internal fun calibrationTarget(): RectF? = calTargets.getOrNull(calIndex)?.third?.let {
        RectF(it).apply { offset((host.left + keyboard.left).toFloat(), (host.top + keyboard.top).toFloat()) }
    }

    private fun calibrationTap(x: Float, y: Float) {
        val r = calibrationTarget() ?: return
        // 다른 키를 잘못 누른 것은 세지 않는다 (가로는 키 반 칸, 세로는 키 한 칸까지)
        if (x < r.left - r.width() / 2 || x > r.right + r.width() / 2 || abs(y - r.centerY()) > r.height()) {
            calMiss?.invoke(calTargets[calIndex].second)
            return
        }
        calSamples.getOrPut(calTargets[calIndex].first) { ArrayList() } += (y - r.centerY()) / d
        calIndex++
        if (calIndex < calTargets.size) {
            calStep?.invoke(calTargets[calIndex].second, calIndex, calTargets.size)
            invalidate()
            return
        }
        val done = calDone
        val result = TouchCalibration.shifts(calSamples)
        calTargets = emptyList()
        invalidate()
        done?.invoke(result)
    }

    /** 누를 수 있는 부위를 잠깐 빛나게 한다 (열 때, 모드를 바꿀 때, 빈 곳을 누를 때) */
    fun glow() {
        glowStart = SystemClock.uptimeMillis()
        invalidate()
    }

    /** 미리보기를 누른 것처럼 부위를 고른다 (테스트·접근성용). 다른 모드의 부위면 그 모드로 바뀐다 */
    fun select(p: Part?) {
        if (p != null) modeOf(p)?.let { if (mode != it) mode = it }
        part = p
        onPartSelected(p)
    }

    private var dragTarget = Target.NONE
    private var hitLineIndex = -1
    private var downX = 0f
    private var downY = 0f
    private var downRawX = 0f
    private var downRawY = 0f
    private var downTime = 0L
    private var downPart: Part? = null
    private var moved = false
    private var startGeo = KeyboardGeometry()
    private var startKbBaseH = 1f
    private var startTabBaseW = 1f
    private var startTabBaseH = 1f
    private var startNumBaseW = 1f
    // 끈 거리(배율을 곱한 px). 속도에 따라 배율을 바꾸므로 조금씩 더해 간다
    private var lastRawX = 0f
    private var lastRawY = 0f
    private var lastTime = 0L
    private var speed = 0f
    private var gx = 0f
    private var gy = 0f
    /** 두 방향 값(키보드 가로·높이, 키 간격 가로·세로)은 처음 많이 움직인 방향만 */
    private var lockX = false
    private var lockY = false
    /** 왼쪽 반에서 잡으면 가로·틈은 반대 방향으로 */
    private var sideSign = 1
    // 보조탭·빨콩 옮기기 (dp, 소수점까지)
    private var accX = 0f
    private var accY = 0f

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val lp = host.layoutParams as? FrameLayout.LayoutParams
        val hostH = host.measuredHeight + (lp?.topMargin ?: 0) + (lp?.bottomMargin ?: 0)
        val tabH = if (fnTab.visibility == VISIBLE) fnTab.measuredHeight + ((fnTab.layoutParams as? FrameLayout.LayoutParams)?.topMargin ?: 0) else 0
        setMeasuredDimension(w, maxOf(hostH, tabH, 1))
    }

    private fun hostRect(): RectF = RectF(host.left.toFloat(), host.top.toFloat(), host.right.toFloat(), host.bottom.toFloat())
    private fun keysRect(hr: RectF, g: KeyboardGeometry): RectF = RectF(
        (hr.left + g.padLeftDp * d).coerceAtMost(hr.centerX()),
        (hr.top + g.padTopDp * d).coerceAtMost(hr.centerY()),
        (hr.right - g.padRightDp * d).coerceAtLeast(hr.centerX()),
        (hr.bottom - g.padBottomDp * d).coerceAtLeast(hr.centerY()),
    )
    private fun tabRect(): RectF = RectF(fnTab.left.toFloat(), fnTab.top.toFloat(), fnTab.right.toFloat(), fnTab.bottom.toFloat())
    private fun tabShown(): Boolean = fnTab.visibility == VISIBLE && fnTab.width > 0 && fnTab.height > 0

    private fun drawHandle(canvas: Canvas, cx: Float, cy: Float, baseColor: Int, selected: Boolean, radiusDp: Float = 8f) {
        val r = (if (selected) radiusDp + 3.5f else radiusDp) * d
        if (selected) {
            canvas.drawCircle(cx, cy, r + 5f * d, handleHaloPaint)
        }
        handleFill.color = if (selected) highlightColor else baseColor
        canvas.drawCircle(cx, cy, r, handleFill)
        canvas.drawCircle(cx, cy, r, handleStroke)
    }

    private fun nubCenter(): android.graphics.PointF? {
        val c = keyboard.nubCenterOrNull() ?: return null
        return android.graphics.PointF(host.left + keyboard.left + c.x, host.top + keyboard.top + c.y)
    }

    private fun spaceTop(hr: RectF, kr: RectF): Float? = (hr.top + keyboard.spaceRowTopPx()).takeIf { it > kr.top && it < kr.bottom }

    /** 지금 모드에서 누를 수 있는 곳 (오버레이 좌표). 없는 곳은 빠진다 */
    private fun zones(): Map<Part, RectF> {
        val hr = hostRect()
        if (hr.width() <= 0f || hr.height() <= 0f) return emptyMap()
        val kr = keysRect(hr, getGeometry())
        val sy = spaceTop(hr, kr)
        val stripR = if (keyboard.hasSideStrip) hr.left + keyboard.stripRightPx() else kr.left
        val strip = if (keyboard.hasSideStrip && stripR > kr.left) RectF(kr.left, kr.top, stripR, kr.bottom) else null
        val tab = if (tabShown()) tabRect() else null
        val m = LinkedHashMap<Part, RectF>()
        when (mode) {
            Mode.SIZE -> {
                m[Part.FRAME] = RectF(stripR, kr.top, kr.right, sy ?: kr.bottom)
                (strip ?: tab?.takeIf { keyboard.hasTopNumberRow })?.let { m[Part.NUM] = it }
                if (sy != null) m[Part.SPACE] = RectF(kr.left, sy, kr.right, kr.bottom)
            }
            Mode.MARGIN -> {
                m[Part.PAD] = hr
                m[Part.KEYS] = kr
                splitRect(kr, sy)?.let { m[Part.SPLIT] = it }
            }
            Mode.SIDE -> {
                strip?.let { m[Part.NUMPOS] = it }
                tab?.let { m[Part.TAB] = it }
                nubCenter()?.let { c ->
                    val r = NUB_R_DP * d
                    m[Part.NUB] = RectF(c.x - r, c.y - r, c.x + r, c.y + r)
                }
            }
        }
        return m
    }

    /** 가운데 틈. 합쳐져 있으면 가운데 가는 띠 (벌리면 나뉜다) */
    private fun splitRect(kr: RectF, sy: Float?): RectF? {
        if (!canSplit()) return null
        val bottom = sy ?: kr.bottom
        val gw = if (keyboard.split && keyboard.splitGapFraction > 0f) (kr.width() * keyboard.splitGapFraction).coerceAtLeast(20 * d) else 20 * d
        return RectF(kr.centerX() - gw / 2, kr.top, kr.centerX() + gw / 2, bottom)
    }

    private fun splitOn(): Boolean = if (isLargeScreen()) isSplitActive() else getGeometry().gapPct > 0

    private fun partsOf(m: Mode): List<Part> = when (m) {
        Mode.SIZE -> listOf(Part.FRAME, Part.NUM, Part.SPACE)
        Mode.MARGIN -> if (canSplit()) listOf(Part.PAD, Part.KEYS, Part.SPLIT) else listOf(Part.PAD, Part.KEYS)
        Mode.SIDE -> listOf(Part.NUMPOS, Part.TAB, Part.NUB)
    }

    private fun sgn(v: Int) = if (v > 0) "+$v" else "$v"
    private fun dp(px: Float) = (px / d).roundToInt()

    /** 말풍선 (이름, 값). 그 모드에 없는 부위(숫자 줄이 없는 자판 등)는 null */
    private fun tagOf(p: Part, hr: RectF, kr: RectF, z: Map<Part, RectF>): Pair<String, String>? {
        val g = getGeometry()
        return when (p) {
            Part.FRAME -> "키보드" to "${dp(hr.width())}×${dp(hr.height())}dp"
            Part.NUM -> when {
                keyboard.hasSideStrip -> "숫자 칸" to "${dp((z[Part.NUM]?.width() ?: 0f))}dp"
                keyboard.hasTopNumberRow && tabShown() -> "숫자 줄" to "${dp(keyboard.fnKeyHeightPx())}dp"
                else -> null
            }
            Part.SPACE -> z[Part.SPACE]?.let { "스페이스" to "${dp(it.height())}dp" }
            Part.PAD -> "여백" to if (g.padTopDp == g.padBottomDp && g.padBottomDp == g.padLeftDp && g.padLeftDp == g.padRightDp) "${g.padTopDp}dp"
                else "위${g.padTopDp} 아래${g.padBottomDp} 좌${g.padLeftDp} 우${g.padRightDp}"
            Part.KEYS -> "키 간격" to if (g.keyGapDp == g.rowGapDp) "${g.keyGapDp}dp" else "가로${g.keyGapDp} 세로${g.rowGapDp}"
            Part.SPLIT -> "가운데" to if (splitOn()) "틈 ${dp(kr.width() * keyboard.splitGapFraction)}dp" else "합침"
            Part.NUMPOS -> "숫자" to if (keyboard.numberLeft) "왼쪽 ⇄" else "위 ⇄"
            Part.TAB -> "보조탭" to if (tabShown()) "${dp(fnTab.width.toFloat())}×${dp(fnTab.height.toFloat())}dp · 위치 ${sgn(g.fnTabXdp)},${sgn(g.fnTabYdp)}" else "꺼짐"
            Part.NUB -> "빨콩" to (getNubOffset().let { if (nubCenter() != null) "${sgn(it[0])}, ${sgn(it[1])}dp" else "꺼짐" })
            Part.HIT -> null
        }
    }

    /** 말풍선이 가리키는 곳 (x, y) */
    private fun anchorOf(p: Part, hr: RectF, kr: RectF, z: Map<Part, RectF>): Pair<Float, Float> {
        val r = z[p]
        return when (p) {
            Part.FRAME -> hr.left + hr.width() * 0.72f to hr.top
            Part.KEYS -> kr.left + kr.width() * 0.3f to kr.top + kr.height() * 0.35f
            Part.SPLIT -> (r?.centerX() ?: kr.centerX()) to (r?.centerY() ?: kr.centerY())
            Part.PAD -> hr.left + hr.width() * 0.5f to hr.top
            Part.TAB -> if (r != null) r.centerX() to r.top else hr.left + hr.width() * 0.3f to hr.top
            Part.NUB -> if (r != null) r.centerX() to r.top else hr.left + hr.width() * 0.7f to hr.top
            Part.NUMPOS -> if (r != null) r.centerX() to r.top else hr.left + hr.width() * 0.62f to hr.top
            else -> if (r != null) r.centerX() to r.top else hr.centerX() to hr.top
        }
    }

    private class Tag(val part: Part, val name: String, val value: String, val rect: RectF, val ax: Float, val ay: Float, val below: Boolean, val color: Int)

    private fun tags(): List<Tag> {
        val hr = hostRect()
        if (hr.width() <= 0f || hr.height() <= 0f || part == Part.HIT || calibrating) return emptyList()
        val kr = keysRect(hr, getGeometry())
        val z = zones()
        val h = TAG_H_DP * d
        val pointer = 5 * d
        return partsOf(mode).mapIndexedNotNull { i, p ->
            val (name, value) = tagOf(p, hr, kr, z) ?: return@mapIndexedNotNull null
            val (ax, ay) = anchorOf(p, hr, kr, z)
            val w = tagText.measureText("$name ") + tagBold.measureText(value) + 16 * d
            val below = ay - pointer - h < 0f
            val top = if (below) ay + pointer else ay - pointer - h
            val left = (ax - w / 2).coerceIn(2 * d, (width - w - 2 * d).coerceAtLeast(2 * d))
            Tag(p, name, value, RectF(left, top, left + w, top + h), ax, ay, below, ZONE_COLORS[i])
        }
    }

    private fun colorOf(p: Part): Int = partsOf(mode).indexOf(p).let { if (it >= 0) ZONE_COLORS[it] else highlightColor }

    /** 누른 곳의 부위: 말풍선 → 작은 부위부터. 크기 모드는 키보드 어디든 '키보드' */
    private fun partAt(x: Float, y: Float): Part? {
        tags().firstOrNull { RectF(it.rect).apply { inset(-4 * d, -4 * d) }.contains(x, y) }?.let { return it.part }
        val z = zones()
        val hr = hostRect()
        if (hr.width() <= 0f) return null
        val edge = 12 * d
        val near = RectF(hr).apply { inset(-edge, -edge) }
        when (mode) {
            Mode.SIDE -> {
                nubCenter()?.let { c -> if (hypot(x - c.x, y - c.y) <= NUB_HIT_DP * d) return Part.NUB }
                z[Part.TAB]?.let { if (RectF(it).apply { inset(-8 * d, -8 * d) }.contains(x, y)) return Part.TAB }
                z[Part.NUMPOS]?.let { if (it.contains(x, y)) return Part.NUMPOS }
            }
            Mode.SIZE -> {
                z[Part.NUM]?.let { if (RectF(it).apply { inset(-6 * d, -6 * d) }.contains(x, y)) return Part.NUM }
                z[Part.SPACE]?.let { if (it.contains(x, y)) return Part.SPACE }
                if (near.contains(x, y)) return Part.FRAME
            }
            Mode.MARGIN -> {
                val kr = keysRect(hr, getGeometry())
                val inner = RectF(kr).apply { inset(14 * d, 14 * d) }
                if (near.contains(x, y) && !inner.contains(x, y)) return Part.PAD   // 여백은 가장자리를 누를 때만
                z[Part.SPLIT]?.let { if (it.contains(x, y)) return Part.SPLIT }
                if (kr.contains(x, y)) return Part.KEYS
            }
        }
        return null
    }

    private fun modeOf(p: Part): Mode? = when (p) {
        Part.FRAME, Part.NUM, Part.SPACE -> Mode.SIZE
        Part.PAD, Part.KEYS, Part.SPLIT -> Mode.MARGIN
        Part.NUMPOS, Part.TAB, Part.NUB -> Mode.SIDE
        Part.HIT -> null
    }

    /** 누른 부위와 자리로 무엇을 끌지 정한다 */
    private fun targetFor(p: Part?, x: Float, y: Float): Target {
        val hr = hostRect()
        return when (p) {
            Part.FRAME -> Target.KB_HEIGHT
            Part.NUM -> if (keyboard.hasSideStrip) Target.NUM_WIDTH else if (keyboard.hasTopNumberRow && tabShown()) Target.TAB_HEIGHT else Target.NONE
            Part.SPACE -> Target.SPACE_HEIGHT
            Part.KEYS -> Target.KEY_GAP
            Part.SPLIT -> Target.KB_GAP
            Part.NUMPOS -> Target.NUM_POS
            Part.NUB -> if (nubCenter() != null) Target.NUB_MOVE else Target.NONE
            Part.PAD -> {
                val dist = listOf(x - hr.left, y - hr.top, hr.right - x, hr.bottom - y)
                listOf(Target.PAD_LEFT, Target.PAD_TOP, Target.PAD_RIGHT, Target.PAD_BOTTOM)[dist.indices.minBy { dist[it] }]
            }
            Part.TAB -> {
                if (!tabShown()) return Target.NONE
                val tr = tabRect()
                val e = 16 * d
                when {
                    x > tr.right - e && x < tr.right + 10 * d && y in tr.top..tr.bottom -> Target.TAB_WIDTH
                    y < tr.top + e && y > tr.top - 10 * d && x in tr.left..tr.right -> Target.TAB_HEIGHT
                    else -> Target.TAB_MOVE   // 가운데를 끌면 통째로 옮긴다
                }
            }
            Part.HIT, null -> Target.NONE
        }
    }

    override fun onDraw(canvas: Canvas) {
        val hr = hostRect()
        if (hr.width() <= 0f || hr.height() <= 0f) return
        drawGlow(canvas)
        calibrationTarget()?.let { canvas.drawRoundRect(it, 6 * d, 6 * d, hiGlowPaint); canvas.drawRoundRect(it, 6 * d, 6 * d, hiDashPaint) }
        if (part == Part.HIT) {
            drawHitLines(canvas, hr)
            return
        }
        if (calibrating) return
        val kr = keysRect(hr, getGeometry())
        val z = zones()
        // 지금 모드와 상관없는 곳은 흐리게
        when (mode) {
            Mode.SIZE -> {}
            Mode.MARGIN -> {
                canvas.drawRect(hr, scrimPaint)
                if (tabShown()) canvas.drawRect(tabRect(), scrimPaint)
            }
            Mode.SIDE -> {
                canvas.save()
                z[Part.NUMPOS]?.let { canvas.clipOutRect(it) }
                z[Part.NUB]?.let { canvas.clipOutRect(it) }
                canvas.drawRect(hr, scrimPaint)
                canvas.restore()
            }
        }
        // 누를 수 있는 곳을 말풍선 색으로 칠한다. 하나를 고르면 그곳만 진하게
        partsOf(mode).forEach { p ->
            val r = z[p] ?: return@forEach
            if (part != null && part != p) return@forEach
            val c = colorOf(p)
            zoneFill.color = (c and 0x00FFFFFF) or (if (part == p) 0x66000000 else 0x38000000)
            zoneStroke.color = (c and 0x00FFFFFF) or 0xB3000000.toInt()
            when (p) {
                Part.PAD -> {   // 여백은 키 바깥 띠만
                    canvas.save()
                    canvas.clipOutRect(kr)
                    canvas.drawRect(hr, zoneFill)
                    canvas.restore()
                    canvas.drawRect(hr, zoneStroke)
                }
                Part.NUB -> {
                    canvas.drawCircle(r.centerX(), r.centerY(), r.width() / 2 + 3 * d, zoneFill)
                    canvas.drawCircle(r.centerX(), r.centerY(), r.width() / 2 + 3 * d, zoneStroke)
                }
                else -> {
                    canvas.drawRoundRect(r, 6 * d, 6 * d, zoneFill)
                    canvas.drawRoundRect(r, 6 * d, 6 * d, zoneStroke)
                }
            }
        }
        // 보조키 모드: 보조탭 손잡이 (오른쪽 = 폭, 위 = 높이)
        if (mode == Mode.SIDE && tabShown() && (part == null || part == Part.TAB)) {
            val tr = tabRect()
            val w = 3 * d
            canvas.drawRoundRect(tr.right - w, tr.centerY() - 10 * d, tr.right + w, tr.centerY() + 10 * d, w, w, gripPaint)
            canvas.drawRoundRect(tr.centerX() - 10 * d, tr.top - w, tr.centerX() + 10 * d, tr.top + w, w, w, gripPaint)
        }
        tags().forEach { drawTag(canvas, it) }
    }

    private fun drawTag(canvas: Canvas, t: Tag) {
        val r = t.rect
        tagFill.color = t.color
        val path = Path().apply {
            addRoundRect(r, r.height() / 2, r.height() / 2, Path.Direction.CW)
            val px = t.ax.coerceIn(r.left + 8 * d, r.right - 8 * d)
            val tip = 5 * d
            if (t.below) { moveTo(px - tip, r.top + 1); lineTo(px, r.top - tip); lineTo(px + tip, r.top + 1) }
            else { moveTo(px - tip, r.bottom - 1); lineTo(px, r.bottom + tip); lineTo(px + tip, r.bottom - 1) }
            close()
        }
        canvas.drawPath(path, tagFill)
        if (part == t.part) canvas.drawRoundRect(r, r.height() / 2, r.height() / 2, tagRing)
        val base = r.centerY() - (tagText.descent() + tagText.ascent()) / 2
        val nameText = "${t.name} "
        canvas.drawText(nameText, r.left + 8 * d, base, tagText)
        canvas.drawText(t.value, r.left + 8 * d + tagText.measureText(nameText), base, tagBold)
    }

    private fun drawHitLines(canvas: Canvas, hr: RectF) {
        val ys = keyboard.hitZoneYs()
        dashPaint.color = hitAccent
        for (r in 1 until ys.size) {
            val y = hr.top + ys[r]
            val sel = selectedTarget == Target.HIT_LINE && selectedHitLine == r
            canvas.drawLine(hr.left + 4 * d, y, hr.right - 4 * d, y, if (sel) hiDashPaint else dashPaint)
            val hx = hr.left + hr.width() * (0.3f + 0.2f * ((r - 1) % 3))
            drawHandle(canvas, hx, y, hitAccent, sel, 7.5f)
        }
    }

    private fun drawGlow(canvas: Canvas) {
        if (glowStart < 0) return
        val t = SystemClock.uptimeMillis() - glowStart
        if (t >= GLOW_MS) { glowStart = -1; return }
        val a = if (t < GLOW_MS - GLOW_FADE_MS) 1f else (GLOW_MS - t) / GLOW_FADE_MS.toFloat()
        glowPaint.color = glowColor
        glowPaint.alpha = (230 * a).toInt()
        glowHaloPaint.color = glowColor
        glowHaloPaint.alpha = (70 * a).toInt()
        if (part != Part.HIT) zones().forEach { (p, r) ->
            val rr = if (p == Part.NUB) r.width() / 2 else 6 * d
            canvas.drawRoundRect(r, rr, rr, glowHaloPaint)
            canvas.drawRoundRect(r, rr, rr, glowPaint)
        }
        postInvalidateOnAnimation()
    }

    /** 터치 인식 경계 선 중 누른 것 */
    private fun hitLineAt(y: Float, hr: RectF): Boolean {
        val ys = keyboard.hitZoneYs()
        var bestDist = 20f * d
        hitLineIndex = -1
        for (r in 1 until ys.size) {
            val dist = abs(y - (hr.top + ys[r]))
            if (dist < bestDist) {
                bestDist = dist
                hitLineIndex = r
            }
        }
        return hitLineIndex >= 1
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (calibrating) {
            // 키보드는 손가락이 닿는 순간 키를 정하므로, 뗄 때가 아니라 닿을 때 위치를 잰다
            if (e.actionMasked == MotionEvent.ACTION_DOWN || e.actionMasked == MotionEvent.ACTION_POINTER_DOWN) {
                calibrationTap(e.getX(e.actionIndex), e.getY(e.actionIndex))
            }
            return true
        }
        val hr = hostRect()
        val g = getGeometry()
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.x; downY = e.y
                downRawX = e.rawX; downRawY = e.rawY; downTime = e.eventTime
                lastRawX = e.rawX; lastRawY = e.rawY; lastTime = e.eventTime; speed = 0f
                gx = 0f; gy = 0f; lockX = false; lockY = false
                moved = false
                startGeo = g
                startKbBaseH = ((keyboard.height.takeIf { it > 0 } ?: 1).toFloat() / (g.heightPct / 100f)).coerceAtLeast(1f)
                startTabBaseW = ((fnTab.width.takeIf { it > 0 } ?: 1).toFloat() / (g.fnTabWidthPct / 100f)).coerceAtLeast(1f)
                startTabBaseH = ((fnTab.height.takeIf { it > 0 } ?: 1).toFloat() / (g.fnTabHeightPct / 100f)).coerceAtLeast(1f)
                startNumBaseW = (hr.width() * 0.19f / 0.8f).coerceAtLeast(1f)
                if (part == Part.HIT) {
                    downPart = Part.HIT
                    dragTarget = if (hitLineAt(e.y, hr)) Target.HIT_LINE else Target.NONE
                    if (dragTarget == Target.HIT_LINE) {
                        moved = true
                        selectedTarget = dragTarget
                        selectedHitLine = hitLineIndex
                        onTargetSelected(dragTarget)
                    } else downPart = partAt(e.x, e.y)
                } else {
                    downPart = partAt(e.x, e.y)
                    dragTarget = targetFor(downPart, e.x, e.y)
                }
                sideSign = when (dragTarget) {
                    Target.KB_GAP -> if (e.x < (zones()[Part.SPLIT]?.centerX() ?: hr.centerX())) -1 else 1
                    else -> if (e.x < hr.centerX()) -1 else 1
                }
                if (dragTarget == Target.TAB_MOVE) { accX = g.fnTabXdp.toFloat(); accY = g.fnTabYdp.toFloat() }
                if (dragTarget == Target.NUB_MOVE) getNubOffset().let { accX = it[0].toFloat(); accY = it[1].toFloat() }
                parent?.requestDisallowInterceptTouchEvent(true)
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (!moved) {
                    val ddx = e.rawX - downRawX
                    val ddy = e.rawY - downRawY
                    if (hypot(ddx, ddy) < SLOP_DP * d) return true
                    // 숫자 위치는 누르기만 (끌면 아무 일 없음)
                    if (dragTarget == Target.NONE || dragTarget == Target.NUM_POS) return true
                    moved = true
                    if (part != downPart) select(downPart)
                    selectedTarget = dragTarget
                    onTargetSelected(dragTarget)
                    if (dragTarget == Target.KB_HEIGHT || dragTarget == Target.KEY_GAP) {
                        if (abs(ddx) > abs(ddy)) lockX = true else lockY = true
                    }
                    // 손가락이 움직이기 시작한 거리부터 바로 반영한다
                    lastRawX = downRawX; lastRawY = downRawY; lastTime = downTime
                }
                if (dragTarget == Target.HIT_LINE) {
                    val dyDp = ((e.rawY - downRawY) / d).roundToInt()
                    val first = keyboard.hitLineFirst
                    val updated = when (if (first < 0) -1 else hitLineIndex - 1 + first) {
                        0 -> startGeo.copy(hit0Dp = startGeo.hit0Dp + dyDp).clamped()
                        1 -> startGeo.copy(hit1Dp = startGeo.hit1Dp + dyDp).clamped()
                        2 -> startGeo.copy(hit2Dp = startGeo.hit2Dp + dyDp).clamped()
                        3 -> startGeo.copy(hit3Dp = startGeo.hit3Dp + dyDp).clamped()
                        else -> startGeo
                    }
                    if (updated != getGeometry()) onGeometryChanged(updated)
                    invalidate()
                    return true
                }
                if (dragTarget == Target.TAB_MOVE || dragTarget == Target.NUB_MOVE) {
                    moveSlowly(e)
                    return true
                }
                dragBy(e)
                return true
            }
            MotionEvent.ACTION_UP -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                if (!moved) {
                    // 누르기만 했다: 숫자는 위↔왼쪽, 부위는 고르거나(같은 부위면 해제), 빈 곳이면 다시 빛나게
                    when (downPart) {
                        null -> if (part != null) select(null) else glow()
                        Part.NUMPOS -> {
                            onFlipNumberPos()
                            if (part != null) select(null)
                        }
                        else -> select(if (part == downPart) null else downPart)
                    }
                }
                dragTarget = Target.NONE
                invalidate()
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                dragTarget = Target.NONE
                invalidate()
                return true
            }
        }
        return false
    }

    /** 배율을 곱해 끈 거리를 더하고, 잡은 값만 바꾼다 (나머지는 지금 값 그대로) */
    private fun dragBy(e: MotionEvent) {
        val mx = e.rawX - lastRawX
        val my = e.rawY - lastRawY
        val dt = (e.eventTime - lastTime).coerceAtLeast(1L)
        speed = DragGain.smooth(speed, hypot(mx, my) / d / dt)
        lastRawX = e.rawX; lastRawY = e.rawY; lastTime = e.eventTime
        val k = DragGain.of(speed)
        if (!lockY) gx += mx * k
        if (!lockX) gy += my * k
        val hr = hostRect()
        val cw = getContainerWidth().coerceAtLeast(1)
        val cur = getGeometry()
        val s = startGeo
        val xDp = (gx / d).roundToInt()
        val yDp = (gy / d).roundToInt()
        val updated = when (dragTarget) {
            Target.KB_HEIGHT -> if (lockX) cur.copy(widthPct = s.widthPct + (sideSign * 2 * gx / cw * 100f).roundToInt()).clamped()
                else cur.copy(heightPct = s.heightPct + (-gy / startKbBaseH * 100f).roundToInt()).clamped()
            Target.KEY_GAP -> if (lockX) cur.copy(keyGapDp = s.keyGapDp + xDp).clamped() else cur.copy(rowGapDp = s.rowGapDp + yDp).clamped()
            Target.KB_GAP -> splitBy(cur, cw) ?: return
            Target.PAD_LEFT -> cur.copy(padLeftDp = s.padLeftDp + xDp).clamped()
            Target.PAD_RIGHT -> cur.copy(padRightDp = s.padRightDp - xDp).clamped()
            Target.PAD_TOP -> cur.copy(padTopDp = s.padTopDp - yDp).clamped()           // 위로 끌면 늘어난다 (키보드는 아래에 붙어 있다)
            Target.PAD_BOTTOM -> cur.copy(padBottomDp = s.padBottomDp - yDp).clamped()
            Target.TAB_WIDTH -> {
                val maxW = if (keyboard.hasTopNumberRow) 100 else KeyboardGeometry.FN_TAB_WIDTH_MAX
                val wPct = (s.fnTabWidthPct + (gx / startTabBaseW * 100f).roundToInt()).coerceIn(KeyboardGeometry.FN_TAB_WIDTH_MIN, maxW)
                cur.copy(fnTabWidthPct = wPct).clamped()
            }
            Target.TAB_HEIGHT -> cur.copy(fnTabHeightPct = s.fnTabHeightPct + (-gy / startTabBaseH * 100f).roundToInt()).clamped()
            Target.NUM_WIDTH -> cur.copy(numHeightPct = s.numHeightPct + (gx / startNumBaseW * 100f).roundToInt()).clamped()
            Target.SPACE_HEIGHT -> {
                val rowH = (hr.height() / 4f).coerceAtLeast(1f)
                cur.copy(spaceRowPct = s.spaceRowPct + (-gy / rowH * 100f).roundToInt()).clamped()
            }
            else -> cur
        }
        if (updated != cur) onGeometryChanged(updated)
        invalidate()
    }

    /** 가운데 틈: 바깥으로 벌리면 나뉘고, 끝까지 좁힌 뒤 더 좁히면 합쳐진다 */
    private fun splitBy(cur: KeyboardGeometry, cw: Int): KeyboardGeometry? {
        val spread = sideSign * gx
        if (isLargeScreen()) {
            if (!isSplitActive()) {
                if (spread > SPLIT_ON_DP * d) {
                    setLargeSplit(true)
                    startGeo = startGeo.copy(gapPct = SPLIT_START_PCT)
                    gx = 0f
                    onGeometryChanged(cur.copy(gapPct = SPLIT_START_PCT).clamped())
                }
                return null
            }
            val raw = startGeo.gapPct + (spread / cw * 200f).roundToInt()
            if (raw < KeyboardGeometry.GAP_MIN - SPLIT_OFF_PCT) {
                setLargeSplit(false)
                startGeo = startGeo.copy(gapPct = KeyboardGeometry.GAP_MIN)
                gx = 0f
                return null
            }
            return cur.copy(gapPct = raw).clamped()
        }
        // 접힘 가로: 틈 0 = 합침
        return cur.copy(gapPct = startGeo.gapPct + (spread / cw * 200f).roundToInt()).clamped()
    }

    /** 보조탭·빨콩 옮기기: 빠르게 끌면 손가락 그대로, 천천히 끌면 1/4만 */
    private fun moveSlowly(e: MotionEvent) {
        val mx = e.rawX - lastRawX
        val my = e.rawY - lastRawY
        val dt = (e.eventTime - lastTime).coerceAtLeast(1L)
        speed = DragGain.smooth(speed, hypot(mx, my) / d / dt)
        lastRawX = e.rawX; lastRawY = e.rawY; lastTime = e.eventTime
        val k = DragGain.of(speed)
        accX += mx / d * k
        accY += my / d * k
        if (dragTarget == Target.TAB_MOVE) {
            if (keyboard.hasTopNumberRow) accX = getGeometry().fnTabXdp.toFloat()
            val g = getGeometry()
            val updated = g.copy(fnTabXdp = accX.roundToInt(), fnTabYdp = accY.roundToInt()).clamped()
            accX = accX.coerceIn(KeyboardGeometry.FN_TAB_X_MIN.toFloat(), KeyboardGeometry.FN_TAB_X_MAX.toFloat())
            accY = accY.coerceIn(KeyboardGeometry.FN_TAB_Y_MIN.toFloat(), KeyboardGeometry.FN_TAB_Y_MAX.toFloat())
            if (updated != g) onGeometryChanged(updated)
        } else {
            val max = com.mbt.keyboard.settings.Prefs.NUB_OFFSET_MAX.toFloat()
            accX = accX.coerceIn(-max, max)
            accY = accY.coerceIn(-max, max)
            val cur = getNubOffset()
            val nx = accX.roundToInt()
            val ny = accY.roundToInt()
            if (nx != cur[0] || ny != cur[1]) setNubOffset(nx, ny)
        }
        invalidate()
    }

    companion object {
        private const val GLOW_MS = 3800L
        private const val GLOW_FADE_MS = 1000L
        private const val SLOP_DP = 6f
        // KeyboardView의 빨콩 크기와 같게
        private const val NUB_R_DP = 10f
        private const val NUB_HIT_DP = 18f
        private const val TAG_H_DP = 22f
        /** 합쳐진 자판을 이만큼(dp) 벌리면 나뉜다. 나뉠 때 틈은 [SPLIT_START_PCT]%부터 */
        private const val SPLIT_ON_DP = 8f
        private const val SPLIT_START_PCT = 4
        /** 틈이 최소일 때 더 좁히면(%) 합쳐진다 */
        private const val SPLIT_OFF_PCT = 5
        /** 말풍선·칠하기 색 (모드마다 1·2·3번째): 파랑, 주황, 초록 */
        private val ZONE_COLORS = intArrayOf(0xFF3F7FE0.toInt(), 0xFFE2892B.toInt(), 0xFF27A06A.toInt())
    }
}

/**
 * 끌기 배율 (마우스 감도와 같은 원리). 속도는 dp/ms.
 * 느리면(≤[SLOW]) 손가락의 [LOW]배, 빠르면(≥[FAST]) 1배, 그 사이는 부드럽게(제곱 곡선) 올라간다.
 */
/** 터치 자동 보정: 줄마다 키 가운데에서 아래로 누른 거리(dp) 평균의 0.8배를 그 줄 아래 인식 경계 이동량으로 */
object TouchCalibration {
    const val FACTOR = 0.8f

    fun shifts(samples: Map<Int, List<Float>>): Map<Int, Int> = samples.filterValues { it.isNotEmpty() }.mapValues { (_, v) ->
        (v.average().toFloat() * FACTOR).roundToInt().coerceIn(KeyboardGeometry.HIT_MIN, KeyboardGeometry.HIT_MAX)
    }
}

object DragGain {
    const val SLOW = 0.12f
    const val FAST = 0.6f
    const val LOW = 0.25f

    fun of(speedDpPerMs: Float): Float {
        val t = ((speedDpPerMs - SLOW) / (FAST - SLOW)).coerceIn(0f, 1f)
        return LOW + (1f - LOW) * t * t
    }

    /** 이벤트마다 튀는 속도를 고르게 */
    fun smooth(prev: Float, now: Float): Float = prev * 0.6f + now * 0.4f
}
