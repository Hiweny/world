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
    var morph: Double = 1.0

    /** 形状不对被顶回来的次数，渲染层据此给反馈。 */
    var rejected: Int = 0
        private set

    var score: Int = 0
        private set
    var fitted: Int = 0
        private set

    val bursts = ArrayList<Burst>()
    var cutscene: Cutscene? = null
        private set
    val sockets = HashMap<Long, Socket?>()
    private val socketsByZone = HashMap<Long, List<Socket>>()

    /** 玩家碰撞半径（世界单位）。 */
    val radius: Double get() = 9.0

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

    fun zoneAt(x: Double, y: Double): ZoneGeom =
        FieldGeom.of(
            Math.floor(x / FieldGeom.ZONE).toInt(),
            Math.floor(y / FieldGeom.ZONE).toInt(),
            seed
        )

    fun setShape(s: SShape) {
        if (s == shape) return
        shape = s
        morph = 0.0
    }

    fun dash() {
        val sp = hypot(vx, vy)
        val dx = if (sp > 1.0) vx / sp else cos(heading)
        val dy = if (sp > 1.0) vy / sp else sin(heading)
        vx += dx * 90.0
        vy += dy * 90.0
    }

    fun update(dt: Double, ix: Double, iy: Double, realDt: Double = dt) {
        val step = dt.coerceIn(0.0, 0.05)
        morph = (morph + step * 5.0).coerceAtMost(1.0)

        val accel = 120.0
        vx += ix * accel * step
        vy += iy * accel * step
        val damp = Math.exp(-5.5 * step)
        vx *= damp; vy *= damp
        val sp = hypot(vx, vy)
        val cap = 62.0
        if (sp > cap) { vx = vx / sp * cap; vy = vy / sp * cap }
        px += vx * step
        py += vy * step
        if (sp > 2.0) heading = Math.atan2(vy, vx)

        // 缺口：对上就嵌进去，对不上弹开
        for (s in socketsNear(px, py)) {
            if (s.filled) continue
            val d = hypot(px - s.x, py - s.y)
            if (d < s.r * 0.95) {
                if (s.shape == shape) {
                    s.filled = true
                    s.flash = 1.0
                    fitted++
                    score += 100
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

    /** 一个域里 2 处缺口，位置都在族线上，且避开域中心死角。 */
    fun socketsFor(zx: Int, zy: Int): List<Socket> {
        val k = key(zx, zy) xor 0x5DEECE66DL
        socketsByZone[k]?.let { return it }
        val geom = FieldGeom.of(zx, zy, seed)
        val angle = when (geom.kind) {
            0 -> 0.0
            1 -> Math.PI / 2
            2 -> Math.PI / 6
            else -> -Math.PI / 6
        }
        val spacing = when (geom.kind) {
            0 -> 46.0
            1 -> 52.0
            2 -> 40.0
            else -> 34.0
        }
        val ux = cos(angle); val uy = sin(angle)
        val nx = -uy; val ny = ux
        val cx = zx * FieldGeom.ZONE + FieldGeom.ZONE / 2
        val cy = zy * FieldGeom.ZONE + FieldGeom.ZONE / 2

        val out = ArrayList<Socket>(2)
        for (i in 0 until 2) {
            val h = hashOf(zx, zy, i.toLong())
            // 四分之一的域只放一处，留出空域
            if (i == 1 && (h ushr 5) % 4 == 0L) continue
            val s = SShape.entries[((h ushr 9) % 3).toInt()]
            val t = (if (i == 0) -0.22 else 0.24) * FieldGeom.ZONE + (((h ushr 13) % 9) - 4) * FieldGeom.MOD
            val rawN = (((h ushr 23) % 1000).toDouble() / 1000.0 - 0.5) * FieldGeom.ZONE * 0.62
            val offN = Math.round(rawN / spacing) * spacing
            val sock = Socket(cx + ux * t + nx * offN, cy + uy * t + ny * offN, s, 15.0, geom.main)
            sock.angle = angle
            out.add(sock)
        }
        socketsByZone[k] = out
        return out
    }

    private fun hashOf(zx: Int, zy: Int, salt: Long): Long {
        var h = seed xor (zx * 0x9E3779B97F4A7C15uL.toLong()) xor (zy * 0xC2B2AE3D27D4EB4FuL.toLong()) xor (salt * 0xD6E8FEB86659FD93uL.toLong())
        h = h xor (h ushr 30); h *= 0xBF58476D1CE4E5B9uL.toLong()
        h = h xor (h ushr 27); h *= 0x94D049BB133111EBuL.toLong()
        h = h xor (h ushr 31)
        return h
    }

    private fun key(gx: Int, gy: Int): Long =
        (gx.toLong() shl 32) xor (gy.toLong() and 0xFFFFFFFFL)

    companion object
}
