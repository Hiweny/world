package world.core.optics

import kotlin.math.PI

/** 光的三种色相。颜色属于规则，不只是皮肤。 */
enum class LightColor(val rgb: Long, val chineseName: String) {
    MOON(0xD6ECF0, "月白"),
    GOLD(0xF0C239, "缃色"),
    ROSE(0xF00056, "品红");

    fun splitColor(): LightColor = when (this) {
        MOON -> ROSE
        GOLD -> MOON
        ROSE -> GOLD
    }
}

enum class NodeKind {
    /** 只反射。 */
    MIRROR,

    /** 主光反射，另一束穿过并变色。 */
    PRISM
}

/**
 * 一片可操作的镜面。
 *
 * [solutionAngle] 是生成器留下的证明：这一关确实能被解开。
 * 玩家永远不需要知道它；「校准」按钮会消耗分数替你校准一片。
 */
data class Mirror(
    val id: Int,
    var center: Vec2,
    var angle: Double,
    val solutionAngle: Double,
    val length: Double = 13.0,
    val kind: NodeKind = NodeKind.MIRROR
) {
    val tangent: Vec2 get() = Vec2.fromAngle(angle)
    val a: Vec2 get() = center - tangent * (length / 2.0)
    val b: Vec2 get() = center + tangent * (length / 2.0)

    fun isAligned(): Boolean = angleDistance(angle, solutionAngle) < ANGLE_STEP * 0.35

    fun resetToSolution() {
        angle = solutionAngle
    }
}

data class Emitter(
    val id: Int,
    val position: Vec2,
    val direction: Vec2,
    val color: LightColor
)

data class StarCore(
    val id: Int,
    var position: Vec2,
    val color: LightColor,
    val radius: Double = 3.0,
    var charge: Double = 0.0
) {
    val isLit: Boolean get() = charge >= 0.999
}

/** 一条真实光线段。安卓和出图工具只负责画它，不负责重算光学。 */
data class BeamSegment(
    val from: Vec2,
    val to: Vec2,
    val color: LightColor,
    val energy: Double
) {
    val length: Double get() = from.distanceTo(to)
}

data class TraceResult(
    val beams: List<BeamSegment>,
    /** 每个被击中的星核收到的能量之和。 */
    val hits: Map<Int, Double>
) {
    fun energyAt(coreId: Int): Double = hits[coreId] ?: 0.0
}