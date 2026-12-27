package world.core.tools

import world.core.Palette
import world.core.world.Chunk
import world.core.world.Note
import world.core.world.Vec2
import world.core.world.World
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Font
import java.awt.Graphics2D
import java.awt.GraphicsEnvironment
import java.awt.RenderingHints
import java.awt.geom.Ellipse2D
import java.awt.geom.Line2D
import java.awt.geom.Path2D
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.floor
import kotlin.math.min

/** 无设备出图。与安卓端共用同一份 World 与生成器；看到的就是 APK 里会跑的世界。 */
object FrameDump {

    private const val VIEW_W = 150.0

    @JvmStatic
    fun main(args: Array<String>) {
        val out = File(if (args.isNotEmpty()) args[0] else "build/frames")
        out.mkdirs()
        val width = if (args.size >= 4) args[2].toInt() else 1600
        val height = if (args.size >= 4) args[3].toInt() else 900

        val shots = listOf(
            Triple(0.0, 0.0, 0.0),
            Triple(430.0, 260.0, 1.0),
            Triple(-780.0, -540.0, 2.0)
        )
        for ((i, s) in shots.withIndex()) {
            val world = World(seed = 20261227L)
            world.restorePlayer(48.0 + s.first, 48.0 + s.second, 0.4)
            repeat(140) { world.update(0.016, 0.0, 0.0) }
            if (s.third > 0.5) {
                world.pulse()
                repeat(16) { world.update(0.016, 0.0, 0.0) }
            }
            val file = File(out, "world-%02d.png".format(i))
            ImageIO.write(render(world, width, height), "png", file)
            println("wrote ${file.absolutePath}  awakened=${world.awakened} chunks=${world.chunks.size}")
        }
    }

    private class Cam(val cx: Double, val cy: Double, val w: Int, val h: Int) {
        val scale = min(w / VIEW_W, h / (VIEW_W * h.toDouble() / w))
        fun sx(x: Double) = (w / 2.0 + (x - cx) * scale).toFloat()
        fun sy(y: Double) = (h / 2.0 + (y - cy) * scale).toFloat()
        fun u(v: Double) = (v * scale).toFloat()
    }

    private fun rgb(c: Long, a: Int = 255): Color {
        val v = c.toInt()
        return Color((v ushr 16) and 0xFF, (v ushr 8) and 0xFF, v and 0xFF, a.coerceIn(0, 255))
    }

    private fun render(world: World, width: Int, height: Int): BufferedImage {
        val img = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
        val g = img.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE)
        g.color = Color.BLACK
        g.fillRect(0, 0, width, height)

        val cam = Cam(world.playerX, world.playerY, width, height)
        val pcx = floor(world.playerX / Chunk.SIZE).toInt()
        val pcy = floor(world.playerY / Chunk.SIZE).toInt()

        drawLayer(g, world, cam, pcx, pcy, parallax = 0.86, alphaScale = 0.5, widthScale = 1f)
        drawLayer(g, world, cam, pcx, pcy, parallax = 1.0, alphaScale = 1.55, widthScale = 1.35f)

        for (dy in -2..2) for (dx in -2..2) {
            val chunk = world.chunk(pcx + dx, pcy + dy)
            for (note in chunk.notes) drawNote(g, cam, world, chunk, note)
        }

        for (dy in -2..2) for (dx in -2..2) {
            val chunk = world.chunk(pcx + dx, pcy + dy)
            for (core in chunk.cores) {
                val x = cam.sx(core.at.x); val y = cam.sy(core.at.y)
                val r = cam.u(2.2)
                val path = Path2D.Float()
                path.moveTo(x, y - r); path.lineTo(x + r, y); path.lineTo(x, y + r); path.lineTo(x - r, y)
                path.closePath()
                g.color = rgb(core.rule.rgb, (150 + core.flash * 105).toInt())
                g.stroke = BasicStroke(1.4f)
                g.draw(path)
                if (core.flash > 0.05) {
                    g.color = rgb(core.rule.rgb, (60 * core.flash).toInt())
                    g.draw(Ellipse2D.Float(x - cam.u(core.radius), y - cam.u(core.radius), cam.u(core.radius * 2), cam.u(core.radius * 2)))
                }
                g.font = hud(9)
                g.color = rgb(core.rule.rgb, 130)
                g.drawString(core.rule.cn, x - 4f, y + cam.u(5.4))
            }
        }

        for (w in world.waves) {
            val x = cam.sx(w.x); val y = cam.sy(w.y)
            g.color = rgb(Palette.ROSE.toLong(), (120 * w.energy).toInt().coerceIn(10, 140))
            g.stroke = BasicStroke(1.1f)
            g.draw(Ellipse2D.Float(x - cam.u(w.radius), y - cam.u(w.radius), cam.u(w.radius * 2), cam.u(w.radius * 2)))
            g.color = rgb(Palette.ROSE.toLong(), (36 * w.energy).toInt())
            g.stroke = BasicStroke(6f)
            g.draw(Ellipse2D.Float(x - cam.u(w.radius), y - cam.u(w.radius), cam.u(w.radius * 2), cam.u(w.radius * 2)))
        }

        // 玩家
        val px = cam.sx(world.playerX); val py = cam.sy(world.playerY)
        val dir = Vec2.fromAngle(world.playerAngle)
        val perp = Vec2(-dir.y, dir.x)
        val tip = Vec2(world.playerX, world.playerY) + dir * 4.6
        val back = Vec2(world.playerX, world.playerY) - dir * 1.6
        val p1 = Path2D.Float()
        p1.moveTo(cam.sx(tip.x), cam.sy(tip.y))
        p1.lineTo(cam.sx(back.x + perp.x * 1.5), cam.sy(back.y + perp.y * 1.5))
        p1.lineTo(cam.sx(back.x - perp.x * 1.5), cam.sy(back.y - perp.y * 1.5))
        p1.closePath()
        g.color = rgb(Palette.INK.toLong(), 245)
        g.fill(p1)
        g.color = rgb(Palette.ROSE.toLong(), 255)
        g.fill(Ellipse2D.Float(px - 2.4f, py - 2.4f, 4.8f, 4.8f))
        g.color = rgb(Palette.INK.toLong(), 55)
        g.stroke = BasicStroke(1f)
        g.draw(Ellipse2D.Float(px - cam.u(4.2), py - cam.u(4.2), cam.u(8.4), cam.u(8.4)))

        drawHud(g, world, width, height)
        g.dispose()
        return img
    }

    private fun drawLayer(
        g: Graphics2D, world: World, cam: Cam, pcx: Int, pcy: Int,
        parallax: Double, alphaScale: Double, widthScale: Float
    ) {
        val shiftX = world.playerX * (1.0 - parallax)
        val shiftY = world.playerY * (1.0 - parallax)
        for (dy in -2..2) for (dx in -2..2) {
            val chunk = world.chunk(pcx + dx, pcy + dy)
            for (poly in chunk.polys) {
                val path = Path2D.Float()
                var i = 0
                while (i + 1 < poly.points.size) {
                    val x = cam.sx(poly.points[i] + shiftX)
                    val y = cam.sy(poly.points[i + 1] + shiftY)
                    if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                    i += 2
                }
                path.closePath()
                g.color = rgb(poly.rgb, (poly.alpha * alphaScale).toInt().coerceAtMost(52))
                g.fill(path)
            }
            for (seg in chunk.segs) {
                g.color = rgb(seg.rgb, (seg.alpha * alphaScale).toInt().coerceAtMost(210))
                g.stroke = BasicStroke(
                    maxOf(0.7f, seg.width * widthScale),
                    BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND
                )
                g.draw(
                    Line2D.Float(
                        cam.sx(seg.ax + shiftX), cam.sy(seg.ay + shiftY),
                        cam.sx(seg.bx + shiftX), cam.sy(seg.by + shiftY)
                    )
                )
            }
        }
    }

    private fun drawNote(g: Graphics2D, cam: Cam, world: World, chunk: Chunk, note: Note) {
        val pos = note.position
        val angle = note.drawAngle
        val dir = Vec2.fromAngle(angle)
        val perp = Vec2(-dir.y, dir.x)
        val halfLen = note.length * 0.5 * note.scale
        val halfTh = note.thickness * 0.5
        val a = pos - dir * halfLen
        val b = pos + dir * halfLen
        val alpha = if (note.awake) 225 else 70

        if (note.awake && note.glow > 0.02) {
            g.color = rgb(note.rgb, (90 * note.glow).toInt())
            g.stroke = BasicStroke(cam.u(3.4), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
            g.draw(Line2D.Float(cam.sx(a.x), cam.sy(a.y), cam.sx(b.x), cam.sy(b.y)))
        }

        val quad = Path2D.Float()
        quad.moveTo(cam.sx(a.x + perp.x * halfTh), cam.sy(a.y + perp.y * halfTh))
        quad.lineTo(cam.sx(b.x + perp.x * halfTh), cam.sy(b.y + perp.y * halfTh))
        quad.lineTo(cam.sx(b.x - perp.x * halfTh), cam.sy(b.y - perp.y * halfTh))
        quad.lineTo(cam.sx(a.x - perp.x * halfTh), cam.sy(a.y - perp.y * halfTh))
        quad.closePath()
        g.color = rgb(note.rgb, alpha)
        g.fill(quad)

        g.color = rgb(Palette.INK.toLong(), if (note.awake) 85 else 22)
        g.stroke = BasicStroke(0.8f)
        g.draw(Line2D.Float(cam.sx(a.x), cam.sy(a.y), cam.sx(b.x), cam.sy(b.y)))
    }

    private fun drawHud(g: Graphics2D, world: World, width: Int, height: Int) {
        val f = hud(13)
        g.font = f.deriveFont(Font.BOLD, 18f)
        g.color = rgb(Palette.INK.toLong(), 225)
        g.drawString("W O R L D", 34f, 46f)
        g.font = f
        g.color = rgb(Palette.INK.toLong(), 115)
        g.drawString("叫醒 ${world.awakened}    光种 ${world.seeds}", 34f, 68f)

        g.color = rgb(Palette.INK.toLong(), 70)
        g.drawString("拖动移动  ·  轻触脉冲  ·  点规则核改写这一片的律法", 34f, height - 26f)

        val cx = width - 74f
        val cy = height - 74f
        g.color = rgb(Palette.INK.toLong(), 50)
        g.stroke = BasicStroke(1.2f)
        g.draw(Ellipse2D.Float(cx - 26f, cy - 26f, 52f, 52f))
        g.color = rgb(Palette.ROSE.toLong(), 200)
        g.draw(Ellipse2D.Float(cx - 13f, cy - 13f, 26f, 26f))
        g.fill(Ellipse2D.Float(cx - 3f, cy - 3f, 6f, 6f))
    }

    private fun hud(size: Int): Font {
        val families = GraphicsEnvironment.getLocalGraphicsEnvironment().availableFontFamilyNames.toSet()
        val candidates = listOf("Noto Sans CJK SC", "Noto Sans SC", "Source Han Sans SC", "WenQuanYi Micro Hei")
        return Font(candidates.firstOrNull { families.contains(it) } ?: Font.SANS_SERIF, Font.PLAIN, size)
    }
}