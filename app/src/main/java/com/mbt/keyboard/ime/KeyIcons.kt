package com.mbt.keyboard.ime

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF

/** 이모티콘·마이크·쉬프트 키의 선형 아이콘. KeyboardView에서 떼어 냄: 동작은 그대로 */
internal class KeyIcons(private val density: Float, private val paint: Paint) {
    private val path = Path()

    /** 속이 비어 있는 선형 단색 스마일 아이콘 (테마 글자색·3D 그림자 연동, 컬러 이모지 폴백 없음) */
    fun drawEmojiIcon(canvas: Canvas, r: RectF, sizePx: Float, color: Int) {
        val rad = (sizePx * 0.52f).coerceAtLeast(4f * density)
        val cx = r.centerX()
        val cy = r.centerY()
        val keepStyle = paint.style
        val keepStroke = paint.strokeWidth
        val keepCap = paint.strokeCap
        paint.color = color
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = (rad * 0.17f).coerceAtLeast(1.25f * density)
        paint.strokeCap = Paint.Cap.ROUND
        canvas.drawCircle(cx, cy, rad, paint)
        // 눈 (선형 굵기에 비례한 작은 점)
        paint.style = Paint.Style.FILL
        val eyeR = (rad * 0.13f).coerceAtLeast(1.1f * density)
        canvas.drawCircle(cx - rad * 0.34f, cy - rad * 0.18f, eyeR, paint)
        canvas.drawCircle(cx + rad * 0.34f, cy - rad * 0.18f, eyeR, paint)
        // 미소 입
        paint.style = Paint.Style.STROKE
        val mouthR = rad * 0.56f
        canvas.drawArc(cx - mouthR, cy - mouthR * 0.72f, cx + mouthR, cy + mouthR * 0.88f, 24f, 132f, false, paint)
        paint.style = keepStyle
        paint.strokeWidth = keepStroke
        paint.strokeCap = keepCap
    }

    /** 이모티콘 아이콘과 동일한 단색 선형 스타일의 마이크 아이콘 */
    /** 쉬프트·고정(Caps Lock) 아이콘을 동일 크기의 벡터 화살표로 그린다 (폰트별 ⇪ 축소 현상 방지) */
    fun drawShiftIcon(canvas: Canvas, r: RectF, sizePx: Float, color: Int, locked: Boolean) {
        val rad = (sizePx * 0.44f).coerceAtLeast(4.5f * density)
        val cx = r.centerX()
        val cy = r.centerY() - if (locked) rad * 0.12f else 0f
        val keepStyle = paint.style
        val keepStroke = paint.strokeWidth
        val keepCap = paint.strokeCap
        val keepJoin = paint.strokeJoin
        paint.color = color
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = (rad * 0.16f).coerceAtLeast(1.35f * density)
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeJoin = Paint.Join.ROUND

        val topY = cy - rad * 0.86f
        val wingY = cy + rad * 0.04f
        val baseY = cy + rad * 0.72f
        val wingX = rad * 0.82f
        val stemX = rad * 0.34f
        path.rewind()
        path.moveTo(cx, topY)
        path.lineTo(cx + wingX, wingY)
        path.lineTo(cx + stemX, wingY)
        path.lineTo(cx + stemX, baseY)
        path.lineTo(cx - stemX, baseY)
        path.lineTo(cx - stemX, wingY)
        path.lineTo(cx - wingX, wingY)
        path.close()
        canvas.drawPath(path, paint)

        if (locked) {
            val barY = baseY + rad * 0.34f
            canvas.drawLine(cx - stemX * 1.15f, barY, cx + stemX * 1.15f, barY, paint)
        }
        paint.style = keepStyle
        paint.strokeWidth = keepStroke
        paint.strokeCap = keepCap
        paint.strokeJoin = keepJoin
    }

    fun drawMicIcon(canvas: Canvas, r: RectF, sizePx: Float, color: Int) {
        val rad = (sizePx * 0.52f).coerceAtLeast(4f * density)
        val cx = r.centerX()
        val cy = r.centerY()
        val keepStyle = paint.style
        val keepStroke = paint.strokeWidth
        val keepCap = paint.strokeCap
        paint.color = color
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = (rad * 0.17f).coerceAtLeast(1.25f * density)
        paint.strokeCap = Paint.Cap.ROUND
        // 마이크 캡슐 본체 (drawRoundRect 대신 호·직선으로 그려 테두리 카운트 테스트와 충돌하지 않게 함)
        val capW = rad * 0.36f
        val capTop = cy - rad * 0.92f
        val capBottom = cy + rad * 0.14f
        canvas.drawArc(cx - capW, capTop, cx + capW, capTop + capW * 2f, 180f, 180f, false, paint)
        canvas.drawArc(cx - capW, capBottom - capW * 2f, cx + capW, capBottom, 0f, 180f, false, paint)
        canvas.drawLine(cx - capW, capTop + capW, cx - capW, capBottom - capW, paint)
        canvas.drawLine(cx + capW, capTop + capW, cx + capW, capBottom - capW, paint)
        // U자 홀더 아크
        val arcR = rad * 0.68f
        val arcCy = cy - rad * 0.08f
        canvas.drawArc(cx - arcR, arcCy - arcR, cx + arcR, arcCy + arcR, 12f, 156f, false, paint)
        // 받침대 줄기 + 바닥선
        val stemTop = arcCy + arcR
        val stemBottom = cy + rad * 0.94f
        canvas.drawLine(cx, stemTop, cx, stemBottom, paint)
        canvas.drawLine(cx - rad * 0.38f, stemBottom, cx + rad * 0.38f, stemBottom, paint)
        paint.style = keepStyle
        paint.strokeWidth = keepStroke
        paint.strokeCap = keepCap
    }
}
