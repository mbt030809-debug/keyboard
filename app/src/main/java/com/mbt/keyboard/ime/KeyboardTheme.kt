package com.mbt.keyboard.ime

import android.content.Context
import android.content.res.Configuration

/** 색·크기 묶음. 사용자가 고른 테마는 [KeyboardThemes] 참고. */
data class KeyboardTheme(
    val background: Int,
    val key: Int,
    val specialKey: Int,
    val keyPressed: Int,
    val text: Int,
    val accent: Int,
    val onAccent: Int,
    val keyHeightDp: Float = 52f,
    val textScale: Float = 1f,
    /** 그라데이션 배경의 가운데·끝 색 (0이면 없음. 둘 다 0이면 [background] 한 색). 시작 색은 [background] */
    val backgroundMid: Int = 0,
    val backgroundEnd: Int = 0,
    /** 키 테두리 색 (0이면 없음). 반투명 흰색이면 유리 느낌 */
    val keyBorder: Int = 0,
    /** 키 아래에 옅은 그림자를 깐다 */
    val keyShadow: Boolean = false,
    /**
     * 프로스티드 글래스(iOS 27 스타일): 키보드 판 전체가 한 장의 두꺼운 유리(흐린 번짐 배경 + 투명 흰색 + 가장자리 림 + 비스듬한 빛)이고,
     * 그 위에 선명한 흰 유리 키가 놓인다. 위쪽 모서리만 둥글다.
     */
    val frost: Boolean = false,
    /** [frost]의 뒷배경 모양: 0 = 홀로그램 파스텔(라벤더·하늘·크림·핑크), 1 = 웜 그레이지, 2 = 딥 네이비 */
    val frostStyle: Int = 0,
    /** [frost] 유리판 위에 얹는 투명 흰색(ARGB) */
    val frostTint: Int = 0x24FFFFFF,
    /** 0이 아니면 숫자 키를 이 색의 투명한 "색입힌 유리"로 그린다 (글래스 테마용, ARGB) */
    val numberKeyGlass: Int = 0,
    /** 0이 아니면 엔터 키를 이 색의 투명한 "색입힌 유리"로 그린다 (글래스 테마용, ARGB) */
    val enterKeyGlass: Int = 0,
    val spaceKey: Int = 0,
) {
    val hasGradient: Boolean get() = backgroundEnd != 0
    val effectiveSpaceKey: Int get() = if (spaceKey != 0) spaceKey else key

    /** 숫자 키 배경: 글자 키 색을 모든 테마에서 똑같이 [NUMBER_KEY_DARKEN] 만큼 어둡게 (투명도는 그대로) */
    val numberKey: Int
        get() {
            if (numberKeyGlass != 0) return numberKeyGlass
            fun ch(sh: Int) = (((key ushr sh) and 0xFF) * (1f - NUMBER_KEY_DARKEN) + 0.5f).toInt().coerceIn(0, 255)
            val darker = (key and 0xFF000000.toInt()) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
            // 숫자 키도 글자 키와 색이 구분되도록 강조색 쪽으로 살짝 물들인다
            val hsv = FloatArray(3)
            android.graphics.Color.colorToHSV(darker, hsv)
            val ah = FloatArray(3)
            android.graphics.Color.colorToHSV(accent, ah)
            if (hsv[1] < 0.12f) { hsv[0] = ah[0]; hsv[1] = 0.14f } else hsv[1] = (hsv[1] * 1.3f + 0.04f).coerceAtMost(1f)
            return android.graphics.Color.HSVToColor((darker ushr 24) and 0xFF, hsv)
        }

    /**
     * 엔터 키 배경: 색(계열)은 그대로 두고 덜 진하게 — 글래스 테마는 강조색을, 나머지는 기능키 색을 글자 키 색 쪽으로 반쯤 섞는다.
     */
    val enterKey: Int
        get() {
            if (enterKeyGlass != 0) return enterKeyGlass
            val base = if (frost) accent else specialKey
            val toward = if (frost) 0xFFFFFFFF.toInt() else key
            fun ch(sh: Int) = ((((base ushr sh) and 0xFF) * (1f - ENTER_KEY_SOFTEN) + ((toward ushr sh) and 0xFF) * ENTER_KEY_SOFTEN) + 0.5f).toInt().coerceIn(0, 255)
            return (ch(24) shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
        }

    /** 배경 색들 (시작 → 가운데 → 끝). 그라데이션이 아니면 한 색 */
    val backgroundStops: IntArray
        get() = when {
            !hasGradient -> intArrayOf(background)
            backgroundMid != 0 -> intArrayOf(background, backgroundMid, backgroundEnd)
            else -> intArrayOf(background, backgroundEnd)
        }

    /** [w]×[h] 크기 배경에 깔 그라데이션 (그라데이션이 아니면 null) */
    fun backgroundShader(w: Float, h: Float): android.graphics.Shader? =
        if (!hasGradient) null
        else android.graphics.LinearGradient(0f, 0f, w * 0.45f, h, backgroundStops, null, android.graphics.Shader.TileMode.CLAMP)

    /** 패널(이모지·상용문구)용 배경 */
    fun backgroundDrawable(): android.graphics.drawable.Drawable =
        if (!hasGradient) android.graphics.drawable.ColorDrawable(background)
        else android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TL_BR, backgroundStops)

    /** 반투명 색 [c]를 배경 평균색 위에 올린 불투명 색 (말풍선처럼 뒤가 비치면 안 되는 곳용) */
    fun solid(c: Int): Int {
        val stops = backgroundStops
        var r = 0; var g = 0; var b = 0
        for (s in stops) { r += (s shr 16) and 0xFF; g += (s shr 8) and 0xFF; b += s and 0xFF }
        val bg = intArrayOf(r / stops.size, g / stops.size, b / stops.size)
        val a = ((c ushr 24) and 0xFF) / 255f
        fun mix(fg: Int, back: Int) = (fg * a + back * (1 - a)).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (mix((c shr 16) and 0xFF, bg[0]) shl 16) or (mix((c shr 8) and 0xFF, bg[1]) shl 8) or mix(c and 0xFF, bg[2])
    }

    /**
     * 키 사이·키와 배경 사이 색 차이를 더 크게: 기능키는 글자 키에서 멀어지게, 일반(비글래스) 테마는 키와 배경도 멀어지게 한다.
     * 알파는 그대로 두고 명도만 [KEY_CONTRAST] 만큼 민다.
     */
    fun boosted(): KeyboardTheme {
        fun lum(c: Int) = (0.2126f * ((c shr 16) and 0xFF) + 0.7152f * ((c shr 8) and 0xFF) + 0.0722f * (c and 0xFF)) / 255f
        fun shade(c: Int, toWhite: Boolean, f: Float): Int {
            val t = if (toWhite) 255 else 0
            fun ch(sh: Int) = ((((c shr sh) and 0xFF) * (1f - f)) + t * f + 0.5f).toInt().coerceIn(0, 255)
            return (c and 0xFF000000.toInt()) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
        }
        val bgL = backgroundStops.map { lum(solid(it)) }.average().toFloat()
        val keyL = lum(solid(key))
        // 기능키: 글자 키가 더 밝으면 더 어둡게, 더 어두우면 더 밝게
        // 어두운 키는 같은 비율로 밀어도 명도차가 작아 더 세게 민다. 글자 대비(4.6)가 깨지면 보정 폭을 줄인다
        val specialToWhite = lum(solid(specialKey)) >= keyL
        fun relLum(c: Int): Double {
            fun ch(v: Int): Double { val x = v / 255.0; return if (x <= 0.03928) x / 12.92 else Math.pow((x + 0.055) / 1.055, 2.4) }
            return 0.2126 * ch((c shr 16) and 0xFF) + 0.7152 * ch((c shr 8) and 0xFF) + 0.0722 * ch(c and 0xFF)
        }
        fun overStop(fg: Int, bg: Int): Int {
            val a = ((fg ushr 24) and 0xFF) / 255f
            fun ch(sh: Int) = ((((fg shr sh) and 0xFF) * a) + ((bg shr sh) and 0xFF) * (1 - a)).toInt()
            return (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
        }
        fun textContrast(c: Int) = backgroundStops.minOf { stop ->
            val a = relLum(text); val b = relLum(overStop(c, stop))
            (maxOf(a, b) + 0.05) / (minOf(a, b) + 0.05)
        }
        val f0 = if (keyL < 0.3f) KEY_CONTRAST_DARK else KEY_CONTRAST
        // 명도뿐 아니라 색도 더 진하게: 채도를 올리고, 거의 무채색이면 강조색 계열로 물들인다
        fun deepen(c: Int, k: Float): Int {
            val hsv = FloatArray(3)
            android.graphics.Color.colorToHSV(c, hsv)
            if (hsv[1] < 0.10f) {
                val ah = FloatArray(3)
                android.graphics.Color.colorToHSV(accent, ah)
                hsv[0] = ah[0]
                hsv[1] = 0.10f + (KEY_SATURATION_TINT - 0.10f) * k
            } else {
                hsv[1] = (hsv[1] * (1f + 0.5f * k) + 0.08f * k).coerceAtMost(1f)
            }
            return android.graphics.Color.HSVToColor((c ushr 24) and 0xFF, hsv)
        }
        fun make(base: Int, k: Float) = deepen(shade(base, specialToWhite, f0 * k), k)
        var k = 1f
        var special = make(specialKey, k)
        // 스페이스·쉬프트 등이 쓰는 spaceKey도 같은 방식으로 보정 (기능키 색이 한 벌로 움직이게)
        var space = if (spaceKey != 0) make(spaceKey, k) else 0
        fun ok() = textContrast(special) >= 4.6 && (space == 0 || textContrast(space) >= 4.6)
        while (k > 0.05f && !ok() && textContrast(specialKey) >= 4.6) {
            k -= 0.2f
            special = make(specialKey, k.coerceAtLeast(0f))
            if (spaceKey != 0) space = make(spaceKey, k.coerceAtLeast(0f))
        }
        if (frost) return copy(specialKey = special, spaceKey = space).ranked()
        // 일반 테마: 키가 배경보다 밝으면 배경을 어둡게, 어두우면 배경을 밝게 (글자 키 색은 그대로라 글자 대비 유지)
        val bgToWhite = keyL < bgL
        fun bgShade(c: Int) = if (c == 0) 0 else shade(c, bgToWhite, KEY_CONTRAST * 0.8f)
        return copy(
            specialKey = special, spaceKey = space,
            background = bgShade(background), backgroundMid = bgShade(backgroundMid), backgroundEnd = bgShade(backgroundEnd),
        ).ranked()
    }

    /**
     * 모든 테마의 어둡기 순서를 맞춘다: 숫자 키(가장 어두움) → 엔터 → 쉬프트 등 기능키.
     * 각 키의 색 계열·투명도는 두고 명도만 옮긴다. 숫자 키는 셋 중 원래 가장 어둡던 밝기를 써서 글자 대비를 지키고,
     * 거기서 위로 CIE L* [RANK_MIN_SPAN] 이상 벌려 세 색이 구분되게 한다.
     */
    private fun ranked(): KeyboardTheme {
        // 배경 위에 얹어 보이는 색의 밝기 (CIE L*, 배경 색들의 평균)
        fun seen(c: Int): Double = backgroundStops.map { stop ->
            val a = ((c ushr 24) and 0xFF) / 255.0
            fun lin(sh: Int): Double {
                val x = (((c shr sh) and 0xFF) * a + ((stop shr sh) and 0xFF) * (1 - a)) / 255.0
                return if (x <= 0.03928) x / 12.92 else Math.pow((x + 0.055) / 1.055, 2.4)
            }
            val y = 0.2126 * lin(16) + 0.7152 * lin(8) + 0.0722 * lin(0)
            if (y > 0.008856) 116 * Math.cbrt(y) - 16 else 903.3 * y
        }.average()
        // [c]를 흰색이나 검은색 쪽으로 섞어 보이는 밝기를 [target]에 맞춘다
        fun toLightness(c: Int, target: Double): Int {
            val end = if (target > seen(c)) 255 else 0
            fun mix(f: Float): Int {
                fun ch(sh: Int) = (((c shr sh) and 0xFF) * (1f - f) + end * f + 0.5f).toInt()
                return (c and 0xFF000000.toInt()) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
            }
            var lo = 0f
            var hi = 1f
            repeat(12) {
                val m = (lo + hi) / 2f
                if ((seen(mix(m)) < target) == (end == 255)) lo = m else hi = m
            }
            return mix(hi)
        }
        // 밝기(L*) ↔ 상대 휘도
        fun toY(l: Double) = if (l > 8) Math.pow((l + 16) / 116, 3.0) else l / 903.3
        fun toL(y: Double) = if (y > 0.008856) 116 * Math.cbrt(y) - 16 else 903.3 * y
        val now = listOf(numberKey, enterKey, specialKey).map { seen(it) }
        val span = (now.max() - now.min()).coerceIn(RANK_MIN_SPAN, RANK_MAX_SPAN)
        var dark = now.min()
        var top = dark + span
        var letter = key
        val darkKeys = seen(text) > seen(key)
        if (darkKeys) {
            // 어두운 테마: 쉬프트 위에 글자 키가 구분되게, 필요하면 글자 키를 조금 밝힌다
            val need = toL((toY(top) + 0.05) * RANK_LETTER_GAP - 0.05)
            if (seen(letter) < need) letter = toLightness(letter, need)
        } else {
            // 밝은 테마: 쉬프트가 글자 키에 묻히지 않게 위를 막고, 좁아지면 아래를 조금 내린다
            top = minOf(top, toL((toY(seen(key)) + 0.05) / RANK_LETTER_GAP - 0.05))
            dark = minOf(dark, top - RANK_FLOOR_SPAN)
        }
        return copy(
            key = letter,
            numberKeyGlass = toLightness(numberKey, dark),
            enterKeyGlass = toLightness(enterKey, (dark + top) / 2),
            specialKey = toLightness(specialKey, top),
        )
    }

    companion object {
        /** [boosted]: 명도를 얼마나 밀지 (0~1) */
        const val KEY_CONTRAST = 0.16f

        /** 거의 무채색인 기능키를 강조색 계열로 물들일 때의 채도 (0~1) */
        const val KEY_SATURATION_TINT = 0.32f

        /** 어두운 키(명도 낮음)용 */
        const val KEY_CONTRAST_DARK = 0.32f

        /** [ranked]: 숫자 키와 기능키 사이에 두는 최소 밝기 차 (CIE L*) */
        const val RANK_MIN_SPAN = 12.0
        const val RANK_MAX_SPAN = 20.0

        /** [ranked]: 위가 막혀 좁아질 때도 지키는 밝기 차 (CIE L*) */
        const val RANK_FLOOR_SPAN = 10.0

        /** [ranked]: 글자 키와 쉬프트 키의 최소 대비 */
        const val RANK_LETTER_GAP = 1.32

        /** 숫자 키를 글자 키보다 얼마나 어둡게 할지 (0~1) */
        const val NUMBER_KEY_DARKEN = 0.20f

        /** 엔터 키를 기능키(또는 강조색)에서 글자 키 쪽으로 얼마나 옅게 할지 (0~1) */
        const val ENTER_KEY_SOFTEN = 0.5f

        val LIGHT = KeyboardTheme(
            background = 0xFFD9DCE1.toInt(), key = 0xFFFFFFFF.toInt(), specialKey = 0xFFB9BEC7.toInt(),
            keyPressed = 0xFF9AA3B5.toInt(), text = 0xFF1B1B1F.toInt(),
            accent = 0xFF3F51B5.toInt(), onAccent = 0xFFFFFFFF.toInt(),
        ).boosted()
        val DARK = KeyboardTheme(
            background = 0xFF1E1F24.toInt(), key = 0xFF3A3C44.toInt(), specialKey = 0xFF2A2C33.toInt(),
            keyPressed = 0xFF5A5E6B.toInt(), text = 0xFFF2F2F5.toInt(),
            accent = 0xFF8C9EFF.toInt(), onAccent = 0xFF0A1A6B.toInt(),
        ).boosted()

        /** 설정에서 고른 테마. 고르지 않았으면(또는 모르는 값이면) 시스템 모드를 따른다 */
        fun current(context: Context): KeyboardTheme {
            val base = KeyboardThemes.resolve(com.mbt.keyboard.settings.Prefs.themeId(context)) ?: system(context)
            val tc = com.mbt.keyboard.settings.Prefs.textColor(context)
            return if (tc != 0) base.copy(text = tc) else base
        }

        fun system(context: Context): KeyboardTheme {
            val night = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
            return if (night == Configuration.UI_MODE_NIGHT_YES) DARK else LIGHT
        }
    }
}
