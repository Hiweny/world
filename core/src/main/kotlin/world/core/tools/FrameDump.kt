package world.core.tools

import world.core.Camera
import world.core.Geometry
import world.core.Palette
import world.core.World
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Font
import java.awt.Graphics2D
import java.awt.GraphicsEnvironment
import java.awt.RadialGradientPaint
import java.awt.RenderingHints
import java.awt.geom.Ellipse2D
import java.awt.geom.Line2D
import java.awt.geom.Point2D
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO

/**
 * 无设备出图：把世界在纯 JVM 上渲染成 PNG。
 *
 * 这不是"设计稿"，是引擎真实输出。CI 每次构建都会跑一遍，
 * 所以仓库里看到的图永远是这一版规则算出来的。
 *
 * 用法： ./gradlew :core:frames     （输出到 core/build/frames）
 */
object FrameDump {

    private var W = 1600
    private var H = 900

    @JvmStatic
    fun main(args: Array<String>) {
        val outDir = File(if (args.isNotEmpty()) args[0] else "build/frames")
        outDir.mkdirs()
        if (args.size >= 4) {
            W = args[2].toInt()
            H = args[3].toInt()
        }

        val seed = if (args.size > 1) args[1].toLong() else 20261227L
        val world = World.fittedTo(W.toFloat(), H.toFloat(), World.DEFAULT_ROWS, seed)
        val camera = Camera(
            centerX = world.lattice.width / 2.0,
            centerY = world.lattice.height / 2.0,
            zoom = 1.0
        )

        val shots = longArrayOf(600, 1500, 2400, 3600)
        for (target in shots) {
            while (world.tick < target) world.step()
            val img = render(world, camera)
            val f = File(outDir, "world_%04d.png".format(world.tick))
            ImageIO.write(img, "png", f)
            println("wrote ${f.absolutePath}  gen=${world.generation}  rules=${world.rules.label}")
        }
    }

    private fun render(world: World, camera: Camera): BufferedImage {
        val img = BufferedImage(W, H, BufferedImage.TYPE_INT_RGB)
        val g = img.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.color = Color(Palette.BG, true)
        g.fillRect(0, 0, W, H)

        val p = camera.projector(world.lattice.width, world.lattice.height, W.toFloat(), H.toFloat())
        val lat = world.lattice
        val halfW = lat.width / 2.0
        val halfH = lat.height / 2.0
        // 点的像素大小跟着缩放走，换分辨率不会糊掉
        val unit = (p.scale / 22.0).toFloat().coerceIn(0.7f, 2.2f)

        // 1. 暗纹：未点亮的晶格
        g.color = Color(Palette.GHOST, true).let { Color(it.red, it.green, it.blue, 60) }
        for (i in 0 until lat.count) {
            val x = p.sx(lat.x(i))
            val y = p.sy(lat.y(i))
            g.fill(Ellipse2D.Float(x - 0.9f * unit, y - 0.9f * unit, 1.8f * unit, 1.8f * unit))
        }

        // 2. 余温
        g.color = Color(Palette.REFRACT, true).let { Color(it.red, it.green, it.blue, 55) }
        for (i in Geometry.afterglowCells(world)) {
            val x = p.sx(lat.x(i))
            val y = p.sy(lat.y(i))
            g.fill(Ellipse2D.Float(x - unit, y - unit, 2f * unit, 2f * unit))
        }

        // 3. 最前沿：两遍线，宽的淡、窄的亮
        val seg = Geometry.leadingSegments(world)
        val lines = ArrayList<Line2D.Float>(seg.size / 2)
        var i = 0
        while (i + 1 < seg.size) {
            val a = seg[i]
            val b = seg[i + 1]
            val dx = lat.x(a) - lat.x(b)
            val dy = lat.y(a) - lat.y(b)
            // 跨接缝的边不画长线（v0.2 会做真正的环绕绘制）
            if (Math.abs(dx) > halfW || Math.abs(dy) > halfH) {
                i += 2
                continue
            }
            lines.add(
                Line2D.Float(p.sx(lat.x(a)), p.sy(lat.y(a)), p.sx(lat.x(b)), p.sy(lat.y(b)))
            )
            i += 2
        }

        g.stroke = BasicStroke(7.0f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
        g.color = Color(0.84f, 0.93f, 0.94f, 0.055f)
        for (l in lines) g.draw(l)

        g.stroke = BasicStroke(1.1f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
        g.color = Color(Palette.CREST, true).let { Color(it.red, it.green, it.blue, 170) }
        for (l in lines) g.draw(l)

        // 4. 前沿点
        val lead = Geometry.leadingCells(world)
        g.color = Color(0.84f, 0.93f, 0.94f, 0.10f)
        for (c in lead) {
            val x = p.sx(lat.x(c))
            val y = p.sy(lat.y(c))
            g.fill(Ellipse2D.Float(x - 4.0f * unit, y - 4.0f * unit, 8.0f * unit, 8.0f * unit))
        }
        g.color = Color(Palette.CREST, true)
        for (c in lead) {
            val x = p.sx(lat.x(c))
            val y = p.sy(lat.y(c))
            g.fill(Ellipse2D.Float(x - 1.5f * unit, y - 1.5f * unit, 3.0f * unit, 3.0f * unit))
        }

        // 5. 波带的尾巴（暖色，渐隐）
        val ex = world.rules.excite
        g.color = Color(Palette.WAVE, true).let { Color(it.red, it.green, it.blue, 70) }
        for (c in Geometry.tailCells(world)) {
            val age = world.state[c].toInt()
            val a = (150.0 * (1.0 - (age - 1).toDouble() / (ex - 1).coerceAtLeast(1))).toInt()
            g.color = Color(Palette.WAVE, true).let { Color(it.red, it.green, it.blue, a.coerceIn(0, 200)) }
            val x = p.sx(lat.x(c))
            val y = p.sy(lat.y(c))
            g.fill(Ellipse2D.Float(x - 1.2f * unit, y - 1.2f * unit, 2.4f * unit, 2.4f * unit))
        }

        // 6. 心跳
        for (s in world.sources) {
            val x = p.sx(lat.x(s.cell))
            val y = p.sy(lat.y(s.cell))
            g.color = Color(Palette.CORE, true).let { Color(it.red, it.green, it.blue, 100) }
            g.stroke = BasicStroke(1.2f)
            g.draw(Ellipse2D.Float(x - 10f, y - 10f, 20f, 20f))
            g.color = Color(Palette.CORE, true)
            g.fill(Ellipse2D.Float(x - 2.0f, y - 2.0f, 4.0f, 4.0f))
        }

        // 7. 暗角
        val vignette = RadialGradientPaint(
            Point2D.Float(W / 2f, H / 2f),
            W * 0.72f,
            floatArrayOf(0.55f, 1.0f),
            arrayOf(Color(0, 0, 0, 0), Color(0, 0, 0, 170))
        )
        g.paint = vignette
        g.fillRect(0, 0, W, H)

        // 8. HUD
        g.color = Color(0, 0, 0, 90)
        g.fillRoundRect(30, 28, 250, 84, 10, 10)
        g.font = hudFont(15)
        g.color = Color(0.84f, 0.93f, 0.94f, 0.78f)
        g.drawString("WORLD", 44, 52)
        g.color = Color(0.84f, 0.93f, 0.94f, 0.38f)
        g.drawString("纪元 ${world.generation}  规则 ${world.rules.label}", 44, 76)
        val m = world.metrics()
        g.drawString("活跃 ${(m.active * 100).toInt()}%   前沿 ${(m.crest * 100).toInt()}%", 44, 100)

        g.dispose()
        return img
    }

    /** 优先用带中文字形的字体，找不到就退回等宽（CI 上装了 fonts-noto-cjk）。 */
    private fun hudFont(size: Int): Font {
        val families = GraphicsEnvironment.getLocalGraphicsEnvironment()
            .availableFontFamilyNames.toSet()
        val candidates = listOf(
            "Noto Sans CJK SC", "Noto Sans SC", "Source Han Sans SC",
            "WenQuanYi Micro Hei", "Sarasa Mono SC"
        )
        val name = candidates.firstOrNull { families.contains(it) } ?: Font.MONOSPACED
        return Font(name, Font.PLAIN, size)
    }
}