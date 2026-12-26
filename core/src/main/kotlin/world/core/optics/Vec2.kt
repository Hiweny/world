package world.core.optics

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** 连续二维向量。游戏世界没有格子。 */
data class Vec2(val x: Double, val y: Double) {
    operator fun plus(o: Vec2) = Vec2(x + o.x, y + o.y)
    operator fun minus(o: Vec2) = Vec2(x - o.x, y - o.y)
    operator fun times(k: Double) = Vec2(x * k, y * k)
    operator fun div(k: Double) = Vec2(x / k, y / k)
    fun dot(o: Vec2) = x * o.x + y * o.y
    fun cross(o: Vec2) = x * o.y - y * o.x
    val length: Double get() = sqrt(x * x + y * y)
    fun normalized(): Vec2 {
        val l = length
        return if (l < 1e-9) Vec2(1.0, 0.0) else this / l
    }
    fun rotate(rad: Double): Vec2 {
        val c = cos(rad)
        val s = sin(rad)
        return Vec2(x * c - y * s, x * s + y * c)
    }
    fun distanceTo(o: Vec2) = (this - o).length

    companion object {
        fun fromAngle(rad: Double) = Vec2(cos(rad), sin(rad))
        fun angle(x: Double, y: Double) = atan2(y, x)
    }
}

/** 镜面相对入射线的反射。 */
fun reflect(direction: Vec2, mirrorAngle: Double): Vec2 {
    val tangent = Vec2.fromAngle(mirrorAngle)
    return (tangent * (2.0 * direction.dot(tangent)) - direction).normalized()
}

/** 把镜面方向折回 (-90°, 90°]。镜面没有正反面。 */
fun normalizeMirrorAngle(angle: Double): Double {
    var a = angle % PI
    if (a <= -PI / 2) a += PI
    if (a > PI / 2) a -= PI
    return a
}

fun angleDistance(a: Double, b: Double): Double {
    var d = abs(normalizeMirrorAngle(a) - normalizeMirrorAngle(b)) % PI
    if (d > PI / 2) d = PI - d
    return d
}

const val ANGLE_STEP = PI / 24.0 // 7.5°：24 个朝向，轻触即可精确校准

fun snapMirrorAngle(angle: Double): Double {
    val a = normalizeMirrorAngle(angle)
    return normalizeMirrorAngle(Math.round(a / ANGLE_STEP) * ANGLE_STEP)
}