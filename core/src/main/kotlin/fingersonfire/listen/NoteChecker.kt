package fingersonfire.listen

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt
import fingersonfire.audio.Fft
import fingersonfire.audio.midiHz

/**
 * What should sound at a strike. [repeats] are pitches that were already sounding because they were just
 * played: for those a rise cannot be asked for. [bends] is how many half steps each pitch may climb.
 */
class Expected(val pitches: IntArray, val repeats: Set<Int> = emptySet(), val bends: IntArray = IntArray(pitches.size))

/** What was heard. [struck] says it for each expected pitch. */
class Heard(
    val ok: Boolean,
    val struck: BooleanArray,
    /** For a wrong single note: the pitch played instead, when it is clear. */
    val instead: Int?,
    /** How far the note is from its pitch, in hundredths of a half step. */
    val cents: Double,
    /** The share of the new sound that the expected notes account for. */
    val explained: Double,
)

/**
 * Checks a struck note or chord against what the chart expects.
 *
 * The question is not "which notes are these?" but "are these the ones?", which can be answered well from
 * a tenth of a second. The sound after the pluck is compared with the sound before it, and only what grew
 * counts, so a string still ringing from earlier is neither credited nor held against the player. Then:
 * do the expected notes account for the new sound; is each of them there on a frequency no other expected
 * note could have made; and do they fit better than the same shape a fret or two away?
 *
 * The rule of comparing growth with growth comes from Rocksmith Audio Bridge (MIT), and needing about half
 * of a chord's notes from quickRS (MIT).
 *
 * A bass is [low]: its overtones lie as close as 37 Hz, and only a longer look tells them apart.
 */
class NoteChecker(private val rate: Int, private val low: Boolean = false) {
    private class Peak(val hz: Double, val size: Float, val before: Float)

    private val n = ((if (low) 0.130 else 0.085) * rate).roundToInt()
    private val harmonics = if (low) 14 else 10
    private val size = 16384
    private val hzPerBin = rate.toDouble() / size
    private val fft = Fft(size)
    private val window = FloatArray(n) { (0.5 - 0.5 * cos(2 * PI * (it + 0.5) / n)).toFloat() }
    private val sound = FloatArray(n)
    private val re = FloatArray(size)
    private val im = FloatArray(size)
    private val after = FloatArray(size / 2)
    private val before = FloatArray(size / 2)
    private val sorted = FloatArray(size / 2)
    private val perHarmonic = DoubleArray(harmonics + 1)

    /** How long after a pluck its sound has to be in before [check] can answer, in frames. */
    val needed: Int = (SKIP * rate).toInt() + n

    /** The guitar's own tuning against the chart's, in hundredths of a half step. */
    var tuning = 0.0

    /** The answer for a pluck at [frame], or null when its sound is not in. */
    fun check(tape: Tape, frame: Long, want: Expected): Heard? {
        if (!spectrum(tape, frame + (SKIP * rate).toLong(), after) || !spectrum(tape, frame - n - rate / 300, before)) return null
        val highest = midiHz((want.pitches.maxOrNull() ?: 60) + (want.bends.maxOrNull() ?: 0) + 0.0)
        val top = if (low) max(500.0, (harmonics + 0.5) * highest) else max(1500.0, 2.3 * highest)
        val peaks = peaks(top)
        var best = judge(peaks, want.pitches, want.repeats)
        // A bent note may be caught anywhere on its way up.
        for (k in 1..(want.bends.maxOrNull() ?: 0)) {
            if (best.ok) break
            val b = judge(peaks, IntArray(want.pitches.size) { want.pitches[it] + min(k, want.bends[it]) }, want.repeats)
            if (b.ok || b.explained > best.explained) best = b
        }
        if (best.ok || want.pitches.size != 1) return best
        // The same wrong note again hardly grows: then everything that sounds is asked.
        return Heard(false, best.struck, instead(peaks) ?: instead(peaks, true), best.cents, best.explained)
    }

    /** The clearest single pitch that has just begun, or null. For playing freely. */
    fun hear(tape: Tape, frame: Long): Int? {
        if (!spectrum(tape, frame + (SKIP * rate).toLong(), after) || !spectrum(tape, frame - n - rate / 300, before)) return null
        return instead(peaks(if (low) 900.0 else 3000.0))
    }

    /**
     * Every pitch that has just begun, lowest first. Without a chart to compare with this is a harder question
     * than [check]: the clearest note is found, its share of the sound taken away, and the rest asked again.
     */
    fun hearAll(tape: Tape, frame: Long): List<Int> {
        if (!spectrum(tape, frame + (SKIP * rate).toLong(), after) || !spectrum(tape, frame - n - rate / 300, before)) return emptyList()
        val peaks = peaks(if (low) 900.0 else 2200.0)
        var left = DoubleArray(peaks.size) { weight(peaks[it], NONE) }
        // The same thing again hardly grows: then all that sounds is asked.
        if (left.sum() < 0.25 * peaks.sumOf { it.size.toDouble() }) left = DoubleArray(peaks.size) { peaks[it].size.toDouble() }
        val all = left.sum()
        val out = ArrayList<Int>()
        while (out.size < 6 && all > 0 && left.sum() > 0.10 * all) {
            var best = 0.0
            var pitch = -1
            for (m in if (low) 26..67 else 38..88) {
                if (m in out || !own(peaks, left, hz(m))) continue
                var s = 0.0
                for (i in peaks.indices) { val h = harmonic(peaks[i].hz, hz(m)); if (h > 0) s += left[i] / (1 + 0.12 * (h - 1)) }
                // A note needs something at its own first or second harmonic.
                if (peaks.indices.none { harmonic(peaks[it].hz, hz(m)) in 1..2 && left[it] > 0.03 * all }) continue
                if (out.any { !standsOut(peaks, hz(m), hz(it)) }) continue
                if (s > best) { best = s; pitch = m }
            }
            if (pitch < 0 || best < 0.07 * all) break
            out += pitch
            for (i in peaks.indices) { val h = harmonic(peaks[i].hz, hz(pitch)); if (h > 0) left[i] *= if (h == 1) 0.0 else 0.25 }
        }
        return out.sorted()
    }

    /**
     * Whether a note at [f] is more than a harmonic of the lower note at [f0]: then its peak rises well above
     * those of that note's harmonics on either side.
     */
    private fun standsOut(peaks: List<Peak>, f: Double, f0: Double): Boolean {
        val h = harmonic(f, f0)
        if (h < 2) return true
        fun size(k: Int) = peaks.filter { harmonic(it.hz, f0) == k }.maxOfOrNull { it.size } ?: 0f
        return size(h) > 2.2f * max(size(h - 1), size(h + 1))
    }

    private fun spectrum(tape: Tape, from: Long, into: FloatArray): Boolean {
        if (!tape.read(from, n, sound)) return false
        re.fill(0f)
        im.fill(0f)
        for (i in 0 until n) re[i] = sound[i] * window[i]
        fft.forward(re, im)
        for (k in into.indices) into[k] = sqrt(re[k] * re[k] + im[k] * im[k])
        return true
    }

    private fun peaks(top: Double): List<Peak> {
        val lo = ((if (low) 34 else 62) / hzPerBin).toInt()
        val hi = min(size / 2 - 4, (top / hzPerBin).toInt())
        var loudest = 0f
        for (k in lo..hi) loudest = max(loudest, after[k])
        after.copyInto(sorted, 0, lo, hi)
        sorted.sort(0, hi - lo)
        val least = max(0.05f * loudest, 5 * sorted[(hi - lo) / 2])
        val out = ArrayList<Peak>()
        for (k in lo..hi) {
            val a = after[k]
            if (a < least || a <= after[k - 1] || a < after[k + 1]) continue
            val x = ln(after[k - 1] + 1e-9f)
            val y = ln(a + 1e-9f)
            val z = ln(after[k + 1] + 1e-9f)
            val bend = x - 2 * y + z
            val shift = if (bend < 0) (0.5f * (x - z) / bend).coerceIn(-0.5f, 0.5f) else 0f
            var was = 0f
            for (j in k - 3..k + 3) was = max(was, before[j])
            out += Peak((k + shift) * hzPerBin, a, was)
        }
        return out.sortedByDescending { it.size }.take(24)
    }

    private fun hz(pitch: Int) = midiHz(pitch + tuning / 100)

    /** Which harmonic of [f0] a frequency is, or 0. */
    private fun harmonic(hz: Double, f0: Double): Int {
        val h = (hz / f0).roundToInt()
        return if (h in 1..harmonics && abs(cents(hz, h * f0)) <= TOLERANCE) h else 0
    }

    private fun cents(a: Double, b: Double) = 1200 * ln(a / b) / ln(2.0)

    /** How much a peak counts: fully when it grew at the pluck, or belongs to a note that was struck again. */
    private fun weight(p: Peak, again: DoubleArray): Double {
        if (p.size >= GREW * p.before) return p.size.toDouble()
        return if (again.any { harmonic(p.hz, it) > 0 }) p.size.toDouble() else 0.0
    }

    private fun judge(peaks: List<Peak>, pitches: IntArray, repeats: Set<Int>): Heard {
        val again = pitches.filter { it in repeats }.map { hz(it) }.toDoubleArray()
        val weights = DoubleArray(peaks.size) { weight(peaks[it], again) }
        val total = weights.sum()
        val none = BooleanArray(pitches.size)
        if (total <= 0) return Heard(false, none, null, 0.0, 0.0)
        val share = explained(peaks, weights, total, pitches, 0)
        val struck = BooleanArray(pitches.size)
        var countable = 0
        var there = 0
        for (t in pitches.indices) {
            when (present(peaks, weights, pitches, t)) {
                true -> { struck[t] = true; countable++; there++ }
                false -> countable++
                null -> struck[t] = true // an octave double: it cannot be told from its partner
            }
        }
        val need = if (countable <= 2) countable else max(2, (countable + 1) / 2)
        var ok = share >= EXPLAINED && there >= max(1, need)
        if (ok && pitches.size == 1) ok = own(peaks, weights, hz(pitches[0]))
        if (ok) for (d in SHIFTS) if (explained(peaks, weights, total, pitches, d) > share + 0.02) ok = false
        return Heard(ok, struck, null, offset(peaks, weights, pitches), share)
    }

    private fun explained(peaks: List<Peak>, weights: DoubleArray, total: Double, pitches: IntArray, shift: Int): Double {
        var sum = 0.0
        for (i in peaks.indices) if (weights[i] > 0 && pitches.any { harmonic(peaks[i].hz, hz(it + shift)) > 0 }) sum += weights[i]
        return sum / total
    }

    /** Whether a pitch sounds, judged where no other expected pitch has a harmonic. Null when there is no such place. */
    private fun present(peaks: List<Peak>, weights: DoubleArray, pitches: IntArray, t: Int): Boolean? {
        val f0 = hz(pitches[t])
        val loudest = weights.max()
        var place = false
        for (h in 1..6) {
            val f = h * f0
            val shared = pitches.indices.any { o -> o != t && (1..harmonics).any { k -> abs(cents(f, k * hz(pitches[o]))) < 45 } }
            if (shared) continue
            place = true
            for (i in peaks.indices) if (weights[i] >= 0.06 * loudest && abs(cents(peaks[i].hz, f)) <= TOLERANCE) return true
        }
        return if (place) false else null
    }

    /**
     * Whether the sound is this note's own. A higher note's harmonics can all fall on every second, third or
     * fifth harmonic of this one; then this one is not there.
     */
    private fun own(peaks: List<Peak>, weights: DoubleArray, f0: Double): Boolean {
        var all = 0.0
        perHarmonic.fill(0.0)
        for (i in peaks.indices) {
            val h = harmonic(peaks[i].hz, f0)
            perHarmonic[h] += weights[i]
            if (h > 0) all += weights[i]
        }
        if (all <= 0) return false
        for (k in 2..harmonics) {
            var others = 0.0
            for (h in 1..harmonics) if (h % k != 0) others += perHarmonic[h]
            if (others < 0.12 * all) return false
        }
        return true
    }

    private fun instead(peaks: List<Peak>, all: Boolean = false): Int? {
        val weights = DoubleArray(peaks.size) { if (all) peaks[it].size.toDouble() else weight(peaks[it], NONE) }
        val total = weights.sum()
        if (total <= 0) return null
        var best = 0.0
        var pitch: Int? = null
        for (m in 23..92) {
            if (!own(peaks, weights, hz(m))) continue
            val s = explained(peaks, weights, total, intArrayOf(m), 0)
            if (s > best + 0.01) { best = s; pitch = m }
        }
        return if (best >= EXPLAINED) pitch else null
    }

    private fun offset(peaks: List<Peak>, weights: DoubleArray, pitches: IntArray): Double {
        var sum = 0.0
        var w = 0.0
        for (i in peaks.indices) for (p in pitches) {
            val h = harmonic(peaks[i].hz, hz(p))
            if (h in 1..5) { sum += weights[i] * cents(peaks[i].hz, h * hz(p)); w += weights[i]; break }
        }
        return if (w > 0) sum / w else 0.0
    }

    private companion object {
        /** The pick's own noise is over by then. */
        const val SKIP = 0.010

        const val TOLERANCE = 38.0
        const val GREW = 1.25f
        const val EXPLAINED = 0.72
        val SHIFTS = intArrayOf(-2, -1, 1, 2)
        val NONE = DoubleArray(0)
    }
}
