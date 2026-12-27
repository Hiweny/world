package world.core.world

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * 一个没有尽头的平面世界。
 *
 * 它不给你关卡，也不给你终点：
 *  - 世界按区块无限生成，走多远都有新的构图；
 *  - 有些几何本来就是活的（每块约一半的 note 在跑），有些是死的；
 *  - 玩家能做三件事：移动、脉冲（叫醒）、改写规则核（决定这片怎么活）。
 *
 * 规则核是这片世界唯一的"按键"，它不是一个开关，而是一条律法。
 */
class World(val seed: Long = 20261227L) {

    val chunks = HashMap<Long, Chunk>()

    var playerX = 0.0
        private set
    var playerY = 0.0
        private set
    var playerVX = 0.0
        private set
    var playerVY = 0.0
        private set
    var playerAngle = 0.0
        private set

    val waves = ArrayList<Wave>()
    val drawn = ArrayList<DrawnLine>()
    var time = 0.0
        private set

    /** 叫醒过多少块几何。这是这个世界里唯一的"进度"。 */
    var awakened = 0
        private set

    /** 光种：叫醒活物时掉落，用来在世界里种下新的规则核。 */
    var seeds = 6
        private set

    var planted = 0
        private set

    /** 每帧被点亮的声音事件（位置 + 音高），由客户端负责发声。 */
    val chimes = ArrayList<Chime>()

    class Chime(val x: Double, val y: Double, val pitch: Int, val velocity: Double)

    private val overrides = HashMap<String, RuleKind>()

    // ---------------------------------------------------------------- 世界存取

    fun chunk(cx: Int, cy: Int): Chunk {
        val key = chunkKey(cx, cy)
        return chunks.getOrPut(key) { Gen.build(cx, cy, seed).also { applyOverrides(it) } }
    }

    private fun chunkKey(cx: Int, cy: Int): Long =
        (cx.toLong() shl 32) xor (cy.toLong() and 0xFFFFFFFFL)

    private fun applyOverrides(chunk: Chunk) {
        for (core in chunk.cores) {
            overrides["${chunk.cx}:${chunk.cy}:${core.id}"]?.let { core.rule = it }
        }
    }

    fun setCoreRule(chunk: Chunk, core: Core, rule: RuleKind) {
        core.rule = rule
        core.flash = 1.0
        overrides["${chunk.cx}:${chunk.cy}:${core.id}"] = rule
        // 改写律法会立刻把附近还在睡的东西叫醒
        for (note in chunk.notes) {
            if (note.anchor.distanceTo(core.at) <= core.radius) note.awake = true
        }
    }

    fun restorePlayer(x: Double, y: Double, angle: Double) {
        playerX = x; playerY = y; playerAngle = angle
    }

    fun restoreCounters(awakened: Int, seeds: Int) {
        this.awakened = awakened
        this.seeds = seeds
    }

    // ---------------------------------------------------------------- 每帧

    /**
     * @param inputX/-Y 归一化的移动意图
     * @param dt 秒
     */
    fun update(dt: Double, inputX: Double, inputY: Double) {
        val step = dt.coerceIn(0.0, 0.05)
        time += step
        chimes.clear()

        // 玩家：有惯性，但转向很快。像一根被推着走的针
        val accel = 78.0
        val drag = 4.2
        playerVX += inputX * accel * step
        playerVY += inputY * accel * step
        val damping = kotlin.math.exp(-drag * step)
        playerVX *= damping
        playerVY *= damping
        val speed = kotlin.math.hypot(playerVX, playerVY)
        val cap = 34.0
        if (speed > cap) {
            playerVX = playerVX / speed * cap
            playerVY = playerVY / speed * cap
        }
        playerX += playerVX * step
        playerY += playerVY * step
        if (speed > 0.6) {
            playerAngle = kotlin.math.atan2(playerVY, playerVX)
        }

        // 只跑玩家附近的区块：远处的世界不必逐帧计算
        val pcx = Math.floor(playerX / Chunk.SIZE).toInt()
        val pcy = Math.floor(playerY / Chunk.SIZE).toInt()
        val active = ArrayList<Chunk>(9)
        for (dy in -1..1) for (dx in -1..1) active.add(chunk(pcx + dx, pcy + dy))

        for (chunk in active) {
            for (note in chunk.notes) {
                val rule = effectiveRule(chunk, note)
                if (!note.awake) {
                    note.glow = max(0.0, note.glow - step * 1.6)
                    note.scale = 0.72
                    continue
                }
                note.glow = max(0.0, note.glow - step * 1.4)
                when (rule) {
                    RuleKind.STILL -> {
                        note.t = 0.5
                        note.scale = 0.92
                    }

                    RuleKind.BREATHE -> {
                        note.scale = 0.72 + 0.28 * (0.5 + 0.5 * sin(time * 1.35 + note.phase))
                    }

                    RuleKind.TRAVEL -> {
                        note.t += step * 0.11
                        if (note.t > 1.0) note.t -= 1.0
                        note.scale = 1.0
                    }

                    RuleKind.ORBIT -> {
                        note.spin += step * 0.42
                        note.scale = 0.95
                    }

                    RuleKind.RELAY -> {
                        note.scale = 0.85 + 0.15 * sin(time * 2.2 + note.phase)
                    }

                    RuleKind.GROW -> {
                        note.t = min(1.0, note.t + step * 0.055)
                        note.scale = 0.9
                    }
                }
            }
            for (core in chunk.cores) {
                core.flash = max(0.0, core.flash - step * 1.3)
            }
        }

        // 玩家画的线：随时间淡去
        val dit = drawn.iterator()
        while (dit.hasNext()) {
            val d = dit.next()
            d.life -= step
            if (d.life <= 0.0) dit.remove()
        }

        // 脉冲
        val spawned = ArrayList<Wave>(4)
        val it = waves.iterator()
        while (it.hasNext()) {
            val w = it.next()
            w.radius += step * 42.0
            w.energy -= step * 0.26
            if (w.energy <= 0.02 || w.radius > 92.0) {
                it.remove()
                continue
            }
            for (chunk in active) {
                for (note in chunk.notes) {
                    val d = note.position.distanceTo(Vec2(w.x, w.y))
                    if (abs(d - w.radius) < 3.0) {
                        val first = !note.awake
                        note.awake = true
                        note.glow = 1.0
                        if (first) {
                            awakened++
                            if (seeds < 30) seeds++
                            chimes.add(Chime(note.position.x, note.position.y, note.id % 5, w.energy))
                        }
                        if (effectiveRule(chunk, note) == RuleKind.RELAY && w.energy > 0.30 && waves.size + spawned.size < 16) {
                            spawned.add(Wave(note.position.x, note.position.y, w.energy * 0.62))
                        }
                        // 玩家画的线也会传导：这是玩家自己造的律法
                        if (w.energy > 0.35 && waves.size + spawned.size < 16 && w.radius > 4.0) {
                            var relayed = false
                            for (d in drawn) {
                                for (p in d.points) {
                                    if (abs(p.distanceTo(Vec2(w.x, w.y)) - w.radius) < 2.6) {
                                        spawned.add(Wave(p.x, p.y, w.energy * 0.55))
                                        relayed = true
                                        break
                                    }
                                }
                                if (relayed) break
                            }
                        }
                    }
                }
            }
        }
        if (spawned.isNotEmpty()) waves.addAll(spawned)
    }

    /** 空间律法：最近的规则核决定这片 note 怎么活。 */
    fun effectiveRule(chunk: Chunk, note: Note): RuleKind {
        var best: Core? = null
        var bestD = Double.MAX_VALUE
        for (dy in -1..1) for (dx in -1..1) {
            val ch = chunks[chunkKey(chunk.cx + dx, chunk.cy + dy)] ?: continue
            for (core in ch.cores) {
                val d = core.at.distanceTo(note.anchor)
                if (d <= core.radius && d < bestD) {
                    bestD = d
                    best = core
                }
            }
        }
        return best?.rule ?: note.rule
    }

    // ---------------------------------------------------------------- 玩家行为

    /** 冲刺：一口气推出去，冷却很短。 */
    fun dash() {
        val sp = kotlin.math.hypot(playerVX, playerVY)
        val dx: Double
        val dy: Double
        if (sp > 2.0) {
            dx = playerVX / sp
            dy = playerVY / sp
        } else {
            dx = kotlin.math.cos(playerAngle)
            dy = kotlin.math.sin(playerAngle)
        }
        playerVX += dx * 46.0
        playerVY += dy * 46.0
    }

    fun addDrawn(points: List<Vec2>) {
        if (points.size < 2) return
        drawn.add(DrawnLine(points))
        if (drawn.size > 6) drawn.removeAt(0)
    }

    fun pulse() {
        if (waves.size > 12) return
        waves.add(Wave(playerX, playerY, 1.0))
    }

    /** 种下一枚规则核：消耗一颗光种。返回是否成功。 */
    fun plant(rule: RuleKind): Core? {
        if (seeds <= 0) return null
        seeds--
        planted++
        val cx = Math.floor(playerX / Chunk.SIZE).toInt()
        val cy = Math.floor(playerY / Chunk.SIZE).toInt()
        val chunk = chunk(cx, cy)
        val core = Core(chunk.cores.size, Vec2(playerX, playerY), rule, radius = 24.0)
        core.flash = 1.0
        chunk.cores.add(core)
        overrides["${chunk.cx}:${chunk.cy}:${core.id}"] = rule
        for (note in chunk.notes) {
            if (note.anchor.distanceTo(core.at) <= core.radius) note.awake = true
        }
        return core
    }

    /** 玩家指向哪片律法，就改写哪片。找不到就返回 null。 */
    fun coreNear(x: Double, y: Double, radius: Double): Pair<Chunk, Core>? {
        val cx = Math.floor(x / Chunk.SIZE).toInt()
        val cy = Math.floor(y / Chunk.SIZE).toInt()
        var best: Pair<Chunk, Core>? = null
        var bestD = radius
        for (dy in -1..1) for (dx in -1..1) {
            val chunk = chunk(cx + dx, cy + dy)
            for (core in chunk.cores) {
                val d = core.at.distanceTo(Vec2(x, y))
                if (d < bestD) {
                    bestD = d
                    best = chunk to core
                }
            }
        }
        return best
    }

    fun nearbyNotes(x: Double, y: Double, radius: Double): List<Note> {
        val out = ArrayList<Note>()
        val cx = Math.floor(x / Chunk.SIZE).toInt()
        val cy = Math.floor(y / Chunk.SIZE).toInt()
        for (dy in -1..1) for (dx in -1..1) {
            val chunk = chunk(cx + dx, cy + dy)
            for (note in chunk.notes) {
                if (note.position.distanceTo(Vec2(x, y)) <= radius) out.add(note)
            }
        }
        return out
    }

    /** 保存/恢复：规则改写与计数。 */
    fun exportOverrides(): String =
        overrides.entries.joinToString(";") { "${it.key}=${it.value.name}" }

    fun importOverrides(text: String) {
        overrides.clear()
        if (text.isBlank()) return
        for (entry in text.split(";")) {
            val idx = entry.indexOf('=')
            if (idx <= 0) continue
            overrides[entry.substring(0, idx)] = RuleKind.fromName(entry.substring(idx + 1))
        }
        chunks.clear()
    }
}