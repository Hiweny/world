package world.core

/**
 * 几何显影。
 *
 * 世界本身只有格子，没有"形状"。形状是我们读出来的：
 *  - 刚被点燃的那一圈 → 波峰（点）
 *  - 波峰与外侧的接缝 → 线段（一段段拼起来就是一个多边形的弧）
 *  - 几颗心跳 → 圆
 *
 * 关键取舍：**只画波峰的最前沿**（state == 1），不画整条波带的两个边。
 * 否则一条波会变成两条锯齿线，画面立刻变吵。
 */
object Geometry {

    /**
     * 波峰线：把 state == 1 的格点彼此连起来。
     *
     * 一条波的最前沿在六角晶格上是一圈单格厚的环，把环上的点连起来
     * 就是一条干净的折线（视觉上是圆）。如果连到"非前沿"的邻居，
     * 会得到一排 X 形锯齿——那是纹理，不是形状。
     */
    fun leadingSegments(world: World): IntArray {
        val st = world.state
        val nb = world.lattice.neighbors
        val out = IntArray(st.size * 4)
        var n = 0
        for (i in st.indices) {
            if (st[i].toInt() != 1) continue
            val near = nb[i]
            var k = 0
            while (k < 6) {
                val j = near[k]
                if (j > i && st[j].toInt() == 1) {
                    out[n++] = i
                    out[n++] = j
                }
                k++
            }
        }
        return out.copyOf(n)
    }

    /** 前沿格点（state == 1）。 */
    fun leadingCells(world: World): IntArray {
        val st = world.state
        var count = 0
        for (s in st) if (s.toInt() == 1) count++
        val out = IntArray(count)
        var n = 0
        for (i in st.indices) if (st[i].toInt() == 1) out[n++] = i
        return out
    }

    /** 波带的尾巴（state 2..excite），用暖色画，让波有厚度。 */
    fun tailCells(world: World): IntArray {
        val st = world.state
        val ex = world.rules.excite
        if (ex < 2) return IntArray(0)
        var count = 0
        for (s in st) if (s.toInt() in 2..ex) count++
        val out = IntArray(count)
        var n = 0
        for (i in st.indices) if (st[i].toInt() in 2..ex) out[n++] = i
        return out
    }

    /** 余温格点（不应期的前几格），画得很淡。 */
    fun afterglowCells(world: World): IntArray {
        val st = world.state
        val ex = world.rules.excite
        val tail = ex + 4
        var count = 0
        for (s in st) if (s.toInt() in (ex + 1)..tail) count++
        val out = IntArray(count)
        var n = 0
        for (i in st.indices) if (st[i].toInt() in (ex + 1)..tail) out[n++] = i
        return out
    }
}