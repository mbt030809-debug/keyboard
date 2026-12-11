package com.mbt.keyboard.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyboardGeometryTest {
    private val density = 2f
    private val screen = 1000          // 화면 폭(px)

    @Test fun defaultsAreFullWidthCenteredOnTheBottom() {
        val g = KeyboardGeometry()
        assertEquals(100, g.widthPct); assertEquals(100, g.heightPct)
        assertEquals(0, g.xDp); assertEquals(0, g.raiseDp); assertEquals(18, g.gapPct)
        assertEquals(1000, g.widthPx(screen)); assertEquals(0, g.leftMarginPx(screen, density))
    }

    @Test fun sizeStepsAreClampedToRange() {
        assertEquals(50, KeyboardGeometry().widerBy(-99).widthPct)
        assertEquals(100, KeyboardGeometry().widerBy(99).widthPct)
        assertEquals(70, KeyboardGeometry().tallerBy(-99).heightPct)
        assertEquals(150, KeyboardGeometry().tallerBy(99).heightPct)
        // 1%씩 조절
        assertEquals(99, KeyboardGeometry().widerBy(-1).widthPct)
        assertEquals(98, KeyboardGeometry().widerBy(-2).widthPct)
        assertEquals(101, KeyboardGeometry().tallerBy(1).heightPct)
        assertEquals(99, KeyboardGeometry().tallerBy(-1).heightPct)
    }

    @Test fun narrowKeyboardStartsCenteredAndOffsetMovesIt() {
        val narrow = KeyboardGeometry(widthPct = 60)                  // 남는 공간 400px
        assertEquals(600, narrow.widthPx(screen))
        assertEquals(200, narrow.leftMarginPx(screen, density))      // 가운데
        assertEquals(168, narrow.copy(xDp = -16).leftMarginPx(screen, density))   // 왼쪽으로 16dp = 32px
        assertEquals(232, narrow.copy(xDp = 16).leftMarginPx(screen, density))
    }

    @Test fun marginNeverLeavesTheScreen() {
        val narrow = KeyboardGeometry(widthPct = 60, xDp = -600)
        assertEquals(0, narrow.leftMarginPx(screen, density))
        assertEquals(400, narrow.copy(xDp = 600).leftMarginPx(screen, density))
        assertEquals(0, KeyboardGeometry(widthPct = 100, xDp = 500).leftMarginPx(screen, density))
    }

    @Test fun raisePx() {
        assertEquals(60, KeyboardGeometry(raiseDp = 20).raisePx(3f))
    }

    @Test fun clampedFixesOutOfRangeValues() {
        assertEquals(KeyboardGeometry(50, 150, -600, 200, 40), KeyboardGeometry(1, 999, -9999, 999, 999).clamped())
    }

    @Test fun gapDefaultsStepsAndLimits() {
        assertEquals(0.18f, KeyboardGeometry().gapFraction, 0.0001f)
        assertEquals(19, KeyboardGeometry().gapWiderBy(1).gapPct)
        assertEquals(17, KeyboardGeometry().gapWiderBy(-1).gapPct)
        assertEquals(0, KeyboardGeometry().gapWiderBy(-99).gapPct)      // 0 = 나누지 않음
        assertEquals(40, KeyboardGeometry().gapWiderBy(99).gapPct)
    }

    @Test fun heightScaleAndLargeScreenRule() {
        assertEquals(1.25f, KeyboardGeometry(heightPct = 125).heightScale, 0.0001f)
        assertTrue(KeyboardGeometry.isLargeScreen(600))
        assertFalse(KeyboardGeometry.isLargeScreen(411))
    }

    @Test fun screenProfileUsesTheShorterSideOfTheWholeDisplay() {
        assertTrue(ScreenProfile.isLarge(1812, 2176, 2.625f))        // 폴드 안쪽 화면
        assertFalse(ScreenProfile.isLarge(1080, 2316, 2.625f))       // 폴드 바깥(접힘)
        assertFalse(ScreenProfile.isLarge(2316, 1080, 2.625f))       // 폰 가로 모드
    }

    @Test fun frameDefaultsMatchTheOldFixedValues() {
        val g = KeyboardGeometry()
        assertEquals(listOf(4, 4, 4, 4), listOf(g.padLeftDp, g.padTopDp, g.padRightDp, g.padBottomDp))
        assertEquals(6, g.keyGapDp)
    }

    @Test fun framePaddingsAreIndependentAndStepByOneDp() {
        val g = KeyboardGeometry().padTopBy(3).padLeftBy(-2).padRightBy(10)
        assertEquals(7, g.padTopDp); assertEquals(2, g.padLeftDp); assertEquals(14, g.padRightDp)
        assertEquals(4, g.padBottomDp)                       // 건드리지 않은 쪽은 그대로
        assertEquals(5, KeyboardGeometry().padBottomBy(1).padBottomDp)
        assertEquals(7, KeyboardGeometry().keyGapBy(1).keyGapDp)
    }

    @Test fun frameValuesAreClamped() {
        assertEquals(0, KeyboardGeometry().padTopBy(-99).padTopDp)
        assertEquals(40, KeyboardGeometry().padLeftBy(999).padLeftDp)
        assertEquals(0, KeyboardGeometry().keyGapBy(-99).keyGapDp)
        assertEquals(16, KeyboardGeometry().keyGapBy(99).keyGapDp)
        val c = KeyboardGeometry(padLeftDp = -5, padTopDp = 99, padRightDp = -1, padBottomDp = 41, keyGapDp = 99).clamped()
        assertEquals(listOf(0, 40, 0, 40, 16), listOf(c.padLeftDp, c.padTopDp, c.padRightDp, c.padBottomDp, c.keyGapDp))
    }

    @Test fun keyHeightShrinksOnLowScreensOnly() {
        assertEquals(0.65f, ScreenProfile.heightFactor(360), 0.0001f)      // 폰 가로 모드
        assertEquals(0.65f, ScreenProfile.heightFactor(479), 0.0001f)
        assertEquals(1f, ScreenProfile.heightFactor(480), 0.0001f)
        assertEquals(1f, ScreenProfile.heightFactor(800), 0.0001f)         // 폰 세로
        assertEquals(1f, ScreenProfile.heightFactor(700), 0.0001f)         // 폴드 펼친 가로
        assertEquals(1f, ScreenProfile.heightFactor(0), 0.0001f)           // 알 수 없음
    }
}

class NumberRowGeometryTest {
    @Test fun defaultsAndLimits() {
        val g = KeyboardGeometry()
        assertEquals(6, g.rowGapDp)
        assertEquals(80, g.numHeightPct)
        assertEquals(0.8f, g.numHeightScale, 0.0001f)
        assertEquals(0, g.rowGapBy(-99).rowGapDp)
        assertEquals(24, g.rowGapBy(99).rowGapDp)
        assertEquals(40, g.numHeightBy(-99).numHeightPct)
        assertEquals(120, g.numHeightBy(99).numHeightPct)
        assertEquals(81, g.numHeightBy(1).numHeightPct)            // 1%씩
        assertEquals(6, g.numRowGapDp)
        assertEquals(listOf(3, 3, 3, 3), g.hitShifts)                    // 기본: 인식 영역을 아래로 3dp
        assertEquals(-8, g.hit0By(-99).hit0Dp)
        assertEquals(12, g.hit0By(99).hit0Dp)
        assertEquals(-8, g.hit1By(-99).hit1Dp)
        assertEquals(12, g.hit3By(99).hit3Dp)
        assertEquals(4, g.hit2By(1).hit2Dp)
        assertEquals(0, g.numRowGapBy(-99).numRowGapDp)
        assertEquals(40, g.numRowGapBy(99).numRowGapDp)
    }
}
