package world.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class HexLatticeTest {

    private val lattice = HexLattice(cols = 24, rows = 14)

    @Test
    fun `every cell has six neighbours`() {
        for (i in 0 until lattice.count) {
            assertEquals(6, lattice.neighbors[i].size)
        }
    }

    @Test
    fun `neighbour relation is symmetric`() {
        for (i in 0 until lattice.count) {
            for (j in lattice.neighbors[i]) {
                assertTrue(
                    "cell $i 认为 $j 是邻居，但反过来不成立",
                    lattice.neighbors[j].contains(i)
                )
            }
        }
    }

    @Test
    fun `neighbours sit exactly one spacing away, also across the seam`() {
        for (i in 0 until lattice.count) {
            for (j in lattice.neighbors[i]) {
                var dx = lattice.x(i) - lattice.x(j)
                var dy = lattice.y(i) - lattice.y(j)
                dx -= lattice.width * Math.round(dx / lattice.width)
                dy -= lattice.height * Math.round(dy / lattice.height)
                val d = Math.sqrt(dx * dx + dy * dy)
                assertTrue("distance was $d between $i and $j", abs(d - 1.0) < 1e-6)
            }
        }
    }

    @Test
    fun `nearest returns a valid cell`() {
        for (k in 0 until 200) {
            val i = lattice.nearest(k * 0.37, k * 0.11)
            assertTrue(i in 0 until lattice.count)
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun `odd column count is rejected`() {
        HexLattice(cols = 23, rows = 14)
    }
}