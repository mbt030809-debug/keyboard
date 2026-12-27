package com.mbt.keyboard.ime

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class QuickPanelTest {
    private val inserted = ArrayList<String>()
    private val deleted = ArrayList<String>()
    private val tabs = ArrayList<Int>()
    private var cleared = 0
    private var closed = 0
    private val edited = ArrayList<Int>()
    private var added = 0
    private val removedPhrases = ArrayList<Int>()
    private val moved = ArrayList<Pair<Int, Int>>()
    private lateinit var panel: QuickPanel

    @Before fun setUp() {
        panel = QuickPanel(
            ApplicationProvider.getApplicationContext<Context>(),
            object : QuickPanel.Listener {
                override fun onInsert(text: String) { inserted += text }
                override fun onDeleteClip(text: String) { deleted += text }
                override fun onClearClips() { cleared++ }
                override fun onClose() { closed++ }
                override fun onTabChanged(tab: Int) { tabs += tab }
                override fun onEditPhrase(index: Int) { edited += index }
                override fun onAddPhrase() { added++ }
                override fun onDeletePhrase(index: Int) { removedPhrases += index }
                override fun onMovePhrase(from: Int, to: Int) { moved += from to to }
            },
        )
    }

    private fun texts(v: View): List<TextView> =
        if (v is TextView) listOf(v) else if (v is ViewGroup) (0 until v.childCount).flatMap { texts(v.getChildAt(it)) } else emptyList()

    private fun body() = (panel.getChildAt(1) as ScrollView).getChildAt(0) as LinearLayout
    private fun bodyTexts() = texts(body()).map { it.text.toString() }

    private val phrases = listOf("안녕하세요", "감사합니다", "네, 알겠습니다", "잠시만요")
    private val clips = listOf("최근 복사한 글자", "그 전에 복사한 글자")

    @Test fun hasTwoTabsPhrasesAndRecent() {
        assertEquals("상용문구", panel.phrasesTab.text.toString())
        assertEquals("최근기록", panel.clipsTab.text.toString())
    }

    @Test fun opensOnThePhrasesTabAsAThreeColumnGrid() {
        panel.open(phrases, clips, QuickPanel.TAB_PHRASES)
        assertEquals(QuickPanel.TAB_PHRASES, panel.tab)
        assertEquals(2, body().childCount)                                   // 4개 → 3열이라 2줄
        assertEquals(phrases, bodyTexts())
        assertTrue("최근기록 내용은 보이지 않는다", clips.none { it in bodyTexts() })
    }

    @Test fun switchingToTheRecentTabShowsClipsNewestFirstAndRemembersTheTab() {
        panel.open(phrases, clips, QuickPanel.TAB_PHRASES)
        panel.clipsTab.performClick()
        assertEquals(QuickPanel.TAB_CLIPS, panel.tab)
        assertEquals(listOf(QuickPanel.TAB_CLIPS), tabs)                    // 탭 변경이 알려진다 (기억용)
        val shown = bodyTexts()
        assertTrue(shown.indexOf("최근 복사한 글자") < shown.indexOf("그 전에 복사한 글자"))
        assertTrue(phrases.none { it in shown })
        panel.phrasesTab.performClick()
        assertEquals(listOf(QuickPanel.TAB_CLIPS, QuickPanel.TAB_PHRASES), tabs)
    }

    @Test fun canOpenDirectlyOnTheRecentTab() {
        panel.open(phrases, clips, QuickPanel.TAB_CLIPS)
        assertEquals(QuickPanel.TAB_CLIPS, panel.tab)
        assertTrue("최근 복사한 글자" in bodyTexts())
        assertTrue(tabs.isEmpty())                                           // 열 때는 변경 알림을 보내지 않는다
    }

    @Test fun tappingItemsOnEitherTabInsertsThem() {
        panel.open(phrases, clips, QuickPanel.TAB_PHRASES)
        texts(body()).first { it.text == "감사합니다" }.performClick()
        panel.clipsTab.performClick()
        texts(body()).first { it.text == "최근 복사한 글자" }.performClick()
        assertEquals(listOf("감사합니다", "최근 복사한 글자"), inserted)
    }

    @Test fun deleteButtonRemovesOnlyThatRecentItemAndClearAllWorks() {
        panel.open(phrases, clips, QuickPanel.TAB_CLIPS)
        val row = body().getChildAt(1) as LinearLayout                        // 0번은 "모두 지우기"
        texts(row).first { it.text == "✕" }.performClick()
        assertEquals(listOf("최근 복사한 글자"), deleted)
        texts(body()).first { it.text == "모두 지우기" }.performClick()
        assertEquals(1, cleared)
    }

    @Test fun setClipsRefreshesTheRecentListAfterADelete() {
        panel.open(phrases, clips, QuickPanel.TAB_CLIPS)
        panel.setClips(listOf("그 전에 복사한 글자"))
        assertTrue("최근 복사한 글자" !in bodyTexts())
        assertTrue("그 전에 복사한 글자" in bodyTexts())
    }

    @Test fun emptyStatesGuideTheUser() {
        panel.open(emptyList(), emptyList(), QuickPanel.TAB_PHRASES)
        assertTrue(bodyTexts().any { it.contains("저장된 상용구가 없어요") })
        panel.clipsTab.performClick()
        assertTrue(bodyTexts().any { it.contains("복사한 내용이 여기에 쌓여요") })
        assertTrue("모두 지우기" !in bodyTexts())
        assertTrue("줄바꿈이 글자 그대로 보이면 안 된다", bodyTexts().none { it.contains("\\n") })
    }

    @Test fun closeButtonCloses() {
        texts(panel).first { it.text == "✕" && it.parent === panel.getChildAt(0) }.performClick()
        assertEquals(1, closed)
    }

    @Test fun editButtonSwitchesPhraseTapsFromInsertToEdit() {
        panel.open(phrases, clips, QuickPanel.TAB_PHRASES)
        assertTrue("편집을 켜기 전에는 + 칸이 없다", "+ 추가" !in bodyTexts())
        panel.editButton.performClick()
        assertTrue(panel.editing)
        assertEquals("완료", panel.editButton.text.toString())
        texts(body()).first { it.text == "감사합니다" }.performClick()
        texts(body()).first { it.text == "+ 추가" }.performClick()
        assertEquals(listOf(1), edited)
        assertEquals(1, added)
        assertTrue("편집 중에는 입력하지 않는다", inserted.isEmpty())
        panel.editButton.performClick()
        texts(body()).first { it.text == "감사합니다" }.performClick()
        assertEquals(listOf("감사합니다"), inserted)
    }

    @Test fun canOpenInEditModeAndEditButtonOnlyOnPhrasesTab() {
        panel.open(emptyList(), clips, QuickPanel.TAB_PHRASES, editing = true)
        assertEquals(listOf("+ 추가"), bodyTexts())                          // 비어 있어도 바로 추가할 수 있다
        assertEquals(View.VISIBLE, panel.editButton.visibility)
        panel.clipsTab.performClick()
        assertEquals(View.INVISIBLE, panel.editButton.visibility)
    }

    @Test fun editModeShowsACrossOnEveryPhraseAndDeletesThatOne() {
        panel.open(phrases, clips, QuickPanel.TAB_PHRASES, editing = true)
        val crosses = texts(body()).filter { it.text == "✕" }
        assertEquals(phrases.size, crosses.size)
        crosses[1].performClick()
        assertEquals(listOf(1), removedPhrases)
    }

    @Test fun draggingInsertsAndShiftsTheCellsBetween() {
        panel.open(phrases, clips, QuickPanel.TAB_PHRASES, editing = true)
        // 화면에 붙어 있어야 밀리는 애니메이션이 돈다
        org.robolectric.Robolectric.buildActivity(android.app.Activity::class.java).setup().get().setContentView(panel)
        panel.measure(
            View.MeasureSpec.makeMeasureSpec(600, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY),
        )
        panel.layout(0, 0, 600, 800)
        val labels = phrases.map { p -> texts(body()).first { it.text == p } }
        fun center(v: View) = IntArray(2).also { v.getLocationOnScreen(it) }
            .let { it[0] + v.width / 2f to it[1] + v.height / 2f }
        fun touch(action: Int, at: Pair<Float, Float>) {
            val e = android.view.MotionEvent.obtain(0, 0, action, at.first, at.second, 0)
            labels[0].dispatchTouchEvent(e)
            e.recycle()
        }
        val target = center(labels[2])
        touch(android.view.MotionEvent.ACTION_DOWN, center(labels[0]))
        labels[0].performLongClick()
        touch(android.view.MotionEvent.ACTION_MOVE, target)
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(300))
        val second = labels[1].parent as View
        val third = labels[2].parent as View
        assertTrue("사이의 칸은 앞으로 당겨진다", second.translationX < 0f && third.translationX < 0f)
        touch(android.view.MotionEvent.ACTION_UP, target)
        assertEquals(listOf(0 to 2), moved)
        assertEquals(0f, third.translationX)
    }

    @Test fun noAddCellWhenFull() {
        val full = (1..com.mbt.keyboard.phrase.Phrases.MAX).map { "문구$it" }
        panel.open(full, clips, QuickPanel.TAB_PHRASES, editing = true)
        assertTrue("+ 추가" !in bodyTexts())
    }

    @Test fun afterDeletingAPhraseUndoShowsBrieflyAndRestores() {
        panel.open(phrases, clips, QuickPanel.TAB_PHRASES, editing = true)
        var undone = 0
        panel.showUndo("지운 문구") { undone++ }
        val row = panel.findViewById<TextView>(com.mbt.keyboard.R.id.phraseUndo)
        assertTrue(row.text.toString().contains("되돌리기"))
        row.performClick()
        assertEquals(1, undone)
        assertEquals(null, panel.findViewById<TextView?>(com.mbt.keyboard.R.id.phraseUndo))
        panel.showUndo("또 지운 문구") { undone++ }
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(QuickPanel.UNDO_MS + 100))
        assertEquals(null, panel.findViewById<TextView?>(com.mbt.keyboard.R.id.phraseUndo))     // 잠시 뒤 사라진다
        assertEquals(1, undone)
    }
}
