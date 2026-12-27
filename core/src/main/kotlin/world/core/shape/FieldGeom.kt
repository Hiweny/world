package world.core.shape

import world.core.Palette
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** 一条在世界坐标里的直线段。 */
class Seg(val x0: Double, val y0: Double, val x1: Double, val y1: Double)

/** 一块有厚度的色板（倾斜矩形）。 */
class Slab(val x: Double, val y: Double, val w: Double, val h: Double, val angle: Double, val color: Long)

/**
 * 一个域的几何：整套都是「画」出来的，不是撒出来的。
 *
 * 设计原则（照几何制图与平面构成来的）：
 * - 有模数：一切对齐到 26 的格。
 * - 有层级：结构线（域边）→ 主族线（域内平行线）→ 强调线（一条斜穿）→ 色带。
 * - 有终止：域内线不在空中断掉，而是正好撞在域边上，读起来是「作图」而不是「碎片」。
 * - 有留白：色带只占少数，且连续成条，不成撒点。
 */
class ZoneGeom(
    val kind: Int,
    val seams: List<Seg>,
    val lines: List<Seg>,
    val sub: List<Seg>,
    val accents: List<Seg>,
    val slabs: List<Slab>,
    val main: Long,
    val fill: Long
)

object FieldGeom {
    /** 域的边长。 */
    const val ZONE = 520.0
    /** 模数：所有东西对齐到这个格。 */
    const val MOD = 26.0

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

    /** 把一个矩形裁成一条沿方向 [angle]、法向偏移 [offset] 的线段。 */
    private fun clipLine(x0: Double, y0: Double, x1: Double, y1: Double, angle: Double, offset: Double): Seg? {
        val dx = cos(angle)
        val dy = sin(angle)
        val nx = -dy
        val ny = dx
        // 参数方程：p = base + t*d，base 在法向上偏移 offset
        val bx = nx * offset
        val by = ny * offset
        var tMin = -1e9
        var tMax = 1e9
        fun slab(p: Double, d: Double, lo: Double, hi: Double): Boolean {
            if (kotlin.math.abs(d) < 1e-9) return p in lo..hi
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

    fun of(zx: Int, zy: Int, seed: Long): ZoneGeom {
        val x0 = zx * ZONE
        val y0 = zy * ZONE
        val x1 = x0 + ZONE
        val y1 = y0 + ZONE

        val hKind = hash(zx, zy, seed, 11L)
        val kind = ((hKind ushr 12) % 4).toInt()

        // 每个域的族方向与间距：四种“版式”，彼此差别要一眼看得出来
        val angle: Double
        val spacing: Double
        when (kind) {
            0 -> { angle = 0.0; spacing = 46.0 }             // 横格
            1 -> { angle = PI / 2; spacing = 52.0 }          // 竖格
            2 -> { angle = PI / 6; spacing = 40.0 }          // 30° 斜格
            else -> { angle = -PI / 6; spacing = 34.0 }      // -30° 密斜格
        }

        val hColor = hash(zx, zy, seed, 23L)
        val main = PALETTE[((hColor ushr 8) % PALETTE.size).toInt()]
        var fill = PALETTE[((hColor ushr 17) % PALETTE.size).toInt()]
        if (fill == main) fill = PALETTE[((hColor ushr 26) % PALETTE.size).toInt()]

        // 结构线：域的边，四条整线（略微伸出，读作“作图边框”）
        val out = MOD
        val seams = listOf(
            Seg(x0 - out, y0, x1 + out, y0),
            Seg(x0 - out, y1, x1 + out, y1),
            Seg(x0, y0 - out, x0, y1 + out),
            Seg(x1, y0 - out, x1, y1 + out)
        )

        // 主族线：全部裁在域内，两端正好落在域边上
        val lines = ArrayList<Seg>()
        val normalMax = ZONE * 0.75
        var off = -normalMax
        while (off <= normalMax) {
            clipLine(x0, y0, x1, y1, angle, off)?.let { lines.add(it) }
            off += spacing
        }

        // 次级族：在横格/竖格里再补一组垂直的细线，形成“疏密”
        val sub = ArrayList<Seg>()
        run {
            val subAngle = angle + PI / 2
            var offSub = -normalMax
            val subSpacing = when (kind) {
                0 -> 138.0
                1 -> 156.0
                2 -> 160.0
                else -> 204.0
            }
            while (offSub <= normalMax) {
                clipLine(x0, y0, x1, y1, subAngle, offSub)?.let { sub.add(it) }
                offSub += subSpacing
            }
        }

        // 强调线：一条斜穿，打破平行
        val accents = ArrayList<Seg>()
        val hAccent = hash(zx, zy, seed, 37L)
        if ((hAccent ushr 3) % 3 != 0L) {
            val a = angle + PI / 3.0 + if ((hAccent ushr 7) % 2 == 0L) 0.0 else PI / 2.0
            clipLine(x0, y0, x1, y1, a, ((hAccent ushr 11) % 9 - 4) * MOD * 1.0)?.let { accents.add(it) }
        }

        // 色带：2~3 条，沿着族方向连续铺开，有厚度
        val slabs = ArrayList<Slab>()
        val bandCount = 2 + ((hash(zx, zy, seed, 41L) ushr 5) % 2).toInt()
        for (b in 0 until bandCount) {
            val hb = hash(zx, zy, seed, 53L + b)
            val bandAngle = angle
            val width = MOD * (2 + (hb ushr 6) % 2)          // 厚：2~3 个模数
            val len = MOD * (4 + (hb ushr 10) % 6)           // 长：4~9 个模数
            val offN = ((hb ushr 14) % 12 - 6) * MOD         // 法向位置
            val along = ((hb ushr 20) % 8 - 4) * MOD * 2.0   // 沿线位置
            val cx = x0 + ZONE / 2 + cos(bandAngle) * along - sin(bandAngle) * offN
            val cy = y0 + ZONE / 2 + sin(bandAngle) * along + cos(bandAngle) * offN
            // 完全落在域内才要，避免跨域出现“半块”
            val halfDiag = kotlin.math.hypot(width, len) / 2
            if (cx - halfDiag < x0 || cx + halfDiag > x1 || cy - halfDiag < y0 || cy + halfDiag > y1) continue
            slabs.add(Slab(cx, cy, len, width, bandAngle, fill))
        }
        if (slabs.isEmpty()) {
            slabs.add(Slab(x0 + ZONE * 0.5, y0 + ZONE * 0.5, MOD * 8, MOD * 4, angle, fill))
        }

        return ZoneGeom(kind, seams, lines, sub, accents, slabs, main, fill)
    }
}
