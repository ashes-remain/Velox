package com.ashesremain.velox.net

import org.junit.Assert.*
import org.junit.Test

/** docs/GOVERNOR.md on made-up speed curves. MB/s and MB in here, as people read them. */
class GovernorTest {
    private fun v(x: Number) = x.toDouble() * Gov.MB
    private val mb = 1_000_000L
    private fun ask(left: Long, r: Number, w: Number, known: Boolean = false, tap: Boolean = false, setup: Double = 8.0) = Gov.ask(left * mb, v(r), v(w), known, tap, setup)

    /** From which size it moves, as the page's table says; the 5 s of reading are part of it. */
    @Test fun theTable() {
        fun from(r: Int, h: Int): Long? = (10L..60_000L step 10).firstOrNull { ask(it - 5L * r, r, h).go }
        for ((r, h, want) in listOf(Triple(5, 35, 170L), Triple(5, 90, 170L), Triple(10, 35, 390L), Triple(10, 60, 350L), Triple(10, 90, 340L), Triple(20, 35, 1100L), Triple(20, 60, 800L), Triple(20, 90, 730L), Triple(50, 60, 6000L), Triple(50, 90, 2700L), Triple(80, 90, 14000L))) {
            val f = from(r, h); assertNotNull("$r/$h", f); assertEquals("$r/$h", want.toDouble(), f!!.toDouble(), want * 0.07 + 15)
        }
        for ((r, h) in listOf(50 to 35, 80 to 35, 80 to 60)) assertNull("$r/$h", from(r, h))
    }
    /** Eyad, 22:54: "what if it's 50 and the Wi-Fi Direct is 90?" */
    @Test fun fiftyAgainstNinety() { assertTrue(ask(5_000, 50, 90, known = true).go); assertFalse(ask(1_000, 50, 90, known = true).go) }
    /** 61 seconds left and a build of 10 to 20 s: nothing is built for the last seconds. */
    @Test fun theEnd() { assertFalse(ask(25 * 24, 24, 60).go && ask(25 * 24, 24, 60).sum!!.after < 20); assertFalse(ask(20 * 20, 20, 90).go); assertFalse(ask(0, 20, 90).go); assertFalse(ask(500, 0, 90).go) }
    /** A tap for a hope only when it's worth a minute; for a known speed 15 s are enough. */
    @Test fun taps() { assertFalse(ask(1_500, 20, 60, tap = true, setup = 25.0).go); assertTrue(ask(1_500, 20, 60, known = true, tap = true, setup = 25.0).go); assertTrue(ask(4_000, 20, 60, tap = true, setup = 25.0).go) }
    /** Not on the router's channel: half the hope. */
    @Test fun halfTheHope() { assertTrue(ask(2_000, 25, 60, setup = 0.0).go); assertFalse(ask(1_000, 25, 30, setup = 0.0).go) }
    @Test fun phones() {
        assertEquals(0, Gov.strength(433, false, false, false)); assertEquals(1, Gov.strength(866, false, false, false)); assertEquals(1, Gov.strength(1201, true, false, false))
        assertEquals(2, Gov.strength(2402, true, false, false)); assertEquals(2, Gov.strength(866, true, true, true)); assertEquals(1, Gov.strength(0, false, false, false))
        assertEquals(v(35), Gov.hope(0, 2), 0.01); assertEquals(v(60), Gov.hope(1, 2), 0.01); assertEquals(v(90), Gov.hope(2, 2), 0.01); assertEquals(v(50), Gov.tooSlow(2, 2), 0.01)
    }

    private fun trial(router: Number, left: Long = 5_000, at: (Int) -> Number): Pair<String?, Int> {
        val t = Gov.Trial(v(router)); for (s in 1..60) t.tick(v(at(s)), left * mb)?.let { return it to s }; return null to 60
    }
    @Test fun trials() {
        // Slow in its first 3 s, good after it.
        assertEquals("stay" to 13, trial(25) { if (it <= 3) 5 else 70 })
        // A hope that was wrong.
        trial(60) { 50 }.let { assertTrue(it.first!!.startsWith("back")); assertEquals(13, it.second) }
        // Sick: back after five seconds that count.
        trial(20) { 4 }.let { assertTrue(it.first!!.startsWith("back: under half")); assertEquals(8, it.second) }
        // Up to 10 % slower stays (it takes the load off the router); for a very big queue it doesn't.
        assertEquals("stay", trial(50, left = 5_000) { 46 }.first); assertEquals("stay", trial(50, left = 20_000) { 48 }.first)
        trial(50, left = 50_000) { 46 }.let { assertTrue(it.first!!.startsWith("back")); assertEquals(33, it.second) }
        // A dip of 2 s in the trial doesn't decide it.
        assertEquals("stay", trial(50) { if (it in 7..8) 20 else 60 }.first)
    }
    @Test fun tooShortATrial() { val t = Gov.Trial(v(50)); repeat(7) { assertNull(t.tick(v(10), 100 * mb)) }; assertFalse(t.enough) }

    /** The seconds at which the sum is asked for again. */
    private fun drops(secs: Int, busy: (Int) -> Boolean = { false }, at: (Int) -> Number): List<Int> { val d = Gov.Drop(); return (1..secs).filter { if (d.tick(v(at(it)), busy(it))) { d.decided(); true } else false } }
    @Test fun curves() {
        assertEquals(emptyList<Int>(), drops(300) { 25 }); assertEquals(emptyList<Int>(), drops(300) { 80 }); assertEquals(emptyList<Int>(), drops(300) { if (it < 60) 25 else 80 })
        drops(300) { if (it < 60) 80 else 20 }.let { assertEquals(1, it.size); assertTrue(it[0] in 74..78) }
        // Slowly down from 80 to 20 over two minutes: found on the way, and not every few seconds.
        drops(200) { (80 - it / 2.0).coerceAtLeast(20.0) }.let { assertTrue(it.size in 1..2); assertTrue(it.zipWithNext().all { (a, b) -> b - a >= 60 }) }
        // Around 80 % of the best: 82 never, 78 yes.
        assertEquals(emptyList<Int>(), drops(300) { if (it < 60) 80 else 66 }); assertEquals(1, drops(200) { if (it < 60) 80 else 62 }.size)
        assertEquals(emptyList<Int>(), drops(300) { if (it in 100..101) 5 else 80 })
        // Up and down around the line with a real recovery in between: starts anew each time.
        assertEquals(emptyList<Int>(), drops(300) { if (it < 30) 80 else if (it % 12 < 6) 50 else 80 })
        // While a link is built, or the storage is the slow part, nothing counts.
        assertEquals(emptyList<Int>(), drops(120, busy = { it >= 60 }) { if (it < 60) 80 else 20 })
    }
    @Test fun sickLink() {
        fun at(line: Number, r: Number, disk: Boolean = false, f: (Int) -> Number): Int? { val s = Gov.Sick(v(line)); return (1..100).firstOrNull { s.tick(v(f(it)), disk, v(r)) } }
        assertEquals(10, at(35, 30) { 5 }); assertNull(at(35, 30, disk = true) { 5 }); assertNull(at(35, 21) { 20 }); assertNull(at(35, 0) { 5 }); assertNull(at(35, 60) { 40 }); assertNull(at(35, 60) { if (it % 9 == 0) 50 else 5 })
    }

    @Test fun whoHosts() {
        fun h(id: String, five: Boolean = true, ch: Int = 1, way: Double = 0.0, all: Double = 0.0, tap: Boolean = false, bat: Int = 80, chg: Boolean = false, hs: Boolean = false, failed: Boolean = false) = Gov.Host(id, five, ch, v(way), v(all), tap, bat, chg, hs, failed)
        fun first(a: Gov.Host, b: Gov.Host): String { assertEquals(Gov.hosts(a, b).first.id, Gov.hosts(b, a).first.id); return Gov.hosts(a, b).first.id }
        assertEquals("a", first(h("a"), h("b", five = false, way = 90.0))); assertEquals("a", first(h("a"), h("b", ch = 0, way = 90.0)))
        assertEquals("b", first(h("a", way = 40.0), h("b", way = 90.0))); assertEquals("b", first(h("a", way = 80.0, all = 50.0), h("b", way = 85.0, all = 80.0)))
        assertEquals("a", first(h("a", way = 80.0, bat = 90), h("b", way = 85.0, bat = 40))); assertEquals("b", first(h("a", tap = true, way = 90.0), h("b", way = 40.0)))
        assertEquals("a", first(h("a", tap = true), h("b", ch = 0)))
        assertEquals("b", first(h("a", bat = 7, way = 90.0), h("b", way = 40.0))); assertEquals("a", first(h("a", bat = 7), h("b", five = false))); assertEquals("a", first(h("a", bat = 7, chg = true, way = 90.0), h("b", way = 40.0)))
        assertEquals("b", first(h("a", hs = true, way = 90.0), h("b"))); assertEquals("b", first(h("a", failed = true, way = 90.0), h("b", way = 40.0)))
    }
    @Test fun oldResults() {
        val day = 86_400_000L; val t = 20_000 * day + 1000
        fun r(m: Int, ago: Long, s: String = "x", hot: Boolean = false) = Gov.Result(m.toDouble(), t - ago, s, hot)
        assertEquals(60.0, Gov.known(listOf(r(20, 3 * day), r(60, 100, "now"), r(90, 50, "now"), r(30, 20, "now")), "now", t), 0.01)
        assertEquals(50.0, Gov.known(listOf(r(90, 3 * day), r(90, 3 * day), r(50, day)), "now", t), 0.01); assertEquals(0.0, Gov.known(listOf(r(90, 8 * day)), "now", t), 0.01)
        assertEquals(70.0, Gov.known(listOf(r(70, 100, "now"), r(20, 50, "now", hot = true)), "now", t), 0.01); assertEquals(20.0, Gov.known(listOf(r(20, 50, "now", hot = true)), "now", t), 0.01)
    }
    @Test fun fiveMinutes() { assertEquals("", Gov.idle(0, 239_000)); assertEquals("say", Gov.idle(0, 240_000)); assertEquals("end", Gov.idle(0, 300_000)) }
    @Test fun setupTime() { assertEquals(6.0, Gov.middle(listOf(5.0, 6.0, 25.0)), 0.01); assertEquals(5.5, Gov.middle(listOf(5.0, 6.0)), 0.01) }
}
