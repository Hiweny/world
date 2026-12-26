package world.core

import kotlin.math.min

/**
 * 摄像机：世界是环面，所以摄像机可以无休止地平移；
 * 缩放只是把同一片规则放大或缩小。
 */
class Camera(
    var centerX: Double = 0.0,
    var centerY: Double = 0.0,
    var zoom: Double = 1.0
) {
    fun projector(worldWidth: Double, worldHeight: Double, viewWidth: Float, viewHeight: Float): Projector {
        val fit = min(viewWidth / worldWidth, viewHeight / worldHeight)
        return Projector(fit * zoom, viewWidth / 2.0, viewHeight / 2.0, centerX, centerY)
    }
}

/** 世界坐标 → 屏幕像素。渲染层只认这个。 */
class Projector(
    val scale: Double,
    val originX: Double,
    val originY: Double,
    val centerX: Double,
    val centerY: Double
) {
    fun sx(wx: Double): Float = (originX + (wx - centerX) * scale).toFloat()
    fun sy(wy: Double): Float = (originY + (wy - centerY) * scale).toFloat()

    fun wx(px: Float): Double = centerX + (px - originX) / scale
    fun wy(py: Float): Double = centerY + (py - originY) / scale
}