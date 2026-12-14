package com.mbt.keyboard.ime

import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.test.core.app.ApplicationProvider
import com.mbt.keyboard.hangul.TypoGuard
import com.mbt.keyboard.layout.Key
import com.mbt.keyboard.layout.Layouts
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** 오타 줄이기(②①③): 경계 가까이 누르면 그럴듯한 옆 자모 키로, 가운데를 누르면 그대로 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class KeyboardViewTypoTest {

    private lateinit var view: KeyboardView
    private val keys = ArrayList<String>()

    @Before fun setUp() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        view = KeyboardView(ctx)
        view.listener = object : KeyboardView.Listener {
            override fun onKey(key: Key) { keys += key.label }
            override fun onText(text: String) {}
            override fun onSwipeSpace() {}
            override fun onCursorMove(steps: Int) {}
            override fun onCursorMoveEnd() {}
            override fun onShiftPress(down: Boolean) {}
            override fun onEnterLongPress() {}
        }
        view.keyboardLayout = Layouts.koreanSingle
        val density = view.resources.displayMetrics.density
        view.measure(
            View.MeasureSpec.makeMeasureSpec((360 * density).toInt(), View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        )
        view.layout(0, 0, view.measuredWidth, view.measuredHeight)
    }

    private fun rect(label: String) = view.keyRects().first { it.first.label == label }.second

    private fun tap(x: Float, y: Float) {
        val t = SystemClock.uptimeMillis()
        view.dispatchTouchEvent(MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, x, y, 0))
        view.dispatchTouchEvent(MotionEvent.obtain(t, t + 50, MotionEvent.ACTION_UP, x, y, 0))
    }

    /** ㅎ은 어색하고 ㅓ는 다음 차례인 상황 (예: "ㄱ" 다음) */
    private fun advise() {
        view.typoAdvisor = { k ->
            when (k.label) {
                "ㅎ" -> TypoGuard.BAD
                "ㅓ" -> TypoGuard.PRED
                else -> 0
            }
        }
    }

    @Test fun edgeTouchGoesToLikelyNeighbor() {
        advise()
        val h = rect("ㅎ")
        tap(h.right - 0.1f * h.width(), h.centerY())
        assertEquals(listOf("ㅓ"), keys)
    }

    @Test fun centerTouchStays() {
        advise()
        val h = rect("ㅎ")
        tap(h.centerX(), h.centerY())
        assertEquals(listOf("ㅎ"), keys)
    }

    @Test fun withoutAdvisorNothingChanges() {
        val h = rect("ㅎ")
        tap(h.right - 0.1f * h.width(), h.centerY())
        assertEquals(listOf("ㅎ"), keys)
    }

    @Test fun neverSwitchesToNonLetterKey() {
        view.typoAdvisor = { TypoGuard.BAD }
        val d = rect("ㅡ")
        tap(d.right - 0.05f * d.width(), d.centerY())
        assertEquals(listOf("ㅡ"), keys)
    }
}
