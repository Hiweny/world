package world.core.shape

/**
 * 线灵：沿着构筑的长线游走的几何体。
 *
 * 它们不是随机的粒子，而是「线在动」——
 * 位置按时间解析算出来，所以不需要存状态，也不会因为离屏而消失。
 */
class Spirit(
    val id: Long,
    val x: Double,
    val y: Double,
    val shape: SShape,
    val color: Long,
    /** 0..1，沿线走过多少。用于朝向与拖尾。 */
    val t: Double,
    val angle: Double,
    /** 0 顺流 / 1 逆流 / 2 环流 —— 决定它给哪种形状充能。 */
    val kind: Int = 0
)
