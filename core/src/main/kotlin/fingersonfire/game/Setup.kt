package fingersonfire.game

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import fingersonfire.chart.fill
import fingersonfire.explore.Strung
import fingersonfire.listen.DelayTest
import fingersonfire.listen.openedTooSlow
import fingersonfire.listen.setLevel
import fingersonfire.ui.CableSetup

/**
 * Setting up the cable: silence, level, strings, delay. Each step is answered by playing, not by reading.
 * The strings are done on the same screen as before a song; [checked] is told when all have been heard in tune.
 */
internal class Setup(private val d: Desk, private val checked: () -> Unit) {
    private val rate = d.rate
    private var step = 0
    private var frames = 0
    private val quiet = ArrayList<FloatArray>()
    private val loud = ArrayList<FloatArray>()
    private var answer: String? = null
    private var good = false
    private var ready = false
    private var strings: TuneUp? = null
    private var test: DelayTest? = null
    private var testFrom = 0L
    private var clicksAt = 0L
    private var tape: ArrayList<FloatArray>? = null

    init { begin() }

    private fun begin() {
        frames = 0; answer = null; good = false; ready = false; tape = null; test = null; strings = null
        if (step == 0) quiet.clear()
        if (step == 1) loud.clear()
        if (step == 2) strings = TuneUp(d, false, null, true, "Cable setup, step 3 of 4", Strung.standard(false))
    }

    fun input(x: FloatArray, n: Int) {
        when (step) {
            0 -> if (frames < SILENT * rate) {
                frames += n
                // The first half second still has the hand arriving.
                if (frames > rate / 2) quiet += x.copyOf(n)
                if (frames >= SILENT * rate) { answer = "Thank you. That is what silence sounds like here."; good = true; ready = true }
            }
            1 -> if (frames < STRUM * rate) {
                if (loud.isNotEmpty() || (0 until n).any { abs(x[it]) > 0.02f }) { frames += n; loud += x.copyOf(n) }
                if (frames >= STRUM * rate) levels()
            }
            2 -> strings?.input(x, n)
            3 -> tape?.let { t -> t += x.copyOf(n); measure(t) }
        }
    }

    private fun join(l: List<FloatArray>) = FloatArray(l.sumOf { it.size }).also { o -> var k = 0; for (a in l) { a.copyInto(o, k); k += a.size } }

    private fun levels() {
        val q = join(quiet)
        val l = join(loud)
        ready = true
        if (openedTooSlow(q, l, rate)) { good = false; answer = "The cable was opened at the wrong speed, so its treble is missing. Unplug its USB end, plug it in again, and try once more."; return }
        val v = setLevel(q, l, rate)
        d.threshold(v.threshold)
        good = v.advice == null
        answer = v.advice ?: "Good and strong. Loudest at ${v.loudDb.roundToInt()} dB, noise at ${v.noiseDb.roundToInt()} dB."
    }

    private fun startTest() {
        val t = DelayTest(rate)
        test = t
        testFrom = d.heard
        clicksAt = d.idle.made + rate / 2
        frames = 0
        tape = ArrayList()
        for (s in t.schedule) d.idle.sound(t.sound, 0.9f, at = clicksAt + (s * rate).toLong())
        answer = "Hold still. The clicks take ${t.schedule.last().roundToInt() + 1} seconds."
        good = true
        ready = false
    }

    private val testLong get() = ((test!!.schedule.last() + 1.3) * rate).toInt()

    private fun measure(t: ArrayList<FloatArray>) {
        val test = test ?: return
        frames = t.sumOf { it.size }
        if (frames < testLong) return
        val o = d.host.output
        val i = d.host.input
        val expected = test.schedule.map { s -> val f = clicksAt + s * rate; (if (i.fitted && o.fitted) i.frameAt(o.nsAt(f)) else f) - testFrom }.toDoubleArray()
        val r = test.measure(join(t), expected)
        tape = null
        ready = true
        good = r.accepted
        if (!r.accepted) { answer = "${r.reason} You can also skip this: the game then learns the delay from your playing."; return }
        d.change(d.settings.copy(guitarMs = r.ms.roundToInt().coerceIn(-100, 250)), "Delay measured with the pickups: ${"%.1f".fill(r.ms)} ms")
        answer = "${"%.1f".fill(r.ms)} ms, from ${r.heard} clicks that agree to within ${"%.2f".fill(max(0.01, r.spreadMs))} ms."
    }

    /** True when it is over. */
    fun frame(): Boolean {
        strings?.let { return tune(it) }
        val s = when (step) {
            0 -> CableSetup.Step("Hands off the strings", "Lay your hand flat on the strings so that nothing sounds. Two seconds are enough.", (frames / (rate * SILENT)).toFloat(), d.level, answer, good, ready)
            1 -> CableSetup.Step("Now strum hard", "All strings, as hard as you ever play, again and again. Turn the guitar's volume all the way up first.", (frames / (rate * STRUM)).toFloat(), d.level, answer, good, ready, if (ready && !good) "Try again" else "Next")
            else -> CableSetup.Step("Measure the delay", "Hold the guitar's pickups against the laptop's speaker, or against a headphone. You will hear 16 clicks.", if (test == null) 0f else frames.toFloat() / testLong, d.level, answer, good, tape == null, if (test == null) "Start" else if (good) "Finish" else "Try again")
        }
        when (CableSetup().draw(d.ui, step, 4, s)) {
            CableSetup.Wish.Back -> return true
            CableSetup.Wish.Skip -> { if (step == 3) return true; step++; begin() }
            CableSetup.Wish.Next -> when {
                step == 3 && (test == null || !good) -> startTest()
                step == 3 -> return true
                step == 1 && !good -> begin()
                else -> { step++; begin() }
            }
            null -> {}
        }
        return false
    }

    /** The step the tuning screen draws. True when the setup is left. */
    private fun tune(t: TuneUp): Boolean {
        val out = t.frame()
        if (t.verified) checked()
        when (out) {
            null -> {}
            TuneUp.Out.Back -> return true
            else -> { step++; begin() }
        }
        return false
    }

    private companion object { const val SILENT = 2.5; const val STRUM = 5.0 }
}
