package com.mbt.keyboard

import android.content.ClipData
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.DragEvent
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.mbt.keyboard.ime.KeyboardFrame
import com.mbt.keyboard.ime.KeyboardTheme
import com.mbt.keyboard.ime.KeyboardView
import com.mbt.keyboard.layout.Layouts
import com.mbt.keyboard.settings.Prefs
import com.mbt.keyboard.settings.ScreenProfile
import kotlin.math.hypot

/**
 * 특수문자 자유 배치 화면 (단일 편집 창 드래그앤드롭).
 * - 위쪽 키보드: 키 선택 전용 (문자키·숫자키·,·. 터치 시 해당 키의 [메인/보조] 편집 창이 열림, 다른 키/빈 공간 터치 시 전환·접힘)
 * - 편집 창([메인] / [보조] 칸): 아래 리스트에서 끌어다 넣기, 편집 창의 기호를 아래 리스트로 끌어 빼기 (이 창에서만 상호작용)
 * - 아래쪽 리스트: 자주 쓰는 순 특수문자 (터치 시 서브 기호 미리보기, 끌어다 편집 창에 배치)
 */
class SymbolLayoutActivity : AppCompatActivity() {

    private sealed class DragPayload {
        data class FromList(val group: List<String>) : DragPayload()
        data class FromSlot(val keyLabel: String, val index: Int, val symbol: String) : DragPayload()
    }

    private lateinit var keyboardView: KeyboardView
    private lateinit var editorPanel: LinearLayout
    private lateinit var symbolGrid: GridLayout
    private lateinit var listScroll: ScrollView
    private lateinit var emptyHint: TextView

    private var overrides: MutableMap<String, List<String>> = LinkedHashMap()
    private var showEnglish = false
    private var selectedKey: String? = null
    private var selectedKeyY: Float = 0f
    private var subPopup: PopupWindow? = null

    private val density get() = resources.displayMetrics.density
    private fun dp(v: Int) = (v * density + 0.5f).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        com.google.android.material.color.DynamicColors.applyToActivityIfAvailable(this)
        overrides = Prefs.symbolOverrides(this).toMutableMap()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(getColor(R.color.surface_page))
            setOnClickListener { collapseEditor() }
        }
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        // 상단 바: 메인 설정 화면(activity_settings.xml)과 동일한 One UI / M3 Expressive 헤더
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(60)
            setPadding(dp(16), dp(14), dp(16), dp(10))
            setOnClickListener { collapseEditor() }
        }
        val surfaceRaised = getColor(R.color.surface_raised)
        val textPrimary = getColor(R.color.text_primary)
        val primaryContainer = com.google.android.material.color.MaterialColors.getColor(
            this, com.google.android.material.R.attr.colorPrimaryContainer, getColor(R.color.brand_container),
        )
        val onPrimaryContainer = com.google.android.material.color.MaterialColors.getColor(
            this, com.google.android.material.R.attr.colorOnPrimaryContainer, getColor(R.color.brand_on_container),
        )
        val colorPrimary = com.google.android.material.color.MaterialColors.getColor(
            this, androidx.appcompat.R.attr.colorPrimary, getColor(R.color.brand),
        )
        val mediumTypeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)

        val btnBack = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonTonalStyle).apply {
            text = "←"
            textSize = 18f
            typeface = mediumTypeface
            setTextColor(textPrimary)
            backgroundTintList = android.content.res.ColorStateList.valueOf(surfaceRaised)
            cornerRadius = dp(20)
            insetTop = 0
            insetBottom = 0
            minWidth = dp(40)
            minimumWidth = dp(40)
            minHeight = dp(40)
            minimumHeight = dp(40)
            setPadding(0, 0, 0, 0)
            setOnClickListener { finish() }
        }
        val title = TextView(this).apply {
            text = "특수문자 배치"
            textSize = 22f
            typeface = mediumTypeface
            setTextColor(textPrimary)
            setPadding(dp(12), 0, dp(8), 0)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val btnReset = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonTonalStyle).apply {
            text = "초기화"
            textSize = 13f
            typeface = mediumTypeface
            setTextColor(onPrimaryContainer)
            backgroundTintList = android.content.res.ColorStateList.valueOf(primaryContainer)
            cornerRadius = dp(20)
            insetTop = 0
            insetBottom = 0
            minWidth = 0
            minimumWidth = 0
            minHeight = dp(40)
            minimumHeight = dp(40)
            setPadding(dp(16), dp(6), dp(16), dp(6))
            setOnClickListener {
                overrides.clear()
                selectedKey = null
                Prefs.setSymbolOverrides(this@SymbolLayoutActivity, overrides)
                refreshAll()
                Toast.makeText(this@SymbolLayoutActivity, "특수문자 배치를 기본값으로 되돌렸습니다.", Toast.LENGTH_SHORT).show()
            }
        }
        topBar.addView(btnBack)
        topBar.addView(title)
        topBar.addView(btnReset)
        root.addView(topBar)

        // 안내 + 한글/영문 전환 칩 (메인 화면의 Widget.Mbt.Chip과 동일한 chip_page.xml 사용)
        val subRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), 0, dp(16), dp(6))
            setOnClickListener { collapseEditor() }
        }
        val guide = TextView(this).apply {
            text = "키를 터치해 메인·보조 편집 창을 여세요"
            textSize = 13f
            setTextColor(getColor(R.color.text_secondary))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val langChips = ChipGroup(this).apply {
            isSingleSelection = true
            isSelectionRequired = true
            chipSpacingHorizontal = dp(8)
        }
        val chipKo = (layoutInflater.inflate(R.layout.chip_page, langChips, false) as Chip).apply {
            id = View.generateViewId()
            text = "한글"
        }
        val chipEn = (layoutInflater.inflate(R.layout.chip_page, langChips, false) as Chip).apply {
            id = View.generateViewId()
            text = "영문"
        }
        langChips.addView(chipKo)
        langChips.addView(chipEn)
        showEnglish = false
        langChips.check(chipKo.id)
        langChips.setOnCheckedStateChangeListener { _, ids ->
            val checkedId = ids.firstOrNull() ?: return@setOnCheckedStateChangeListener
            showEnglish = (checkedId == chipEn.id)
            selectedKey = null
            refreshAll()
        }
        subRow.addView(guide)
        subRow.addView(langChips)
        root.addView(subRow)

        // 위쪽: 키 선택 전용 키보드 미리보기 + 그 위에 겹쳐 뜨는 [메인 / 보조] 편집 팝업
        val keyboardFrame = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                setMargins(dp(8), dp(2), dp(8), dp(6))
            }
        }
        keyboardView = KeyboardView(this).apply {
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        applyKeyboardStyleAndGeometry()
        setupKeyboardTapOnly()
        keyboardFrame.addView(keyboardView)

        editorPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            visibility = View.GONE
            elevation = 12f * density
            background = GradientDrawable().apply {
                cornerRadius = 24f * density
                setColor(getColor(R.color.surface_card))
                setStroke(dp(1), getColor(R.color.hairline))
            }
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP).apply {
                setMargins(dp(8), dp(8), dp(8), dp(8))
            }
            // 편집 창 내부 빈 곳 탭해도 접히지 않게 소비
            setOnClickListener { }
        }
        keyboardFrame.addView(editorPanel)
        root.addView(keyboardFrame)

        // 리스트 헤더 (메인 화면의 Widget.Mbt.SectionLabel 스타일과 통일)
        val listHeader = TextView(this).apply {
            text = "특수문자 리스트 · 터치: 서브 보기 · 끌어 넣기/빼기"
            textSize = 13f
            typeface = mediumTypeface
            setTextColor(colorPrimary)
            setPadding(dp(20), dp(10), dp(20), dp(6))
            setOnClickListener { collapseEditor() }
        }
        root.addView(listHeader)

        emptyHint = TextView(this).apply {
            text = "모든 기본 특수문자가 배치되어 있습니다. 편집 창의 기호를 여기로 끌어다 놓으면 빠집니다."
            textSize = 13f
            setTextColor(getColor(R.color.text_muted))
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(24), dp(16), dp(24))
            visibility = View.GONE
            setOnClickListener { collapseEditor() }
        }

        symbolGrid = GridLayout(this).apply {
            columnCount = 5
            setPadding(dp(12), dp(4), dp(12), dp(24))
        }
        val listWrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(emptyHint)
            addView(symbolGrid)
            setOnClickListener { collapseEditor() }
        }
        listScroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            addView(listWrap)
        }
        setupListDropTarget()
        root.addView(listScroll)

        setContentView(root)
        refreshAll()
    }

    private fun collapseEditor() {
        subPopup?.dismiss()
        if (selectedKey != null) {
            selectedKey = null
            refreshEditorPanel()
        }
    }

    private fun applyKeyboardStyleAndGeometry() {
        val cfg = resources.configuration
        val large = ScreenProfile.isLarge(this)
        val landscape = cfg.orientation == Configuration.ORIENTATION_LANDSCAPE
        val g = Prefs.geometry(this, large, landscape)
        keyboardView.theme = KeyboardTheme.current(this)
        keyboardView.numberLeft = Prefs.numberKeysLeft(this)
        keyboardView.fnTab = Prefs.fnTabEnabled(this)
        keyboardView.fontScale = Prefs.fontScalePercent(this) / 100f
        keyboardView.keyOpacity = Prefs.keyOpacityPercent(this) / 100f
        keyboardView.bgOpacity = Prefs.bgOpacityPercent(this) / 100f
        keyboardView.glassType = Prefs.glassType(this)
        keyboardView.keyGlassStrength = Prefs.keyGlassStrengthPercent(this) / 100f
        keyboardView.bgGlassStrength = Prefs.bgGlassStrengthPercent(this) / 100f
        keyboardView.keyRadiusDp = Prefs.keyRadiusDp(this).toFloat()
        keyboardView.bgRadiusDp = Prefs.bgRadiusDp(this).toFloat()
        keyboardView.leftNumberDarkStrength = Prefs.leftNumberDarkPercent(this) / 100f
        keyboardView.heightScale = g.heightScale * ScreenProfile.heightFactor(cfg.screenHeightDp)
        keyboardView.splitGapFraction = g.gapFraction
        keyboardView.split = ScreenProfile.splitApplies(large, landscape, Prefs.splitOnLargeScreen(this), g.gapPct)
        keyboardView.splitDuplicate = Prefs.splitDuplicateKeys(this)
        keyboardView.frame = KeyboardFrame(
            g.padLeftDp, g.padTopDp, g.padRightDp, g.padBottomDp,
            g.keyGapDp, g.rowGapDp, g.numHeightScale, g.numRowGapDp, g.hitShifts, g.spaceRowScale,
        )
    }

    /** 키보드는 오직 키 선택(탭)만 처리: 다른 키 탭 시 전환, 빈 공간/비배치 키 탭 시 편집 창 접기 */
    private fun setupKeyboardTapOnly() {
        val slop = ViewConfiguration.get(this).scaledTouchSlop
        var downX = 0f; var downY = 0f
        keyboardView.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = ev.x; downY = ev.y
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (hypot(ev.x - downX, ev.y - downY) <= slop) {
                        val key = keyboardView.charKeyLabelAt(ev.x, ev.y)
                        selectedKeyY = ev.y
                        selectedKey = if (key != null && key != selectedKey) key else null
                        refreshEditorPanel()
                    }
                    true
                }
                else -> true
            }
        }
    }

    /** 리스트 영역은 오직 편집 창(FromSlot)에서 끌어온 기호를 빼는 드롭 대상만 허용 */
    private fun setupListDropTarget() {
        listScroll.setOnDragListener { _, event ->
            when (event.action) {
                DragEvent.ACTION_DRAG_STARTED -> event.localState is DragPayload.FromSlot
                DragEvent.ACTION_DROP -> {
                    val payload = event.localState as? DragPayload.FromSlot ?: return@setOnDragListener false
                    val cur = keyboardView.assignedSymbols()[payload.keyLabel].orEmpty().toMutableList()
                    if (payload.index in cur.indices) {
                        cur.removeAt(payload.index)
                        overrides[payload.keyLabel] = cur
                        saveAndRefresh()
                    }
                    true
                }
                else -> true
            }
        }
    }

    private fun refreshEditorPanel() {
        val key = selectedKey
        keyboardView.highlightKeyLabel = key
        if (key == null) {
            editorPanel.visibility = View.GONE
            return
        }
        val group = keyboardView.assignedSymbols()[key].orEmpty()
        // 터치한 키가 키보드 위쪽 절반이면 팝업을 아래쪽에, 아래쪽 절반이면 위쪽에 띄워 선택한 키가 가려지지 않게 함
        val lp = editorPanel.layoutParams as FrameLayout.LayoutParams
        val wantBottom = keyboardView.height > 0 && selectedKeyY < keyboardView.height * 0.5f
        lp.gravity = if (wantBottom) Gravity.BOTTOM else Gravity.TOP
        editorPanel.layoutParams = lp
        editorPanel.visibility = View.VISIBLE
        editorPanel.bringToFront()
        editorPanel.removeAllViews()

        val textCol = getColor(R.color.text_primary)
        val subCol = getColor(R.color.text_secondary)
        val accentCol = getColor(R.color.brand)
        val slotBg = getColor(R.color.surface_raised)
        val strokeCol = getColor(R.color.hairline)

        // 헤더 줄: 선택된 키 배지 + 안내
        val hdr = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(8))
        }
        hdr.addView(TextView(this).apply {
            text = "'$key' 키 특수문자"
            textSize = 14f
            setTextColor(accentCol)
        })
        hdr.addView(TextView(this).apply {
            text = "  (아래에서 끌어 넣기 · 아래로 끌어 빼기)"
            textSize = 11.5f
            setTextColor(subCol)
        })
        editorPanel.addView(hdr)

        // [메인] + [보조] 드롭 영역 나란히 배치
        val slotsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        // 1) 메인 드롭 칸
        val mainZone = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = makeSlotBg(slotBg, accentCol)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = dp(8)
            }
        }
        mainZone.addView(TextView(this).apply {
            text = "메인"
            textSize = 11f
            setTextColor(accentCol)
            setPadding(0, 0, dp(6), 0)
        })
        if (group.isNotEmpty()) {
            mainZone.addView(makeDraggableSlotChip(key, 0, group[0], accentCol, textCol))
        } else {
            mainZone.addView(TextView(this).apply {
                text = "비어있음"
                textSize = 12f
                setTextColor(subCol)
            })
        }
        mainZone.setOnDragListener { v, event ->
            when (event.action) {
                DragEvent.ACTION_DRAG_STARTED -> event.localState is DragPayload.FromList || event.localState is DragPayload.FromSlot
                DragEvent.ACTION_DRAG_ENTERED -> { v.background = makeSlotBg(slotBg, accentCol, 2); true }
                DragEvent.ACTION_DRAG_EXITED, DragEvent.ACTION_DRAG_ENDED -> { v.background = makeSlotBg(slotBg, accentCol, 0); true }
                DragEvent.ACTION_DROP -> {
                    val cur = keyboardView.assignedSymbols()[key].orEmpty()
                    when (val p = event.localState as? DragPayload) {
                        is DragPayload.FromList -> {
                            // 기존 메인을 대체 (기존 메인은 리스트로 복귀), 기존 보조가 있으면 유지
                            val subs = cur.drop(1).filter { it != p.group[0] }
                            overrides[key] = (p.group + subs).distinct()
                            saveAndRefresh()
                            true
                        }
                        is DragPayload.FromSlot -> {
                            if (p.keyLabel == key && p.index > 0) {
                                val list = cur.toMutableList()
                                val sym = list.removeAt(p.index)
                                list.add(0, sym)
                                overrides[key] = list
                                saveAndRefresh()
                            }
                            true
                        }
                        null -> false
                    }
                }
                else -> true
            }
        }
        slotsRow.addView(mainZone)

        // 2) 보조 드롭 칸 (가로 스크롤)
        val subZone = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = makeSlotBg(slotBg, strokeCol)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        subZone.addView(TextView(this).apply {
            text = "보조"
            textSize = 11f
            setTextColor(subCol)
            setPadding(0, 0, dp(6), 0)
        })
        val subScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val subRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val subs = group.drop(1)
        if (subs.isEmpty()) {
            subRow.addView(TextView(this).apply {
                text = "+ 끌어다 추가"
                textSize = 12f
                setTextColor(subCol)
            })
        } else {
            subs.forEachIndexed { idx, sym ->
                subRow.addView(makeDraggableSlotChip(key, idx + 1, sym, strokeCol, textCol))
            }
        }
        subScroll.addView(subRow)
        subZone.addView(subScroll)
        subZone.setOnDragListener { v, event ->
            when (event.action) {
                DragEvent.ACTION_DRAG_STARTED -> event.localState is DragPayload.FromList || event.localState is DragPayload.FromSlot
                DragEvent.ACTION_DRAG_ENTERED -> { v.background = makeSlotBg(slotBg, accentCol, 2); true }
                DragEvent.ACTION_DRAG_EXITED, DragEvent.ACTION_DRAG_ENDED -> { v.background = makeSlotBg(slotBg, strokeCol, 0); true }
                DragEvent.ACTION_DROP -> {
                    val cur = keyboardView.assignedSymbols()[key].orEmpty()
                    when (val p = event.localState as? DragPayload) {
                        is DragPayload.FromList -> {
                            overrides[key] = (cur + p.group[0]).distinct()
                            saveAndRefresh()
                            true
                        }
                        is DragPayload.FromSlot -> {
                            if (p.keyLabel == key && p.index == 0 && cur.size > 1) {
                                val list = cur.toMutableList()
                                val mainSym = list.removeAt(0)
                                list.add(mainSym)
                                overrides[key] = list
                                saveAndRefresh()
                            }
                            true
                        }
                        null -> false
                    }
                }
                else -> true
            }
        }
        slotsRow.addView(subZone)
        editorPanel.addView(slotsRow)
    }

    private fun makeSlotBg(fillColor: Int, strokeColor: Int, strokeDp: Int = 0) = GradientDrawable().apply {
        cornerRadius = 16f * density
        setColor(fillColor)
        if (strokeDp > 0) setStroke(dp(strokeDp), strokeColor)
    }

    private fun makeDraggableSlotChip(keyLabel: String, index: Int, symbol: String, borderCol: Int, textCol: Int): View {
        val slop = ViewConfiguration.get(this).scaledTouchSlop
        val tv = TextView(this).apply {
            text = symbol
            textSize = 16f
            setTextColor(textCol)
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(6), dp(12), dp(6))
            background = GradientDrawable().apply {
                cornerRadius = 12f * density
                setColor(getColor(R.color.surface_card))
            }
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = dp(6)
            }
        }
        var sx = 0f; var sy = 0f; var started = false
        tv.setOnTouchListener { v, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> { sx = ev.x; sy = ev.y; started = false; true }
                MotionEvent.ACTION_MOVE -> {
                    if (!started && hypot(ev.x - sx, ev.y - sy) > slop / 2f) {
                        started = true
                        v.startDragAndDrop(
                            ClipData.newPlainText("symbol", symbol),
                            makeSymbolDragShadow(symbol),
                            DragPayload.FromSlot(keyLabel, index, symbol),
                            0,
                        )
                    }
                    true
                }
                else -> false
            }
        }
        return tv
    }

    private fun saveAndRefresh() {
        Prefs.setSymbolOverrides(this, overrides)
        refreshAll()
    }

    private fun refreshAll() {
        val koId = Prefs.koreanLayout(this).let { if (it == Layouts.EN) Layouts.KOS else it }
        val layoutId = if (showEnglish) Layouts.EN else koId
        keyboardView.keyboardLayout = Layouts.byId(layoutId)
        keyboardView.symbolOverrides = overrides.toMap()
        refreshEditorPanel()

        val assigned = keyboardView.assignedSymbols()
        val assignedPrimaries = assigned.values.mapNotNull { it.firstOrNull() }.toSet()

        val pool = LinkedHashMap<String, List<String>>()
        POPULAR_SYMBOL_GROUPS.forEach { g -> pool[g[0]] = g }
        Layouts.SYMBOL_GROUPS.forEach { g -> if (g[0] !in pool) pool[g[0]] = g }

        val available = pool.values.filter { it[0] !in assignedPrimaries }

        symbolGrid.removeAllViews()
        emptyHint.visibility = if (available.isEmpty()) View.VISIBLE else View.GONE

        val cardBg = getColor(R.color.surface_card)
        val textCol = getColor(R.color.text_primary)
        val subCol = getColor(R.color.text_muted)
        val strokeCol = getColor(R.color.hairline)
        val cardH = dp(58)

        for (group in available) {
            val box = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(4), dp(4), dp(4), dp(4))
                background = GradientDrawable().apply {
                    cornerRadius = 16f * density
                    setColor(cardBg)
                }
                layoutParams = GridLayout.LayoutParams().apply {
                    width = 0
                    height = cardH
                    columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
                    setMargins(dp(4), dp(4), dp(4), dp(4))
                }
            }
            box.addView(TextView(this).apply {
                text = group[0]
                textSize = 17f
                setTextColor(textCol)
                gravity = Gravity.CENTER
                maxLines = 1
            })
            if (group.size > 1) {
                box.addView(TextView(this).apply {
                    text = group.drop(1).take(3).joinToString(" ")
                    textSize = 10f
                    setTextColor(subCol)
                    gravity = Gravity.CENTER
                    maxLines = 1
                })
            }
            val slop = ViewConfiguration.get(this).scaledTouchSlop
            var sx = 0f; var sy = 0f; var started = false
            box.setOnTouchListener { v, ev ->
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> { sx = ev.x; sy = ev.y; started = false; true }
                    MotionEvent.ACTION_MOVE -> {
                        if (!started && hypot(ev.x - sx, ev.y - sy) > slop / 2f) {
                            if (selectedKey == null) {
                                started = true
                                Toast.makeText(this, "먼저 위 키보드에서 키를 터치해 편집 창을 여세요.", Toast.LENGTH_SHORT).show()
                                return@setOnTouchListener true
                            }
                            started = true
                            subPopup?.dismiss()
                            v.startDragAndDrop(
                                ClipData.newPlainText("symbol", group[0]),
                                makeSymbolDragShadow(group[0]),
                                DragPayload.FromList(group),
                                0,
                            )
                        }
                        true
                    }
                    MotionEvent.ACTION_UP -> {
                        if (!started && hypot(ev.x - sx, ev.y - sy) <= slop) {
                            showListSubPopup(v, group)
                        }
                        true
                    }
                    else -> false
                }
            }
            symbolGrid.addView(box)
        }
    }

    /** 드래그 중 손가락 위쪽(가려지지 않는 위치)을 선명하게 따라다니는 특수문자 칩 섀도우 */
    private fun makeSymbolDragShadow(symbol: String): View.DragShadowBuilder {
        val w = dp(58)
        val chipH = dp(48)
        val lift = dp(44)
        val h = chipH + lift
        val accentCol = getColor(R.color.brand)
        return object : View.DragShadowBuilder() {
            override fun onProvideShadowMetrics(outShadowSize: android.graphics.Point, outShadowTouchPoint: android.graphics.Point) {
                outShadowSize.set(w, h)
                // 터치 지점을 섀도우 맨 아래쪽에 두어 특수문자 칩이 손가락 위쪽을 따라가게 함
                outShadowTouchPoint.set(w / 2, h - dp(4))
            }

            override fun onDrawShadow(canvas: android.graphics.Canvas) {
                val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
                val rect = android.graphics.RectF(dp(2).toFloat(), dp(2).toFloat(), (w - dp(2)).toFloat(), (chipH - dp(2)).toFloat())
                val r = 14f * density
                p.color = accentCol
                canvas.drawRoundRect(rect, r, r, p)
                p.color = Color.WHITE
                p.textSize = 20f * density
                p.textAlign = android.graphics.Paint.Align.CENTER
                val y = rect.centerY() - (p.fontMetrics.ascent + p.fontMetrics.descent) / 2f
                canvas.drawText(symbol, rect.centerX(), y, p)
            }
        }
    }

    /** 리스트 카드 터치 시 대표 + 서브 특수문자 구성을 말풍선으로 보여준다 */
    private fun showListSubPopup(anchor: View, group: List<String>) {
        subPopup?.dismiss()
        val cardBg = getColor(R.color.surface_card)
        val textCol = getColor(R.color.text_primary)
        val accentCol = getColor(R.color.brand)
        val strokeCol = getColor(R.color.hairline)

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = GradientDrawable().apply {
                cornerRadius = 14f * density
                setColor(cardBg)
                setStroke(dp(1), strokeCol)
            }
            elevation = 8f * density
        }
        group.forEachIndexed { idx, sym ->
            row.addView(TextView(this).apply {
                text = sym
                textSize = if (idx == 0) 18f else 16f
                setTextColor(if (idx == 0) accentCol else textCol)
                gravity = Gravity.CENTER
                setPadding(dp(9), dp(4), dp(9), dp(4))
            })
        }

        val spec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        row.measure(spec, spec)
        val pw = PopupWindow(row, ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, true).apply {
            isOutsideTouchable = true
        }
        val loc = IntArray(2)
        anchor.getLocationInWindow(loc)
        val screenW = resources.displayMetrics.widthPixels
        val x = (loc[0] + anchor.width / 2 - row.measuredWidth / 2).coerceIn(dp(8), (screenW - row.measuredWidth - dp(8)).coerceAtLeast(dp(8)))
        val y = (loc[1] - row.measuredHeight - dp(10)).coerceAtLeast(dp(24))
        pw.showAtLocation(anchor, Gravity.NO_GRAVITY, x, y)
        subPopup = pw
    }

    companion object {
        /** 자주 쓰는 순으로 정리한 특수문자 그룹 목록 */
        val POPULAR_SYMBOL_GROUPS: List<List<String>> = listOf(
            listOf("!"),
            listOf("?"),
            listOf("()", "(", ")"),
            listOf("~"),
            listOf("@", "@naver.com", "@gmail.com"),
            listOf("#"),
            listOf("\"\"", "\"", "''", "'"),
            listOf("''", "'"),
            listOf("-", "_", "—"),
            listOf("_"),
            listOf("/", "|", "\\"),
            listOf(":", ";"),
            listOf(";"),
            listOf("%", "°"),
            listOf("&"),
            listOf("*", "×"),
            listOf("+", "=", "±"),
            listOf("="),
            listOf("^"),
            listOf("$", "₩", "€", "£", "¥"),
            listOf("₩"),
            listOf("[]", "[", "]"),
            listOf("{}", "{", "}"),
            listOf("<>", "<", ">"),
            listOf("…", ".com", "·"),
            listOf("·"),
            listOf("❤\uFE0F", "♡", "💕", "💖", "💙", "💔"),
            listOf("★", "☆"),
            listOf("→", "←", "↑", "↓", "↗", "↖", "↘", "↙"),
            listOf("■", "□", "◆", "◇", "▶"),
            listOf("※"),
            listOf("♪", "♩", "♫", "♬", "🎵", "🎶"),
            listOf("`"),
            listOf("|"),
            listOf("\\"),
            listOf("°"),
            listOf("×"),
            listOf("±"),
            listOf("•"),
            listOf("「」", "「", "」"),
            listOf("『』", "『", "』"),
            listOf("【】", "【", "】"),
        )
    }
}
