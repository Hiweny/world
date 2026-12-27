package world.core

/**
 * 配色取自 Catppuccin Mocha 与 Nord 两套真实设计系统（不是自己调的）：
 * 背景仍是纯黑，结构用月白系，活物用 Mocha 的彩色。
 */
object Palette {
    const val BLACK = 0xFF000000.toInt()

    // 结构与文字（Catppuccin Mocha text/subtext/overlay）
    const val INK = 0xFFCDD6F4.toInt()
    const val SUBTLE = 0xFFA6ADC8.toInt()
    const val OVERLAY = 0xFF6C7086.toInt()

    // 活物（Catppuccin Mocha accent）
    const val BLUE = 0xFF89B4FA.toInt()
    const val SKY = 0xFF89DCEB.toInt()
    const val TEAL = 0xFF94E2D5.toInt()
    const val GREEN = 0xFFA6E3A1.toInt()
    const val YELLOW = 0xFFF9E2AF.toInt()
    const val PEACH = 0xFFFAB387.toInt()
    const val RED = 0xFFF38BA8.toInt()
    const val MAUVE = 0xFFCBA6F7.toInt()
    const val PINK = 0xFFF5C2E7.toInt()

    // 远景（Nord frost）
    const val FROST = 0xFF88C0D0.toInt()
    const val DEEP = 0xFF5E81AC.toInt()
}
