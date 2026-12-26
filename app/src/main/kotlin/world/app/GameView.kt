package world.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import world.core.Palette
import world.core.optics.GameWorld
import world.core.optics.LightColor
import world.core.optics.Mirror
import world.core.optics.NodeKind
import world.core.optics.Vec2
import world.core.optics.angleDistance

/**
 * v0.2 的游戏窗口。
 *
 * 旧版是"观察格点"；这里是"转动真实镜面，接通真实光路"。
 * 所有光束直接来自 core 的求交结果，画面和判定不可能不一致。
 */
class GameView(context: Context) : SurfaceView(context), SurfaceHolder.Callback, Runnable {

    private val prefs = context.getSharedPreferences("world-save", Context.MODE_PRIVATE)
    private var seed = prefs.getLong("seed", 20261227L)
    private var domain = prefs.getInt("domain", 1).coerceIn(1, 9999)
    private var carriedScore = prefs.getInt("score", 0)
    private var bestScore = prefs.getInt("best", 0)
    private var initialized = false

    private var game = GameWorld.create(180.0, 90.0, seed, domain, carriedScore)
    private var worldHeight = 90.0
    private var worldWidth = 180.0

    private var thread: Thread? = null
    @Volatile private var running = false
    @Volatile private var paused = false
    @Volatile private var speed = 1
    private val actions = ConcurrentLinkedQueue<Runnable>()

    private var lastNanos = 0L
    private var visualTime = 0.0
    private var density = resources.displayMetrics.density
    private var scale = 1f
    private var offsetX = 0f
    private var offsetY = 0f

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    }
    private val title = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
    }
    private val path = Path()

    private var selected: Mirror? = null
    private var dragging = false
    private var dragChanged = false
    private var downX = 0f
    private var downY = 0f
    private var lastTapTime = 0L
    private var completionStarted = 0L
    private var wasComplete = false

    // 命中区域每帧按当前屏幕计算，不用固定像素猜位置
    private var resetRect = RectF()
    private var hintRect = RectF()
    private var pauseRect = RectF()
    private var freshRect = RectF()

    init {
        holder.addCallback(this)
        isFocusable = true
        keepScreenOn = true
    }

    fun resume() {
        lastNanos = System.nanoTime()
    }

    fun pause() {
        save()
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        val frame = holder.surfaceFrame
        if (!initialized && frame.width() > 0 && frame.height() > 0) {
            createForAspect(frame.width(), frame.height())
            initialized = true
        }
        running = true
        lastNanos = System.nanoTime()
        thread = Thread(this, "world-game").also { it.start() }
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        updateProjection(width, height)
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        running = false
        thread?.interrupt()
        try { thread?.join(700) } catch (_: InterruptedException) {}
        thread = null
        save()
    }

    private fun createForAspect(w: Int, h: Int) {
        worldHeight = 90.0
        worldWidth = worldHeight * w.toDouble() / h.toDouble()
        game = GameWorld.create(worldWidth, worldHeight, seed, domain, carriedScore)
        updateProjection(w, h)
    }

    private fun updateProjection(w: Int, h: Int) {
        if (w <= 0 || h <= 0) return
        scale = min(w / worldWidth, h / worldHeight).toFloat()
        offsetX = (w - worldWidth * scale).toFloat() / 2f
        offsetY = (h - worldHeight * scale).toFloat() / 2f
        bgPaint.shader = LinearGradient(
            0f, 0f, w.toFloat(), h.toFloat(),
            Palette.BG_TOP, Palette.BG_BOTTOM, Shader.TileMode.CLAMP
        )
    }

    private fun sx(x: Double) = (offsetX + x * scale).toFloat()
    private fun sy(y: Double) = (offsetY + y * scale).toFloat()
    private fun worldX(x: Float) = (x - offsetX) / scale
    private fun worldY(y: Float) = (y - offsetY) / scale
    private fun u(v: Double) = (v * scale).toFloat()

    private fun color(rgb: Long, alpha: Int = 255): Int {
        val c = rgb.toInt()
        return Color.argb(alpha.coerceIn(0, 255), Color.red(c), Color.green(c), Color.blue(c))
    }
    private fun color(c: LightColor, alpha: Int = 255) = color(c.rgb, alpha)

    override fun run() {
        while (running) {
            val now = System.nanoTime()
            var dt = (now - lastNanos) / 1_000_000_000.0
            lastNanos = now
            if (dt < 0.0) dt = 0.0
            if (dt > 0.08) dt = 0.08
            visualTime += dt

            while (true) actions.poll()?.run() ?: break
            if (!paused) game.update(dt * speed)

            if (game.isComplete && !wasComplete) {
                completionStarted = now
                performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                bestScore = max(bestScore, game.score)
                save()
            }
            wasComplete = game.isComplete

            val canvas = holder.lockCanvas() ?: continue
            try { renderFrame(canvas) } finally { holder.unlockCanvasAndPost(canvas) }
            try { Thread.sleep(8) } catch (_: InterruptedException) { return }
        }
    }

    private fun renderFrame(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        if (bgPaint.shader == null) updateProjection(width, height)
        c.drawRect(0f, 0f, w, h, bgPaint)

        drawBackground(c)
        drawBeams(c)
        drawMirrors(c)
        drawEmitters(c)
        drawCores(c)
        drawHud(c)
        if (game.isComplete) drawCompletion(c)
    }

    // ---------------------------------------------------------------- 背景

    private fun drawBackground(c: Canvas) {
        // 连续斜线，不画点阵；很淡，只负责空间纹理
        line.color = color(Palette.GRID.toLong(), 12)
        line.strokeWidth = 0.65f * density
        var x = -worldHeight
        while (x < worldWidth + worldHeight) {
            c.drawLine(sx(x), sy(0.0), sx(x - worldHeight * 0.6), sy(worldHeight), line)
            x += 13.0
        }

        val centerX = worldWidth * 0.55
        val centerY = worldHeight * 0.50
        val orbitColor = color(Palette.INDIGO.toLong(), 20)
        line.color = orbitColor
        line.strokeWidth = 0.8f * density
        for (r in doubleArrayOf(28.0, 41.0, 61.0)) {
            c.drawCircle(sx(centerX), sy(centerY), u(r), line)
        }

        // 缓慢转动的背景三角，让画面有呼吸但不干扰光路
        val a = visualTime * 0.018
        path.reset()
        for (k in 0..3) {
            val angle = a + k * 2.0 * PI / 3.0
            val px = sx(centerX + cos(angle) * 47.0)
            val py = sy(centerY + sin(angle) * 47.0)
            if (k == 0) path.moveTo(px, py) else path.lineTo(px, py)
        }
        path.close()
        line.color = color(Palette.ROSE.toLong(), 9)
        c.drawPath(path, line)
    }

    // ---------------------------------------------------------------- 光束

    private fun drawBeams(c: Canvas) {
        val beams = game.trace().beams
        beams.forEachIndexed { index, beam ->
            val ax = sx(beam.from.x); val ay = sy(beam.from.y)
            val bx = sx(beam.to.x); val by = sy(beam.to.y)
            val alpha = (225 * beam.energy).toInt().coerceIn(80, 235)

            line.color = color(beam.color, 12)
            line.strokeWidth = 13f * density
            c.drawLine(ax, ay, bx, by, line)
            line.color = color(beam.color, 35)
            line.strokeWidth = 4.5f * density
            c.drawLine(ax, ay, bx, by, line)
            line.color = color(beam.color, alpha)
            line.strokeWidth = 1.25f * density
            c.drawLine(ax, ay, bx, by, line)

            // 光子沿真实光线奔跑，方向与速度立即可读
            if (beam.length > 4.0) {
                val count = min(4, (beam.length / 14).toInt() + 1)
                for (k in 0 until count) {
                    val t = (visualTime * 0.48 + index * 0.137 + k.toDouble() / count) % 1.0
                    val pos = beam.from + (beam.to - beam.from) * t
                    fill.color = color(beam.color, 22)
                    c.drawCircle(sx(pos.x), sy(pos.y), 4.2f * density, fill)
                    fill.color = color(beam.color, 220)
                    c.drawCircle(sx(pos.x), sy(pos.y), 1.15f * density, fill)
                }
            }
        }
    }

    // ---------------------------------------------------------------- 镜面

    private fun drawMirrors(c: Canvas) {
        for (m in game.mirrors) {
            val isSelected = selected?.id == m.id
            val aligned = m.isAligned()
            val base = if (aligned) Palette.JADE.toLong() else Palette.INK.toLong()

            if (m.kind == NodeKind.PRISM) drawPrism(c, m, isSelected)
            else {
                line.color = color(base, if (isSelected) 35 else 18)
                line.strokeWidth = 12f * density
                c.drawLine(sx(m.a.x), sy(m.a.y), sx(m.b.x), sy(m.b.y), line)
                line.color = color(base, 90)
                line.strokeWidth = 4f * density
                c.drawLine(sx(m.a.x), sy(m.a.y), sx(m.b.x), sy(m.b.y), line)
                line.color = color(base, 245)
                line.strokeWidth = 1.6f * density
                c.drawLine(sx(m.a.x), sy(m.a.y), sx(m.b.x), sy(m.b.y), line)
            }

            fill.color = color(base, 240)
            c.drawCircle(sx(m.a.x), sy(m.a.y), 1.6f * density, fill)
            c.drawCircle(sx(m.b.x), sy(m.b.y), 1.6f * density, fill)

            val normal = Vec2.fromAngle(m.angle + PI / 2)
            line.color = color(Palette.JADE.toLong(), if (aligned) 210 else 90)
            line.strokeWidth = 0.9f * density
            c.drawLine(
                sx(m.center.x), sy(m.center.y),
                sx(m.center.x + normal.x * 2.2), sy(m.center.y + normal.y * 2.2), line
            )

            if (isSelected) {
                val rr = u(5.2)
                val rect = RectF(sx(m.center.x) - rr, sy(m.center.y) - rr, sx(m.center.x) + rr, sy(m.center.y) + rr)
                line.color = color(Palette.GOLD.toLong(), 160)
                line.strokeWidth = 1.1f * density
                c.drawArc(rect, -65f, 130f, false, line)
                fill.color = color(Palette.GOLD.toLong(), 230)
                c.drawCircle(sx(m.center.x), sy(m.center.y), 1.7f * density, fill)
            }
        }
    }

    private fun drawPrism(c: Canvas, m: Mirror, selected: Boolean) {
        val r = m.length * 0.43
        path.reset()
        for (k in 0..3) {
            val a = m.angle + k * 2.0 * PI / 3.0
            val x = sx(m.center.x + cos(a) * r)
            val y = sy(m.center.y + sin(a) * r)
            if (k == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        fill.color = color(Palette.ROSE.toLong(), if (selected) 38 else 18)
        c.drawPath(path, fill)
        line.color = color(Palette.ROSE.toLong(), if (selected) 245 else 180)
        line.strokeWidth = 1.5f * density
        c.drawPath(path, line)
        line.color = color(Palette.INK.toLong(), 235)
        line.strokeWidth = 1.8f * density
        c.drawLine(sx(m.a.x), sy(m.a.y), sx(m.b.x), sy(m.b.y), line)
        fill.color = color(Palette.ROSE.toLong(), 245)
        c.drawCircle(sx(m.center.x), sy(m.center.y), 2.1f * density, fill)
    }

    // ---------------------------------------------------------------- 光源与星核

    private fun drawEmitters(c: Canvas) {
        for (e in game.emitters) {
            val x = sx(e.position.x); val y = sy(e.position.y)
            val glow = RadialGradient(
                x, y, u(5.4),
                intArrayOf(color(e.color, 45), color(e.color, 0)),
                null, Shader.TileMode.CLAMP
            )
            fill.shader = glow
            c.drawCircle(x, y, u(5.4), fill)
            fill.shader = null

            line.color = color(e.color, 200)
            line.strokeWidth = 1.4f * density
            c.drawCircle(x, y, u(2.4), line)
            fill.color = color(e.color, 255)
            c.drawCircle(x, y, 2.7f * density, fill)

            val a = atan2(e.direction.y, e.direction.x)
            val rect = RectF(x - u(3.4), y - u(3.4), x + u(3.4), y + u(3.4))
            line.color = color(e.color, 230)
            c.drawArc(rect, Math.toDegrees(a).toFloat() - 24f, 48f, false, line)
        }
    }

    private fun drawCores(c: Canvas) {
        for (core in game.cores) {
            val x = sx(core.position.x); val y = sy(core.position.y)
            val pulse = 1.0 + sin(visualTime * 2.4 + core.id) * 0.06
            val glowRadius = u(core.radius * (2.1 + core.charge * 0.7))
            val glow = RadialGradient(
                x, y, glowRadius,
                intArrayOf(color(core.color, (24 + core.charge * 65).toInt()), color(core.color, 0)),
                null, Shader.TileMode.CLAMP
            )
            fill.shader = glow
            c.drawCircle(x, y, glowRadius, fill)
            fill.shader = null

            line.strokeWidth = 1.25f * density
            line.color = color(core.color, 150)
            c.drawCircle(x, y, u(core.radius * pulse), line)
            line.color = color(core.color, 100)
            c.drawCircle(x, y, u(core.radius * 0.55), line)

            // 充能弧是明确的目标反馈，不是装饰
            if (core.charge > 0.001) {
                val rr = u(core.radius)
                line.color = color(core.color, 255)
                line.strokeWidth = 2.6f * density
                c.drawArc(RectF(x - rr, y - rr, x + rr, y + rr), -90f, (360 * core.charge).toFloat(), false, line)
            }

            fill.color = color(core.color, 235)
            c.drawCircle(x, y, (2.2f + core.charge.toFloat() * 2.4f) * density, fill)

            val rotation = visualTime * 0.12 + core.id * 0.4
            line.strokeWidth = 0.8f * density
            line.color = color(core.color, 75)
            for (k in 0 until 6) {
                val a = rotation + k * PI / 3.0
                c.drawLine(
                    sx(core.position.x + cos(a) * (core.radius + 0.9)),
                    sy(core.position.y + sin(a) * (core.radius + 0.9)),
                    sx(core.position.x + cos(a) * (core.radius + 1.7)),
                    sy(core.position.y + sin(a) * (core.radius + 1.7)), line
                )
            }
        }
    }

    // ---------------------------------------------------------------- HUD

    private fun drawHud(c: Canvas) {
        val pad = 22f * density
        title.color = color(Palette.INK.toLong(), 235)
        title.textSize = 18f * density
        title.letterSpacing = 0.28f
        c.drawText("WORLD", pad, pad + 13f * density, title)

        text.letterSpacing = 0.04f
        text.textSize = 10f * density
        text.color = color(Palette.MUTED.toLong(), 190)
        c.drawText("第 ${"%02d".format(game.domain)} 域  /  光路共振", pad, pad + 34f * density, text)
        text.color = color(Palette.MUTED.toLong(), 120)
        c.drawText("转动镜面，让光抵达所有星核", pad, pad + 51f * density, text)

        val btnSize = 10f * density
        text.textSize = btnSize
        val right = width - pad
        val y = pad + 10f * density
        val pauseLabel = if (paused) "继续" else "暂停"
        val pauseW = text.measureText(pauseLabel) + 18f * density
        pauseRect = RectF(right - pauseW, pad - 8f * density, right, pad + 20f * density)
        text.color = color(Palette.INK.toLong(), 185)
        c.drawText(pauseLabel, pauseRect.left + 9f * density, y, text)

        val hintLabel = "校准 −140"
        val hintW = text.measureText(hintLabel) + 18f * density
        hintRect = RectF(pauseRect.left - 12f * density - hintW, pauseRect.top, pauseRect.left - 12f * density, pauseRect.bottom)
        text.color = color(Palette.GOLD.toLong(), 185)
        c.drawText(hintLabel, hintRect.left + 9f * density, y, text)

        val resetLabel = "重置"
        val resetW = text.measureText(resetLabel) + 18f * density
        resetRect = RectF(hintRect.left - 12f * density - resetW, pauseRect.top, hintRect.left - 12f * density, pauseRect.bottom)
        text.color = color(Palette.MUTED.toLong(), 160)
        c.drawText(resetLabel, resetRect.left + 9f * density, y, text)

        // 第二行：分数、进度、操作计数
        text.textAlign = Paint.Align.RIGHT
        text.color = color(Palette.INK.toLong(), 175)
        c.drawText("分数 ${game.score}   ·   星核 ${game.litCount}/${game.cores.size}", right, pad + 34f * density, text)
        text.color = color(Palette.MUTED.toLong(), 105)
        c.drawText("最佳 $bestScore   ·   步数 ${game.moves}", right, pad + 51f * density, text)
        text.textAlign = Paint.Align.LEFT

        val footer = when {
            game.isComplete -> "世界仍在生长"
            selected != null && selected?.kind == NodeKind.PRISM -> "棱镜：反射保留颜色，穿透改变颜色"
            selected != null -> "拖动旋转 · 轻触 +7.5° · 接近正确角度会磁吸"
            game.domain >= 3 -> "先找光在哪里断掉，再转动那一段前面的镜子"
            else -> "拖动镜面旋转 · 轻触微调 · 点「校准」可修复一片"
        }
        text.textSize = 10f * density
        text.color = color(Palette.MUTED.toLong(), 110)
        c.drawText(footer, pad, height - pad, text)
    }

    private fun drawCompletion(c: Canvas) {
        val age = (System.nanoTime() - completionStarted) / 1_000_000_000.0
        val reveal = (age / 0.45).coerceIn(0.0, 1.0).toFloat()

        // 每颗星核向外长出一圈几何波纹
        for (core in game.cores) {
            for (k in 0 until 3) {
                val t = ((age * 0.45 + k / 3.0) % 1.0)
                line.color = color(core.color, ((1.0 - t) * 75).toInt())
                line.strokeWidth = 1f * density
                c.drawCircle(sx(core.position.x), sy(core.position.y), u(core.radius + t * 13.0), line)
            }
        }

        val centerX = width / 2f
        val centerY = height / 2f
        val panelW = 290f * density
        val panelH = 126f * density
        fill.color = Color.argb((185 * reveal).toInt(), 7, 12, 20)
        c.drawRoundRect(centerX - panelW / 2, centerY - panelH / 2, centerX + panelW / 2, centerY + panelH / 2, 18f * density, 18f * density, fill)
        line.color = color(Palette.INK.toLong(), (55 * reveal).toInt())
        line.strokeWidth = 0.8f * density
        c.drawRoundRect(centerX - panelW / 2, centerY - panelH / 2, centerX + panelW / 2, centerY + panelH / 2, 18f * density, 18f * density, line)

        text.textAlign = Paint.Align.CENTER
        title.textAlign = Paint.Align.CENTER
        title.letterSpacing = 0.12f
        title.textSize = 23f * density
        title.color = color(Palette.INK.toLong(), (240 * reveal).toInt())
        c.drawText("第 ${"%02d".format(game.domain)} 域 · 已点亮", centerX, centerY - 25f * density, title)
        text.textSize = 12f * density
        text.color = color(Palette.GOLD.toLong(), (230 * reveal).toInt())
        c.drawText("+ ${game.lastDomainScore}", centerX, centerY + 4f * density, text)
        text.textSize = 10f * density
        text.color = color(Palette.MUTED.toLong(), (170 * reveal).toInt())
        c.drawText("轻触任意处，让世界继续生长", centerX, centerY + 37f * density, text)
        text.textAlign = Paint.Align.LEFT
        title.textAlign = Paint.Align.LEFT
    }

    // ---------------------------------------------------------------- 触控

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val x = e.x; val y = e.y
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = x; downY = y
                if (game.isComplete) return true
                when {
                    resetRect.contains(x, y) -> { actions.add(Runnable { game.reset(); selected = null }); return true }
                    hintRect.contains(x, y) -> {
                        actions.add(Runnable {
                            selected = game.calibrateOne()
                        })
                        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        return true
                    }
                    pauseRect.contains(x, y) -> { paused = !paused; return true }
                }
                val point = Vec2(worldX(x).toDouble(), worldY(y).toDouble())
                selected = game.nearestMirror(point, 7.0)
                dragging = selected != null
                dragChanged = false
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                val m = selected
                if (dragging && m != null && !paused) {
                    if (maxOf(kotlin.math.abs(x - downX), kotlin.math.abs(y - downY)) > 5f * density) {
                        dragChanged = true
                    }
                    if (dragChanged) {
                        val wx = worldX(x).toDouble(); val wy = worldY(y).toDouble()
                        val angle = atan2(wy - m.center.y, wx - m.center.x)
                        val id = m.id
                        actions.add(Runnable { game.setMirrorAngle(id, angle, countMove = false) })
                    }
                }
                return true
            }

            MotionEvent.ACTION_UP -> {
                if (game.isComplete) {
                    actions.add(Runnable { advanceDomain() })
                    return true
                }
                val m = selected
                if (m != null) {
                    val id = m.id
                    if (dragChanged) {
                        actions.add(Runnable { game.commitMove() })
                        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    } else {
                        val now = System.currentTimeMillis()
                        val step = if (now - lastTapTime < 320) -1 else 1
                        lastTapTime = now
                        actions.add(Runnable { game.rotateMirror(id, step) })
                        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    }
                }
                dragging = false
                return true
            }

            MotionEvent.ACTION_CANCEL -> { dragging = false; return true }
        }
        return super.onTouchEvent(e)
    }

    private fun advanceDomain() {
        val next = game.nextDomain()
        seed = next.baseSeed
        domain = next.domain
        carriedScore = next.score
        game = next
        selected = null
        wasComplete = false
        save()
        performHapticFeedback(HapticFeedbackConstants.CONFIRM)
    }

    private fun save() {
        bestScore = max(bestScore, game.score)
        prefs.edit()
            .putLong("seed", game.baseSeed)
            .putInt("domain", game.domain)
            .putInt("score", game.score)
            .putInt("best", bestScore)
            .apply()
    }
}