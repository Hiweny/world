package world.core

/**
 * 中国传统色（数据来源：zerosoul/chinese-colors，MIT）。
 * 只取五个，够用就好：世界不需要更多颜色，需要的是黑的面积。
 */
object Palette {
    /** 玄黑，世界的底。 */
    const val BG = 0xFF070A0F.toInt()

    /** 月白 —— 波峰。 */
    const val CREST = 0xFFD6ECF0.toInt()

    /** 缃色 —— 波尾。 */
    const val WAVE = 0xFFF0C239.toInt()

    /** 靛青 —— 不应期，刚刚过去的余温。 */
    const val REFRACT = 0xFF177CB0.toInt()

    /** 品红 —— 节奏核。 */
    const val CORE = 0xFFF00056.toInt()

    /** 黛蓝 —— 未点亮晶格的暗纹。 */
    const val GHOST = 0xFF22303F.toInt()
}