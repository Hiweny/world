package world.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import world.core.Palette
import world.core.world.Chunk
import world.core.world.Core
import world.core.world.Note
import world.core.world.RuleKind
import world.core.world.Vec2
import world.core.world.World

/**
 * 无限几何世界的窗口。
 *
 * 没有关卡、没有目标列表。玩家只做三件事：
 *   走  →  看世界自己在动
 *   脉冲 → 把死掉的几何叫醒，并听见它
 *   改写规则核 → 决定这一片是静的、呼吸的、巡行的、还是相互传导的
 */
class GameView(context: Context) : SurfaceView(context), SurfaceHolder.Callback, Runnable {

    private val prefs = context.getSharedPreferences("line-world", Context.MODE_PRIVATE)
    private val sound = Sound(context)

    private var world = World(prefs.getLong("seed", 20261227L))
    private var thread: Thread? = null
    @Volatile private var running = false
    @Volatile private var paused = false
    private val actions = ConcurrentLinkedQueue<Runnable>()

    private var lastNanos = 0L
    private var density = resources.displayMetrics.density
    private var viewScale = 1f
    private var camX = 0.0
    private var camY = 0.0
    private val viewWidthUnits = 190.0

    private var inputX = 0.0
    private var inputY = 0.0
    private var joyActive = false
    private var joyOriginX = 0f
    private var joyOriginY = 0f
    private var joyX = 0f
    private var joyY = 0f

    private var downX = 0f
    private var downY = 0f
    private var downAt = 0L
    private var moved = false
    private var longPressFired = false
    private var lastTapTime = 0L
    private var drawMode = false
    private var drawing = false
    private val currentStroke = ArrayList<Vec2>()

    private var toast = ""
    private var toastUntil = 0L
    private var time = 0.0
    private val trail = ArrayDeque<Vec2>()

    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    }
    private val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
    }
    private val path = Path()
    private var pulseRect = RectF()
    private var drawRect = RectF()

    // Phira 资源包里的按键贴图（click / hold / drag / flick / hit_fx）
    private val spriteClick = BitmapFactory.decodeResource(resources, R.drawable.click)
    private val spriteDrag = BitmapFactory.decodeResource(resources, R.drawable.drag)
    private val spriteFlick = BitmapFactory.decodeResource(resources, R.drawable.flick)
    private val spriteHold = BitmapFactory.decodeResource(resources, R.drawable.hold)
    private val spriteHit = BitmapFactory.decodeResource(resources, R.drawable.hit_fx)

    init {
        holder.addCallback(this)
        isFocusable = true
        val x = prefs.getFloat("px", 48f)
        val y = prefs.getFloat("py", 48f)
        world.restorePlayer(x.toDouble(), y.toDouble(), prefs.getFloat("pa", 0f).toDouble())
        world.restoreCounters(prefs.getInt("awakened", 0), prefs.getInt("seeds", 6))
        world.importOverrides(prefs.getString("rules", "") ?: "")
        world.restorePlayer(x.toDouble(), y.toDouble(), prefs.getFloat("pa", 0f).toDouble())
        camX = x.toDouble()
        camY = y.toDouble()
    }

    fun resume() {
        paused = false
        lastNanos = System.nanoTime()
        sound.startAmbient()
    }

    fun pause() {
        paused = true
        sound.stopAmbient()
        save()
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        running = true
        lastNanos = System.nanoTime()
        val f = holder.surfaceFrame
        updateScale(f.width(), f.height())
        thread = Thread(this, "line-world").also { it.start() }
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        updateScale(width, height)
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        running = false
        thread?.interrupt()
        try { thread?.join(600) } catch (_: InterruptedException) {}
        thread = null
        save()
    }

    private fun updateScale(w: Int, h: Int) {
        if (w <= 0 || h <= 0) return
        viewScale = min(w / viewWidthUnits, h / (viewWidthUnits * h.toDouble() / w)).toFloat()
    }

    private fun sx(x: Double) = (width / 2.0 + (x - camX) * viewScale).toFloat()
    private fun sy(y: Double) = (height / 2.0 + (y - camY) * viewScale).toFloat()
    private fun u(v: Double) = (v * viewScale).toFloat()

    private fun rgb(c: Long, a: Int = 255): Int {
        val v = c.toInt()
        return Color.argb(a.coerceIn(0, 255), (v ushr 16) and 0xFF, (v ushr 8) and 0xFF, v and 0xFF)
    }

    override fun run() {
        while (running) {
            val now = System.nanoTime()
            var dt = (now - lastNanos) / 1_000_000_000.0
            lastNanos = now
            if (dt < 0.0) dt = 0.0
            if (dt > 0.05) dt = 0.05
            time += dt

            while (true) actions.poll()?.run() ?: break

            if (!paused) {
                world.update(dt, inputX, inputY)
                sound.flush(world)
                // 镜头带一点滞后，世界比玩家"重"
                camX += (world.playerX - camX) * min(1.0, dt * 4.2)
                camY += (world.playerY - camY) * min(1.0, dt * 4.2)
                if (world.playerVX * world.playerVX + world.playerVY * world.playerVY > 4.0) {
                    trail.addLast(Vec2(world.playerX, world.playerY))
                    while (trail.size > 22) trail.removeFirst()
                }
            }

            val canvas = holder.lockCanvas() ?: continue
            try { render(canvas) } finally { holder.unlockCanvasAndPost(canvas) }
            try { Thread.sleep(8) } catch (_: InterruptedException) { return }
        }
    }

    // ---------------------------------------------------------------- 渲染

    private fun render(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        c.drawColor(Color.BLACK)

        val pcx = Math.floor(camX / Chunk.SIZE).toInt()
        val pcy = Math.floor(camY / Chunk.SIZE).toInt()

        drawLayer(c, pcx, pcy, parallax = 0.86, alphaScale = 0.5, widthScale = 1f)
        drawLayer(c, pcx, pcy, parallax = 1.0, alphaScale = 2.2, widthScale = 1.7f)
        drawNotes(c, pcx, pcy)
        drawCores(c, pcx, pcy)
        drawDrawn(c)
        drawWaves(c)
        drawPlayer(c)
        drawHud(c, w, h)
    }

    private fun drawLayer(c: Canvas, pcx: Int, pcy: Int, parallax: Double, alphaScale: Double, widthScale: Float) {
        val shiftX = camX * (1.0 - parallax)
        val shiftY = camY * (1.0 - parallax)
        for (dy in -2..2) for (dx in -2..2) {
            val chunk = world.chunk(pcx + dx, pcy + dy)
            for (poly in chunk.polys) {
                path.reset()
                var i = 0
                while (i + 1 < poly.points.size) {
                    val px = ((width / 2.0 + (poly.points[i] + shiftX - camX) * viewScale)).toFloat()
                    val py = ((height / 2.0 + (poly.points[i + 1] + shiftY - camY) * viewScale)).toFloat()
                    if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
                    i += 2
                }
                path.close()
                fillPaint.color = rgb(poly.rgb, (poly.alpha * alphaScale).toInt().coerceAtMost(90))
                c.drawPath(path, fillPaint)
                if (alphaScale > 1.0) {
                    linePaint.color = rgb(poly.rgb, 150)
                    linePaint.strokeWidth = 2.2f * density
                    c.drawPath(path, linePaint)
                }
            }
            for (seg in chunk.segs) {
                val ax = (width / 2.0 + (seg.ax + shiftX - camX) * viewScale).toFloat()
                val ay = (height / 2.0 + (seg.ay + shiftY - camY) * viewScale).toFloat()
                val bx = (width / 2.0 + (seg.bx + shiftX - camX) * viewScale).toFloat()
                val by = (height / 2.0 + (seg.by + shiftY - camY) * viewScale).toFloat()
                if (max(abs(ax - bx), abs(ay - by)) < 0.4f) continue
                linePaint.color = rgb(seg.rgb, (seg.alpha * alphaScale).toInt().coerceAtMost(255))
                linePaint.strokeWidth = max(0.9f, seg.width * widthScale * density * 0.9f)
                c.drawLine(ax, ay, bx, by, linePaint)
            }
        }
    }

    private fun drawNotes(c: Canvas, pcx: Int, pcy: Int) {
        for (dy in -2..2) for (dx in -2..2) {
            val chunk = world.chunk(pcx + dx, pcy + dy)
            for (note in chunk.notes) drawNote(c, chunk, note)
        }
    }

    private fun drawNote(c: Canvas, chunk: Chunk, note: Note) {
        val pos = note.position
        val dir = Vec2.fromAngle(note.drawAngle)
        val halfLen = note.length * 0.5 * note.scale
        val a = pos - dir * halfLen
        val b = pos + dir * halfLen

        if (!note.awake) {
            linePaint.color = rgb(note.rgb, 46)
            linePaint.strokeWidth = 1.4f * density
            c.drawLine(sx(a.x), sy(a.y), sx(b.x), sy(b.y), linePaint)
            return
        }

        if (note.glow > 0.02) {
            linePaint.color = rgb(note.rgb, (110 * note.glow).toInt())
            linePaint.strokeWidth = u(4.2)
            c.drawLine(sx(a.x), sy(a.y), sx(b.x), sy(b.y), linePaint)
        }

        val rule = world.effectiveRule(chunk, note)
        val sprite = when (rule) {
            RuleKind.TRAVEL -> spriteClick
            RuleKind.BREATHE -> spriteDrag
            RuleKind.RELAY -> spriteFlick
            RuleKind.ORBIT -> spriteFlick
            RuleKind.GROW -> spriteFlick
            RuleKind.STILL -> spriteDrag
        } ?: return

        // 贴图别撑满：它只是世界里的一枚符号，不是 UI 卡片
        val targetW = min(u(note.length * note.scale * 3.0), 44f * density)
        val ratio = sprite.height.toFloat() / sprite.width.toFloat()
        val targetH = min(max(targetW * ratio, 4f * density), 16f * density)
        val left = sx(pos.x) - targetW / 2f
        val top = sy(pos.y) - targetH / 2f

        fillPaint.colorFilter = null
        fillPaint.color = Color.argb(235, 255, 255, 255)
        c.save()
        c.rotate(Math.toDegrees(note.drawAngle).toFloat(), sx(pos.x), sy(pos.y))
        c.drawBitmap(sprite, null, RectF(left, top, left + targetW, top + targetH), fillPaint)
        c.restore()
        fillPaint.colorFilter = null
    }

    private fun drawCores(c: Canvas, pcx: Int, pcy: Int) {
        for (dy in -2..2) for (dx in -2..2) {
            val chunk = world.chunk(pcx + dx, pcy + dy)
            for (core in chunk.cores) {
                val x = sx(core.at.x)
                val y = sy(core.at.y)
                val r = u(2.3)
                path.reset()
                path.moveTo(x, y - r)
                path.lineTo(x + r, y)
                path.lineTo(x, y + r)
                path.lineTo(x - r, y)
                path.close()
                linePaint.color = rgb(core.rule.rgb, (150 + core.flash * 105).toInt())
                linePaint.strokeWidth = 1.4f * density
                c.drawPath(path, linePaint)
                if (core.flash > 0.05) {
                    linePaint.color = rgb(core.rule.rgb, (55 * core.flash).toInt())
                    linePaint.strokeWidth = 1f
                    c.drawCircle(x, y, u(core.radius), linePaint)
                }
                textPaint.color = rgb(core.rule.rgb, 140)
                textPaint.textSize = 9f * density
                textPaint.textAlign = Paint.Align.CENTER
                c.drawText(core.rule.cn, x, y + u(5.6), textPaint)
                textPaint.textAlign = Paint.Align.LEFT
            }
        }
    }

    private fun drawDrawn(c: Canvas) {
        for (d in world.drawn) {
            val alpha = (200 * (d.life / 25.0)).toInt().coerceIn(20, 200)
            linePaint.color = rgb(Palette.MAUVE.toLong(), alpha)
            linePaint.strokeWidth = 2.2f * density
            var prev: Vec2? = null
            for (p in d.points) {
                prev?.let { c.drawLine(sx(it.x), sy(it.y), sx(p.x), sy(p.y), linePaint) }
                prev = p
            }
        }
        if (drawing && currentStroke.size > 1) {
            linePaint.color = rgb(Palette.MAUVE.toLong(), 230)
            linePaint.strokeWidth = 2.6f * density
            var prev = currentStroke.first()
            for (i in 1 until currentStroke.size) {
                val p = currentStroke[i]
                c.drawLine(sx(prev.x), sy(prev.y), sx(p.x), sy(p.y), linePaint)
                prev = p
            }
        }
    }

    private fun drawWaves(c: Canvas) {
        for (chime in world.chimes) {
            val r = 9f * density
            val cx = camX + (chime.x - camX)
            fillPaint.color = rgb(Palette.INK.toLong(), 190)
            c.save()
            c.rotate((chime.pitch * 47).toFloat(), sx(cx), sy(chime.y))
            c.drawBitmap(spriteHit, null, RectF(sx(cx) - r, sy(chime.y) - r, sx(cx) + r, sy(chime.y) + r), fillPaint)
            c.restore()
        }

        for (wave in world.waves) {
            linePaint.color = rgb(Palette.RED.toLong(), (130 * wave.energy).toInt().coerceIn(10, 150))
            linePaint.strokeWidth = 1.2f * density
            c.drawCircle(sx(wave.x), sy(wave.y), u(wave.radius), linePaint)
            linePaint.color = rgb(Palette.RED.toLong(), (34 * wave.energy).toInt())
            linePaint.strokeWidth = 6f * density
            c.drawCircle(sx(wave.x), sy(wave.y), u(wave.radius), linePaint)
        }
    }

    private fun drawPlayer(c: Canvas) {
        // 拖尾：让"移动"这件事有速度感
        var i = 0
        for (p in trail) {
            val k = i.toDouble() / max(1, trail.size)
            fillPaint.color = rgb(Palette.INK.toLong(), (38 * k).toInt())
            c.drawCircle(sx(p.x), sy(p.y), (1.6 * k).toFloat() * density, fillPaint)
            i++
        }

        val x = sx(world.playerX)
        val y = sy(world.playerY)
        linePaint.color = rgb(Palette.INK.toLong(), 120)
        linePaint.strokeWidth = 1.6f * density
        c.drawArc(RectF(x - u(5.2), y - u(5.2), x + u(5.2), y + u(5.2)), 195f, 150f, false, linePaint)

        val dir = Vec2.fromAngle(world.playerAngle)
        val perp = Vec2(-dir.y, dir.x)
        val tip = Vec2(world.playerX, world.playerY) + dir * 5.6
        val back = Vec2(world.playerX, world.playerY) - dir * 2.0
        path.reset()
        path.moveTo(sx(tip.x), sy(tip.y))
        path.lineTo(sx(back.x + perp.x * 1.9), sy(back.y + perp.y * 1.9))
        path.lineTo(sx(back.x - perp.x * 1.9), sy(back.y - perp.y * 1.9))
        path.close()
        fillPaint.color = rgb(Palette.INK.toLong(), 246)
        c.drawPath(path, fillPaint)
        fillPaint.color = rgb(Palette.RED.toLong(), 255)
        c.drawCircle(x, y, 2.4f * density, fillPaint)
    }

    private fun drawHud(c: Canvas, w: Float, h: Float) {
        val pad = 20f * density
        titlePaint.color = rgb(Palette.INK.toLong(), 230)
        titlePaint.textSize = 17f * density
        titlePaint.letterSpacing = 0.3f
        c.drawText("WORLD", pad, pad + 14f * density, titlePaint)

        textPaint.textSize = 10f * density
        textPaint.color = rgb(Palette.INK.toLong(), 120)
        c.drawText("叫醒 ${world.awakened}    光种 ${world.seeds}", pad, pad + 34f * density, textPaint)

        textPaint.color = rgb(Palette.INK.toLong(), 72)
        c.drawText("拖动移动 · 轻触脉冲 · 点规则核改写律法 · 长按种下新核", pad, h - pad, textPaint)

        // 画线按钮
        val dx0 = 58f * density
        val dy0 = h - 62f * density
        drawRect = RectF(dx0 - 34f * density, dy0 - 22f * density, dx0 + 34f * density, dy0 + 22f * density)
        linePaint.color = if (drawMode) rgb(Palette.MAUVE.toLong(), 230) else rgb(Palette.INK.toLong(), 70)
        linePaint.strokeWidth = 1.3f * density
        c.drawRoundRect(drawRect, 10f * density, 10f * density, linePaint)
        textPaint.textSize = 11f * density
        textPaint.color = if (drawMode) rgb(Palette.MAUVE.toLong(), 240) else rgb(Palette.INK.toLong(), 150)
        textPaint.textAlign = Paint.Align.CENTER
        c.drawText("画线", dx0, dy0 + 4f * density, textPaint)
        textPaint.textAlign = Paint.Align.LEFT

        // 脉冲按钮
        val cx = w - 62f * density
        val cy = h - 62f * density
        pulseRect = RectF(cx - 34f * density, cy - 34f * density, cx + 34f * density, cy + 34f * density)
        linePaint.color = rgb(Palette.INK.toLong(), 55)
        linePaint.strokeWidth = 1.2f * density
        c.drawCircle(cx, cy, 26f * density, linePaint)
        linePaint.color = rgb(Palette.RED.toLong(), 200)
        c.drawCircle(cx, cy, 13f * density, linePaint)
        fillPaint.color = rgb(Palette.RED.toLong(), 235)
        c.drawCircle(cx, cy, 3.2f * density, fillPaint)

        // 摇杆
        if (joyActive) {
            linePaint.color = rgb(Palette.INK.toLong(), 40)
            linePaint.strokeWidth = 1f * density
            c.drawCircle(joyOriginX, joyOriginY, 26f * density, linePaint)
            c.drawCircle(joyX, joyY, 9f * density, linePaint)
        }

        if (toast.isNotEmpty() && System.currentTimeMillis() < toastUntil) {
            textPaint.textSize = 12f * density
            textPaint.color = rgb(Palette.YELLOW.toLong(), 235)
            textPaint.textAlign = Paint.Align.CENTER
            c.drawText(toast, w / 2f, h * 0.30f, textPaint)
            textPaint.textAlign = Paint.Align.LEFT
        }
    }

    // ---------------------------------------------------------------- 输入

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.x; downY = e.y; downAt = System.currentTimeMillis(); moved = false; longPressFired = false
                if (pulseRect.contains(e.x, e.y)) {
                    doPulse()
                    return true
                }
                if (drawRect.contains(e.x, e.y)) {
                    drawMode = !drawMode
                    showToast(if (drawMode) "画线：拖出你自己的律法线" else "退出画线")
                    return true
                }
                if (drawMode) {
                    drawing = true
                    currentStroke.clear()
                    currentStroke.add(Vec2(camX + (e.x - width / 2.0) / viewScale, camY + (e.y - height / 2.0) / viewScale))
                    return true
                }
                joyActive = true
                joyOriginX = e.x; joyOriginY = e.y
                joyX = e.x; joyY = e.y
                postDelayed(longPress, 520)
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (drawing) {
                    val p = Vec2(camX + (e.x - width / 2.0) / viewScale, camY + (e.y - height / 2.0) / viewScale)
                    if (currentStroke.isEmpty() || currentStroke.last().distanceTo(p) > 2.0) currentStroke.add(p)
                    return true
                }
                val dx = e.x - downX
                val dy = e.y - downY
                if (hypot(dx, dy) > 12f * density) moved = true
                if (joyActive) {
                    val maxR = 46f * density
                    val len = hypot(dx, dy)
                    val k = if (len > maxR) maxR / len else 1f
                    joyX = downX + dx * k
                    joyY = downY + dy * k
                    inputX = (dx * k / maxR).toDouble()
                    inputY = (dy * k / maxR).toDouble()
                }
                return true
            }

            MotionEvent.ACTION_UP -> {
                removeCallbacks(longPress)
                if (drawing) {
                    drawing = false
                    if (currentStroke.size >= 2) {
                        actions.add(Runnable { world.addDrawn(ArrayList(currentStroke)) })
                        performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                    }
                    currentStroke.clear()
                    return true
                }
                joyActive = false
                inputX = 0.0
                inputY = 0.0
                val quick = System.currentTimeMillis() - downAt < 260 && !moved && !longPressFired
                if (quick) {
                    val now = System.currentTimeMillis()
                    if (now - lastTapTime < 280) {
                        actions.add(Runnable { world.dash() })
                        performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        lastTapTime = 0
                    } else {
                        lastTapTime = now
                        tapAt(e.x, e.y)
                    }
                }
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(longPress)
                joyActive = false
                inputX = 0.0
                inputY = 0.0
                return true
            }
        }
        return true
    }

    private val longPress = Runnable {
        if (moved) return@Runnable
        longPressFired = true
        val core = world.plant(RuleKind.BREATHE)
        if (core != null) {
            showToast("种下一枚规则核 · 呼吸")
            performHapticFeedback(HapticFeedbackConstants.CONFIRM)
        } else {
            showToast("光种不足：先用脉冲叫醒几何")
            performHapticFeedback(HapticFeedbackConstants.REJECT)
        }
    }

    private fun tapAt(x: Float, y: Float) {
        val wx = camX + (x - width / 2.0) / viewScale
        val wy = camY + (y - height / 2.0) / viewScale
        val hit = world.coreNear(wx, wy, 6.5)
        if (hit != null) {
            val (chunk, core) = hit
            val next = core.rule.next()
            world.setCoreRule(chunk, core, next)
            showToast("律法改为 · ${next.cn}")
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            sound.pulse()
        } else {
            doPulse()
        }
    }

    private fun doPulse() {
        world.pulse()
        sound.pulse()
        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
    }

    private fun showToast(text: String) {
        toast = text
        toastUntil = System.currentTimeMillis() + 1600
    }

    // ---------------------------------------------------------------- 存档

    private fun save() {
        prefs.edit()
            .putLong("seed", world.seed)
            .putFloat("px", world.playerX.toFloat())
            .putFloat("py", world.playerY.toFloat())
            .putFloat("pa", world.playerAngle.toFloat())
            .putInt("awakened", world.awakened)
            .putInt("seeds", world.seeds)
            .putString("rules", world.exportOverrides())
            .apply()
    }

    override fun onDetachedFromWindow() {
        sound.release()
        super.onDetachedFromWindow()
    }
}