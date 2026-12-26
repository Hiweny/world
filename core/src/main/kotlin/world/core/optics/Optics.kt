package world.core.optics

import kotlin.math.abs
import kotlin.math.sqrt

/**
 * 连续光线求交与追踪。
 *
 * 所有可见光线都由这里产生，不存在预制折线或点阵贴图。
 * 追踪结果既用于玩法判定，也直接用于渲染，所以"看起来接上了"就是真的接上了。
 */
object Optics {

    private const val EPS = 1e-5
    private const val MAX_DEPTH = 14
    private const val MIN_ENERGY = 0.045

    fun trace(world: GameWorld): TraceResult {
        val beams = ArrayList<BeamSegment>(64)
        val hits = HashMap<Int, Double>()

        fun walk(origin: Vec2, direction: Vec2, color: LightColor, energy: Double, depth: Int, lastMirror: Int) {
            if (depth > MAX_DEPTH || energy < MIN_ENERGY) return

            var bestT = 10_000.0
            var bestMirror: Mirror? = null
            var bestCore: StarCore? = null
            var boundary = origin + direction * 1000.0

            // 镜面：解 ray 与有限线段的二维交点
            for (m in world.mirrors) {
                if (m.id == lastMirror) continue
                val edge = m.b - m.a
                val denom = direction.cross(edge)
                if (abs(denom) < 1e-9) continue
                val delta = m.a - origin
                val t = delta.cross(edge) / denom
                val u = delta.cross(direction) / denom
                if (t > EPS && u >= 0.0 && u <= 1.0 && t < bestT) {
                    bestT = t
                    bestMirror = m
                    bestCore = null
                    boundary = origin + direction * t
                }
            }

            // 星核：射线与圆
            for (core in world.cores) {
                val oc = origin - core.position
                val b = oc.dot(direction)
                val c = oc.dot(oc) - core.radius * core.radius
                val disc = b * b - c
                if (disc < 0.0) continue
                val root = sqrt(disc)
                var t = -b - root
                if (t <= EPS) t = -b + root
                if (t > EPS && t < bestT) {
                    bestT = t
                    bestCore = core
                    bestMirror = null
                    boundary = origin + direction * t
                }
            }

            // 出界：取最近的边，让光束在屏幕边缘自然结束
            val boundT = boundaryDistance(origin, direction, world.width, world.height)
            if (boundT < bestT) {
                bestT = boundT
                bestMirror = null
                bestCore = null
                boundary = origin + direction * boundT
            }

            beams.add(BeamSegment(origin, boundary, color, energy))

            val core = bestCore
            if (core != null) {
                // 颜色必须匹配；分光后产生的颜色由此进入玩法
                if (core.color == color) {
                    hits[core.id] = (hits[core.id] ?: 0.0) + energy
                }
                return
            }

            val mirror = bestMirror ?: return
            val reflected = reflect(direction, mirror.angle)
            val next = boundary + reflected * (EPS * 20)

            when (mirror.kind) {
                NodeKind.MIRROR -> {
                    walk(next, reflected, color, energy * 0.96, depth + 1, mirror.id)
                }

                NodeKind.PRISM -> {
                    // 主光：反射，保留颜色
                    walk(next, reflected, color, energy * 0.68, depth + 1, mirror.id)
                    // 副光：穿透，改变颜色，形成另一条真实光路
                    val through = direction
                    walk(
                        boundary + through * (EPS * 20),
                        through,
                        color.splitColor(),
                        energy * 0.62,
                        depth + 1,
                        -1
                    )
                }
            }
        }

        for (emitter in world.emitters) {
            walk(emitter.position, emitter.direction.normalized(), emitter.color, 1.0, 0, -1)
        }
        return TraceResult(beams, hits)
    }

    private fun boundaryDistance(origin: Vec2, d: Vec2, width: Double, height: Double): Double {
        var t = 1000.0
        if (d.x > EPS) t = minOf(t, (width - origin.x) / d.x)
        if (d.x < -EPS) t = minOf(t, -origin.x / d.x)
        if (d.y > EPS) t = minOf(t, (height - origin.y) / d.y)
        if (d.y < -EPS) t = minOf(t, -origin.y / d.y)
        return if (t < 0.0) 0.0 else t
    }
}