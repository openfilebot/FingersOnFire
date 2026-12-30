package fingersonfire.listen

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import fingersonfire.audio.midiHz

/** Which string is sounding and how far it is from its note, in hundredths of a half step. */
class Tuned(val string: Int, val cents: Double, val hz: Double)

/**
 * Tells how far a ringing string is from its note. It first finds how often the wave repeats, which says which
 * string it is, and then measures the lowest three overtones exactly, which says how far off it is.
 *
 * A cable hums at 50 or 60 Hz and their multiples, and 60 Hz is very nearly a low B: so what the input sounds like
 * when nobody plays is kept, and no tone counts that does not stand well above it.
 */
class Tuner(private val rate: Int, private val opens: List<Double>) {
    /** The one string that is meant, whatever its note is now; -1 to find out which one sounds. */
    var only = -1
        set(s) { field = s; now = null }

    private val tape = Tape(rate, 1.5)
    private val step = max(1, rate / 8000)
    private val n = (WINDOW * rate).toInt()
    private val x = FloatArray(n)
    private var next = 0L
    private val still = FloatArray(n)
    private var floor = Double.MAX_VALUE

    /** How loud it is, by the last reading. */
    var level = 0.0
        private set

    /** What sounds now; null when nothing clear does. */
    var now: Tuned? = null
        private set

    fun input(s: FloatArray, count: Int) {
        tape.write(s, count)
        if (tape.end >= next && tape.end >= n) { next = tape.end + rate / 20; now = measure() }
    }

    private fun measure(): Tuned? {
        if (!tape.read(tape.end - n, n, x)) return null
        var sum = 0.0
        for (v in x) sum += v * v
        val loud = sqrt(sum / n)
        level = loud
        // The quietest of late is what the cable sounds like by itself.
        if (floor < Double.MAX_VALUE) floor *= 1.0015
        if (loud < min(floor, STILL)) { floor = loud; x.copyInto(still) }
        if (loud < QUIET || floor < Double.MAX_VALUE && loud < 2.5 * floor) return null
        val rough = period() ?: return null
        val string = if (only >= 0) only else opens.indices.minByOrNull { abs(cents(rough, midiHz(opens[it]))) } ?: return null
        val target = midiHz(opens[string])
        if (abs(cents(rough, target)) > if (only >= 0) 1500.0 else FAR) return null
        var weight = 0.0
        var hz = 0.0
        var first = false
        var most = 0.0
        for (k in 1..3) {
            val (f, size) = peak(rough * k) ?: continue
            if (floor < Double.MAX_VALUE && size < ABOVE * at(f, still)) continue
            weight += size
            hz += size * f / k
            if (k == 1) first = true
            most = max(most, size)
        }
        // Its own note alone will do. One overtone alone will not: that is another string's own note, over the hum.
        if (weight == 0.0 || !first && weight - most < 0.1 * weight) return null
        return Tuned(string, cents(hz / weight, target), hz / weight)
    }

    private fun cents(a: Double, b: Double) = 1200 * log2(a / b)

    /** How often the wave repeats, in Hz: the first shift at which it is almost itself again. */
    private fun period(): Double? {
        // A quarter of the detail is plenty for this, and sixteen times quicker.
        val m = n / step
        val y = FloatArray(m) { i -> var s = 0f; for (k in 0 until step) s += x[i * step + k]; s / step }
        val r = rate.toDouble() / step
        val lo = (r / 400).toInt()
        val hi = min(m / 2, (r / 24).toInt())
        val d = DoubleArray(hi + 1)
        var total = 0.0
        val same = DoubleArray(hi + 1) { 1.0 }
        for (lag in 1..hi) {
            var s = 0.0
            for (i in 0 until m - hi) { val e = y[i] - y[i + lag]; s += e * e }
            d[lag] = s
            total += s
            same[lag] = if (total > 0) s * lag / total else 1.0
        }
        var at = (lo..hi).firstOrNull { same[it] < 0.12 } ?: (lo..hi).minByOrNull { same[it] }!!.takeIf { same[it] < 0.3 } ?: return null
        while (at + 1 <= hi && same[at + 1] < same[at]) at++
        if (at <= 1 || at >= hi) return null
        val a = same[at - 1]; val b = same[at]; val c = same[at + 1]
        val bend = a - 2 * b + c
        return r / (at + if (bend > 0) (a - c) / (2 * bend) else 0.0)
    }

    /** The exact place and size of a tone near [hz]. */
    private fun peak(hz: Double): Pair<Double, Double>? {
        if (hz > rate * 0.4) return null
        val gap = 0.6 / WINDOW
        var f = hz
        var size = 0.0
        repeat(3) {
            val a = ln(at(f - gap) + 1e-12); val b = ln(at(f) + 1e-12); val c = ln(at(f + gap) + 1e-12)
            val bend = a - 2 * b + c
            if (bend >= 0) return null
            f += ((a - c) / (2 * bend) * gap).coerceIn(-gap, gap)
            size = b
        }
        return if (abs(cents(f, hz)) < 60) f to kotlin.math.exp(size) else null
    }

    private fun at(hz: Double, x: FloatArray = this.x): Double {
        val w = 2 * PI * hz / rate
        val rc = cos(w); val rs = sin(w)
        val hc = cos(2 * PI / n); val hs = sin(2 * PI / n)
        var c = 1.0; var s = 0.0; var h = 1.0; var g = 0.0; var re = 0.0; var im = 0.0
        for (v in x) {
            val y = v * (0.5 - 0.5 * h)
            re += y * c; im += y * s
            val t = c * rc - s * rs; s = c * rs + s * rc; c = t
            val u = h * hc - g * hs; g = h * hs + g * hc; h = u
        }
        return sqrt(re * re + im * im) / n
    }

    private companion object {
        const val WINDOW = 0.30
        const val QUIET = 0.0025
        /** Louder than this, it is not silence but somebody playing. */
        const val STILL = 0.008
        /** How many times stronger than in silence a tone must be, to be measured to a cent. */
        const val ABOVE = 20.0
        /** Beyond this no string is meant. */
        const val FAR = 260.0
    }
}
