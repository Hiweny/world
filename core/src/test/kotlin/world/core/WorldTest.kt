package world.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WorldTest {

    private fun world(seed: Long = 7L) = World(cols = 24, rows = 14, seed = seed)

    @Test
    fun `same seed and same ticks give the same world`() {
        val a = world()
        val b = world()
        repeat(300) {
            a.step()
            b.step()
        }
        assertEquals(a.stateHash(), b.stateHash())
        assertEquals(a.tick, b.tick)
        assertEquals(a.generation, b.generation)
    }

    @Test
    fun `different seeds diverge`() {
        val a = world(1L)
        val b = world(2L)
        repeat(120) {
            a.step()
            b.step()
        }
        assertNotEquals(a.stateHash(), b.stateHash())
    }

    @Test
    fun `state never overflows its cycle`() {
        val w = world()
        repeat(400) {
            w.step()
            for (s in w.state) {
                val v = s.toInt()
                assertTrue("state $v out of range", v in 0..w.rules.cycle)
            }
        }
    }

    @Test
    fun `an excitation lights its six neighbours on the next tick`() {
        val w = World(cols = 48, rows = 27, seed = 3L)
        w.state.fill(0)
        w.sources.clear()
        val origin = w.lattice.index(24, 13)
        w.excite(origin)
        w.step()
        for (j in w.lattice.neighbors[origin]) {
            assertTrue("neighbour $j should have been lit", w.state[j].toInt() >= 1)
        }
        assertTrue("the source cell should have aged", w.state[origin].toInt() >= 2)
    }

    @Test
    fun `waves stay thin instead of flooding the world`() {
        val w = World(cols = 48, rows = 27, seed = 5L)
        repeat(600) { w.step() }
        val m = w.metrics()
        assertTrue("crest should be a thin front, was ${m.crest}", m.crest < 0.35)
        assertTrue("crest/active should stay low, was ${m.crestOverActive}", m.crestOverActive < 0.6)
    }

    @Test
    fun `evolving keeps the law inside its bounds and bumps the generation`() {
        val w = world()
        val start = w.generation
        repeat(40) { w.evolve() }
        assertTrue(w.generation > start)
        assertTrue(w.rules.threshold in Rules.MIN_THRESHOLD..Rules.MAX_THRESHOLD)
        assertTrue(w.rules.excite in Rules.MIN_EXCITE..Rules.MAX_EXCITE)
        assertTrue(w.rules.refractory in Rules.MIN_REFRACTORY..Rules.MAX_REFRACTORY)
    }

    @Test
    fun `the world keeps breathing over a long run`() {
        val w = World(cols = 48, rows = 27, seed = 11L)
        var seen = 0
        repeat(3000) {
            w.step()
            if (w.metrics().active > 0.005) seen++
        }
        assertTrue("world died for too long: $seen/3000 ticks alive", seen > 1800)
        assertTrue("generation should advance over 3000 ticks", w.generation >= 3)
    }

    @Test
    fun `sources fire on their own period`() {
        val w = world()
        w.state.fill(0)
        w.sources.clear()
        val cell = w.lattice.index(4, 4)
        w.sources.add(Source(cell, period = 10, phase = 0))
        repeat(30) {
            w.state.fill(0)
            val now = w.tick
            w.step()
            val expected = now % 10L == 0L
            assertEquals("tick $now", expected, w.state[cell].toInt() == 1)
        }
    }

    @Test
    fun `toggle adds then removes a heartbeat`() {
        val w = world()
        val cell = w.lattice.index(8, 8)
        assertTrue(w.toggleSource(cell))
        assertTrue(w.hasSourceAt(cell))
        assertTrue(!w.toggleSource(cell))
        assertTrue(!w.hasSourceAt(cell))
    }
}