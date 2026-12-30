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
