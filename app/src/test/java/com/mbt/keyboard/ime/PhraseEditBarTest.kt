package com.mbt.keyboard.ime

import android.content.Context
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PhraseEditBarTest {
    private val saved = ArrayList<String>()
    private var deleted = 0
    private var cancelled = 0
    private lateinit var bar: PhraseEditBar

    @Before fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        bar = PhraseEditBar(
            context,
            object : PhraseEditBar.Listener {
                override fun onSave(text: String) { saved += text }
                override fun onDelete() { deleted++ }
                override fun onCancel() { cancelled++ }
            },
            KeyboardTheme.current(context),
        )
    }

    private val ic get() = bar.inputConnection
    private fun text() = bar.field.text.toString()
    private fun key(code: Int, meta: Int = 0) {
        ic.sendKeyEvent(KeyEvent(0, 0, KeyEvent.ACTION_DOWN, code, 0, meta))
        ic.sendKeyEvent(KeyEvent(0, 0, KeyEvent.ACTION_UP, code, 0, meta))
    }
    private fun button(label: String) =
        (0 until bar.childCount).map { bar.getChildAt(it) }.filterIsInstance<TextView>().first { it.text == label && it !== bar.field }

    @Test fun keyboardTypingGoesIntoTheBarIncludingHangulComposing() {
        bar.start("안녕", canDelete = true)
        ic.setComposingText("하", 1)
        ic.setComposingText("핫", 1)
        ic.commitText("하세", 1)
        ic.commitText("요", 1)
        assertEquals("안녕하세요", text())
    }

    @Test fun backspaceAndArrowsEditAtTheCursor() {
        bar.start("가나다😀", canDelete = true)
        key(KeyEvent.KEYCODE_DEL)                       // 이모지는 한 번에 지운다
        assertEquals("가나다", text())
        key(KeyEvent.KEYCODE_DPAD_LEFT)
        ic.commitText("X", 1)
        assertEquals("가나X다", text())
        key(KeyEvent.KEYCODE_DPAD_UP)                   // 맨 앞으로
        ic.commitText("[", 1)
        assertEquals("[가나X다", text())
        key(KeyEvent.KEYCODE_A, KeyEvent.META_CTRL_ON)  // 전체 선택 후 지우기
        key(KeyEvent.KEYCODE_DEL)
        assertEquals("", text())
    }

    @Test fun enterOrEditorActionSaves() {
        bar.start("감사합니다", canDelete = true)
        key(KeyEvent.KEYCODE_ENTER)
        ic.performEditorAction(EditorInfo.IME_ACTION_DONE)
        assertEquals(listOf("감사합니다", "감사합니다"), saved)
    }

    @Test fun newlinesBecomeSpaces() {
        bar.start("", canDelete = false)
        ic.commitText("가\n나", 1)
        assertEquals("가 나", text())
    }

    @Test fun buttonsAndDeleteOnlyForExistingPhrase() {
        bar.start("", canDelete = false)
        assertEquals(View.GONE, button("삭제").visibility)
        bar.start("잠시만요", canDelete = true)
        assertEquals(View.VISIBLE, button("삭제").visibility)
        button("삭제").performClick()
        button("취소").performClick()
        button("저장").performClick()
        assertEquals(1, deleted)
        assertEquals(1, cancelled)
        assertEquals(listOf("잠시만요"), saved)
    }

    @Test fun deleteSitsAwayFromCancelAndSave() {
        bar.start("안녕", canDelete = true)
        assertEquals("삭제", (bar.getChildAt(0) as TextView).text.toString())
        assertEquals(bar.field, bar.getChildAt(1))
        button("삭제").performClick()
        assertEquals(1, deleted)
    }

    @Test fun cursorIsDrawnWithoutFocus() {
        bar.start("가나다", canDelete = true)
        key(KeyEvent.KEYCODE_DPAD_LEFT)
        assertEquals(2, bar.field.selectionEnd)
        bar.measure(View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(120, View.MeasureSpec.EXACTLY))
        bar.layout(0, 0, 800, 120)
        val bmp = android.graphics.Bitmap.createBitmap(800, 120, android.graphics.Bitmap.Config.ARGB_8888)
        bar.draw(android.graphics.Canvas(bmp))                                  // 포커스 없이 그려도 문제없다
        key(KeyEvent.KEYCODE_A, KeyEvent.META_CTRL_ON)
        bar.draw(android.graphics.Canvas(bmp))                                  // 선택 영역도
        assertEquals(0, bar.field.selectionStart)
    }
}
