package com.mbt.keyboard

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.material.chip.Chip
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.slider.Slider
import com.mbt.keyboard.ime.FnTab
import com.mbt.keyboard.ime.KeyboardFrame
import com.mbt.keyboard.ime.KeyboardHost
import com.mbt.keyboard.ime.KeyboardTheme
import com.mbt.keyboard.ime.KeyboardView
import com.mbt.keyboard.layout.Layouts
import com.mbt.keyboard.settings.KeyboardGeometry
import com.mbt.keyboard.settings.Prefs
import com.mbt.keyboard.settings.ScreenProfile

/**
 * 키보드 크기·배치 조절 UI 컨트롤러 (안 A: 미리보기에서 바꿀 곳을 직접 누르기).
 * 미리보기에서 부위를 누르면 위쪽 카드에 그 부위 조절만 나온다. 보이지 않는 터치 인식 경계는 위쪽 칩으로 고른다.
 */
class ResizePane(
    private val context: Context,
    private val root: View,
    private val layoutInflater: LayoutInflater,
) {
    /** 지금 편집 중인 화면 상태. 처음엔 지금 화면, 위쪽 칩으로 다른 화면 값도 고칠 수 있다 */
    private var large = ScreenProfile.isLarge(context)
    private var landscape = ScreenProfile.isLandscape(context)
    private val nowLarge = large
    private val nowLandscape = landscape
    /** 빨콩 위치를 편집 중인 언어 (미리보기도 이 언어 자판으로 보여 준다) */
    private var nubEnglish = false
    private var geometry: KeyboardGeometry = Prefs.geometry(context, large, landscape)
    /** 마지막으로 저장돼 있던 값. 화면에서 바꾸지 않았으면 다시 저장하지 않는다 (불러온 설정을 옛 값으로 덮지 않게) */
    private var savedGeometry = Prefs.geometry(context, large, landscape)
    private val host: FrameLayout
    private val keyboard: KeyboardView
    private val fnTab: FnTab
    private val overlay: ResizeOverlayView

    private var splitActive = false

    /** 여백 4방향, 키 간격 가로·세로를 함께 바꾸기 (이번에 열린 동안만) */
    private var padLink = false
    private var gapLink = false
    /** 되돌리기: 바꾸기 전 값. 0.7초 안에 이어진 변경은 한 번으로 묶는다 */
    private data class Snap(val g: KeyboardGeometry, val english: Boolean, val nx: Int, val ny: Int)
    private val undo = ArrayDeque<Snap>()
    private var lastSnap: Snap? = null
    private var lastChangeAt = Long.MIN_VALUE / 2
    /** 되돌리기·기본값처럼 여러 값을 한꺼번에 놓을 때는 묶음 규칙을 건너뛴다 */
    private var skipLink = false
    /** 화면 상태 칩: (칩 id, 펼침, 가로) */
    private val profileChips = listOf(
        Triple(R.id.profileFoldPortrait, false, false), Triple(R.id.profileFoldLandscape, false, true),
        Triple(R.id.profileOpenPortrait, true, false), Triple(R.id.profileOpenLandscape, true, true),
    )

    private class Stepper(
        val row: View,
        val target: ResizeOverlayView.Target,
        val hitLine: Int,
        val value: TextView,
        val slider: Slider?,
        val current: (() -> Int)?,
        val minus: View,
        val plus: View,
        val text: () -> String,
        val canMinus: () -> Boolean,
        val canPlus: () -> Boolean,
    )
    private val steppers = ArrayList<Stepper>()

    private var containerWidthPx = context.resources.displayMetrics.widthPixels
    private val density get() = context.resources.displayMetrics.density
    private val handler = Handler(Looper.getMainLooper())

    init {
        splitActive = if (large) Prefs.splitOnLargeScreen(context) else landscape
        keyboard = KeyboardView(context).also {
            it.showHitZones = false
            it.theme = KeyboardTheme.current(context)
            it.numberLeft = Prefs.numberKeysLeft(context)
            it.keyboardLayout = Layouts.byId(Prefs.koreanLayout(context))
            it.split = splitActive && (large || geometry.gapPct > 0)
        }
        host = FrameLayout(context).apply {
            addView(keyboard, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))
        }
        val previewContainer = root.findViewById<FrameLayout>(R.id.previewContainer)
        previewContainer.addView(
            host, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT),
        )
        fnTab = FnTab(context, keyboard).also { it.visibility = View.GONE }
        keyboard.onRelayoutRequested = { fnTab.requestLayout(); fnTab.invalidate(); overlay.invalidate() }
        previewContainer.addView(
            fnTab, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, android.view.Gravity.TOP or android.view.Gravity.START),
        )
        overlay = ResizeOverlayView(
            context = context,
            host = host,
            keyboard = keyboard,
            fnTab = fnTab,
            getGeometry = { geometry },
            onGeometryChanged = { updated ->
                geometry = updated
                refresh()
            },
            isSplitActive = { splitActive },
            getContainerWidth = { containerWidthPx },
            onTargetSelected = {
                refresh()
            },
            onPartSelected = { showPart(it) },
            getNubOffset = { intArrayOf(nubX(), nubY()) },
            setNubOffset = { x, y ->
                setNub(x, y)
                refresh()
            },
        )
        previewContainer.addView(
            overlay, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT),
        )
        previewContainer.addOnLayoutChangeListener { _, l, _, r, _, _, _, _, _ ->
            val w = r - l
            if (w > 0 && w != containerWidthPx) {
                containerWidthPx = w
                previewContainer.post { refresh() }
            }
        }

        // 맨 앞 한/영 전환 버튼: 누를 때마다 미리보기 자판과 빨콩 위치 편집 대상이 바뀐다
        val langChip = root.findViewById<Chip>(R.id.langChip)
        fun langLabel() = if (nubEnglish) "EN" else "한"
        langChip.text = langLabel()
        // 부위 고르기와 다른 동작(한/영 전환)임을 색으로 구분
        langChip.chipBackgroundColor = android.content.res.ColorStateList.valueOf(0xFFE8735A.toInt())
        langChip.setTextColor(0xFFFFFFFF.toInt())
        langChip.chipStrokeWidth = 0f
        langChip.setOnClickListener {
            nubEnglish = !nubEnglish
            langChip.text = langLabel()
            refresh(); showPart(overlay.part)
        }
        // 터치 인식 경계는 미리보기에 안 보여서 칩으로 고른다
        root.findViewById<Chip>(R.id.hitChip).setOnClickListener {
            if (overlay.calibrating) {   // 자동 맞추기 중이면 그만두기만 한다 (값은 그대로)
                showPart(ResizeOverlayView.Part.HIT)
                root.findViewById<TextView>(R.id.resizeHint).text = "자동 맞추기를 그만뒀어요. 값은 그대로예요"
                return@setOnClickListener
            }
            overlay.select(if (overlay.part == ResizeOverlayView.Part.HIT) null else ResizeOverlayView.Part.HIT)
        }

        bindProfileChips()
        root.findViewById<View>(R.id.undoChip).setOnClickListener { undoLast() }
        root.findViewById<View>(R.id.resetChip).apply {
            setOnClickListener {
                val part = this@ResizePane.overlay.part
                if (part == null) root.findViewById<TextView>(R.id.resizeHint).text = "부위를 고르거나, 길게 누르면 이 화면 값 전부 기본값"
                else resetPart(part)
            }
            setOnLongClickListener { resetAll(); true }
        }
        root.findViewById<View>(R.id.copyChip).setOnClickListener { askCopy() }

        showPart(null)
        refresh()
        overlay.glow()
    }

    private fun profileName(l: Boolean, la: Boolean) = (if (l) "펼침 " else "접힘 ") + (if (la) "가로" else "세로")

    /** 화면 상태 4가지 칩: 지금 화면이 아닌 것도 골라 고칠 수 있다 */
    private fun bindProfileChips() {
        profileChips.forEach { (id, l, la) ->
            root.findViewById<Chip>(id).apply {
                text = profileName(l, la) + if (l == nowLarge && la == nowLandscape) " (지금)" else ""
                isChecked = l == large && la == landscape
                setOnClickListener { switchProfile(l, la) }
            }
        }
    }

    internal fun switchProfile(l: Boolean, la: Boolean) {
        if (l != large || la != landscape) {
            large = l; landscape = la
            savedGeometry = Prefs.geometry(context, large, landscape)
            geometry = savedGeometry
            undo.clear(); lastSnap = null
        }
        profileChips.forEach { (id, pl, pla) -> root.findViewById<Chip>(id).isChecked = pl == large && pla == landscape }
        showPart(overlay.part)
    }

    private fun defaults() = KeyboardGeometry(
        gapPct = if (!large && landscape) KeyboardGeometry.GAP_NORMAL_LANDSCAPE_DEFAULT else KeyboardGeometry.GAP_DEFAULT,
    )

    /** 고른 부위의 값만 기본값으로 */
    internal fun resetPart(part: ResizeOverlayView.Part) {
        lastChangeAt = Long.MIN_VALUE / 2   // 기본값은 따로 한 번 되돌릴 수 있게
        val d = defaults()
        val g = geometry
        skipLink = true
        geometry = when (part) {
            ResizeOverlayView.Part.FRAME -> g.copy(
                heightPct = d.heightPct, widthPct = d.widthPct,
                padLeftDp = d.padLeftDp, padTopDp = d.padTopDp, padRightDp = d.padRightDp, padBottomDp = d.padBottomDp,
                gapPct = if (!large && landscape) d.gapPct else g.gapPct,
            )
            ResizeOverlayView.Part.KEYS -> g.copy(keyGapDp = d.keyGapDp, rowGapDp = d.rowGapDp)
            ResizeOverlayView.Part.NUM -> g.copy(numHeightPct = d.numHeightPct, numRowGapDp = d.numRowGapDp)
            ResizeOverlayView.Part.SPACE -> g.copy(spaceRowPct = d.spaceRowPct)
            ResizeOverlayView.Part.TAB -> g.copy(
                fnTabHeightPct = d.fnTabHeightPct, fnTabWidthPct = d.fnTabWidthPct, fnTabPadDp = d.fnTabPadDp,
                fnTabXdp = d.fnTabXdp, fnTabYdp = d.fnTabYdp,
            )
            ResizeOverlayView.Part.SPLIT -> g.copy(gapPct = d.gapPct)
            ResizeOverlayView.Part.HIT -> g.copy(hit0Dp = d.hit0Dp, hit1Dp = d.hit1Dp, hit2Dp = d.hit2Dp, hit3Dp = d.hit3Dp)
            ResizeOverlayView.Part.NUB -> { setNub(0, 0); g }
        }
        refresh()
        skipLink = false
        lastChangeAt = Long.MIN_VALUE / 2
        showPart(part)
    }

    /** 이 화면 상태의 값 전부 기본값으로 (되돌리기로 돌릴 수 있다) */
    internal fun resetAll() {
        lastChangeAt = Long.MIN_VALUE / 2   // 기본값은 따로 한 번 되돌릴 수 있게
        skipLink = true
        geometry = defaults()
        setNub(0, 0)
        refresh()
        skipLink = false
        lastChangeAt = Long.MIN_VALUE / 2
        showPart(overlay.part)
    }

    internal fun undoLast() {
        val s = undo.removeLastOrNull() ?: return
        skipLink = true
        geometry = s.g
        Prefs.setNubOffset(context, s.english, large, landscape, s.nx, s.ny)
        lastSnap = null
        refresh()
        skipLink = false
        lastChangeAt = Long.MIN_VALUE / 2
        showPart(overlay.part)
    }

    /** 지금 고친 화면 상태의 값을 다른 화면 상태에도 똑같이 */
    private fun askCopy() {
        val others = profileChips.map { it.second to it.third }.filter { it != (large to landscape) }
        val picked = BooleanArray(others.size)
        com.google.android.material.dialog.MaterialAlertDialogBuilder(context)
            .setTitle("${profileName(large, landscape)} 값을 다른 화면에도")
            .setMultiChoiceItems(others.map { profileName(it.first, it.second) }.toTypedArray(), picked) { _, i, on -> picked[i] = on }
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton("복사") { _, _ -> copyTo(others.filterIndexed { i, _ -> picked[i] }) }
            .show()
    }

    internal fun copyTo(targets: List<Pair<Boolean, Boolean>>) {
        refresh()
        targets.forEach { (l, la) ->
            // 가운데 틈은 화면마다 뜻이 달라(일반 화면 가로는 0이면 안 나눔) 큰 화면끼리만 복사한다
            val gap = if (l && large) geometry.gapPct else Prefs.geometry(context, l, la).gapPct
            Prefs.setGeometry(context, l, geometry.copy(gapPct = gap), la)
            listOf(false, true).forEach { en ->
                Prefs.setNubOffset(context, en, l, la,
                    Prefs.nubOffsetX(context, en, large, landscape), Prefs.nubOffsetY(context, en, large, landscape))
            }
        }
    }

    private fun nubX() = Prefs.nubOffsetX(context, nubEnglish, large, landscape)
    private fun nubY() = Prefs.nubOffsetY(context, nubEnglish, large, landscape)

    /** 화면을 열 때 누를 수 있는 곳을 잠깐 빛나게 한다 */
    fun onShown() {
        overlay.glow()
    }


    private fun signedDp(v: Int) = if (v > 0) "+${v}dp" else "${v}dp"

    /** 고른 부위의 조절만 카드에 보여 준다. null이면 안내 한 줄 */
    private fun showPart(part: ResizeOverlayView.Part?) {
        overlay.cancelCalibration()
        if (overlay.part != part) overlay.part = part
        keyboard.showHitZones = part == ResizeOverlayView.Part.HIT
        root.findViewById<Chip>(R.id.hitChip).isChecked = part == ResizeOverlayView.Part.HIT
        overlay.selectedTarget = when (part) {
            ResizeOverlayView.Part.FRAME -> ResizeOverlayView.Target.KB_HEIGHT
            ResizeOverlayView.Part.SPACE -> ResizeOverlayView.Target.SPACE_HEIGHT
            ResizeOverlayView.Part.NUM -> ResizeOverlayView.Target.NUM_WIDTH
            ResizeOverlayView.Part.TAB -> ResizeOverlayView.Target.TAB_MOVE
            ResizeOverlayView.Part.NUB -> ResizeOverlayView.Target.NUB_MOVE
            ResizeOverlayView.Part.SPLIT -> ResizeOverlayView.Target.KB_GAP
            ResizeOverlayView.Part.HIT -> {
                overlay.selectedHitLine = 1
                ResizeOverlayView.Target.HIT_LINE
            }
            else -> ResizeOverlayView.Target.NONE
        }
        root.findViewById<TextView>(R.id.resizeHint).text = when (part) {
            null -> "바꿀 곳을 누르세요. 빈 곳을 누르면 다시 빛나요"
            ResizeOverlayView.Part.TAB, ResizeOverlayView.Part.NUB -> "끌어서 옮겨요. 천천히 끌면 조금씩 움직여요"
            ResizeOverlayView.Part.HIT -> "점선이 줄 경계예요. 끌거나 아래에서 맞춰요"
            else -> "점을 끌거나 아래에서 맞춰요"
        }
        val container = root.findViewById<ViewGroup>(R.id.pageControls)
        container.removeAllViews()
        steppers.clear()
        if (large != nowLarge || landscape != nowLandscape) {
            addNote("${profileName(large, landscape)} 값을 고치는 중이에요. 미리보기는 지금 화면 폭으로 보여요")
        }
        when (part) {
            null -> addNote("미리보기에서 배경 틀, 글자 키, 숫자, 스페이스바 줄, 보조탭, 빨콩을 누르면 여기에 그 조절이 나와요")
            ResizeOverlayView.Part.FRAME -> buildFrame()
            ResizeOverlayView.Part.KEYS -> buildKeys()
            ResizeOverlayView.Part.NUM -> buildNum()
            ResizeOverlayView.Part.SPACE -> addLinkedStepper(context.getString(R.string.resize_space_row), ResizeOverlayView.Target.SPACE_HEIGHT,
                { geometry = geometry.spaceRowBy(it) }, { "${geometry.spaceRowPct}%" },
                { geometry.spaceRowPct > KeyboardGeometry.SPACE_ROW_MIN }, { geometry.spaceRowPct < KeyboardGeometry.SPACE_ROW_MAX },
                range = KeyboardGeometry.SPACE_ROW_MIN..KeyboardGeometry.SPACE_ROW_MAX, current = { geometry.spaceRowPct })
            ResizeOverlayView.Part.TAB -> buildTab()
            ResizeOverlayView.Part.NUB -> buildNub()
            ResizeOverlayView.Part.SPLIT -> buildSplit()
            ResizeOverlayView.Part.HIT -> buildHit()
        }
        refresh()
    }

    private fun buildFrame() {
        addLinkedStepper("세로 크기", ResizeOverlayView.Target.KB_HEIGHT,
            { geometry = geometry.tallerBy(it) }, { "${geometry.heightPct}%" },
            { geometry.heightPct > KeyboardGeometry.HEIGHT_MIN }, { geometry.heightPct < KeyboardGeometry.HEIGHT_MAX },
            range = KeyboardGeometry.HEIGHT_MIN..KeyboardGeometry.HEIGHT_MAX, current = { geometry.heightPct })
        // 저장·적용은 되던 가로 길이를 다시 보여 준다 (줄이면 가운데 정렬)
        addStepper(R.string.resize_width, { geometry = geometry.widerBy(it) }, { "${geometry.widthPct}%" },
            { geometry.widthPct > KeyboardGeometry.WIDTH_MIN }, { geometry.widthPct < KeyboardGeometry.WIDTH_MAX },
            range = KeyboardGeometry.WIDTH_MIN..KeyboardGeometry.WIDTH_MAX, current = { geometry.widthPct })
        addSplitSwitch(View.generateViewId(), R.string.resize_pad_link, padLink) { padLink = it }
        addLinkedStepper(context.getString(R.string.resize_pad_top), ResizeOverlayView.Target.PAD_TOP,
            { geometry = geometry.padTopBy(it) }, { "${geometry.padTopDp}dp" },
            { geometry.padTopDp > KeyboardGeometry.PAD_MIN }, { geometry.padTopDp < KeyboardGeometry.PAD_MAX },
            range = KeyboardGeometry.PAD_MIN..KeyboardGeometry.PAD_MAX, current = { geometry.padTopDp })
        addLinkedStepper(context.getString(R.string.resize_pad_bottom), ResizeOverlayView.Target.PAD_BOTTOM,
            { geometry = geometry.padBottomBy(it) }, { "${geometry.padBottomDp}dp" },
            { geometry.padBottomDp > KeyboardGeometry.PAD_MIN }, { geometry.padBottomDp < KeyboardGeometry.PAD_MAX },
            range = KeyboardGeometry.PAD_MIN..KeyboardGeometry.PAD_MAX, current = { geometry.padBottomDp })
        addLinkedStepper(context.getString(R.string.resize_pad_left), ResizeOverlayView.Target.PAD_LEFT,
            { geometry = geometry.padLeftBy(it) }, { "${geometry.padLeftDp}dp" },
            { geometry.padLeftDp > KeyboardGeometry.PAD_MIN }, { geometry.padLeftDp < KeyboardGeometry.PAD_MAX },
            range = KeyboardGeometry.PAD_MIN..KeyboardGeometry.PAD_MAX, current = { geometry.padLeftDp })
        addLinkedStepper(context.getString(R.string.resize_pad_right), ResizeOverlayView.Target.PAD_RIGHT,
            { geometry = geometry.padRightBy(it) }, { "${geometry.padRightDp}dp" },
            { geometry.padRightDp > KeyboardGeometry.PAD_MIN }, { geometry.padRightDp < KeyboardGeometry.PAD_MAX },
            range = KeyboardGeometry.PAD_MIN..KeyboardGeometry.PAD_MAX, current = { geometry.padRightDp })
        // 갈라진 자판은 갈라진 틈이 없으면 누를 곳이 없어서, 켜는 곳을 틀에 둔다
        if (large) {
            addSplitSwitch(R.id.switchSplit, R.string.split_switch, Prefs.splitOnLargeScreen(context)) { Prefs.setSplitOnLargeScreen(context, it) }
        } else if (landscape) {
            addGapStepper()
        }
    }

    private fun buildKeys() {
        addStepper(R.string.resize_key_gap, { geometry = geometry.keyGapBy(it) }, { "${geometry.keyGapDp}dp" },
            { geometry.keyGapDp > KeyboardGeometry.KEY_GAP_MIN }, { geometry.keyGapDp < KeyboardGeometry.KEY_GAP_MAX },
            range = KeyboardGeometry.KEY_GAP_MIN..KeyboardGeometry.KEY_GAP_MAX, current = { geometry.keyGapDp })
        addStepper(R.string.resize_row_gap, { geometry = geometry.rowGapBy(it) }, { "${geometry.rowGapDp}dp" },
            { geometry.rowGapDp > KeyboardGeometry.ROW_GAP_MIN }, { geometry.rowGapDp < KeyboardGeometry.ROW_GAP_MAX },
            range = KeyboardGeometry.ROW_GAP_MIN..KeyboardGeometry.ROW_GAP_MAX, current = { geometry.rowGapDp })
        // 숨긴 부위는 미리보기에서 누를 수 없으니, 켜고 끄는 곳을 여기에도 둔다
        addCompactSwitchRow()
        addNubSwitch()
        addSplitSwitch(View.generateViewId(), R.string.resize_gap_link, gapLink) { gapLink = it }
    }

    private fun buildNum() {
        addCompactSwitchRow()
        addNumSteppers()
    }

    private fun addNumSteppers() {
        addLinkedStepper(context.getString(R.string.resize_num_height), ResizeOverlayView.Target.NUM_WIDTH,
            { geometry = geometry.numHeightBy(it) }, { "${geometry.numHeightPct}%" },
            { geometry.numHeightPct > KeyboardGeometry.NUM_HEIGHT_MIN }, { geometry.numHeightPct < KeyboardGeometry.NUM_HEIGHT_MAX },
            range = KeyboardGeometry.NUM_HEIGHT_MIN..KeyboardGeometry.NUM_HEIGHT_MAX, current = { geometry.numHeightPct })
        addStepper(R.string.resize_num_row_gap, { geometry = geometry.numRowGapBy(it) }, { "${geometry.numRowGapDp}dp" },
            { geometry.numRowGapDp > KeyboardGeometry.NUM_ROW_GAP_MIN }, { geometry.numRowGapDp < KeyboardGeometry.NUM_ROW_GAP_MAX },
            range = KeyboardGeometry.NUM_ROW_GAP_MIN..KeyboardGeometry.NUM_ROW_GAP_MAX, current = { geometry.numRowGapDp })
    }

    private fun buildTab() {
        val numSplit = Prefs.numberKeysLeft(context)
        addCompactSwitchRow()
        if (!Prefs.fnTabEnabled(context)) return
        // 숫자가 위 줄이면 숫자는 보조탭 안에 있다
        if (!numSplit) addNumSteppers()
        addLinkedStepper("보조탭 세로 높이", ResizeOverlayView.Target.TAB_HEIGHT,
            { geometry = geometry.fnTabHeightBy(it) }, { "${geometry.fnTabHeightPct}%" },
            { geometry.fnTabHeightPct > KeyboardGeometry.FN_TAB_HEIGHT_MIN }, { geometry.fnTabHeightPct < KeyboardGeometry.FN_TAB_HEIGHT_MAX },
            range = KeyboardGeometry.FN_TAB_HEIGHT_MIN..KeyboardGeometry.FN_TAB_HEIGHT_MAX, current = { geometry.fnTabHeightPct })
        addLinkedStepper("보조탭 가로 너비", ResizeOverlayView.Target.TAB_WIDTH,
            {
                val maxW = if (!numSplit) 100 else KeyboardGeometry.FN_TAB_WIDTH_MAX
                geometry = geometry.copy(fnTabWidthPct = (geometry.fnTabWidthPct + it).coerceIn(KeyboardGeometry.FN_TAB_WIDTH_MIN, maxW)).clamped()
            },
            { "${geometry.fnTabWidthPct}%" },
            { geometry.fnTabWidthPct > KeyboardGeometry.FN_TAB_WIDTH_MIN },
            { geometry.fnTabWidthPct < (if (!numSplit) 100 else KeyboardGeometry.FN_TAB_WIDTH_MAX) },
            range = KeyboardGeometry.FN_TAB_WIDTH_MIN..(if (!numSplit) 100 else KeyboardGeometry.FN_TAB_WIDTH_MAX), current = { geometry.fnTabWidthPct })
        // 쓰이지만 조절 화면이 없던 보조탭 바탕 폭 (탭 여백)
        addStepper(R.string.resize_tab_pad, { geometry = geometry.copy(fnTabPadDp = geometry.fnTabPadDp + it).clamped() }, { "${geometry.fnTabPadDp}dp" },
            { geometry.fnTabPadDp > KeyboardGeometry.FN_TAB_PAD_MIN }, { geometry.fnTabPadDp < KeyboardGeometry.FN_TAB_PAD_MAX },
            range = KeyboardGeometry.FN_TAB_PAD_MIN..KeyboardGeometry.FN_TAB_PAD_MAX, current = { geometry.fnTabPadDp })
        if (numSplit) {
            addLinkedStepper("보조탭 좌우 위치", ResizeOverlayView.Target.TAB_MOVE,
                { geometry = geometry.copy(fnTabXdp = geometry.fnTabXdp + it).clamped() }, { "${geometry.fnTabXdp}dp" },
                { geometry.fnTabXdp > KeyboardGeometry.FN_TAB_X_MIN }, { geometry.fnTabXdp < KeyboardGeometry.FN_TAB_X_MAX },
                range = KeyboardGeometry.FN_TAB_X_MIN..KeyboardGeometry.FN_TAB_X_MAX, current = { geometry.fnTabXdp })
        }
        addLinkedStepper("보조탭 상하 위치", ResizeOverlayView.Target.TAB_MOVE,
            { geometry = geometry.copy(fnTabYdp = geometry.fnTabYdp + it).clamped() }, { "${geometry.fnTabYdp}dp" },
            { geometry.fnTabYdp > KeyboardGeometry.FN_TAB_Y_MIN }, { geometry.fnTabYdp < KeyboardGeometry.FN_TAB_Y_MAX },
            range = KeyboardGeometry.FN_TAB_Y_MIN..KeyboardGeometry.FN_TAB_Y_MAX, current = { geometry.fnTabYdp })
    }

    private fun addNubSwitch() {
        addSplitSwitch(View.generateViewId(), R.string.nub_switch, Prefs.trackNubEnabled(context)) { Prefs.setTrackNubEnabled(context, it) }
    }

    private fun buildNub() {
        addNubSwitch()
        if (!Prefs.trackNubEnabled(context)) return
        addSplitSwitch(View.generateViewId(), R.string.nub_velocity_switch, Prefs.nubVelocityMode(context)) { Prefs.setNubVelocityMode(context, it) }
        addStepper(R.string.nub_sens,
            { Prefs.setNubSens(context, Prefs.nubSens(context) + it * 10) }, { "${Prefs.nubSens(context)}%" },
            { Prefs.nubSens(context) > Prefs.NUB_SENS_MIN }, { Prefs.nubSens(context) < Prefs.NUB_SENS_MAX })
        val max = Prefs.NUB_OFFSET_MAX
        addLinkedStepper(context.getString(R.string.nub_pos_x), ResizeOverlayView.Target.NUB_MOVE,
            { setNub(nubX() + it, nubY()) }, { "${nubX()}dp" }, { nubX() > -max }, { nubX() < max }, range = -max..max, current = { nubX() })
        addLinkedStepper(context.getString(R.string.nub_pos_y), ResizeOverlayView.Target.NUB_MOVE,
            { setNub(nubX(), nubY() + it) }, { "${nubY()}dp" }, { nubY() > -max }, { nubY() < max }, range = -max..max, current = { nubY() })
        addNote("빨콩 위치는 한/영 따로 저장돼요. 위쪽 한/EN 칩으로 바꿔요")
    }

    private fun setNub(x: Int, y: Int) {
        Prefs.setNubOffset(context, nubEnglish, large, landscape, x, y)
        showNubInPreview()
    }

    /** 미리보기 빨콩: 지금 화면이 아니라 고르고 있는 화면 상태의 값으로 */
    private fun showNubInPreview() {
        keyboard.nubOffsetXDp = nubX()
        keyboard.nubOffsetYDp = nubY()
        keyboard.invalidate()
    }

    private fun addGapStepper() {
        addLinkedStepper(context.getString(R.string.resize_gap), ResizeOverlayView.Target.KB_GAP,
            { geometry = geometry.gapWiderBy(it) },
            { if (!large && geometry.gapPct == 0) context.getString(R.string.resize_gap_off) else "${geometry.gapPct}%" },
            { geometry.gapPct > KeyboardGeometry.GAP_MIN }, { geometry.gapPct < KeyboardGeometry.GAP_MAX },
            range = KeyboardGeometry.GAP_MIN..KeyboardGeometry.GAP_MAX, current = { geometry.gapPct })
    }

    private fun buildSplit() {
        if (large) addSplitSwitch(R.id.switchSplit, R.string.split_switch, Prefs.splitOnLargeScreen(context)) { Prefs.setSplitOnLargeScreen(context, it) }
        addSplitSwitch(R.id.switchSplitDup, R.string.split_dup_switch, Prefs.splitDuplicateKeys(context)) { Prefs.setSplitDuplicateKeys(context, it) }
        if (splitActive) addGapStepper()
        addNote(context.getString(R.string.resize_note_split))
    }

    private fun buildHit() {
        val auto = com.google.android.material.button.MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            id = R.id.hitAutoButton
            setText(R.string.resize_hit_auto)
            setOnClickListener { startHitCalibration() }
        }
        root.findViewById<ViewGroup>(R.id.pageControls).addView(
            auto, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT),
        )
        // 경계 번호 k(0=숫자 줄)를 미리보기의 선 번호로 바꾼다. 이 자판에 없는 줄(예: 숫자 왼쪽 자판의 숫자 줄)은 숨긴다
        val first = keyboard.hitLineFirst
        if (first < 0) {
            auto.visibility = View.GONE
            addNote("이 자판은 줄 인식 경계를 옮기지 않아요")
            return
        }
        val ys = keyboard.hitZoneYs()
        val lastLine = if (ys.size > 1) minOf(4, ys.size - 1) else 4
        fun hitRow(k: Int, label: Int, get: () -> Int, change: (Int) -> Unit) {
            val line = k + 1 - first
            if (line !in 1..lastLine) return
            addLinkedStepper(context.getString(label), ResizeOverlayView.Target.HIT_LINE,
                change, { signedDp(get()) },
                { get() > KeyboardGeometry.HIT_MIN }, { get() < KeyboardGeometry.HIT_MAX }, hitLine = line,
                range = KeyboardGeometry.HIT_MIN..KeyboardGeometry.HIT_MAX, current = get)
        }
        hitRow(0, R.string.resize_hit0, { geometry.hit0Dp }) { geometry = geometry.hit0By(it) }
        hitRow(1, R.string.resize_hit1, { geometry.hit1Dp }) { geometry = geometry.hit1By(it) }
        hitRow(2, R.string.resize_hit2, { geometry.hit2Dp }) { geometry = geometry.hit2By(it) }
        hitRow(3, R.string.resize_hit3, { geometry.hit3Dp }) { geometry = geometry.hit3By(it) }
    }

    /** 미리보기에서 표시한 키를 차례로 눌러 줄마다 인식 경계를 맞춘다 (되돌리기로 취소 가능) */
    private fun startHitCalibration() {
        val hint = root.findViewById<TextView>(R.id.resizeHint)
        val started = overlay.startCalibration(
            onStep = { label, done, total -> hint.text = "표시된 '$label' 키를 평소처럼 눌러요 (${done + 1}/$total) · 그만두려면 '터치 인식' 칩" },
            onDone = { r ->
                geometry = geometry.copy(
                    hit1Dp = r[1] ?: geometry.hit1Dp, hit2Dp = r[2] ?: geometry.hit2Dp, hit3Dp = r[3] ?: geometry.hit3Dp,
                ).clamped()
                showPart(ResizeOverlayView.Part.HIT)
                hint.text = "잰 값으로 맞췄어요. 되돌리기로 돌릴 수 있어요"
            },
            onMiss = { label -> hint.text = "조금 빗나갔어요. 빛나는 '$label' 키를 눌러요" },
        )
        if (!started) hint.text = "이 자판은 자동으로 맞출 줄이 없어요"
    }

    private fun addNote(text: String) {
        root.findViewById<ViewGroup>(R.id.pageControls).addView(TextView(context).apply {
            this.text = text
            textSize = 13f
            setTextColor(androidx.core.content.ContextCompat.getColor(context, R.color.text_secondary))
            setPadding(0, (8 * density).toInt(), 0, 0)
        })
    }

    private fun addStepper(
        labelRes: Int,
        change: (Int) -> Unit,
        text: () -> String,
        canMinus: () -> Boolean,
        canPlus: () -> Boolean,
        range: IntRange? = null,
        current: (() -> Int)? = null,
    ) {
        addLinkedStepper(context.getString(labelRes), ResizeOverlayView.Target.NONE, change, text, canMinus, canPlus, range = range, current = current)
    }

    private fun addLinkedStepper(
        labelText: String,
        target: ResizeOverlayView.Target,
        change: (Int) -> Unit,
        text: () -> String,
        canMinus: () -> Boolean,
        canPlus: () -> Boolean,
        hitLine: Int = -1,
        range: IntRange? = null,
        current: (() -> Int)? = null,
    ) {
        val container = root.findViewById<ViewGroup>(R.id.pageControls)
        // 한 칸 = 숫자 줄 + (있으면) 슬라이더. 슬라이더로 크게, −/+로 1씩
        val row = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        row.addView(layoutInflater.inflate(R.layout.row_stepper, row, false))
        val slider = if (range != null && current != null && range.first < range.last) Slider(context).apply {
            valueFrom = range.first.toFloat()
            valueTo = range.last.toFloat()
            stepSize = 1f
            value = current().coerceIn(range).toFloat()
            addOnChangeListener { _, v, fromUser ->
                if (!fromUser) return@addOnChangeListener
                if (target != ResizeOverlayView.Target.NONE) {
                    this@ResizePane.overlay.selectedTarget = target
                    if (hitLine > 0) this@ResizePane.overlay.selectedHitLine = hitLine
                }
                val d = v.toInt() - current()
                if (d != 0) { change(d); refresh() }
            }
            row.addView(this, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        } else null
        row.findViewById<TextView>(R.id.stepLabel).text = labelText
        val minus = row.findViewById<View>(R.id.stepMinus)
        val plus = row.findViewById<View>(R.id.stepPlus)
        row.setOnClickListener {
            if (target != ResizeOverlayView.Target.NONE) {
                overlay.selectedTarget = target
                if (hitLine > 0) overlay.selectedHitLine = hitLine
                refresh()
            }
        }
        container.addView(row)
        bindButton(minus) {
            if (target != ResizeOverlayView.Target.NONE) {
                overlay.selectedTarget = target
                if (hitLine > 0) overlay.selectedHitLine = hitLine
            }
            change(-1)
        }
        bindButton(plus) {
            if (target != ResizeOverlayView.Target.NONE) {
                overlay.selectedTarget = target
                if (hitLine > 0) overlay.selectedHitLine = hitLine
            }
            change(1)
        }
        steppers += Stepper(row, target, hitLine, row.findViewById(R.id.stepValue), slider, current, minus, plus, text, canMinus, canPlus)
    }

    private fun addCompactSwitchRow() {
        val container = root.findViewById<ViewGroup>(R.id.pageControls)
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).also { it.bottomMargin = (4 * density).toInt() }
        }
        val numberPos = android.widget.RadioGroup(context).apply {
            id = R.id.radioNumberPos
            orientation = android.widget.RadioGroup.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            addView(TextView(context).apply { text = "숫자 위치"; textSize = 14f })
            listOf(R.id.radioNumberLeft to "왼쪽", R.id.radioNumberTop to "위").forEach { (rid, label) ->
                addView(com.google.android.material.radiobutton.MaterialRadioButton(context).apply { id = rid; text = label })
            }
            check(if (Prefs.numberKeysLeft(context)) R.id.radioNumberLeft else R.id.radioNumberTop)
            setOnCheckedChangeListener { _, checked ->
                Prefs.setNumberKeysLeft(context, checked == R.id.radioNumberLeft)
                // 선택 처리 중에 이 뷰를 지우지 않도록 다음 순서에 다시 그린다
                post { showPart(this@ResizePane.overlay.part) }
            }
        }
        val swTab = MaterialSwitch(context).apply {
            id = R.id.switchFnTab
            setText(R.string.fn_tab_switch)
            isChecked = Prefs.fnTabEnabled(context)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            setOnCheckedChangeListener { _, on ->
                Prefs.setFnTabEnabled(context, on)
                post { showPart(this@ResizePane.overlay.part) }
            }
        }
        row.addView(numberPos)
        row.addView(swTab)
        container.addView(row)
    }

    private fun addSplitSwitch(viewId: Int, label: Int, on: Boolean, save: (Boolean) -> Unit) {
        val sw = MaterialSwitch(context).apply {
            id = viewId
            setText(label)
            isChecked = on
            setOnCheckedChangeListener { _, checked ->
                save(checked)
                // 선택 처리 중에 이 뷰를 지우지 않도록 다음 순서에 다시 그린다
                post { refresh(); showPart(this@ResizePane.overlay.part) }
            }
        }
        root.findViewById<ViewGroup>(R.id.pageControls).addView(
            sw, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT),
        )
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun bindButton(button: View, change: () -> Unit) {
        var ticks = 0
        val repeat = object : Runnable {
            override fun run() {
                if (!button.isEnabled) return
                val steps = (1 + ticks / 12).coerceAtMost(5)
                repeat(steps) { change() }
                refresh()
                ticks++
                handler.postDelayed(this, 70L)
            }
        }
        button.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    if (!v.isEnabled) return@setOnTouchListener false
                    v.isPressed = true
                    ticks = 0
                    change(); refresh()
                    handler.postDelayed(repeat, 400L)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.isPressed = false
                    handler.removeCallbacks(repeat)
                }
            }
            true
        }
    }

    /** 묶음이 켜져 있으면 하나만 바뀐 여백·간격을 같은 만큼 함께 바꾼다 */
    private fun linked(old: KeyboardGeometry, g: KeyboardGeometry): KeyboardGeometry {
        var r = g
        if (padLink) {
            val d = listOf(g.padLeftDp - old.padLeftDp, g.padTopDp - old.padTopDp, g.padRightDp - old.padRightDp, g.padBottomDp - old.padBottomDp)
                .filter { it != 0 }
            if (d.size == 1) r = r.copy(
                padLeftDp = old.padLeftDp + d[0], padTopDp = old.padTopDp + d[0],
                padRightDp = old.padRightDp + d[0], padBottomDp = old.padBottomDp + d[0],
            ).clamped()
        }
        if (gapLink) {
            val dk = g.keyGapDp - old.keyGapDp
            val dr = g.rowGapDp - old.rowGapDp
            if (dk != 0 && dr == 0) r = r.copy(rowGapDp = old.rowGapDp + dk).clamped()
            else if (dr != 0 && dk == 0) r = r.copy(keyGapDp = old.keyGapDp + dr).clamped()
        }
        return r
    }

    /** 값이 바뀌었으면 바뀌기 전 상태를 되돌리기에 넣는다 (0.7초 안에 이어진 변경은 하나로) */
    private fun rememberForUndo() {
        val now = Snap(geometry, nubEnglish, nubX(), nubY())
        val prev = lastSnap
        if (prev != null && prev != now && prev.english == now.english) {
            val t = SystemClock.uptimeMillis()
            if (t - lastChangeAt > UNDO_MERGE_MS) {
                undo.addLast(prev)
                if (undo.size > UNDO_MAX) undo.removeFirst()
            }
            lastChangeAt = t
        }
        lastSnap = now
        root.findViewById<View>(R.id.undoChip).isEnabled = undo.isNotEmpty()
    }

    fun refresh() {
        if (geometry != savedGeometry) {
            if (!skipLink) geometry = linked(savedGeometry, geometry)
            Prefs.setGeometry(context, large, geometry, landscape)
            savedGeometry = geometry
        }
        rememberForUndo()
        splitActive = if (large) Prefs.splitOnLargeScreen(context) else landscape
        KeyboardHost.apply(host, containerWidthPx, geometry)
        keyboard.applyAppearancePrefs(context)
        keyboard.symbolOverrides = Prefs.symbolOverrides(context)
        keyboard.keyboardLayout = Layouts.byId(if (nubEnglish) Layouts.EN else Prefs.koreanLayout(context))
        keyboard.heightScale = geometry.heightScale
        keyboard.splitGapFraction = geometry.gapFraction
        keyboard.split = splitActive && (large || geometry.gapPct > 0)
        keyboard.frame = KeyboardFrame(
            geometry.padLeftDp, geometry.padTopDp, geometry.padRightDp, geometry.padBottomDp, geometry.keyGapDp,
            geometry.rowGapDp, geometry.numHeightScale, geometry.numRowGapDp, geometry.hitShifts, geometry.spaceRowScale,
        )
        val tabOn = Prefs.fnTabEnabled(context) && (keyboard.hasSideStrip || keyboard.hasTopNumberRow)
        keyboard.fnTab = tabOn
        keyboard.fnTabHeightScale = geometry.fnTabHeightPct / 100f
        keyboard.fnTabWidthScale = geometry.fnTabWidthPct / 100f
        keyboard.fnTabPadDp = geometry.fnTabPadDp
        fnTab.theme = keyboard.theme
        fnTab.alphaPercent = Prefs.fnTabAlphaPercent(context)
        KeyboardHost.applyFnTab(host, fnTab, keyboard, tabOn, true, geometry.fnTabXdp, geometry.fnTabYdp, containerWidthPx)
        showNubInPreview()
        overlay.requestLayout()
        overlay.bringToFront()
        overlay.invalidate()
        steppers.forEach { st ->
            st.value.text = st.text()
            val cur = st.current
            if (st.slider != null && cur != null) {
                val v = cur().toFloat().coerceIn(st.slider.valueFrom, st.slider.valueTo)
                if (st.slider.value != v) st.slider.value = v
            }
            st.minus.isEnabled = st.canMinus()
            st.plus.isEnabled = st.canPlus()
            val selected = st.target != ResizeOverlayView.Target.NONE &&
                st.target == overlay.selectedTarget &&
                (st.hitLine < 0 || st.hitLine == overlay.selectedHitLine)
            if (selected) {
                st.row.background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 10f * density
                    setColor(0x2200E5FF)
                    setStroke((1.5f * density).toInt(), 0xFF00E5FF.toInt())
                }
            } else {
                st.row.background = null
            }
        }
    }

    private companion object {
        const val UNDO_MERGE_MS = 700L
        const val UNDO_MAX = 50
    }

    fun destroy() {
        handler.removeCallbacksAndMessages(null)
    }
}
