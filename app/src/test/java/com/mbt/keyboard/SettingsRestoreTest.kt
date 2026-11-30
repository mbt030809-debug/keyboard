package com.mbt.keyboard

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import com.google.android.material.materialswitch.MaterialSwitch
import com.mbt.keyboard.layout.Layouts
import com.mbt.keyboard.phrase.Phrases
import com.mbt.keyboard.settings.Prefs
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** 설정 불러오기: 열려 있던 설정 화면의 옛 값이 불러온 값을 덮어쓰면 안 된다 */
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [34])
class SettingsRestoreTest {
    private fun find(v: View, text: String): View? =
        if (v is Button && v.text.toString() == text) v
        else (v as? ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { find(g.getChildAt(it), text) } }

    @Test fun importingAFileKeepsSizeAndInputSettings() {
        val c = Robolectric.buildActivity(SettingsActivity::class.java).setup()
        val a = c.get()
        find(a.window.decorView, "파일에서 불러오기")!!.performClick()
        val request = shadowOf(a).nextStartedActivityForResult.intent
        c.pause()
        val uri = Uri.parse("content://test/settings.json")
        val json = """{"prefs":{"geo_normal_h":89,"geo_normal_pb":15,"auto_capitalize":false,"single_swipe_double":true,"korean_layout":"ko","double_tap_ms":250},"phrases":"복원한 문구"}"""
        shadowOf(a.contentResolver).registerInputStream(uri, json.byteInputStream())
        shadowOf(a).receiveResult(request, Activity.RESULT_OK, Intent().setData(uri))
        c.resume()                       // 실제 기기처럼: 결과를 받은 뒤 화면이 다시 앞으로 온다
        shadowOf(android.os.Looper.getMainLooper()).idle()

        val g = Prefs.geometry(a, large = false)
        assertEquals("키보드 높이", 89, g.heightPct)
        assertEquals("아래 여백", 15, g.padBottomDp)
        assertEquals("자동 대문자", false, Prefs.autoCapitalize(a))
        assertEquals("밀어서 입력", true, Prefs.singleSwipeDouble(a))
        assertEquals("한글 자판", Layouts.KO, Prefs.koreanLayout(a))
        assertEquals("상용문구", "복원한 문구", Phrases.loadRaw(a))
    }
}
