package fingersonfire.test

import java.util.Random
import kotlin.math.*
import fingersonfire.audio.*
import fingersonfire.chart.Part
import fingersonfire.listen.PluckFinder

private const val RATE = 48_000

class Found(val sure: Int, val weak: Int, val of: Int, val extra: Int, val weakExtra: Int, val errorsMs: List<Double>) {
    private fun off(share: Int) = errorsMs.map { abs(it) }.sorted().let { if (it.isEmpty()) 0.0 else it[it.size * share / 100] }
    val median get() = off(50)
    override fun toString() = "%d sure + %d possible of %d, extra %d sure + %d possible, off by %.1f ms (median), %.1f ms (95 %%)".format(sure, weak, of, extra, weakExtra, off(50), off(95))
}

private fun find(x: FloatArray, truth: List<Double>, threshold: Float = 0.004f, low: Boolean = false): Found {
    val got = LinkedHashMap<Double, Boolean>(); val f = PluckFinder(RATE, low) { at, _, sure -> got[at / RATE.toDouble()] = sure }; f.threshold = threshold
    val b = FloatArray(192); var i = 0
    while (i + 192 <= x.size) { x.copyInto(b, 0, i, i + 192); f.feed(b, 192); i += 192 }
    val left = got.keys.toMutableList(); val e = ArrayList<Double>(); var sure = 0
    for (t in truth) left.minByOrNull { abs(it - t) }?.let { if (abs(it - t) < 0.03) { left -= it; e += (it - t) * 1000; if (got[it]!!) sure++ } }
    return Found(sure, e.size - sure, truth.size, left.count { got[it]!! }, left.count { !got[it]!! }, e)
}

/** Random single notes over the whole neck, with ringing strings, soft and loud. */
private fun singles(seed: Long, n: Int, gap: () -> Double): Pair<List<Pluck>, List<Double>> {
    val r = Random(seed); var t = 0.5
    val p = List(n) { val s = r.nextInt(6); Pluck(t, s, Part.GUITAR[s] + r.nextInt(16) + 0.0, 0.2 + r.nextDouble() * 1.5, 0.3f + 0.7f * r.nextFloat()).also { t += gap() } }
    return p to p.map { it.at }
}

/** Bass lines: steps and leaps over four strings, each note stopping the one before it, with a pick or the softer fingers. */
private fun line(seed: Long, n: Int, gap: Double, fingers: Boolean, again: Boolean = false): Pair<List<Pluck>, List<Double>> {
    val r = Random(seed); val p = List(n) { k -> val s = if (again) k / 16 % 4 else r.nextInt(4); val f = if (again) 5 else r.nextInt(9); Pluck(0.5 + k * gap, s, Part.BASS[s] + f + 0.0, gap * (if (k % 7 == 6) 0.5 else 1.0) + 0.02, 0.5f + 0.5f * r.nextFloat(), soft = fingers) }
    return p to p.map { it.at }
}

private val SHAPES = listOf(listOf(0, 2, 2, 1, 0, 0), listOf(-1, 3, 2, 0, 1, 0), listOf(3, 2, 0, 0, 0, 3), listOf(-1, 0, 2, 2, 1, 0), listOf(5, 7, 7, -1, -1, -1), listOf(-1, -1, 0, 2, 3, 2))

private fun strums(seed: Long, n: Int, gap: Double, change: Int): Pair<List<Pluck>, List<Double>> {
    val r = Random(seed); val p = ArrayList<Pluck>(); val times = ArrayList<Double>()
    repeat(n) { k ->
        val t = 0.5 + k * gap; times += t; val shape = SHAPES[(k / change + seed.toInt()) % SHAPES.size]; val loud = 0.5f + 0.5f * r.nextFloat()
        val strings = shape.indices.filter { shape[it] >= 0 }.let { if (k % 2 == 1) it.reversed() else it }
        strings.forEachIndexed { i, s -> p += Pluck(t + i * 0.007, s, Part.GUITAR[s] + shape[s] + 0.0, 2.0, loud * 0.6f) }
    }
    return p to times
}

val pluckTest = suite("plucks") {
    fun check(name: String, music: Pair<List<Pluck>, List<Double>>, least: Double, extra: Double, thr: Float = 0.004f, low: Boolean = false, wire: GuitarSynth.(FloatArray) -> FloatArray = { cable(it) }) = case(name) {
        val (p, t) = music; val g = GuitarSynth(RATE, 9)
        val f = find(g.wire(g.render(p, t.last() + 2)), t, thr, low); println("        $name: $f")
        same(true, f.sure + f.weak >= least * f.of, "found ${f.sure + f.weak} of ${f.of}"); same(true, f.extra <= extra * f.of, "extra ${f.extra}")
        // Fingers leave a low string without a click: the moment itself is softer.
        near(0.0, f.median, if ("fingers" in name) 6.0 else 4.0, "median error ms")
    }
    val r = Random(77)
    check("single notes, unhurried", singles(1, 300) { 0.25 + r.nextDouble() * 0.5 }, 0.98, 0.02)
    check("sixteenths at 140, evenly picked", singles(2, 300) { 60 / 140.0 / 4 }.let { (p, t) -> p.map { Pluck(it.at, it.string, it.pitch, 0.13, 0.65f + it.loud * 0.35f) } to t }, 0.97, 0.02)
    // Harder than playing is: every string left ringing, loudness at random. The note checker makes up for what is lost here.
    check("sixteenths at 140, uneven and ringing", singles(2, 300) { 60 / 140.0 / 4 }, 0.85, 0.02)
    check("strums over a ringing chord", strums(1, 200, 0.22, 8), 0.95, 0.03)
    check("strums changing chord each time", strums(2, 200, 0.4, 1), 0.98, 0.03)
    check("quiet input, hum at 50 Hz", singles(3, 200) { 0.3 }, 0.97, 0.02, 0.0015f) { cable(it, gain = 0.06f, humHz = 50.0) }
    for ((name, fingers) in listOf("with a pick" to false, "with fingers" to true)) {
        check("bass $name, eighths at 100", line(5, 200, 0.3, fingers), 0.97, 0.03, low = true)
        check("bass $name, the same note again and again at 140", line(6, 200, 60 / 140.0 / 2, fingers, true), 0.97, 0.03, low = true)
        check("bass $name, sixteenths at 105", line(7, 200, 60 / 105.0 / 4, fingers), 0.93, 0.04, low = true)
        check("bass $name, long notes", line(8, 40, 2.4, fingers), 0.98, 0.05, low = true)
    }
    check("driven into clipping", strums(3, 200, 0.3, 4), 0.95, 0.03) { cable(it, gain = 4f) }
    case("hands off the strings: a minute of hum and hiss gives no plucks") {
        val f = find(GuitarSynth(RATE, 4).cable(FloatArray(60 * RATE), humDb = -60.0, hissDb = -66.0), emptyList()); same(0, f.extra + f.weakExtra)
    }
    case("chords left to ring: no sure plucks after each strum, few possible ones") {
        val (p, t) = strums(4, 20, 3.0, 1); val g = GuitarSynth(RATE, 5)
        val f = find(g.cable(g.render(p.map { Pluck(it.at, it.string, it.pitch, 2.9, it.loud) }, 62.0)), t); println("        chords left to ring, one minute: $f")
        same(20, f.sure); same(true, f.extra <= 1, "sure ones made up: ${f.extra}"); same(true, f.weakExtra <= 12, "possible ones made up: ${f.weakExtra}")
    }
}

/** pluck: shows each detector's hits and errors on the test music. */
fun pluckTool() {
    val r = Random(77)
    val sets = listOf("slow" to singles(1, 300) { 0.25 + r.nextDouble() * 0.5 }, "fast" to singles(2, 300) { 60 / 140.0 / 4 },
        "ringing" to strums(1, 200, 0.22, 8), "changing" to strums(2, 200, 0.4, 1))
    for ((name, m) in sets) {
        val (p, truth) = m; val g = GuitarSynth(RATE, 9); val x = g.cable(g.render(p, truth.last() + 2))
        val got = ArrayList<Pair<Double, Char>>(); lateinit var f: PluckFinder
        f = PluckFinder(RATE) { at, _, _ -> got += at / RATE.toDouble() to f.foundBy }
        val b = FloatArray(192); var i = 0; while (i + 192 <= x.size) { x.copyInto(b, 0, i, i + 192); f.feed(b, 192); i += 192 }
        println("== $name")
        for (by in "LTFW") {
            val e = got.filter { it.second == by }.map { (t, _) -> truth.minByOrNull { abs(it - t) }!!.let { (t - it) * 1000 } }.sorted()
            if (e.isNotEmpty()) println("  $by: ${e.size}, ms off at 5/25/50/75/95 %%: %s".format(listOf(5, 25, 50, 75, 95).joinToString { "%.1f".format(e[e.size * it / 100]) }))
        }
        val lost = truth.filter { t -> got.none { abs(it.first - t) < 0.03 } }
        println("  lost ${lost.size}: " + lost.take(6).joinToString { t -> "%.3f (nearest %+.0f ms)".format(t, (got.minByOrNull { abs(it.first - t) }!!.first - t) * 1000) })
        println("  first: " + truth.take(5).joinToString { t -> "%.3f[".format(t) + got.filter { it.first > t - 0.05 && it.first < t + 0.17 }.joinToString(" ") { "${it.second}%+.0f".format((it.first - t) * 1000) } + "]" })
    }
}

/** bass: where phantom plucks fall in the bass part of the song that comes with the game. */
fun bassTool() {
    val p = fingersonfire.game.NightDrive.parts()[2]; val rate = 48_000; val sim = SimPlayer(3); val plucks = sim.plucks(p, 0.0, 40.0, 1.0, 1.0); val g = GuitarSynth(rate, 3); val x = g.cable(g.render(plucks, 42.0), 0.35f)
    val found = ArrayList<Triple<Double, Float, Boolean>>(); val f = PluckFinder(rate, true) { at, level, sure -> found += Triple(at / rate.toDouble(), level, sure) }; val b = FloatArray(192); var i = 0; while (i + 192 <= x.size) { x.copyInto(b, 0, i, i + 192); f.feed(b, 192); i += 192 }
    for (sure in listOf(true, false)) { val s = found.filter { it.third == sure }; val near = s.map { q -> plucks.minByOrNull { abs(it.at - q.first) }!!.let { q.first - it.at } }; println("${if (sure) "sure" else "possible"}: ${s.size}, near a pluck ${near.count { abs(it) < 0.03 }} of ${plucks.size}")
        val ends = plucks.mapIndexed { k, q -> min(q.at + q.ring, plucks.drop(k + 1).firstOrNull { it.string == q.string }?.at ?: 1e9) }
        s.filterIndexed { k, _ -> abs(near[k]) >= 0.03 }.take(14).forEach { q -> val k = plucks.indexOfLast { it.at <= q.first }; println("   %.3f: %3.0f ms after pluck %d (string %d, pitch %.0f, ring %.2f), %4.0f ms from the nearest end of a note, level %.4f".format(q.first, (q.first - plucks[k].at) * 1000, k, plucks[k].string, plucks[k].pitch, plucks[k].ring, (q.first - ends.minByOrNull { abs(it - q.first) }!!) * 1000, q.second)) } }
}

/** loose: the bass notes that are credited far from their time, and what lies about them. */
fun looseTool() {
    val p = fingersonfire.game.NightDrive.parts()[2]; val v = SimPlayer(3).play(p)
    for (r in v.results.filter { it.grade in setOf(fingersonfire.rules.Grade.LOOSE, fingersonfire.rules.Grade.WRONG) }.take(24)) { val k = r.strike; println("strike %d %s off %s instead %s: ".format(k, r.grade, r.offMs?.let { "%.0f".format(it) }, r.instead) + (k - 2..k + 1).mapNotNull { i -> p.strikes.getOrNull(i)?.let { "%+.0f ms s%d f%d(%d)%s".format((it.time - p.strikes[k].time) * 1000, it.notes[0].string, it.notes[0].fret, p.pitch(it.notes[0]), if (it.notes[0].sustain > 0) " held %.2f".format(it.notes[0].sustain) else "") } }.joinToString("  ")) }
}

/** novelty: how far a bass's wave departs from its last swing, at plucks and elsewhere. */
fun noveltyTool() {
    val by = 8; val r = RATE / by
    for ((name, m) in listOf("pick, again" to line(6, 200, 60 / 140.0 / 2, false, true), "pick, 16ths" to line(7, 200, 60 / 105.0 / 4, false), "fingers, 16ths" to line(7, 200, 60 / 105.0 / 4, true), "long" to line(8, 40, 2.4, false))) {
        val (p, t) = m; val g = GuitarSynth(RATE, 9); val x = g.cable(g.render(p, t.last() + 2)); val y = FloatArray(x.size / by) { i -> var s = 0f; for (k in 0 until by) s += x[i * by + k]; s / by }
        for (win in listOf(0.012, 0.02, 0.03)) {
            val w = (win * r).toInt(); val lo = (0.006 * r).toInt(); val hi = (0.030 * r).toInt(); val at = ArrayList<Pair<Double, Double>>(); var e = w + hi
            while (e < y.size) { var yy = 1e-7; for (i in e - w until e) yy += y[i] * y[i]; var best = 0.0; for (lag in lo..hi) { var xy = 0.0; var xx = 1e-7; for (i in e - w until e) { xy += y[i] * y[i - lag]; xx += y[i - lag] * y[i - lag] }; if (xy > 0) best = max(best, xy * xy / xx / yy) }; at += e.toDouble() / r to 1 - best; e += r / 375 }
            val atPluck = p.indices.drop(1).map { k -> at.filter { it.first > p[k].at && it.first < p[k].at + win + 0.01 }.maxOf { it.second } }.sorted(); val else1 = at.filter { (s, _) -> p.none { s > it.at - 0.004 && s < it.at + win + 0.03 || abs(s - it.at - it.ring) < win + 0.03 } && s < t.last() }.map { it.second }.sorted()
            fun q(l: List<Double>, z: Double) = if (l.isEmpty()) 0.0 else l[((l.size - 1) * z).toInt()]
            println("%-15s window %.0f ms: at plucks 2/10/50 %%: %.3f %.3f %.3f   elsewhere 50/90/99/100 %%: %.3f %.3f %.3f %.3f".format(name, win * 1000, q(atPluck, .02), q(atPluck, .1), q(atPluck, .5), q(else1, .5), q(else1, .9), q(else1, .99), q(else1, 1.0)))
        }
    }
}
