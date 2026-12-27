package world.core.tools

import java.awt.BasicStroke
import java.awt.Color
import java.awt.Font
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.geom.Path2D
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.cos
import kotlin.math.sin
import world.core.Palette
import world.core.shape.FieldGeom
import world.core.shape.ShapeField
import world.core.shape.SShape
import world.core.shape.ZoneGeom

/**
 * 离屏预览：用和手机端同一套几何数据出图，方便在云端直接看画面。
 * 用法：./gradlew :core:pv
 */
object PvRender {

    private const val W = 1600
    private const val H = 720
    private const val VIEW_W = 420.0     // 半屏宽（世界单位）
    private const val ISO = 0.78
    private const val LIFT = 14.0

    private var camX = 120.0
    private var camY = 90.0
    private var scale = 1.0

    private fun sx(x: Double) = (W / 2.0 + (x - camX) * scale).toFloat()
    private fun sy(y: Double) = (H / 2.0 + (y - camY) * scale * ISO).toFloat()
    private fun u(v: Double) = (v * scale).toFloat()
    private fun vv(v: Double) = (v * scale * ISO).toFloat()

    private fun rgb(c: Long, a: Int = 255) = Color(
        (c shr 16 and 0xFF).toInt(), (c shr 8 and 0xFF).toInt(), (c and 0xFF).toInt(), a.coerceIn(0, 255)
    )

    @JvmStatic
    fun main(args: Array<String>) {
        val out = File(args.getOrElse(0) { "build/pv" })
        out.mkdirs()
        scale = W / (VIEW_W * 2)
        val field = ShapeField(20261227L)
        field.restore(140.0, 100.0, SShape.TRIANGLE, 300, 2)
        val img = BufferedImage(W, H, BufferedImage.TYPE_INT_RGB)
        val g = img.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE)
        draw(g, field)
        ImageIO.write(img, "png", File(out, "still-01.png"))
        println("still 01 ok")

        // 第二张：把镜头所在的块改写两次，看“走过就变样”是否读得出来
        val zx = Math.floor(camX / FieldGeom.ZONE).toInt()
        val zy = Math.floor(camY / FieldGeom.ZONE).toInt()
        field.mutateAt(zx, zy)
        field.mutateAt(zx, zy)
        val img2 = BufferedImage(W, H, BufferedImage.TYPE_INT_RGB)
        val g2 = img2.createGraphics()
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g2.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE)
        draw(g2, field)
        ImageIO.write(img2, "png", File(out, "still-02.png"))
        println("still 02 ok")
    }

    private fun draw(g: Graphics2D, field: ShapeField) {
        g.color = Color.BLACK
        g.fillRect(0, 0, W, H)

        val left = camX - VIEW_W
        val right = camX + VIEW_W
        val top = camY - VIEW_W
        val bottom = camY + VIEW_W

        // 1. 全局轴线：每 520 一条，贯穿整个视野，跨域也连续
        g.stroke = BasicStroke(1f)
        g.color = rgb(Palette.INK.toLong(), 26)
        var ax = Math.floor(left / FieldGeom.ZONE) * FieldGeom.ZONE
        while (ax <= right) {
            g.drawLine(sx(ax).toInt(), 0, sx(ax).toInt(), H)
            ax += FieldGeom.ZONE
        }
        var ay = Math.floor(top / FieldGeom.ZONE) * FieldGeom.ZONE
        while (ay <= bottom) {
            g.drawLine(0, sy(ay).toInt(), W, sy(ay).toInt())
            ay += FieldGeom.ZONE
        }

        val zx0 = Math.floor(left / FieldGeom.ZONE).toInt()
        val zx1 = Math.floor(right / FieldGeom.ZONE).toInt()
        val zy0 = Math.floor(top / FieldGeom.ZONE).toInt()
        val zy1 = Math.floor(bottom / FieldGeom.ZONE).toInt()

        // 2. 构筑：闭合母题 → 色板 → 长直线
        for (zy in zy0..zy1) for (zx in zx0..zx1) {
            val z = FieldGeom.of(zx, zy, field.seed)
            g.color = rgb(z.main, 140)
            g.stroke = BasicStroke(1.2f)
            for (seg in z.lines) g.drawLine(sx(seg.x0).toInt(), sy(seg.y0).toInt(), sx(seg.x1).toInt(), sy(seg.y1).toInt())
            for (f in z.fills) {
                val poly = Path2D.Float()
                poly.moveTo(sx(f[0]), sy(f[1]))
                var i = 2
                while (i < f.size) { poly.lineTo(sx(f[i]), sy(f[i + 1])); i += 2 }
                poly.closePath()
                g.color = rgb(z.fill, 34)
                g.fill(poly)
            }
            for (l in z.loops) {
                val poly = Path2D.Float()
                poly.moveTo(sx(l[0]), sy(l[1]))
                var i = 2
                while (i < l.size) { poly.lineTo(sx(l[i]), sy(l[i + 1])); i += 2 }
                poly.closePath()
                g.color = rgb(z.main, 150)
                g.stroke = BasicStroke(1.6f)
                g.draw(poly)
                g.color = rgb(z.main, 40)
                g.draw(java.awt.geom.AffineTransform.getTranslateInstance(0.0, vv(7.0).toDouble()).createTransformedShape(poly))
            }
            drawSlabs(g, z)
        }

        // 3. 缺口
        for (zy in zy0..zy1) for (zx in zx0..zx1) {
            for (sock in field.socketsFor(zx, zy)) drawSocket(g, sock)
        }

        // 4. 玩家
        drawPlayer(g, field)
    }

    private fun drawSlabs(g: Graphics2D, z: ZoneGeom) {
        for (s in z.slabs) {
            val ux = cos(s.angle); val uy = sin(s.angle)
            val nx = -uy; val ny = ux
            val hw = s.w / 2; val hh = s.h / 2
            val corners = arrayOf(
                doubleArrayOf(s.x + ux * hw + nx * hh, s.y + uy * hw + ny * hh),
                doubleArrayOf(s.x + ux * hw - nx * hh, s.y + uy * hw - ny * hh),
                doubleArrayOf(s.x - ux * hw - nx * hh, s.y - uy * hw - ny * hh),
                doubleArrayOf(s.x - ux * hw + nx * hh, s.y - uy * hw + ny * hh)
            )
            val p = Path2D.Float()
            corners.forEachIndexed { i, c ->
                if (i == 0) p.moveTo(sx(c[0]), sy(c[1])) else p.lineTo(sx(c[0]), sy(c[1]))
            }
            p.closePath()
            g.color = rgb(s.color, 30)
            g.fill(p)
            // 侧面厚度
            val side = Path2D.Float()
            side.moveTo(sx(corners[3][0]), sy(corners[3][1]))
            side.lineTo(sx(corners[2][0]), sy(corners[2][1]))
            side.lineTo(sx(corners[2][0]), sy(corners[2][1]) + vv(LIFT))
            side.lineTo(sx(corners[3][0]), sy(corners[3][1]) + vv(LIFT))
            side.closePath()
            g.color = rgb(s.color, 16)
            g.fill(side)
            g.color = rgb(s.color, 70)
            g.stroke = BasicStroke(1f)
            g.draw(p)
        }
    }

    private fun drawSocket(g: Graphics2D, s: world.core.shape.Socket) {
        val p = shapePath(s.x, s.y, s.r, s.shape, 0.0)
        g.color = Color.BLACK
        g.fill(p)
        g.color = rgb(s.color, 190)
        g.stroke = BasicStroke(2f)
        g.draw(p)
    }

    private fun drawPlayer(g: Graphics2D, field: ShapeField) {
        val p = shapePath(field.px, field.py, field.radius, field.shape, field.heading)
        g.color = rgb(Palette.PINK.toLong(), 235)
        g.fill(p)
        g.color = rgb(Palette.INK.toLong(), 235)
        g.stroke = BasicStroke(1.8f)
        g.draw(p)
    }

    private fun shapePath(x: Double, y: Double, r: Double, shape: SShape, rot: Double): Path2D.Float {
        val p = Path2D.Float()
        when (shape) {
            SShape.CIRCLE -> p.append(
                java.awt.geom.Ellipse2D.Float(sx(x) - u(r), sy(y) - vv(r), u(r) * 2, vv(r) * 2), false
            )
            SShape.SQUARE -> {
                p.moveTo(sx(x - r), sy(y - r)); p.lineTo(sx(x + r), sy(y - r))
                p.lineTo(sx(x + r), sy(y + r)); p.lineTo(sx(x - r), sy(y + r)); p.closePath()
            }
            SShape.TRIANGLE -> {
                for (k in 0..2) {
                    val a = rot + k * 2.0 * Math.PI / 3.0 - Math.PI / 2
                    val px = sx(x + cos(a) * r * 1.15)
                    val py = sy(y + sin(a) * r * 1.15)
                    if (k == 0) p.moveTo(px, py) else p.lineTo(px, py)
                }
                p.closePath()
            }
        }
        return p
    }
}
