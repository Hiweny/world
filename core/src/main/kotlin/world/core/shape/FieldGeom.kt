package world.core.shape

import world.core.Palette
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** 一条在世界坐标里的直线段。 */
class Seg(val x0: Double, val y0: Double, val x1: Double, val y1: Double)

/** 一块有厚度的色板（倾斜矩形）。 */
class Slab(val x: Double, val y: Double, val w: Double, val h: Double, val angle: Double, val color: Long)

/**
 * 世界的线是**全局**的：三种方向（0° / 60° / 120°）的直线贯穿整个平面，
 * 每个域只是决定这三族线在这里的「轻重」和「颜色」。
 *
 * 这样线在任何域边界上都不会错位，也不会断在半空——
 * 它只是从一种颜色过渡到另一种颜色、从重变轻。
 */
class ZoneGeom(
    val kind: Int,
    /** 本域的母题：闭合折线（x,y 交替），不闭合的线一律不许出现。 */
    val loops: List<DoubleArray>,
    /** 母题里的实心块，同样是闭合的。 */
    val fills: List<DoubleArray>,
    /** 三族线在本域中的线段（与世界线严格共线，跨域接得上）。 */
    val lines: List<Seg>,
    /** 与 lines 一一对应的权重：0 = 主族，1 = 次族，2 = 弱族。 */
    val weights: IntArray,
    val slabs: List<Slab>,
    val main: Long,
    val fill: Long
)

object FieldGeom {
    const val ZONE = 520.0
    const val MOD = 26.0
    const val SPACING = 168.0

    /** 三个全局方向：三角格，任意两条夹角 60°，画面里到处都是三角与平行四边形。 */
    val DIRS = doubleArrayOf(0.0, PI / 3.0, 2.0 * PI / 3.0)

    private val PALETTE = longArrayOf(
        Palette.BLUE.toLong(), Palette.TEAL.toLong(), Palette.MAUVE.toLong(),
        Palette.PEACH.toLong(), Palette.GREEN.toLong(), Palette.PINK.toLong()
    )

    private fun hash(zx: Int, zy: Int, seed: Long, salt: Long): Long {
        var h = seed xor (zx * 0x9E3779B97F4A7C15uL.toLong()) xor (zy * 0xC2B2AE3D27D4EB4FuL.toLong()) xor salt
        h = h xor (h ushr 30); h *= 0xBF58476D1CE4E5B9uL.toLong()
        h = h xor (h ushr 27); h *= 0x94D049BB133111EBuL.toLong()
        h = h xor (h ushr 31)
        return h
    }

    private fun clipLine(x0: Double, y0: Double, x1: Double, y1: Double, angle: Double, offset: Double): Seg? {
        val dx = cos(angle)
        val dy = sin(angle)
        val nx = -dy
        val ny = dx
        val bx = nx * offset
        val by = ny * offset
        var tMin = -1e9
        var tMax = 1e9
        fun slab(p: Double, d: Double, lo: Double, hi: Double): Boolean {
            if (abs(d) < 1e-9) return p >= lo && p <= hi
            var t1 = (lo - p) / d
            var t2 = (hi - p) / d
            if (t1 > t2) { val tt = t1; t1 = t2; t2 = tt }
            tMin = max(tMin, t1)
            tMax = min(tMax, t2)
            return tMin <= tMax
        }
        if (!slab(bx, dx, x0, x1)) return null
        if (!slab(by, dy, y0, y1)) return null
        if (tMax - tMin < 1.0) return null
        return Seg(bx + dx * tMin, by + dy * tMin, bx + dx * tMax, by + dy * tMax)
    }

    private fun approxCircle(cx: Double, cy: Double, r: Double): DoubleArray {
        val n = 48
        val a = DoubleArray(n * 2)
        for (k in 0 until n) {
            val t = k * 2.0 * PI / n
            a[k * 2] = cx + cos(t) * r
            a[k * 2 + 1] = cy + sin(t) * r
        }
        return a
    }

    fun of(zx: Int, zy: Int, seed: Long): ZoneGeom {
        val x0 = zx * ZONE
        val y0 = zy * ZONE
        val x1 = x0 + ZONE
        val y1 = y0 + ZONE

        val hk = hash(zx, zy, seed, 11L)
        val primary = ((hk ushr 12) % 3).toInt()

        val hColor = hash(zx, zy, seed, 23L)
        val main = PALETTE[((hColor ushr 8) % PALETTE.size).toInt()]
        var fill = PALETTE[((hColor ushr 17) % PALETTE.size).toInt()]
        if (fill == main) fill = PALETTE[((hColor ushr 26) % PALETTE.size).toInt()]

        // 三族线：全部取全局网，只是本域里权重大小不同
        val lines = ArrayList<Seg>(64)
        val weights = ArrayList<Int>(64)
        // 关键：偏移必须落在这个域自己的法向范围里，
        // 而且取值必须是 SPACING 的整数倍（全局对齐），这样跨域共线。
        for ((i, d) in DIRS.withIndex()) {
            val w = when {
                i == primary -> 0
                (i + 1) % 3 == primary -> 1
                else -> 2
            }
            val nx = -sin(d)
            val ny = cos(d)
            var minP = Double.MAX_VALUE
            var maxP = -Double.MAX_VALUE
            for (px in doubleArrayOf(x0, x1)) for (py in doubleArrayOf(y0, y1)) {
                val proj = px * nx + py * ny
                if (proj < minP) minP = proj
                if (proj > maxP) maxP = proj
            }
            var k = Math.floor(minP / SPACING).toInt()
            val last = Math.ceil(maxP / SPACING).toInt()
            while (k <= last) {
                clipLine(x0, y0, x1, y1, d, k * SPACING)?.let {
                    lines.add(it); weights.add(w)
                }
                k++
            }
        }

        // 母题：每个域一个闭合图形，靠形状而不是靠断线来区分
        val loops = ArrayList<DoubleArray>()
        val fills = ArrayList<DoubleArray>()
        val cx = x0 + ZONE / 2
        val cy = y0 + ZONE / 2
        val r = ZONE * 0.34
        fun poly(n: Int, radius: Double, rot: Double): DoubleArray {
            val a = DoubleArray(n * 2)
            for (k in 0 until n) {
                val t = rot + k * 2.0 * PI / n - PI / 2
                a[k * 2] = cx + cos(t) * radius
                a[k * 2 + 1] = cy + sin(t) * radius
            }
            return a
        }
        when (primary) {
            0 -> {
                loops.add(poly(6, r, 0.0))
                loops.add(poly(6, r * 0.55, PI / 6))
                fills.add(poly(6, r * 0.30, 0.0))
            }
            1 -> {
                loops.add(poly(3, r, 0.0))
                loops.add(poly(3, r * 0.6, PI))
                fills.add(poly(3, r * 0.3, 0.0))
            }
            else -> {
                for (k in 0 until 3) loops.add(approxCircle(cx, cy, r * (1.0 - k * 0.28)))
                fills.add(approxCircle(cx, cy, r * 0.22))
            }
        }

        // 色带：沿主族方向铺开，有厚度、有中缝
        val slabs = ArrayList<Slab>()
        val bandAngle = DIRS[primary]
        val bandCount = 1
        for (b in 0 until bandCount) {
            val hb = hash(zx, zy, seed, 53L + b)
            val width = MOD * (2 + (hb ushr 6) % 2)
            val len = MOD * (3 + (hb ushr 10) % 4)
            val offN = ((hb ushr 14) % 10 - 5) * MOD * 2.2
            val along = ((hb ushr 20) % 6 - 3) * MOD * 3.0
            val cx = x0 + ZONE / 2 + cos(bandAngle) * along - sin(bandAngle) * offN
            val cy = y0 + ZONE / 2 + sin(bandAngle) * along + cos(bandAngle) * offN
            val halfDiag = kotlin.math.hypot(width, len) / 2
            if (cx - halfDiag < x0 || cx + halfDiag > x1 || cy - halfDiag < y0 || cy + halfDiag > y1) continue
            slabs.add(Slab(cx, cy, len, width, bandAngle, fill))
        }

        return ZoneGeom(primary, loops, fills, lines, weights.toIntArray(), slabs, main, fill)
    }
}
