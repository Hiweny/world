package world.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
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
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import world.core.Palette
import world.core.shape.SShape
import world.core.shape.ShapeField
import world.core.shape.Socket
import world.core.shape.ZoneStyle
import world.core.shape.Zones

/**
 * 形域：无限平面 + 长直线 + 立体色块 + 形状缺口。
 * 左边摇杆移动，右边形状技能与冲刺。
 */
class ShapeView(context: Context) : SurfaceView(context), SurfaceHolder.Callback, Runnable {

    private val prefs = context.getSharedPreferences("shape-field", Context.MODE_PRIVATE)
    private val sound = Sound(context)
    private val field = ShapeField(prefs.getLong("seed", 20261227L))

    private var thread: Thread? = null
    @Volatile private var running = false

    private var lastNanos = 0L
    private var time = 0.0
    private val density = resources.displayMetrics.density
    private var scale = 1f
    private var camX = 60.0
    private var camY = 40.0

    private var inputX = 0.0
    private var inputY = 0.0
    private var joyActive = false
    private var joyX = 0f
    private var joyY = 0f
    private var joyOx = 0f
    private var joyOy = 0f

    private var toast = ""
    private var toastUntil = 0L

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

    private var shapeRects = ArrayList<Pair<SShape, RectF>>()
    private var dashRect = RectF()

    init {
        holder.addCallback(this)
        isFocusable = true
        field.restore(
            prefs.getFloat("px", 60f).toDouble(),
            prefs.getFloat("py", 40f).toDouble(),
            SShape.entries.getOrElse(prefs.getInt("shape", 0)) { SShape.CIRCLE },
            prefs.getInt("score", 0),
            prefs.getInt("fitted", 0)
        )
        camX = field.px
        camY = field.py
    }

    fun resume() {
        lastNanos = System.nanoTime()
        sound.ambient()
    }

    fun pause() {
        sound.stopAmbient()
        save()
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        running = true
        lastNanos = System.nanoTime()
        val f = holder.surfaceFrame
        updateScale(f.width(), f.height())
        thread = Thread(this, "shape-field").also { it.start() }
        // 开场演出：进入世界时先演一段几何运动
        postDelayed({ field.triggerCutscene() }, 1200)
    }

    override fun surfaceChanged(h: SurfaceHolder, f: Int, w: Int, hh: Int) = updateScale(w, hh)

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        running = false
        thread?.interrupt()
        try { thread?.join(600) } catch (_: InterruptedException) {}
        thread = null
        save()
    }

    private fun updateScale(w: Int, h: Int) {
        if (w <= 0 || h <= 0) return
        scale = min(w / VIEW_W, h / (VIEW_W * ISO)).toFloat()
    }

    private var push = 1.0

    private fun sx(x: Double) = (width / 2.0 + (x - camX) * scale * push).toFloat()
    private fun sy(y: Double) = (height / 2.0 + (y - camY) * scale * push * ISO).toFloat()
    private fun u(v: Double) = (v * scale * push).toFloat()
    private fun vv(v: Double) = (v * scale * push * ISO).toFloat()

    /** 过场演出期间的时间缩放：先几乎定格，再恢复。 */
    private fun timeScale(): Double = field.cutscene?.timeScale ?: 1.0

    private fun rgb(c: Long, a: Int = 255): Int {
        val x = c.toInt()
        return Color.argb(a.coerceIn(0, 255), (x shr 16) and 0xFF, (x shr 8) and 0xFF, x and 0xFF)
    }

    override fun run() {
        while (running) {
            val now = System.nanoTime()
            var dt = (now - lastNanos) / 1_000_000_000.0
            lastNanos = now
            if (dt < 0) dt = 0.0
            if (dt > 0.05) dt = 0.05
            time += dt

            field.update(dt * timeScale(), inputX, inputY)
            val cs = field.cutscene
            push = cs?.zoom ?: 1.0
            val tx = cs?.x ?: field.px
            val ty = cs?.y ?: field.py
            val follow = if (cs != null) 8.0 else 5.0
            camX += (tx - camX) * min(1.0, dt * follow)
            camY += (ty - camY) * min(1.0, dt * follow)

            val canvas = holder.lockCanvas() ?: continue
            try { render(canvas) } finally { holder.unlockCanvasAndPost(canvas) }
            try { Thread.sleep(8) } catch (_: InterruptedException) { return }
        }
    }

    private fun render(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        c.drawColor(Color.BLACK)

        val left = camX - VIEW_W
        val right = camX + VIEW_W
        val top = camY - VIEW_W
        val bottom = camY + VIEW_W
        val zx0 = Math.floor(left / Zones.SIZE).toInt()
        val zx1 = Math.floor(right / Zones.SIZE).toInt()
        val zy0 = Math.floor(top / Zones.SIZE).toInt()
        val zy1 = Math.floor(bottom / Zones.SIZE).toInt()

        for (zy in zy0..zy1) for (zx in zx0..zx1) {
            val style = Zones.at(zx * Zones.SIZE + 1, zy * Zones.SIZE + 1, field.seed)
            drawBlocks(c, zx, zy, style)
        }
        for (zy in zy0..zy1) for (zx in zx0..zx1) {
            val style = Zones.at(zx * Zones.SIZE + 1, zy * Zones.SIZE + 1, field.seed)
            drawZoneLines(c, zx, zy, style)
        }

        val gx0 = Math.floor(left / ShapeField.GRID).toInt() - 1
        val gx1 = Math.floor(right / ShapeField.GRID).toInt() + 1
        val gy0 = Math.floor(top / ShapeField.GRID).toInt() - 1
        val gy1 = Math.floor(bottom / ShapeField.GRID).toInt() + 1
        for (gy in gy0..gy1) for (gx in gx0..gx1) {
            field.socketAt(gx, gy)?.let { drawSocket(c, it) }
        }

        for (b in field.bursts) {
            val r = b.t * 46.0
            for (k in 0 until 2) {
                line.color = rgb(b.color, ((1.0 - b.t) * 180).toInt())
                line.strokeWidth = 2f * density
                c.drawPath(shapePath(b.x, b.y, r + k * 8.0, b.shape, b.t * 0.8), line)
            }
        }

        drawPlayer(c)
        field.cutscene?.let { drawCutscene(c, it) }
        drawHud(c, w, h)
    }

    private fun drawBlocks(c: Canvas, zx: Int, zy: Int, style: ZoneStyle) {
        val baseX = zx * Zones.SIZE
        val baseY = zy * Zones.SIZE
        var i = 0
        while (i * CELL < Zones.SIZE) {
            var j = 0
            while (j * CELL < Zones.SIZE) {
                val cx = baseX + i * CELL
                val cy = baseY + j * CELL
                var h = field.seed xor ((cx.toLong()) * 0x9E3779B1L) xor ((cy.toLong()) * 0xC2B2AE3DL)
                h = h xor (h ushr 31); h *= 0xBF58476D1CE4E5B9uL.toLong(); h = h xor (h ushr 29)
                val filled = if (style.dense) (h and 3L) == 0L else (h and 7L) == 0L
                if (filled) drawSlab(c, cx, cy, CELL, style.fill, 26)
                j++
            }
            i++
        }
    }

    private fun drawSlab(c: Canvas, x: Double, y: Double, size: Double, color: Long, alpha: Int) {
        val x1 = x + size
        val y1 = y + size
        path.reset()
        path.moveTo(sx(x), sy(y))
        path.lineTo(sx(x1), sy(y))
        path.lineTo(sx(x1), sy(y1))
        path.lineTo(sx(x), sy(y1))
        path.close()
        fill.color = rgb(color, alpha)
        c.drawPath(path, fill)
        // 侧面：让色块有厚度
        path.reset()
        path.moveTo(sx(x), sy(y1))
        path.lineTo(sx(x1), sy(y1))
        path.lineTo(sx(x1), sy(y1) + vv(LIFT))
        path.lineTo(sx(x), sy(y1) + vv(LIFT))
        path.close()
        fill.color = rgb(color, (alpha * 0.55).toInt())
        c.drawPath(path, fill)
        line.color = rgb(color, (alpha * 2.4).toInt().coerceAtMost(210))
        line.strokeWidth = 1.1f * density
        path.reset()
        path.moveTo(sx(x), sy(y))
        path.lineTo(sx(x1), sy(y))
        path.lineTo(sx(x1), sy(y1))
        path.lineTo(sx(x), sy(y1))
        path.close()
        c.drawPath(path, line)
    }

    private fun drawZoneLines(c: Canvas, zx: Int, zy: Int, style: ZoneStyle) {
        val x0 = zx * Zones.SIZE
        val y0 = zy * Zones.SIZE
        val x1 = x0 + Zones.SIZE
        val y1 = y0 + Zones.SIZE
        val over = Zones.SIZE * 0.09
        line.color = rgb(style.main, 105)
        line.strokeWidth = 1.5f * density
        when (style.kind) {
            0 -> {
                var k = 0
                while (x0 + k * 62 <= x1) {
                    val x = x0 + k * 62
                    c.drawLine(sx(x), sy(y0 - over), sx(x), sy(y1 + over), line)
                    k++
                }
                var m = 0
                while (y0 + m * 62 <= y1) {
                    val y = y0 + m * 62
                    c.drawLine(sx(x0 - over), sy(y), sx(x1 + over), sy(y), line)
                    m++
                }
            }
            1 -> {
                var cc = -Zones.SIZE
                while (cc < Zones.SIZE) {
                    c.drawLine(sx(x0 + cc - over), sy(y0 - over), sx(x0 + cc + Zones.SIZE + over), sy(y1 + over), line)
                    c.drawLine(sx(x0 + cc - over), sy(y1 + over), sx(x0 + cc + Zones.SIZE + over), sy(y0 - over), line)
                    cc += 74.0
                }
            }
            2 -> {
                val cxm = x0 + Zones.SIZE / 2
                val cym = y0 + Zones.SIZE / 2
                for (k in 0 until 12) {
                    val a = k * PI / 6.0 + style.angle
                    c.drawLine(
                        sx(cxm), sy(cym),
                        sx(cxm + cos(a) * Zones.SIZE * 0.78), sy(cym + sin(a) * Zones.SIZE * 0.78), line
                    )
                }
            }
            else -> {
                var x = x0 - 40
                var up = true
                var prevX = x
                var prevY = if (up) y0 + 60 else y0 + Zones.SIZE - 60
                while (x < x1 + 40) {
                    x += 78
                    val y = if (up) y0 + Zones.SIZE - 60 else y0 + 60
                    c.drawLine(sx(prevX), sy(prevY), sx(x), sy(y), line)
                    prevX = x; prevY = y; up = !up
                }
            }
        }
    }

    private fun drawSocket(c: Canvas, s: Socket) {
        val p = shapePath(s.x, s.y, s.r, s.shape, 0.0)
        fill.color = Color.BLACK
        c.drawPath(p, fill)
        if (s.filled) {
            fill.color = rgb(s.color, 235)
            c.drawPath(p, fill)
            line.color = rgb(Palette.INK.toLong(), 200)
            line.strokeWidth = 2f * density
            c.drawPath(p, line)
        } else {
            line.color = rgb(s.color, (140 + s.flash * 100).toInt().coerceAtMost(255))
            line.strokeWidth = 2.2f * density
            c.drawPath(p, line)
            line.color = rgb(s.color, 60)
            line.strokeWidth = 1.1f * density
            c.drawPath(shapePath(s.x, s.y, s.r * 0.62, s.shape, 0.0), line)
        }
    }

    private fun drawPlayer(c: Canvas) {
        val r = field.radius
        // 侧面
        path.reset()
        path.moveTo(sx(field.px - r), sy(field.py + r))
        path.lineTo(sx(field.px + r), sy(field.py + r))
        path.lineTo(sx(field.px + r), sy(field.py + r) + vv(r * 0.55))
        path.lineTo(sx(field.px - r), sy(field.py + r) + vv(r * 0.55))
        path.close()
        fill.color = rgb(Palette.PINK.toLong(), 90)
        c.drawPath(path, fill)

        val p = shapePath(field.px, field.py, r, field.shape, field.heading)
        fill.color = rgb(Palette.PINK.toLong(), 240)
        c.drawPath(p, fill)
        line.color = rgb(Palette.INK.toLong(), 235)
        line.strokeWidth = 2.2f * density
        c.drawPath(p, line)

        line.color = rgb(Palette.INK.toLong(), 150)
        line.strokeWidth = 1.6f * density
        c.drawLine(
            sx(field.px), sy(field.py),
            sx(field.px + cos(field.heading) * r * 1.7), sy(field.py + sin(field.heading) * r * 1.7), line
        )
    }

    /**
     * 过场：用当前世界的几何实时演一遍。
     * 形状分裂旋转 → 直线扫出 → 色块/色彩冲开 → 上下黑边收放。
     */
    private fun drawCutscene(c: Canvas, cs: world.core.shape.Cutscene) {
        val p = cs.p
        val fade = (1.0 - p).coerceIn(0.0, 1.0)
        val cx = sx(cs.x)
        val cy = sy(cs.y)
        val accent = rgb(cs.color)

        // 0. 起始白闪
        val flash = (1.0 - p * 6.0).coerceIn(0.0, 1.0)
        if (flash > 0.0) {
            fill.color = Color.argb((flash * 90).toInt(), 255, 255, 255)
            c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), fill)
        }

        // 1. 冲击波：一圈扩到屏幕外的圆
        val shock = u(p * 760.0)
        line.color = Color.argb(((1 - p) * 230).toInt(), Color.red(accent), Color.green(accent), Color.blue(accent))
        line.strokeWidth = ((4.5 * (1 - p) + 0.8) * density).toFloat()
        c.drawCircle(cx, cy, shock, line)
        line.color = Color.argb(((1 - p) * 120).toInt(), 255, 255, 255)
        line.strokeWidth = 1.4f * density
        c.drawCircle(cx, cy, shock * 0.74f, line)

        // 1. 形状分裂、旋转、放大
        for (k in 0 until 4) {
            val grow = 1.0 + p * (5.4 + k * 1.9)
            val r = 11.0 * grow + k * 6.0
            line.color = rgb(cs.color, (fade * (200 - k * 40)).toInt().coerceIn(0, 255))
            line.strokeWidth = (2.4f - k * 0.35f) * density
            c.drawPath(shapePathScreen(cx, cy, u(r), cs.shape, p * Math.PI * (1.0 + k * 0.5)), line)
        }

        // 2. 直线从缺口扫出去
        for (k in 0 until 12) {
            val a = k * Math.PI / 6.0 + p * 0.35
            val len = u(p * 260.0)
            line.color = rgb(cs.color, (fade * 150).toInt())
            line.strokeWidth = 1.5f * density
            c.drawLine(cx, cy, cx + (cos(a) * len).toFloat(), cy + (sin(a) * len * ISO).toFloat(), line)
        }

        // 3. 色彩冲开（径向）
        val radius = (u(p * 420.0)).coerceAtLeast(1f)
        val shader = RadialGradient(
            cx, cy, radius,
            intArrayOf(Color.argb((115 * fade).toInt(), Color.red(accent), Color.green(accent), Color.blue(accent)), Color.TRANSPARENT),
            null, Shader.TileMode.CLAMP
        )
        fill.shader = shader
        c.drawCircle(cx, cy, radius, fill)
        fill.shader = null

        // 4. 上下黑边
        val barH = (cs.bars * 52f * density).toFloat()
        if (barH > 0.5f) {
            fill.color = Color.rgb(4, 4, 10)
            c.drawRect(0f, 0f, width.toFloat(), barH, fill)
            c.drawRect(0f, height - barH, width.toFloat(), height.toFloat(), fill)
            line.color = Color.argb((cs.bars * 150).toInt(), 210, 220, 245)
            line.strokeWidth = 1f * density
            c.drawLine(0f, barH, width.toFloat(), barH, line)
            c.drawLine(0f, height - barH, width.toFloat(), height - barH, line)
        }
    }

    private fun drawHud(c: Canvas, w: Float, h: Float) {
        val pad = 20f * density
        fill.color = Color.argb(170, 0, 0, 0)
        val panel = RectF(pad - 10f * density, pad - 12f * density, pad + 210f * density, pad + 44f * density)
        c.drawRoundRect(panel, 10f * density, 10f * density, fill)
        line.color = rgb(Palette.INK.toLong(), 28)
        line.strokeWidth = 1f * density
        c.drawRoundRect(panel, 10f * density, 10f * density, line)
        title.color = rgb(Palette.INK.toLong(), 225)
        title.textSize = 15f * density
        title.letterSpacing = 0.3f
        c.drawText("SHAPE FIELD", pad, pad + 12f * density, title)

        text.textSize = 10f * density
        text.color = rgb(Palette.INK.toLong(), 120)
        c.drawText("嵌入 ${field.fitted}    分数 ${field.score}", pad, pad + 32f * density, text)

        // 左：摇杆（固定基座，四向对称）
        joyOx = 88f * density
        joyOy = h - 108f * density
        if (!joyActive) { joyX = joyOx; joyY = joyOy }
        line.color = rgb(Palette.INK.toLong(), if (joyActive) 90 else 40)
        line.strokeWidth = 1.2f * density
        c.drawCircle(joyOx, joyOy, 46f * density, line)
        fill.color = rgb(Palette.INK.toLong(), if (joyActive) 120 else 45)
        c.drawCircle(joyX, joyY, 17f * density, fill)

        // 右：三种形态 + 冲刺
        shapeRects = ArrayList()
        val bx = w - 64f * density
        val by = h - 210f * density
        for ((i, s) in SShape.entries.withIndex()) {
            val cx = bx
            val cy = by + i * 68f * density
            val rect = RectF(cx - 28f * density, cy - 28f * density, cx + 28f * density, cy + 28f * density)
            shapeRects.add(s to rect)
            val active = field.shape == s
            fill.color = Color.argb(if (active) 210 else 150, 0, 0, 0)
            c.drawCircle(cx, cy, 28f * density, fill)
            line.color = rgb(if (active) Palette.PINK.toLong() else Palette.INK.toLong(), if (active) 240 else 110)
            line.strokeWidth = (if (active) 2.2f else 1.3f) * density
            c.drawPath(shapePathScreen(cx, cy - 3f * density, 14f * density, s), line)
            text.textSize = 8.5f * density
            text.color = rgb(if (active) Palette.PINK.toLong() else Palette.INK.toLong(), if (active) 230 else 120)
            text.textAlign = Paint.Align.CENTER
            c.drawText(s.cn, cx, cy + 21f * density, text)
            text.textAlign = Paint.Align.LEFT
        }
        dashRect = RectF(bx - 30f * density, by + 3 * 68f * density - 18f * density, bx + 30f * density, by + 3 * 68f * density + 26f * density)
        line.color = rgb(Palette.BLUE.toLong(), 190)
        line.strokeWidth = 1.6f * density
        c.drawRoundRect(dashRect, 12f * density, 12f * density, line)
        text.textSize = 11f * density
        text.color = rgb(Palette.BLUE.toLong(), 210)
        text.textAlign = Paint.Align.CENTER
        c.drawText("冲刺", bx, dashRect.centerY() + 4f * density, text)
        text.textAlign = Paint.Align.LEFT

        if (toast.isNotEmpty() && System.currentTimeMillis() < toastUntil) {
            text.textSize = 12f * density
            text.color = rgb(Palette.INK.toLong(), 220)
            text.textAlign = Paint.Align.CENTER
            c.drawText(toast, w / 2f, h * 0.28f, text)
            text.textAlign = Paint.Align.LEFT
        }
    }

    private fun shapePath(x: Double, y: Double, r: Double, shape: SShape, rot: Double): Path {
        path.reset()
        when (shape) {
            SShape.CIRCLE -> path.addOval(
                RectF(sx(x) - u(r), sy(y) - vv(r), sx(x) + u(r), sy(y) + vv(r)), Path.Direction.CW
            )
            SShape.SQUARE -> {
                path.moveTo(sx(x - r), sy(y - r))
                path.lineTo(sx(x + r), sy(y - r))
                path.lineTo(sx(x + r), sy(y + r))
                path.lineTo(sx(x - r), sy(y + r))
                path.close()
            }
            SShape.TRIANGLE -> {
                for (k in 0..2) {
                    val a = rot + k * 2.0 * PI / 3.0 - PI / 2
                    val px = sx(x + cos(a) * r * 1.15)
                    val py = sy(y + sin(a) * r * 1.15)
                    if (k == 0) path.moveTo(px, py) else path.lineTo(px, py)
                }
                path.close()
            }
        }
        return path
    }

    /** 屏幕坐标版本，用于 UI 上的形状按钮。 */
    private fun shapePathScreen(cx: Float, cy: Float, r: Float, shape: SShape, rot: Double = 0.0): Path {
        val p = Path()
        when (shape) {
            SShape.CIRCLE -> p.addCircle(cx, cy, r, Path.Direction.CW)
            SShape.SQUARE -> {
                p.moveTo(cx - r, cy - r); p.lineTo(cx + r, cy - r)
                p.lineTo(cx + r, cy + r); p.lineTo(cx - r, cy + r); p.close()
            }
            SShape.TRIANGLE -> {
                for (k in 0..2) {
                    val a = rot + k * 2.0 * PI / 3.0 - PI / 2
                    val px = (cx + cos(a) * r * 1.15).toFloat()
                    val py = (cy + sin(a) * r * 1.15).toFloat()
                    if (k == 0) p.moveTo(px, py) else p.lineTo(px, py)
                }
                p.close()
            }
        }
        return p
    }

    // ---------------------------------------------------------------- 触控

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val x = e.x
        val y = e.y
        if (e.actionMasked == MotionEvent.ACTION_DOWN) {
            android.util.Log.i("World", "touch down at $x,$y")
        }
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (dashRect.contains(x, y)) {
                    field.dash()
                    performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    return true
                }
                for ((s, rect) in shapeRects) {
                    if (rect.contains(x, y)) {
                        field.setShape(s)
                        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        toast = "形态 · ${s.cn}"
                        toastUntil = System.currentTimeMillis() + 900
                        return true
                    }
                }
                if (x < 250f * density && y < 70f * density) {
                    android.util.Log.i("World", "cutscene triggered from HUD")
                    field.triggerCutscene()
                    toast = "过场 · 几何运动"
                    toastUntil = System.currentTimeMillis() + 900
                    return true
                }
                if (x < width * 0.5f) {
                    joyActive = true
                    joyX = x; joyY = y
                    updateStick(x, y)
                }
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (joyActive) updateStick(x, y)
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                joyActive = false
                inputX = 0.0
                inputY = 0.0
                return true
            }
        }
        return true
    }

    private fun updateStick(tx: Float, ty: Float) {
        val maxR = 46f * density
        val dx = tx - joyOx
        val dy = ty - joyOy
        val len = hypot(dx, dy)
        if (len < 1f) { inputX = 0.0; inputY = 0.0; return }
        val k = if (len > maxR) maxR / len else 1f
        joyX = joyOx + dx * k
        joyY = joyOy + dy * k
        val dead = 0.16 * maxR
        val mag = ((len - dead) / (maxR - dead)).coerceIn(0.0, 1.0)
        inputX = (dx / len) * mag
        inputY = (dy / len) * mag
    }

    private fun save() {
        prefs.edit()
            .putLong("seed", field.seed)
            .putFloat("px", field.px.toFloat())
            .putFloat("py", field.py.toFloat())
            .putInt("shape", field.shape.ordinal)
            .putInt("score", field.score)
            .putInt("fitted", field.fitted)
            .apply()
    }

    override fun onDetachedFromWindow() {
        sound.release()
        super.onDetachedFromWindow()
    }

    companion object {
        private const val VIEW_W = 330.0
        private const val ISO = 0.78
        private const val CELL = 44.0
        private const val LIFT = 13.0
    }
}
