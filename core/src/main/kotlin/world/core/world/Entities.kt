package world.core.world

import world.core.Palette

/**
 * 规则是世界唯一的"玩法"。
 * 玩家不是在过关，而是在决定某一片几何是死的、活的、怎么动。
 */
enum class RuleKind(val cn: String) {
    STILL("静"),
    BREATHE("息"),
    TRAVEL("行"),
    ORBIT("旋"),
    RELAY("传"),
    GROW("生");

    val rgb: Long
        get() = when (this) {
            STILL -> Palette.GREEN.toLong()
            BREATHE -> Palette.INK.toLong()
            TRAVEL -> Palette.YELLOW.toLong()
            ORBIT -> Palette.DEEP.toLong()
            RELAY -> Palette.RED.toLong()
            GROW -> 0x9B6BFFL
        }

    fun next(): RuleKind = entries[(ordinal + 1) % entries.size]

    companion object {
        fun fromName(name: String): RuleKind = entries.firstOrNull { it.name == name } ?: STILL
    }
}

/** 世界里的一条实线。静态、永不变形，是"地形"。 */
data class Seg(
    val ax: Double, val ay: Double,
    val bx: Double, val by: Double,
    val rgb: Long,
    val alpha: Int,
    val width: Float = 1f,
    /** 0 = 平面，1 = 悬在上方；用来做纵深。 */
    val z: Double = 0.0
)

/** 一块平面填充：三角形或多边形。用色块铺出"实体"。 */
data class Poly(
    val points: DoubleArray,
    val rgb: Long,
    val alpha: Int,
    val z: Double = 0.0
)

/**
 * note：细长的矩形。这是这个世界里"活的东西"。
 * 它沿自己的 [guide] 方向在 [length] 上滑动/呼吸/旋转，行为由 [rule] 决定。
 */
class Note(
    val id: Int,
    val anchor: Vec2,
    val angle: Double,
    val length: Double,
    val thickness: Double,
    val rgb: Long,
    val rule: RuleKind,
    val phase: Double,
    val guide: Vec2,
    val travel: Double,
    val orbitRadius: Double,
    var awake: Boolean = true
) {
    var t: Double = 0.5
    var spin: Double = angle
    var glow: Double = 0.0
    var scale: Double = 1.0

    val position: Vec2
        get() = when (rule) {
            RuleKind.TRAVEL -> anchor + guide * ((t - 0.5) * travel)
            RuleKind.ORBIT -> anchor + Vec2.fromAngle(spin) * orbitRadius
            RuleKind.GROW -> anchor + guide * (length * 0.35 * t)
            else -> anchor
        }

    val drawAngle: Double
        get() = when (rule) {
            RuleKind.ORBIT -> spin + Math.PI / 2
            RuleKind.TRAVEL -> Math.atan2(guide.y, guide.x)
            else -> angle
        }
}

/**
 * 规则核：一小片区域的律法。玩家可以改写它。
 * 核本身不发光，它让周围的 note 变成某种"活法"。
 */
class Core(
    val id: Int,
    val at: Vec2,
    var rule: RuleKind,
    val radius: Double
) {
    var flash: Double = 0.0
}

/** 区域锚点：一个区块里三枚，全部被几何的活性充满，这一块就算"点亮"。 */
class Node(val at: Vec2, val radius: Double = 7.0) {
    var charge: Double = 0.0
    var lit: Boolean = false
}

/** 一块世界切片。生成一次，之后就一直在那里跑。 */
class Chunk(val cx: Int, val cy: Int) {
    val segs = ArrayList<Seg>(48)
    val polys = ArrayList<Poly>(6)
    val notes = ArrayList<Note>(24)
    val cores = ArrayList<Core>(3)
    val nodes = ArrayList<Node>(3)
    var activated: Boolean = false
    var activationGlow: Double = 0.0

    val originX: Double get() = cx * SIZE.toDouble()
    val originY: Double get() = cy * SIZE.toDouble()

    companion object {
        const val SIZE = 96
    }
}

/** 玩家亲手画的线：会传导脉冲，活 25 秒后淡去。 */
class DrawnLine(val points: List<Vec2>) {
    var life: Double = 25.0
}

/** 脉冲：玩家发出的、沿几何扩散的一圈。它把死物叫醒。 */
class Wave(var x: Double, var y: Double, var energy: Double = 1.0) {
    var radius: Double = 1.5
    var dead: Boolean = false
}