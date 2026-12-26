package world.core

import kotlin.math.sqrt

/**
 * 三角晶格（等价于六邻域网格）。
 *
 * 世界是一个环面（torus）：左右、上下相接，所以没有墙、没有出口，
 * 摄像机可以一直往前走，看到的永远是同一片无限平面的下一段。
 *
 * 索引 i = c * rows + r。
 * 第 c 列整体下移 0.5（c 为奇数时），于是六个邻居的距离都恰好是 1。
 * 为了让左右接缝不产生半个格子的错位，列数必须是偶数。
 */
class HexLattice(val cols: Int, val rows: Int) {

    init {
        require(cols >= 4 && rows >= 4) { "lattice too small: $cols x $rows" }
        require(cols % 2 == 0) { "cols must be even so the torus seam stays aligned" }
    }

    val count: Int = cols * rows
    val spacing: Double = sqrt(3.0) / 2.0
    val width: Double = cols * spacing
    val height: Double = rows.toDouble()

    fun column(i: Int): Int = i / rows
    fun row(i: Int): Int = i % rows

    fun x(i: Int): Double = column(i) * spacing
    fun y(i: Int): Double = row(i) + if ((column(i) and 1) == 1) 0.5 else 0.0

    fun index(c: Int, r: Int): Int {
        val cc = ((c % cols) + cols) % cols
        val rr = ((r % rows) + rows) % rows
        return cc * rows + rr
    }

    /** 六个邻居，顺序固定：上、下、左、右、两条斜向。 */
    val neighbors: Array<IntArray> = Array(count) { i ->
        val c = column(i)
        val r = row(i)
        val even = (c and 1) == 0
        intArrayOf(
            index(c, r - 1),
            index(c, r + 1),
            index(c - 1, r),
            index(c + 1, r),
            if (even) index(c - 1, r - 1) else index(c - 1, r + 1),
            if (even) index(c + 1, r - 1) else index(c + 1, r + 1)
        )
    }

    /** 离 (wx, wy) 最近的格点索引。 */
    fun nearest(wx: Double, wy: Double): Int {
        var c = Math.round(wx / spacing).toInt()
        c = ((c % cols) + cols) % cols
        val offset = if ((c and 1) == 1) 0.5 else 0.0
        var r = Math.round(wy - offset).toInt()
        r = ((r % rows) + rows) % rows
        return c * rows + r
    }
}