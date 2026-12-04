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
 * 특수문자 자유 배치 화면 (100% 드래그앤드롭).
 * - 위쪽: 실제 키보드 미리보기 (문자키 · 숫자키 1~0 · , · . 키)
 * - 중간(키 터치 시): 선택된 키의 메인 + 서브 특수문자 바 (각 기호를 아래 리스트로 끌어 제거 / 리스트에서 메인·보조 칸으로 끌어 배치)
 * - 아래쪽: 자주 쓰는 순으로 정렬된 동일 크기의 특수문자 리스트
 * - 상단 모드 칩(메인 / 보조): 키보드 키에 바로 드롭할 때 메인으로 넣을지 보조로 추가할지 선택
 */
class SymbolLayoutActivity : AppCompatActivity() {

    private sealed class DragPayload {
        data class FromList(val group: List<String>) : DragPayload()
        data class FromKey(val keyLabel: String, val group: List<String>) : DragPayload()
        data class FromSlot(val keyLabel: String, val index: Int, val symbol: String) : DragPayload()
    }

    private lateinit var keyboardView: KeyboardView
    private lateinit var selectedBar: LinearLayout
    private lateinit var symbolGrid: GridLayout
    private lateinit var listScroll: ScrollView
    private lateinit var emptyHint: TextView

    private var overrides: MutableMap<String, List<String>> = LinkedHashMap()
    private var showEnglish = false
    private var dropAsSub = false
    private var selectedKey: String? = null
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
        }
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        // 상단 바
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(6))
        }
        val btnBack = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "←"
            minWidth = 0
            minimumWidth = 0
            setPadding(dp(12), dp(4), dp(12), dp(4))
            setOnClickListener { finish() }
        }
        val title = TextView(this).apply {
            text = "특수문자 배치"
            textSize = 18f
            setTextColor(getColor(R.color.text_primary))
            setPadding(dp(12), 0, dp(8), 0)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val btnReset = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "초기화"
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

        // 모드(메인/보조) + 한글/영문 전환 칩
        val subRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), 0, dp(14), dp(6))
        }
        val modeChips = ChipGroup(this).apply {
            isSingleSelection = true
            isSelectionRequired = true
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val chipMain = Chip(this).apply { id = View.generateViewId(); text = "메인에 넣기"; isCheckable = true }
        val chipSub = Chip(this).apply { id = View.generateViewId(); text = "보조에 넣기"; isCheckable = true }
        modeChips.addView(chipMain)
        modeChips.addView(chipSub)
        dropAsSub = false
        modeChips.check(chipMain.id)
        modeChips.setOnCheckedStateChangeListener { _, ids ->
            val checkedId = ids.firstOrNull() ?: return@setOnCheckedStateChangeListener
            dropAsSub = (checkedId == chipSub.id)
        }

        val langChips = ChipGroup(this).apply {
            isSingleSelection = true
            isSelectionRequired = true
        }
        val chipKo = Chip(this).apply { id = View.generateViewId(); text = "한글"; isCheckable = true }
        val chipEn = Chip(this).apply { id = View.generateViewId(); text = "영문"; isCheckable = true }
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
        subRow.addView(modeChips)
        subRow.addView(langChips)
        root.addView(subRow)

        // 위쪽: 실제 키보드 설정이 그대로 적용된 미리보기
        keyboardView = KeyboardView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                setMargins(dp(8), dp(2), dp(8), dp(6))
            }
        }
        applyKeyboardStyleAndGeometry()
        setupKeyboardDrag()
        root.addView(keyboardView)

        // 중간: 키를 터치하면 나타나는 [메인 + 보조] 상세 바 (각 기호를 끌어 리스트로 제거하거나 메인/보조에 직접 드롭)
        selectedBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(8))
            visibility = View.GONE
            background = GradientDrawable().apply {
                cornerRadius = 14f * density
                setColor(getColor(R.color.surface_card))
                setStroke(dp(1), getColor(R.color.hairline))
            }
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                setMargins(dp(12), dp(2), dp(12), dp(4))
            }
        }
        root.addView(selectedBar)

        // 리스트 헤더
        val listHeader = TextView(this).apply {
            text = "특수문자 리스트 (터치: 서브 보기 · 끌어다 놓기: 배치 / 아래로 끌기: 제거)"
            textSize = 12f
            setTextColor(getColor(R.color.text_secondary))
            setPadding(dp(16), dp(6), dp(16), dp(4))
        }
        root.addView(listHeader)

        emptyHint = TextView(this).apply {
            text = "모든 기본 특수문자가 배치되어 있습니다. 키나 기호를 여기로 끌어다 놓으면 빠집니다."
            textSize = 13f
            setTextColor(getColor(R.color.text_muted))
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(24), dp(16), dp(24))
            visibility = View.GONE
        }

        symbolGrid = GridLayout(this).apply {
            columnCount = 5
            setPadding(dp(12), dp(4), dp(12), dp(24))
        }
        val listWrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(emptyHint)
            addView(symbolGrid)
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

    private fun setupKeyboardDrag() {
        val slop = ViewConfiguration.get(this).scaledTouchSlop
        var downX = 0f; var downY = 0f
        var downKey: String? = null
        var dragStarted = false

        keyboardView.setOnTouchListener { v, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = ev.x; downY = ev.y
                    downKey = keyboardView.charKeyLabelAt(ev.x, ev.y)
                    dragStarted = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val key = downKey
                    if (!dragStarted && key != null && hypot(ev.x - downX, ev.y - downY) > slop) {
                        val group = keyboardView.assignedSymbols()[key].orEmpty()
                        if (group.isNotEmpty()) {
                            dragStarted = true
                            val chip = makeDragShadowChip(group[0])
                            v.startDragAndDrop(
                                ClipData.newPlainText("symbol", group[0]),
                                View.DragShadowBuilder(chip),
                                DragPayload.FromKey(key, group),
                                0,
                            )
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    val key = downKey
                    if (!dragStarted && key != null && hypot(ev.x - downX, ev.y - downY) <= slop) {
                        selectedKey = key
                        refreshSelectedBar()
                    }
                    downKey = null
                    dragStarted = false
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    downKey = null
                    dragStarted = false
                    true
                }
                else -> true
            }
        }

        keyboardView.setOnDragListener { _, event ->
            when (event.action) {
                DragEvent.ACTION_DRAG_STARTED -> true
                DragEvent.ACTION_DRAG_LOCATION -> {
                    keyboardView.highlightKeyLabel = keyboardView.charKeyLabelAt(event.x, event.y)
                    true
                }
                DragEvent.ACTION_DRAG_EXITED, DragEvent.ACTION_DRAG_ENDED -> {
                    keyboardView.highlightKeyLabel = selectedKey
                    true
                }
                DragEvent.ACTION_DROP -> {
                    val targetKey = keyboardView.charKeyLabelAt(event.x, event.y) ?: return@setOnDragListener false
                    val assigned = keyboardView.assignedSymbols()
                    val oldGroup = assigned[targetKey].orEmpty()
                    val handled = when (val payload = event.localState as? DragPayload) {
                        is DragPayload.FromList -> {
                            if (dropAsSub && oldGroup.isNotEmpty()) {
                                val merged = (oldGroup + payload.group[0]).distinct()
                                overrides[targetKey] = merged
                            } else {
                                overrides[targetKey] = payload.group
                            }
                            selectedKey = targetKey
                            saveAndRefresh()
                            true
                        }
                        is DragPayload.FromKey -> {
                            if (payload.keyLabel == targetKey) return@setOnDragListener true
                            overrides[targetKey] = payload.group
                            overrides[payload.keyLabel] = oldGroup
                            selectedKey = targetKey
                            saveAndRefresh()
                            true
                        }
                        is DragPayload.FromSlot -> {
                            val srcGroup = assigned[payload.keyLabel].orEmpty().toMutableList()
                            if (payload.index in srcGroup.indices) srcGroup.removeAt(payload.index)
                            overrides[payload.keyLabel] = srcGroup
                            val targetBase = if (payload.keyLabel == targetKey) srcGroup else oldGroup
                            overrides[targetKey] = if (dropAsSub && targetBase.isNotEmpty()) {
                                (targetBase + payload.symbol).distinct()
                            } else {
                                listOf(payload.symbol) + targetBase.filter { it != payload.symbol }
                            }
                            selectedKey = targetKey
                            saveAndRefresh()
                            true
                        }
                        null -> false
                    }
                    handled
                }
                else -> false
            }
        }
    }

    private fun setupListDropTarget() {
        listScroll.setOnDragListener { _, event ->
            when (event.action) {
                DragEvent.ACTION_DRAG_STARTED ->
                    event.localState is DragPayload.FromKey || event.localState is DragPayload.FromSlot
                DragEvent.ACTION_DROP -> {
                    when (val payload = event.localState as? DragPayload) {
                        is DragPayload.FromKey -> {
                            overrides[payload.keyLabel] = emptyList()
                            saveAndRefresh()
                            true
                        }
                        is DragPayload.FromSlot -> {
                            val cur = keyboardView.assignedSymbols()[payload.keyLabel].orEmpty().toMutableList()
                            if (payload.index in cur.indices) {
                                cur.removeAt(payload.index)
                                overrides[payload.keyLabel] = cur
                                saveAndRefresh()
                            }
                            true
                        }
                        else -> false
                    }
                }
                else -> true
            }
        }
    }

    private fun refreshSelectedBar() {
        val key = selectedKey
        keyboardView.highlightKeyLabel = key
        if (key == null) {
            selectedBar.visibility = View.GONE
            return
        }
        val group = keyboardView.assignedSymbols()[key].orEmpty()
        selectedBar.visibility = View.VISIBLE
        selectedBar.removeAllViews()

        val textCol = getColor(R.color.text_primary)
        val subCol = getColor(R.color.text_secondary)
        val accentCol = getColor(R.color.brand)
        val chipBg = getColor(R.color.surface_raised)
        val slop = ViewConfiguration.get(this).scaledTouchSlop

        val keyBadge = TextView(this).apply {
            text = key
            textSize = 15f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(4), dp(10), dp(4))
            background = GradientDrawable().apply {
                cornerRadius = 8f * density
                setColor(accentCol)
            }
        }
        selectedBar.addView(keyBadge)

        val scroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(8)
            }
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        if (group.isEmpty()) {
            row.addView(TextView(this).apply {
                text = "배치된 특수문자 없음 (아래에서 끌어다 놓으세요)"
                textSize = 12.5f
                setTextColor(subCol)
            })
        } else {
            group.forEachIndexed { idx, sym ->
                val tag = if (idx == 0) "메인" else "보조"
                val item = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(8), dp(4), dp(8), dp(4))
                    background = GradientDrawable().apply {
                        cornerRadius = 10f * density
                        setColor(chipBg)
                        if (idx == 0) setStroke(dp(1), accentCol)
                    }
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        marginEnd = dp(6)
                    }
                }
                item.addView(TextView(this).apply {
                    text = tag
                    textSize = 10f
                    setTextColor(if (idx == 0) accentCol else subCol)
                    setPadding(0, 0, dp(4), 0)
                })
                item.addView(TextView(this).apply {
                    text = sym
                    textSize = 16f
                    setTextColor(textCol)
                })
                var sx = 0f; var sy = 0f; var started = false
                item.setOnTouchListener { v, ev ->
                    when (ev.actionMasked) {
                        MotionEvent.ACTION_DOWN -> { sx = ev.x; sy = ev.y; started = false; true }
                        MotionEvent.ACTION_MOVE -> {
                            if (!started && hypot(ev.x - sx, ev.y - sy) > slop / 2f) {
                                started = true
                                v.startDragAndDrop(
                                    ClipData.newPlainText("symbol", sym),
                                    View.DragShadowBuilder(v),
                                    DragPayload.FromSlot(key, idx, sym),
                                    0,
                                )
                            }
                            true
                        }
                        else -> false
                    }
                }
                row.addView(item)
            }
        }
        scroll.addView(row)
        selectedBar.addView(scroll)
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
        refreshSelectedBar()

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
                    cornerRadius = 12f * density
                    setColor(cardBg)
                    setStroke(dp(1), strokeCol)
                }
                layoutParams = GridLayout.LayoutParams().apply {
                    width = 0
                    height = cardH
                    columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
                    setMargins(dp(4), dp(4), dp(4), dp(4))
                }
            }
            val mainTv = TextView(this).apply {
                text = group[0]
                textSize = 17f
                setTextColor(textCol)
                gravity = Gravity.CENTER
                maxLines = 1
            }
            box.addView(mainTv)
            if (group.size > 1) {
                val subTv = TextView(this).apply {
                    text = group.drop(1).take(3).joinToString(" ")
                    textSize = 10f
                    setTextColor(subCol)
                    gravity = Gravity.CENTER
                    maxLines = 1
                }
                box.addView(subTv)
            }
            val slop = ViewConfiguration.get(this).scaledTouchSlop
            var sx = 0f; var sy = 0f; var started = false
            box.setOnTouchListener { v, ev ->
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        sx = ev.x; sy = ev.y; started = false
                        true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        if (!started && hypot(ev.x - sx, ev.y - sy) > slop / 2f) {
                            started = true
                            subPopup?.dismiss()
                            v.startDragAndDrop(
                                ClipData.newPlainText("symbol", group[0]),
                                View.DragShadowBuilder(v),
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

    private fun makeDragShadowChip(label: String): View {
        val tv = TextView(this).apply {
            text = label
            textSize = 18f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                cornerRadius = 12f * density
                setColor(0xE63B5BDB.toInt())
            }
            setPadding(dp(14), dp(8), dp(14), dp(8))
        }
        val spec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        tv.measure(spec, spec)
        tv.layout(0, 0, tv.measuredWidth, tv.measuredHeight)
        return tv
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
