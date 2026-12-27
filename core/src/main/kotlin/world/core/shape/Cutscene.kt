package world.core.shape

/**
 * 一次「嵌入」触发的过场演出。
 *
 * 它不是播视频，而是用当前世界的同一批几何实时演出来：
 * 缺口处的形状分裂、旋转、放大，直线从那里扫出去，色块被冲开，
 * 镜头推近再退回，上下黑边收进再放回。
 */
class Cutscene(
    val x: Double,
    val y: Double,
    val shape: SShape,
    val color: Long,
    val zoneKind: Int = 0
) {
    var t: Double = 0.0

    val duration: Double = 2.6
    val alive: Boolean get() = t < duration
    val p: Double get() = (t / duration).coerceIn(0.0, 1.0)

    /** 0→1→0 的镜头推近。 */
    val zoom: Double get() = 1.0 + 0.30 * kotlin.math.sin(Math.PI * p)

    /** 上下黑边的高度（世界无关，交给渲染层按像素算）。 */
    val bars: Double get() = kotlin.math.sin(Math.PI * p)

    /** 演出前段几乎定格，后段恢复。 */
    val timeScale: Double get() = if (p < 0.55) 0.12 else 0.12 + (p - 0.55) / 0.45 * 0.88

    fun update(dt: Double) {
        t += dt
    }
}
