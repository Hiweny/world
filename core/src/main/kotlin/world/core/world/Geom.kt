package world.core.world

import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

data class Vec2(val x: Double, val y: Double) {
    operator fun plus(o: Vec2) = Vec2(x + o.x, y + o.y)
    operator fun minus(o: Vec2) = Vec2(x - o.x, y - o.y)
    operator fun times(k: Double) = Vec2(x * k, y * k)
    val length: Double get() = sqrt(x * x + y * y)
    fun normalized(): Vec2 {
        val l = length
        return if (l < 1e-9) Vec2(1.0, 0.0) else Vec2(x / l, y / l)
    }
    fun rotate(rad: Double): Vec2 {
        val c = cos(rad); val s = sin(rad)
        return Vec2(x * c - y * s, x * s + y * c)
    }
    fun distanceTo(o: Vec2) = (this - o).length

    companion object {
        fun fromAngle(rad: Double) = Vec2(cos(rad), sin(rad))
    }
}

/** 只要确定性：同一个种子在任何设备上长出一模一样的世界。 */
class Hr(seed: Long) {
    private var s: Long = if (seed == 0L) 0x9E3779B97F4A7C15uL.toLong() else seed

    fun nextLong(): Long {
        var x = s
        x = x xor (x ushr 12)
        x = x xor (x shl 25)
        x = x xor (x ushr 27)
        s = x
        return x * 2685821657736338717L
    }

    fun nextDouble(): Double = ((nextLong() ushr 11).toDouble() / (1L shl 53).toDouble())

    fun nextInt(bound: Int): Int {
        val v = (nextLong() ushr 33).toInt() % bound
        return if (v < 0) v + bound else v
    }

    fun range(a: Double, b: Double) = a + nextDouble() * (b - a)
    fun chance(p: Double) = nextDouble() < p
}

fun hash2(x: Int, y: Int, seed: Long): Long {
    var h = seed xor (x * 0x9E3779B1L) xor (y * 0xC2B2AE3DL)
    h = h xor (h ushr 29)
    h *= 0xBF58476D1CE4E5B9uL.toLong()
    h = h xor (h ushr 32)
    return h
}