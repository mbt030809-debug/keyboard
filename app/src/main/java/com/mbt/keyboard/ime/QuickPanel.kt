package com.mbt.keyboard.ime

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.mbt.keyboard.phrase.Phrases

/**
 * 엔터를 꾹 누르면 뜨는 패널. 위쪽 탭으로 두 화면을 오간다.
 *
 * - **상용문구**: 네모난 칸이 3열로 배치되고 행은 개수만큼 늘어난다(스크롤). 칸을 탭하면 입력.
 *   위쪽 "편집"을 켜면 칸을 탭해 고치고, 끝의 "+ 추가" 칸으로 새 문구를 넣는다.
 *   편집 중에는 칸 오른쪽 위 ✕로 삭제하고, 칸을 길게 눌러 끌면 원하는 자리에 끼워 넣는다 (나머지는 밀린다)
 * - **최근기록**: 최근에 복사한 글자 목록(최신이 위). 항목을 탭하면 입력, 항목 오른쪽 ✕로 삭제,
 *   목록 위 "모두 지우기"로 전체 삭제
 *
 * 입력하면 키보드로 돌아가고, 오른쪽 위 ✕로도 닫을 수 있다.
 */
@SuppressLint("ViewConstructor")
class QuickPanel(
    context: Context,
    private val listener: Listener,
    private val theme: KeyboardTheme = KeyboardTheme.current(context),
) : LinearLayout(context) {

    interface Listener {
        /** 상용문구·최근기록 항목을 눌러 입력 */
        fun onInsert(text: String)
        /** 최근기록 항목 하나 삭제 */
        fun onDeleteClip(text: String)
        /** 최근기록 모두 삭제 */
        fun onClearClips()
        fun onClose()
        /** 탭을 바꿨다 (다음에 열 때 같은 탭으로 열기 위한 기억용) */
        fun onTabChanged(tab: Int) {}
        /** 편집 모드에서 상용문구 칸을 눌렀다 ([index]번 문구 고치기) */
        fun onEditPhrase(index: Int) {}
        /** 편집 모드에서 "+ 추가" 칸을 눌렀다 */
        fun onAddPhrase() {}
        /** 편집 모드에서 상용문구 칸의 ✕를 눌렀다 */
        fun onDeletePhrase(index: Int) {}
        /** 편집 모드에서 [from]번 문구를 끌어 [to]번 자리에 놓았다 */
        fun onMovePhrase(from: Int, to: Int) {}
    }

    private val density = resources.displayMetrics.density

    private var phrases: List<String> = emptyList()
    private var clips: List<String> = emptyList()

    /** 지금 보이는 탭 ([TAB_PHRASES] 또는 [TAB_CLIPS]) */
    var tab = TAB_PHRASES
        private set

    /** 상용문구 편집 모드: 칸을 탭하면 입력 대신 고치기 */
    var editing = false
        private set

    /** 방금 지운 문구와 되돌리기 동작 (잠깐만 보인다) */
    private var undoText: String? = null
    private var undoAction: (() -> Unit)? = null
    private val undoHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private var undoView: View? = null
    private val hideUndo = Runnable { clearUndo() }

    /** 편집 모드의 문구 칸들 (목록 순서) — 끌어 옮길 때 놓을 자리를 찾는다 */
    private var editCells: List<View> = emptyList()
    private var drag: Drag? = null
    private var touchX = 0f
    private var touchY = 0f

    private class Drag(val from: Int, val cell: View, val downX: Float, val downY: Float, val startScroll: Int) {
        var to = from
    }

    private val container = LinearLayout(context).apply {
        orientation = VERTICAL
        setPadding(dp(10), dp(6), dp(10), dp(8))
    }
    private val scroll = ScrollView(context).apply {
        addView(container, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }
    val phrasesTab = tabView("상용문구") { select(TAB_PHRASES, notify = true) }
    val clipsTab = tabView("최근기록") { select(TAB_CLIPS, notify = true) }
    val editButton = tabView("편집") { editing = !editing; render() }

    init {
        orientation = VERTICAL
        background = theme.backgroundDrawable()

        val header = LinearLayout(context).apply { orientation = HORIZONTAL }
        header.addView(phrasesTab, LayoutParams(0, dp(40), 1f))
        header.addView(clipsTab, LayoutParams(0, dp(40), 1f))
        header.addView(editButton, LayoutParams(dp(56), dp(40)))
        header.addView(
            TextView(context).apply {
                text = "✕"
                textSize = 17f
                gravity = Gravity.CENTER
                setTextColor(theme.text)
                setOnClickListener { listener.onClose() }
            },
            LayoutParams(dp(48), dp(40)),
        )
        addView(header, LayoutParams(LayoutParams.MATCH_PARENT, dp(40)))
        addView(scroll, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        render()
    }

    /** 하단 내비게이션 바 영역만큼 아래 여백 */
    fun setBottomInset(px: Int) = setPadding(0, 0, 0, px)

    /** 패널을 열 때 두 목록과 처음 보여줄 탭을 넘긴다 */
    fun open(phrases: List<String>, clips: List<String>, startTab: Int, editing: Boolean = false) {
        this.phrases = phrases
        this.clips = clips
        this.editing = editing
        clearUndo()
        select(if (startTab == TAB_CLIPS) TAB_CLIPS else TAB_PHRASES, notify = false)
    }

    /** 최근기록이 바뀌었을 때(삭제 등) 목록만 갱신 */
    fun setClips(clips: List<String>) {
        this.clips = clips
        if (tab == TAB_CLIPS) render()
    }

    /** 문구를 지우거나 옮긴 뒤 보던 위치 그대로 목록만 갱신 */
    fun setPhrases(phrases: List<String>) {
        this.phrases = phrases
        if (tab == TAB_PHRASES) render(keepScroll = true)
    }

    /** 문구를 지운 뒤 잠깐 "되돌리기"를 보여준다 ([UNDO_MS] 뒤 사라짐) */
    fun showUndo(text: String, undo: () -> Unit) {
        undoText = text
        undoAction = undo
        undoHandler.removeCallbacks(hideUndo)
        undoHandler.postDelayed(hideUndo, UNDO_MS)
        renderUndo()
    }

    private fun clearUndo() {
        undoText = null
        undoAction = null
        undoHandler.removeCallbacks(hideUndo)
        renderUndo()
    }

    /** 되돌리기 줄은 목록 아래에 고정해, 스크롤해 있어도 보이게 한다 */
    private fun renderUndo() {
        undoView?.let { removeView(it) }
        undoView = null
        val removed = undoText ?: return
        if (tab != TAB_PHRASES || !editing) return
        val shown = if (removed.length > 12) removed.take(12) + "…" else removed
        val row = TextView(context).apply {
            id = com.mbt.keyboard.R.id.phraseUndo
            text = "“$shown” 지웠어요 · 되돌리기"
            textSize = 13f
            gravity = Gravity.CENTER_VERTICAL
            setTextColor(theme.accent)
            setPadding(dp(18), dp(4), dp(18), dp(4))
            setOnClickListener {
                val act = undoAction
                clearUndo()
                act?.invoke()
            }
        }
        undoView = row
        addView(row, LayoutParams(LayoutParams.MATCH_PARENT, dp(36)))
    }

    private fun select(t: Int, notify: Boolean) {
        tab = t
        render()
        if (notify) listener.onTabChanged(t)
    }

    // ---------------------------------------------------------------- 화면

    private fun render(keepScroll: Boolean = false) {
        stopDrag()
        val y = scroll.scrollY
        editCells = emptyList()
        styleTab(phrasesTab, tab == TAB_PHRASES)
        styleTab(clipsTab, tab == TAB_CLIPS)
        editButton.text = if (editing) "완료" else "편집"
        styleTab(editButton, editing)
        editButton.visibility = if (tab == TAB_PHRASES) VISIBLE else INVISIBLE
        container.removeAllViews()
        if (tab == TAB_PHRASES) renderPhrases() else renderClips()
        renderUndo()
        if (keepScroll) scroll.post { scroll.scrollTo(0, y) } else scroll.scrollTo(0, 0)
    }

    private fun renderPhrases() {
        if (!editing) {
            if (phrases.isEmpty()) {
                container.addView(guide("저장된 상용구가 없어요\n위쪽 편집을 눌러 추가해 주세요"))
                return
            }
            addGrid(phrases.map { phraseCell(it) })
            return
        }
        val cells = phrases.mapIndexed { i, text -> editCell(i, text) }
        editCells = cells
        val add = if (phrases.size < Phrases.MAX) {
            listOf(phraseCell("+ 추가").apply {
                background = box(editing = true)
                setTextColor(theme.accent)
                setOnClickListener { listener.onAddPhrase() }
            })
        } else emptyList()
        addGrid(cells + add)
    }

    /** 편집 모드 칸: 탭하면 고치기, 오른쪽 위 ✕로 삭제, 길게 눌러 끌면 옮기기 */
    @SuppressLint("ClickableViewAccessibility")
    private fun editCell(index: Int, text: String): View {
        val label = phraseCell(text).apply {
            setPadding(dp(6), dp(6), dp(18), dp(6))
            background = box(editing = true)
            setOnClickListener { listener.onEditPhrase(index) }
        }
        val frame = withCross(label) { listener.onDeletePhrase(index) }
        label.setOnLongClickListener { startDrag(index, frame); true }
        label.setOnTouchListener { v, e ->
            touchX = e.rawX
            touchY = e.rawY
            if (drag == null) return@setOnTouchListener false
            when (e.actionMasked) {
                MotionEvent.ACTION_MOVE -> moveDrag()
                MotionEvent.ACTION_UP -> { v.isPressed = false; dropDrag() }
                MotionEvent.ACTION_CANCEL -> { v.isPressed = false; stopDrag() }
            }
            true
        }
        return frame
    }

    /** 칸 오른쪽 위에 작은 ✕를 얹는다 */
    private fun withCross(cell: View, onDelete: () -> Unit): View {
        val frame = android.widget.FrameLayout(context)
        frame.addView(cell, android.widget.FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        frame.addView(
            TextView(context).apply {
                text = "✕"
                textSize = 11f
                gravity = Gravity.CENTER
                setTextColor(theme.text)
                alpha = 0.6f
                setOnClickListener { onDelete() }
            },
            android.widget.FrameLayout.LayoutParams(dp(24), dp(24), Gravity.TOP or Gravity.END),
        )
        return frame
    }

    // ---------------------------------------------------------------- 끌어 옮기기

    private fun startDrag(index: Int, cell: View) {
        drag = Drag(index, cell, touchX, touchY, scroll.scrollY)
        cell.parent.requestDisallowInterceptTouchEvent(true)
        // 다른 줄에 가려지지 않게 끄는 칸과 그 줄을 위로 올린다
        (cell.parent as View).translationZ = 1f
        cell.translationZ = 1f
        cell.alpha = 0.85f
        post(autoScroll)
    }

    private fun moveDrag() {
        val d = drag ?: return
        d.cell.translationX = touchX - d.downX
        d.cell.translationY = touchY - d.downY + (scroll.scrollY - d.startScroll)
        // 손가락에 가장 가까운 자리에 끼워 넣는다. 자리는 끌기 전 칸 위치(레이아웃 좌표)로 본다
        val at = IntArray(2)
        container.getLocationOnScreen(at)
        val fx = touchX - at[0]
        val fy = touchY - at[1]
        var best = d.from
        var bestDistance = Float.MAX_VALUE
        editCells.indices.forEach { i ->
            val c = editCells[i]
            val dx = slotX(c) + c.width / 2f - fx
            val dy = slotY(c) + c.height / 2f - fy
            val distance = dx * dx + dy * dy
            if (distance < bestDistance) { bestDistance = distance; best = i }
        }
        if (best != d.to) {
            d.to = best
            makeRoom(d)
        }
    }

    private fun slotX(cell: View) = (cell.parent as View).left + cell.left
    private fun slotY(cell: View) = (cell.parent as View).top + cell.top

    /** 나머지 칸을 한 칸씩 밀거나 당겨, 끼워 넣었을 때의 순서를 미리 보여준다 */
    private fun makeRoom(d: Drag) {
        editCells.forEachIndexed { i, c ->
            if (i == d.from) return@forEachIndexed
            val j = when {
                i > d.from && i <= d.to -> i - 1
                i < d.from && i >= d.to -> i + 1
                else -> i
            }
            (c.parent as View).translationZ = 0f
            c.animate()
                .translationX((slotX(editCells[j]) - slotX(c)).toFloat())
                .translationY((slotY(editCells[j]) - slotY(c)).toFloat())
                .setDuration(SHIFT_MS)
        }
        // 같은 줄의 칸을 되돌리면서 내려간 끄는 줄을 다시 위로
        (d.cell.parent as View).translationZ = 1f
    }

    /** 끌던 손가락이 목록 위·아래 끝에 있으면 따라서 스크롤한다 */
    private val autoScroll = object : Runnable {
        override fun run() {
            if (drag == null) return
            val at = IntArray(2)
            scroll.getLocationOnScreen(at)
            val step = when {
                touchY < at[1] + dp(32) -> -dp(8)
                touchY > at[1] + scroll.height - dp(32) -> dp(8)
                else -> 0
            }
            if (step != 0 && scroll.canScrollVertically(step)) {
                scroll.scrollBy(0, step)
                moveDrag()
            }
            postDelayed(this, 16)
        }
    }

    private fun dropDrag() {
        val d = drag ?: return
        stopDrag()
        if (d.to != d.from) listener.onMovePhrase(d.from, d.to)
    }

    private fun stopDrag() {
        val d = drag ?: return
        drag = null
        removeCallbacks(autoScroll)
        editCells.forEach { it.animate().cancel(); it.translationX = 0f; it.translationY = 0f }
        d.cell.translationZ = 0f
        (d.cell.parent as? View)?.translationZ = 0f
        d.cell.alpha = 1f
    }

    /** 상용문구·최근기록 공통: 한 행에 [COLUMNS]칸씩 네모난 칸으로 배치 (행은 개수만큼 늘어난다) */
    private fun addGrid(cells: List<View>) {
        cells.chunked(COLUMNS).forEach { rowItems ->
            val row = LinearLayout(context).apply {
                orientation = HORIZONTAL
                isBaselineAligned = false
            }
            repeat(COLUMNS) { i ->
                val cell: View = rowItems.getOrNull(i) ?: View(context)
                // 가로는 3등분(열 정렬), 세로는 MATCH_PARENT: 같은 줄 칸들은 가장 큰 칸 높이로 통일(행 정렬)
                row.addView(cell, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f).apply { setMargins(dp(3), dp(3), dp(3), dp(3)) })
            }
            container.addView(row, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        }
    }

    private fun renderClips() {
        if (clips.isEmpty()) {
            container.addView(guide("복사한 내용이 여기에 쌓여요\n(설정에서 끌 수 있어요)"))
            return
        }
        // 목록 맨 위 오른쪽: 모두 지우기
        container.addView(
            TextView(context).apply {
                text = "모두 지우기"
                textSize = 12f
                gravity = Gravity.CENTER_VERTICAL or Gravity.END
                setTextColor(theme.text)
                alpha = 0.7f
                setPadding(dp(8), dp(4), dp(8), dp(4))
                setOnClickListener { listener.onClearClips() }
            },
            LayoutParams(LayoutParams.MATCH_PARENT, dp(32)),
        )
        addGrid(clips.map { clipCell(it) })
    }

    private fun guide(message: String) = TextView(context).apply {
        text = message
        textSize = 14f
        gravity = Gravity.CENTER
        setTextColor(theme.text)
        alpha = 0.7f
        setPadding(dp(16), dp(32), dp(16), dp(32))
    }

    /** 네모난 칸 하나: 최소 높이 [CELL_MIN_HEIGHT_DP], 글이 길면 최대 3줄까지 늘어난다 */
    private fun phraseCell(text: String) = TextView(context).apply {
        this.text = text
        textSize = 14f
        setTextColor(theme.text)
        gravity = Gravity.CENTER
        minHeight = dp(CELL_MIN_HEIGHT_DP)
        maxLines = 3
        ellipsize = TextUtils.TruncateAt.END
        setPadding(dp(6), dp(6), dp(6), dp(6))
        background = box()
        setOnClickListener { listener.onInsert(text) }
    }

    /** 최근기록 칸: 상용문구 칸과 같은 모양, 오른쪽 위 작은 ✕로 개별 삭제 */
    private fun clipCell(text: String): View =
        withCross(phraseCell(text).apply { setPadding(dp(6), dp(6), dp(18), dp(6)) }) { listener.onDeleteClip(text) }

    /** 불투명 칸 배경 (편집 모드는 테두리를 강조색으로) */
    private fun box(editing: Boolean = false) = GradientDrawable().apply {
        cornerRadius = 10 * density
        setColor(theme.solid(theme.key))
        setStroke(dp(1), if (editing) theme.accent else theme.solid(theme.keyPressed))
    }

    private fun tabView(label: String, onClick: () -> Unit) = TextView(context).apply {
        text = label
        textSize = 15f
        gravity = Gravity.CENTER
        setOnClickListener { onClick() }
    }

    private fun styleTab(v: TextView, selected: Boolean) {
        v.setTextColor(if (selected) theme.accent else theme.text)
        v.alpha = if (selected) 1f else 0.6f
        v.setTypeface(null, if (selected) Typeface.BOLD else Typeface.NORMAL)
    }

    private fun dp(v: Int) = (v * density).toInt()

    companion object {
        const val TAB_PHRASES = 0
        const val TAB_CLIPS = 1
        private const val COLUMNS = 3
        private const val CELL_MIN_HEIGHT_DP = 52
        /** 문구를 지운 뒤 되돌리기가 보이는 시간 */
        const val UNDO_MS = 5000L
        private const val SHIFT_MS = 120L
    }
}
