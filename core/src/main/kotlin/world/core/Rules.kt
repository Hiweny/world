package world.core

/**
 * 世界的"法律"。
 *
 * 只有三个数，就决定了整个世界能长出什么：
 *  - threshold：一个静止的格点，需要几个"刚被点燃"的邻居才会被点燃
 *  - excite：兴奋能维持多久（光的前沿宽度）
 *  - refractory：熄灭之后多久不能再被点燃（波纹之间的黑）
 *
 * 这三个数构成的不是一个关卡，而是一个"相空间"：改一个数，
 * 世界就从同心圆变成螺旋、变成乱流、变成一片死寂。
 */
data class Rules(
    val threshold: Int = 1,
    val excite: Int = 3,
    val refractory: Int = 16
) {
    val cycle: Int get() = excite + refractory
    val label: String get() = "T$threshold · E$excite · R$refractory"

    fun clamped(): Rules = Rules(
        threshold.coerceIn(MIN_THRESHOLD, MAX_THRESHOLD),
        excite.coerceIn(MIN_EXCITE, MAX_EXCITE),
        refractory.coerceIn(MIN_REFRACTORY, MAX_REFRACTORY)
    )

    companion object {
        const val MIN_THRESHOLD = 1
        const val MAX_THRESHOLD = 2
        const val MIN_EXCITE = 1
        const val MAX_EXCITE = 6
        const val MIN_REFRACTORY = 8
        const val MAX_REFRACTORY = 30
    }
}

/** 节奏核：世界里少数几个"心脏"，按时自己点一下，于是向外推出一圈波。 */
data class Source(
    val cell: Int,
    var period: Int = 42,
    var phase: Int = 0
) {
    fun firesAt(tick: Long): Boolean = ((tick + phase) % period) == 0L
}

/** 一帧世界状态的统计，用来驱动元演化，也用来显示。 */
data class Metrics(
    val active: Double,
    val crest: Double,
    val crestOverActive: Double
)