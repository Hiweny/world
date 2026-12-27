package world.core.world

import world.core.Palette

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 世界生成器。
 *
 * 关键不是"随机"，而是"构图"：每个区块由 1~2 组几何母题组成，
 * 母题之间留大块黑，线只走长直线、同心弧、正多边与正交晶格。
 * 母题是五种，靠区块的低频噪声选择，于是几百格之外才换一种气质。
 */
object Gen {

    private val ACCENTS = longArrayOf(
        Palette.YELLOW.toLong(), Palette.GREEN.toLong(),
        Palette.INK.toLong(), Palette.RED.toLong(),
        Palette.YELLOW.toLong(), Palette.GREEN.toLong()
    )

    fun build(cx: Int, cy: Int, seed: Long): Chunk {
        val chunk = Chunk(cx, cy)
        val rng = Hr(hash2(cx, cy, seed))
        val regime = (hash2(cx / 3, cy / 3, seed * 31 + 7) ushr 8).toInt().let { (it % 97 + 97) % 97 }
        val accent = ACCENTS[((cx * 7 + cy * 13) % ACCENTS.size + ACCENTS.size) % ACCENTS.size]
        val raw = ((cx * 2 + cy * 3 + regime) % 9 + 9) % 9
        // 0..8 映射到五种母题，环只占两档，桁架/长弦/晶格占多数
        val style = when (raw) {
            0, 1 -> 1   // 桁架
            2, 3 -> 4   // 长弦
            4, 5 -> 2   // 晶格
            6 -> 3      // 同心环
            7 -> 0      // 弧扇
            else -> 4
        }

        // 一块只有一个主母题：大形状、留大黑，构图才立得住
        val center = Vec2(
            chunk.originX + rng.range(0.38, 0.62) * Chunk.SIZE,
            chunk.originY + rng.range(0.36, 0.64) * Chunk.SIZE
        )
        motif(chunk, style, center, rng.range(1.15, 1.45), accent, rng)

        // 全局长线：由世界坐标直接决定，所以相邻区块的线会在边界处自然接上，
        // 世界看起来是一整片连续的线场，而不是一格一格的岛。
        for (k in 0 until 2) {
            val baseY = k * Chunk.SIZE / 2.0 + ((cx * 17 + k * 29) % 11) * 1.7
            val slope = 0.06 * (((cx + k) % 5) - 2)
            var prev = Vec2(chunk.originX - 6, baseY + slope * (chunk.originX - 6 - chunk.originX))
            var xStep = chunk.originX - 6
            while (xStep < chunk.originX + Chunk.SIZE + 6) {
                xStep += 12.0
                val ny = baseY + slope * (xStep - chunk.originX) + kotlin.math.sin(xStep * 0.02 + k) * 1.2
                val next = Vec2(xStep, ny)
                chunk.line(prev, next, Palette.INK.toLong(), 12)
                prev = next
            }
        }

        // 一块里再放一个小母题，错开位置：密度上来，但黑仍然占大头
        val smallCenter = Vec2(
            chunk.originX + (if (center.x - chunk.originX > Chunk.SIZE / 2) rng.range(0.12, 0.3) else rng.range(0.7, 0.88)) * Chunk.SIZE,
            chunk.originY + (if (center.y - chunk.originY > Chunk.SIZE / 2) rng.range(0.12, 0.3) else rng.range(0.7, 0.88)) * Chunk.SIZE
        )
        val accent2 = ACCENTS[(((cx * 7 + cy * 13) + 3) % ACCENTS.size + ACCENTS.size) % ACCENTS.size]
        // 小尺度的“强调线组”：几根平行短线，给大构图做注脚
        val barAngle = rng.range(-0.4, 0.4) + if (rng.chance(0.5)) PI / 2 else 0.0
        val barDir = Vec2.fromAngle(barAngle)
        val barNormal = Vec2.fromAngle(barAngle + PI / 2)
        val bars = 3 + rng.nextInt(3)
        for (b in 0 until bars) {
            val off = barNormal * ((b - bars / 2.0) * 3.4)
            val len = rng.range(8.0, 18.0)
            chunk.line(smallCenter + off - barDir * (len / 2), smallCenter + off + barDir * (len / 2), accent2, 26, 1.2f)
        }

        // 张出去的骨架线：把这一块和邻块连起来，世界因此是一条连续的线界
        val outCount = 2 + rng.nextInt(2)
        for (k in 0 until outCount) {
            val a = rng.range(0.0, 2.0 * PI)
            val from = center + Vec2.fromAngle(a) * rng.range(24.0, 34.0)
            val far = center + Vec2.fromAngle(a + rng.range(-0.4, 0.4)) * Chunk.SIZE.toDouble() * 0.95
            chunk.line(from, far, Palette.INK.toLong(), 13)
        }

        // 远景大弧：每 4x4 块出现一次，给世界尺度感与纵深
        if (cx % 2 == 0 && cy % 2 == 0) {
            val far = Vec2(chunk.originX + Chunk.SIZE * 0.5, chunk.originY + Chunk.SIZE * 0.5)
            for (r in doubleArrayOf(150.0, 210.0, 275.0)) {
                var prev = far + Vec2(r, 0.0)
                var k = 1
                while (k <= 40) {
                    val a = k * 2.0 * PI / 40.0
                    val pt = far + Vec2(cos(a) * r, sin(a) * r)
                    chunk.segs.add(Seg(prev.x, prev.y, pt.x, pt.y, Palette.FROST.toLong(), 9, 1f, 1.0))
                    prev = pt
                    k++
                }
            }
        }

        // 规则核放在节点密集处：保证它确实能影响周围几何，而不是空转
        val coreAt = if (chunk.notes.size >= 3) {
            val a = chunk.notes[0].anchor
            val b = chunk.notes[1].anchor
            val c = chunk.notes[2].anchor
            Vec2((a.x + b.x + c.x) / 3.0, (a.y + b.y + c.y) / 3.0)
        } else {
            center
        }
        chunk.cores.add(
            Core(0, coreAt, RuleKind.entries[rng.nextInt(5)], radius = rng.range(24.0, 30.0))
        )
        return chunk
    }

    /** 把相对坐标（0..1）落到区块内。 */
    private fun Chunk.p(fx: Double, fy: Double) =
        Vec2(originX + fx * Chunk.SIZE, originY + fy * Chunk.SIZE)

    private fun Chunk.line(
        a: Vec2, b: Vec2, rgb: Long, alpha: Int, width: Float = 1f, z: Double = 0.0
    ) {
        if (a.distanceTo(b) < 0.8) return
        segs.add(Seg(a.x, a.y, b.x, b.y, rgb, (alpha * 2.1).toInt().coerceAtMost(235), width, z))
    }

    private fun Chunk.note(
        at: Vec2, angle: Double, length: Double, rgb: Long, rule: RuleKind,
        rng: Hr, guide: Vec2, awake: Boolean
    ) {
        if (notes.size >= 16) return
        notes.add(
            Note(
                id = notes.size,
                anchor = at,
                angle = angle,
                length = length,
                thickness = rng.range(0.55, 0.95),
                rgb = rgb,
                rule = rule,
                phase = rng.range(0.0, 2.0 * PI),
                guide = guide,
                travel = rng.range(6.0, 16.0),
                orbitRadius = rng.range(3.0, 7.5),
                awake = awake
            )
        )
    }

    private fun motif(
        chunk: Chunk,
        style: Int,
        c: Vec2,
        scale: Double,
        accent: Long,
        rng: Hr
    ) {
        when (style) {
            0 -> arcFan(chunk, c, scale, accent, rng)
            1 -> truss(chunk, c, scale, accent, rng)
            2 -> lattice(chunk, c, scale, accent, rng)
            3 -> rings(chunk, c, scale, accent, rng)
            else -> chordBand(chunk, c, scale, accent, rng)
        }
    }

    // ---------------------------------------------------------------- 母题

    /** 弧扇：同心弧 + 辐射线。世界里最"建筑"的一组。 */
    private fun arcFan(chunk: Chunk, c: Vec2, s: Double, accent: Long, rng: Hr) {
        val baseAngle = rng.range(0.0, 2.0 * PI)
        val spread = rng.range(0.9, 1.9)
        val radii = doubleArrayOf(11.0 * s, 19.0 * s, 29.0 * s)
        val steps = 14

        for ((i, r) in radii.withIndex()) {
            var prev: Vec2? = null
            for (k in 0..steps) {
                val a = baseAngle + spread * k / steps
                val pt = c + Vec2.fromAngle(a) * r
                prev?.let {
                    chunk.line(
                        it, pt,
                        if (i == 2) accent else Palette.INK.toLong(),
                        if (i == 2) 92 else 22,
                        if (i == 2) 1.9f else 1f
                    )
                }
                prev = pt
            }
        }

        // 辐射骨
        val ribs = rng.nextInt(2) + 3
        for (k in 0 until ribs) {
            val a = baseAngle + spread * (k + 0.5) / ribs
            chunk.line(
                c + Vec2.fromAngle(a) * radii[0],
                c + Vec2.fromAngle(a) * radii[2],
                Palette.INK.toLong(), 16
            )
        }
        chunk.polys.add(
            Poly(
                doubleArrayOf(c.x, c.y, c.x + cos(baseAngle) * radii[0], c.y + sin(baseAngle) * radii[0],
                    c.x + cos(baseAngle + spread) * radii[0], c.y + sin(baseAngle + spread) * radii[0]),
                accent, 16
            )
        )

        // note 沿最外弧排布，是一条真正的"谱面线"
        val noteCount = 3 + rng.nextInt(3)
        val awake = rng.chance(0.55)
        for (k in 0 until noteCount) {
            val a = baseAngle + spread * (k + 0.5) / noteCount
            val pt = c + Vec2.fromAngle(a) * radii[2]
            chunk.note(
                pt + Vec2.fromAngle(a) * 2.6, a, rng.range(3.6, 5.2),
                if (k == 0) Palette.RED.toLong() else accent,
                if (k == 0) RuleKind.RELAY else RuleKind.BREATHE,
                rng, Vec2.fromAngle(a + PI / 2), awake
            )
        }
    }

    /** 桁架：长弦 + 竖肋 + 斜撑，三角形是它的骨。 */
    private fun truss(chunk: Chunk, c: Vec2, s: Double, accent: Long, rng: Hr) {
        val angle = rng.range(-0.5, 0.5) + if (rng.chance(0.5)) 0.0 else PI / 2
        val dir = Vec2.fromAngle(angle)
        val normal = Vec2.fromAngle(angle + PI / 2)
        val span = rng.range(30.0, 44.0) * s
        val a = c - dir * (span / 2)
        val b = c + dir * (span / 2)
        chunk.line(a, b, Palette.INK.toLong(), 30, 1.2f)

        val ribs = 4 + rng.nextInt(3)
        val topA = a + normal * rng.range(9.0, 14.0)
        val topB = b + normal * rng.range(6.0, 12.0)
        var prevTop: Vec2? = null
        var prevBottom: Vec2? = null
        for (k in 0..ribs) {
            val f = k.toDouble() / ribs
            val bottom = a + (b - a) * f
            val top = topA + (topB - topA) * f
            chunk.line(bottom, top, Palette.INK.toLong(), 18)
            if (prevTop != null && prevBottom != null) {
                chunk.line(prevBottom, top, accent, 15)
                if (k % 2 == 0) chunk.polys.add(
                    Poly(
                        doubleArrayOf(prevBottom.x, prevBottom.y, prevTop.x, prevTop.y, bottom.x, bottom.y),
                        accent, 7
                    )
                )
            }
            prevTop = top
            prevBottom = bottom
        }
        chunk.line(topA, topB, accent, 95, 1.9f)

        val noteCount = 3 + rng.nextInt(3)
        val awake = rng.chance(0.6)
        for (k in 0 until noteCount) {
            val f = (k + 0.5) / noteCount
            val at = topA + (topB - topA) * f
            chunk.note(
                at, angle, rng.range(4.0, 6.0), accent,
                if (k == noteCount - 1) RuleKind.TRAVEL else RuleKind.BREATHE,
                rng, dir, awake
            )
        }
    }

    /** 晶格：正交网格，部分格子被色块填满。 */
    private fun lattice(chunk: Chunk, c: Vec2, s: Double, accent: Long, rng: Hr) {
        val angle = rng.range(0.0, PI / 2)
        val dir = Vec2.fromAngle(angle)
        val normal = Vec2.fromAngle(angle + PI / 2)
        val cell = rng.range(6.0, 8.5) * s
        val n = 4
        val half = cell * (n - 1) / 2

        for (i in 0 until n) {
            val p0 = c - dir * half + dir * (i * cell) - normal * half
            chunk.line(p0, p0 + normal * (cell * (n - 1)), Palette.INK.toLong(), 16)
        }
        for (j in 0 until n) {
            val p0 = c - normal * half + normal * (j * cell) - dir * half
            chunk.line(p0, p0 + dir * (cell * (n - 1)), Palette.INK.toLong(), 16)
        }

        repeat(3) {
            val i = rng.nextInt(n - 1)
            val j = rng.nextInt(n - 1)
            val p0 = c - dir * half + dir * (i * cell) - normal * half + normal * (j * cell)
            val p1 = p0 + dir * cell
            val p2 = p0 + dir * cell + normal * cell
            val p3 = p0 + normal * cell
            chunk.polys.add(
                Poly(doubleArrayOf(p0.x, p0.y, p1.x, p1.y, p2.x, p2.y, p3.x, p3.y), accent, 12)
            )
        }

        // 一条对角线：让晶格"偏"一下，不死板
        chunk.line(c - dir * half - normal * half, c + dir * half + normal * half, accent, 88, 1.7f)

        val noteCount = 3 + rng.nextInt(3)
        for (k in 0 until noteCount) {
            val i = rng.nextInt(n)
            val j = rng.nextInt(n)
            val at = c - dir * half + dir * (i * cell) - normal * half + normal * (j * cell)
            chunk.note(
                at, angle, rng.range(3.0, 4.4), accent,
                if (rng.chance(0.35)) RuleKind.ORBIT else RuleKind.BREATHE,
                rng, dir, rng.chance(0.5)
            )
        }
    }

    /** 环：同心圆 + 内接正多边。 */
    private fun rings(chunk: Chunk, c: Vec2, s: Double, accent: Long, rng: Hr) {
        val r1 = rng.range(9.0, 12.0) * s
        val r2 = rng.range(18.0, 24.0) * s
        circle(chunk, c, r1, Palette.INK.toLong(), 24)
        circle(chunk, c, r2, accent, 92, 1.9f)

        val sides = 3 + rng.nextInt(2)
        val rot = rng.range(0.0, 2.0 * PI)
        var prev: Vec2? = null
        var first: Vec2? = null
        for (k in 0..sides) {
            val a = rot + k * 2.0 * PI / sides
            val pt = c + Vec2.fromAngle(a) * r1
            if (first == null) first = pt
            prev?.let { chunk.line(it, pt, accent, 40, 1.1f) }
            prev = pt
        }
        first?.let { f -> prev?.let { chunk.polys.add(Poly(doubleArrayOf(c.x, c.y, f.x, f.y, it.x, it.y), accent, 9)) } }

        for (k in 0 until 3) {
            val a = rot + k * 2.0 * PI / 3.0
            chunk.line(c, c + Vec2.fromAngle(a) * r2, Palette.INK.toLong(), 12)
        }

        val noteCount = 4 + rng.nextInt(3)
        for (k in 0 until noteCount) {
            val a = rot + k * 2.0 * PI / noteCount
            chunk.note(
                c + Vec2.fromAngle(a) * r2, a + PI / 2, rng.range(3.4, 5.0), accent,
                RuleKind.ORBIT, rng, Vec2.fromAngle(a + PI / 2), rng.chance(0.65)
            )
        }
    }

    /** 长弦：三条平行的长线，中间用斜线连起来，像一张拉开的弓。 */
    private fun chordBand(chunk: Chunk, c: Vec2, s: Double, accent: Long, rng: Hr) {
        val angle = rng.range(-0.35, 0.35)
        val dir = Vec2.fromAngle(angle)
        val normal = Vec2.fromAngle(angle + PI / 2)
        val span = rng.range(36.0, 50.0) * s
        val gap = rng.range(7.0, 10.0)

        for (k in -1..1) {
            val offset = normal * (gap * k)
            val a = c + offset - dir * (span / 2)
            val b = c + offset + dir * (span / 2)
            chunk.line(a, b, if (k == 0) accent else Palette.INK.toLong(), if (k == 0) 92 else 18, if (k == 0) 1.9f else 1f)
        }
        for (k in 0..4) {
            val f = k / 4.0
            val top = c - normal * gap + dir * (span * (f - 0.5))
            val bottom = c + normal * gap + dir * (span * (f - 0.5) + span * 0.06)
            chunk.line(top, bottom, accent, 22)
        }

        val noteCount = 3 + rng.nextInt(3)
        for (k in 0 until noteCount) {
            val f = (k + 0.5) / noteCount
            chunk.note(
                c + dir * (span * (f - 0.5)), angle, rng.range(5.0, 7.0), accent,
                RuleKind.TRAVEL, rng, dir, rng.chance(0.55)
            )
        }
    }

    private fun circle(chunk: Chunk, c: Vec2, r: Double, rgb: Long, alpha: Int, width: Float = 1f) {
        val steps = 26
        var prev = c + Vec2(r, 0.0)
        for (k in 1..steps) {
            val a = k * 2.0 * PI / steps
            val pt = c + Vec2(cos(a) * r, sin(a) * r)
            chunk.line(prev, pt, rgb, alpha, width)
            prev = pt
        }
    }
}