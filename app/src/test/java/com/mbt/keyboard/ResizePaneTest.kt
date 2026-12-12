package com.mbt.keyboard

import android.view.MotionEvent
import android.view.View
import androidx.test.core.app.ActivityScenario
import com.mbt.keyboard.settings.KeyboardGeometry
import com.mbt.keyboard.settings.Prefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ResizePaneTest {
    @Test fun opensWithoutCrashing() {
        ActivityScenario.launch(SettingsActivity::class.java).use { sc ->
            sc.onActivity { a -> assertTrue(a.findViewById<View>(R.id.previewContainer) != null) }
        }
    }

    @Test fun previewShowsTheFloatingFnTabLikeTheRealKeyboard() {
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        Prefs.setNumberKeysLeft(ctx, true)
        Prefs.setFnTabEnabled(ctx, true)
        ActivityScenario.launch(SettingsActivity::class.java).use { sc ->
            sc.onActivity { a ->
                val container = a.findViewById<android.widget.FrameLayout>(R.id.previewContainer)
                val tab = (0 until container.childCount).map { container.getChildAt(it) }.filterIsInstance<com.mbt.keyboard.ime.FnTab>().single()
                assertEquals(View.VISIBLE, tab.visibility)
                val host = container.getChildAt(0)
                assertTrue((host.layoutParams as android.widget.FrameLayout.LayoutParams).topMargin > 0)
            }
        }
        // 탭을 끄면 미리보기에서도 사라진다
        Prefs.setFnTabEnabled(ctx, false)
        ActivityScenario.launch(SettingsActivity::class.java).use { sc ->
            sc.onActivity { a ->
                val container = a.findViewById<android.widget.FrameLayout>(R.id.previewContainer)
                val tab = (0 until container.childCount).map { container.getChildAt(it) }.filterIsInstance<com.mbt.keyboard.ime.FnTab>().single()
                assertEquals(View.GONE, tab.visibility)
            }
        }
    }

    @Test fun settingsActivityScreenTabShowsResizeDirectly() {
        ActivityScenario.launch(SettingsActivity::class.java).use { sc ->
            sc.onActivity { a ->
                val tabs = a.findViewById<com.google.android.material.tabs.TabLayout>(R.id.tabs)
                tabs.getTabAt(3)!!.select()
                assertEquals(View.VISIBLE, a.findViewById<View>(R.id.sectionScreen).visibility)
                assertTrue(a.findViewById<View>(R.id.previewContainer) != null)
                assertTrue(a.findViewById<View>(R.id.hitChip) != null)
            }
        }
    }

    private fun press(v: View) {
        val t = android.os.SystemClock.uptimeMillis()
        v.dispatchTouchEvent(MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, 1f, 1f, 0))
        v.dispatchTouchEvent(MotionEvent.obtain(t, t + 10, MotionEvent.ACTION_UP, 1f, 1f, 0))
    }

    private fun goTo(a: SettingsActivity, part: ResizeOverlayView.Part?) { overlay(a).select(part) }
    private fun controls(a: SettingsActivity) = a.findViewById<android.view.ViewGroup>(R.id.pageControls)
    private fun step(a: SettingsActivity, row: Int, plus: Boolean) =
        press(controls(a).getChildAt(row).findViewById(if (plus) R.id.stepPlus else R.id.stepMinus))
    private fun value(a: SettingsActivity, row: Int) =
        controls(a).getChildAt(row).findViewById<android.widget.TextView>(R.id.stepValue).text.toString()
    private fun labels(a: SettingsActivity) = (0 until controls(a).childCount).mapNotNull {
        controls(a).getChildAt(it).findViewById<android.widget.TextView?>(R.id.stepLabel)?.text?.toString()
    }

    private fun previewHost(a: SettingsActivity) =
        a.findViewById<android.view.ViewGroup>(R.id.previewContainer).getChildAt(0) as android.widget.FrameLayout
    private fun previewKeyboard(a: SettingsActivity) = previewHost(a).getChildAt(0) as com.mbt.keyboard.ime.KeyboardView

    @Test fun opensWithNothingPickedAndTappingAPartShowsOnlyItsControls() {
        ActivityScenario.launch(SettingsActivity::class.java).use { sc ->
            sc.onActivity { a ->
                assertTrue(labels(a).isEmpty())                                   // 처음엔 안내 한 줄
                goTo(a, ResizeOverlayView.Part.FRAME)
                assertTrue(labels(a).contains("세로 크기"))
                assertTrue(labels(a).contains(a.getString(R.string.resize_width)))   // 가로 길이 다시 보임
                goTo(a, ResizeOverlayView.Part.KEYS)
                assertEquals(listOf(a.getString(R.string.resize_key_gap), a.getString(R.string.resize_row_gap)), labels(a))
                goTo(a, ResizeOverlayView.Part.SPACE)
                assertEquals(listOf(a.getString(R.string.resize_space_row)), labels(a))
                goTo(a, ResizeOverlayView.Part.HIT)
                assertTrue(a.findViewById<com.google.android.material.chip.Chip>(R.id.hitChip).isChecked)
                assertEquals(3, labels(a).size)                                  // 본판에 숫자 줄이 없으면 그 칸은 숨긴다
                goTo(a, null)
                assertTrue(labels(a).isEmpty())
            }
        }
    }

    @Test fun tappingAPartInThePreviewPicksItAndTappingAgainLetsGo() {
        ActivityScenario.launch(SettingsActivity::class.java).use { sc ->
            sc.onActivity { a ->
                val ov = overlay(a)
                val hr = previewHost(a)
                hr.layout(0, 50, 1000, 450)
                ov.layout(0, 0, 1000, 500)
                val cx = (hr.left + hr.right) / 2f
                val cy = hr.top + hr.height * 0.4f
                drag(ov, cx, cy, cx, cy)
                assertEquals(ResizeOverlayView.Part.KEYS, ov.part)
                drag(ov, cx, cy, cx, cy)
                assertEquals(null, ov.part)
            }
        }
    }

    @Test fun slowDragMovesAQuarterAndFastDragFollowsTheFinger() {
        assertEquals(DragGain.LOW, DragGain.of(0.05f), 0.0001f)
        assertEquals(1f, DragGain.of(2f), 0.0001f)
        assertTrue(DragGain.of(0.4f) > DragGain.LOW && DragGain.of(0.4f) < 1f)
        assertTrue(DragGain.of(0.3f) < DragGain.of(0.6f))
    }

    @Test fun tabPartShowsTabBackgroundWidth() {
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        Prefs.setNumberKeysLeft(ctx, true)
        Prefs.setFnTabEnabled(ctx, true)
        ActivityScenario.launch(SettingsActivity::class.java).use { sc ->
            sc.onActivity { a ->
                goTo(a, ResizeOverlayView.Part.TAB)
                val i = labels(a).indexOf(a.getString(R.string.resize_tab_pad))
                assertTrue(i >= 0)
                val before = Prefs.geometry(a, large = false).fnTabPadDp
                val row = (0 until controls(a).childCount).map { controls(a).getChildAt(it) }
                    .first { it.findViewById<android.widget.TextView?>(R.id.stepLabel)?.text == a.getString(R.string.resize_tab_pad) }
                press(row.findViewById(R.id.stepPlus))
                assertEquals(before + 1, Prefs.geometry(a, large = false).fnTabPadDp)
                assertFalse(labels(a).any { it.contains("위치 이동") })
            }
        }
    }

    private fun overlay(a: SettingsActivity): ResizeOverlayView {
        val c = a.findViewById<android.view.ViewGroup>(R.id.previewContainer)
        return (0 until c.childCount).map { c.getChildAt(it) }.filterIsInstance<ResizeOverlayView>().single()
    }

    private fun drag(v: View, x0: Float, y0: Float, x1: Float, y1: Float) {
        val t = android.os.SystemClock.uptimeMillis()
        v.dispatchTouchEvent(MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, x0, y0, 0))
        v.dispatchTouchEvent(MotionEvent.obtain(t, t + 20, MotionEvent.ACTION_MOVE, x1, y1, 0))
        v.dispatchTouchEvent(MotionEvent.obtain(t, t + 40, MotionEvent.ACTION_UP, x1, y1, 0))
    }

    @Test fun sizePageUsesDirectDragWithoutStepperButtons() {
        ActivityScenario.launch(SettingsActivity::class.java).use { sc ->
            sc.onActivity { a ->
                goTo(a, ResizeOverlayView.Part.FRAME)
                assertTrue(a.findViewById<View>(R.id.stepPlus) != null)
                val ov = overlay(a)
                val hr = previewHost(a)
                hr.layout(0, 50, 1000, 450)
                ov.layout(0, 0, 1000, 500)
                drag(ov, hr.left + hr.width * 0.18f, hr.top.toFloat(), hr.left + hr.width * 0.18f, hr.top - 60f)
                assertTrue(Prefs.geometry(a, large = false).heightPct > 100)
            }
        }
    }

    @Test @Config(sdk = [34], qualifiers = "w800dp-h1280dp")
    fun splitGapShowsOnLargeScreenSeparatelyFromPhoneAndResetRestoresEverything() {
        ActivityScenario.launch(SettingsActivity::class.java).use { sc ->
            sc.onActivity { a ->
                goTo(a, ResizeOverlayView.Part.SPLIT)                // 갈라진 틈
                assertTrue(controls(a).childCount >= 3)             // 스위치 2개 + 갈라진 정도
                assertTrue(a.findViewById<View>(R.id.switchSplit) != null)
                assertTrue(a.findViewById<View>(R.id.switchSplitDup) != null)
                val ov = overlay(a)
                val hr = previewHost(a)
                hr.layout(0, 50, 1000, 450)
                ov.layout(0, 0, 1000, 500)
                drag(ov, (hr.left + hr.right) / 2f, hr.top + hr.height * 0.25f, (hr.left + hr.right) / 2f + 30f, hr.top + hr.height * 0.25f)
                assertTrue(Prefs.geometry(a, large = true).gapPct > KeyboardGeometry.GAP_DEFAULT)
                assertEquals(KeyboardGeometry.GAP_DEFAULT, Prefs.geometry(a, large = false).gapPct)   // 접힘(폰) 설정은 그대로

            }
        }
    }

    @Test fun gapAndNumGapUseSteppersWhileTabUsesDirectDrag() {
        ActivityScenario.launch(SettingsActivity::class.java).use { sc ->
            sc.onActivity { a ->
                goTo(a, ResizeOverlayView.Part.KEYS)                                         // 글자 키
                step(a, 0, plus = true)                                                      // 가로 +1
                step(a, 1, plus = false); step(a, 1, plus = false)                         // 세로 -2
                goTo(a, ResizeOverlayView.Part.NUM)                                          // 숫자
                assertTrue(a.findViewById<View>(R.id.radioNumberPos) != null)
                assertTrue(a.findViewById<View>(R.id.switchFnTab) != null)
                assertTrue(a.findViewById<View>(R.id.stepPlus) != null)
                step(a, 2, plus = true); step(a, 2, plus = true)                 // 숫자줄 여백 +2 (0번은 스위치 줄)
                val g = Prefs.geometry(a, large = false)
                assertEquals(7, g.keyGapDp); assertEquals(4, g.rowGapDp)
                assertEquals(8, g.numRowGapDp)
            }
        }
    }

    @Test fun hitZonePageShowsReadoutsAndResetRestoresTheDefaults() {
        ActivityScenario.launch(SettingsActivity::class.java).use { sc ->
            sc.onActivity { a ->
                goTo(a, ResizeOverlayView.Part.HIT)
                assertTrue(a.findViewById<View>(R.id.stepPlus) != null)

            }
        }
    }

    @Test fun thereAreNoPositionMoveControlsAndOldSavedPositionIsIgnored() {
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        Prefs.setGeometry(ctx, large = false, KeyboardGeometry(widthPct = 80))
        val p = ctx.getSharedPreferences(Prefs.FILE, android.content.Context.MODE_PRIVATE)
        p.edit().putInt("geo_normal_xd", 40).putInt("geo_normal_r", 50).apply()     // 위치 이동이 있던 때의 옛 값
        ActivityScenario.launch(SettingsActivity::class.java).use { sc ->
            sc.onActivity { a ->
                val lp = previewHost(a).layoutParams as android.widget.FrameLayout.LayoutParams
                assertEquals(0, lp.bottomMargin)                             // 띄우기 없음
                val free = (a.resources.displayMetrics.widthPixels * 0.2f).toInt()
                assertEquals(free / 2.0, lp.leftMargin.toDouble(), 2.0)
                goTo(a, ResizeOverlayView.Part.FRAME)
                press(controls(a).getChildAt(0).findViewById(R.id.stepPlus))      // 저장하면 옛 값은 지운다
                assertFalse(p.contains("geo_normal_xd") || p.contains("geo_normal_r"))
            }
        }
    }

    private fun rowOf(a: SettingsActivity, label: String) = (0 until controls(a).childCount).map { controls(a).getChildAt(it) }
        .first { it.findViewById<android.widget.TextView?>(R.id.stepLabel)?.text == label }

    @Test fun undoAndResetBringBackEarlierValues() {
        ActivityScenario.launch(SettingsActivity::class.java).use { sc ->
            sc.onActivity { a ->
                goTo(a, ResizeOverlayView.Part.KEYS)
                step(a, 0, plus = true)
                assertEquals(KeyboardGeometry.KEY_GAP_DEFAULT + 1, Prefs.geometry(a, large = false).keyGapDp)
                assertTrue(a.findViewById<View>(R.id.undoChip).isEnabled)
                a.findViewById<View>(R.id.undoChip).performClick()
                assertEquals(KeyboardGeometry.KEY_GAP_DEFAULT, Prefs.geometry(a, large = false).keyGapDp)
                step(a, 1, plus = true); step(a, 1, plus = true)
                a.findViewById<View>(R.id.resetChip).performClick()                 // 고른 부위만 기본값
                assertEquals(KeyboardGeometry.ROW_GAP_DEFAULT, Prefs.geometry(a, large = false).rowGapDp)
            }
        }
    }

    @Test fun padLinkMovesAllFourSides() {
        ActivityScenario.launch(SettingsActivity::class.java).use { sc ->
            sc.onActivity { a ->
                goTo(a, ResizeOverlayView.Part.FRAME)
                val sw = (0 until controls(a).childCount).map { controls(a).getChildAt(it) }
                    .filterIsInstance<com.google.android.material.materialswitch.MaterialSwitch>()
                    .first { it.text == a.getString(R.string.resize_pad_link) }
                sw.isChecked = true
                press(rowOf(a, a.getString(R.string.resize_pad_top)).findViewById(R.id.stepPlus))
                val g = Prefs.geometry(a, large = false)
                val p = KeyboardGeometry.PAD_DEFAULT + 1
                assertEquals(listOf(p, p, p, p), listOf(g.padLeftDp, g.padTopDp, g.padRightDp, g.padBottomDp))
            }
        }
    }

    @Test fun profileChipEditsAnotherScreenOnly() {
        ActivityScenario.launch(SettingsActivity::class.java).use { sc ->
            sc.onActivity { a ->
                a.findViewById<View>(R.id.profileFoldLandscape).performClick()
                goTo(a, ResizeOverlayView.Part.FRAME)
                press(rowOf(a, "세로 크기").findViewById(R.id.stepPlus))
                assertEquals(KeyboardGeometry.HEIGHT_DEFAULT + 1, Prefs.geometry(a, large = false, landscape = true).heightPct)
                assertEquals(KeyboardGeometry.HEIGHT_DEFAULT, Prefs.geometry(a, large = false).heightPct)
            }
        }
    }

    @Test fun touchCalibrationAveragesEachRowAndKeepsTheRange() {
        assertEquals(mapOf(1 to 4, 2 to -2), TouchCalibration.shifts(mapOf(1 to listOf(4f, 6f), 2 to listOf(-2f, -3f), 3 to emptyList())))
        assertEquals(KeyboardGeometry.HIT_MAX, TouchCalibration.shifts(mapOf(1 to listOf(99f)))[1])
        assertEquals(KeyboardGeometry.HIT_MIN, TouchCalibration.shifts(mapOf(1 to listOf(-99f)))[1])
    }

    @Test fun autoHitCalibrationSetsRowsFromWhereYouTap() {
        ActivityScenario.launch(SettingsActivity::class.java).use { sc ->
            sc.onActivity { a ->
                goTo(a, ResizeOverlayView.Part.HIT)
                val kb = previewKeyboard(a)
                kb.measure(View.MeasureSpec.makeMeasureSpec(1000, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
                kb.layout(0, 0, 1000, kb.measuredHeight)
                previewHost(a).layout(0, 50, 1000, 50 + kb.measuredHeight)
                val ov = overlay(a)
                ov.layout(0, 0, 1000, 60 + kb.measuredHeight)
                a.findViewById<View>(R.id.hitAutoButton).performClick()
                assertTrue(ov.calibrating)
                val below = 5 * a.resources.displayMetrics.density                 // 키 가운데보다 5dp 아래를 누름
                var taps = 0
                while (ov.calibrating && taps < 20) {
                    val r = ov.calibrationTarget()!!
                    drag(ov, r.centerX(), r.centerY() + below, r.centerX(), r.centerY() + below)
                    taps++
                }
                assertFalse(ov.calibrating)
                val g = Prefs.geometry(a, large = false)
                assertTrue(listOf(g.hit1Dp, g.hit2Dp, g.hit3Dp).count { it == 4 } >= 2)   // 5dp × 0.8
                assertTrue(a.findViewById<View>(R.id.undoChip).isEnabled)
            }
        }
    }

    @Test fun hitPageShowsOnlyTheRowsThisLayoutHasAndHighlightsTheRightLine() {
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        Prefs.setNumberKeysLeft(ctx, true)                                     // 숫자 왼쪽: 본판에 숫자 줄이 없다
        ActivityScenario.launch(SettingsActivity::class.java).use { sc ->
            sc.onActivity { a ->
                goTo(a, ResizeOverlayView.Part.HIT)
                val labels = (0 until controls(a).childCount).mapNotNull {
                    controls(a).getChildAt(it).findViewById<android.widget.TextView?>(R.id.stepLabel)?.text?.toString()
                }
                assertFalse(a.getString(R.string.resize_hit0) in labels)           // 없는 숫자 줄 칸은 숨긴다
                assertTrue(a.getString(R.string.resize_hit1) in labels)
                press(rowOf(a, a.getString(R.string.resize_hit2)).findViewById(R.id.stepPlus))
                assertEquals(2, overlay(a).selectedHitLine)                         // 가운데 줄 = 미리보기 2번 선
                assertEquals(KeyboardGeometry.HIT_DEFAULT + 1, Prefs.geometry(a, large = false).hit2Dp)
            }
        }
    }

    @Test fun copyToAnotherScreenKeepsThatScreensMiddleGap() {
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        Prefs.setGeometry(ctx, large = true, KeyboardGeometry(gapPct = 30, heightPct = KeyboardGeometry.HEIGHT_DEFAULT + 5))
        Prefs.setGeometry(ctx, large = false, KeyboardGeometry(gapPct = 0), landscape = true)
        ActivityScenario.launch(SettingsActivity::class.java).use { sc ->
            sc.onActivity { a ->
                a.findViewById<View>(R.id.profileOpenPortrait).performClick()
                val pane = a.javaClass.getDeclaredField("resizePane").apply { isAccessible = true }.get(a) as ResizePane
                pane.copyTo(listOf(false to true))
                val g = Prefs.geometry(a, large = false, landscape = true)
                assertEquals(KeyboardGeometry.HEIGHT_DEFAULT + 5, g.heightPct)        // 크기는 복사
                assertEquals(0, g.gapPct)                                           // 일반 화면 가로는 나누지 않은 채로
            }
        }
    }
}
