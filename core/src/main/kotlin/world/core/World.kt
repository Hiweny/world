package world.core

import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random

/**
 * 一个世界。
 *
 * 它不需要关卡、不需要剧情、不需要作者继续写内容。
 * 它只需要三件事：
 *   1. 一片格点（[HexLattice]，环面，没有边界）
 *   2. 一条局部规则（[Rules]：邻居够多就点燃，然后自己熄灭、自己冷却）
 *   3. 几颗心跳（[Source]：按时自己点一下，于是世界永远有波在跑）
 *
 * 波与波相撞会互相湮灭，也会绕开彼此的余温拐弯，
 * 于是同心圆会碎成弧、弧会卷成螺旋、螺旋会互相切割成多边形。
 * 这些形状没有一个是画出来的，全都是算出来的。
 */
class World(
    val cols: Int = DEFAULT_COLS,
    val rows: Int = DEFAULT_ROWS,
    val seed: Long = 1L
) {
    val lattice = HexLattice(cols, rows)

    var rules: Rules = Rules()
        private set

    /** 0 = 静息；1..excite = 兴奋（波）；excite+1..excite+refractory = 不应期。 */
    var state: ShortArray = ShortArray(lattice.count)
        private set

    private var scratch: ShortArray = ShortArray(lattice.count)

    val sources: MutableList<Source> = ArrayList()

    var tick: Long = 0L
        private set

    /** 世界改写自己规则的次数。 */
    var generation: Int = 1
        private set

    private var rng: Random = Random(seed * 0x5DEECE66DL + 11)

    /** 连续多少个 tick 一个亮点都没有。 */
    private var quietTicks = 0

    /** 规则被改写时回调（UI 可以据此闪一下）。 */
    var onEra: ((Int, Rules) -> Unit)? = null

    init {
        respawn()
    }

    // ------------------------------------------------------------------ 生

    /** 用当前种子重新开天辟地。 */
    fun respawn() {
        rng = Random(seed * 0x5DEECE66DL + 11)
        tick = 0
        generation = 1
        rules = Rules()
        state.fill(0)
        sources.clear()
        repeat(INITIAL_SOURCES) { addSource() }
        repeat(10) { state[rng.nextInt(state.size)] = 1 }
    }

    private fun addSource() {
        if (sources.size >= MAX_SOURCES) return
        val cell = rng.nextInt(state.size)
        if (sources.any { it.cell == cell }) return
        val period = MIN_PERIOD + rng.nextInt(MAX_PERIOD - MIN_PERIOD + 1)
        sources.add(Source(cell, period, rng.nextInt(period)))
    }

    // ------------------------------------------------------------------ 步

    fun step() {
        val st = state
        val nx = scratch
        val nb = lattice.neighbors
        val threshold = rules.threshold
        val cycle = rules.cycle

        var i = 0
        var lit = 0
        val n = st.size
        while (i < n) {
            val s = st[i].toInt()
            if (s == 0) {
                val near = nb[i]
                var neighbours = 0
                var k = 0
                while (k < 6) {
                    if (st[near[k]].toInt() == 1) neighbours++
                    k++
                }
                nx[i] = if (neighbours >= threshold) 1 else 0
            } else {
                val age = s + 1
                nx[i] = if (age > cycle) 0 else age.toShort()
            }
            if (nx[i].toInt() == 1) lit++
            i++
        }

        for (src in sources) {
            if (src.firesAt(tick)) nx[src.cell] = 1
        }

        // 自发成核：世界不该因为没人看就彻底睡死
        if (rng.nextDouble() < NUCLEATION) {
            nx[rng.nextInt(n)] = 1
        }

        // 自愈：世界不该因为一次规则收紧就彻底睡死
        if (lit == 0) {
            quietTicks++
            if (quietTicks > QUIET_LIMIT) {
                repeat(6) { nx[rng.nextInt(n)] = 1 }
                rules = rules.copy(threshold = Rules.MIN_THRESHOLD)
                quietTicks = 0
            }
        } else {
            quietTicks = 0
        }

        val tmp = state
        state = nx
        scratch = tmp
        tick++
        if (tick % EVOLVE_EVERY == 0L) evolve()
    }

    // ------------------------------------------------------------------ 干预

    fun excite(cell: Int) {
        if (cell in state.indices) state[cell] = 1
    }

    fun exciteAt(wx: Double, wy: Double) = excite(lattice.nearest(wx, wy))

    fun clear(cell: Int) {
        if (cell in state.indices) state[cell] = 0
    }

    /** 在格点上放/收一颗心跳，返回现在是否有一颗心。 */
    fun toggleSource(cell: Int): Boolean {
        val existing = sources.indexOfFirst { it.cell == cell }
        if (existing >= 0) {
            sources.removeAt(existing)
            return false
        }
        if (sources.size >= MAX_SOURCES) sources.removeAt(0)
        val period = MIN_PERIOD + rng.nextInt(MAX_PERIOD - MIN_PERIOD + 1)
        sources.add(Source(cell, period, rng.nextInt(period)))
        state[cell] = 1
        return true
    }

    fun hasSourceAt(cell: Int): Boolean = sources.any { it.cell == cell }

    // ------------------------------------------------------------------ 度量

    fun metrics(): Metrics {
        val ex = rules.excite
        var active = 0
        var crest = 0
        for (s in state) {
            val v = s.toInt()
            if (v > 0) {
                active++
                if (v <= ex) crest++
            }
        }
        val total = state.size.toDouble()
        return Metrics(
            active = active / total,
            crest = crest / total,
            crestOverActive = if (active == 0) 0.0 else crest.toDouble() / active
        )
    }

    // ------------------------------------------------------------------ 元演化

    /**
     * 世界改写自己的规则。
     *
     * 判据不是"好不好玩"，而是世界的状态：
     * 太空 → 放宽（多给几颗心、更容易点燃）；
     * 太满 → 收紧（更难点燃、冷却更久）；
     * 中间 → 微调某颗心的节拍，让波的相位慢慢错开。
     *
     * 于是世界不会停在任何一个稳定的图案上。
     */
    fun evolve() {
        val m = metrics()
        val r = rng
        when {
            m.active < QUIET -> {
                when {
                    rules.threshold > Rules.MIN_THRESHOLD ->
                        rules = rules.copy(threshold = rules.threshold - 1)

                    rules.refractory > Rules.MIN_REFRACTORY ->
                        rules = rules.copy(
                            refractory = max(Rules.MIN_REFRACTORY, rules.refractory - 3)
                        )

                    else -> addSource()
                }
            }

            m.active > CROWDED -> {
                rules = if (rules.threshold < Rules.MAX_THRESHOLD) {
                    rules.copy(threshold = rules.threshold + 1)
                } else {
                    rules.copy(refractory = min(Rules.MAX_REFRACTORY, rules.refractory + 2))
                }
            }

            else -> {
                if (sources.isNotEmpty()) {
                    val s = sources[r.nextInt(sources.size)]
                    s.period = (s.period + r.nextInt(-4, 5)).coerceIn(MIN_PERIOD, MAX_PERIOD)
                    s.phase = r.nextInt(s.period)
                }
                if (r.nextInt(5) == 0) addSource()
                if (r.nextInt(9) == 0 && sources.size > MIN_SOURCES) {
                    sources.removeAt(r.nextInt(sources.size))
                }
            }
        }
        rules = rules.clamped()
        generation++
        onEra?.invoke(generation, rules)
    }

    /** 校验/调试用：把状态折成一个数，便于测试确定性。 */
    fun stateHash(): Long {
        var h = 1125899906842597L
        for (s in state) {
            h = 31 * h + s
        }
        return h
    }

    companion object {
        const val DEFAULT_COLS = 96
        const val DEFAULT_ROWS = 54

        const val MIN_SOURCES = 2
        const val MAX_SOURCES = 12
        const val INITIAL_SOURCES = 12
        const val MIN_PERIOD = 26
        const val MAX_PERIOD = 56

        /** 每 tick 自发成核的概率。 */
        const val NUCLEATION = 0.0015

        /** 连续这么多 tick 全黑，就强行点几把火。 */
        const val QUIET_LIMIT = 45

        /** 活跃格点占比低于此值，世界算"太静"。 */
        const val QUIET = 0.03

        /** 高于此值，世界算"太挤"。 */
        const val CROWDED = 0.55

        /** 每多少 tick 改写一次规则。 */
        const val EVOLVE_EVERY = 900L

        /**
         * 按窗口比例造一个正好铺满屏幕的世界。
         *
         * 格点近似正方形，所以列数由宽高比决定。世界因此"适配"任何屏幕：
         * 手机上看到的是同一套规则下更大的一片，而不是两边留黑。
         */
        fun fittedTo(
            viewWidth: Float,
            viewHeight: Float,
            rows: Int = DEFAULT_ROWS,
            seed: Long = 1L
        ): World {
            val aspect = if (viewHeight <= 0f) 16.0 / 9.0 else viewWidth.toDouble() / viewHeight
            var cols = Math.round(rows * aspect / (Math.sqrt(3.0) / 2.0)).toInt()
            if (cols % 2 != 0) cols++
            return World(cols.coerceIn(48, 176), rows, seed)
        }
    }
}