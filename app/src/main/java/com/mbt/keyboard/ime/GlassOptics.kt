package com.mbt.keyboard.ime

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader

/** 글래스 테마 키·판의 입체 광학 효과 (볼록 돔, 무광 필로우). KeyboardView에서 떼어 냄: 동작은 그대로 */
internal class GlassOptics(
    private val density: Float,
    private val glassPaint: Paint,
    private val gradients: GradientCache,
) {
    private val domeClipPath = Path()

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
        domeClipPath.addRoundRect(
            r,
            floatArrayOf(radTL, radTL, radTR, radTR, radBR, radBR, radBL, radBL),
            Path.Direction.CW,
        )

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
        val insetY = (if (isPlate) 3.8f else 3.2f) * density
        val innerL = r.left + insetX
        val innerR = r.right - insetX
        val innerW = (innerR - innerL).coerceAtLeast(2f)
        val innerH = (dh - 2 * insetY).coerceAtLeast(2f)

        glassPaint.style = Paint.Style.FILL
        glassPaint.color = 0xFFFFFFFF.toInt()
        val topY0 = r.top + insetY
        val topCurv = if (isPlate) (minOf(radTL, radTR) - insetX * 0.35f + 0.8f * density).coerceAtLeast(2f) else (minOf(radTL, radTR) * 0.8f + 0.8f * density).coerceAtLeast(2f)
        val domeArchRx = topCurv
        val maxTopReach = if (isPlate && dh < 90f * density) innerH * 0.85f else innerH * 0.55f
        val topReach = maxOf(innerH * (if (isPlate) 0.28f else 0.36f), domeArchRx + 2f * density).coerceAtMost(maxTopReach)
        val topFadeRy = minOf(topReach * 0.45f, (topReach - domeArchRx).coerceAtLeast(0f))
        val topRect = RectF(innerL, topY0, innerR, topY0 + topReach)
        val topPath = Path().apply {
            addRoundRect(
                topRect,
                floatArrayOf(domeArchRx, domeArchRx, domeArchRx, domeArchRx, domeArchRx * 0.85f, topFadeRy, domeArchRx * 0.85f, topFadeRy),
                Path.Direction.CW,
            )
        }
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
        val botCurv = if (isPlate) (minOf(radTL, radTR) - insetX * 0.35f + 0.8f * density).coerceAtLeast(2f) else (minOf(radBL, radBR) * 0.8f + 0.8f * density).coerceAtLeast(2f)
        val botArchRx = botCurv
        val botReach = maxOf(innerH * (if (isPlate) 0.20f else 0.28f), botArchRx + 2f * density).coerceAtMost(innerH * 0.45f)
        val botFadeRy = minOf(botReach * 0.45f, (botReach - botArchRx).coerceAtLeast(0f))
        val botRect = RectF(innerL, botY0 - botReach, innerR, botY0)
        val botPath = Path().apply {
            addRoundRect(
                botRect,
                floatArrayOf(botArchRx * 0.85f, botFadeRy, botArchRx * 0.85f, botFadeRy, botArchRx, botArchRx, botArchRx, botArchRx),
                Path.Direction.CW,
            )
        }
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

    private var cachedMatteNoiseShader: BitmapShader? = null
    private fun matteNoiseShader(): BitmapShader {
        cachedMatteNoiseShader?.let { return it }
        val sz = 128
        val bmp = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888)
        val px = IntArray(sz * sz)
        var seed = 0x5A17C391.toInt()
        for (i in px.indices) {
            seed = seed * 1664525 + 1013904223
            val v = (seed ushr 24) and 0xFF
            // 순수 빛 표현 원칙: 검정 입자 없이 흰색 실리카 미세 입자만 0~20 알파로 분포
            val a = (v * 34) / 255
            px[i] = (a shl 24) or 0xFFFFFF
        }
        bmp.setPixels(px, 0, sz, 0, 0, sz, sz)
        return BitmapShader(bmp, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT).also { cachedMatteNoiseShader = it }
    }

    /**
     * 무광(프로스티드 젖빛 3D) 유리 효과:
     * 날카로운 거울 반사선 대신 부드러운 필로우 베벨(가장자리 입체 확산) + 미세 실리카 입자 + 새틴 림.
     */
    fun drawMattePillowOptics(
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
        domeClipPath.addRoundRect(
            r,
            floatArrayOf(radTL, radTL, radTR, radTR, radBR, radBR, radBL, radBL),
            Path.Direction.CW,
        )

        canvas.save()
        canvas.clipPath(domeClipPath)

        // 1. 미세 실리카 입자 질감 (순수 흰색 노이즈)
        glassPaint.style = Paint.Style.FILL
        glassPaint.color = 0xFFFFFFFF.toInt()
        glassPaint.alpha = (s * (if (isPlate) 220f else 240f)).toInt().coerceIn(0, 255)
        glassPaint.shader = matteNoiseShader()
        canvas.drawRect(r, glassPaint)
        glassPaint.alpha = 255
        glassPaint.shader = null

        // 2. 부드러운 3D 필로우 베벨 (좌상단 광원 방향이 은은하게 솟아오른 젖빛 입체 테두리)
        val pillowW = (if (isPlate) 20.0f else 8.5f) * density
        glassPaint.style = Paint.Style.STROKE
        glassPaint.strokeWidth = pillowW
        glassPaint.shader = gradients.linear(
            r.left, r.top, r.right, r.bottom,
            intArrayOf(
                scaleAlpha(((if (isPlate) 0x5A else 0x4E) shl 24) or 0xFFFFFF, s),
                scaleAlpha(((if (isPlate) 0x1A else 0x20) shl 24) or 0xFFFFFF, s),
                scaleAlpha(((if (isPlate) 0x10 else 0x14) shl 24) or 0xFFFFFF, s),
                scaleAlpha(((if (isPlate) 0x32 else 0x30) shl 24) or 0xFFFFFF, s),
            ),
            floatArrayOf(0f, 0.35f, 0.72f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawPath(domeClipPath, glassPaint)

        // 3. 안쪽 2차 새틴 베벨 (가장자리에서 부드럽게 감기는 입체감)
        glassPaint.strokeWidth = (if (isPlate) 7.5f else 3.6f) * density
        glassPaint.shader = gradients.linear(
            r.left, r.top, r.right, r.bottom,
            intArrayOf(
                scaleAlpha(((if (isPlate) 0x68 else 0x5C) shl 24) or 0xFFFFFF, s),
                scaleAlpha(((if (isPlate) 0x22 else 0x28) shl 24) or 0xFFFFFF, s),
                scaleAlpha(((if (isPlate) 0x40 else 0x3E) shl 24) or 0xFFFFFF, s),
            ),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawPath(domeClipPath, glassPaint)

        // 4. 바깥 0dp 새틴 무광 테두리 림 (거울처럼 날카롭지 않고 은은한 젖빛 윤곽)
        glassPaint.strokeWidth = (if (isPlate) 1.6f else 1.2f) * density
        glassPaint.shader = gradients.linear(
            r.left, r.top, r.right, r.bottom,
            intArrayOf(
                scaleAlpha(0x88FFFFFF.toInt(), s),
                scaleAlpha(0x46FFFFFF, s),
                scaleAlpha(0x62FFFFFF, s),
            ),
            floatArrayOf(0f, 0.52f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawPath(domeClipPath, glassPaint)

        canvas.restore()
        glassPaint.shader = null
        glassPaint.style = Paint.Style.FILL
    }
}

/** 색의 알파만 [factor]배 (0~1) */
internal fun scaleAlpha(color: Int, factor: Float): Int {
    val a = (((color ushr 24) and 0xFF) * factor.coerceIn(0f, 1f) + 0.5f).toInt().coerceIn(0, 255)
    return (color and 0x00FFFFFF) or (a shl 24)
}
