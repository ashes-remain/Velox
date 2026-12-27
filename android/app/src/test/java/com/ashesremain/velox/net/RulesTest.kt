package com.ashesremain.velox.net

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.util.Date

/** The rules that need no phone: what Auto decides, what a file's speed was, what a log is called. */
class RulesTest {
    private fun mb(x: Double) = x * 8
    private val gb = 1L shl 30

    @Test fun costsNothingGoesByItself() = assertEquals("go", Auto.decide(mb(14.4), gb, mb(55.6), false, 8.0))
    @Test fun aQuestionNeedsThirtySeconds() {
        // The case of 27 Dec 03:29: 838 MB left, router 20.3, hotspot 69: 19 s aren't worth the internet.
        assertEquals("stay", Auto.decide(mb(20.3), 838_200_000, mb(69.0), true, 10.0))
        assertEquals("ask", Auto.decide(mb(14.4), 4 * gb, mb(69.0), true, 10.0))
    }
    @Test fun sameSpeedStays() = assertEquals("stay", Auto.decide(mb(60.0), 20 * gb, mb(66.0), false, 8.0))
    @Test fun directBeforeHotspot() {
        val d = Auto.Way("direct", mb(44.8), true, false, 8.0); val h = Auto.Way("hotspot", mb(69.0), true, true, 12.0)
        assertFalse(Auto.clearly(838_200_000, h, d)); assertFalse(Auto.clearly(2 * gb, h, d)); assertTrue(Auto.clearly(20 * gb, h, d))
    }

    private fun routes(vararg r: Pair<String, Double>) = org.json.JSONArray().also { a -> for ((n, v) in r) a.put(org.json.JSONObject().put("route", n).put("ok", true).put("out", mb(v)).put("in", mb(v))) }
    private fun with(plat: String) = Peer("id").also { it.name = "Dell AIO"; it.plat = plat }
    @Test fun aPcKeepsItsInternet() {
        val v = Auto.verdict(with("windows"), routes("router" to 14.0, "direct" to 80.0, "hotspot" to 50.0))
        assertEquals("hotspot", v.winner); assertEquals("direct", v.fastest); assertEquals("Fastest: Wi-Fi Direct, 80.0 MB/s to Dell AIO. Auto takes Hotspot: nobody is offline on it.", v.line)
    }
    @Test fun twoPhonesKeepTheirs() {
        val v = Auto.verdict(with("android"), routes("router" to 14.0, "direct" to 55.0, "hotspot" to 70.0))
        assertEquals("direct", v.winner); assertEquals("hotspot", v.fastest)
        assertEquals("router", Auto.verdict(with("android"), routes("router" to 104.0, "direct" to 92.0, "hotspot" to 78.0)).winner)
        assertEquals("direct", Auto.verdict(with("android"), routes("router" to 14.0, "direct" to 62.0, "hotspot" to 60.0)).winner)
    }

    /** One sample a second out of speeds in MB/s. */
    private fun file(vararg v: Double) = TransferEvent("x", true, "t", 1, 1).also { e -> var b = 0L; e.pace.addLast(longArrayOf(1000, 0, 0, 0)); v.forEachIndexed { i, s -> b += (s * 1e6).toLong(); e.pace.addLast(longArrayOf(2000L + i * 1000, b, 0, 0)) } }
    /** The same with the route of every second: 0 router, 1 Wi-Fi Direct; [odd]: that second says nothing. */
    private fun way(vararg v: Triple<Double, Int, Boolean>) = ArrayList<LongArray>().also { l -> var b = 0L; l.add(longArrayOf(1000, 0, v[0].second.toLong(), 0)); v.forEachIndexed { i, s -> b += (s.first * 1e6).toLong(); l.add(longArrayOf(2000L + i * 1000, b, s.second.toLong(), if (s.third) 1 else 0)) } }
    private fun secs(n: Int, v: Double, r: Int, odd: Boolean = false) = List(n) { Triple(v, r, odd) }
    /** 0.2.5.2 put 62 MB/s down for the router here. */
    @Test fun everySpeedGoesToItsOwnRoute() {
        val back = way(*(secs(20, 62.0, 1) + secs(40, 14.6, 0)).toTypedArray())
        assertEquals(14.6, Pace.steadyOf(back).mbps / 8, 0.2)
        assertEquals(62.0, Pace.steadyOf(back.filter { it[2] == 1L }).mbps / 8, 0.5)
    }
    @Test fun rightAfterAMoveSaysNothing() {
        val a = way(*(secs(6, 14.0, 0) + secs(5, 13.5, 1, true) + secs(15, 60.0, 1)).toTypedArray())
        assertEquals(60.0, Pace.steadyOf(a).mbps / 8, 0.5); assertTrue(Pace.steadyOf(a).secs in 13.0..16.0)
        assertEquals(0.0, Pace.steadyOf(way(*(secs(9, 14.0, 0) + secs(4, 60.0, 1)).toTypedArray())).mbps, 0.0)
    }
    /** 27 Dec 06:20: 63.9, then 18.2; the file did 44.7. And 07:36: 15.5, then 32.7 and rising. */
    @Test fun theTwoClosestRoundsCount() {
        assertEquals(60.0 to 63.9, Speed.closest(listOf(63.9 to 63.9, 18.2 to 18.2, 44.0 to 44.0, 60.0 to 60.0)).let { minOf(it.first.first, it.second.first) to maxOf(it.first.first, it.second.first) })
        assertEquals(41.0 to 42.0, Speed.closest(listOf(15.5 to 25.0, 32.7 to 30.0, 41.0 to 31.0, 42.0 to 31.0)).let { it.first.first to it.second.first })
        assertTrue(Speed.apart(20.0 to 20.0, 21.0 to 30.0) > 1.4); assertTrue(Speed.apart(10.0 to 0.0, 10.0 to 5.0) > 50)
    }
    /** The test of 27 Dec 10:04: the S9's group was measured once and stood under two routes, and nobody could see whose was fastest. */
    @Test fun everyLinkOnceWithItsHost() {
        val s9 = Peer("s9").also { it.name = "S9"; it.plat = "android" }; val me = Core.myName
        fun way(h: String, u: Double, d: Double, tap: Boolean = false) = JSONObject().put("host", h).put("ok", true).put("out", u * 8).put("in", d * 8).put("tap", tap)
        fun route(r: String, w: List<JSONObject>) = JSONObject(w[0].toString()).put("route", r).put("ways", JSONArray(w)).also { if (r == "router") { it.remove("ways"); it.remove("host") } }
        val a = JSONArray(listOf(route("router", listOf(way("", 79.5, 81.0))), route("direct", listOf(way(me, 66.3, 70.0), way("S9", 95.0, 90.0, true))), route("hotspot", listOf(way("S9", 95.0, 90.0), way(me, 60.0, 58.0)))))
        val rows = Rows.of(s9, a)
        assertEquals(listOf("router|", "direct|$me", "direct|S9", "hotspot|S9", "hotspot|$me"), rows.map { it.key })
        assertEquals(Rows.ONLY_TAP, rows[2].why); assertEquals("needs a tap · $me leaves the router", rows[3].cost); assertEquals(Rows.NO_TAP, rows[1].cost)
        val v = Auto.verdict(s9, a); assertEquals("router", v.winner); assertEquals("hotspot|S9", Rows.fastest(rows)!!.key)
        assertEquals("Fastest: Hotspot, S9 hosts, 95.0 MB/s to S9. Auto takes the router: nobody has to tap or leave it.", Rows.line(s9, rows, Rows.pick(rows, v.winner, "")))
    }
    @Test fun theWordsFitTheBar() {
        assertEquals("about 2 min left", SpeedState.leftWords(100, 0.2f, false)); assertEquals("less than a minute left", SpeedState.leftWords(30, 0.7f, false))
        assertEquals("nearly done", SpeedState.leftWords(5, 0.95f, false)); assertEquals("taking longer than usual", SpeedState.leftWords(-20, 0.97f, false)); assertEquals("waiting for a tap", SpeedState.leftWords(-20, 0.97f, true))
    }
    /** 27 Dec 03:29: 20.3 was read after 5 s, and the router did 14.6. */
    @Test fun oneBurstDoesNotDecide() {
        assertEquals(null, Auto.settled(listOf(20.3))); assertEquals(null, Auto.settled(listOf(20.3, 14.9)))
        assertEquals(14.6, Auto.settled(listOf(20.3, 14.9, 14.6))!!, 0.0)
        assertEquals(60.0, Auto.settled(listOf(60.0, 62.0))!!, 0.0)
    }
    @Test fun steadyLeavesTheStartOut() {
        val s = Pace.steady(file(7.0, 7.0, 7.0, 9.0, 9.0, 20.0, 35.0, 47.0, 50.0, 60.0, 62.0, 63.0, 62.0, 61.0, 62.0, 62.0)).mbps / 8
        assertTrue("$s", s in 57.0..63.0)
    }
    @Test fun steadyIgnoresABurstAndAPause() {
        val s = Pace.steady(file(20.0, 20.0, 20.0, 15.0, 14.0, 0.0, 0.0, 15.0, 14.0, 15.0, 14.0, 15.0, 14.0)).mbps / 8
        assertTrue("$s", s in 14.0..17.0)
    }
    @Test fun tooShortSaysNothing() = assertEquals(0.0, Pace.steady(file(60.0, 60.0)).mbps, 0.0)

    private val log = "===== Eyad RM11 =====\nVelox 0.2.5.1 · nubia\n\n00:29:01.000 [test] ━━━━━━ Test 11 · 00:29 · All routes ━━━━━━\n00:30:00.000 [Direct] [xfer] Received 1 file (1.72 GB) from Galaxy A15 in 40 s\n" +
        "00:44:00.000 [xfer] Sent 1 file (16.0 MB) to Galaxy A15 in 1 s · Velox-0.2.5.1-beta.apk\n\n===== Galaxy A15 =====\nVelox 0.2.5.1 · samsung\n\n00:30:00.000 [Direct] [xfer] Sent 1 file (1.72 GB) to Eyad RM11\n"
    private val at = Date(126, 11, 27, 0, 44)
    @Test fun logName() {
        val (n, h) = Logs.nameOf(log, "Eyad RM11", "Galaxy A15", 0, null, at)
        assertEquals("00.44.27.Dec-Eyad.RM11+Galaxy.A15-1.test+1.file-Velox.0.2.5.1", n)
        assertEquals("Velox log · taken 27 Dec 2026, 00:44 · Eyad RM11 and Galaxy A15 · 1 test, 1 file · from 00:29 to 00:44 · Velox 0.2.5.1", h)
        assertTrue(Logs.isLog("$n.txt")); assertTrue(Logs.isLog("velox-logs-20261227-004455.txt")); assertFalse(Logs.isLog("holiday.txt"))
    }
    @Test fun logNameOdd() {
        assertEquals("00.44.27.Dec-Dr.Eyad.s.Tab.S9.Ult+2.others-no.tests.or.files-Velox.${Proto.VERSION}", Logs.nameOf("===== x =====\n", "Dr. Eyad's Tab S9 Ultra", null, 2, null, at).first)
        assertEquals("00.44.27.Dec-A+B-Test.11.All.routes-Velox.0.2.5.1", Logs.nameOf(log, "A", "B", 0, "test", at).first)
        assertTrue(Logs.nameOf(log + "", "A", "B/C:D", 0, null, at).first.contains("A+B.C.D-"))
    }
    @Test fun whoseColour() {
        assertEquals("hotspot", LiveTest.routeOf("Opening a Wi-Fi Direct group as a hotspot on this phone…")); assertEquals("hotspot", LiveTest.routeOf("Route: Hotspot (chosen)"))
        assertEquals("direct", LiveTest.routeOf("Route: Wi-Fi Direct (chosen)")); assertEquals("router", LiveTest.routeOf("Route: Router (chosen)")); assertEquals("", LiveTest.routeOf("Route: Auto"))
    }
}
