package com.mbt.keyboard.ime

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.text.InputFilter
import android.text.InputType
import android.text.Selection
import android.view.Gravity
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputConnectionWrapper
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView

/**
 * 상용문구 편집줄: 키보드 바로 위에 뜨고, 그동안 키보드 입력은 앱 입력창이 아니라 이 줄로 들어간다.
 *
 * 키보드 서비스는 편집 중에 [inputConnection]을 자기 입력 연결로 쓴다(한글 조합 그대로).
 * 키 이벤트(지우기·방향키·엔터)는 포커스가 없는 이 줄에 전달되지 않으므로 [inputConnection]이 직접 처리한다.
 */
@SuppressLint("ViewConstructor")
class PhraseEditBar(
    context: Context,
    private val listener: Listener,
    theme: KeyboardTheme,
) : LinearLayout(context) {

    interface Listener {
        fun onSave(text: String)
        fun onDelete()
        fun onCancel()
    }

    private val density = resources.displayMetrics.density

    val field = EditText(context).apply {
        textSize = 15f
        setTextColor(theme.text)
        setHintTextColor(theme.text and 0x00FFFFFF or 0x80000000.toInt())
        hint = "문구 입력"
        isSingleLine = true
        isFocusable = false          // 앱 입력창의 키보드 상태를 건드리지 않게 (입력은 inputConnection으로만)
        filters = arrayOf(InputFilter { src, s, e, _, _, _ ->
            val part = src.subSequence(s, e)
            if (part.contains('\n')) part.toString().replace('\n', ' ') else null
        })
        setPadding(dp(10), 0, dp(10), 0)
        background = GradientDrawable().apply {
            cornerRadius = 8 * density
            setColor(theme.solid(theme.key))
            setStroke(dp(1), theme.accent)
        }
    }

    private val deleteButton = button("삭제", theme) { listener.onDelete() }

    /** 편집 중 키보드가 쓰는 입력 연결 */
    val inputConnection: InputConnection = KeyHandling(
        field.onCreateInputConnection(EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT })!!,
    )

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = theme.backgroundDrawable()
        setPadding(dp(6), dp(4), dp(4), dp(4))
        addView(field, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
        addView(deleteButton, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT))
        addView(button("취소", theme) { listener.onCancel() }, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT))
        addView(button("저장", theme, bold = true) { save() }, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT))
    }

    /** 편집 시작: 고칠 문구(새 문구면 빈 글)와 삭제 버튼 표시 여부 */
    fun start(text: String, canDelete: Boolean) {
        field.setText(text)
        field.setSelection(field.length())
        deleteButton.visibility = if (canDelete) VISIBLE else GONE
    }

    fun save() = listener.onSave(field.text.toString())

    private fun button(label: String, theme: KeyboardTheme, bold: Boolean = false, onClick: () -> Unit) = TextView(context).apply {
        text = label
        textSize = 14f
        gravity = Gravity.CENTER
        setTextColor(if (bold) theme.accent else theme.text)
        if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
        setPadding(dp(10), 0, dp(10), 0)
        setOnClickListener { onClick() }
    }

    private fun dp(v: Int) = (v * density).toInt()

    /** 키보드가 보내는 키 이벤트를 편집줄 글에 직접 적용 */
    private inner class KeyHandling(target: InputConnection) : InputConnectionWrapper(target, false) {
        override fun sendKeyEvent(event: KeyEvent): Boolean {
            if (event.action != KeyEvent.ACTION_DOWN) return true
            val text = field.text
            val start = Selection.getSelectionStart(text).coerceAtLeast(0)
            val end = Selection.getSelectionEnd(text).coerceAtLeast(0)
            val lo = minOf(start, end)
            val hi = maxOf(start, end)
            fun move(to: Int) {
                val t = to.coerceIn(0, text.length)
                if (event.isShiftPressed) Selection.setSelection(text, start, t) else Selection.setSelection(text, t)
            }
            when (event.keyCode) {
                KeyEvent.KEYCODE_DEL -> when {
                    lo != hi -> text.delete(lo, hi)
                    lo > 0 -> text.delete(Character.offsetByCodePoints(text, lo, -1), lo)
                }
                KeyEvent.KEYCODE_FORWARD_DEL -> when {
                    lo != hi -> text.delete(lo, hi)
                    hi < text.length -> text.delete(hi, Character.offsetByCodePoints(text, hi, 1))
                }
                KeyEvent.KEYCODE_DPAD_LEFT -> move(if (end > 0) Character.offsetByCodePoints(text, end, -1) else 0)
                KeyEvent.KEYCODE_DPAD_RIGHT -> move(if (end < text.length) Character.offsetByCodePoints(text, end, 1) else end)
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_MOVE_HOME -> move(0)
                KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_MOVE_END -> move(text.length)
                KeyEvent.KEYCODE_ENTER -> save()
                KeyEvent.KEYCODE_A -> if (event.isCtrlPressed) Selection.setSelection(text, 0, text.length)
            }
            return true
        }

        override fun performEditorAction(editorAction: Int): Boolean {
            save()
            return true
        }
    }
}
