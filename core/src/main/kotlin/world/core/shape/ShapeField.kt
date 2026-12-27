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

    var score: Int = 0
        private set
    var fitted: Int = 0
        private set

    val bursts = ArrayList<Burst>()
    var cutscene: Cutscene? = null
        private set
    val sockets = HashMap<Long, Socket>()

    /** 玩家碰撞半径（世界单位）。 */
    val radius: Double get() = 9.0

    fun restore(x: Double, y: Double, s: SShape, score: Int, fitted: Int) {
        px = x; py = y; shape = s
        this.score = score
        this.fitted = fitted
    }

    /** 在玩家所在位置手动触发一次过场（调试/试看）。 */
    fun triggerCutscene() {
        val z = Zones.at(px, py, seed)
        cutscene = Cutscene(px, py, shape, z.main, z.kind)
    }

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

    fun update(dt: Double, ix: Double, iy: Double) {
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
                    cutscene = Cutscene(
                        s.x, s.y, s.shape, s.color,
                        Zones.at(s.x, s.y, seed).kind
                    )
                } else {
                    // 形状不对：被顶回去，并闪红提示
                    val nx = (px - s.x) / (d + 1e-6)
                    val ny = (py - s.y) / (d + 1e-6)
                    px = s.x + nx * (s.r * 1.6)
                    py = s.y + ny * (s.r * 1.6)
                    vx = nx * 26.0
                    vy = ny * 26.0
                    s.flash = 0.8
                }
            }
        }

        cutscene?.let {
            it.update(step)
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
        val gx = Math.floor(x / GRID).toInt()
        val gy = Math.floor(y / GRID).toInt()
        for (dy in -1..1) for (dx in -1..1) {
            socketAt(gx + dx, gy + dy)?.let { out.add(it) }
        }
        return out
    }

    /** 每个 110×110 的格子里，有一处缺口，位置与形状都由种子决定。 */
    fun socketAt(gx: Int, gy: Int): Socket? {
        val key = key(gx, gy)
        sockets[key]?.let { return it }
        var h = seed xor (gx * 0x9E3779B97F4A7C15uL.toLong()) xor (gy * 0xC2B2AE3D27D4EB4FuL.toLong())
        h = h xor (h ushr 30); h *= 0xBF58476D1CE4E5B9uL.toLong(); h = h xor (h ushr 27)
        // 12% 的格子没有缺口，留白
        if ((h and 3L) == 0L) return null
        val ox = ((h ushr 8) and 0xFFFF).toDouble() / 0xFFFF
        val oy = ((h ushr 24) and 0xFFFF).toDouble() / 0xFFFF
        val s = SShape.entries[((h ushr 40) % 3).toInt()]
        val zone = Zones.at(gx * GRID, gy * GRID, seed)
        // 缺口必须落在线 上，才像“线被切出一个槽”
        var sx = gx * GRID + 26 + ox * (GRID - 52)
        var sy = gy * GRID + 26 + oy * (GRID - 52)
        if (zone.kind == 0 || zone.kind == 1) {
            val spacing = 62.0
            val nx = Math.round(sx / spacing) * spacing
            val ny = Math.round(sy / spacing) * spacing
            if (kotlin.math.abs(nx - sx) < kotlin.math.abs(ny - sy)) sx = nx else sy = ny
        }
        val sock = Socket(sx, sy, s, 11.0, zone.main)
        sock.angle = ((h ushr 48) and 3L) * 0.5
        sockets[key] = sock
        return sock
    }

    private fun key(gx: Int, gy: Int): Long =
        (gx.toLong() shl 32) xor (gy.toLong() and 0xFFFFFFFFL)

    companion object {
        const val GRID = 110.0
    }
}
