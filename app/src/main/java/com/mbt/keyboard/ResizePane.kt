package com.mbt.keyboard

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.material.chip.Chip
import com.google.android.material.materialswitch.MaterialSwitch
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
    private val large get() = ScreenProfile.isLarge(context)
    private val landscape get() = ScreenProfile.isLandscape(context)
    /** 빨콩 위치를 편집 중인 언어 (미리보기도 이 언어 자판으로 보여 준다) */
    private var nubEnglish = false
    private var geometry: KeyboardGeometry = Prefs.geometry(context, large, landscape).copy(xDp = 0, raiseDp = 0)
    /** 마지막으로 저장돼 있던 값. 화면에서 바꾸지 않았으면 다시 저장하지 않는다 (불러온 설정을 옛 값으로 덮지 않게) */
    private var savedGeometry = Prefs.geometry(context, large, landscape)
    private val host: FrameLayout
    private val keyboard: KeyboardView
    private val fnTab: FnTab
    private val overlay: ResizeOverlayView

    private var splitActive = false

    private class Stepper(
        val row: View,
        val target: ResizeOverlayView.Target,
        val hitLine: Int,
        val value: TextView,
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
                Prefs.setNubOffset(context, nubEnglish, large, landscape, x, y)
                keyboard.reloadNubOffset()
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
            overlay.select(if (overlay.part == ResizeOverlayView.Part.HIT) null else ResizeOverlayView.Part.HIT)
        }

        showPart(null)
        refresh()
        overlay.glow()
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
        when (part) {
            null -> addNote("미리보기에서 배경 틀, 글자 키, 숫자, 스페이스바 줄, 보조탭, 빨콩을 누르면 여기에 그 조절이 나와요")
            ResizeOverlayView.Part.FRAME -> buildFrame()
            ResizeOverlayView.Part.KEYS -> buildKeys()
            ResizeOverlayView.Part.NUM -> buildNum()
            ResizeOverlayView.Part.SPACE -> addLinkedStepper(context.getString(R.string.resize_space_row), ResizeOverlayView.Target.SPACE_HEIGHT,
                { geometry = geometry.spaceRowBy(it) }, { "${geometry.spaceRowPct}%" },
                { geometry.spaceRowPct > KeyboardGeometry.SPACE_ROW_MIN }, { geometry.spaceRowPct < KeyboardGeometry.SPACE_ROW_MAX })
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
            { geometry.heightPct > KeyboardGeometry.HEIGHT_MIN }, { geometry.heightPct < KeyboardGeometry.HEIGHT_MAX })
        // 저장·적용은 되던 가로 길이를 다시 보여 준다 (줄이면 가운데 정렬)
        addStepper(R.string.resize_width, { geometry = geometry.widerBy(it) }, { "${geometry.widthPct}%" },
            { geometry.widthPct > KeyboardGeometry.WIDTH_MIN }, { geometry.widthPct < KeyboardGeometry.WIDTH_MAX })
        addLinkedStepper(context.getString(R.string.resize_pad_top), ResizeOverlayView.Target.PAD_TOP,
            { geometry = geometry.padTopBy(it) }, { "${geometry.padTopDp}dp" },
            { geometry.padTopDp > KeyboardGeometry.PAD_MIN }, { geometry.padTopDp < KeyboardGeometry.PAD_MAX })
        addLinkedStepper(context.getString(R.string.resize_pad_bottom), ResizeOverlayView.Target.PAD_BOTTOM,
            { geometry = geometry.padBottomBy(it) }, { "${geometry.padBottomDp}dp" },
            { geometry.padBottomDp > KeyboardGeometry.PAD_MIN }, { geometry.padBottomDp < KeyboardGeometry.PAD_MAX })
        addLinkedStepper(context.getString(R.string.resize_pad_left), ResizeOverlayView.Target.PAD_LEFT,
            { geometry = geometry.padLeftBy(it) }, { "${geometry.padLeftDp}dp" },
            { geometry.padLeftDp > KeyboardGeometry.PAD_MIN }, { geometry.padLeftDp < KeyboardGeometry.PAD_MAX })
        addLinkedStepper(context.getString(R.string.resize_pad_right), ResizeOverlayView.Target.PAD_RIGHT,
            { geometry = geometry.padRightBy(it) }, { "${geometry.padRightDp}dp" },
            { geometry.padRightDp > KeyboardGeometry.PAD_MIN }, { geometry.padRightDp < KeyboardGeometry.PAD_MAX })
        // 갈라진 자판은 갈라진 틈이 없으면 누를 곳이 없어서, 켜는 곳을 틀에 둔다
        if (large) {
            addSplitSwitch(R.id.switchSplit, R.string.split_switch, Prefs.splitOnLargeScreen(context)) { Prefs.setSplitOnLargeScreen(context, it) }
        } else if (landscape) {
            addGapStepper()
        }
    }

    private fun buildKeys() {
        addStepper(R.string.resize_key_gap, { geometry = geometry.keyGapBy(it) }, { "${geometry.keyGapDp}dp" },
            { geometry.keyGapDp > KeyboardGeometry.KEY_GAP_MIN }, { geometry.keyGapDp < KeyboardGeometry.KEY_GAP_MAX })
        addStepper(R.string.resize_row_gap, { geometry = geometry.rowGapBy(it) }, { "${geometry.rowGapDp}dp" },
            { geometry.rowGapDp > KeyboardGeometry.ROW_GAP_MIN }, { geometry.rowGapDp < KeyboardGeometry.ROW_GAP_MAX })
        // 숨긴 부위는 미리보기에서 누를 수 없으니, 켜고 끄는 곳을 여기에도 둔다
        addCompactSwitchRow()
        addNubSwitch()
    }

    private fun buildNum() {
        addCompactSwitchRow()
        addNumSteppers()
    }

    private fun addNumSteppers() {
        addLinkedStepper(context.getString(R.string.resize_num_height), ResizeOverlayView.Target.NUM_WIDTH,
            { geometry = geometry.numHeightBy(it) }, { "${geometry.numHeightPct}%" },
            { geometry.numHeightPct > KeyboardGeometry.NUM_HEIGHT_MIN }, { geometry.numHeightPct < KeyboardGeometry.NUM_HEIGHT_MAX })
        addStepper(R.string.resize_num_row_gap, { geometry = geometry.numRowGapBy(it) }, { "${geometry.numRowGapDp}dp" },
            { geometry.numRowGapDp > KeyboardGeometry.NUM_ROW_GAP_MIN }, { geometry.numRowGapDp < KeyboardGeometry.NUM_ROW_GAP_MAX })
    }

    private fun buildTab() {
        val numSplit = Prefs.numberKeysLeft(context)
        addCompactSwitchRow()
        if (!Prefs.fnTabEnabled(context)) return
        // 숫자가 위 줄이면 숫자는 보조탭 안에 있다
        if (!numSplit) addNumSteppers()
        addLinkedStepper("보조탭 세로 높이", ResizeOverlayView.Target.TAB_HEIGHT,
            { geometry = geometry.fnTabHeightBy(it) }, { "${geometry.fnTabHeightPct}%" },
            { geometry.fnTabHeightPct > KeyboardGeometry.FN_TAB_HEIGHT_MIN }, { geometry.fnTabHeightPct < KeyboardGeometry.FN_TAB_HEIGHT_MAX })
        addLinkedStepper("보조탭 가로 너비", ResizeOverlayView.Target.TAB_WIDTH,
            {
                val maxW = if (!numSplit) 100 else KeyboardGeometry.FN_TAB_WIDTH_MAX
                geometry = geometry.copy(fnTabWidthPct = (geometry.fnTabWidthPct + it).coerceIn(KeyboardGeometry.FN_TAB_WIDTH_MIN, maxW)).clamped()
            },
            { "${geometry.fnTabWidthPct}%" },
            { geometry.fnTabWidthPct > KeyboardGeometry.FN_TAB_WIDTH_MIN },
            { geometry.fnTabWidthPct < (if (!numSplit) 100 else KeyboardGeometry.FN_TAB_WIDTH_MAX) })
        // 쓰이지만 조절 화면이 없던 보조탭 바탕 폭 (탭 여백)
        addStepper(R.string.resize_tab_pad, { geometry = geometry.copy(fnTabPadDp = geometry.fnTabPadDp + it).clamped() }, { "${geometry.fnTabPadDp}dp" },
            { geometry.fnTabPadDp > KeyboardGeometry.FN_TAB_PAD_MIN }, { geometry.fnTabPadDp < KeyboardGeometry.FN_TAB_PAD_MAX })
        if (numSplit) {
            addLinkedStepper("보조탭 좌우 위치", ResizeOverlayView.Target.TAB_MOVE,
                { geometry = geometry.copy(fnTabXdp = geometry.fnTabXdp + it).clamped() }, { "${geometry.fnTabXdp}dp" },
                { geometry.fnTabXdp > KeyboardGeometry.FN_TAB_X_MIN }, { geometry.fnTabXdp < KeyboardGeometry.FN_TAB_X_MAX })
        }
        addLinkedStepper("보조탭 상하 위치", ResizeOverlayView.Target.TAB_MOVE,
            { geometry = geometry.copy(fnTabYdp = geometry.fnTabYdp + it).clamped() }, { "${geometry.fnTabYdp}dp" },
            { geometry.fnTabYdp > KeyboardGeometry.FN_TAB_Y_MIN }, { geometry.fnTabYdp < KeyboardGeometry.FN_TAB_Y_MAX })
    }

    private fun addNubSwitch() {
        addSplitSwitch(View.generateViewId(), R.string.nub_switch, Prefs.trackNubEnabled(context)) { Prefs.setTrackNubEnabled(context, it) }
    }

    private fun buildNub() {
        addNubSwitch()
        if (!Prefs.trackNubEnabled(context)) return
        val max = Prefs.NUB_OFFSET_MAX
        addLinkedStepper(context.getString(R.string.nub_pos_x), ResizeOverlayView.Target.NUB_MOVE,
            { setNub(nubX() + it, nubY()) }, { "${nubX()}dp" }, { nubX() > -max }, { nubX() < max })
        addLinkedStepper(context.getString(R.string.nub_pos_y), ResizeOverlayView.Target.NUB_MOVE,
            { setNub(nubX(), nubY() + it) }, { "${nubY()}dp" }, { nubY() > -max }, { nubY() < max })
        addNote("빨콩 위치는 한/영 따로 저장돼요. 위쪽 한/EN 칩으로 바꿔요")
    }

    private fun setNub(x: Int, y: Int) {
        Prefs.setNubOffset(context, nubEnglish, large, landscape, x, y)
        keyboard.reloadNubOffset()
    }

    private fun addGapStepper() {
        addLinkedStepper(context.getString(R.string.resize_gap), ResizeOverlayView.Target.KB_GAP,
            { geometry = geometry.gapWiderBy(it) },
            { if (!large && geometry.gapPct == 0) context.getString(R.string.resize_gap_off) else "${geometry.gapPct}%" },
            { geometry.gapPct > KeyboardGeometry.GAP_MIN }, { geometry.gapPct < KeyboardGeometry.GAP_MAX })
    }

    private fun buildSplit() {
        if (large) addSplitSwitch(R.id.switchSplit, R.string.split_switch, Prefs.splitOnLargeScreen(context)) { Prefs.setSplitOnLargeScreen(context, it) }
        addSplitSwitch(R.id.switchSplitDup, R.string.split_dup_switch, Prefs.splitDuplicateKeys(context)) { Prefs.setSplitDuplicateKeys(context, it) }
        if (splitActive) addGapStepper()
        addNote(context.getString(R.string.resize_note_split))
    }

    private fun buildHit() {
        addLinkedStepper(context.getString(R.string.resize_hit0), ResizeOverlayView.Target.HIT_LINE,
            { geometry = geometry.hit0By(it) }, { signedDp(geometry.hit0Dp) },
            { geometry.hit0Dp > KeyboardGeometry.HIT_MIN }, { geometry.hit0Dp < KeyboardGeometry.HIT_MAX }, hitLine = 1)
        addLinkedStepper(context.getString(R.string.resize_hit1), ResizeOverlayView.Target.HIT_LINE,
            { geometry = geometry.hit1By(it) }, { signedDp(geometry.hit1Dp) },
            { geometry.hit1Dp > KeyboardGeometry.HIT_MIN }, { geometry.hit1Dp < KeyboardGeometry.HIT_MAX }, hitLine = 1)
        addLinkedStepper(context.getString(R.string.resize_hit2), ResizeOverlayView.Target.HIT_LINE,
            { geometry = geometry.hit2By(it) }, { signedDp(geometry.hit2Dp) },
            { geometry.hit2Dp > KeyboardGeometry.HIT_MIN }, { geometry.hit2Dp < KeyboardGeometry.HIT_MAX }, hitLine = 2)
        addLinkedStepper(context.getString(R.string.resize_hit3), ResizeOverlayView.Target.HIT_LINE,
            { geometry = geometry.hit3By(it) }, { signedDp(geometry.hit3Dp) },
            { geometry.hit3Dp > KeyboardGeometry.HIT_MIN }, { geometry.hit3Dp < KeyboardGeometry.HIT_MAX }, hitLine = 3)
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
    ) {
        addLinkedStepper(context.getString(labelRes), ResizeOverlayView.Target.NONE, change, text, canMinus, canPlus)
    }

    private fun addLinkedStepper(
        labelText: String,
        target: ResizeOverlayView.Target,
        change: (Int) -> Unit,
        text: () -> String,
        canMinus: () -> Boolean,
        canPlus: () -> Boolean,
        hitLine: Int = -1,
    ) {
        val container = root.findViewById<ViewGroup>(R.id.pageControls)
        val row = layoutInflater.inflate(R.layout.row_stepper, container, false)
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
        steppers += Stepper(row, target, hitLine, row.findViewById(R.id.stepValue), minus, plus, text, canMinus, canPlus)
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

    fun refresh() {
        if (geometry != savedGeometry) {
            Prefs.setGeometry(context, large, geometry, landscape)
            savedGeometry = geometry
        }
        splitActive = if (large) Prefs.splitOnLargeScreen(context) else landscape
        KeyboardHost.apply(host, containerWidthPx, geometry, density)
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
        overlay.requestLayout()
        overlay.bringToFront()
        overlay.invalidate()
        steppers.forEach { st ->
            st.value.text = st.text()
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

    fun destroy() {
        handler.removeCallbacksAndMessages(null)
    }
}
