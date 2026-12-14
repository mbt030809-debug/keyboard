package com.mbt.keyboard.ime

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader

/** 글래스 테마 키·판의 입체 광학 효과 (3D 볼록 돔). KeyboardView에서 떼어 냄: 동작은 그대로 */
internal class GlassOptics(
    private val density: Float,
    private val glassPaint: Paint,
    private val gradients: GradientCache,
) {
    private val domeClipPath = Path()
    // 키마다 매 프레임 부르므로 새로 만들지 않고 재사용한다
    private val radii = FloatArray(8)
    private val topRect = RectF()
    private val topPath = Path()
    private val botRect = RectF()
    private val botPath = Path()

    private fun radii(a: Float, b: Float, c: Float, d: Float, e: Float, f: Float, g: Float, h: Float): FloatArray {
        radii[0] = a; radii[1] = b; radii[2] = c; radii[3] = d; radii[4] = e; radii[5] = f; radii[6] = g; radii[7] = h
        return radii
    }

    /**
     * 3D 볼록 카보숑 유리 광학 효과 (19169.jpg 기준):
     * 1) 상단 돔 아치형 반사광 (top ~ 35% 영역, 모서리 곡률을 따라 둥글게 맺히며 중앙으로 갈수록 맑게 소멸)
     * 2) 하단 은은한 역반사 커스틱 (75% ~ 95% 영역) + 좌·우 측면 어두운 입체 음영으로 위아래로 솟은 볼록감 표현
     * 3) 안쪽 굴절 골(어두운 띠) + 바깥 밝은 유리 베벨 테두리 링으로 3단 두께감 형성
     */
    fun draw3dDomeOptics(
        canvas: Canvas,
        r: RectF,
        radTL: Float,
        radTR: Float = radTL,
        radBR: Float = radTL,
        radBL: Float = radTL,
        strength: Float,
        isPlate: Boolean = false,
        skipBottom: Boolean = false,
    ) {
        val s = strength.coerceIn(0f, 1f)
        if (s <= 0.01f || r.width() <= 4f || r.height() <= 4f) return

        domeClipPath.rewind()
        domeClipPath.addRoundRect(r, radii(radTL, radTL, radTR, radTR, radBR, radBR, radBL, radBL), Path.Direction.CW)

        canvas.save()
        canvas.clipPath(domeClipPath)

        val dw = r.width()
        val dh = r.height()

        // 1. 바깥 0dp 흰색 테두리 림: 양옆(좌·우 변)은 밝게(0xEA), 위·아래는 조금 덜 밝게(0x9A~0xA6)해 입체 균형 형성
        glassPaint.style = Paint.Style.STROKE
        glassPaint.color = 0xFFFFFFFF.toInt()
        val rimW = (if (isPlate) (if (dh < 90f * density) 2.0f else 2.6f) else 1.4f) * density
        glassPaint.strokeWidth = rimW
        val rimTopA = if (isPlate) 0x58 else 0x4A
        val rimSideA = if (isPlate) 0xEA else 0xEA
        val rimBotA = if (isPlate) 0x5E else 0x52
        glassPaint.shader = gradients.linear(
            0f, r.top, 0f, r.bottom,
            intArrayOf(
                scaleAlpha((rimTopA shl 24) or 0xFFFFFF, s),
                scaleAlpha((rimSideA shl 24) or 0xFFFFFF, s),
                scaleAlpha((rimSideA shl 24) or 0xFFFFFF, s),
                scaleAlpha((rimBotA shl 24) or 0xFFFFFF, s),
            ),
            floatArrayOf(0f, 0.24f, 0.76f, 1f),
            Shader.TileMode.CLAMP,
        )
        if (skipBottom) {
            canvas.save()
            canvas.clipOutRect(r.left + rimW * 0.75f, r.bottom - rimW - 0.5f * density, r.right - rimW * 0.75f, r.bottom + 1f)
            canvas.drawPath(domeClipPath, glassPaint)
            canvas.restore()
        } else {
            canvas.drawPath(domeClipPath, glassPaint)
        }
        glassPaint.shader = null

        // 2. 테두리보다 안쪽으로 한 단계 작아진 내부 돔 반사 (키·배경 모두 addRoundRect 축소로 곡률이 깎이지 않고 동그랗게 유지)
        val insetX = (if (isPlate) 4.8f else 4.0f) * density
        val insetY = (if (isPlate) 3.8f else 2.2f) * density
        val innerL = r.left + insetX
        val innerR = r.right - insetX
        val innerW = (innerR - innerL).coerceAtLeast(2f)
        val innerH = (dh - 2 * insetY).coerceAtLeast(2f)

        glassPaint.style = Paint.Style.FILL
        glassPaint.color = 0xFFFFFFFF.toInt()
        val topY0 = r.top + insetY
        val topCurv = if (isPlate) (minOf(radTL, radTR) - insetX * 0.35f + 0.8f * density).coerceAtLeast(2f) else (minOf(radTL, radTR) * 0.9f + 0.8f * density).coerceAtLeast(2f)
        val domeArchRx = topCurv
        val maxTopReach = if (isPlate && dh < 90f * density) innerH * 0.85f else innerH * 0.55f
        val topReach = maxOf(innerH * (if (isPlate) 0.28f else 0.36f), domeArchRx + 2f * density).coerceAtMost(maxTopReach)
        val topFadeRy = minOf(topReach * 0.45f, (topReach - domeArchRx).coerceAtLeast(0f))
        topRect.set(innerL, topY0, innerR, topY0 + topReach)
        topPath.rewind()
        topPath.addRoundRect(
            topRect,
            radii(domeArchRx, domeArchRx, domeArchRx, domeArchRx, domeArchRx * 0.85f, topFadeRy, domeArchRx * 0.85f, topFadeRy),
            Path.Direction.CW,
        )
        glassPaint.shader = gradients.linear(
            0f, topY0, 0f, topY0 + topReach,
            intArrayOf(
                scaleAlpha(((if (isPlate) (if (dh < 90f * density) 0x6A else 0x9C) else 0xA2) shl 24) or 0xFFFFFF, s),
                scaleAlpha(((if (isPlate) 0x68 else 0x6A) shl 24) or 0xFFFFFF, s),
                scaleAlpha(((if (isPlate) 0x28 else 0x34) shl 24) or 0xFFFFFF, s),
                scaleAlpha(((if (isPlate) 0x0C else 0x12) shl 24) or 0xFFFFFF, s),
                scaleAlpha(((if (isPlate) 0x03 else 0x04) shl 24) or 0xFFFFFF, s),
                0x00FFFFFF,
            ),
            floatArrayOf(0f, 0.25f, 0.52f, 0.78f, 0.94f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawPath(topPath, glassPaint)

        if (skipBottom) {
            canvas.restore()
            glassPaint.shader = null
            return
        }
        // 3. 하단 볼록 역반사 (동일하게 곡률이 깎이지 않고 키·배경 윤곽을 따라 동그랗게 유지)
        val botY0 = r.bottom - insetY
        val botCurv = if (isPlate) (minOf(radTL, radTR) - insetX * 0.35f + 0.8f * density).coerceAtLeast(2f) else (minOf(radBL, radBR) * 0.9f + 0.8f * density).coerceAtLeast(2f)
        val botArchRx = botCurv
        val botReach = maxOf(innerH * (if (isPlate) 0.20f else 0.28f), botArchRx + 2f * density).coerceAtMost(innerH * 0.45f)
        val botFadeRy = minOf(botReach * 0.45f, (botReach - botArchRx).coerceAtLeast(0f))
        botRect.set(innerL, botY0 - botReach, innerR, botY0)
        botPath.rewind()
        botPath.addRoundRect(
            botRect,
            radii(botArchRx * 0.85f, botFadeRy, botArchRx * 0.85f, botFadeRy, botArchRx, botArchRx, botArchRx, botArchRx),
            Path.Direction.CW,
        )
        glassPaint.shader = gradients.linear(
            0f, botY0 - botReach, 0f, botY0,
            intArrayOf(
                0x00FFFFFF,
                scaleAlpha(((if (isPlate) 0x03 else 0x04) shl 24) or 0xFFFFFF, s),
                scaleAlpha(((if (isPlate) 0x12 else 0x18) shl 24) or 0xFFFFFF, s),
                scaleAlpha(((if (isPlate) 0x28 else 0x34) shl 24) or 0xFFFFFF, s),
                scaleAlpha(((if (isPlate) 0x48 else 0x5E) shl 24) or 0xFFFFFF, s),
            ),
            floatArrayOf(0f, 0.10f, 0.35f, 0.68f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawPath(botPath, glassPaint)

        canvas.restore()
        glassPaint.shader = null
    }
}

/** 색의 알파만 [factor]배 (0~1) */
internal fun scaleAlpha(color: Int, factor: Float): Int {
    val a = (((color ushr 24) and 0xFF) * factor.coerceIn(0f, 1f) + 0.5f).toInt().coerceIn(0, 255)
    return (color and 0x00FFFFFF) or (a shl 24)
}
