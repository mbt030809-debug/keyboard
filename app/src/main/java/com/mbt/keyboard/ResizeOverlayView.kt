package com.mbt.keyboard

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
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
 * 미리보기([previewContainer]) 위에 겹쳐 그려지는 "직접 누르기" 오버레이 (안 A).
 * - 미리보기에서 부위(배경 틀·글자 키·숫자·스페이스바 줄·보조탭·빨콩·갈라진 틈)를 누르면 [onPartSelected]로 알려 아래 카드에 그 부위 조절만 나온다
 * - 처음 열 때와 빈 곳을 누를 때 누를 수 있는 부위가 잠깐 빛난다 ([glow])
 * - 고른 부위의 점선 핸들은 끌어서 바로 조절하고, 보조탭·빨콩은 몸통을 끌어 옮긴다. 천천히 끌면 손가락의 1/4만 움직인다 ([DragGain])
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
) : View(context) {

    enum class Target {
        NONE,
        KB_HEIGHT, KB_GAP,
        PAD_LEFT, PAD_TOP, PAD_RIGHT, PAD_BOTTOM,
        TAB_MOVE, TAB_WIDTH, TAB_HEIGHT,
        NUM_WIDTH, SPACE_HEIGHT,
        HIT_LINE, NUB_MOVE,
    }

    /** 미리보기에서 누를 수 있는 부위. HIT(터치 인식)는 보이지 않아서 위쪽 칩으로 고른다 */
    enum class Part { FRAME, KEYS, NUM, SPACE, TAB, NUB, SPLIT, HIT }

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
    // 글래스모피즘 슬레이트 테마와 조화로운 저채도·반투명 가이드 팔레트 (비선택은 은은하게, 선택은 글로우 실선+링으로 명확하게)
    private val accent = 0x8C4B6B94.toInt()
    private val padAccent = 0x8C6E6A94.toInt()
    private val tabAccent = 0x8C4F7D6E.toInt()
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

    /** 누를 수 있는 부위를 잠깐 빛나게 한다 (열 때, 빈 곳을 누를 때) */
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

    fun glow() {
        glowStart = SystemClock.uptimeMillis()
        invalidate()
    }

    /** 미리보기를 누른 것처럼 부위를 고른다 (테스트·접근성용) */
    fun select(p: Part?) {
        part = p
        onPartSelected(p)
    }

    private var dragTarget = Target.NONE
    private var hitLineIndex = -1
    private var downRawX = 0f
    private var downRawY = 0f
    private var downPart: Part? = null
    private var downOutside = false
    private var moved = false
    private var startGeo = KeyboardGeometry()
    private var startKbBaseH = 1f
    private var startTabBaseW = 1f
    private var startTabBaseH = 1f
    // 보조탭·빨콩 끌기: 속도에 따라 배율을 바꾸므로 움직임을 조금씩 더해 간다 (dp, 소수점까지)
    private var lastRawX = 0f
    private var lastRawY = 0f
    private var lastTime = 0L
    private var speed = 0f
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

    private fun drawHandle(canvas: Canvas, cx: Float, cy: Float, baseColor: Int, selected: Boolean, radiusDp: Float = 8f) {
        val r = (if (selected) radiusDp + 3.5f else radiusDp) * d
        if (selected) {
            canvas.drawCircle(cx, cy, r + 5f * d, handleHaloPaint)
        }
        handleFill.color = if (selected) highlightColor else baseColor
        canvas.drawCircle(cx, cy, r, handleFill)
        canvas.drawCircle(cx, cy, r, handleStroke)
    }

    private fun drawSelectedLine(canvas: Canvas, x1: Float, y1: Float, x2: Float, y2: Float) {
        canvas.drawLine(x1, y1, x2, y2, hiGlowPaint)
        canvas.drawLine(x1, y1, x2, y2, hiDashPaint)
    }

    private fun nubCenter(): android.graphics.PointF? {
        val c = keyboard.nubCenterOrNull() ?: return null
        return android.graphics.PointF(host.left + keyboard.left + c.x, host.top + keyboard.top + c.y)
    }

    /** 부위별 영역 (오버레이 좌표). 없는 부위는 빠진다 */
    private fun partRects(): Map<Part, RectF> {
        val hr = hostRect()
        if (hr.width() <= 0f || hr.height() <= 0f) return emptyMap()
        val kr = keysRect(hr, getGeometry())
        val m = LinkedHashMap<Part, RectF>()
        m[Part.FRAME] = hr
        m[Part.KEYS] = kr
        if (keyboard.hasSideStrip) m[Part.NUM] = RectF(kr.left, kr.top, hr.left + keyboard.stripRightPx(), kr.bottom)
        val sy = hr.top + keyboard.spaceRowTopPx()
        if (sy > hr.top && sy < kr.bottom) m[Part.SPACE] = RectF(kr.left, sy, kr.right, kr.bottom)
        if (keyboard.split && keyboard.splitGapFraction > 0f) {
            val gw = (kr.width() * keyboard.splitGapFraction).coerceAtLeast(12 * d)
            m[Part.SPLIT] = RectF(kr.centerX() - gw / 2, kr.top, kr.centerX() + gw / 2, if (sy > hr.top) sy else kr.bottom)
        }
        if (fnTab.visibility == VISIBLE) {
            val tr = tabRect()
            if (tr.width() > 0f && tr.height() > 0f) m[Part.TAB] = tr
        }
        nubCenter()?.let { c ->
            val r = NUB_R_DP * d
            m[Part.NUB] = RectF(c.x - r, c.y - r, c.x + r, c.y + r)
        }
        return m
    }

    /** 누른 곳의 부위. 작은 부위부터 보고, 틀 가장자리(12dp)는 틀로 본다 */
    private fun partAt(x: Float, y: Float): Part? {
        val rects = partRects()
        nubCenter()?.let { c -> if (hypot(x - c.x, y - c.y) <= NUB_HIT_DP * d) return Part.NUB }
        rects[Part.TAB]?.let { if (x in (it.left - 8 * d)..(it.right + 8 * d) && y in (it.top - 8 * d)..(it.bottom + 8 * d)) return Part.TAB }
        val hr = rects[Part.FRAME] ?: return null
        val edge = 12 * d
        if (x in (hr.left - edge)..(hr.right + edge) && y in (hr.top - 2 * edge)..(hr.bottom + edge) &&
            (x < hr.left + edge || x > hr.right - edge || y < hr.top + edge || y > hr.bottom - edge)
        ) return Part.FRAME
        listOf(Part.SPLIT, Part.NUM, Part.SPACE, Part.KEYS).forEach { p -> rects[p]?.let { if (it.contains(x, y)) return p } }
        return if (hr.contains(x, y)) Part.FRAME else null
    }

    override fun onDraw(canvas: Canvas) {
        val hr = hostRect()
        if (hr.width() <= 0f || hr.height() <= 0f) return
        drawGlow(canvas)
        calibrationTarget()?.let { canvas.drawRoundRect(it, 6 * d, 6 * d, hiGlowPaint); canvas.drawRoundRect(it, 6 * d, 6 * d, hiDashPaint) }
        val p = part ?: return
        val g = getGeometry()
        val rects = partRects()
        // 고른 부위는 파란 실선으로 감싼다 (보조탭·빨콩은 아래 핸들/원으로 대신)
        if (p != Part.HIT && p != Part.TAB) rects[p]?.let { canvas.drawRoundRect(it, 6 * d, 6 * d, hiGlowPaint); canvas.drawRoundRect(it, 6 * d, 6 * d, hiDashPaint) }
        when (p) {
            Part.FRAME -> {
                dashPaint.color = accent
                if (selectedTarget == Target.KB_HEIGHT) drawSelectedLine(canvas, hr.left + d, hr.top + d, hr.right - d, hr.top + d)
                drawHandle(canvas, hr.left + hr.width() * 0.18f, hr.top + 2 * d, accent, selectedTarget == Target.KB_HEIGHT)
                val kr = keysRect(hr, g)
                dashPaint.color = padAccent
                canvas.drawRect(kr, dashPaint)
                if (selectedTarget == Target.PAD_LEFT) drawSelectedLine(canvas, kr.left, kr.top, kr.left, kr.bottom)
                if (selectedTarget == Target.PAD_RIGHT) drawSelectedLine(canvas, kr.right, kr.top, kr.right, kr.bottom)
                if (selectedTarget == Target.PAD_TOP) drawSelectedLine(canvas, kr.left, kr.top, kr.right, kr.top)
                if (selectedTarget == Target.PAD_BOTTOM) drawSelectedLine(canvas, kr.left, kr.bottom, kr.right, kr.bottom)
                drawHandle(canvas, kr.left, kr.centerY(), padAccent, selectedTarget == Target.PAD_LEFT, 7.5f)
                drawHandle(canvas, kr.right, kr.centerY(), padAccent, selectedTarget == Target.PAD_RIGHT, 7.5f)
                drawHandle(canvas, kr.centerX(), kr.top, padAccent, selectedTarget == Target.PAD_TOP, 7.5f)
                drawHandle(canvas, kr.centerX(), kr.bottom, padAccent, selectedTarget == Target.PAD_BOTTOM, 7.5f)
            }
            Part.SPACE -> {
                val sy = hr.top + keyboard.spaceRowTopPx()
                if (sy > hr.top && sy < hr.bottom) drawHandle(canvas, hr.centerX(), sy, accent, selectedTarget == Target.SPACE_HEIGHT)
            }
            Part.SPLIT -> if (isSplitActive()) drawHandle(canvas, hr.centerX(), hr.top + hr.height() * 0.25f, accent, selectedTarget == Target.KB_GAP, 7.5f)
            Part.NUM -> if (keyboard.hasSideStrip) drawHandle(canvas, hr.left + keyboard.stripRightPx(), hr.centerY(), accent, selectedTarget == Target.NUM_WIDTH)
            Part.TAB -> {
                val tr = rects[Part.TAB] ?: return
                canvas.drawRoundRect(tr, 8 * d, 8 * d, hiGlowPaint)
                canvas.drawRoundRect(tr, 8 * d, 8 * d, hiDashPaint)
                drawHandle(canvas, tr.right - 1 * d, tr.centerY(), tabAccent, selectedTarget == Target.TAB_WIDTH, 7.5f)
                drawHandle(canvas, tr.centerX(), tr.top + 1 * d, tabAccent, selectedTarget == Target.TAB_HEIGHT, 7.5f)
            }
            Part.HIT -> {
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
            Part.KEYS, Part.NUB -> {}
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
        partRects().forEach { (p, r) ->
            val rr = if (p == Part.NUB) r.width() / 2 else 6 * d
            canvas.drawRoundRect(r, rr, rr, glowHaloPaint)
            canvas.drawRoundRect(r, rr, rr, glowPaint)
        }
        postInvalidateOnAnimation()
    }

    private fun near(px: Float, py: Float, tx: Float, ty: Float, tolDp: Float = 24f): Boolean {
        val tol = tolDp * d
        return abs(px - tx) <= tol && abs(py - ty) <= tol
    }

    /** 고른 부위의 핸들 중 누른 곳 */
    private fun handleAt(x: Float, y: Float, hr: RectF, g: KeyboardGeometry): Target {
        when (part) {
            Part.FRAME -> {
                val kr = keysRect(hr, g)
                val outTopX = hr.left + hr.width() * 0.18f
                return when {
                    near(x, y, outTopX, hr.top, 26f) || (abs(y - hr.top) <= 14 * d && x < kr.centerX() - 28 * d) -> Target.KB_HEIGHT
                    near(x, y, kr.left, kr.centerY(), 24f) || (abs(x - kr.left) <= 14 * d && y in kr.top..kr.bottom) -> Target.PAD_LEFT
                    near(x, y, kr.right, kr.centerY(), 24f) || (abs(x - kr.right) <= 14 * d && y in kr.top..kr.bottom) -> Target.PAD_RIGHT
                    near(x, y, kr.centerX(), kr.top, 24f) || (abs(y - kr.top) <= 14 * d && x in kr.left..kr.right) -> Target.PAD_TOP
                    near(x, y, kr.centerX(), kr.bottom, 24f) || (abs(y - kr.bottom) <= 14 * d && x in kr.left..kr.right) -> Target.PAD_BOTTOM
                    else -> Target.NONE
                }
            }
            Part.SPACE -> {
                val sy = hr.top + keyboard.spaceRowTopPx()
                if (sy > hr.top && (near(x, y, hr.centerX(), sy, 24f) || (abs(y - sy) <= 14 * d && x in hr.left..hr.right))) return Target.SPACE_HEIGHT
            }
            Part.SPLIT -> if (isSplitActive() && near(x, y, hr.centerX(), hr.top + hr.height() * 0.25f, 24f)) return Target.KB_GAP
            Part.NUM -> {
                val sx = hr.left + keyboard.stripRightPx()
                if (keyboard.hasSideStrip && (near(x, y, sx, hr.centerY(), 24f) || (abs(x - sx) <= 14 * d && y in hr.top..hr.bottom))) return Target.NUM_WIDTH
            }
            Part.TAB -> if (fnTab.visibility == VISIBLE) {
                val tr = tabRect()
                if (near(x, y, tr.right, tr.centerY(), 22f)) return Target.TAB_WIDTH
                if (near(x, y, tr.centerX(), tr.top, 22f)) return Target.TAB_HEIGHT
            }
            Part.HIT -> {
                val ys = keyboard.hitZoneYs()
                var bestDist = 20f * d
                for (r in 1 until ys.size) {
                    val dist = abs(y - (hr.top + ys[r]))
                    if (dist < bestDist) {
                        bestDist = dist
                        hitLineIndex = r
                    }
                }
                if (hitLineIndex >= 1) return Target.HIT_LINE
            }
            else -> {}
        }
        return Target.NONE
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
                downRawX = e.rawX; downRawY = e.rawY
                lastRawX = e.rawX; lastRawY = e.rawY; lastTime = e.eventTime; speed = 0f
                moved = false
                startGeo = g
                startKbBaseH = ((keyboard.height.takeIf { it > 0 } ?: 1).toFloat() / (g.heightPct / 100f)).coerceAtLeast(1f)
                startTabBaseW = ((fnTab.width.takeIf { it > 0 } ?: 1).toFloat() / (g.fnTabWidthPct / 100f)).coerceAtLeast(1f)
                startTabBaseH = ((fnTab.height.takeIf { it > 0 } ?: 1).toFloat() / (g.fnTabHeightPct / 100f)).coerceAtLeast(1f)
                hitLineIndex = -1
                dragTarget = handleAt(e.x, e.y, hr, g)
                downPart = if (dragTarget != Target.NONE) part else partAt(e.x, e.y)
                downOutside = downPart == null
                if (dragTarget == Target.NONE) {
                    // 보조탭·빨콩 몸통은 고르지 않아도 바로 끌 수 있다 (끌기 시작은 조금 움직인 뒤)
                    dragTarget = when (downPart) {
                        Part.TAB -> Target.TAB_MOVE
                        Part.NUB -> Target.NUB_MOVE
                        else -> Target.NONE
                    }
                    if (dragTarget == Target.TAB_MOVE) { accX = g.fnTabXdp.toFloat(); accY = g.fnTabYdp.toFloat() }
                    if (dragTarget == Target.NUB_MOVE) getNubOffset().let { accX = it[0].toFloat(); accY = it[1].toFloat() }
                } else {
                    moved = true
                    selectedTarget = dragTarget
                    if (dragTarget == Target.HIT_LINE) selectedHitLine = hitLineIndex
                    onTargetSelected(dragTarget)
                }
                parent?.requestDisallowInterceptTouchEvent(true)
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (!moved) {
                    if (hypot(e.rawX - downRawX, e.rawY - downRawY) < SLOP_DP * d) return true
                    if (dragTarget == Target.NONE) return true
                    moved = true
                    lastRawX = e.rawX; lastRawY = e.rawY; lastTime = e.eventTime
                    if (part != downPart) select(downPart)
                    selectedTarget = dragTarget
                    onTargetSelected(dragTarget)
                    return true
                }
                if (dragTarget == Target.TAB_MOVE || dragTarget == Target.NUB_MOVE) {
                    moveSlowly(e)
                    return true
                }
                val dx = e.rawX - downRawX
                val dy = e.rawY - downRawY
                val dxDp = (dx / d).roundToInt()
                val dyDp = (dy / d).roundToInt()
                val cw = getContainerWidth().coerceAtLeast(1)
                val updated = when (dragTarget) {
                    Target.KB_HEIGHT -> {
                        val deltaPct = (-dy / startKbBaseH * 100f).roundToInt()
                        startGeo.copy(heightPct = startGeo.heightPct + deltaPct).clamped()
                    }
                    Target.KB_GAP -> {
                        val deltaPct = (dx / cw * 160f).roundToInt()
                        startGeo.copy(gapPct = startGeo.gapPct + deltaPct).clamped()
                    }
                    Target.PAD_LEFT -> startGeo.copy(padLeftDp = startGeo.padLeftDp + dxDp).clamped()
                    Target.PAD_RIGHT -> startGeo.copy(padRightDp = startGeo.padRightDp - dxDp).clamped()
                    Target.PAD_TOP -> startGeo.copy(padTopDp = startGeo.padTopDp + dyDp).clamped()
                    Target.PAD_BOTTOM -> startGeo.copy(padBottomDp = startGeo.padBottomDp - dyDp).clamped()
                    Target.TAB_WIDTH -> {
                        val maxW = if (keyboard.hasTopNumberRow) 100 else KeyboardGeometry.FN_TAB_WIDTH_MAX
                        val wPct = (startGeo.fnTabWidthPct + (dx / startTabBaseW * 100f).roundToInt()).coerceIn(KeyboardGeometry.FN_TAB_WIDTH_MIN, maxW)
                        startGeo.copy(fnTabWidthPct = wPct).clamped()
                    }
                    Target.TAB_HEIGHT -> {
                        val hPct = startGeo.fnTabHeightPct + (-dy / startTabBaseH * 100f).roundToInt()
                        startGeo.copy(fnTabHeightPct = hPct).clamped()
                    }
                    Target.NUM_WIDTH -> {
                        val baseW = (hr.width() * 0.19f / 0.8f).coerceAtLeast(1f)
                        val deltaPct = (dx / baseW * 100f).roundToInt()
                        startGeo.copy(numHeightPct = startGeo.numHeightPct + deltaPct).clamped()
                    }
                    Target.SPACE_HEIGHT -> {
                        val rowH = (hr.height() / 4f).coerceAtLeast(1f)
                        val deltaPct = (-dy / rowH * 100f).roundToInt()
                        startGeo.copy(spaceRowPct = startGeo.spaceRowPct + deltaPct).clamped()
                    }
                    Target.HIT_LINE -> {
                        val first = keyboard.hitLineFirst
                        when (if (first < 0) -1 else hitLineIndex - 1 + first) {
                            0 -> startGeo.copy(hit0Dp = startGeo.hit0Dp + dyDp).clamped()
                            1 -> startGeo.copy(hit1Dp = startGeo.hit1Dp + dyDp).clamped()
                            2 -> startGeo.copy(hit2Dp = startGeo.hit2Dp + dyDp).clamped()
                            3 -> startGeo.copy(hit3Dp = startGeo.hit3Dp + dyDp).clamped()
                            else -> startGeo
                        }
                    }
                    else -> startGeo
                }
                if (updated != getGeometry()) {
                    onGeometryChanged(updated)
                    invalidate()
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                if (!moved) {
                    // 누르기만 했다: 부위를 고르거나(같은 부위면 해제), 빈 곳이면 다시 빛나게 한다
                    if (downOutside) {
                        glow()
                        if (part != null) select(null)
                    } else {
                        select(if (part == downPart) null else downPart)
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
    const val FAST = 0.9f
    const val LOW = 0.25f

    fun of(speedDpPerMs: Float): Float {
        val t = ((speedDpPerMs - SLOW) / (FAST - SLOW)).coerceIn(0f, 1f)
        return LOW + (1f - LOW) * t * t
    }

    /** 이벤트마다 튀는 속도를 고르게 */
    fun smooth(prev: Float, now: Float): Float = prev * 0.6f + now * 0.4f
}
