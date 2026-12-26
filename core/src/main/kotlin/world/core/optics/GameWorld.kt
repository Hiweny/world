package world.core.optics

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

/**
 * 一局游戏 = 一个会生长的世界切片。
 *
 * 玩家做的事很直接：转动镜面，让光抵达所有星核。
 * 但关卡不是作者画的：生成器先构造一条真实可行的光路，再把镜面打乱。
 * [solve] 后的求交结果必须通过验证，否则整张图作废重生成。
 *
 * 因此它可以一直生成下一域，而不需要任何预制关卡文件。
 */
class GameWorld private constructor(
    val width: Double,
    val height: Double,
    val baseSeed: Long,
    val domain: Int,
    score: Int = 0
) {
    val mirrors = ArrayList<Mirror>()
    val emitters = ArrayList<Emitter>()
    val cores = ArrayList<StarCore>()

    var score: Int = score
        private set
    var moves: Int = 0
        private set
    var hints: Int = 0
        private set
    var elapsed: Double = 0.0
        private set
    var phase: Phase = Phase.PLAYING
        private set
    var lastTrace: TraceResult = TraceResult(emptyList(), emptyMap())
        private set
    var lastDomainScore: Int = 0
        private set

    private var dirty = true
    private var initialAngles = HashMap<Int, Double>()
    private var completeHold = 0.0

    enum class Phase { PLAYING, COMPLETE }

    val litCount: Int get() = cores.count { it.isLit }
    val alignedCount: Int get() = mirrors.count { it.isAligned() }
    val isComplete: Boolean get() = phase == Phase.COMPLETE

    fun trace(): TraceResult {
        if (dirty) {
            lastTrace = Optics.trace(this)
            dirty = false
        }
        return lastTrace
    }

    fun rotateMirror(id: Int, steps: Int) {
        val m = mirrors.firstOrNull { it.id == id } ?: return
        m.angle = magneticAngle(m, m.angle + steps * ANGLE_STEP)
        moves++
        dirty = true
    }

    fun setMirrorAngle(id: Int, angle: Double, countMove: Boolean = true) {
        val m = mirrors.firstOrNull { it.id == id } ?: return
        val snapped = magneticAngle(m, angle)
        if (angleDistance(m.angle, snapped) < 1e-6) return
        m.angle = snapped
        if (countMove) moves++
        dirty = true
    }

    /** 一次拖动只记一步，而不是每一帧都记一步。 */
    fun commitMove() {
        moves++
    }

    /** 靠近正确角度时轻轻吸附，避免手机上永远差 0.3° 的挫败感。 */
    private fun magneticAngle(m: Mirror, requested: Double): Double {
        return if (angleDistance(requested, m.solutionAngle) <= ANGLE_STEP * 0.72) {
            m.solutionAngle
        } else {
            snapMirrorAngle(requested)
        }
    }

    fun nearestMirror(point: Vec2, maxDistance: Double): Mirror? {
        return mirrors.minByOrNull { distanceToSegment(point, it.a, it.b) }
            ?.takeIf { distanceToSegment(point, it.a, it.b) <= maxDistance }
    }

    /** 消耗一次校准，把一片镜子送回可行解。不是跳关，其他镜子仍然要自己调。 */
    fun calibrateOne(): Mirror? {
        if (phase != Phase.PLAYING) return null
        val m = mirrors.firstOrNull { !it.isAligned() } ?: return null
        m.resetToSolution()
        hints++
        dirty = true
        return m
    }

    fun reset() {
        for (m in mirrors) {
            initialAngles[m.id]?.let { m.angle = it }
        }
        for (c in cores) c.charge = 0.0
        moves = 0
        hints = 0
        elapsed = 0.0
        completeHold = 0.0
        phase = Phase.PLAYING
        dirty = true
    }

    fun update(dt: Double) {
        if (phase != Phase.PLAYING) return
        val step = dt.coerceIn(0.0, 0.1)
        elapsed += step
        val result = trace()
        for (core in cores) {
            val energy = result.energyAt(core.id)
            core.charge = if (energy > 0.02) {
                min(1.0, core.charge + step * 1.65)
            } else {
                max(0.0, core.charge - step * 0.24)
            }
        }
        if (cores.isNotEmpty() && cores.all { it.isLit }) {
            completeHold += step
            if (completeHold >= 0.45) {
                phase = Phase.COMPLETE
                val earned = (1100 + domain * 160 - moves * 10 - hints * 140 - elapsed.toInt() * 2)
                    .coerceAtLeast(120)
                lastDomainScore = earned
                score += earned
            }
        } else {
            completeHold = 0.0
        }
    }

    fun nextDomain(): GameWorld = create(width, height, baseSeed, domain + 1, score)

    /** 仅供生成器和测试：把所有镜子放回可行姿态。 */
    fun solve() {
        for (m in mirrors) m.resetToSolution()
        dirty = true
    }

    fun isSolvedByLight(): Boolean {
        val hits = trace().hits
        return cores.isNotEmpty() && cores.all { (hits[it.id] ?: 0.0) > 0.02 }
    }

    companion object {
        /**
         * 生成并验证一个世界。同种子、同域、同屏幕比例会得到同一局。
         * 验证失败就整张重生成，绝不把无解的图交给玩家。
         */
        fun create(
            width: Double,
            height: Double,
            baseSeed: Long = 20261227L,
            domain: Int = 1,
            score: Int = 0
        ): GameWorld {
            val safeW = width.coerceAtLeast(120.0)
            val safeH = height.coerceAtLeast(70.0)
            repeat(240) { attempt ->
                val rng = Random(baseSeed + domain * 7919L + attempt * 104729L)
                val w = GameWorld(safeW, safeH, baseSeed, domain, score)
                val chainCount = if (domain >= 4) 2 else 1
                val built = buildChains(w, rng, chainCount)
                if (!built) return@repeat

                w.solve()
                if (!w.isSolvedByLight()) {
                    return@repeat
                }

                // 打乱。每片镜子都离开解至少两格，开局不是已经完成的世界
                for (m in w.mirrors) {
                    val offset = (2 + rng.nextInt(8)) * if (rng.nextBoolean()) 1 else -1
                    m.angle = snapMirrorAngle(m.solutionAngle + offset * ANGLE_STEP)
                    w.initialAngles[m.id] = m.angle
                }
                w.dirty = true
                if (!w.isSolvedByLight()) {
                    w.lastTrace = w.trace()
                    return w
                }
            }
            // 这个分支在大量种子测试里也不应出现；保守退回一个单链小世界
            return create(safeW, safeH, baseSeed + 1, 1, score)
        }

        private fun buildChains(w: GameWorld, rng: Random, count: Int): Boolean {
            val regionW = w.width / count
            for (chain in 0 until count) {
                val left = regionW * chain
                val region = Region(
                    minX = left + regionW * 0.09,
                    maxX = left + regionW * 0.91,
                    minY = w.height * 0.12,
                    maxY = w.height * 0.90
                )
                val mirrorCount = min(6, 3 + (w.domain - 1) / 2)
                val usePrism = w.domain >= 3 && chain == 0
                val color = if (chain == 0) LightColor.MOON else LightColor.GOLD
                if (!buildChain(w, rng, region, mirrorCount, usePrism, color, chain)) return false
            }
            return true
        }

        private fun buildChain(
            w: GameWorld,
            rng: Random,
            region: Region,
            mirrorCount: Int,
            usePrism: Boolean,
            color: LightColor,
            chain: Int
        ): Boolean {
            // 沿一条随机椭圆轨道取点：全屏构图稳定、形状优雅，而且天然留在区域内。
            // 不是预制关卡——中心、长短轴、旋转、方向、间距都由种子决定。
            val center = Vec2(
                region.centerX + (rng.nextDouble() - 0.5) * region.width * 0.08,
                (region.minY + region.maxY) / 2.0 + (rng.nextDouble() - 0.5) * region.height * 0.08
            )
            val rx = region.width * (0.26 + rng.nextDouble() * 0.07)
            val ry = region.height * (0.29 + rng.nextDouble() * 0.06)
            val rotation = rng.nextDouble() * PI
            val startT = rng.nextDouble() * 2.0 * PI
            val handed = if (rng.nextBoolean()) 1.0 else -1.0
            val stepT = handed * (0.56 + rng.nextDouble() * 0.20)
            val points = ArrayList<Vec2>()
            for (k in 0 until mirrorCount + 2) {
                val t = startT + stepT * k
                val raw = Vec2(rx * kotlin.math.cos(t), ry * kotlin.math.sin(t)).rotate(rotation)
                points.add(center + raw)
            }
            if (points.zipWithNext().any { (a, b) -> a.distanceTo(b) < 8.0 }) return false

            // 选择一枚能容纳"穿透光终点"的镜子作为棱镜，而不是硬指定中间那枚
            var prismIndex = 0
            if (usePrism) {
                val candidates = (1..mirrorCount).shuffled(rng)
                for (candidate in candidates) {
                    val incoming = (points[candidate] - points[candidate - 1]).normalized()
                    val bonus = points[candidate] + incoming * 14.0
                    if (region.contains(bonus) && points.none { it.distanceTo(bonus) < 7.0 }) {
                        prismIndex = candidate
                        break
                    }
                }
                if (prismIndex == 0) return false
            }

            val emitterId = w.emitters.size
            w.emitters.add(Emitter(emitterId, points[0], (points[1] - points[0]).normalized(), color))

            val mirrorIds = ArrayList<Int>()
            for (i in 1..mirrorCount) {
                val incoming = (points[i] - points[i - 1]).normalized()
                val outgoing = (points[i + 1] - points[i]).normalized()
                val tangent = (incoming + outgoing).normalized()
                val solution = normalizeMirrorAngle(Vec2.angle(tangent.x, tangent.y))
                val kind = if (i == prismIndex) NodeKind.PRISM else NodeKind.MIRROR
                val id = w.mirrors.size
                val length = if (kind == NodeKind.PRISM) 14.5 else 12.5
                w.mirrors.add(Mirror(id, points[i], solution, solution, length, kind))
                mirrorIds.add(id)

                if (kind == NodeKind.PRISM) {
                    // 穿透光沿原方向继续前进，在那里放一颗异色星核
                    val bonus = points[i] + incoming * 14.0
                    if (!region.contains(bonus)) return false
                    if (w.cores.any { it.position.distanceTo(bonus) < 9.0 }) return false
                    w.cores.add(
                        StarCore(w.cores.size, bonus, color.splitColor(), radius = 2.8)
                    )
                }
            }

            w.cores.add(StarCore(w.cores.size, points.last(), color, radius = 3.2))
            return true
        }

        private fun distanceToSegment(p: Vec2, a: Vec2, b: Vec2): Double {
            val ab = b - a
            val denom = ab.dot(ab)
            if (denom < 1e-9) return p.distanceTo(a)
            val t = ((p - a).dot(ab) / denom).coerceIn(0.0, 1.0)
            return p.distanceTo(a + ab * t)
        }
    }

    private data class Region(
        val minX: Double,
        val maxX: Double,
        val minY: Double,
        val maxY: Double
    ) {
        val width: Double get() = maxX - minX
        val height: Double get() = maxY - minY
        val minSize: Double get() = min(width, height)
        val centerX: Double get() = (minX + maxX) / 2.0
        fun contains(p: Vec2): Boolean = p.x in minX..maxX && p.y in minY..maxY
    }
}