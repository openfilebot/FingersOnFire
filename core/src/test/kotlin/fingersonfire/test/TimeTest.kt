package fingersonfire.test

import java.io.File
import java.util.Random
import kotlin.math.abs
import kotlin.math.sqrt
import fingersonfire.chart.*
import fingersonfire.time.ClockMap
import fingersonfire.time.SongClock
import fingersonfire.game.FramePacing
import fingersonfire.game.FrameProfile
import fingersonfire.game.GpuTimer
import fingersonfire.game.crossedBar
import fingersonfire.scene.ChartTimeText
import fingersonfire.scene.ScoreText

private const val RATE = 48_000
private const val PAIR = 50_000_000L // a pair every 50 ms
private const val BOOT = 9_000_000_000_000_000L // 104 days of uptime

/** Error in ms of each prediction, made before the pair it is compared with is known. */
private fun errors(map: ClockMap, n: Int, heard: (Int) -> Double, reported: (Int) -> Double): List<Double> =
    (0 until n).mapNotNull { k ->
        val t = BOOT + k * PAIR
        val e = if (map.fitted) (map.frameAt(t) - heard(k)) / RATE * 1000 else null
        map.add(t, reported(k)); e
    }

private fun rms(v: List<Double>) = sqrt(v.sumOf { it * it } / v.size)

val timeTest = suite("time") {
    case("score labels retain grouping and refresh on reset or a rival change") {
        val player = ScoreText()
        val rival = ScoreText()
        val scores = longArrayOf(0, 999, 1000, 1001, 1234567, 0, Long.MAX_VALUE, Long.MIN_VALUE)
        for (points in scores) {
            val expected = "%,d".fill(points)
            same(expected, player.label(points))
            same(expected, rival.label(points))
            same("+$expected", rival.label(points, true))
            same(expected, rival.label(points))
        }
        val bean = (java.lang.management.ManagementFactory.getThreadMXBean() as? com.sun.management.ThreadMXBean)
            ?.takeIf { it.isThreadAllocatedMemorySupported && it.isThreadAllocatedMemoryEnabled }
        var lastPlayer = ""
        var lastRival = ""
        var changes = 0
        val start = bean?.currentThreadAllocatedBytes ?: 0L
        repeat(1200) { i ->
            val a = player.label((i / 12 % 50) * 400L)
            val b = rival.label(20_000L, i % 600 >= 300)
            if (a !== lastPlayer) changes++
            if (b !== lastRival) changes++
            lastPlayer = a
            lastRival = b
        }
        val used = bean?.let { (it.currentThreadAllocatedBytes - start) / 1200 }
        println("        score labels changes=$changes bytes/frame=$used")
        same("19,600", lastPlayer)
        same("+20,000", lastRival)
        same(104, changes)
    }
    case("chart time follows seeks, negative lead-in, minutes and part changes") {
        val clock = ChartTimeText()
        fun original(t: Double, length: Double) = "%d:%02d of %d:%02d".fill(
            (t / 60).toInt(), (t % 60).toInt(), (length / 60).toInt(), (length % 60).toInt())
        for (t in listOf(0.0, -61.2, -1.1, -0.9, 0.0, 59.999, 60.0, 60.01, 5.2, 0.0, 3601.0))
            for (length in listOf(0.0, 59.9, 60.0, 120.0, 120.99, 121.0, 7201.0)) {
                same(original(t, length).replace(" of ", " / "), clock.label(t, length, onScreen = true))
                same(original(t, length), clock.label(t, length))
            }

        val bean = (java.lang.management.ManagementFactory.getThreadMXBean() as? com.sun.management.ThreadMXBean)
            ?.takeIf { it.isThreadAllocatedMemorySupported && it.isThreadAllocatedMemoryEnabled }
        val reference = arrayOfNulls<String>(1200)
        val visible = arrayOfNulls<String>(1200)
        fun oldClock(t: Double) = "%d:%02d".fill((t / 60).toInt(), (t % 60).toInt())
        val start = bean?.currentThreadAllocatedBytes ?: 0L
        for (i in reference.indices) {
            reference[i] = original(i / 60.0, 123.4)
            visible[i] = "${oldClock(i / 60.0)} / ${oldClock(123.4)}"
        }
        val middle = bean?.currentThreadAllocatedBytes ?: 0L
        var previous: String? = null
        var changes = 0
        for (i in reference.indices) {
            check(visible[i] == clock.label(i / 60.0, 123.4, onScreen = true))
            val label = clock.label(i / 60.0, 123.4)
            check(reference[i] == label)
            if (label !== previous) changes++
            previous = label
        }
        val end = bean?.currentThreadAllocatedBytes ?: 0L
        same(20, changes)
        if (bean != null) println("        chart time bytes/frame original=${(middle - start) / 1200} cached=${(end - middle) / 1200} labels=$changes")
    }
    case("overdrive visits only the last crossed bar with a successor") {
        fun verify(beats: List<Beat>, before: Double, now: Double) {
            val k = beats.indexOfLast { it.bar >= 0 && it.time <= now }
            val next = (k + 1 until beats.size).firstOrNull { beats[it].bar >= 0 }
            val expected = if (k >= 0 && beats[k].time > before && now >= before && next != null)
                beats[k].time to (beats[next].time - beats[k].time) else null
            var actual: Pair<Double, Double>? = null
            beats.crossedBar(before, now) { start, length ->
                check(actual == null)
                actual = start to length
            }
            same(expected, actual)
        }
        val irregular = listOf(Beat(-0.5, -1), Beat(0.0, 0), Beat(0.0, 1), Beat(0.0, -1),
            Beat(0.4, -1), Beat(0.9, 2), Beat(2.0, 3), Beat(3.0, -1))
        val times = listOf(-1.0, 0.0, 0.01, 0.4, 0.89, 0.9, 1.0, 2.0, 3.1)
        for (beats in listOf(emptyList(), irregular, irregular.filter { it.bar < 0 }))
            for (a in times) for (b in times) verify(beats, a, b)
        val data = List(2400) { Beat(it / 4.0, if (it % 4 == 0) it / 4 else -1) }
        var reads = 0
        val counted = object : AbstractList<Beat>() {
            override val size = data.size
            override fun get(index: Int): Beat { reads++; return data[index] }
        }
        var visits = 0
        repeat(1200) { i ->
            val t = (i % 300) / 60.0 + (i / 300) * 150
            val before = (i % 300 - 1) / 60.0 + (i / 300) * 150
            counted.crossedBar(before, t) { start, length ->
                check(start == t && length == 1.0)
                visits++
            }
        }
        println("        overdrive beat reads=$reads frames=1200 crossings=$visits")
        check(visits == 20 && reads < 1200 * 16)
    }
    case("frame profiler GPU queries never wait, cross windows or count disjoint samples") {
        val q = object : GpuTimer.Queries {
            var available = false
            var invalid = false
            var starts = 0
            var ends = 0
            var reads = 0
            var ns = 3_000_000L
            override fun start(slot: Int) { check(starts == ends); starts++ }
            override fun finish() { ends++; check(starts == ends) }
            override fun ready(slot: Int) = available
            override fun elapsedNs(slot: Int): Long { check(available); reads++; return ns }
            override fun disjoint() = invalid.also { invalid = false }
        }
        val timer = GpuTimer(q)
        fun tick(p: FrameProfile) {
            timer.begin(p)
            p.begin(); p.drawing(); p.end()
            timer.end()
            p.submitted(1000, 0, 0, 10, 1, 2)
        }
        val first = FrameProfile(30, gpuEnabled = true)
        repeat(8) { tick(first) }
        check(q.starts == 4 && q.ends == 4 && q.reads == 0)
        check("gpuElapsed=n/a gpuSamples=0/8" in first.summary())
        q.available = true
        tick(first)
        check("gpuElapsed=3000/3000/3000 gpuSamples=1/9" in first.summary())
        q.invalid = true
        repeat(4) { tick(first) }
        check("gpuSamples=1/13" in first.summary())
        q.ns = 0xffff_ffffL
        tick(first)
        check("gpuSamples=1/14" in first.summary())
        val published = first.summary()
        val next = FrameProfile(10, gpuEnabled = true)
        repeat(4) { tick(next) }
        check("gpuSamples=0/4" in next.summary())
        q.ns = 6_000_000L
        tick(next)
        check("gpuElapsed=6000/6000/6000 gpuSamples=1/5" in next.summary())
        same(published, first.summary())
    }
    case("pacing follows a live 120 to 60 Hz transition without dropping resolution") {
        val pacing = FramePacing()
        pacing.open(120f)
        var at = BOOT
        pacing.sample(at, true)
        repeat(90) { at += 8_333_333L; check(!pacing.sample(at, true)) }
        check(pacing.refresh(60f))
        repeat(180) { at += 16_666_667L; check(!pacing.sample(at, true)) }
    }
    case("pacing recognizes sustained alternate vsync misses after switching to 120 Hz") {
        val pacing = FramePacing()
        pacing.open(60f)
        var at = BOOT
        pacing.sample(at, true)
        repeat(90) { at += 16_666_667L; check(!pacing.sample(at, true)) }
        check(pacing.refresh(120f))
        var drops = 0
        repeat(181) { at += 16_666_667L; if (pacing.sample(at, true)) drops++ }
        same(1, drops)
    }
    case("pacing retains the strict 20 percent boundary and discards partial windows on mode change") {
        val pacing = FramePacing()
        pacing.open(120f)
        var at = BOOT
        pacing.sample(at, true)
        repeat(179) { at += 16_666_667L; check(!pacing.sample(at, true)) }
        check(pacing.refresh(90f))
        at += 20_000_000L
        check(!pacing.sample(at, true))
        for (misses in 36..37) repeat(180) { i ->
            at += if (i < misses) 22_222_222L else 11_111_111L
            if (i == 90) {
                check(!pacing.refresh(90f) && !pacing.refresh(0f) && !pacing.refresh(Float.NaN))
                same(90f, pacing.refreshHz)
            }
            same(i == 179 && misses == 37, pacing.sample(at, true))
        }
    }
    case("frame profiler skips non-play frames and reports nearest-rank percentiles") {
        val p = fingersonfire.game.FrameProfile(100)
        p.begin(); p.end(); p.submitted(0, 0, 0, 0, 0, 1)
        check(p.count == 0)
        for (i in 100 downTo 1) {
            p.begin(); p.drawing(); p.end()
            val at = BOOT + (100 - i) * 16_666_667L
            p.submitted(i * 1000L, at, at + 16_666_667L, at + 190_000L, at, at + i * 2000L)
        }
        p.begin(); p.drawing(); p.end(); p.submitted(0, 0, 0, 0, 0, 1)
        check(p.count == 100)
        check(p.summary().endsWith("cpuThroughSwap=50/95/99 swap=100/190/198 lateSubmit=5"))
    }
    case("frame profiler counts gaps between consecutive reporting windows") {
        fun submit(p: FrameProfile, ms: Long, expected: Long) {
            val at = BOOT + ms * 1_000_000
            p.begin(); p.drawing(); p.end()
            p.submitted(1000, at, BOOT + expected * 1_000_000, at + 5_000_000, at, at + 1000)
        }
        val first = FrameProfile(300, 100f)
        repeat(300) { submit(first, it * 10L, it * 10L + 10L) }
        val old = first.summary()
        val next = first.nextWindow()
        submit(next, 3020, 3040)
        check("callbackGap=30000/30000/30000 expectedGap=40000/40000/40000" in next.summary()) { next.summary() }
        repeat(299) { submit(next, 3030 + it * 10L, 3050 + it * 10L) }
        check("longCallbacks=1 longExpected=1" in next.summary())
        same(old, first.summary())
        val reset = FrameProfile(300, 120f)
        submit(reset, 9000, 9010)
        check("callbackGap=n/a expectedGap=n/a" in reset.summary())
    }
    case("frame profiler distinguishes callback gaps, predicted gaps and deadline crossings") {
        val p = fingersonfire.game.FrameProfile(4, 100f)
        fun record(ms: Long, expected: Long, budget: Long) {
            val at = BOOT + ms * 1_000_000
            p.begin(); p.drawing(); p.end()
            p.submitted(1000, at, BOOT + expected * 1_000_000, at + budget * 1_000_000,
                at + 2_000_000, at + 4_000_000)
        }
        record(0, 10, 4)
        check("callbackGap=n/a expectedGap=n/a" in p.summary())
        record(20, 20, -1)
        record(30, 50, 1)
        record(40, 60, 2)
        val result = p.summary()
        check("callbackGap=10000/20000/20000 expectedGap=10000/30000/30000" in result)
        check("longCallbacks=1 longExpected=1" in result)
        check("lateAtEntry=1 lateDuringDraw=1 lateDuringSwap=1" in result)
        check(result.endsWith("lateSubmit=3"))
    }
    val drift = 1 + 120e-6
    fun line(k: Int) = k * 0.05 * RATE * drift
    case("a steady output is followed to a hundredth of a millisecond, after 104 days of uptime") {
        val e = errors(ClockMap(RATE), 2000, ::line, ::line)
        near(0.0, e.maxOf { abs(it) }, 0.01, "worst ms")
    }
    case("noisy pairs: error at most 0.5 ms RMS (the M2 gate)") {
        val r = Random(1); val map = ClockMap(RATE)
        val e = errors(map, 4000, ::line) { line(it) + (r.nextDouble() - 0.5) * 1.2 * RATE / 1000 }
        near(0.0, rms(e), 0.5, "RMS ms"); same(0, map.steps)
    }
    case("a step of the output is followed within 200 ms (the M2 gate)") {
        for (ms in listOf(-29.9, 3.9, 5.2)) {
            val map = ClockMap(RATE)
            fun heard(k: Int) = line(k) + if (k >= 300) ms * RATE / 1000 else 0.0
            val e = errors(map, 600, ::heard, ::heard).drop(300 - ClockMap.MIN_FIT)
            same(3, e.indexOfFirst { abs(it) < 0.05 }, "pairs until right again after $ms ms")
            near(0.0, e.drop(3).maxOf { abs(it) }, 0.05, "worst ms after"); same(1, map.steps); near(ms, map.lastStepMs, 0.05)
        }
    }
    case("one or two wild pairs do not move the clock") {
        val map = ClockMap(RATE)
        val e = errors(map, 600, ::line) { k -> line(k) + if (k % 100 in 50..51) 900.0 else 0.0 }
        near(0.0, e.maxOf { abs(it) }, 0.02, "worst ms"); same(0, map.steps)
    }
    case("a clock recorded on a real laptop: three steps followed, nothing else moves it") {
        val f = File("../FeetOnFire-main/docs/measurements/2026-11-09-mac-m4-audio-trace.json")
        if (!f.isFile) return@case println("        (recorded trace not found: skipped)")
        val t = Json.parse(f.readBytes()).obj()["audioTrace"].obj()
        val ms = t["perfMs"].list(); val s = t["contextSeconds"].list(); val map = ClockMap(RATE)
        val e = ms.indices.mapNotNull { k ->
            val ns = (ms[k].num() * 1e6).toLong(); val frame = s[k].num() * RATE
            val x = if (map.fitted) (frame - map.frameAt(ns)) / RATE * 1000 else null
            map.add(ns, frame); x
        }
        println("        recorded trace: ${map.steps} steps, ${e.count { abs(it) > 1.5 }} pairs over 1.5 ms, RMS of the rest %.3f ms".format(rms(e.filter { abs(it) <= 1.5 })))
        same(3, map.steps); near(0.0, rms(e.filter { abs(it) <= 1.5 }), 0.5, "RMS ms")
        same(true, e.count { abs(it) > 1.5 } <= 3 * ClockMap.STEP_PAIRS + 3, "pairs far off: ${e.count { abs(it) > 1.5 }}")
    }
    case("frame to time and back") {
        val map = ClockMap(RATE); errors(map, 100, ::line, ::line)
        near(123_456.0, map.frameAt(map.nsAt(123_456.0)), 0.001)
    }
    case("song clock: start, slow down, loop, stop") {
        val c = SongClock(RATE)
        near(0.0, c.at(5.0), 0.0)
        c.change(1000, 10.0, 1.0); c.change(1000 + 48_000, 11.0, 0.5); c.change(1000 + 96_000, 8.0, 0.5); c.change(1000 + 144_000, 8.5, 0.0)
        near(10.0, c.at(0.0), 0.0); near(10.5, c.at(25_000.0), 1e-9); near(11.25, c.at(73_000.0), 1e-9)
        near(8.0, c.at(97_000.0), 1e-9, "just after the loop"); near(11.5, c.at(96_999.999), 1e-6, "just before the loop")
        near(8.5, c.at(1e7), 0.0, "stopped")
    }
    case("song clock: readers never see half a change") {
        val c = SongClock(RATE)
        c.change(0, 0.0, 1.0)
        var wrong = 0
        val reader = Thread { repeat(100_000) { val v = c.at(1e12); if (abs(v - 1e12 / RATE) > 1e-3) wrong++ } }
        reader.start()
        var f = 0L
        while (reader.isAlive) { f += 48; c.change(f, f / RATE.toDouble(), 1.0) }
        reader.join(); same(0, wrong)
    }
}
