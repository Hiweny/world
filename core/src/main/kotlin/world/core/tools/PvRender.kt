package world.core.tools

import world.core.Palette
import world.core.shape.Burst
import world.core.shape.SShape
import world.core.shape.ShapeField
import world.core.shape.Socket
import world.core.shape.ZoneStyle
import world.core.shape.Zones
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
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.sin

/**
 * 把「形域」世界渲染成图／帧。
 * 安卓端用同一套几何公式，所以这里看到的就是 APK 里的画面。
 *
 * 用法：
 *   :core:pv        生成 240 帧 + 静帧（用于宣传片与验收）
 */
object PvRender {

    private const val VIEW_W = 330.0
    private const val ISO = 0.78          // 等距压扁
    private const val CELL = 44.0
    private const val LIFT = 13.0          // 色块厚度（世界单位）

    private class Cam(val cx: Double, val cy: Double, val w: Int, val h: Int) {
        val scale = min(w / VIEW_W, h / (VIEW_W * ISO))
        fun sx(x: Double) = (w / 2.0 + (x - cx) * scale).toFloat()
        fun sy(y: Double) = (h / 2.0 + (y - cy) * scale * ISO).toFloat()
        fun u(v: Double) = (v * scale).toFloat()
        fun v(v: Double) = (v * scale * ISO).toFloat()
    }

    private fun rgb(c: Long, a: Int = 255): Color {
        val v = c.toInt()
        return Color((v shr 16) and 0xFF, (v shr 8) and 0xFF, v and 0xFF, a.coerceIn(0, 255))
    }

    @JvmStatic
    fun main(args: Array<String>) {
        val out = File(if (args.isNotEmpty()) args[0] else "build/pv")
        out.mkdirs()
        val w = 1280
        val h = 720
        val field = ShapeField(20261227L)
        val fps = 30
        val seconds = 9
        val total = fps * seconds

        // 剧本：先往右走，变成方块，嵌进第一个方形缺口，再变三角，继续往里
        val targets = ArrayList<Socket>()
        writeStills(field, out, w, h)
        for (frame in 0 until total) {
            val t = frame.toDouble() / fps
            var ix = 0.0
            var iy = 0.0
            val target = chooseTarget(field, targets)
            if (t < 1.2) {
                ix = 1.0; iy = 0.35
            } else if (target != null) {
                if (field.shape != target.shape) field.setShape(target.shape)
                val dx = target.x - field.px
                val dy = target.y - field.py
                val d = kotlin.math.hypot(dx, dy)
                if (d > 6.0) { ix = dx / d; iy = dy / d }
                if (d < 9.0) targets.add(target)
            } else {
                ix = 0.8; iy = 0.2
            }
            if (t > 6.5 && t < 6.8) field.dash()
            field.update(1.0 / fps, ix, iy)

            val img = render(field, w, h)
            ImageIO.write(img, "png", File(out, "f%03d.png".format(frame)))
        }
        println("frames written to ${out.absolutePath}")
    }

    private fun chooseTarget(field: ShapeField, done: List<Socket>): Socket? {
        val near = field.socketsNear(field.px, field.py)
            .filter { !it.filled && !done.contains(it) }
            .minByOrNull { kotlin.math.hypot(it.x - field.px, it.y - field.py) }
        if (near != null) return near
        // 附近没有就朝右前方找一格
        for (dy in -1..1) for (dx in 0..2) {
            val gx = floor(field.px / ShapeField.GRID).toInt() + dx
            val gy = floor(field.py / ShapeField.GRID).toInt() + dy
            val s = field.socketAt(gx, gy) ?: continue
            if (!s.filled && !done.contains(s)) return s
        }
        return null
    }

    private fun writeStills(field: ShapeField, out: File, w: Int, h: Int) {
        val f = ShapeField(20261227L)
        f.restore(70.0, 50.0, SShape.SQUARE, 0, 0)
        for (i in 0 until 40) f.update(1.0 / 30, 0.6, 0.2)
        ImageIO.write(render(f, w, h), "png", File(out, "still-01.png"))
        println("still 01 ok")
    }

    private fun render(field: ShapeField, w: Int, h: Int): BufferedImage {
        val img = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
        val g = img.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE)
        g.color = Color.BLACK
        g.fillRect(0, 0, w, h)

        val cam = Cam(field.px, field.py, w, h)
        val left = field.px - VIEW_W
        val right = field.px + VIEW_W
        val top = field.py - VIEW_W
        val bottom = field.py + VIEW_W

        val zx0 = floor(left / Zones.SIZE).toInt()
        val zx1 = floor(right / Zones.SIZE).toInt()
        val zy0 = floor(top / Zones.SIZE).toInt()
        val zy1 = floor(bottom / Zones.SIZE).toInt()

        // 1) 色块：格子里的立体板
        for (zy in zy0..zy1) for (zx in zx0..zx1) {
            val style = Zones.at(zx * Zones.SIZE + 1, zy * Zones.SIZE + 1, field.seed)
            drawBlocks(g, cam, zx, zy, style, field.seed)
        }

        // 2) 域里的长直线
        for (zy in zy0..zy1) for (zx in zx0..zx1) {
            val style = Zones.at(zx * Zones.SIZE + 1, zy * Zones.SIZE + 1, field.seed)
            drawZoneLines(g, cam, zx, zy, style, field.seed)
        }

        // 3) 缺口
        val gx0 = floor(left / ShapeField.GRID).toInt() - 1
        val gx1 = floor(right / ShapeField.GRID).toInt() + 1
        val gy0 = floor(top / ShapeField.GRID).toInt() - 1
        val gy1 = floor(bottom / ShapeField.GRID).toInt() + 1
        for (gy in gy0..gy1) for (gx in gx0..gx1) {
            val s = field.socketAt(gx, gy) ?: continue
            drawSocket(g, cam, s)
        }

        // 4) 嵌入时的爆炸几何
        for (b in field.bursts) drawBurst(g, cam, b)

        // 5) 玩家：纯色块
        drawPlayer(g, cam, field)

        // 6) HUD
        val font = hudFont()
        g.font = font.deriveFont(Font.BOLD, 18f)
        g.color = rgb(Palette.INK.toLong(), 220)
        g.drawString("S H A P E   F I E L D", 34f, 44f)
        g.font = font.deriveFont(Font.PLAIN, 14f)
        g.color = rgb(Palette.INK.toLong(), 120)
        val stat = "嵌入 ${field.fitted}   分数 ${field.score}"
        val tw = g.fontMetrics.stringWidth(stat)
        g.drawString(stat, w - 34f - tw, 44f)

        g.dispose()
        return img
    }

    private fun drawBlocks(g: Graphics2D, cam: Cam, zx: Int, zy: Int, style: ZoneStyle, seed: Long) {
        val baseX = zx * Zones.SIZE
        val baseY = zy * Zones.SIZE
        var i = 0
        var j = 0
        while (i * CELL < Zones.SIZE) {
            while (j * CELL < Zones.SIZE) {
                val cx = baseX + i * CELL
                val cy = baseY + j * CELL
                var h = seed xor ((cx.toLong()) * 0x9E3779B1L) xor ((cy.toLong()) * 0xC2B2AE3DL)
                h = h xor (h ushr 31); h *= 0xBF58476D1CE4E5B9uL.toLong(); h = h xor (h ushr 29)
                val filled = if (style.dense) (h and 3L) == 0L else (h and 7L) == 0L
                if (filled) drawSlab(g, cam, cx, cy, CELL, style.fill, 34)
                j++
            }
            j = 0
            i++
        }
    }

    /** 一块带厚度的色块：顶面 + 两个侧面。 */
    private fun drawSlab(g: Graphics2D, cam: Cam, x: Double, y: Double, size: Double, color: Long, alpha: Int) {
        val x1 = x + size
        val y1 = y + size
        // 顶面
        val p = Path2D.Float()
        p.moveTo(cam.sx(x), cam.sy(y))
        p.lineTo(cam.sx(x1), cam.sy(y))
        p.lineTo(cam.sx(x1), cam.sy(y1))
        p.lineTo(cam.sx(x), cam.sy(y1))
        p.closePath()
        g.color = rgb(color, alpha)
        g.fill(p)
        // 侧面（向下挤出，制造厚度）
        val side = Path2D.Float()
        side.moveTo(cam.sx(x), cam.sy(y1))
        side.lineTo(cam.sx(x1), cam.sy(y1))
        side.lineTo(cam.sx(x1), cam.sy(y1) + cam.v(LIFT))
        side.lineTo(cam.sx(x), cam.sy(y1) + cam.v(LIFT))
        side.closePath()
        g.color = rgb(color, (alpha * 0.55).toInt())
        g.fill(side)
        // 顶面描边
        g.color = rgb(color, (alpha * 2.4).toInt().coerceAtMost(210))
        g.stroke = BasicStroke(1.1f)
        g.draw(p)
    }

    private fun drawZoneLines(g: Graphics2D, cam: Cam, zx: Int, zy: Int, style: ZoneStyle, seed: Long) {
        val x0 = zx * Zones.SIZE
        val y0 = zy * Zones.SIZE
        val x1 = x0 + Zones.SIZE
        val y1 = y0 + Zones.SIZE
        val alpha = 105

        g.color = rgb(style.main, alpha)
        g.stroke = BasicStroke(1.6f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)

        when (style.kind) {
            0 -> { // 网格：两个方向的长直线，贯穿整个域
                val over = Zones.SIZE * 0.08
                var k = 0
                while (x0 + k * 62 <= x1) {
                    val x = x0 + k * 62
                    g.draw(Line2D.Float(cam.sx(x), cam.sy(y0 - over), cam.sx(x), cam.sy(y1 + over)))
                    k++
                }
                var m = 0
                while (y0 + m * 62 <= y1) {
                    val y = y0 + m * 62
                    g.draw(Line2D.Float(cam.sx(x0 - over), cam.sy(y), cam.sx(x1 + over), cam.sy(y)))
                    m++
                }
            }
            1 -> { // 斜网：45° 两组平行线
                val over = Zones.SIZE * 0.10
                var c = -Zones.SIZE
                while (c < Zones.SIZE) {
                    g.draw(Line2D.Float(cam.sx(x0 + c - over), cam.sy(y0 - over), cam.sx(x0 + c + Zones.SIZE + over), cam.sy(y1 + over)))
                    g.draw(Line2D.Float(cam.sx(x0 + c - over), cam.sy(y1 + over), cam.sx(x0 + c + Zones.SIZE + over), cam.sy(y0 - over)))
                    c += 74.0
                }
            }
            2 -> { // 放射：从域心射出的长直线
                val cxm = x0 + Zones.SIZE / 2
                val cym = y0 + Zones.SIZE / 2
                for (k in 0 until 12) {
                    val a = k * PI / 6.0 + style.angle
                    g.draw(Line2D.Float(
                        cam.sx(cxm), cam.sy(cym),
                        cam.sx(cxm + cos(a) * Zones.SIZE * 0.78), cam.sy(cym + sin(a) * Zones.SIZE * 0.78)
                    ))
                }
            }
            else -> { // 人字：一条长链折线
                var x = x0 - 40
                var up = true
                var prevX = x
                var prevY = if (up) y0 + 60 else y0 + Zones.SIZE - 60
                while (x < x1 + 40) {
                    x += 78
                    val y = if (up) y0 + Zones.SIZE - 60 else y0 + 60
                    g.draw(Line2D.Float(cam.sx(prevX), cam.sy(prevY), cam.sx(x), cam.sy(y)))
                    prevX = x; prevY = y; up = !up
                }
            }
        }
    }

    private fun drawSocket(g: Graphics2D, cam: Cam, s: Socket) {
        val shapePath = shapePath(cam, s.x, s.y, s.r, s.shape, 0.0)
        // 缺口底色：把线“切断”
        g.color = Color.BLACK
        g.fill(shapePath)
        if (s.filled) {
            g.color = rgb(s.color, 235)
            g.fill(shapePath)
            g.color = rgb(Palette.INK.toLong(), 200)
            g.stroke = BasicStroke(2f)
            g.draw(shapePath)
        } else {
            g.color = rgb(s.color, (140 + s.flash * 100).toInt().coerceAtMost(255))
            g.stroke = BasicStroke(2.2f)
            g.draw(shapePath)
            // 内部再套一层，提示“这是要嵌进去的槽”
            val inner = shapePath(cam, s.x, s.y, s.r * 0.62, s.shape, 0.0)
            g.color = rgb(s.color, 60)
            g.stroke = BasicStroke(1.1f)
            g.draw(inner)
        }
        if (s.flash > 0.01) {
            s.flash = (s.flash - 0.02).coerceAtLeast(0.0)
            g.color = rgb(s.color, (70 * s.flash).toInt())
            g.stroke = BasicStroke(1f)
            g.draw(Ellipse2D.Float(cam.sx(s.x) - cam.u(s.r * 2.4), cam.sy(s.y) - cam.v(s.r * 2.4), cam.u(s.r * 4.8), cam.v(s.r * 4.8)))
        }
    }

    private fun drawBurst(g: Graphics2D, cam: Cam, b: Burst) {
        val r = b.t * 46.0
        g.color = rgb(b.color, ((1.0 - b.t) * 180).toInt())
        g.stroke = BasicStroke(2f)
        for (k in 0 until 2) {
            val p = shapePath(cam, b.x, b.y, r + k * 8.0, b.shape, b.t * 0.8)
            g.draw(p)
        }
    }

    private fun drawPlayer(g: Graphics2D, cam: Cam, field: ShapeField) {
        val r = field.radius
        val p = shapePath(cam, field.px, field.py, r, field.shape, field.heading)
        // 侧面（向下挤出）
        val side = Path2D.Float()
        side.moveTo(cam.sx(field.px - r), cam.sy(field.py + r))
        side.lineTo(cam.sx(field.px + r), cam.sy(field.py + r))
        side.lineTo(cam.sx(field.px + r), cam.sy(field.py + r) + cam.v(r * 0.55))
        side.lineTo(cam.sx(field.px - r), cam.sy(field.py + r) + cam.v(r * 0.55))
        side.closePath()
        g.color = rgb(Palette.PINK.toLong(), 90)
        g.fill(side)

        g.color = rgb(Palette.PINK.toLong(), 240)
        g.fill(p)
        g.color = rgb(Palette.INK.toLong(), 235)
        g.stroke = BasicStroke(2.2f)
        g.draw(p)

        // 方向指示：一小段线，而不是把玩家做成针
        g.color = rgb(Palette.INK.toLong(), 150)
        g.stroke = BasicStroke(1.6f)
        g.draw(Line2D.Float(
            cam.sx(field.px), cam.sy(field.py),
            cam.sx(field.px + cos(field.heading) * r * 1.7), cam.sy(field.py + sin(field.heading) * r * 1.7)
        ))
    }

    private fun shapePath(cam: Cam, x: Double, y: Double, r: Double, shape: SShape, rot: Double): Path2D.Float {
        val p = Path2D.Float()
        when (shape) {
            SShape.CIRCLE -> {
                p.append(Ellipse2D.Float(cam.sx(x) - cam.u(r), cam.sy(y) - cam.v(r), cam.u(r * 2), cam.v(r * 2)), false)
            }
            SShape.SQUARE -> {
                p.moveTo(cam.sx(x - r), cam.sy(y - r))
                p.lineTo(cam.sx(x + r), cam.sy(y - r))
                p.lineTo(cam.sx(x + r), cam.sy(y + r))
                p.lineTo(cam.sx(x - r), cam.sy(y + r))
                p.closePath()
            }
            SShape.TRIANGLE -> {
                for (k in 0..2) {
                    val a = rot + k * 2.0 * PI / 3.0 - PI / 2
                    val px = cam.sx(x + cos(a) * r * 1.15)
                    val py = cam.sy(y + sin(a) * r * 1.15)
                    if (k == 0) p.moveTo(px, py) else p.lineTo(px, py)
                }
                p.closePath()
            }
        }
        return p
    }

    private fun hudFont(): Font {
        val families = GraphicsEnvironment.getLocalGraphicsEnvironment().availableFontFamilyNames.toSet()
        val candidates = listOf("Noto Sans CJK SC", "Noto Sans SC", "Source Han Sans SC", "WenQuanYi Micro Hei")
        return Font(candidates.firstOrNull { families.contains(it) } ?: Font.SANS_SERIF, Font.PLAIN, 14)
    }
}