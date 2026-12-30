package fingersonfire.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sqrt

/** Where the song is, in seconds, at each output frame. It may jump (a loop) and change speed. */
fun interface Route { fun at(frame: Long): Double }

/**
 * Plays a song along a [Route] with its pitch unchanged.
 *
 * Steady sound is stretched with a phase vocoder whose bins turn together around each spectral peak,
 * the same way in both channels, so chords and the stereo picture hold. Struck sound is not stretched:
 * the song is cut at each attack, and the windows on either side of a cut are laid at natural speed
 * against it. Every pick is heard once, sharp, at its exact time. A loop's jump is a cut like any other.
 *
 * At normal speed the output is the input. Nothing is allocated after construction.
 *
 * With [pitch] other than 1 the song sounds that many times higher at the same speed: each window is read that
 * much faster than it is played, and the windows are laid as far apart as ever.
 *
 * The route must not change for frames before [settled].
 */
class Stretcher(private val mix: Mix, private val route: Route, private val pitch: Double = 1.0) {
    constructor(pcm: Pcm, route: Route, pitch: Double = 1.0) : this(Mix(listOf(pcm)), route, pitch)

    /** The song is at [before] just ahead of output frame [frame] and at [after] from it on. */
    private class Cut(var frame: Double = 0.0, var before: Double = 0.0, var after: Double = 0.0, var jump: Boolean = false, var set: Boolean = false)

    private val fft = Fft(SIZE)
    private val window = FloatArray(SIZE) { (0.5 - 0.5 * cos(2 * PI * (it + 0.5) / SIZE)).toFloat() }
    private val mask = FloatArray(SIZE)
    private val lastMask = FloatArray(SIZE)
    private val aRe = FloatArray(SIZE)
    private val aIm = FloatArray(SIZE)
    private val bRe = FloatArray(SIZE)
    private val bIm = FloatArray(SIZE)
    private val yRe = FloatArray(SIZE)
    private val yIm = FloatArray(SIZE)
    private val power = FloatArray(HALF + 1)
    private val sumL = FloatArray(SIZE)
    private val sumR = FloatArray(SIZE)
    private val weight = FloatArray(SIZE)
    private var here = Cut()
    private var ahead = Cut()
    private var low = Double.NEGATIVE_INFINITY
    private var start = Double.NEGATIVE_INFINITY
    private var fresh = true

    /** Output frames given so far. */
    var produced = 0L
        private set

    /** The route is already used up to this frame. */
    val settled: Long get() = produced + HALF + HOP

    init { restart(0) }

    /** Starts again at an output frame, as after a stop. */
    fun restart(frame: Long) {
        sumL.fill(0f); sumR.fill(0f); weight.fill(0f)
        low = Double.NEGATIVE_INFINITY
        start = low
        fresh = true
        ahead.set = false
        produced = frame - (SIZE / HOP - 1) * HOP
        repeat(SIZE / HOP - 1) { step(null) }
    }

    /** The next [HOP] frames, interleaved, written over [out]. */
    fun next(out: FloatArray) = step(out)

    private fun step(out: FloatArray?) {
        val centre = produced + HALF
        val swap = here; here = ahead; ahead = swap
        findCut(centre, centre + HOP, ahead)

        var c = route.at(centre) * mix.rate
        var high = Double.POSITIVE_INFINITY
        var from = low
        if (here.set) {
            // First window after a cut: natural distance from it, so the attack lands exactly.
            c = here.after + (centre - here.frame) * pitch
            from = if (here.jump) here.after else here.after - LEAD
            start = from
            val attack = attackIn(here.after - ATTACK, here.after + HOP)
            low = if (attack >= 0) max(here.after, attack.toDouble()) + ATTACK else here.after
            fresh = true
        } else if (ahead.set) c = ahead.before - (ahead.frame - centre) * pitch
        if (ahead.set) high = if (ahead.jump) ahead.before else ahead.before - LEAD
        else nextAttack(c).let { if (it >= 0) high = it - LEAD }

        val at = c.roundToInt()
        val fade = if (here.set && here.jump || ahead.set && ahead.jump) FADE_JUMP else FADE
        if (!fresh) {
            // A must be trimmed as the last window was, or the two would not compare.
            makeMask(at - HOP * pitch, start, high, fade)
            for (i in 0 until SIZE) mask[i] = min(mask[i], lastMask[i])
            read(at - HOP * pitch, aRe, aIm)
        }
        makeMask(at.toDouble(), from, high, fade)
        read(at.toDouble(), bRe, bIm)
        if (!fresh) turn()
        mask.copyInto(lastMask)
        bRe.copyInto(yRe); bIm.copyInto(yIm)
        fresh = false
        fft.inverse(bRe, bIm)
        for (i in 0 until SIZE) {
            val w = window[i] * mask[i]
            sumL[i] += bRe[i] * w
            sumR[i] += bIm[i] * w
            weight[i] += w * w
        }
        if (out != null) for (i in 0 until HOP) {
            val k = 1f / max(weight[i], 0.02f)
            out[2 * i] = sumL[i] * k
            out[2 * i + 1] = sumR[i] * k
        }
        shift(sumL); shift(sumR); shift(weight)
        produced += HOP
    }

    private fun shift(v: FloatArray) {
        v.copyInto(v, 0, HOP, SIZE)
        v.fill(0f, SIZE - HOP, SIZE)
    }

    /** Which samples of the window belong to this side of the cuts, with a short fade at each end. */
    private fun makeMask(centre: Double, from: Double, to: Double, fade: Float) {
        for (i in 0 until SIZE) {
            val x = centre + (i - HALF) * pitch
            val a = if (from == Double.NEGATIVE_INFINITY) 1f else ((x - from).toFloat() / fade + 0.5f).coerceIn(0f, 1f)
            val b = if (to == Double.POSITIVE_INFINITY) 1f else ((to - x).toFloat() / fade + 0.5f).coerceIn(0f, 1f)
            val m = min(a, b)
            mask[i] = m * m * (3 - 2 * m)
        }
    }

    /** The windowed sound around a frame, left as the real part and right as the imaginary part. */
    private fun read(centre: Double, re: FloatArray, im: FloatArray) {
        if (pitch != 1.0) { between(centre, re, im); return }
        val first = centre.toInt() - HALF
        re.fill(0f)
        im.fill(0f)
        for (s in mix.stems.indices) {
            val gain = mix.gains[s] / 32768f
            if (gain == 0f) continue
            val data = mix.stems[s].data
            for (i in max(0, -first) until min(SIZE, mix.stems[s].frames - first)) {
                val w = window[i] * mask[i] * gain
                re[i] += data[2 * (first + i)] * w
                im[i] += data[2 * (first + i) + 1] * w
            }
        }
        fft.forward(re, im)
    }

    /** As [read], but at places between the song's own samples: a smooth curve through the four around each. */
    private fun between(centre: Double, re: FloatArray, im: FloatArray) {
        re.fill(0f)
        im.fill(0f)
        for (s in mix.stems.indices) {
            val gain = mix.gains[s] / 32768f
            if (gain == 0f) continue
            val data = mix.stems[s].data
            val last = mix.stems[s].frames - 3
            for (i in 0 until SIZE) {
                val x = centre + (i - HALF) * pitch
                val k = floor(x).toInt()
                if (k < 1 || k > last) continue
                val w = window[i] * mask[i] * gain
                if (w == 0f) continue
                val t = (x - k).toFloat()
                val a = t * (-0.5f + t * (1f - 0.5f * t)); val b = 1f + t * t * (-2.5f + 1.5f * t)
                val c = t * (0.5f + t * (2f - 1.5f * t)); val d = t * t * (-0.5f + 0.5f * t)
                val j = 2 * k
                re[i] += (data[j - 2] * a + data[j] * b + data[j + 2] * c + data[j + 4] * d) * w
                im[i] += (data[j - 1] * a + data[j + 1] * b + data[j + 3] * c + data[j + 5] * d) * w
            }
        }
        fft.forward(re, im)
    }

    /**
     * Turns the new window's bins so that each spectral peak carries on from the last output. With A the
     * song one hop before the new window B, and Y the last output, the turn is Y / A at the peak: at
     * normal speed A is the last window, so nothing turns.
     */
    private fun turn() {
        for (k in 0..HALF) {
            val m = (SIZE - k) and (SIZE - 1)
            power[k] = bRe[k] * bRe[k] + bIm[k] * bIm[k] + bRe[m] * bRe[m] + bIm[m] * bIm[m]
        }
        var from = 0
        var peak = nextPeak(0)
        while (from <= HALF) {
            val following = nextPeak(peak + 1)
            // The border between two peaks is the quietest bin between them.
            var to = HALF
            if (following <= HALF) {
                to = peak
                for (k in peak..following) if (power[k] < power[to]) to = k
            }
            var x = 0f
            var y = 0f
            for (k in max(1, peak - 1)..min(HALF - 1, peak + 1)) {
                val m = SIZE - k
                x += yRe[k] * aRe[k] + yIm[k] * aIm[k] + yRe[m] * aRe[m] + yIm[m] * aIm[m]
                y += yIm[k] * aRe[k] - yRe[k] * aIm[k] - yIm[m] * aRe[m] + yRe[m] * aIm[m]
            }
            val size = sqrt(x * x + y * y)
            if (size > 1e-12f) {
                x /= size
                y /= size
                for (k in from..to) {
                    val m = (SIZE - k) and (SIZE - 1)
                    val r = bRe[k]
                    bRe[k] = r * x - bIm[k] * y
                    bIm[k] = r * y + bIm[k] * x
                    if (m != k) {
                        val s = bRe[m]
                        bRe[m] = s * x + bIm[m] * y
                        bIm[m] = -s * y + bIm[m] * x
                    }
                }
            }
            from = to + 1
            peak = following
            if (peak > HALF) break
        }
    }

    private fun nextPeak(from: Int): Int {
        var k = max(1, from)
        while (k < HALF) {
            val p = power[k]
            if (p > power[k - 1] && p >= power[k + 1] && (k < 2 || p > power[k - 2]) && (k + 2 > HALF || p >= power[k + 2])) return k
            k++
        }
        return HALF + 1
    }

    /** The first cut in output frames (a, b]: a jump of the route, or an attack it passes. */
    private fun findCut(a: Long, b: Long, cut: Cut) {
        cut.set = false
        val pa = route.at(a) * mix.rate
        val pb = route.at(b) * mix.rate
        if (abs(pb - pa) > 2 * HOP) {
            var lo = a
            var hi = b
            while (hi - lo > 1) {
                val mid = (lo + hi) / 2
                if (abs(route.at(mid) * mix.rate - pa) > 2 * HOP) hi = mid else lo = mid
            }
            cut.frame = hi.toDouble()
            cut.before = route.at(hi - 1) * mix.rate + 1
            cut.after = route.at(hi) * mix.rate
            cut.jump = true
            cut.set = true
        } else if (pb > pa) {
            val attack = attackIn(pa, pb)
            if (attack < 0 || attack < low) return
            cut.frame = a + (attack - pa) / (pb - pa) * (b - a)
            cut.before = attack.toDouble()
            cut.after = cut.before
            cut.jump = false
            cut.set = true
        }
    }

    /** The first attack after song frame [a] up to [b], or -1. */
    private fun attackIn(a: Double, b: Double): Int = nextAttack(a).let { if (it >= 0 && it <= b) it else -1 }

    private fun nextAttack(after: Double): Int {
        val all = mix.attacks
        var lo = 0
        var hi = all.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (all[mid] <= after) lo = mid + 1 else hi = mid
        }
        return if (lo < all.size) all[lo] else -1
    }

    companion object {
        const val SIZE = 4096
        const val HOP = 1024
        private const val HALF = SIZE / 2
        private const val ATTACK = 384.0

        /** Sound is parted this far ahead of an attack, so that its first instant stays with it. */
        private const val LEAD = 64.0
        private const val FADE = 64f
        private const val FADE_JUMP = 480f

        /** Song frame of a time, for tests and tools. */
        fun frameOf(seconds: Double, rate: Int) = (seconds * rate).roundToLong()
    }
}
