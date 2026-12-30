package fingersonfire.listen

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import fingersonfire.audio.Fft

internal fun median(v: List<Double>): Double = v.sorted().let { if (it.isEmpty()) 0.0 else if (it.size % 2 == 1) it[it.size / 2] else (it[it.size / 2 - 1] + it[it.size / 2]) / 2 }

/** The usual spread of values about [centre], ignoring wild ones (1.4826 times the median distance). */
internal fun spread(v: List<Double>, centre: Double) = 1.4826 * median(v.map { abs(it - centre) })

/** The answer of a delay test. [reason] says in words why it was not accepted. */
class Delay(val accepted: Boolean, val ms: Double, val spreadMs: Double, val heard: Int, val played: Int, val reason: String?)

/**
 * Measures the time from the output to an input: chirps are played, and looked for in what comes in.
 *
 * With the guitar's pickup held to a speaker this is the exact offset for a guitar on the Real Tone Cable.
 * A pickup senses how fast the field changes, which turns the phase of the sound, so chirps are matched by
 * their envelope and not their shape. The microphone uses the same test.
 */
class DelayTest(private val rate: Int) {
    private val length = (0.006 * rate).toInt()
    private val inPhase = chirp(0.0)
    private val quadrature = chirp(PI / 2)

    /** The sound to play. */
    val sound: FloatArray get() = inPhase

    /** When to play each chirp, in seconds from the first. Uneven, so that none can be taken for another. */
    val schedule: DoubleArray = DoubleArray(COUNT).also { t -> for (k in 1 until COUNT) t[k] = t[k - 1] + 0.31 + 0.017 * ((k * 7) % 11) }

    private fun chirp(phase: Double) = FloatArray(length) { i ->
        val t = i.toDouble() / rate
        val sweep = 2 * PI * (900 * t + (5000 - 900) * t * t / (2 * length.toDouble() / rate))
        ((0.5 - 0.5 * cos(2 * PI * i / (length - 1))) * 0.9 * sin(sweep + phase)).toFloat()
    }

    /**
     * [heard] is what came in. [expected] is, for each chirp, the frame of [heard] at which it would arrive
     * if nothing took any time, by the two clock maps.
     */
    fun measure(heard: FloatArray, expected: DoubleArray): Delay {
        val delays = ArrayList<Double>()
        for (e in expected) find(heard, e)?.let { delays += (it - e) / rate * 1000 }
        if (delays.size < NEEDED) return Delay(false, 0.0, 0.0, delays.size, expected.size,
            if (delays.isEmpty()) "No clicks came through. Hold the pickups closer to the speaker, and turn the guitar's volume up."
            else "Only ${delays.size} of ${expected.size} clicks came through clearly. Hold the guitar still against the speaker.")
        val centre = median(delays)
        val agree = delays.filter { abs(it - centre) <= AGREE_MS }
        if (agree.size < NEEDED) return Delay(false, centre, spread(delays, centre), agree.size, expected.size, "The clicks did not agree with each other. Try again somewhere quieter.")
        return Delay(true, agree.average(), spread(agree, centre), agree.size, expected.size, null)
    }

    /** The frame, with a fraction, at which a chirp begins near [at]; null when none stands out. */
    private fun find(x: FloatArray, at: Double): Double? {
        val from = max(0, (at - 0.02 * rate).toInt())
        val to = min(x.size - length, (at + 0.3 * rate).toInt())
        if (to - from < rate / 20) return null
        val match = FloatArray(to - from)
        var sum = 0.0
        var best = 0
        for (lag in match.indices) {
            var a = 0f
            var b = 0f
            for (i in 0 until length) {
                val v = x[from + lag + i]
                a += v * inPhase[i]
                b += v * quadrature[i]
            }
            val m = a * a + b * b
            match[lag] = sqrt(m)
            sum += m
            if (match[lag] > match[best]) best = lag
        }
        if (match[best] < STANDS_OUT * sqrt(sum / match.size) || best == 0 || best == match.size - 1) return null
        val (p, q, r) = Triple(match[best - 1], match[best], match[best + 1])
        val bend = p - 2 * q + r
        return from + best + if (bend < 0) 0.5 * (p - r) / bend else 0.0
    }

    private companion object {
        const val COUNT = 16
        const val NEEDED = 12
        const val AGREE_MS = 1.0
        const val STANDS_OUT = 8.0
    }
}

/**
 * The delay of taps on keys or the screen: each tap is also heard by the microphone. A recording holds more
 * sounds than taps, so what counts is the distance most taps agree on, not the sound nearest to each.
 * [expected] and [sounds] are frames of the recording.
 */
fun matchTaps(expected: DoubleArray, sounds: DoubleArray, rate: Int): Delay {
    val distances = expected.map { e -> sounds.map { (it - e) / rate * 1000 }.filter { abs(it) <= 150 } }
    var best = emptyList<Double>()
    var tightest = Double.MAX_VALUE
    for (c in distances.flatten()) {
        val near = distances.mapNotNull { d -> d.minByOrNull { abs(it - c) }?.takeIf { abs(it - c) <= 5 } }
        val width = near.sumOf { abs(it - c) }
        if (near.size > best.size || near.size == best.size && width < tightest) { best = near; tightest = width }
    }
    val centre = median(best)
    val ok = best.size >= 8 && best.size >= 0.6 * expected.size
    return Delay(ok, centre, spread(best, centre), best.size, expected.size, if (ok) null else "Too few taps could be matched with their sound. Tap harder, close to the microphone.")
}

/** What the input is like. [advice] is for the player; null when all is well. */
class Level(val threshold: Float, val noiseDb: Double, val loudDb: Double, val clipped: Boolean, val advice: String?)

/** Sets how loud a pluck has to be, from two seconds of hands off the strings and a few of hard strumming. */
fun setLevel(quiet: FloatArray, loud: FloatArray, rate: Int): Level {
    val step = rate / 10
    fun levels(x: FloatArray) = (0..x.size - step step step).map { s -> var e = 0.0; for (i in s until s + step) e += x[i] * x[i]; sqrt(e / step) }.sorted()
    val noise = levels(quiet).let { it[it.size / 2] }
    // The strums themselves, not the gaps between them.
    val strum = levels(loud).let { it[it.size * 3 / 4] }
    val clipped = loud.count { abs(it) >= 0.999f } > loud.size / 5000
    fun db(v: Double) = 20 * log10(max(v, 1e-6))
    // A soft pluck is about 20 dB under a hard strum. The line goes 6 dB under that and 10 dB over the noise.
    val threshold = max(strum * 10.0.pow(-26 / 20.0), noise * 10.0.pow(10 / 20.0)).coerceIn(0.0015, 0.03).toFloat()
    val advice = when {
        db(strum) < db(noise) + 12 -> "Nothing was heard over the noise. Is the guitar's volume up, and the cable pushed all the way in?"
        clipped -> "The loudest strums are clipping. Turn the guitar's volume down a little."
        db(strum) < -45 -> "The guitar is very quiet. Turn its volume all the way up."
        db(noise) > -50 -> "There is a lot of noise. Move away from the screen or charger, or turn the guitar to face another way."
        else -> null
    }
    return Level(threshold, db(noise), db(strum), clipped, advice)
}

/**
 * Whether an input that claims 48 kHz was really opened at a lower rate, such as 16 kHz, and filled in. Then
 * there is nothing above 8 kHz: neither the pick's own noise nor even the hiss of the input.
 */
fun openedTooSlow(quiet: FloatArray, loud: FloatArray, rate: Int): Boolean {
    fun treble(x: FloatArray): Double {
        val n = 1024
        val fft = Fft(n)
        var low = 1e-20
        var high = 1e-20
        for (from in 0..x.size - n step n) {
            val re = FloatArray(n) { (x[from + it] * (0.5 - 0.5 * cos(2 * PI * it / n))).toFloat() }
            val im = FloatArray(n)
            fft.forward(re, im)
            fun power(a: Double, b: Double): Double {
                val lo = (a * n / rate).roundToInt()
                val hi = (b * n / rate).roundToInt()
                var s = 0.0
                for (k in lo..hi) s += re[k] * re[k] + im[k] * im[k]
                return s / (hi - lo + 1)
            }
            low += power(3000.0, 7000.0)
            high += power(9500.0, 18000.0)
        }
        return 10 * log10(high / low)
    }
    return rate >= 40_000 && treble(quiet) < -12 && treble(loud) < -40
}

/** How a song or a take was timed: [offsetsMs] are pluck minus note, after the offset then in use. */
class TimedRun(val song: String, val offsetsMs: List<Double>, val usedMs: Double)

/**
 * Learns what is left of the offset from songs played at full speed. It is slow to change its mind on
 * purpose: one rushed run, or one song charted out of step, must not move it. The rules are quickRS's.
 */
object LearnedOffset {
    const val NOTES = 30
    private const val STEADY_MS = 70.0
    private const val AGREE_MS = 15.0
    private const val WORTH_MS = 15.0
    private const val ONE_SONG_MS = 30.0

    /** The offset that [runs], newest last, call for; null to leave it as it is ([nowMs]). */
    fun decide(runs: List<TimedRun>, nowMs: Double): Double? {
        val last = HashMap<String, Double>()
        for (r in runs) {
            if (r.offsetsMs.size < NOTES) continue
            val m = median(r.offsetsMs)
            if (spread(r.offsetsMs, m) <= STEADY_MS) last[r.song] = r.usedMs + m
        }
        if (last.isEmpty()) return null
        val wanted = median(last.values.toList())
        val change = abs(wanted - nowMs)
        if (change < WORTH_MS || last.values.count { abs(it - wanted) <= AGREE_MS } * 2 <= last.size) return null
        return if (last.size >= 2 || change >= ONE_SONG_MS) wanted else null
    }
}
