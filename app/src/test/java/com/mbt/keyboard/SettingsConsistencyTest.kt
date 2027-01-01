package com.mbt.keyboard

import android.view.View
import android.widget.RadioGroup
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.google.android.material.chip.ChipGroup
import com.mbt.keyboard.ime.KeyboardView
import com.mbt.keyboard.layout.Layouts
import com.mbt.keyboard.settings.Prefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** 서로 얽히거나 아무 효과 없던 설정이 다시 보이지 않게 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SettingsConsistencyTest {
    private val ctx: android.content.Context get() = ApplicationProvider.getApplicationContext()

    @Test fun effectNoneDrawsNoGlassEvenWithStrength() {
        val v = KeyboardView(ctx)
        v.glassType = Prefs.GLASS_NONE
        v.keyGlassStrength = 1f; v.bgGlassStrength = 1f
        assertFalse(v.keyGlassOn); assertFalse(v.bgGlassOn)
    }

    @Test fun noneHidesStrengthAndSwipeModeHidesTapTime() {
        Prefs.setKoreanLayout(ctx, Layouts.KOS)
        ActivityScenario.launch(SettingsActivity::class.java).use { sc ->
            sc.onActivity { a ->
                fun vis(id: Int) = a.findViewById<View>(id).visibility
                a.findViewById<ChipGroup>(R.id.glassTypeChips).check(R.id.chipGlassNone)
                assertEquals(Prefs.GLASS_NONE, Prefs.glassType(a))
                assertEquals(View.GONE, vis(R.id.groupGlassStrength))
                val mode = a.findViewById<RadioGroup>(R.id.radioDoubleMode)
                mode.check(R.id.radioDoubleSwipe)
                assertEquals(View.GONE, vis(R.id.groupPause))
                mode.check(R.id.radioDoubleTap)
                assertEquals(View.VISIBLE, vis(R.id.groupPause))
                a.findViewById<RadioGroup>(R.id.radioLayout).check(R.id.radioDubeolsik)
                assertEquals(View.GONE, vis(R.id.groupSingle))
            }
        }
    }

    @Test fun lookSlidersSurviveOffStepSavedValues() {
        Prefs.setFontScalePercent(ctx, 113)                 // 눈금(5%)에 안 맞는 값이 불러와져도 화면이 열려야 한다
        ActivityScenario.launch(SettingsActivity::class.java).use { sc ->
            sc.onActivity { a -> assertEquals(113, Prefs.fontScalePercent(a)) }
        }
    }

    @Test fun obsoleteKeysAreDroppedOnImport() {
        Prefs.importJson(ctx, """{"prefs":{"mirror_strength_pct":100,"font_scale_pct":115}}""")
        val exported = Prefs.exportJson(ctx)
        assertFalse(exported.contains("mirror_strength_pct"))
        assertEquals(115, Prefs.fontScalePercent(ctx))
    }

    @Test fun obsoleteKeysAreDroppedAtStartWithoutTouchingOtherSettings() {
        Prefs.setKeyGlassStrengthPercent(ctx, 40)
        Prefs.setFontScalePercent(ctx, 110)
        ctx.getSharedPreferences(Prefs.FILE, android.content.Context.MODE_PRIVATE).edit()
            .putInt("refract_gain_pct", 128).putInt("bg_glass_strength_pct", 40).apply()
        Prefs.dropObsoleteKeys(ctx)
        val p = ctx.getSharedPreferences(Prefs.FILE, android.content.Context.MODE_PRIVATE)
        assertFalse(p.contains("refract_gain_pct") || p.contains("bg_glass_strength_pct"))
        assertEquals(40, Prefs.keyGlassStrengthPercent(ctx))
        assertEquals(110, Prefs.fontScalePercent(ctx))
    }

    @Test fun staleSymbolOverridesAreClearedOnceOnPcLayoutUpgrade() {
        val p = ctx.getSharedPreferences(Prefs.FILE, android.content.Context.MODE_PRIVATE)
        p.edit()
            .remove("symbol_overrides_version")
            .putString(Prefs.KEY_SYMBOL_OVERRIDES, """{"ㅂ":["()","(",")"],"ㅇ":[]}""")
            .apply()
        assertEquals(emptyMap<String, List<String>>(), Prefs.symbolOverrides(ctx))
        assertFalse(p.contains(Prefs.KEY_SYMBOL_OVERRIDES))

        // 버전 갱신 뒤 사용자가 다시 바꾼 값은 유지된다
        Prefs.setSymbolOverrides(ctx, mapOf("ㅂ" to listOf("!", "¿")))
        assertEquals(mapOf("ㅂ" to listOf("!", "¿")), Prefs.symbolOverrides(ctx))

        // 구버전 백업을 불러오면 옛 특문 덮어쓰기는 버린다
        Prefs.importJson(ctx, """{"prefs":{"symbol_overrides_json":"{\"ㅂ\":[\"()\"]}"}}""")
        assertEquals(emptyMap<String, List<String>>(), Prefs.symbolOverrides(ctx))

        // 새 버전(2) 백업을 불러오면 특문 덮어쓰기를 유지한다
        Prefs.importJson(ctx, """{"prefs":{"symbol_overrides_version":2,"symbol_overrides_json":"{\"ㅂ\":[\"!\",\"¿\"]}"}}""")
        assertEquals(mapOf("ㅂ" to listOf("!", "¿")), Prefs.symbolOverrides(ctx))
    }
}
