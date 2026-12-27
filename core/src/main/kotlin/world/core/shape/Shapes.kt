package world.core.shape

import world.core.Palette
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** 玩家可变的三种形态。之后可以升级成立体：立方体 / 球 / 棱锥。 */
enum class SShape(val cn: String) {
    CIRCLE("圆"),
    SQUARE("方"),
    TRIANGLE("三角");

    fun next(): SShape = entries[(ordinal + 1) % entries.size]
}

/**
 * 一个域：无限平面上的一块领地。
 * 同一个域里所有直线同向、同色；跨过边界，线的角度与配色就换一套。
 */
data class ZoneStyle(
    val kind: Int,          // 0 网格 1 斜网 2 放射 3 人字
    val angle: Double,      // 主线方向（弧度）
    val main: Long,         // 主线颜色
    val fill: Long,         // 色块颜色
    val dense: Boolean      // 填充密度
)

object Zones {
    const val SIZE = 260.0

    fun at(x: Double, y: Double, seed: Long): ZoneStyle {
        val zx = Math.floor(x / SIZE).toInt()
        val zy = Math.floor(y / SIZE).toInt()
        var h = seed xor (zx * 0x9E3779B1L) xor (zy * 0xC2B2AE3DL)
        h = h xor (h ushr 29); h *= 0xBF58476D1CE4E5B9uL.toLong(); h = h xor (h ushr 32)
        val k = ((h ushr 8) % 4).toInt()
        val palette = longArrayOf(
            Palette.BLUE.toLong(), Palette.TEAL.toLong(), Palette.MAUVE.toLong(),
            Palette.PEACH.toLong(), Palette.GREEN.toLong(), Palette.PINK.toLong()
        )
        val main = palette[((h ushr 16) % palette.size).toInt()]
        val fill = palette[((h ushr 24) % palette.size).toInt()]
        val angle = when (k) {
            0 -> 0.0
            1 -> PI / 6
            2 -> 0.0
            else -> PI / 12
        }
        return ZoneStyle(k, angle, main, fill, dense = (h and 3L) != 0L)
    }
}

/** 线上的缺口：形状对上才能嵌进去。 */
class Socket(
    val x: Double,
    val y: Double,
    val shape: SShape,
    val r: Double,
    val color: Long
) {
    var filled: Boolean = false
    var flash: Double = 0.0
    /** 凹槽朝向：让缺口看起来是被“切”在线上的。 */
    var angle: Double = 0.0

    /** 三维凹槽：只有升维之后才进得去。 */
    var threeD: Boolean = false
}

/** 嵌进去时炸开的一圈几何。 */
class Burst(val x: Double, val y: Double, val color: Long, val shape: SShape) {
    var t: Double = 0.0
    val alive: Boolean get() = t < 1.0
}
