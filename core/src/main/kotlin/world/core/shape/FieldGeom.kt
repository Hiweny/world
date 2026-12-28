package world.core.shape

import world.core.Palette
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** 一条在世界坐标里的直线段。 */
class Seg(val x0: Double, val y0: Double, val x1: Double, val y1: Double)

/** 一块有厚度的色板（倾斜矩形）。 */
class Slab(val x: Double, val y: Double, val w: Double, val h: Double, val angle: Double, val color: Long)

/**
 * 世界不是一整张网格，而是一个个「构筑」。
 *
 * 每一格（900×900）里只有一组东西：两三条很长的斜线、一个闭合图形、一块带厚度的色板。
 * 其余全是黑的。线可以伸出格子，落在空地或别人的空地里，
 * 但它们彼此不成网格——没有哪两条是平行等距排开的。
 */
class ZoneGeom(
    val kind: Int,
    /** 母题中心与半径，用来放三维凹槽。 */
    val motifX: Double,
    val motifY: Double,
    val motifR: Double,
    /** 闭合折线（x,y 交替）。 */
    val loops: List<DoubleArray>,
    /** 闭合实心块。 */
    val fills: List<DoubleArray>,
    /** 长直线，不闭合，端点是刻意的。 */
    val lines: List<Seg>,
    val slabs: List<Slab>,
    val main: Long,
    val fill: Long
)

/** 三种形状改写三件不同的事：圆改角度、方改色板、三角改母题。 */
object Mut {
    fun circle(m: Int) = m and 0xF
    fun square(m: Int) = (m shr 4) and 0xF
    fun triangle(m: Int) = (m shr 8) and 0xF
    fun add(m: Int, s: SShape): Int = when (s) {
        SShape.CIRCLE -> m + 1
        SShape.SQUARE -> m + 16
        SShape.TRIANGLE -> m + 256
    }
    fun solid(m: Int) = (m shr 16) and 0xF
    fun addSolid(m: Int): Int = m + 65536
    fun any(m: Int) = m != 0
}

object FieldGeom {
    const val ZONE = 720.0
    const val MOD = 30.0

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

    private fun poly(cx: Double, cy: Double, n: Int, r: Double, rot: Double): DoubleArray {
        val a = DoubleArray(n * 2)
        for (k in 0 until n) {
            val t = rot + k * 2.0 * PI / n - PI / 2
            a[k * 2] = cx + cos(t) * r
            a[k * 2 + 1] = cy + sin(t) * r
        }
        return a
    }

    /**
     * @param mutate 这一块被玩家嵌入过几次。每嵌一次，构筑会转一个角度、多一条线、换一次颜色，
     *               永久留在世界上。
     */
    /** 三个倍频的平滑噪声：值域大约 [-1, 1]，相邻坐标连续。 */
    fun field(x: Double, y: Double, seed: Long, salt: Double): Double {
        val p = (seed % 1000) * 0.017 + salt
        return (
            sin(x * 0.0011 + p) * cos(y * 0.0013 - p * 1.7) * 0.6 +
                sin((x + y) * 0.0023 + p * 2.3) * 0.3 +
                sin(x * 0.0047 - y * 0.0041 + p * 3.1) * 0.1
            )
    }

    /** 把一条直线按区的性质揉成折线：0 弧、1 直角、2 折线。 */
    private fun deform(seg: Seg, kind: Int): List<Seg> {
        val dx = seg.x1 - seg.x0
        val dy = seg.y1 - seg.y0
        val len = kotlin.math.hypot(dx, dy)
        if (len < 1.0) return emptyList()
        val ux = dx / len
        val uy = dy / len
        val nx = -uy
        val ny = ux
        val steps = 14
        val amp = 26.0
        val out = ArrayList<Seg>(steps)
        var px = seg.x0
        var py = seg.y0
        for (i in 1..steps) {
            val t1 = i.toDouble() / steps
            val t0 = (i - 1).toDouble() / steps
            val w1 = when (kind) {
                0 -> sin(t1 * PI) * amp
                1 -> if ((t1 * 6).toInt() % 2 == 0) 0.0 else amp
                else -> ((t1 * 5) % 1.0 - 0.5) * amp * 2
            }
            val w0 = when (kind) {
                0 -> sin(t0 * PI) * amp
                1 -> if ((t0 * 6).toInt() % 2 == 0) 0.0 else amp
                else -> ((t0 * 5) % 1.0 - 0.5) * amp * 2
            }
            val x1 = seg.x0 + dx * t1 + nx * w1
            val y1 = seg.y0 + dy * t1 + ny * w1
            out.add(Seg(px, py, x1, y1))
            px = x1; py = y1
        }
        return out
    }

    fun of(zx: Int, zy: Int, seed: Long, mutate: Int = 0, bias: Double = 0.0, time: Double = 0.0, distKind: Int = -1): ZoneGeom {
        // 大区：每 3×3 块共享一套疏密，避免整张图一个样；有的区干脆是空地
        val dx = Math.floorDiv(zx, 3)
        val dy = Math.floorDiv(zy, 3)
        val hd = hash(dx, dy, seed, 5L)
        val gx = zx * ZONE + ZONE / 2
        val gy = zy * ZONE + ZONE / 2
        val fd = field(gx, gy, seed, 0.0)                     // 密度场
        val fa = field(gx, gy, seed, 11.0)                    // 走向场
        val density = 1.65 + fd * 0.30                        // 约 1.3 ~ 1.95
        val empty = fd < -0.95

        val h = hash(zx, zy, seed, 11L)
        val hc = hash(zx, zy, seed, 23L)
        var main = PALETTE[((hc ushr 8) % PALETTE.size).toInt()]
        var fill = PALETTE[((hc ushr 17) % PALETTE.size).toInt()]
        if (fill == main) fill = PALETTE[((hc ushr 26) % PALETTE.size).toInt()]
        // 被玩家改写过的块换成暖色，一眼认得出来
        if (Mut.any(mutate)) {
            main = if (mutate % 2 == 0) Palette.PINK.toLong() else Palette.PEACH.toLong()
            fill = if (mutate % 2 == 0) Palette.PEACH.toLong() else Palette.PINK.toLong()
        }

        val cx = zx * ZONE + ZONE / 2
        val cy = zy * ZONE + ZONE / 2
        // 构筑整体略微偏离格心，避免每格都长得一样居中
        val ox = (((h ushr 8) % 200).toDouble() / 200.0 - 0.5) * ZONE * 0.30
        val oy = (((h ushr 16) % 200).toDouble() / 200.0 - 0.5) * ZONE * 0.30
        val px = cx + ox
        val py = cy + oy

        if (empty && !Mut.any(mutate)) {
            return ZoneGeom(0, 0.0, 0.0, 0.0, emptyList(), emptyList(), emptyList(), emptyList(), main, fill)
        }

        // 角度：每格自己挑，互不平行，因此永远不会拼成网格；被嵌入过就转一个角度
        val baseAngle = fa * PI * 0.42 + ((h ushr 24) % 4) * PI / 12.0 + bias +
            Mut.circle(mutate) * PI / 18.0 + if (Mut.any(mutate)) sin(time * 0.12 + zx + zy) * 0.12 else 0.0
        val kinds = intArrayOf(2, 3, 3, 4, 4, 5)
        val lineCount = (kinds[((h ushr 32) % kinds.size).toInt()] * density).toInt().coerceAtLeast(4) + Mut.circle(mutate)
        val lines = ArrayList<Seg>(lineCount)
        for (k in 0 until lineCount) {
            val hk = hash(zx, zy, seed, 101L + k)
            val a = baseAngle + (k - lineCount / 2.0) * (PI / 7.0) + ((hk ushr 6) % 100 - 50) * 0.0016
            // 线要长到一定穿出屏幕，绝不可以在画面里断头
            val len = ZONE * (2.6 + (hk ushr 12) % 100 / 100.0)
            // 偏移：让线穿过构筑附近，而不是全部过同一点
            val off = ((hk ushr 20) % 100 - 50) * ZONE * 0.006
            val nx = -sin(a)
            val ny = cos(a)
            val mx = px + nx * off
            val my = py + ny * off
            lines.add(Seg(mx - cos(a) * len / 2, my - sin(a) * len / 2, mx + cos(a) * len / 2, my + sin(a) * len / 2))
        }

        // 闭合图形：一格一个母题，大小按格子的分量
        val loops = ArrayList<DoubleArray>()
        val fills = ArrayList<DoubleArray>()
        val r = ZONE * (0.07 + (fd * 0.5 + 0.5) * 0.10 + (h ushr 40) % 40 / 1000.0) *
            (1.0 + Mut.triangle(mutate) * 0.22)
        val motif = ((h ushr 44) % 3).toInt()
        // 符号：未改写是母题本身；被圆/方/三角改过，内芯换成对应记号；升过维，换成立方记号
        val cLevel = Mut.circle(mutate)
        val sLevel = Mut.square(mutate)
        val tLevel = Mut.triangle(mutate)
        val solidLevel = Mut.solid(mutate)
        if (Mut.any(mutate)) {
            loops.clear()
            fills.clear()
            val rr = r * 0.75
            when {
                solidLevel > 0 -> { loops.add(poly(px, py, 4, rr, PI / 4)); fills.add(poly(px, py, 4, rr * 0.45, PI / 4)) }
                cLevel >= sLevel && cLevel >= tLevel -> { loops.add(poly(px, py, 18, rr, 0.0)); fills.add(poly(px, py, 18, rr * 0.35, 0.0)) }
                sLevel >= tLevel -> { loops.add(poly(px, py, 4, rr, 0.0)); fills.add(poly(px, py, 4, rr * 0.42, 0.0)) }
                else -> { loops.add(poly(px, py, 3, rr, 0.0)); fills.add(poly(px, py, 3, rr * 0.42, 0.0)) }
            }
        }
        when (motif) {
            0 -> { loops.add(poly(px, py, 6, r, 0.0)); loops.add(poly(px, py, 6, r * 0.52, PI / 6)) ; fills.add(poly(px, py, 6, r * 0.24, 0.0)) }
            1 -> { loops.add(poly(px, py, 3, r, baseAngle)); loops.add(poly(px, py, 3, r * 0.58, baseAngle + PI)) ; fills.add(poly(px, py, 3, r * 0.22, baseAngle)) }
            else -> {
                loops.add(poly(px, py, 4, r, baseAngle + PI / 4))
                loops.add(poly(px, py, 4, r * 0.55, baseAngle))
                fills.add(poly(px, py, 4, r * 0.22, baseAngle + PI / 4))
            }
        }
        // 三角改写：每嵌一次多一圈同心的闭合线，母题越来越复杂
        for (k in 1..Mut.triangle(mutate).coerceAtMost(3)) {
            val n = if (motif == 1) 3 else if (motif == 0) 6 else 4
            loops.add(poly(px, py, n, r * (1.0 + k * 0.30), baseAngle + k * PI / 12.0))
        }

        // 色板：一块，带厚度，贴着构筑的一侧
        val slabs = ArrayList<Slab>()
        val hs = hash(zx, zy, seed, 71L)
        val sa = baseAngle + PI / 2
        val sx = px + cos(sa) * ZONE * (0.16 + (hs ushr 6) % 80 / 1000.0)
        val sy = py + sin(sa) * ZONE * (0.16 + (hs ushr 14) % 80 / 1000.0)
        val w = ZONE * (0.13 + (hs ushr 20) % 90 / 1000.0)
        val hgt = w * (0.28 + (hs ushr 28) % 40 / 100.0)
        slabs.add(Slab(sx, sy, w, hgt, baseAngle, fill))
        // 方改写：每嵌一次多一块板，叠成有层次的堆
        for (k in 1..Mut.square(mutate).coerceAtMost(3)) {
            slabs.add(
                Slab(
                    sx - cos(sa) * w * 0.55 * k, sy - sin(sa) * w * 0.55 * k,
                    w * (1.0 - k * 0.18), hgt * (1.0 - k * 0.12),
                    baseAngle + k * PI / 10.0, if (k % 2 == 0) main else fill
                )
            )
        }


        // 成区之后，区里的线会按区的性质走形：圆带弧、方带直角、三角带折
        if (distKind >= 0 && distKind < 3) {
            val shaped = ArrayList<Seg>(lines.size * 10)
            for (seg in lines) shaped.addAll(deform(seg, distKind))
            lines.clear()
            lines.addAll(shaped)
        }

        return ZoneGeom(((h ushr 48) % 3).toInt(), px, py, r, loops, fills, lines, slabs, main, fill)
    }
}
