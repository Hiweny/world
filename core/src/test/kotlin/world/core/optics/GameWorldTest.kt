package world.core.optics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GameWorldTest {

    @Test
    fun `many seeds and domains are solvable by the actual ray tracer`() {
        var checked = 0
        for (domain in 1..6) {
            for (seed in 1L..12L) {
                val w = GameWorld.create(200.0, 90.0, baseSeed = seed * 97, domain = domain)
                w.solve()
                assertTrue(
                    "unsolved domain=$domain seed=$seed cores=${w.cores.size} hits=${w.trace().hits}",
                    w.isSolvedByLight()
                )
                checked++
            }
        }
        assertEquals(72, checked)
    }

    @Test
    fun `same seed and domain generate identical geometry`() {
        val a = GameWorld.create(190.0, 90.0, baseSeed = 1234L, domain = 4)
        val b = GameWorld.create(190.0, 90.0, baseSeed = 1234L, domain = 4)
        assertEquals(a.mirrors.map { it.center to it.solutionAngle }, b.mirrors.map { it.center to it.solutionAngle })
        assertEquals(a.cores.map { it.position to it.color }, b.cores.map { it.position to it.color })
        assertEquals(a.emitters.map { it.position to it.direction }, b.emitters.map { it.position to it.direction })
    }

    @Test
    fun `rotating a mirror invalidates and changes the light`() {
        val w = GameWorld.create(180.0, 90.0, baseSeed = 9L, domain = 1)
        val before = w.trace().beams.map { it.from to it.to }
        w.rotateMirror(0, 3)
        val after = w.trace().beams.map { it.from to it.to }
        assertFalse(before == after)
        assertEquals(1, w.moves)
    }

    @Test
    fun `calibration repairs one mirror and charges a penalty`() {
        val w = GameWorld.create(180.0, 90.0, baseSeed = 11L, domain = 2)
        assertTrue(w.mirrors.any { !it.isAligned() })
        val alignedBefore = w.alignedCount
        w.calibrateOne()
        assertEquals(alignedBefore + 1, w.alignedCount)
        assertEquals(1, w.hints)
    }

    @Test
    fun `continuous hits charge cores and complete the domain`() {
        val w = GameWorld.create(180.0, 90.0, baseSeed = 21L, domain = 1)
        w.solve()
        repeat(130) { w.update(0.01) }
        assertTrue("cores=${w.cores.map { it.charge }}", w.isComplete)
        assertTrue(w.score > 0)
        val next = w.nextDomain()
        assertEquals(2, next.domain)
        assertEquals(w.score, next.score)
    }

    @Test
    fun `uncharged cores slowly lose their light`() {
        val w = GameWorld.create(180.0, 90.0, baseSeed = 31L, domain = 1)
        w.cores[0].charge = 0.8
        repeat(10) { w.update(0.05) }
        assertTrue(w.cores[0].charge < 0.8)
    }
}