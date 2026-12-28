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
import world.core.shape.FieldGeom
import world.core.shape.Mut
import world.core.shape.Seg
import world.core.shape.Socket
import world.core.shape.ZoneGeom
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
    private var joyPointer = -1
    private var joyActive = false
    private var joyX = 0f
    private var joyY = 0f
    private var joyOx = 0f
    private var joyOy = 0f

    private var districtKey = 0
    private var banner = ""
    private var bannerUntil = 0L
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
    private var morphRect = RectF()
    private var morphPointer = -1
    private var morphStartY = 0f
    private var morphSwiped = false
    private val geomCache = HashMap<Long, ZoneGeom>()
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
        prefs.getString("mutation", "")?.takeIf { it.isNotEmpty() }?.split(";")?.forEach { e ->
            val parts = e.split(":")
            if (parts.size == 2) {
                parts[0].toLongOrNull()?.let { k -> parts[1].toIntOrNull()?.let { v -> field.mutation[k] = v } }
            }
        }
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

            val beforeFit = field.fitted
            val beforeReject = field.rejected
            val beforeStarve = field.starved
            val beforeNeed = field.needSolid
            val beforeEnergy = field.energy.sum()
            field.update(dt * timeScale(), inputX, inputY, dt)
            if (field.fitted > beforeFit) {
                geomCache.clear()
                val s = field.shape
                toast = when (s) {
                    SShape.CIRCLE -> "圆 · 这片的长线转了 10°"
                    SShape.SQUARE -> "方 · 这片多了一层色板"
                    SShape.TRIANGLE -> "三角 · 母题多了一圈"
                }
                toastUntil = System.currentTimeMillis() + 1600
                sound.fit(field.fitted)
                performHapticFeedback(HapticFeedbackConstants.CONFIRM)
            } else if (field.rejected > beforeReject) {
                sound.reject()
                performHapticFeedback(HapticFeedbackConstants.REJECT)
            }
            if (field.needSolid > beforeNeed) {
                sound.reject()
                toast = "这里要立体形态 · 上推升维"
                toastUntil = System.currentTimeMillis() + 1500
            }
            if (field.starved > beforeStarve) {
                sound.reject()
                toast = "能量不足 · 先去吸收线灵"
                toastUntil = System.currentTimeMillis() + 1500
            }
            if (field.energy.sum() > beforeEnergy) {
                sound.pulse()
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            }
            val spd = hypot(field.vx.toDouble(), field.vy.toDouble())
            spin += spd / 120.0 * dt * 3.0
            if (spin > 1000.0) spin -= 1000.0
            val (dx, dy) = field.districtOf(field.px, field.py)
            val dkey = dx * 7919 + dy
            if (dkey != districtKey) {
                districtKey = dkey
                val (cnt, dom) = field.districtState(dx, dy)
                if (cnt >= 3) {
                    val tName = ShapeField.districtName(dx, dy, field.seed)
                    val type = when (dom) { 0 -> "圆之域"; 1 -> "方之域"; 2 -> "三角之域"; else -> "立体之域" }
                    banner = "「$tName」· $type · 已改写 $cnt 块"
                    bannerUntil = System.currentTimeMillis() + 2600
                }
            }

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
        val zx0 = Math.floor(left / FieldGeom.ZONE).toInt()
        val zx1 = Math.floor(right / FieldGeom.ZONE).toInt()
        val zy0 = Math.floor(top / FieldGeom.ZONE).toInt()
        val zy1 = Math.floor(bottom / FieldGeom.ZONE).toInt()

        // 2. 构筑：实心母题 → 闭合线 → 色板 → 长直线
        for (zy in zy0..zy1) for (zx in zx0..zx1) {
            val z = geom(zx, zy)
            for (seg in z.lines) {
                // 景深：离得越远越淡、越细
                val mx = (seg.x0 + seg.x1) / 2
                val my = (seg.y0 + seg.y1) / 2
                val d = hypot(mx - camX, my - camY)
                val near = (1.0 - (d / 2400.0).coerceIn(0.0, 0.45))
                line.color = rgb(z.main, (185 * near).toInt().coerceIn(60, 255))
                line.strokeWidth = (1.5 * near).toFloat() * density
                c.drawLine(sx(seg.x0), sy(seg.y0), sx(seg.x1), sy(seg.y1), line)
            }
            for (f in z.fills) {
                val poly = Path()
                poly.moveTo(sx(f[0]), sy(f[1]))
                var i = 2
                while (i < f.size) { poly.lineTo(sx(f[i]), sy(f[i + 1])); i += 2 }
                poly.close()
                fill.color = rgb(z.fill, 34)
                c.drawPath(poly, fill)
            }
            val solidLevel = Mut.solid(field.mutationOf(zx, zy))
            if (solidLevel > 0) {
                // 整块长成体：母题先压一层侧壁，再画顶面
                for (l in z.loops) {
                    val poly = Path()
                    poly.moveTo(sx(l[0]), sy(l[1]))
                    var i = 2
                    while (i < l.size) { poly.lineTo(sx(l[i]), sy(l[i + 1])); i += 2 }
                    poly.close()
                    c.save()
                    c.translate(0f, vv(26.0))
                    fill.color = rgb(z.fill, 55)
                    c.drawPath(poly, fill)
                    line.color = rgb(z.main, 80)
                    line.strokeWidth = 1.1f * density
                    c.drawPath(poly, line)
                    c.restore()
                }
            }
            for (l in z.loops) {
                val poly = Path()
                poly.moveTo(sx(l[0]), sy(l[1]))
                var i = 2
                while (i < l.size) { poly.lineTo(sx(l[i]), sy(l[i + 1])); i += 2 }
                poly.close()
                line.color = rgb(z.main, 150)
                line.strokeWidth = 1.6f * density
                c.drawPath(poly, line)
                c.save()
                c.translate(0f, vv(7.0))
                line.color = rgb(z.main, 40)
                c.drawPath(poly, line)
                c.restore()
            }
            // 刚被改写的块：一圈往外走的余波
            val age = field.ageOf(zx, zy)
            if (age in 0.0..3.2) {
                val k2 = (age / 3.2)
                line.color = rgb(z.main, ((1 - k2) * 150).toInt())
                line.strokeWidth = 1.6f * density
                c.drawCircle(sx(z.motifX), sy(z.motifY), u(z.motifR * (1.0 + k2 * 3.2)), line)
            }
            drawSlabs(c, z)
        }

        // 已“成区”的大区，在中心淡淡标一个名字
        run {
            val zx0 = Math.floor((camX - VIEW_W) / FieldGeom.ZONE).toInt()
            val zx1 = Math.floor((camX + VIEW_W) / FieldGeom.ZONE).toInt()
            val zy0 = Math.floor((camY - VIEW_W) / FieldGeom.ZONE).toInt()
            val zy1 = Math.floor((camY + VIEW_W) / FieldGeom.ZONE).toInt()
            val seen = HashSet<Long>()
            for (zy in zy0..zy1) for (zx in zx0..zx1) {
                val dx = Math.floorDiv(zx, 3)
                val dy = Math.floorDiv(zy, 3)
                val id = (dx.toLong() shl 32) xor (dy.toLong() and 0xFFFFFFFFL)
                if (!seen.add(id)) continue
                val (cnt, _) = field.districtState(dx, dy)
                if (cnt < 3) continue
                val cxw = dx * 3 * FieldGeom.ZONE + FieldGeom.ZONE * 1.5
                val cyw = dy * 3 * FieldGeom.ZONE + FieldGeom.ZONE * 1.5
                text.textSize = 9f * density
                text.color = rgb(Palette.INK.toLong(), 60)
                text.textAlign = Paint.Align.CENTER
                c.drawText(ShapeField.districtName(dx, dy, field.seed), sx(cxw), sy(cyw), text)
                text.textAlign = Paint.Align.LEFT
            }
        }

        // 线灵
        for (sp in field.spiritsNear(camX, camY, VIEW_W * 1.4)) {
            val rr = u(6.2)
            when (sp.kind) {
                0 -> { // 顺流：实心 + 单环
                    fill.color = rgb(sp.color, 170)
                    c.drawCircle(sx(sp.x), sy(sp.y), rr, fill)
                    line.color = rgb(sp.color, 230)
                    line.strokeWidth = 1f * density
                    c.drawCircle(sx(sp.x), sy(sp.y), rr * 1.9f, line)
                }
                1 -> { // 逆流：空心 + 双环
                    line.color = rgb(sp.color, 235)
                    line.strokeWidth = 1.3f * density
                    c.drawCircle(sx(sp.x), sy(sp.y), rr, line)
                    c.drawCircle(sx(sp.x), sy(sp.y), rr * 2.0f, line)
                }
                3 -> { // 绕母题：小三角 + 光点
                    fill.color = rgb(sp.color, 210)
                    c.drawCircle(sx(sp.x), sy(sp.y), rr * 0.9f, fill)
                    line.color = rgb(sp.color, 150)
                    line.strokeWidth = 1f * density
                    val q = rr * 2.6f
                    val tri = Path()
                    tri.moveTo(sx(sp.x), sy(sp.y) - q)
                    tri.lineTo(sx(sp.x) + q * 0.8f, sy(sp.y) + q * 0.6f)
                    tri.lineTo(sx(sp.x) - q * 0.8f, sy(sp.y) + q * 0.6f)
                    tri.close()
                    c.drawPath(tri, line)
                }
                else -> { // 环流：方形
                    line.color = rgb(sp.color, 235)
                    line.strokeWidth = 1.3f * density
                    val q = rr * 1.4f
                    c.drawRect(sx(sp.x) - q, sy(sp.y) - q, sx(sp.x) + q, sy(sp.y) + q, line)
                }
            }
        }

        // 3. 缺口：落在族线上，一眼能看出“线被切了一个口”
        for (zy in zy0..zy1) for (zx in zx0..zx1) {
            for (sock in field.socketsFor(zx, zy)) drawSocket(c, sock)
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

    /** 整个域缓慢呼吸，幅度很小，只是让画面不死。 */
    private fun breath(zx: Int, zy: Int): Double {
        val phase = ((zx * 73856093) xor (zy * 19349663)).toDouble() * 0.001
        return sin(time * 0.6 + phase)
    }

    private fun geom(zx: Int, zy: Int): ZoneGeom {
        val k = (zx.toLong() shl 32) xor (zy.toLong() and 0xFFFFFFFFL)
        val bias = field.biasOf(zx, zy)
        val tick = ((field.clockNow() * 0.8).toInt()) + ((bias * 16).toInt() shl 20)
        val ck = k xor (tick.toLong() shl 8)
        geomCache[ck]?.let { return it }
        val (cnt, dom) = field.districtState(Math.floorDiv(zx, 3), Math.floorDiv(zy, 3))
        val g = FieldGeom.of(
            zx, zy, field.seed, field.mutationOf(zx, zy), bias, field.clockNow(),
            if (cnt >= 3) dom else -1
        )
        if (geomCache.size > 260) geomCache.clear()
        geomCache[ck] = g
        return g
    }

    private fun drawSegs(c: Canvas, segs: List<Seg>, color: Long, alpha: Int, width: Float) {
        if (segs.isEmpty()) return
        line.color = rgb(color, alpha)
        line.strokeWidth = width * density
        for (s in segs) c.drawLine(sx(s.x0), sy(s.y0), sx(s.x1), sy(s.y1), line)
    }

    private fun drawSlabs(c: Canvas, z: ZoneGeom) {
        for (s in z.slabs) {
            val ux = cos(s.angle); val uy = sin(s.angle)
            val nx = -uy; val ny = ux
            val hw = s.w / 2; val hh = s.h / 2
            val p = Path()
            val xs = DoubleArray(4); val ys = DoubleArray(4)
            val ax = doubleArrayOf(s.x + ux * hw + nx * hh, s.x + ux * hw - nx * hh, s.x - ux * hw - nx * hh, s.x - ux * hw + nx * hh)
            val ay2 = doubleArrayOf(s.y + uy * hw + ny * hh, s.y + uy * hw - ny * hh, s.y - uy * hw - ny * hh, s.y - uy * hw + ny * hh)
            for (i in 0 until 4) { xs[i] = sx(ax[i]).toDouble(); ys[i] = sy(ay2[i]).toDouble() }
            p.moveTo(xs[0].toFloat(), ys[0].toFloat())
            for (i in 1 until 4) p.lineTo(xs[i].toFloat(), ys[i].toFloat())
            p.close()
            fill.color = rgb(s.color, 40)
            c.drawPath(p, fill)

            val side = Path()
            side.moveTo(xs[3].toFloat(), ys[3].toFloat())
            side.lineTo(xs[2].toFloat(), ys[2].toFloat())
            side.lineTo(xs[2].toFloat(), ys[2].toFloat() + vv(LIFT))
            side.lineTo(xs[3].toFloat(), ys[3].toFloat() + vv(LIFT))
            side.close()
            fill.color = rgb(s.color, 22)
            c.drawPath(side, fill)

            line.color = rgb(s.color, 96)
            line.strokeWidth = 1.1f * density
            c.drawPath(p, line)

            // 中缝：沿长轴一条细线，把整块读成“被切开的面”
            line.color = rgb(s.color, 64)
            line.strokeWidth = 0.9f * density
            c.drawLine(
                sx(s.x - ux * hw), sy(s.y - uy * hw),
                sx(s.x + ux * hw), sy(s.y + uy * hw), line
            )
        }
    }

    private fun drawSocket(c: Canvas, s: Socket) {
        if (s.threeD) {
            val px = sx(s.x); val py = sy(s.y); val rr = u(s.r)
            line.color = rgb(Palette.PINK.toLong(), if (s.filled) 120 else 210)
            line.strokeWidth = 1.8f * density
            c.drawCircle(px, py, rr, line)
            line.color = rgb(Palette.PINK.toLong(), 120)
            line.strokeWidth = 1.1f * density
            c.drawCircle(px, py, rr * 1.5f, line)
            // 中间一个极小的立方记号：说明“这里要立体”
            val q = rr * 0.42f
            val top = Path()
            top.moveTo(px, py - q * 1.5f); top.lineTo(px + q, py - q * 0.9f)
            top.lineTo(px, py - q * 0.3f); top.lineTo(px - q, py - q * 0.9f); top.close()
            fill.color = rgb(Palette.PINK.toLong(), 200)
            c.drawPath(top, fill)
            return
        }
        // 别压到控件上：右侧技能栏与左下摇杆范围内不画
        val px = sx(s.x); val py = sy(s.y)
        val r = u(s.r) * 1.9f
        if (px + r > width - 104f * density && py + r > height - 330f * density) return
        val jx = 88f * density; val jy = height - 108f * density
        if (hypot(px - jx, py - jy) < 74f * density) return
        // 先挖空，让下面的线断在缺口边上——读作“线上的槽”
        val p = shapePath(s.x, s.y, s.r, s.shape, 0.0)
        fill.color = Color.BLACK
        c.drawPath(p, fill)
        // 未填的缺口缓慢呼吸，让人一眼能找到
        val pulse = if (s.filled) 0.0 else (0.5 + 0.5 * sin(time * 2.0 + s.x * 0.01))
        line.color = rgb(s.color, if (s.filled) 110 else (170 + pulse * 85).toInt())
        line.strokeWidth = (if (s.filled) 1.6f else 2.4f) * density
        c.drawPath(p, line)
        if (!s.filled) {
            line.color = rgb(s.color, (26 + pulse * 40).toInt())
            line.strokeWidth = 1.2f * density
            c.drawPath(shapePath(s.x, s.y, s.r * (1.5 + pulse * 0.35), s.shape, 0.0), line)
        }
        // 内圈：小一号的同心形状，增加制图感
        line.color = rgb(s.color, if (s.filled) 60 else 90)
        line.strokeWidth = 1.0f * density
        c.drawPath(shapePath(s.x, s.y, s.r * 0.55, s.shape, 0.0), line)
        if (s.filled) {
            fill.color = rgb(s.color, 200)
            c.drawPath(p, fill)
        }
    }

    private var spin = 0.0

    /** 在指定位置画当前形态：平面是色块，立体是有面有影的块。 */
    private fun drawFormation(c: Canvas, cx: Float, cy: Float, r: Float) {
        if (!field.solid) {
            val p = shapePathScreen(cx, cy - r * 0.12f, r, field.shape, Math.toRadians(0.0))
            fill.color = rgb(Palette.PINK.toLong(), 246)
            c.drawPath(p, fill)
            line.color = rgb(Palette.INK.toLong(), 190)
            line.strokeWidth = 1.4f * density
            c.drawPath(p, line)
            // 底部一条暗边，像一块有厚度的牌子
            line.color = rgb(Palette.PINK.toLong(), 90)
            line.strokeWidth = 3.5f * density
            val under = shapePathScreen(cx, cy - r * 0.12f + r * 0.30f, r, field.shape, 0.0)
            c.save()
            c.clipPath(under)
            c.drawPath(under, line)
            c.restore()
            return
        }
        when (field.shape) {
            SShape.CIRCLE -> { // 球
                val sh = RadialGradient(
                    cx - r * 0.35f, cy - r * 0.4f, r * 1.6f,
                    intArrayOf(Color.argb(255, 255, 248, 253), Color.argb(255, 250, 196, 231), Color.argb(255, 206, 130, 185)),
                    null, Shader.TileMode.CLAMP
                )
                fill.shader = sh
                c.drawCircle(cx, cy, r, fill)
                fill.shader = null
                line.color = Color.argb(210, 255, 255, 255)
                line.strokeWidth = 1.2f * density
                c.drawCircle(cx, cy, r, line)
            }
            SShape.SQUARE -> { // 立方：顶面菱形 + 左右两个立面，高度等于宽度才不扁
                val w = r                    // 半宽
                val d = r * 0.52f            // 顶面半深
                val h = r * 1.55f            // 立面高
                val top = Path()
                top.moveTo(cx, cy - d - h * 0.5f)
                top.lineTo(cx + w, cy - h * 0.5f)
                top.lineTo(cx, cy + d - h * 0.5f)
                top.lineTo(cx - w, cy - h * 0.5f)
                top.close()
                fill.color = Color.argb(255, 255, 224, 245)
                c.drawPath(top, fill)
                val left = Path()
                left.moveTo(cx - w, cy - h * 0.5f); left.lineTo(cx, cy + d - h * 0.5f)
                left.lineTo(cx, cy + d + h * 0.5f); left.lineTo(cx - w, cy + h * 0.5f); left.close()
                fill.color = Color.argb(255, 244, 170, 216)
                c.drawPath(left, fill)
                val right = Path()
                right.moveTo(cx + w, cy - h * 0.5f); right.lineTo(cx, cy + d - h * 0.5f)
                right.lineTo(cx, cy + d + h * 0.5f); right.lineTo(cx + w, cy + h * 0.5f); right.close()
                fill.color = Color.argb(255, 205, 128, 186)
                c.drawPath(right, fill)
                line.color = Color.argb(190, 255, 255, 255)
                line.strokeWidth = 1.1f * density
                c.drawPath(top, line); c.drawPath(left, line); c.drawPath(right, line)
            }
            SShape.TRIANGLE -> { // 棱锥：正面三角 + 背面暗面，底面是菱形
                val w = r
                val h = r * 1.7f
                val d = r * 0.45f
                val front = Path()
                front.moveTo(cx, cy - h * 0.6f)
                front.lineTo(cx + w, cy + h * 0.42f)
                front.lineTo(cx, cy + h * 0.42f + d)
                front.close()
                fill.color = Color.argb(255, 255, 220, 243)
                c.drawPath(front, fill)
                val back = Path()
                back.moveTo(cx, cy - h * 0.6f)
                back.lineTo(cx - w, cy + h * 0.42f)
                back.lineTo(cx, cy + h * 0.42f + d)
                back.close()
                fill.color = Color.argb(255, 210, 134, 190)
                c.drawPath(back, fill)
                line.color = Color.argb(190, 255, 255, 255)
                line.strokeWidth = 1.1f * density
                c.drawPath(front, line); c.drawPath(back, line)
            }
        }
    }

    private fun drawPlayer(c: Canvas) {
        if (field.solid) {
            val px = sx(field.px)
            val py = sy(field.py)
            val r = u(field.radius * 1.35)
            // 落地阴影：跟人分开一点，才读得出“浮着”
            fill.color = Color.argb(70, 0, 0, 0)
            c.drawOval(px - r * 0.9f, py + r * 0.95f, px + r * 0.9f, py + r * 1.35f, fill)
            line.color = rgb(Palette.INK.toLong(), 26)
            line.strokeWidth = 1f * density
            c.drawOval(px - r * 0.9f, py + r * 0.95f, px + r * 0.9f, py + r * 1.35f, line)

            // 翻滚：速度越快转得越快
            c.save()
            c.rotate((spin * 57.2958).toFloat(), px, py)
            drawFormation(c, px, py - r * 0.15f, r)
            c.restore()
            return
        }
        val r = field.radius
        val p = shapePath(field.px, field.py, r, field.shape, field.heading)
        fill.color = rgb(Palette.PINK.toLong(), 240)
        c.drawPath(p, fill)
        line.color = rgb(Palette.INK.toLong(), 235)
        line.strokeWidth = 2.2f * density
        c.drawPath(p, line)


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
        for (k in 0 until 8) {
            val a = k * Math.PI / 4.0 + p * 0.35
            val len = u(p * 130.0)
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
        val panel = RectF(pad - 10f * density, pad - 12f * density, pad + 230f * density, pad + 78f * density)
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
        if (field.solid) {
            text.textSize = 9.5f * density
            text.color = rgb(Palette.PINK.toLong(), 210)
            c.drawText("立体形态 · 嵌入口耗 2 格", pad + 118f * density, pad + 32f * density, text)
        }

        // 三种形状的能量：形状 + 数量
        var ex = pad + 2f * density
        val ey = pad + 58f * density
        for ((i, sh) in SShape.entries.withIndex()) {
            val e = field.energy[i]
            line.color = rgb(if (e > 0) Palette.INK.toLong() else Palette.INK.toLong(), if (e > 0) 210 else 60)
            line.strokeWidth = 1.3f * density
            c.drawPath(shapePathScreen(ex + 9f * density, ey, 6.5f * density, sh), line)
            text.textSize = 10f * density
            text.color = rgb(Palette.INK.toLong(), if (e > 0) 190 else 60)
            c.drawText("$e", ex + 20f * density, ey + 4f * density, text)
            ex += 46f * density
        }

        // 控件底衬：极淡的黑，只为了让按钮和世界分开
        fill.color = Color.argb(120, 0, 0, 0)
        c.drawRoundRect(
            RectF(w - 96f * density, h - 322f * density, w, h), 26f * density, 26f * density, fill
        )
        c.drawCircle(88f * density, h - 108f * density, 66f * density, fill)

        // 左：摇杆（固定基座，四向对称）
        joyOx = 88f * density
        joyOy = h - 108f * density
        if (!joyActive) { joyX = joyOx; joyY = joyOy }
        line.color = rgb(Palette.INK.toLong(), if (joyActive) 90 else 40)
        line.strokeWidth = 1.2f * density
        c.drawCircle(joyOx, joyOy, 40f * density, line)
        fill.color = rgb(Palette.INK.toLong(), if (joyActive) 120 else 45)
        c.drawCircle(joyX, joyY, 15f * density, fill)

        // 右：一个形态按钮（点一下换形，往上推升维）+ 冲刺
        val bx = w - 62f * density
        val by = h - 196f * density
        shapeRects = ArrayList()
        morphRect = RectF(bx - 34f * density, by - 34f * density, bx + 34f * density, by + 34f * density)
        fill.color = Color.argb(170, 0, 0, 0)
        c.drawCircle(bx, by, 34f * density, fill)
        line.color = rgb(Palette.PINK.toLong(), 225)
        line.strokeWidth = 2f * density
        c.drawCircle(bx, by, 34f * density, line)
        drawFormation(c, bx, by - 2f * density, 19f * density)

        text.textSize = 8.5f * density
        text.color = rgb(Palette.INK.toLong(), 150)
        text.textAlign = Paint.Align.CENTER
        c.drawText(if (field.solid) "上推升维 · 下推降维" else "点换形 · 上推升维", bx, by + 48f * density, text)
        text.textAlign = Paint.Align.LEFT

        dashRect = RectF(bx - 30f * density, by + 64f * density, bx + 30f * density, by + 108f * density)
        line.color = rgb(Palette.BLUE.toLong(), 190)
        line.strokeWidth = 1.6f * density
        c.drawRoundRect(dashRect, 12f * density, 12f * density, line)
        text.textSize = 11f * density
        text.color = rgb(Palette.BLUE.toLong(), 210)
        text.textAlign = Paint.Align.CENTER
        c.drawText("冲刺", bx, dashRect.centerY() + 4f * density, text)
        text.textAlign = Paint.Align.LEFT

        // 开局一句话：这世界要你干什么
        if (field.fitted == 0 && time < 14.0) {
            text.textSize = 11f * density
            text.color = rgb(Palette.INK.toLong(), (140 * (1.0 - time / 14.0)).toInt().coerceIn(0, 255))
            text.textAlign = Paint.Align.CENTER
            c.drawText("吸收线灵 · 攒能量 · 嵌入缺口，改写这一片", w / 2f, h - 34f * density, text)
            text.textAlign = Paint.Align.LEFT
        }

        val nowMs = System.currentTimeMillis()
        if (banner.isNotEmpty() && nowMs < bannerUntil) {
            val a = ((bannerUntil - nowMs) / 2600.0).coerceIn(0.0, 1.0)
            val alpha = (50 + 205 * min(1.0, a * 3.0)).toInt().coerceIn(0, 255)
            text.textSize = 13f * density
            text.color = rgb(Palette.INK.toLong(), alpha)
            text.textAlign = Paint.Align.CENTER
            c.drawText(banner, w / 2f, 44f * density, text)
            text.textAlign = Paint.Align.LEFT
        }

        if (toast.isNotEmpty() && nowMs < toastUntil) {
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
            SShape.CIRCLE -> {
                val rr = u(r)
                path.addOval(RectF(sx(x) - rr, sy(y) - rr, sx(x) + rr, sy(y) + rr), Path.Direction.CW)
            }
            SShape.SQUARE -> {
                val rr = u(r)
                val cx0 = sx(x); val cy0 = sy(y)
                path.moveTo(cx0 - rr, cy0 - rr)
                path.lineTo(cx0 + rr, cy0 - rr)
                path.lineTo(cx0 + rr, cy0 + rr)
                path.lineTo(cx0 - rr, cy0 + rr)
                path.close()
            }
            SShape.TRIANGLE -> {
                val rr = u(r)
                val cx0 = sx(x); val cy0 = sy(y)
                for (k in 0..2) {
                    val a = rot + k * 2.0 * PI / 3.0 - PI / 2
                    val px = (cx0 + cos(a) * rr * 1.15).toFloat()
                    val py = (cy0 + sin(a) * rr * 1.15).toFloat()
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
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val idx = e.actionIndex
                val id = e.getPointerId(idx)
                val x = e.getX(idx)
                val y = e.getY(idx)
                (context as? android.app.Activity)?.let { act ->
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                        act.window.insetsController?.hide(android.view.WindowInsets.Type.systemBars())
                    }
                }
                if (dashRect.contains(x, y)) {
                    field.dash()
                    sound.dash()
                    performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    return true
                }
                if (morphRect.contains(x, y)) {
                    morphPointer = id
                    morphStartY = y
                    morphSwiped = false
                    return true
                }
                if (x < width * 0.46f && joyPointer < 0) {
                    joyPointer = id
                    joyActive = true
                    joyX = x
                    joyY = y
                    updateStick(x, y)
                }
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (joyPointer >= 0) {
                    val i = e.findPointerIndex(joyPointer)
                    if (i >= 0) updateStick(e.getX(i), e.getY(i))
                }
                if (morphPointer >= 0) {
                    val i = e.findPointerIndex(morphPointer)
                    if (i >= 0) {
                        val dy = e.getY(i) - morphStartY
                        if (dy < -54f * density) {
                            // 上推：升维
                            morphSwiped = true
                            if (field.upgrade()) {
                                sound.pulse()
                                performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                                toast = "升维 · 立体形态"
                                toastUntil = System.currentTimeMillis() + 1400
                            } else {
                                toast = if (field.solid) "已经是立体形态" else "升维要 3 格能量"
                                toastUntil = System.currentTimeMillis() + 1400
                                sound.reject()
                            }
                            morphPointer = -1
                        } else if (dy > 54f * density) {
                            // 下推：降维
                            morphSwiped = true
                            if (field.downgrade()) {
                                sound.shapeSwitch(field.shape.ordinal)
                                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                toast = "降维 · 回到平面"
                                toastUntil = System.currentTimeMillis() + 1200
                            }
                            morphPointer = -1
                        }
                    }
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_UP -> {
                val idx = e.actionIndex
                val id = e.getPointerId(idx)
                if (id == joyPointer || e.actionMasked != MotionEvent.ACTION_POINTER_UP) {
                    joyPointer = -1
                    joyActive = false
                    inputX = 0.0
                    inputY = 0.0
                }
                if (id == morphPointer) {
                    if (!morphSwiped) {
                        // 点一下：换形
                        val next = SShape.entries[(field.shape.ordinal + 1) % SShape.entries.size]
                        field.setShape(next)
                        sound.shapeSwitch(next.ordinal)
                        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    }
                    morphPointer = -1
                    morphSwiped = false
                }
                return true
            }
        }
        return true
    }

    private fun updateStick(tx: Float, ty: Float) {
        val maxR = 40f * density
        val dx = tx - joyOx
        val dy = ty - joyOy
        val len = hypot(dx, dy)
        if (len < 1f) { inputX = 0.0; inputY = 0.0; return }
        val k = if (len > maxR) maxR / len else 1f
        joyX = joyOx + dx * k
        joyY = joyOy + dy * k
        val dead = 0.10 * maxR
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
            .putString("mutation", field.mutation.entries.joinToString(";") { "${it.key}:${it.value}" })
            .apply()
    }

    override fun onDetachedFromWindow() {
        sound.release()
        super.onDetachedFromWindow()
    }

    companion object {
        private const val VIEW_W = 265.0
        private const val ISO = 0.78
        private const val CELL = 44.0
        private const val LIFT = 13.0
    }
}
