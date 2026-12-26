package world.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GeometryTest {

    private fun world(seed: Long = 9L) = World(cols = 48, rows = 27, seed = seed)

    @Test
    fun `segments only connect two leading cells, once each`() {
        val w = world()
        repeat(300) { w.step() }
        val seg = Geometry.leadingSegments(w)
        assertEquals(0, seg.size % 2)
        val seen = HashSet<Long>()
        var i = 0
        while (i < seg.size) {
            val a = seg[i]
            val b = seg[i + 1]
            assertEquals(1, w.state[a].toInt())
            assertEquals(1, w.state[b].toInt())
            assertTrue("$a-$b not neighbours", w.lattice.neighbors[a].contains(b))
            val key = if (a < b) a.toLong() * 100000 + b else b.toLong() * 100000 + a
            assertTrue("duplicate segment $a-$b", seen.add(key))
            i += 2
        }
    }

    @Test
    fun `leading cells match the world state`() {
        val w = world(4L)
        repeat(200) { w.step() }
        var expected = 0
        for (s in w.state) if (s.toInt() == 1) expected++
        val cells = Geometry.leadingCells(w)
        assertEquals(expected, cells.size)
        for (c in cells) assertEquals(1, w.state[c].toInt())
    }

    @Test
    fun `an empty world has no geometry`() {
        val w = world()
        w.state.fill(0)
        assertEquals(0, Geometry.leadingCells(w).size)
        assertEquals(0, Geometry.leadingSegments(w).size)
        assertEquals(0, Geometry.afterglowCells(w).size)
    }

    @Test
    fun `a straight line of leading cells links itself once`() {
        val w = World(cols = 48, rows = 27, seed = 1L)
        w.state.fill(0)
        // 点亮一条横贯的波峰带
        for (c in 0 until 48) {
            w.state[w.lattice.index(c, 13)] = 1
        }
        val seg = Geometry.leadingSegments(w)
        // 每个前沿格点在带内有两个邻居（左右），每条边去重后只算一次
        assertEquals(48, seg.size / 2)
    }
}