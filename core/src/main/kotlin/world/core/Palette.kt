package world.core

/**
 * 纯黑底，实线，色块。只有五个色相参与世界：
 * 月白是骨，缃色是活物，石青是静物，品红是玩家与规则，靛青是远。
 */
object Palette {
    const val BLACK = 0xFF000000.toInt()
    const val INK = 0xFFD6ECF0.toInt()      // 月白
    const val GOLD = 0xFFF0C239.toInt()     // 缃色
    const val JADE = 0xFF7BCFA6.toInt()     // 石青
    const val ROSE = 0xFFF00056.toInt()     // 品红
    const val INDIGO = 0xFF177CB0.toInt()   // 靛青
    const val ASH = 0xFF6E7B85.toInt()      // 灰，用于极暗的结构
}
