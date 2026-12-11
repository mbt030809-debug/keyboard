package com.mbt.keyboard.ime

/**
 * "입력창 커서가 앱 쪽에서 움직였는가"를 판단해 한글 조합을 끊을지 정한다 (안드로이드 비의존, 테스트 가능).
 *
 * 문제: 선택 변경 알림은 **비동기**로 늦게 도착한다. 빠르게 치면 "조합 영역이 없던 옛 상태"의 알림이
 * 새 글자를 조합하는 중에 도착하는데, 이걸 "사용자가 커서를 옮겼다"로 오해하면 조합이 끊겨서
 * `ㅇ`+`ㅏ`가 `ㅇ ㅏ`로 갈라진다.
 *
 * 구분 방법: 알림에 조합 영역이 아예 없고(candidatesEnd < 0) 우리가 방금(짧은 시간 안에) 직접 편집했다면
 * 우리 편집에 대한 옛 알림일 수 있다. 다만 그 사이 사용자가 다른 곳을 탭했을 수도 있으므로
 * 실제 입력창 커서 바로 앞이 지금 조합 중인 글자인지([cursorAfterComposing])까지 확인한 뒤에만 무시한다.
 * (확인하지 않으면 조합 글자가 옛 자리와 새 자리에 두 번 들어간다)
 */
object SelectionUpdatePolicy {

    /** 우리 편집 뒤 이 시간 안에 오는 "조합 영역 없음" 알림은 옛 알림으로 본다 */
    const val STALE_WINDOW_MS = 600L

    fun shouldResetComposition(
        isComposing: Boolean,
        newSelStart: Int,
        newSelEnd: Int,
        candidatesEnd: Int,
        msSinceOwnEdit: Long,
        cursorAfterComposing: () -> Boolean = { true },
    ): Boolean {
        if (!isComposing) return false
        if (candidatesEnd < 0 && msSinceOwnEdit in 0..STALE_WINDOW_MS) return !cursorAfterComposing()   // 옛 알림이면 유지
        return newSelStart != candidatesEnd || newSelEnd != candidatesEnd
    }
}
