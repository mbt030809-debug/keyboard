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
 * 특수문자 자유 배치 화면.
 * - 위쪽: 사용자 크기·여백 설정이 그대로 반영된 실제 키보드 모양 (문자키 · 숫자키 1~0 · , · . 키)
 * - 아래쪽: 자주 쓰는 순으로 정렬된 동일 크기의 미배치 특수문자 카드 그리드
 * - 리스트 → 키 드롭: 기존 특수문자를 대체하고 기존 특수문자는 리스트로 복귀
 * - 키 → 키 드롭: 두 키의 특수문자 맞교환 / 키 탭 또는 키 → 리스트 드롭: 해당 키에서 빼기
 */
class SymbolLayoutActivity : AppCompatActivity() {

    private sealed class DragPayload {
        data class FromList(val group: List<String>) : DragPayload()
        data class FromKey(val keyLabel: String, val group: List<String>) : DragPayload()
    }

    private lateinit var keyboardView: KeyboardView
    private lateinit var symbolGrid: GridLayout
    private lateinit var listScroll: ScrollView
    private lateinit var emptyHint: TextView

    private var overrides: MutableMap<String, List<String>> = LinkedHashMap()
    private var showEnglish = false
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
        val btnClearAll = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "모두 빼기"
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = dp(6)
            }
            setOnClickListener {
                val assigned = keyboardView.assignedSymbols()
                assigned.keys.forEach { k -> overrides[k] = emptyList() }
                saveAndRefresh()
                Toast.makeText(this@SymbolLayoutActivity, "현재 자판의 특수문자를 모두 리스트로 뺐습니다.", Toast.LENGTH_SHORT).show()
            }
        }
        val btnReset = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "초기화"
            setOnClickListener {
                overrides.clear()
                Prefs.setSymbolOverrides(this@SymbolLayoutActivity, overrides)
                refreshAll()
                Toast.makeText(this@SymbolLayoutActivity, "특수문자 배치를 기본값으로 되돌렸습니다.", Toast.LENGTH_SHORT).show()
            }
        }
        topBar.addView(btnBack)
        topBar.addView(title)
        topBar.addView(btnClearAll)
        topBar.addView(btnReset)
        root.addView(topBar)

        // 안내 + 한글/영문 전환 칩
        val subRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), 0, dp(16), dp(8))
        }
        val guide = TextView(this).apply {
            text = "터치: 서브 특수문자 보기 / 끌어서 배치·교환·제거"
            textSize = 12.5f
            setTextColor(getColor(R.color.text_secondary))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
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
            refreshAll()
        }
        subRow.addView(guide)
        subRow.addView(langChips)
        root.addView(subRow)

        // 위쪽: 실제 키보드 설정(크기·여백·간격·분할)이 그대로 적용된 미리보기
        keyboardView = KeyboardView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                setMargins(dp(8), dp(4), dp(8), dp(8))
            }
        }
        applyKeyboardStyleAndGeometry()
        setupKeyboardDrag()
        root.addView(keyboardView)

        // 리스트 헤더
        val listHeader = TextView(this).apply {
            text = "특수문자 리스트 (자주 쓰는 순 · 끌어다 놓으면 기존 기호는 여기로 복귀)"
            textSize = 12.5f
            setTextColor(getColor(R.color.text_secondary))
            setPadding(dp(16), dp(8), dp(16), dp(6))
        }
        root.addView(listHeader)

        emptyHint = TextView(this).apply {
            text = "모든 기본 특수문자가 배치되어 있습니다. 위 키를 탭하거나 여기로 끌어다 놓으면 빠집니다."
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
                        val group = keyboardView.assignedSymbols()[key].orEmpty()
                        if (group.isNotEmpty()) {
                            showSubSymbolsPopup(keyboardView, ev.x, ev.y, group, keyLabelToRemove = key)
                        }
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
                    keyboardView.highlightKeyLabel = null
                    true
                }
                DragEvent.ACTION_DROP -> {
                    keyboardView.highlightKeyLabel = null
                    val targetKey = keyboardView.charKeyLabelAt(event.x, event.y) ?: return@setOnDragListener false
                    val assigned = keyboardView.assignedSymbols()
                    val oldGroup = assigned[targetKey].orEmpty()
                    when (val payload = event.localState as? DragPayload) {
                        is DragPayload.FromList -> {
                            overrides[targetKey] = payload.group
                            saveAndRefresh()
                            true
                        }
                        is DragPayload.FromKey -> {
                            if (payload.keyLabel == targetKey) return@setOnDragListener true
                            overrides[targetKey] = payload.group
                            overrides[payload.keyLabel] = oldGroup
                            saveAndRefresh()
                            true
                        }
                        null -> false
                    }
                }
                else -> false
            }
        }
    }

    private fun setupListDropTarget() {
        listScroll.setOnDragListener { _, event ->
            when (event.action) {
                DragEvent.ACTION_DRAG_STARTED -> event.localState is DragPayload.FromKey
                DragEvent.ACTION_DROP -> {
                    val payload = event.localState as? DragPayload.FromKey ?: return@setOnDragListener false
                    overrides[payload.keyLabel] = emptyList()
                    saveAndRefresh()
                    true
                }
                else -> true
            }
        }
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
                            showSubSymbolsPopup(v, v.width / 2f, 0f, group, keyLabelToRemove = null)
                        }
                        true
                    }
                    else -> false
                }
            }
            symbolGrid.addView(box)
        }
    }

    /** 대표 특수문자 + 서브 특수문자 구성을 말풍선 팝업으로 보여준다 (키보드 키 탭 시 '빼기' 버튼 포함) */
    private fun showSubSymbolsPopup(anchor: View, localX: Float, localY: Float, group: List<String>, keyLabelToRemove: String?) {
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
            val tv = TextView(this).apply {
                text = sym
                textSize = if (idx == 0) 18f else 16f
                setTextColor(if (idx == 0) accentCol else textCol)
                gravity = Gravity.CENTER
                setPadding(dp(9), dp(4), dp(9), dp(4))
            }
            row.addView(tv)
        }
        if (keyLabelToRemove != null) {
            val btnRemove = TextView(this).apply {
                text = "빼기"
                textSize = 13f
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                setPadding(dp(10), dp(5), dp(10), dp(5))
                background = GradientDrawable().apply {
                    cornerRadius = 10f * density
                    setColor(0xFFD94848.toInt())
                }
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginStart = dp(8)
                }
                setOnClickListener {
                    subPopup?.dismiss()
                    overrides[keyLabelToRemove] = emptyList()
                    saveAndRefresh()
                }
            }
            row.addView(btnRemove)
        }

        val spec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        row.measure(spec, spec)
        val pw = PopupWindow(row, ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, true).apply {
            isOutsideTouchable = true
        }
        val loc = IntArray(2)
        anchor.getLocationInWindow(loc)
        val screenW = resources.displayMetrics.widthPixels
        val x = (loc[0] + localX.toInt() - row.measuredWidth / 2).coerceIn(dp(8), (screenW - row.measuredWidth - dp(8)).coerceAtLeast(dp(8)))
        val y = (loc[1] + localY.toInt() - row.measuredHeight - dp(12)).coerceAtLeast(dp(24))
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
