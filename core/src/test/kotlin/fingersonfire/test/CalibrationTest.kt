package fingersonfire.test

import java.util.Random
import kotlin.math.*
import fingersonfire.audio.*
import fingersonfire.listen.*

private const val RATE = 48_000

/** Chirps as a pickup hears them: delayed, the field's rate of change, and with the input's clock off by [ppm]. */
private fun pickup(test: DelayTest, delayMs: Double, ppm: Double, gain: Float, seed: Long): Pair<FloatArray, DoubleArray> {
    val at = test.schedule.map { (it + 0.5) * RATE * (1 + ppm * 1e-6) }.toDoubleArray()
    val x = FloatArray((at.last() + RATE).toInt()); val s = test.sound
    for (a in at) { val from = a + delayMs / 1000 * RATE; val base = floor(from).toInt(); val f = (from - base).toFloat()
        val v = { k: Int -> s.getOrElse(k) { 0f } }
        for (i in 1..s.size) { val now = v(i) * (1 - f) + v(i - 1) * f; val was = v(i - 1) * (1 - f) + v(i - 2) * f; x[base + i] += (now - was) * 2 } }
    return GuitarSynth(RATE, seed).cable(x, gain, humDb = -58.0, hissDb = -72.0) to at
}

/** The 16 kHz fault: everything above 8 kHz gone, then filled back in to 48 kHz. */
private fun fault(x: FloatArray): FloatArray {
    val p = Pcm(RATE, ShortArray(x.size * 2) { (x[it / 2] * 32767).roundToInt().toShort() }).at(16_000).at(RATE)
    return FloatArray(p.frames) { p.data[2 * it] / 32768f }
}

val calibrationTest = suite("calibration") {
    val test = DelayTest(RATE)
    case("pickup held to the speaker: the delay to within 0.1 ms (gate: 0.5 ms)") {
        for ((k, ms) in listOf(12.3, 37.77, 88.4, 210.0).withIndex()) for (gain in listOf(0.3f, 0.02f)) {
            val (x, at) = pickup(test, ms, 120.0 - 80 * k, gain, k + 1L); val d = test.measure(x, at)
            same(true, d.accepted, "$ms ms at gain $gain: ${d.heard} heard, ${d.reason}"); near(ms, d.ms, 0.1, "delay at gain $gain"); near(0.0, d.spreadMs, 0.1, "spread")
        }
    }
    case("no pickup near the speaker, or someone playing instead: refused, with a reason") {
        val (x, at) = pickup(test, 40.0, 0.0, 0f, 5)
        test.measure(x, at).let { same(false, it.accepted); same(true, it.reason!!.startsWith("No clicks")) }
        val r = Random(6); val g = GuitarSynth(RATE, 6)
        val y = g.cable(g.render(List(40) { Pluck(0.3 + it * 0.17, r.nextInt(6), 40.0 + r.nextInt(30), 0.5) }, x.size / RATE.toDouble()))
        same(false, test.measure(y, at).accepted, "playing over it")
    }
    case("taps: matched by the distance most agree on, among other sounds") {
        val r = Random(7); val taps = DoubleArray(20) { (1 + it * 0.4) * RATE }
        val sounds = taps.flatMap { t -> listOf(t + 0.0231 * RATE + r.nextGaussian() * 20, t + (0.06 + 0.05 * r.nextDouble()) * RATE, t - 0.1 * r.nextDouble() * RATE) }.shuffled(r).toDoubleArray()
        matchTaps(taps, sounds, RATE).let { same(true, it.accepted); near(23.1, it.ms, 0.5) }
        same(false, matchTaps(taps, DoubleArray(20) { r.nextDouble() * 9 * RATE }, RATE).accepted, "sounds at random")
    }
    fun strums(gain: Float, hum: Double = -72.0) = GuitarSynth(RATE, 8).let { g -> g.cable(FloatArray(2 * RATE), 1f, hum) to
        g.cable(g.render((0 until 12).flatMap { k -> listOf(40, 47, 52, 56, 59, 64).mapIndexed { s, p -> Pluck(k * 0.33 + s * 0.005, s, p.toDouble(), 0.5) } }, 4.0), gain, hum) }
    case("level: a line between the noise and soft playing, and advice when it is needed") {
        fun full(g: Float) = strums(g).second.count { abs(it) >= 0.999f }
        println("        samples at full scale: ${full(0.3f)} at gain 0.3, ${full(0.12f)} at gain 0.12")
        val (q, l) = strums(0.12f); val v = setLevel(q, l, RATE); same(null, v.advice)
        same(true, 20 * log10(v.threshold) > v.noiseDb + 9.9 && 20 * log10(v.threshold) < v.loudDb - 15, "threshold ${20 * log10(v.threshold)} dB, noise ${v.noiseDb}, loud ${v.loudDb}")
        same(true, strums(6f).let { (a, b) -> setLevel(a, b, RATE) }.advice!!.startsWith("The loudest")); same(true, strums(0f).let { (a, b) -> setLevel(a, b, RATE) }.advice!!.startsWith("Nothing"))
        same(true, strums(0.12f, -40.0).let { (a, b) -> setLevel(a, b, RATE) }.advice!!.startsWith("There is a lot of noise"))
    }
    case("the 16 kHz fault is found, and a sound cable is not accused") {
        for (gain in listOf(0.05f, 0.3f, 0.8f)) { val (q, l) = strums(gain); same(false, openedTooSlow(q, l, RATE), "sound cable at $gain"); same(true, openedTooSlow(fault(q), fault(l), RATE), "fault at $gain") }
    }
    case("learning from play: slow to change, and never on one odd run") {
        val r = Random(9)
        fun run(song: String, ms: Double, n: Int = 80, wide: Double = 25.0, used: Double = 0.0) = TimedRun(song, List(n) { ms + r.nextGaussian() * wide }, used)
        same(null, LearnedOffset.decide(listOf(run("a", 5.0)), 0.0), "too small"); same(null, LearnedOffset.decide(listOf(run("a", 22.0)), 0.0), "one song, small")
        near(45.0, LearnedOffset.decide(listOf(run("a", 45.0)), 0.0)!!, 9.0, "one song, clearly off"); near(22.0, LearnedOffset.decide(listOf(run("a", 22.0), run("b", 23.0)), 0.0)!!, 7.0, "two songs agree")
        same(null, LearnedOffset.decide(listOf(run("a", 60.0, n = 12)), 0.0), "too few notes"); same(null, LearnedOffset.decide(listOf(run("a", 60.0, wide = 120.0)), 0.0), "too scattered")
        same(null, LearnedOffset.decide(listOf(run("a", 1.0), run("b", -2.0), run("odd chart", 80.0)), 0.0), "one song out of step"); same(null, LearnedOffset.decide(listOf(run("a", 1.0, used = 40.0), run("b", -1.0, used = 40.0)), 40.0), "already right")
    }
}
