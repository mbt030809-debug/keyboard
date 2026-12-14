package com.mbt.keyboard.ime

import android.graphics.LinearGradient
import android.graphics.RadialGradient
import android.graphics.Shader

/**
 * 그라데이션 셰이더 재사용. 유리 테마는 키마다 여러 개의 그라데이션을 그리는데, 매 프레임 새로 만들면
 * 눌림 애니메이션 동안 키 수 × 수 개의 셰이더가 계속 생겼다 버려진다. 같은 인자면 만든 것을 다시 쓴다.
 * (가만히 있는 키는 좌표·색이 그대로라 매번 재사용된다. 최근 [MAX]개만 보관)
 * 찾을 때는 [probe] 하나를 고쳐 써서 이미 있는 셰이더를 꺼낼 때 새 객체를 만들지 않는다. 없을 때만 복사해 저장한다.
 */
internal class GradientCache {
    private class Key(var kind: Int, var f: FloatArray, var colors: IntArray, var stops: FloatArray?, var tile: Shader.TileMode) {
        private var hash = 0

        fun rehash(): Key {
            hash = ((kind * 31 + f.contentHashCode()) * 31 + colors.contentHashCode()) * 31 +
                (stops?.contentHashCode() ?: 0) * 31 + tile.hashCode()
            return this
        }

        fun copy() = Key(kind, f.copyOf(), colors.copyOf(), stops?.copyOf(), tile).rehash()

        override fun hashCode() = hash
        override fun equals(other: Any?) = other is Key && other.kind == kind && other.tile == tile &&
            other.f.contentEquals(f) && other.colors.contentEquals(colors) &&
            (other.stops?.contentEquals(stops) ?: (stops == null))
    }

    private val map = object : LinkedHashMap<Key, Shader>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Key, Shader>?) = size > MAX
    }

    private val f4 = FloatArray(4)
    private val f3 = FloatArray(3)
    private val c2 = IntArray(2)
    private val probe = Key(0, f4, c2, null, Shader.TileMode.CLAMP)

    private inline fun lookup(kind: Int, f: FloatArray, colors: IntArray, stops: FloatArray?, tile: Shader.TileMode, make: () -> Shader): Shader {
        probe.kind = kind; probe.f = f; probe.colors = colors; probe.stops = stops; probe.tile = tile
        probe.rehash()
        map[probe]?.let { return it }
        return make().also { map[probe.copy()] = it }
    }

    fun linear(x0: Float, y0: Float, x1: Float, y1: Float, colors: IntArray, stops: FloatArray?, tile: Shader.TileMode): Shader {
        f4[0] = x0; f4[1] = y0; f4[2] = x1; f4[3] = y1
        return lookup(0, f4, colors, stops, tile) { LinearGradient(x0, y0, x1, y1, colors.copyOf(), stops?.copyOf(), tile) }
    }

    fun linear(x0: Float, y0: Float, x1: Float, y1: Float, c0: Int, c1: Int, tile: Shader.TileMode): Shader {
        c2[0] = c0; c2[1] = c1
        return linear(x0, y0, x1, y1, c2, null, tile)
    }

    fun radial(cx: Float, cy: Float, radius: Float, colors: IntArray, stops: FloatArray?, tile: Shader.TileMode): Shader {
        f3[0] = cx; f3[1] = cy; f3[2] = radius
        return lookup(1, f3, colors, stops, tile) { RadialGradient(cx, cy, radius, colors.copyOf(), stops?.copyOf(), tile) }
    }

    fun radial(cx: Float, cy: Float, radius: Float, c0: Int, c1: Int, tile: Shader.TileMode): Shader {
        c2[0] = c0; c2[1] = c1
        return radial(cx, cy, radius, c2, null, tile)
    }

    private companion object {
        const val MAX = 512
    }
}
