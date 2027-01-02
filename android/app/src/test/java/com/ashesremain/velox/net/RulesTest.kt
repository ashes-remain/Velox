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
        assertEquals("hotspot", v.winner); assertEquals("direct", v.fastest); assertEquals("Fastest: Hotspot, this phone hosts, 80 MB/s to Dell AIO. Auto takes Hotspot, Dell AIO hosts: nobody is offline on it.".replace("this phone", Core.myName), v.line)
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
    /** The test of 27 Dec 10:04: the S9's group was measured once and stood under two routes, and nobody could see whose was fastest. */
    @Test fun everyLinkOnceWithItsHost() {
        val s9 = Peer("s9").also { it.name = "S9"; it.plat = "android" }; val me = Core.myName
        fun way(h: String, u: Double, d: Double, tap: Boolean = false) = JSONObject().put("host", h).put("ok", true).put("out", u * 8).put("in", d * 8).put("tap", tap)
        fun route(r: String, w: List<JSONObject>) = JSONObject(w[0].toString()).put("route", r).put("ways", JSONArray(w)).also { if (r == "router") { it.remove("ways"); it.remove("host") } }
        fun no(h: String) = JSONObject().put("host", h).put("ok", false).put("why", "couldn't join").put("state", "not_set_up")
        // Wi-Fi Direct couldn't join the S9's group, ordinary Wi-Fi did: no speed there, and the number stands once, as the S9's hotspot (v0.2.5.5).
        val a = JSONArray(listOf(route("router", listOf(way("", 79.5, 81.0))), route("direct", listOf(way(me, 66.3, 70.0), no("S9"))), route("hotspot", listOf(way("S9", 95.0, 90.0), way(me, 60.0, 58.0)))))
        val rows = Rows.of(s9, a)
        assertEquals(listOf("router|", "direct|$me", "direct|S9", "hotspot|S9", "hotspot|$me"), rows.map { it.key })
        assertEquals("couldn't join", rows[2].why); assertEquals("needs a tap · $me leaves the router", rows[3].cost); assertEquals("", rows[1].cost)
        // 90 against 79.5 is less than 15 %: nobody is called the fastest.
        val v = Auto.verdict(s9, a); assertEquals("router", v.winner); assertNull(Rows.fastest(rows))
        // (v0.2.5.6: "about the same" only when both ways are; 95 against 79.5 one way isn't.)
        assertEquals("Router and Hotspot, S9 hosts are close. Auto takes the router: nothing has to be set up.", v.line)
        // One way that wasn't measured isn't 0.0, and is compared with nothing.
        val h = Rows.of(s9, JSONArray(listOf(route("router", listOf(way("", 79.5, 81.0))), route("hotspot", listOf(way("S9", 95.0, 0.0))))))
        assertEquals(true, h[1].half); assertEquals(0.0, h[1].score, 0.0); assertNull(Rows.fastest(h))
        val b = JSONArray(listOf(route("router", listOf(way("", 40.0, 41.0))), route("direct", listOf(way(me, 38.0, 39.0))), route("hotspot", listOf(way("S9", 95.0, 90.0)))))
        val w = Auto.verdict(s9, b); assertEquals("router", w.winner); assertEquals("Fastest: Hotspot, S9 hosts, 95 MB/s to S9. Auto takes the router: nobody has to tap or leave it.", w.line)
    }
    /** Test 5 of 0.2.5.4: the sentence said Wi-Fi Direct, the next file stayed on the router. The hotspot must not push a route out of the 15 %. */
    @Test fun theSentenceSaysWhatTheFileDoes() {
        val o = listOf("router", "direct", "hotspot")
        assertEquals("router", Auto.choose(o, mapOf("router" to 90.0, "direct" to 100.0))); assertEquals("direct", Auto.choose(o, mapOf("router" to 80.0, "direct" to 100.0)))
        assertEquals("router", Auto.verdict(with("android"), routes("router" to 90.0, "direct" to 100.0, "hotspot" to 106.0)).winner)
        assertEquals("", Auto.choose(o, emptyMap()))
        // With a PC on a cable nobody goes offline: Wi-Fi Direct's place is before the hotspot. A hotspot that needed a hand isn't taken.
        val a = routes("router" to 14.0, "hotspot" to 50.0); a.getJSONObject(1).put("tap", true); assertEquals("router", Auto.verdict(with("windows"), a).winner)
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
        assertEquals(listOf("", "hotspot", "hotspot", "", "direct", ""), LiveTest.routesOf(listOf("━━━━━━ Test 11 · 00:29 · All routes ━━━━━━", "Route 3/3: Hotspot", "Creating Wi-Fi Direct group…", "Group ready", "Route 2/3: Wi-Fi Direct", "[race] Done in 3:20, 0:40 of it waiting for a tap")))
        assertEquals("direct", LiveTest.routeOf("Route: Wi-Fi Direct (chosen)")); assertEquals("router", LiveTest.routeOf("Route: Router (chosen)")); assertEquals("", LiveTest.routeOf("Route: Auto"))
    }

    // ---------------- 0.2.5.4: one thing at a time ----------------
    private class Clk(var t: Long = 1_000_000L)
    @Test fun firstComeRunsToItsEnd() {
        val c = Clk(); val d = Desk { c.t }
        assertNull(d.ask("a", "p1", "test", true, 1, false, "a"))
        assertTrue(d.ask("b", "p2", "file", true, 2, false, "b") is Desk.Hold); assertTrue(d.ask("c", "p3", "file", false, 3, false, "c") is Desk.Hold)
        d.done("a")
        // c asks first after the end, but b came first.
        assertEquals("b", (d.ask("c", "p3", "file", false, 3, false, "c") as Desk.Wait).id)
        assertNull(d.ask("b", "p2", "file", true, 2, false, "b"))
        d.done("b"); assertNull(d.ask("c", "p3", "file", false, 3, false, "c"))
    }
    @Test fun whoWaitsForItsOtherDeviceLetsOthersPassForTwoMinutes() {
        val c = Clk(); val d = Desk { c.t }
        assertNull(d.ask("a", "p1", "file", true, 1, false, "a")); d.giveBack("a", "p1", "file", 1)
        assertNull(d.ask("b", "p2", "file", false, 2, false, "b")); d.done("b")
        for (i in 0..24) { c.t += 5_000; d.ask("a", "p1", "file", true, 1, true, "a").let { d.giveBack("a", "p1", "file", 1) } }
        assertTrue(d.ask("b2", "p2", "file", false, 9, false, "b2") is Desk.Wait)
    }
    @Test fun aPlaceIsFreeWithoutASignOfLife() {
        val c = Clk(); val d = Desk { c.t }; var lapsed = 0; d.lapsed = { lapsed++ }
        assertNull(d.ask("a", "p1", "file", false, 1, false, "a")); c.t += 29_000; assertNotNull(d.live()); assertNull(d.ask("a", "p1", "file", false, 1, false, "a"))
        c.t += 31_000; assertNull(d.live()); assertEquals(1, lapsed)
        // What runs here needs no sign, and a test that waits for a tap is alive.
        assertNull(d.ask("m", "p1", "test", true, 1, false, "m")); c.t += 900_000; assertNotNull(d.live()); d.done("m")
        d.alive = { true }; assertNull(d.ask("t", "p1", "test", false, 1, false, "t")); c.t += 900_000; assertNotNull(d.live())
    }
    @Test fun aBrokenFileKeepsItsPlaceForAWhile() {
        val c = Clk(); val d = Desk { c.t }
        assertNull(d.ask("a", "p1", "file", true, 1, false, "a")); d.done("a", Desk.GRACE); c.t += 20_000
        assertTrue(d.ask("b", "p2", "file", true, 2, false, "b") is Desk.Hold); assertNull(d.ask("a", "p1", "file", true, 1, false, "a")); c.t += 60_000; assertEquals("a", d.live()!!.id)
        d.done("a", Desk.GRACE); c.t += 31_000; assertNull(d.live())
    }
    /** Three devices, each pair wants something at the same moment: never two at once on one device, and all of them get through. */
    @Test fun threeDevicesNeverStandStill() {
        val r = java.util.Random(7)
        repeat(300) {
            val c = Clk(); val ds = List(3) { Desk { c.t } }
            class Job(val id: String, val a: Int, val b: Int, val since: Long) { var next = 0L; var until = 0L; var state = 0; var else_ = false }
            val jobs = listOf(Job("x", 0, 1, c.t), Job("y", 1, 2, c.t), Job("z", 2, 0, c.t), Job("w", 1, 0, c.t + r.nextInt(3)), Job("v", 0, 2, c.t + 5))
            var steps = 0
            while (jobs.any { it.state != 2 }) {
                assertTrue("stuck: ${jobs.map { it.state }}", steps++ < 40_000); c.t += 50
                for (j in jobs) when {
                    j.state == 0 && c.t >= j.next -> {
                        j.next = c.t + 600 + r.nextInt(500)
                        if (ds[j.a].ask(j.id, "d${j.b}", "file", true, j.since, j.else_, j.id) == null) {
                            if (ds[j.b].ask(j.id, "d${j.a}", "file", false, j.since, false, j.id) == null) { j.state = 1; j.until = c.t + 3_000
                                assertTrue(jobs.none { o -> o !== j && o.state == 1 && setOf(o.a, o.b).any { it == j.a || it == j.b } }) }
                            else { ds[j.a].giveBack(j.id, "d${j.b}", "file", j.since); j.else_ = true }
                        } else j.else_ = false
                    }
                    j.state == 1 && c.t >= j.until -> { ds[j.a].done(j.id); ds[j.b].done(j.id); j.state = 2 }
                }
            }
        }
    }
    // ---------------- 0.2.5.5 ----------------
    /** The test copies like a file: seven of ten seconds count, and what makes a number not steady was fixed before it was built. */
    @Test fun theSpeedTestCopiesAFile() {
        val r = Copy.result(listOf(5.0, 20.0, 40.0, 60.0, 61.0, 59.0, 60.0, 60.0, 62.0, 58.0)); assertEquals(60.0, r.mbps, 0.01); assertEquals("", r.odd)
        assertEquals("stall", Copy.odd(listOf(60.0, 60.0, 60.0, 20.0, 60.0, 60.0, 60.0))); assertEquals("falling", Copy.odd(listOf(70.0, 69.0, 68.0, 64.0, 58.0, 57.0, 56.0)))
        assertEquals("rising", Copy.odd(listOf(50.0, 52.0, 53.0, 58.0, 62.0, 64.0, 65.0))); assertEquals("jump", Copy.odd(listOf(60.0, 40.0, 80.0, 60.0, 41.0, 79.0, 60.0)))
        // Two seconds off are Wi-Fi, three are not; and the first three seconds never count.
        assertEquals("", Copy.odd(listOf(60.0, 80.0, 60.0, 60.0, 60.0, 80.0, 60.0))); assertEquals("", Copy.result(listOf(0.0, 0.0, 1.0) + List(7) { 60.0 }).odd)
        assertEquals(0.0, Copy.result(List(10) { 0.0 }).mbps, 0.0)
        for (o in listOf("stall", "jump", "falling", "rising", "self")) assertTrue(Copy.words(o).endsWith("."))
    }
    @Test fun fiveMinutesFromWhenTheLinkIsReady() {
        val h = 3_600_000L; val m = 60_000L
        assertFalse(KeepAlive.due(0L, h, h + 1_000)); assertFalse(KeepAlive.due(0L, h, h + 5 * m - 1_000)); assertTrue(KeepAlive.due(0L, h, h + 5 * m)); assertFalse(KeepAlive.due(h + 4 * m, h, h + 6 * m))
    }
    @Test fun aSecondRoundOnlyWhenItSavesAMinute() {
        assertTrue(Mover.worthLater(4 * gb, mb(10.0), mb(60.0), 8.0)); assertFalse(Mover.worthLater(gb / 2, mb(10.0), mb(60.0), 8.0)); assertFalse(Mover.worthLater(4 * gb, mb(50.0), mb(55.0), 8.0))
        assertTrue(Mover.worthLater(4 * gb, mb(10.0), 0.0, 8.0)); assertFalse(Mover.worthLater(4 * gb, 0.0, mb(60.0), 8.0))
    }
    /** A clock two hours ahead isn't passed for ever, and doesn't jump the queue either. */
    @Test fun aClockThatRunsAhead() {
        val c = Clk(10_000_000L); val d = Desk { c.t }
        assertNull(d.ask("x", "p0", "file", true, c.t, false, "x")); d.ask("ahead", "p1", "file", false, c.t + 7_200_000, false, "a"); c.t += 1_000
        d.ask("later", "p2", "file", false, c.t, false, "b"); d.done("x")
        assertEquals("ahead", (d.ask("later", "p2", "file", false, c.t, false, "b") as Desk.Wait).id); assertNull(d.ask("ahead", "p1", "file", false, c.t + 7_200_000, false, "a"))
    }
    /** A job that ended without giving its place back. */
    @Test fun aPlaceNeedsAJob() {
        val c = Clk(); val d = Desk { c.t }; var there = true; var lapsed = 0; d.exists = { there }; d.lapsed = { lapsed++ }
        assertNull(d.ask("a", "p1", "file", true, 1, false, "a")); c.t += 60_000; assertNotNull(d.live()); there = false; assertNotNull(d.live()); c.t += 11_000; assertNull(d.live()); assertEquals(1, lapsed)
    }
    @Test fun onlyANewerVeloxIsAnUpdate() {
        assertNull(Logs.tooOld("0.2.5.10-beta", 510, "0.2.5.9", 500)); assertNotNull(Logs.tooOld("0.2.5.9", 510, "0.2.5.10", 500)); assertNotNull(Logs.tooOld("0.2.5.6", 500, "0.2.5.5", 500))
        assertNotNull(Logs.tooOld("0.2.5.6", 499, "0.2.5.5", 500)); assertNotNull(Logs.tooOld("newest", 999, "0.2.5.5", 500)); assertNotNull(Logs.tooOld("", 999, "0.2.5.5", 500)); assertNotNull(Logs.tooOld("0.2.5.5", 510, "0.2.5.5", 500))
    }
    @Test fun withAPcEveryLinkIsAHotspot() {
        assertEquals("Hotspot · RM11 hosts: didn't work (x)", LiveTest.pcNames("Wi-Fi Direct · RM11 hosts: didn't work (x)")); assertEquals("Route 2/3: Hotspot · PC hosts", LiveTest.pcNames("Route 2/3: PC hotspot"))
        val pc = with("windows"); assertEquals("Hotspot · phone hosts", pc.nameOf("direct")); assertEquals("Router", pc.nameOf("router")); assertEquals("Wi-Fi Direct", with("android").nameOf("direct"))
    }
    @Test fun everySecondInOneLine() {
        assertEquals("MB/s each second: [r] 10 12 [d] 60", Pace.perSecond(listOf(0L to 10.0, 0L to 12.0, 1L to 60.0)) { if (it == 0L) "r" else "d" })
        assertTrue(Pace.perSecond(List(1000) { 0L to 20.0 }) { "r" }.startsWith("MB/s every 9 s:"))
    }
    @Test fun fourSearchesInTwoMinutes() {
        val t = 1_000_000L
        assertEquals(4, Scans.left(emptyList(), t)); assertEquals(1, Scans.left(listOf(t - 1, t - 2, t - 3), t)); assertEquals(3, Scans.left(listOf(t - 1, t - 121_000), t)); assertEquals(0, Scans.left(List(6) { t }, t))
    }
    /** Real Wi-Fi Direct with a PC (v0.2.5.6): its own name and key, and Auto never takes it, however fast it is. */
    @Test fun theRealWifiDirectWithAPcIsKeptApart() {
        val pc = with("windows"); assertEquals("Wi-Fi Direct", pc.nameOf(Wfd.KEY)); assertEquals("Hotspot · phone hosts", pc.nameOf("direct")); assertEquals("direct", pc.shown(Wfd.KEY)); assertEquals("hotspot", pc.shown("direct"))
        assertEquals(Wfd.KEY, LiveTest.key("P2P")); assertEquals("direct", LiveTest.key("Wi-Fi Direct"))
        assertEquals("Route 2/4: Wi-Fi Direct…", LiveTest.pcNames("Route 2/4: P2P…")); assertEquals("Route 3/4: Hotspot · phone hosts…", LiveTest.pcNames("Route 3/4: Wi-Fi Direct…"))
        val a = routes("router" to 20.0, Wfd.KEY to 100.0, "hotspot" to 60.0); val v = Auto.verdict(pc, a)
        assertEquals("hotspot", v.winner); assertEquals(true, v.line.contains("Fastest: Wi-Fi Direct")); assertEquals(true, v.line.contains("it doesn't use Wi-Fi Direct with a PC yet")); assertEquals(false, Auto.byItself(pc, Wfd.KEY))
        assertEquals(listOf("router", Wfd.KEY, "hotspot"), Rows.of(pc, a).map { it.route }); assertEquals(Wfd.NEW, Rows.of(pc, a)[1].cost)
        // Windows may give it the hotspot's own addresses: what it is counts, not its number.
        Proto.learn("192.168.137.20", Wfd.KEY); assertEquals(Wfd.KEY, Proto.routeOf("192.168.137.1")); Proto.forget(Wfd.KEY); assertEquals("hotspot", Proto.routeOf("192.168.137.1"))
    }

    /** After a power cut: a piece that never reached the storage, one with zeros, one cut short, are found; the others aren't touched (v0.2.5.8). */
    @Test fun piecesReadBack() {
        val f = java.io.File.createTempFile("velox", ".part"); val chunk = 1L shl 20; val size = 10 * chunk + 1234
        val data = ByteArray(size.toInt()).also { kotlin.random.Random(5).nextBytes(it) }
        val sums = (0L..10L).associateWith { k -> java.util.zip.CRC32().apply { update(data, (k * chunk).toInt(), minOf(chunk, size - k * chunk).toInt()) }.value }
        f.writeBytes(data); assertEquals(emptySet<Long>(), Safe.wrong(f, size, chunk, sums))
        data.fill(0, (3 * chunk).toInt(), (3 * chunk).toInt() + 4096); data[(7 * chunk).toInt() + 99] = (data[(7 * chunk).toInt() + 99] + 1).toByte()
        f.writeBytes(data.copyOf((size - 5).toInt())); assertEquals(setOf(3L, 7L, 10L), Safe.wrong(f, size, chunk, sums)); f.delete()
        assertEquals(sums.keys, Safe.wrong(f, size, chunk, sums))       // the file isn't there at all
    }
}
