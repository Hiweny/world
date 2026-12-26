package world.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import world.core.Camera
import world.core.Geometry
import world.core.HexLattice
import world.core.Palette
import world.core.World

/**
 * 世界的窗口。
 *
 * 渲染只有三层：
 *   未点亮的地方留黑；波峰连成一条折线；心跳标一个圆。
 * 剩下的都交给规则本身。
 */
class WorldView(context: Context) : SurfaceView(context), SurfaceHolder.Callback, Runnable {

    private val seedValue = System.currentTimeMillis()

    /** 世界在 surfaceCreated 里按屏幕比例重造，保证铺满整块屏，而不是两边留黑。 */
    private var world = World(World.DEFAULT_COLS, World.DEFAULT_ROWS, seedValue)
    private var camera = Camera(
        centerX = world.lattice.width / 2.0,
        centerY = world.lattice.height / 2.0,
        zoom = 1.0
    )

    private var thread: Thread? = null

    @Volatile
    private var running = false

    @Volatile
    private var paused = false

    @Volatile
    private var speed = 1

    /** UI 线程只负责排队，世界的写入统一在渲染线程里做，避免并发踩状态。 */
    private val pending = ConcurrentLinkedQueue<Runnable>()

    private var accumulator = 0.0
    private var lastNanos = 0L

    private val lineSoft = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val lineHard = Paint(lineSoft)
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val ghost = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val hud = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
    }
    private val plate = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.BLACK
        alpha = 90
    }
    private var vignette: Paint? = null

    private var ghostBuf = FloatArray(0)
    private var lineBuf = FloatArray(0)

    private var initialized = false
    private var density = 1f
    private var eraFlashUntil = 0L
    private val startedAt = System.nanoTime()

    private val handler = Handler(Looper.getMainLooper())
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var downTime = 0L
    private var pinchStart = 0f
    private var zoomStart = 1.0
    private var moved = false
    private var lastTapAt = 0L
    private var longPress: Runnable? = null

    init {
        density = resources.displayMetrics.density
        holder.addCallback(this)
        isFocusable = true
        world.onEra = { _, _ -> eraFlashUntil = System.nanoTime() + 1_200_000_000L }
    }

    // ------------------------------------------------------------- 生命周期

    fun resume() {
        paused = false
        lastNanos = System.nanoTime()
    }

    fun pause() {
        paused = true
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        val frame = holder.surfaceFrame
        if (!initialized && frame.width() > 0 && frame.height() > 0) {
            world = World.fittedTo(
                frame.width().toFloat(),
                frame.height().toFloat(),
                World.DEFAULT_ROWS,
                seedValue
            )
            camera = Camera(
                centerX = world.lattice.width / 2.0,
                centerY = world.lattice.height / 2.0,
                zoom = 1.0
            )
            initialized = true
        }
        world.onEra = { _, _ -> eraFlashUntil = System.nanoTime() + 1_200_000_000L }
        ensureBuffers()
        running = true
        lastNanos = System.nanoTime()
        thread = Thread(this, "world-render").also { it.start() }
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        ensureBuffers()
        buildVignette(width, height)
    }

    /** 缓冲按世界规模一次性准备好；surfaceCreated 早于 surfaceChanged，所以两处都要能建。 */
    private fun ensureBuffers() {
        val count = world.lattice.count
        if (ghostBuf.size < count * 2) ghostBuf = FloatArray(count * 2)
        if (lineBuf.size < count * 8) lineBuf = FloatArray(count * 8)
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        running = false
        thread?.let { t ->
            t.interrupt()
            try {
                t.join(600)
            } catch (_: InterruptedException) {
            }
        }
        thread = null
    }

    private fun buildVignette(w: Int, h: Int) {
        if (w <= 0 || h <= 0) return
        val radius = hypot(w.toDouble(), h.toDouble()).toFloat() * 0.62f
        val shader = RadialGradient(
            w / 2f, h / 2f, radius,
            intArrayOf(Color.TRANSPARENT, Color.TRANSPARENT, 0xCC05070A.toInt()),
            floatArrayOf(0f, 0.62f, 1f),
            Shader.TileMode.CLAMP
        )
        vignette = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.shader = shader }
    }

    // ------------------------------------------------------------- 主循环

    override fun run() {
        while (running) {
            val now = System.nanoTime()
            var dt = (now - lastNanos) / 1_000_000_000.0
            lastNanos = now
            if (dt > 0.25) dt = 0.25
            if (dt < 0.0) dt = 0.0

            while (true) {
                val action = pending.poll() ?: break
                action.run()
            }

            if (!paused) {
                accumulator += dt * TICKS_PER_SECOND * speed
                var guard = 0
                while (accumulator >= 1.0 && guard < 24) {
                    world.step()
                    accumulator -= 1.0
                    guard++
                }
                if (guard == 24) accumulator = 0.0
            } else {
                accumulator = 0.0
            }

            drawFrame()
            try {
                Thread.sleep(6)
            } catch (_: InterruptedException) {
                return
            }
        }
    }

    private fun drawFrame() {
        val canvas = holder.lockCanvas() ?: return
        try {
            renderFrame(canvas)
        } finally {
            holder.unlockCanvasAndPost(canvas)
        }
    }

    private fun renderFrame(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        canvas.drawColor(Palette.BG)

        val lat: HexLattice = world.lattice
        ensureBuffers()
        val p = camera.projector(lat.width, lat.height, w, h)

        // 1. 暗纹晶格
        ghost.color = Palette.GHOST
        ghost.alpha = 55
        ghost.strokeWidth = max(1.0f, 1.0f * density)
        ghost.strokeCap = Paint.Cap.ROUND
        var gi = 0
        for (i in 0 until lat.count) {
            ghostBuf[gi++] = p.sx(lat.x(i))
            ghostBuf[gi++] = p.sy(lat.y(i))
        }
        canvas.drawPoints(ghostBuf, 0, gi, ghost)

        // 2. 余温
        dot.color = Palette.REFRACT
        dot.alpha = 55
        val r1 = max(0.9f, 0.9f * density)
        for (i in Geometry.afterglowCells(world)) {
            canvas.drawCircle(p.sx(lat.x(i)), p.sy(lat.y(i)), r1, dot)
        }

        // 3. 波峰折线（跨接缝的边先跳过）
        val seg = Geometry.leadingSegments(world)
        var s = 0
        var f = 0
        while (s + 1 < seg.size && f + 3 < lineBuf.size) {
            val a = seg[s]
            val b = seg[s + 1]
            val dx = lat.x(a) - lat.x(b)
            val dy = lat.y(a) - lat.y(b)
            if (abs(dx) > lat.width / 2.0 || abs(dy) > lat.height / 2.0) {
                s += 2
                continue
            }
            lineBuf[f] = p.sx(lat.x(a))
            lineBuf[f + 1] = p.sy(lat.y(a))
            lineBuf[f + 2] = p.sx(lat.x(b))
            lineBuf[f + 3] = p.sy(lat.y(b))
            s += 2
            f += 4
        }

        lineSoft.color = Palette.CREST
        lineSoft.alpha = 18
        lineSoft.strokeWidth = max(5.0f, 7.0f * density)
        canvas.drawLines(lineBuf, 0, f, lineSoft)

        lineHard.color = Palette.CREST
        lineHard.alpha = 185
        lineHard.strokeWidth = max(1.0f, 1.1f * density)
        canvas.drawLines(lineBuf, 0, f, lineHard)

        // 4. 前沿的点
        val lead = Geometry.leadingCells(world)
        dot.color = Palette.CREST
        dot.alpha = 28
        val halo = max(2.4f, 3.2f * density)
        for (c in lead) {
            canvas.drawCircle(p.sx(lat.x(c)), p.sy(lat.y(c)), halo, dot)
        }
        dot.alpha = 240
        val core = max(1.0f, 1.3f * density)
        for (c in lead) {
            canvas.drawCircle(p.sx(lat.x(c)), p.sy(lat.y(c)), core, dot)
        }

        // 5. 波带的尾巴（暖色渐隐）
        val ex = world.rules.excite
        for (c in Geometry.tailCells(world)) {
            val age = world.state[c].toInt()
            val k = 1.0 - (age - 1).toDouble() / max(1, ex - 1)
            dot.color = Palette.WAVE
            dot.alpha = (150.0 * k).toInt().coerceIn(0, 200)
            canvas.drawCircle(p.sx(lat.x(c)), p.sy(lat.y(c)), max(0.9f, 1.1f * density), dot)
        }

        // 6. 心跳
        ring.strokeWidth = max(1.0f, 1.2f * density)
        ring.color = Palette.CORE
        ring.alpha = 110
        dot.color = Palette.CORE
        dot.alpha = 255
        for (src in world.sources) {
            val x = p.sx(lat.x(src.cell))
            val y = p.sy(lat.y(src.cell))
            canvas.drawCircle(x, y, 8f * density, ring)
            canvas.drawCircle(x, y, 1.8f * density, dot)
        }

        // 7. 暗角
        vignette?.let { canvas.drawRect(0f, 0f, w, h, it) }

        // 8. HUD
        drawHud(canvas, w, h)
    }

    private fun drawHud(canvas: Canvas, w: Float, h: Float) {
        val pad = 20f * density
        canvas.drawRoundRect(
            pad - 10f * density, pad - 14f * density,
            pad + 232f * density, pad + 56f * density,
            10f * density, 10f * density, plate
        )

        hud.color = Palette.CREST
        hud.textSize = 12f * density
        hud.letterSpacing = 0.32f
        hud.alpha = 200
        canvas.drawText("WORLD", pad, pad + 6f * density, hud)

        hud.letterSpacing = 0.06f
        hud.textSize = 9.5f * density
        hud.alpha = 115
        canvas.drawText("纪元 ${world.generation} · ${world.rules.label}", pad, pad + 24f * density, hud)
        val m = world.metrics()
        canvas.drawText(
            "活跃 ${(m.active * 100).toInt()}% · 前沿 ${(m.crest * 100).toInt()}%",
            pad, pad + 40f * density, hud
        )

        hud.textSize = 10f * density
        hud.alpha = if (paused) 220 else 150
        val label = if (paused) "‖ 暂停" else "×$speed"
        val tw = hud.measureText(label)
        canvas.drawText(label, w - pad - tw, pad + 6f * density, hud)

        val flash = (eraFlashUntil - System.nanoTime()) / 1_200_000_000.0
        if (flash > 0.0) {
            hud.alpha = (70 * flash).toInt().coerceIn(0, 70)
            hud.textSize = 10f * density
            val text = "规则改写 · 纪元 ${world.generation}"
            val tw2 = hud.measureText(text)
            canvas.drawText(text, (w - tw2) / 2f, h - pad, hud)
        }

        val age = (System.nanoTime() - startedAt) / 1_000_000_000.0
        if (age in 0.0..8.0) {
            val a = if (age < 5.0) 120.0 else 120.0 * (8.0 - age) / 3.0
            hud.alpha = a.toInt().coerceIn(0, 120)
            hud.textSize = 10f * density
            val tip = "轻触投波  ·  长按置核  ·  双指缩放  ·  双击加速"
            val tw3 = hud.measureText(tip)
            canvas.drawText(tip, (w - tw3) / 2f, h - pad - 16f * density, hud)
        }
    }

    // ------------------------------------------------------------- 手势

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                lastX = downX
                lastY = downY
                downTime = System.currentTimeMillis()
                moved = false
                scheduleLongPress()
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                cancelPendingLongPress()
                if (event.pointerCount >= 2) {
                    pinchStart = distance(event)
                    zoomStart = camera.zoom
                }
            }

            MotionEvent.ACTION_MOVE -> {
                if (event.pointerCount >= 2) {
                    val d = distance(event)
                    if (pinchStart > 1f && d > 1f) {
                        camera.zoom = (zoomStart * (d / pinchStart)).coerceIn(0.28, 9.0)
                    }
                    moved = true
                } else {
                    val dx = event.x - lastX
                    val dy = event.y - lastY
                    if (abs(event.x - downX) > 12f * density || abs(event.y - downY) > 12f * density) {
                        if (!moved) cancelPendingLongPress()
                        moved = true
                    }
                    if (moved) {
                        val p = camera.projector(
                            world.lattice.width, world.lattice.height,
                            width.toFloat(), height.toFloat()
                        )
                        camera.centerX -= dx / p.scale
                        camera.centerY -= dy / p.scale
                    }
                    lastX = event.x
                    lastY = event.y
                }
            }

            MotionEvent.ACTION_POINTER_UP -> {
                pinchStart = 0f
            }

            MotionEvent.ACTION_UP -> {
                cancelPendingLongPress()
                val dt = System.currentTimeMillis() - downTime
                if (!moved && dt < 260) {
                    val now = System.currentTimeMillis()
                    if (now - lastTapAt < 300) {
                        speed = when (speed) {
                            1 -> 2
                            2 -> 4
                            4 -> 8
                            else -> 1
                        }
                        lastTapAt = 0
                    } else {
                        lastTapAt = now
                        tapAt(event.x, event.y)
                    }
                }
            }

            MotionEvent.ACTION_CANCEL -> cancelPendingLongPress()
        }
        return true
    }

    private fun distance(e: MotionEvent): Float {
        if (e.pointerCount < 2) return 0f
        return hypot(e.getX(0) - e.getX(1), e.getY(0) - e.getY(1))
    }

    private fun tapAt(sx: Float, sy: Float) {
        pending.add(
            Runnable {
                val p = camera.projector(
                    world.lattice.width, world.lattice.height, width.toFloat(), height.toFloat()
                )
                world.exciteAt(p.wx(sx), p.wy(sy))
            }
        )
    }

    private fun scheduleLongPress() {
        val x = downX
        val y = downY
        val r = Runnable {
            pending.add(
                Runnable {
                    val p = camera.projector(
                        world.lattice.width, world.lattice.height, width.toFloat(), height.toFloat()
                    )
                    world.toggleSource(world.lattice.nearest(p.wx(x), p.wy(y)))
                }
            )
        }
        longPress = r
        handler.postDelayed(r, 520)
    }

    private fun cancelPendingLongPress() {
        longPress?.let { handler.removeCallbacks(it) }
        longPress = null
    }

    companion object {
        private const val TICKS_PER_SECOND = 30.0
    }
}