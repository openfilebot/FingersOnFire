package fingersonfire.test

import java.util.Random
import kotlin.math.abs
import fingersonfire.chart.FormatException
import fingersonfire.fx.*

private val PAINT = Paint(floatArrayOf(1f, 0f, 0f), floatArrayOf(0f, 1f, 0f), floatArrayOf(0f, 0f, 1f), floatArrayOf(1f, 1f, 0f))

/** When large flashes end: a quarter of an area of 11 by 6 cells rises and falls by a tenth together. The rule of tools/flashes.py. */
private fun large(v: Array<FloatArray>, rate: Int): List<Double> {
    val w = FlashMap.W; val h = FlashMap.H; val ends = Array(v.size) { BooleanArray(w * h) }; val near = maxOf(1, rate / 10)
    for (k in 0 until w * h) { var low = v[0][k]; var high = low; var way = 0; var turns = 0; for (t in v.indices) { val x = v[t][k]; if (way <= 0 && x >= low + 0.1f) { way = 1; high = x; turns++ } else if (way >= 0 && x <= high - 0.1f) { way = -1; low = x; turns++ } else { high = maxOf(high, x); low = minOf(low, x); continue }; if (turns >= 2) { ends[t][k] = true; turns = 0 } } }
    val at = ArrayList<Int>(); for (t in v.indices) { val c = BooleanArray(w * h) { k -> (maxOf(0, t - near + 1)..t).any { ends[it][k] } }; if (c.none { it }) continue; val big = (0..h - 6).any { y -> (0..w - 11).any { x -> (0 until 6).sumOf { j -> (0 until 11).count { i -> c[(y + j) * w + x + i] } } >= 17 } }; if (big && (at.isEmpty() || t - at.last() >= near)) at += t }
    return at.map { it / rate.toDouble() }
}

val effectTest = suite("effects") {
    case("particle stream across layers, seeds and effect densities") {
        val recipes = BuiltIn.all.toSortedMap().values.toTypedArray()
        var hash = 0L
        var count = 0
        fun mix(v: Float) { hash = hash * 1000003L + v.toRawBits() }
        val sink = Lights { x, y, z, shape, colour, light, w, l, turn, detail, stand ->
            count++
            mix(x); mix(y); mix(z); mix(shape.toFloat())
            for (v in colour) mix(v)
            mix(light); mix(w); mix(l); mix(turn); mix(detail); mix(stand)
        }
        fun pass(i: Int) {
            for (r in recipes) r.draw(sink, 1f, -2f, (i % 31) * r.seconds / 30f, i - 80, PAINT,
                amount = 0.5f + (i % 3) * 0.5f, reach = 1.2f, y = 0.3f)
        }
        repeat(240) { pass(it) }
        hash = 0; count = 0
        val clock = java.lang.management.ManagementFactory.getThreadMXBean()
        val bean = (clock as? com.sun.management.ThreadMXBean)
            ?.takeIf { it.isThreadAllocatedMemorySupported && it.isThreadAllocatedMemoryEnabled }
        val cpu = clock.isCurrentThreadCpuTimeSupported && clock.isThreadCpuTimeEnabled
        val start = if (cpu) clock.currentThreadCpuTime else 0L
        val before = bean?.currentThreadAllocatedBytes ?: 0L
        repeat(620) { pass(it) }
        val bytes = bean?.let { (it.currentThreadAllocatedBytes - before) / 620 }
        val ns = if (cpu) (clock.currentThreadCpuTime - start) / 620 else null
        println("        particles=$count hash=$hash bytes/pass=$bytes cpuNs/pass=$ns")
        same(547127, count)
    }
    case("particle-sized flash ovals straddle cell and row boundaries") {
        val map = FlashMap()
        val rng = Random(409)
        // About 320 lights/frame, mostly covering one or two rows as in playbench.
        val lights = Array(4096) {
            floatArrayOf(rng.nextFloat(), rng.nextFloat(), rng.nextFloat() / FlashMap.W,
                rng.nextFloat() * 0.45f / FlashMap.H, rng.nextFloat() * 0.4f)
        }
        var hash = 0L
        fun frame(i: Int) {
            map.clear()
            for (j in 0 until 320) {
                val s = lights[(i * 137 + j) and 4095]
                map.add(s[0], s[1], s[2], s[3], s[4], j % 19 == 0)
            }
            hash = hash * 1000003L + map.allow(i / 60.0).toRawBits()
            for (k in 0 until FlashMap.W * FlashMap.H) hash = hash * 1000003L + map.guess(k).toRawBits()
        }
        repeat(2000) { frame(it) }
        val clock = java.lang.management.ManagementFactory.getThreadMXBean()
        val cpu = clock.isCurrentThreadCpuTimeSupported && clock.isThreadCpuTimeEnabled
        val start = if (cpu) clock.currentThreadCpuTime else 0L
        repeat(6000) { frame(it + 2000) }
        val ns = if (cpu) (clock.currentThreadCpuTime - start) / 6000 else null
        println("        particle ovals hash=$hash cpuNs/frame=$ns")
        same(8072532321689308928L, hash)
    }
    case("flash map stress preserves per-cell brightness and limiter gain") {
        val map = FlashMap()
        map.ceilings { x, y -> 0.2f + x * y * 0.4f }
        val random = Random(741)
        val shapes = Array(256) { i ->
            val radius = if (i % 8 == 0) 0.35f else 0.045f
            floatArrayOf(random.nextFloat() * 1.4f - 0.2f, random.nextFloat() * 1.4f - 0.2f,
                (random.nextFloat() * 2 - 1) * radius, random.nextFloat() * radius, random.nextFloat())
        }
        var hash = 0L
        var limited = 0
        fun frame(i: Int) {
            map.clear()
            val intensity = if (i % 180 < 120 && i % 12 < 5) 1.5f else 0.003f
            for (j in 0 until 96) {
                val s = shapes[(i + j) % shapes.size]
                map.add(s[0], s[1], s[2], s[3], intensity * s[4], j % 17 == 1)
            }
            val gain = map.allow(i / 60.0)
            if (gain < 1f) limited++
            hash = hash * 1000003 + gain.toRawBits()
            for (k in 0 until FlashMap.W * FlashMap.H) hash = hash * 1000003 + map.guess(k).toRawBits()
        }
        repeat(600) { frame(it) }
        hash = 0; limited = 0
        val clock = java.lang.management.ManagementFactory.getThreadMXBean()
        val cpu = clock.isCurrentThreadCpuTimeSupported && clock.isThreadCpuTimeEnabled
        val alloc = (clock as? com.sun.management.ThreadMXBean)
            ?.takeIf { it.isThreadAllocatedMemorySupported && it.isThreadAllocatedMemoryEnabled }
        val start = if (cpu) clock.currentThreadCpuTime else 0L
        val bytes = alloc?.currentThreadAllocatedBytes ?: 0L
        repeat(1200) { frame(it + 600) }
        val used = alloc?.let { (it.currentThreadAllocatedBytes - bytes) / 1200 }
        val ns = if (cpu) (clock.currentThreadCpuTime - start) / 1200 else null
        println("        flash stress limited=$limited hash=$hash bytes/frame=$used cpuNs/frame=$ns")
        // Pre-optimization reference: both growth and recovery, including all 576 cells.
        same(752, limited)
        same(-2687991800405607858L, hash)
    }
    case("every built-in effect draws something, ends, and stays in reach") {
        same(70, BuiltIn.all.size)
        for ((name, r) in BuiltIn.all) { var drawn = 0
            for (k in 0..60) r.draw({ x, y, z, _, _, light, w, l, turn, _, _ -> drawn++; if (listOf(x, y, z, light, w, l, turn).any { !it.isFinite() } || abs(x) > 24 || y > 24 || abs(z) > 60 || light < 0) throw AssertionError("$name at step $k: $x $y $z $light") }, 0f, 0f, k * r.seconds / 60, 7, PAINT)
            same(true, drawn > 0, name); r.draw({ _, _, _, _, _, _, _, _, _, _, _ -> throw AssertionError("$name goes on") }, 0f, 0f, r.seconds + 0.01f, 7, PAINT) }
    }
    case("an effect is the same however it is reached") {
        val r = BuiltIn.all["sparks"]!!; fun at(t: Float) = ArrayList<Float>().also { o -> r.draw({ x, y, z, _, _, l, _, _, _, _, _ -> o += listOf(x, y, z, l) }, 1f, 0f, t, 3, PAINT) }
        val a = at(0.2f); at(0.5f); same(a, at(0.2f))
    }
    case("an owned pack is read the same way, and a bad one refused") {
        same(1, Recipe.read("""{"effects":{"mine":[{"shape":"star","count":5}]}}""".toByteArray()).size)
        for (s in listOf("""{"effects":{"a":[]}}""", """{"effects":{"a":[{"shape":"script"}]}}""", """{"effects":{"a":[{"count":120},{"count":120},{"count":120}]}}""")) fails<FormatException>(s) { Recipe.read(s.toByteArray()) }
        fuzz("effects", """{"effects":{"a":[{"shape":"ring","life":[0.1,2],"count":9,"speed":[1,2]}]}}""".toByteArray(), 20_000) { b -> Recipe.read(b).values.forEach { r -> r.draw({ x, y, _, _, _, _, _, _, _, _, _ -> if (!x.isFinite() || !y.isFinite()) throw AssertionError("not a place") }, 0f, 0f, 0.1f, 1, PAINT) } }
    }
    case("never more than two large flashes a second in any part of the picture, whatever is asked for") {
        // The rule allows three. One is left for the estimate being an estimate. (Light that changes at random every frame could still make four; no recipe can ask for that, since all light in it follows a curve.)
        for (seed in 1L..4L) { val r = Random(seed); for (rate in listOf(30, 60, 120)) for (asked in listOf(2, 3, 4, 6, 8, 11, 15)) for (where in listOf(0.5f to 0.3f, 0.2f to 0.7f)) {
            val g = FlashMap(); val v = Array(rate * 12) { k -> val t = k / rate.toDouble(); val a = if ((t * asked) % 1.0 < 0.4) 0.5f + 0.5f * r.nextFloat() else 0.02f; g.clear(); g.add(where.first, where.second, 0.2f, 0.25f, a * 2); g.allow(t); FloatArray(FlashMap.W * FlashMap.H) { g.guess(it) } }
            val at = large(v, rate); val most = at.maxOfOrNull { a -> at.count { it >= a && it < a + 0.999 } } ?: 0; same(true, most <= 2, "$asked a second asked at $rate frames: $most in one second, at ${at.take(9).map { "%.2f".format(it) }}"); same(true, at.size >= 8, "$asked asked: too few let through, ${at.size}")
        } }
        val g = FlashMap(); g.add(0.5f, 0.5f, 0.02f, 0.02f, 3f); near(1.0, g.allow(0.0).toDouble(), 0.0, "sparks pass"); repeat(300) { k -> g.clear(); g.add(0.5f, 0.5f, 0.02f, 0.02f, if (k % 4 < 2) 3f else 0f); near(1.0, g.allow(k / 60.0).toDouble(), 0.0, "sparks pass, however fast") }
    }
}

/** limits: tries the limiter's figures against demands of every speed and place, and shows how many flashes come through at worst, and how few at best. */
fun limitsTool() {
    for (rise in listOf(0.05f, 0.07f)) for (enough in listOf(8, 10, 13)) for ((window, many) in listOf(1.5 to 2, 0.5 to 1, 0.6 to 1, 0.75 to 1, 0.9 to 1)) {
        var worst = 0; var noise = 0; var fewest = 99; var bad = 0; var n = 0
        for (seed in 1L..4L) { val r = Random(seed); for (rate in listOf(30, 60, 120)) for (asked in listOf(2, 3, 4, 6, 8, 11, 15, -1)) for (where in listOf(0.5f to 0.3f, 0.2f to 0.7f)) {
            val g = FlashMap(rise, enough, window, many); val v = Array(rate * 12) { k -> val t = k / rate.toDouble(); val a = if (asked < 0) r.nextFloat() else if ((t * asked) % 1.0 < 0.4) 0.5f + 0.5f * r.nextFloat() else 0.02f; g.clear(); g.add(where.first, where.second, 0.2f, 0.25f, a * 2); g.allow(t); FloatArray(FlashMap.W * FlashMap.H) { g.guess(it) } }
            val at = large(v, rate); val most = at.maxOfOrNull { a -> at.count { it >= a && it < a + 0.999 } } ?: 0; n++; if (asked < 0) noise = maxOf(noise, most) else { worst = maxOf(worst, most); fewest = minOf(fewest, at.size); if (most > 2) bad++ } } }
        println("limits rise %.2f enough %2d %d in %.2f s: worst %d (%d of %d over two), noise %d, fewest %d".format(rise, enough, many, window, worst, bad, n, noise, fewest))
    }
}
