package world.core.tools

import world.core.Palette
import world.core.optics.GameWorld
import world.core.optics.LightColor
import world.core.optics.NodeKind
import world.core.optics.Vec2
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Font
import java.awt.GradientPaint
import java.awt.Graphics2D
import java.awt.GraphicsEnvironment
import java.awt.RadialGradientPaint
import java.awt.RenderingHints
import java.awt.geom.Ellipse2D
import java.awt.geom.Line2D
import java.awt.geom.Path2D
import java.awt.geom.Point2D
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.PI
import kotlin.math.min

/** 与安卓共用 GameWorld 和光学求交器；截图里的每道光都是真实解。 */
object FrameDump {
    @JvmStatic
    fun main(args: Array<String>) {
        val out = File(if (args.isNotEmpty()) args[0] else "build/frames")
        out.mkdirs()
        val width = if (args.size >= 4) args[2].toInt() else 1600
        val height = if (args.size >= 4) args[3].toInt() else 900
        val worldH = 90.0
        val worldW = worldH * width.toDouble() / height.toDouble()
        for (domain in intArrayOf(1, 3, 4)) {
            val world = GameWorld.create(worldW, worldH, 20261227L, domain)
            world.solve()
            repeat(100) { world.update(0.01) }
            val file = File(out, "domain-%02d.png".format(domain))
            ImageIO.write(render(world, width, height), "png", file)
            println("wrote ${file.absolutePath}  mirrors=${world.mirrors.size} cores=${world.cores.size} beams=${world.trace().beams.size}")
        }
    }

    private class Painter(val g: Graphics2D, val world: GameWorld, val w: Int, val h: Int) {
        val scale = min(w / world.width, h / world.height)
        fun sx(x: Double) = (x * scale).toFloat()
        fun sy(y: Double) = (y * scale).toFloat()
        fun point(v: Vec2) = Point2D.Float(sx(v.x), sy(v.y))
        fun color(c: Long, alpha: Int = 255) = Color(c.toInt(), true).let { Color(it.red, it.green, it.blue, alpha) }
        fun color(c: LightColor, alpha: Int = 255) = color(c.rgb, alpha)
        fun line(a: Vec2, b: Vec2, color: Color, width: Float) {
            g.stroke = BasicStroke(width, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
            g.color = color
            g.draw(Line2D.Float(point(a), point(b)))
        }
        fun circle(c: Vec2, radius: Double, color: Color, fill: Boolean = true, width: Float = 1f) {
            val x = sx(c.x - radius); val y = sy(c.y - radius)
            val d = (radius * 2 * scale).toFloat()
            g.color = color
            if (fill) g.fill(Ellipse2D.Float(x, y, d, d))
            else { g.stroke = BasicStroke(width); g.draw(Ellipse2D.Float(x, y, d, d)) }
        }
    }

    private fun render(world: GameWorld, width: Int, height: Int): BufferedImage {
        val img = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
        val g = img.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE)
        val p = Painter(g, world, width, height)
        g.paint = GradientPaint(0f, 0f, p.color(Palette.BG_TOP.toLong()), width.toFloat(), height.toFloat(), p.color(Palette.BG_BOTTOM.toLong()))
        g.fillRect(0, 0, width, height)

        var x = -world.height
        while (x < world.width + world.height) {
            p.line(Vec2(x, 0.0), Vec2(x - world.height * 0.6, world.height), p.color(Palette.GRID.toLong(), 13), 0.8f)
            x += 13.0
        }
        p.circle(Vec2(world.width * 0.55, world.height * 0.5), world.height * 0.46, p.color(Palette.INDIGO.toLong(), 24), false)
        p.circle(Vec2(world.width * 0.55, world.height * 0.5), world.height * 0.31, p.color(Palette.INDIGO.toLong(), 18), false)
        p.circle(Vec2(world.width * 0.55, world.height * 0.5), world.height * 0.68, p.color(Palette.ROSE.toLong(), 10), false)

        for (beam in world.trace().beams) {
            p.line(beam.from, beam.to, p.color(beam.color, 18), 13f)
            p.line(beam.from, beam.to, p.color(beam.color, 45), 5f)
            p.line(beam.from, beam.to, p.color(beam.color, (210 * beam.energy).toInt().coerceIn(80, 235)), 1.8f)
            if (beam.length > 5.0) {
                for (k in 0 until min(3, (beam.length / 18).toInt() + 1)) {
                    val pos = beam.from + (beam.to - beam.from) * ((k * 0.37 + 0.58) % 1.0)
                    p.circle(pos, 0.40, p.color(beam.color, 220))
                }
            }
        }

        for (m in world.mirrors) {
            if (m.kind == NodeKind.MIRROR) {
                p.line(m.a, m.b, p.color(Palette.INK.toLong(), 25), 11f)
                p.line(m.a, m.b, p.color(Palette.INK.toLong(), 90), 4.5f)
                p.line(m.a, m.b, p.color(Palette.INK.toLong(), 245), 1.8f)
                p.circle(m.a, 0.48, p.color(Palette.INK.toLong(), 230))
                p.circle(m.b, 0.48, p.color(Palette.INK.toLong(), 230))
                p.line(m.center, m.center + Vec2.fromAngle(m.angle + PI / 2) * 2.2, p.color(Palette.JADE.toLong(), 130), 1f)
            } else {
                val r = m.length * 0.43
                val v = (0..2).map { m.center + Vec2.fromAngle(m.angle + it * 2.0 * PI / 3.0) * r }
                val path = Path2D.Float()
                path.moveTo(p.sx(v[0].x), p.sy(v[0].y))
                for (q in v.drop(1)) path.lineTo(p.sx(q.x), p.sy(q.y))
                path.closePath()
                g.color = p.color(Palette.ROSE.toLong(), 20); g.fill(path)
                g.color = p.color(Palette.ROSE.toLong(), 190); g.stroke = BasicStroke(1.7f); g.draw(path)
                p.line(m.a, m.b, p.color(Palette.INK.toLong(), 235), 2f)
                p.circle(m.center, 0.7, p.color(Palette.ROSE.toLong(), 240))
            }
        }

        for (e in world.emitters) {
            p.circle(e.position, 3.3, p.color(e.color, 22))
            p.circle(e.position, 2.3, p.color(e.color, 75), false, 1.5f)
            p.circle(e.position, 0.9, p.color(e.color, 255))
            p.line(e.position + e.direction * 2.8, e.position + e.direction * 4.2, p.color(e.color, 230), 2f)
        }

        for (core in world.cores) {
            p.circle(core.position, core.radius * 1.8, p.color(core.color, 18))
            p.circle(core.position, core.radius, p.color(core.color, 190), false, 1.5f)
            p.circle(core.position, core.radius * 0.55, p.color(core.color, (80 + core.charge * 150).toInt()), false, 1.2f)
            p.circle(core.position, 0.55 + core.charge * 0.5, p.color(core.color, 230))
            for (k in 0 until 6) {
                val a = k * PI / 3
                p.line(core.position + Vec2.fromAngle(a) * (core.radius + 0.8), core.position + Vec2.fromAngle(a) * (core.radius + 1.6), p.color(core.color, 80), 1f)
            }
            if (core.charge > 0.01) {
                g.stroke = BasicStroke(3.2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
                g.color = p.color(core.color, 245)
                val rr = (core.radius * p.scale).toFloat()
                g.drawArc((p.sx(core.position.x) - rr).toInt(), (p.sy(core.position.y) - rr).toInt(), (rr * 2).toInt(), (rr * 2).toInt(), -90, (360 * core.charge).toInt())
            }
        }

        g.paint = RadialGradientPaint(Point2D.Float(width / 2f, height / 2f), width * 0.72f, floatArrayOf(0.50f, 1.0f), arrayOf(Color(0, 0, 0, 0), Color(0, 0, 0, 150)))
        g.fillRect(0, 0, width, height)

        val font = hudFont(16)
        g.font = font.deriveFont(Font.BOLD, 25f); g.color = p.color(Palette.INK.toLong(), 225)
        g.drawString("W O R L D", 50, 64)
        g.font = font.deriveFont(Font.PLAIN, 15f); g.color = p.color(Palette.MUTED.toLong(), 180)
        g.drawString("第 ${"%02d".format(world.domain)} 域  /  光路共振", 50, 96)
        g.drawString("转动镜面，让光抵达所有星核", 50, 122)
        g.textRight("星核 ${world.litCount} / ${world.cores.size}", width - 52, 66)
        g.textRight("分数 ${world.score}", width - 52, 94)
        g.color = p.color(Palette.MUTED.toLong(), 110)
        g.drawString("拖动镜面旋转  ·  轻触微调  ·  分光棱镜会改变颜色", 50, height - 42)
        g.dispose()
        return img
    }

    private fun Graphics2D.textRight(text: String, right: Int, y: Int) {
        drawString(text, right - fontMetrics.stringWidth(text), y)
    }

    private fun hudFont(size: Int): Font {
        val families = GraphicsEnvironment.getLocalGraphicsEnvironment().availableFontFamilyNames.toSet()
        val candidates = listOf("Noto Sans CJK SC", "Noto Sans SC", "Source Han Sans SC", "WenQuanYi Micro Hei")
        return Font(candidates.firstOrNull { families.contains(it) } ?: Font.SANS_SERIF, Font.PLAIN, size)
    }
}