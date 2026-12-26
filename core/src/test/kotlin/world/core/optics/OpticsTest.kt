package world.core.optics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI

class OpticsTest {

    @Test
    fun `horizontal mirror turns a vertical ray around`() {
        val out = reflect(Vec2(0.0, 1.0), 0.0)
        assertEquals(0.0, out.x, 1e-8)
        assertEquals(-1.0, out.y, 1e-8)
    }

    @Test
    fun `forty five degree mirror turns a horizontal ray down`() {
        val out = reflect(Vec2(1.0, 0.0), PI / 4)
        assertEquals(0.0, out.x, 1e-8)
        assertEquals(1.0, out.y, 1e-8)
    }

    @Test
    fun `mirror angles wrap because a mirror has no front or back`() {
        assertEquals(0.0, angleDistance(0.0, PI), 1e-8)
        assertEquals(0.0, angleDistance(-PI / 2, PI / 2), 1e-8)
    }

    @Test
    fun `a solved generated world really lights every core`() {
        val w = GameWorld.create(180.0, 90.0, baseSeed = 42L, domain = 3)
        w.solve()
        assertTrue("generator must produce at least one prism in domain 3", w.mirrors.any { it.kind == NodeKind.PRISM })
        assertTrue(w.cores.size >= 2)
        assertTrue(w.isSolvedByLight())
    }

    @Test
    fun `a prism produces two differently colored branches`() {
        val w = GameWorld.create(180.0, 90.0, baseSeed = 7L, domain = 3)
        w.solve()
        val trace = w.trace()
        assertTrue(trace.beams.size >= 3)
        assertTrue(trace.beams.map { it.color }.toSet().size >= 2)
    }
}