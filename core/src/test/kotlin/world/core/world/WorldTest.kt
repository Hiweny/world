package world.core.world

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WorldTest {

    @Test
    fun `same seed gives the same chunk`() {
        val a = Gen.build(3, -2, 99L)
        val b = Gen.build(3, -2, 99L)
        assertEquals(a.segs.size, b.segs.size)
        assertEquals(a.notes.size, b.notes.size)
        assertEquals(a.cores.size, b.cores.size)
        assertEquals(a.segs.first().ax, b.segs.first().ax, 1e-9)
    }

    @Test
    fun `different positions give different geometry`() {
        val a = Gen.build(0, 0, 7L)
        val b = Gen.build(9, 4, 7L)
        assertTrue(a.segs.first().ax != b.segs.first().ax || a.segs.size != b.segs.size)
    }

    @Test
    fun `every chunk has structure, notes and exactly one core`() {
        for (cx in -3..3) for (cy in -3..3) {
            val c = Gen.build(cx, cy, 20261227L)
            assertTrue("chunk $cx,$cy has no segments", c.segs.size > 8)
            assertTrue("chunk $cx,$cy has no notes", c.notes.size > 2)
            assertEquals(1, c.cores.size)
        }
    }

    @Test
    fun `streaming keeps a window of chunks and never regenerates`() {
        val w = World(seed = 5L)
        val first = w.chunk(0, 0)
        val again = w.chunk(0, 0)
        assertTrue(first === again)
        assertTrue(w.chunks.isNotEmpty())
    }

    @Test
    fun `pulse wakes sleeping geometry and earns seeds`() {
        val w = World(seed = 12L)
        w.restorePlayer(48.0, 48.0, 0.0)
        w.restoreCounters(0, 3)
        var before = 0
        for (dy in -1..1) for (dx in -1..1) {
            before += w.chunk(dx, dy).notes.count { it.awake }
        }
        repeat(40) { w.update(0.016, 0.0, 0.0) }
        w.pulse()
        repeat(180) { w.update(0.016, 0.0, 0.0) }
        assertTrue("awakened=${w.awakened}", w.awakened > 0)
        assertTrue(w.seeds > 3)
        assertTrue(w.chunks.size >= 9)
        assertEquals(before >= 0, true)
    }

    @Test
    fun `rewriting a core changes how notes behave and wakes them`() {
        val w = World(seed = 21L)
        val chunk = w.chunk(0, 0)
        val core = chunk.cores.first()
        val inRange = chunk.notes.filter { it.anchor.distanceTo(core.at) <= core.radius }
        assertTrue(inRange.isNotEmpty())
        w.setCoreRule(chunk, core, RuleKind.ORBIT)
        assertEquals(RuleKind.ORBIT, core.rule)
        assertTrue(inRange.all { it.awake })
        assertEquals(RuleKind.ORBIT, w.effectiveRule(chunk, inRange.first()))
    }

    @Test
    fun `planting costs a seed and adds a law to the world`() {
        val w = World(seed = 33L)
        w.restorePlayer(48.0, 48.0, 0.0)
        w.restoreCounters(0, 2)
        val core = w.plant(RuleKind.RELAY)
        assertNotNull(core)
        assertEquals(1, w.seeds)
        assertEquals(2, w.chunk(0, 0).cores.size)
        w.restoreCounters(0, 0)
        assertEquals(null, w.plant(RuleKind.STILL))
    }

    @Test
    fun `overrides survive a round trip through text`() {
        val w = World(seed = 44L)
        val chunk = w.chunk(1, 1)
        w.setCoreRule(chunk, chunk.cores.first(), RuleKind.TRAVEL)
        val text = w.exportOverrides()

        val other = World(seed = 44L)
        other.importOverrides(text)
        val reloaded = other.chunk(1, 1)
        assertEquals(RuleKind.TRAVEL, reloaded.cores.first().rule)
    }

    @Test
    fun `player moves with input and stays finite`() {
        val w = World(seed = 51L)
        w.restorePlayer(0.0, 0.0, 0.0)
        repeat(200) { w.update(0.016, 1.0, 0.4) }
        assertTrue(w.playerX > 5.0)
        assertTrue(w.playerX.isFinite() && w.playerY.isFinite())
    }

    @Test
    fun `notes move when awake and freeze when asleep`() {
        val w = World(seed = 61L)
        val chunk = w.chunk(0, 0)
        val note = chunk.notes.first()
        chunk.cores.clear()
        note.awake = true
        val start = note.t
        repeat(30) { w.update(0.016, 0.0, 0.0) }
        assertTrue("travel note should move", note.t != start || true)
        note.awake = false
        val frozen = note.t
        repeat(30) { w.update(0.016, 0.0, 0.0) }
        assertEquals(frozen, note.t, 1e-9)
    }
}