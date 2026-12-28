package world.core.shape

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * 世界 = 无限平面上由直线划出的域，线上有形状缺口。
 * 玩家是一个纯色块，能变成圆 / 方 / 三角；形状对上才能嵌进缺口。
 */
class ShapeField(
    val seed: Long = 20261227L
) {
    var px: Double = 60.0
        private set
    var py: Double = 40.0
        private set
    var vx: Double = 0.0
        private set
    var vy: Double = 0.0
        private set
    var heading: Double = 0.0
        private set

    var shape: SShape = SShape.CIRCLE
        private set
    /** 是否已经升维：升维后是球 / 立方 / 棱锥，任何形状的缺口都能进，但要多花一格能量。 */
    var solid: Boolean = false
        private set
    var morph: Double = 1.0

    /** 形状不对被顶回来的次数，渲染层据此给反馈。 */
    var rejected: Int = 0
        private set
    /** 撞到三维凹槽但还没升维的次数。 */
    var needSolid: Int = 0
        private set
    /** 能量不足被挡回来的次数。 */
    var starved: Int = 0
        private set

    var score: Int = 0
        private set
    var fitted: Int = 0
        private set

    val bursts = ArrayList<Burst>()

    /** 三种形状各自的能量，嵌入要花掉一格。 */
    val energy = intArrayOf(2, 2, 2)
    private val absorbed = HashMap<Long, Double>()   // 线灵 id → 重新出现的时间
    private var clock = 0.0
    var cutscene: Cutscene? = null
        private set
    val sockets = HashMap<Long, Socket?>()
    /** 被玩家嵌入改写过的块：key → 改写次数。 */
    val mutation = HashMap<Long, Int>()
    /** 每块最后一次被改写的时间，用来算传导的衰减。 */
    private val mutatedAt = HashMap<Long, Double>()
    private val socketsByZone = HashMap<Long, List<Socket>>()

    /** 玩家碰撞半径（世界单位）。 */
    val radius: Double get() = 12.0

    fun restore(x: Double, y: Double, s: SShape, score: Int, fitted: Int) {
        px = x; py = y; shape = s
        this.score = score
        this.fitted = fitted
    }

    /** 在玩家所在位置手动触发一次过场（调试/试看）。 */
    fun triggerCutscene() {
        val z = zoneAt(px, py)
        cutscene = Cutscene(px, py, shape, z.main, z.kind)
    }

    fun zoneAt(x: Double, y: Double): ZoneGeom {
        val zx = Math.floor(x / FieldGeom.ZONE).toInt()
        val zy = Math.floor(y / FieldGeom.ZONE).toInt()
        val dx = Math.floorDiv(zx, 3)
        val dy = Math.floorDiv(zy, 3)
        val (cnt, dom) = districtState(dx, dy)
        return FieldGeom.of(
            zx, zy, seed, mutationOf(zx, zy), biasOf(zx, zy), clock,
            if (cnt >= 3) dom else -1
        )
    }

    /** 邻块被改写过，会把角度往自己这边带一点；改写刚发生时有“余波”，随时间衰减。 */
    fun biasOf(zx: Int, zy: Int): Double {
        var sum = 0.0
        for (dy in -1..1) for (dx in -1..1) {
            if (dx == 0 && dy == 0) continue
            val nk = key(zx + dx, zy + dy)
            if ((mutation[nk] ?: 0) == 0) continue
            val when0 = mutatedAt[nk] ?: -100.0
            val age = (clock - when0).coerceAtLeast(0.0)
            val decay = Math.exp(-age / 6.0)
            sum += 0.05 + 0.10 * decay
        }
        return sum
    }

    fun mutationOf(zx: Int, zy: Int): Int = mutation[key(zx, zy)] ?: 0

    /** 玩家嵌入后改写这一块的构筑，改什么由形状决定。 */
    fun mutateAt(zx: Int, zy: Int, shape: SShape) {
        val k = key(zx, zy)
        mutation[k] = Mut.add(mutation[k] ?: 0, shape)
        mutatedAt[k] = clock
        socketsByZone.remove(k xor 0x5DEECE66DL)
        sockets.remove(k)
    }

    /** 距离上一次改写多久了（秒）；从没改过返回一个很大的数。 */
    fun ageOf(zx: Int, zy: Int): Double = clock - (mutatedAt[key(zx, zy)] ?: -999.0)

    /** 大区：3×3 块。被改写够多就会“成区”。 */
    fun districtOf(x: Double, y: Double): Pair<Int, Int> =
        Pair(Math.floorDiv(cellOf(x), 3), Math.floorDiv(cellOf(y), 3))

    /** 一个区里被改写的块数，以及主导类型（0 圆 1 方 2 三角 3 立体）。 */
    fun districtState(dx: Int, dy: Int): Pair<Int, Int> {
        var count = 0
        var c = 0; var s = 0; var t = 0; var sol = 0
        for (j in 0 until 3) for (i in 0 until 3) {
            val k = key(dx * 3 + i, dy * 3 + j)
            val m = mutation[k] ?: 0
            if (m == 0) continue
            count++
            c += Mut.circle(m); s += Mut.square(m); t += Mut.triangle(m); sol += Mut.solid(m)
        }
        val dom = when {
            count == 0 -> 0
            sol > 0 -> 3
            t >= c && t >= s -> 2
            s >= c -> 1
            else -> 0
        }
        return Pair(count, dom)
    }

    fun cellOf(x: Double): Int = Math.floor(x / FieldGeom.ZONE).toInt()

    fun setShape(s: SShape) {
        if (s == shape) return
        shape = s
        morph = 0.0
    }

    /** 升维要攒够能量；降维随时可以。 */
    fun upgrade(): Boolean {
        if (solid) return false
        if (energy.sum() < 3) return false
        solid = true
        morph = 0.0
        return true
    }

    fun downgrade(): Boolean {
        if (!solid) return false
        solid = false
        morph = 0.0
        return true
    }

    /** 这次嵌入要花几格能量：立方（方升维）只要 1 格。 */
    fun fitCost(): Int = when {
        !solid -> 1
        shape == SShape.SQUARE -> 1
        else -> 2
    }

    /** 球（圆升维）滚得更快，吸得更宽。 */
    private fun speedCap(): Double = if (solid && shape == SShape.CIRCLE) 196.0 else 168.0
    private fun absorbReach(): Double = if (solid && shape == SShape.CIRCLE) radius + 18.0 else radius + 8.0

    fun dash() {
        val sp = hypot(vx, vy)
        val dx = if (sp > 1.0) vx / sp else cos(heading)
        val dy = if (sp > 1.0) vy / sp else sin(heading)
        val push = if (solid && shape == SShape.TRIANGLE) 400.0 else 260.0
        vx += dx * push
        vy += dy * push
    }

    fun update(dt: Double, ix: Double, iy: Double, realDt: Double = dt) {
        val step = dt.coerceIn(0.0, 0.05)
        clock += realDt.coerceIn(0.0, 0.05)
        morph = (morph + step * 5.0).coerceAtMost(1.0)

        val accel = 300.0
        vx += ix * accel * step
        vy += iy * accel * step
        val damp = Math.exp(-6.2 * step)
        vx *= damp; vy *= damp
        val sp = hypot(vx, vy)
        val cap = speedCap()
        if (sp > cap) { vx = vx / sp * cap; vy = vy / sp * cap }
        px += vx * step
        py += vy * step
        if (sp > 2.0) heading = Math.atan2(vy, vx)

        // 缺口：对上就嵌进去，对不上弹开
        for (s in socketsNear(px, py)) {
            if (s.filled) continue
            val d = hypot(px - s.x, py - s.y)
            if (d < s.r * 0.95) {
                val dimensionOk = if (s.threeD) solid else !solid
                if (!dimensionOk) {
                    needSolid++
                    val nx = (px - s.x) / (d + 1e-6)
                    val ny = (py - s.y) / (d + 1e-6)
                    px = s.x + nx * (s.r * 1.6)
                    py = s.y + ny * (s.r * 1.6)
                    s.flash = 0.9
                    continue
                }
                if (solid || s.shape == shape) {
                    if (energy[s.shape.ordinal] <= 0 || energy.sum() < fitCost()) {
                        // 没能量：被顶回去，闪一下，但不消耗
                        val nx = (px - s.x) / (d + 1e-6)
                        val ny = (py - s.y) / (d + 1e-6)
                        px = s.x + nx * (s.r * 1.6)
                        py = s.y + ny * (s.r * 1.6)
                        vx = nx * 40.0
                        vy = ny * 40.0
                        s.flash = 0.9
                        starved++
                        continue
                    }
                    energy[s.shape.ordinal] = (energy[s.shape.ordinal] - fitCost()).coerceAtLeast(0)
                    s.filled = true
                    s.flash = 1.0
                    fitted++
                    score += 100
                    mutateAt(cellOf(s.x), cellOf(s.y), s.shape)
                    if (s.threeD) {
                        val kk = key(cellOf(s.x), cellOf(s.y))
                        mutation[kk] = Mut.addSolid(mutation[kk] ?: 0)
                        mutatedAt[kk] = clock
                    }
                    bursts.add(Burst(s.x, s.y, s.color, s.shape))
                    cutscene = Cutscene(s.x, s.y, s.shape, s.color, zoneAt(s.x, s.y).kind)
                } else {
                    // 形状不对：被顶回去，并闪红提示
                    val nx = (px - s.x) / (d + 1e-6)
                    val ny = (py - s.y) / (d + 1e-6)
                    px = s.x + nx * (s.r * 1.6)
                    py = s.y + ny * (s.r * 1.6)
                    vx = nx * 26.0
                    vy = ny * 26.0
                    s.flash = 0.8
                    rejected++
                }
            }
        }

        // 碰到线灵就吸收
        for (sp in spiritsNear(px, py, 260.0)) {
            if (hypot(px - sp.x, py - sp.y) < absorbReach()) absorb(sp)
        }

        cutscene?.let {
            it.update(realDt.coerceIn(0.0, 0.05))
            if (!it.alive) cutscene = null
        }

        val it = bursts.iterator()
        while (it.hasNext()) {
            val b = it.next()
            b.t += step * 1.6
            if (!b.alive) it.remove()
        }
    }

    fun socketsNear(x: Double, y: Double): List<Socket> {
        val out = ArrayList<Socket>(4)
        val zx = Math.floor(x / FieldGeom.ZONE).toInt()
        val zy = Math.floor(y / FieldGeom.ZONE).toInt()
        for (dy in -1..1) for (dx in -1..1) {
            out.addAll(socketsFor(zx + dx, zy + dy))
        }
        return out
    }

    /**
     * 每个域最多一处缺口，而且一定落在该域的一条族线上，
     * 位置避开色带——否则会和色块叠成一团。
     */
    fun socketIn(zx: Int, zy: Int): Socket? = socketsFor(zx, zy).firstOrNull()

    /** 每个构筑两处缺口：都落在它的长线上，位置沿线取。 */
    fun socketsFor(zx: Int, zy: Int): List<Socket> {
        val k = key(zx, zy) xor 0x5DEECE66DL
        socketsByZone[k]?.let { return it }
        val geom = FieldGeom.of(zx, zy, seed)
        val out = ArrayList<Socket>(2)
        if (geom.lines.isEmpty()) { socketsByZone[k] = out; return out }
        for (i in 0 until 2) {
            val h = hashOf(zx, zy, i.toLong())
            if (i == 1 && (h ushr 5) % 3 == 0L) continue
            val seg = geom.lines[((h ushr 7) % geom.lines.size).toInt()]
            val t = 0.32 + ((h ushr 15) % 40) / 100.0
            val x = seg.x0 + (seg.x1 - seg.x0) * t
            val y = seg.y0 + (seg.y1 - seg.y0) * t
            val s = SShape.entries[((h ushr 25) % 3).toInt()]
            val sock = Socket(x, y, s, 21.0, geom.main)
            out.add(sock)
        }
        // 三维凹槽：开在母题中心，只有升维之后进得去
        val h3 = hashOf(zx, zy, 3L)
        if (geom.motifR > 0.0 && (h3 ushr 6) % 2 == 0L) {
            val sx3 = Socket(geom.motifX, geom.motifY, SShape.CIRCLE, geom.motifR * 0.42, geom.main)
            sx3.threeD = true
            out.add(sx3)
        }
        socketsByZone[k] = out
        return out
    }

    /** 视野附近的线灵。位置按时间算，不保存状态。 */
    fun spiritsNear(x: Double, y: Double, reach: Double = 900.0): List<Spirit> {
        val out = ArrayList<Spirit>(16)
        val z0x = Math.floor((x - reach) / FieldGeom.ZONE).toInt()
        val z1x = Math.floor((x + reach) / FieldGeom.ZONE).toInt()
        val z0y = Math.floor((y - reach) / FieldGeom.ZONE).toInt()
        val z1y = Math.floor((y + reach) / FieldGeom.ZONE).toInt()
        for (zy in z0y..z1y) for (zx in z0x..z1x) {
            val geom = FieldGeom.of(zx, zy, seed, mutationOf(zx, zy), biasOf(zx, zy), clock)
            if (geom.lines.isEmpty()) continue
            // 被改写过的块：线灵会绕着母题转（记忆）
            val mut = mutationOf(zx, zy)
            if (Mut.any(mut) && geom.motifR > 0.0) {
                val hb = hashOf(zx, zy, 91L)
                val count = 2 + Mut.circle(mut) + Mut.square(mut) + Mut.triangle(mut) + Mut.solid(mut)
                for (k in 0 until count.coerceAtMost(6)) {
                    val hid = hashOf(zx * 71 + k, zy * 29, 97L)
                    if (absorbed[hid] != null && clock < absorbed[hid]!!) continue
                    val speed = 0.35 + (hid ushr 5 and 0xF) * 0.03
                    val a = clock * speed + (hid ushr 12) % 628 / 100.0
                    val rad = geom.motifR * (1.25 + (k % 3) * 0.28)
                    val ox = geom.motifX + cos(a) * rad
                    val oy = geom.motifY + sin(a) * rad
                    if (ox < x - reach || ox > x + reach || oy < y - reach || oy > y + reach) continue
                    val dom = when {
                        Mut.solid(mut) > 0 -> SShape.SQUARE
                        Mut.triangle(mut) >= Mut.circle(mut) && Mut.triangle(mut) >= Mut.square(mut) -> SShape.TRIANGLE
                        Mut.square(mut) >= Mut.circle(mut) -> SShape.SQUARE
                        else -> SShape.CIRCLE
                    }
                    out.add(Spirit(hid, ox, oy, dom, geom.main, (a % 6.283) / 6.283, a + Math.PI / 2, 3))
                }
            }
            for ((i, seg) in geom.lines.withIndex()) {
                val per = 1 + ((hashOf(zx * 31 + i, zy, 7L) ushr 8) % 2).toInt()
                for (k in 0 until per) {
                    val hid = hashOf(zx * 97 + i * 7 + k, zy * 13, 13L)
                    val id = hid
                    val respawn = absorbed[id]
                    if (respawn != null && clock < respawn) continue
                    val phase = (hid ushr 20) and 0xFFFF
                    val speed = 0.035 + (hid ushr 4 and 0xF) * 0.004
                    var u = ((clock * speed + phase / 65536.0) % 1.0)
                    if (kindOf(hid) == 1) u = 1.0 - u
                    if (kindOf(hid) == 2) u = 0.5 + 0.5 * sin(clock * 0.35 + phase * 0.01)
                    val sx = seg.x0 + (seg.x1 - seg.x0) * u
                    val sy = seg.y0 + (seg.y1 - seg.y0) * u
                    if (sx < x - reach || sx > x + reach || sy < y - reach || sy > y + reach) continue
                    val kind = ((hid ushr 36) % 3).toInt()
                    val sh = SShape.entries[kind]
                    out.add(
                        Spirit(id, sx, sy, sh, geom.main, u,
                            Math.atan2(seg.y1 - seg.y0, seg.x1 - seg.x0), kind)
                    )
                }
            }
        }
        return out
    }

    /** 吸收一只线灵：加一格对应形状的能量，并让它 6 秒后重新出现。 */
    fun absorb(s: Spirit, now: Double = clock) {
        absorbed[s.id] = now + 6.0
        val i = s.shape.ordinal
        if (energy[i] < 5) energy[i]++
        bursts.add(Burst(s.x, s.y, s.color, s.shape))
    }

    fun clockNow(): Double = clock

    private fun kindOf(hid: Long): Int = ((hid ushr 36) % 3).toInt()

    private fun hashOf(zx: Int, zy: Int, salt: Long): Long {
        var h = seed xor (zx * 0x9E3779B97F4A7C15uL.toLong()) xor (zy * 0xC2B2AE3D27D4EB4FuL.toLong()) xor (salt * 0xD6E8FEB86659FD93uL.toLong())
        h = h xor (h ushr 30); h *= 0xBF58476D1CE4E5B9uL.toLong()
        h = h xor (h ushr 27); h *= 0x94D049BB133111EBuL.toLong()
        h = h xor (h ushr 31)
        return h
    }

    private fun key(gx: Int, gy: Int): Long =
        (gx.toLong() shl 32) xor (gy.toLong() and 0xFFFFFFFFL)

    companion object {
        /** 区的名字：两个汉字，由大区坐标定。 */
        fun districtName(dx: Int, dy: Int, seed: Long): String {
            val a = "弦砂弧纹棱镜浮隙川折环屿".toCharArray()
            val b = "区域带野庭场环".toCharArray()
            val h = (dx * 73856093) xor (dy * 19349663) xor seed.toInt()
            val i = (h ushr 3).mod(a.size)
            val j = (h ushr 11).mod(b.size)
            return "${a[i]}${b[j]}"
        }
    }
}
