package com.mbt.keyboard.ime

import android.graphics.LinearGradient
import android.graphics.RadialGradient
import android.graphics.Shader

/**
 * 그라데이션 셰이더 재사용. 유리 테마는 키마다 여러 개의 그라데이션을 그리는데, 매 프레임 새로 만들면
 * 눌림 애니메이션 동안 키 수 × 수 개의 셰이더가 계속 생겼다 버려진다. 같은 인자면 만든 것을 다시 쓴다.
 * (가만히 있는 키는 좌표·색이 그대로라 매번 재사용된다. 최근 [MAX]개만 보관)
 */
internal class GradientCache {
    private class Key(val kind: Int, val f: FloatArray, val colors: IntArray, val stops: FloatArray?, val tile: Shader.TileMode) {
        private val hash = ((kind * 31 + f.contentHashCode()) * 31 + colors.contentHashCode()) * 31 +
            (stops?.contentHashCode() ?: 0) * 31 + tile.hashCode()

        override fun hashCode() = hash
        override fun equals(other: Any?) = other is Key && other.kind == kind && other.tile == tile &&
            other.f.contentEquals(f) && other.colors.contentEquals(colors) &&
            (other.stops?.contentEquals(stops) ?: (stops == null))
    }

    private val map = object : LinkedHashMap<Key, Shader>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Key, Shader>?) = size > MAX
    }

    fun linear(x0: Float, y0: Float, x1: Float, y1: Float, colors: IntArray, stops: FloatArray?, tile: Shader.TileMode): Shader =
        map.getOrPut(Key(0, floatArrayOf(x0, y0, x1, y1), colors, stops, tile)) { LinearGradient(x0, y0, x1, y1, colors, stops, tile) }

    fun linear(x0: Float, y0: Float, x1: Float, y1: Float, c0: Int, c1: Int, tile: Shader.TileMode): Shader =
        linear(x0, y0, x1, y1, intArrayOf(c0, c1), null, tile)

    fun radial(cx: Float, cy: Float, radius: Float, colors: IntArray, stops: FloatArray?, tile: Shader.TileMode): Shader =
        map.getOrPut(Key(1, floatArrayOf(cx, cy, radius), colors, stops, tile)) { RadialGradient(cx, cy, radius, colors, stops, tile) }

    fun radial(cx: Float, cy: Float, radius: Float, c0: Int, c1: Int, tile: Shader.TileMode): Shader =
        radial(cx, cy, radius, intArrayOf(c0, c1), null, tile)

    private companion object {
        const val MAX = 512
    }
}
