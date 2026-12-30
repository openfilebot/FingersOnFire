package fingersonfire.listen

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt
import fingersonfire.audio.Fft

/**
 * Told of each pluck: the frame at which the string was struck, and the level just after it (RMS).
 *
 * [sure] is false for a slight sign of one, such as an upstroke over a chord that still rings. That may only
 * be used in the player's favour, where the chart expects a note. The same pluck can be told again as sure.
 */
fun interface PluckListener { fun pluck(frame: Long, level: Float, sure: Boolean) }

/**
 * Finds plucks in the guitar signal as it comes in.
 *
 * The treble of a plucked string dies away many times faster than the note, so every new pluck shows as a
 * jump in treble, even when the same chord is still ringing and the level hardly moves. That jump is the
 * main detector, and it also places the pluck, because treble has no slow ripple to be fooled by.
 *
 * Two more catch what has little treble. One watches for a clear rise in level. The other watches the log
 * spectrum for new sound that stays, which also works on clipped signals; it follows quickRS's detector
 * (MIT), but compares each frequency with the loudest it has lately been, so that partials beating against
 * each other do not count as new.
 *
 * A bass is [low]: its strings swing so slowly that each swing is a pulse of its own, up to 27 ms from the
 * next. There a jump has to rise over the loudest moment of the last whole swing, or every pulse would count.
 * What that misses, such as the same low note again but softer, shows in another way: a string left alone
 * repeats itself from swing to swing, and a new pluck breaks the repetition.
 *
 * Nothing is allocated after construction.
 */
class PluckFinder(private val rate: Int, private val low: Boolean, private val listener: PluckListener) {
    constructor(rate: Int, listener: PluckListener) : this(rate, false, listener)

    /** How loud a pluck has to be, set by calibration. */
    @Volatile var threshold = 0.004f

    private fun at(n: Int) = max(1, (n * rate / 48000.0).roundToInt())
    private fun framesIn(s: Double) = (s * rate / hop).toInt()

    // Level and treble, in steps of 256 samples at 48 kHz.
    private val step = at(256)
    private var stepAt = 0
    private var stepSum = 0f
    private var lastSum = 0f
    private val levels = FloatArray(4)
    private var ring = 0
    private var floor = 0.002f
    private var loudest = 0f
    private val fade = 10.0.pow(-3.0 * step / (10.0 * rate)).toFloat()

    // Spectral flux.
    private val hop = at(128)
    private val size = 1024
    private val fft = Fft(size)
    private val window = FloatArray(size) { (0.5 - 0.5 * cos(2 * PI * it / size)).toFloat() }
    private val recent = FloatArray(size)
    private var recentAt = 0
    private var since = 0
    private val re = FloatArray(size)
    private val im = FloatArray(size)
    private val lo = max(1, (50.0 * size / rate).toInt())
    private val hi = min(size / 2 - 2, (6000.0 * size / rate).toInt())
    private val spectra = Array(KEEP) { FloatArray(hi + 2) }
    private val lately = FloatArray(hi + 2)
    private val flux = FloatArray(KEEP)
    private val rms = FloatArray(KEEP)
    private val ends = LongArray(KEEP)
    private var frames = 0
    private var top = 0f
    private val topFade = 0.5.pow(hop / (rate * 4.0)).toFloat()
    private val near = max(2, framesIn(0.016))
    private val around = max(4, framesIn(0.06))
    private val before = max(near + 1, framesIn(0.08))

    // Treble: a second-order high-pass at 2.5 kHz, its energy in steps of 64 samples at 48 kHz.
    private val beat = at(64)
    private val b0: Float
    private val a1: Float
    private val a2: Float
    private var z1 = 0f
    private var z2 = 0f
    private var beatAt = 0
    private var beatSum = 0f
    private val treble = FloatArray(KEEP)
    private val jumps = FloatArray(KEEP)
    private var beats = 0
    private var trebleFloor = 1e-6f
    private var trebleTop = 0f
    private val trebleFade = 0.1.pow(at(64) / (rate * 1.0)).toFloat()
    private var peak = 0f
    private var peakAge = 0
    private var rising = 0L
    private var quiet = 0f

    init {
        val w = 2 * PI * 2500 / rate
        val alpha = kotlin.math.sin(w) / 1.41421356
        b0 = ((1 + cos(w)) / 2 / (1 + alpha)).toFloat()
        a1 = (-2 * cos(w) / (1 + alpha)).toFloat()
        a2 = ((1 - alpha) / (1 + alpha)).toFloat()
    }

    // Fine treble energy, to place a pluck exactly.
    private val fine = at(32)
    private val fineDb = FloatArray(FINE) { -120f }
    private val fineEnd = LongArray(FINE)
    private var fineCount = 0
    private var fineSum = 0f
    private var fineAt = 0

    private var frame = 0L
    private var last = Long.MIN_VALUE / 2
    private var lastSure = true

    fun feed(x: FloatArray, n: Int) {
        for (i in 0 until n) sample(x[i])
    }

    private fun sample(s: Float) {
        frame++
        val h = b0 * s + z1
        z1 = -2 * b0 * s - a1 * h + z2
        z2 = b0 * s - a2 * h
        beatSum += h * h
        fineSum += h * h
        if (++fineAt == fine) {
            val k = fineCount++ % FINE
            fineDb[k] = 10 * log10(fineSum / fine + 1e-11f)
            fineEnd[k] = frame
            fineSum = 0f
            fineAt = 0
        }
        recent[recentAt] = s
        recentAt = (recentAt + 1) % size
        val gate = min(threshold, max(0.25f * loudest, 0.0015f))
        if (++since == hop) {
            since = 0
            if (frame >= size) spectrum(gate)
        }
        stepSum += s * s
        if (++stepAt == step) level(gate)
        if (++beatAt == beat) jump(gate)
        if (low) swing(s, gate)
    }

    // The wave at an eighth of the rate, for comparing swings.
    private val thin = max(1, rate / 6000)
    private val wave = FloatArray(1024)
    private var waves = 0
    private var thinSum = 0f
    private var thinAt = 0
    private val span = (0.020 * rate / thin).toInt()
    private val shortest = (0.006 * rate / thin).toInt()
    private val longest = (0.030 * rate / thin).toInt()
    private var broken = 0f
    private var brokenFrom = 0L
    private var brokenFor = 0
    private var levelThen = 0f

    /** How far the last 20 ms are from any earlier swing of the same string, from 0 to 1. */
    private fun swing(s: Float, gate: Float) {
        thinSum += s
        if (++thinAt < thin) return
        wave[waves++ and 1023] = thinSum / thin
        thinSum = 0f
        thinAt = 0
        if (waves < span + longest || waves % 16 != 0) return
        var yy = 1e-7f
        for (i in 1..span) { val y = wave[(waves - i) and 1023]; yy += y * y }
        var best = 0f
        for (lag in shortest..longest) {
            var xy = 0f
            var xx = 1e-7f
            for (i in 1..span) { val x = wave[(waves - i - lag) and 1023]; xy += wave[(waves - i) and 1023] * x; xx += x * x }
            if (xy > 0) best = max(best, xy * xy / xx / yy)
        }
        val now = 1 - best
        val loud = sqrt(yy / span)
        if (broken == 0f) {
            if (now > FAINT) { broken = now; brokenFrom = frame; brokenFor = 0 } else levelThen = loud
            return
        }
        broken = max(broken, now)
        // Long enough for the new note to have filled the window: a string that was only stopped is quiet by then.
        if (++brokenFor < 11) return
        // One of two strings stopping breaks the swing as well, but takes sound away and brings no treble.
        val more = loud > 0.95f * levelThen || jumpNear(rate / 25) > 1.5f
        if (loud > gate && loud > 0.6f * levelThen) report(place(brokenFrom - rate / 70, brokenFrom + rate / 400, trebleBefore(rate / 40 + 11 * 16 * thin)), loud, if (broken > CLEAR && more) 'N' else 'W')
        broken = 0f
        levelThen = loud
    }

    /** Which detector found the last pluck: 'L' level, 'T' treble, 'F' flux, 'N' a broken swing, 'W' a weak sign. For measurements. */
    var foundBy = ' '
        private set

    private fun report(at: Long, level: Float, by: Char) {
        val sure = by != 'W'
        if (at - last < rate / 20) {
            // Only a surer look at the same pluck may follow this closely.
            if (lastSure || !sure || last - at > rate / 20) return
            lastSure = true
            foundBy = by
            listener.pluck(last, level, true)
            return
        }
        last = at
        lastSure = sure
        foundBy = by
        listener.pluck(max(0, at), level, sure)
    }

    private fun level(gate: Float) {
        val now = sqrt(stepSum / step)
        val two = sqrt((stepSum + lastSum) / (2 * step))
        val was = (levels[0] + levels[1] + levels[2] + levels[3]) / 4
        loudest = max(loudest * fade, now)
        lastSum = stepSum
        stepSum = 0f
        stepAt = 0
        // Floors fall at once and rise slowly, and only from steps near them.
        if (now < floor) floor = max(now, 1e-5f) else if (now < floor * 1.5f) floor += (now - floor) * 0.002f
        levels[ring] = two
        ring = (ring + 1) % 4
        if (now > max(gate, floor * 4) && two > was * 2 && jumpNear(5 * step) > 2) report(place(frame - 3L * step, frame, trebleBefore(4 * step)), now, 'L')
    }

    /** The treble of the last 5 ms against the 20 ms before it, in dB. A pluck is where that peaks. */
    private fun jump(gate: Float) {
        treble[beats % KEEP] = beatSum / beat
        beats++
        beatSum = 0f
        beatAt = 0
        if (beats < SWING + 2) return
        var now = 0f
        for (k in 1..4) now += treble[(beats - k) % KEEP]
        now /= 4
        var was = 0f
        if (low) {
            // The same length of sound as now, wherever in the last swing it was loudest.
            var some = treble[(beats - 6) % KEEP] + treble[(beats - 7) % KEEP] + treble[(beats - 8) % KEEP] + treble[(beats - 9) % KEEP]
            was = some
            for (k in 10..SWING) { some += treble[(beats - k) % KEEP] - treble[(beats - k + 4) % KEEP]; was = max(was, some) }
            was /= 4
        } else {
            for (k in 6..20) was += treble[(beats - k) % KEEP]
            was /= 15
        }
        if (now < trebleFloor) trebleFloor = max(now, 1e-11f) else if (now < trebleFloor * 2) trebleFloor += (now - trebleFloor) * 0.002f
        val db = 10 * log10((now + 1e-11f) / (was + 1e-11f))
        jumps[(beats - 1) % KEEP] = db
        trebleTop = max(trebleTop * trebleFade, now)
        if (db < 1.5f) rising = 0 else if (rising == 0L) { rising = frame; quiet = 10 * log10(was + 1e-11f) }
        if (db > WEAK && now > trebleFloor * 5 && db > peak) { peak = db; peakAge = 0; return }
        if (peak == 0f || ++peakAge < 3) return
        val by = if (peak > JUMP) 'T' else 'W'
        peak = 0f
        if (by == 'W' && now < 0.05f * trebleTop) return // the end of a chord flickering out
        val level = max(sqrt(stepSum / max(1, stepAt)), levels[(ring + 3) % 4])
        val from = if (rising > 0) rising else frame - 7L * beat
        if (level > gate) report(place(from - 6L * beat, from + 2L * beat, quiet), level, by)
    }

    /** The largest treble jump in the last [n] frames. */
    private fun jumpNear(n: Int): Float {
        var best = 0f
        for (k in 1..min(n / beat, min(beats, KEEP - 1))) best = max(best, jumps[(beats - k) % KEEP])
        return best
    }

    private fun back(k: Int) = (frames - 1 - k) % KEEP

    private fun spectrum(gate: Float) {
        var e = 0f
        for (i in 0 until size) {
            val v = recent[(recentAt + i) % size]
            e += v * v
            re[i] = v * window[i]
            im[i] = 0f
        }
        fft.forward(re, im)
        val k = frames % KEEP
        val now = spectra[k]
        for (b in lo - 1..hi + 1) now[b] = ln(1 + sqrt(re[b] * re[b] + im[b] * im[b]))
        flux[k] = if (frames > 0) rise(now, spectra[back(0)]) else 0f
        rms[k] = sqrt(e / size)
        ends[k] = frame
        frames++
        top = max(top * topFade, flux[k])
        decide(gate)
    }

    private fun rise(now: FloatArray, then: FloatArray): Float {
        var d = 0f
        for (b in lo..hi) d += max(0f, now[b] - max(then[b - 1], max(then[b], then[b + 1])))
        return d
    }

    /** Whether the frame [near] back is a pluck, now that its surroundings on both sides are known. */
    private fun decide(gate: Float) {
        if (frames < near + before + 2) return
        val v = flux[back(near)]
        val least = 0.08f * top
        if (v < least) return
        for (b in 0..2 * near) flux[back(b)].let { if (it > v || b > near && it >= v) return }
        var mean = 0f
        for (b in near + 1..near + around) mean += flux[back(b)]
        if (v < mean / around + least) return
        var g = near
        while (g < 2 * near && flux[back(g + 1)] >= 0.5f * v) g++
        var after = 0f
        for (b in 0..near) after = max(after, rms[back(b)])
        val was = rms[back(g + 3)]
        val louder = after / max(was, 1e-6f)
        var ripple = 0f
        for (b in 2 * near + 1..near + before) ripple = max(ripple, flux[back(b)])
        if (v < 1.25f * ripple && louder < 2) return
        if (after < gate || after < 0.6f * was) return
        // What came in has to be louder than it has lately been, and to stay, or it was partials beating.
        lately.fill(0f)
        for (b in g + size / hop + 1..min(g + size / hop + LATELY, frames - 1)) {
            val s = spectra[back(b)]
            for (k in lo - 1..hi + 1) lately[k] = max(lately[k], s[k])
        }
        if (rise(spectra[back(0)], lately) < 0.3f * v) return
        val end = ends[back(g)]
        report(place(end - size * 2 / 3, end, trebleBefore((g + 6) * hop)), after, 'F')
    }

    /** The treble's mean level before the last [n] frames, in dB. */
    private fun trebleBefore(n: Int): Float {
        var sum = 0f
        val first = n / beat + 1
        for (k in first..first + 11) sum += treble[((beats - k).coerceAtLeast(0)) % KEEP]
        return 10 * log10(sum / 12 + 1e-11f)
    }

    /** The first moment between two frames at which the treble is halfway, in dB, from [base] to its peak there. */
    private fun place(from: Long, to: Long, base: Float): Long {
        var top = -200f
        val newest = fineCount - 1
        val oldest = max(0, fineCount - FINE + 4)
        for (k in newest downTo oldest) if (fineEnd[k % FINE] - fine < to + 4L * beat && fineEnd[k % FINE] > from) top = max(top, fineDb[k % FINE])
        val half = base + 0.5f * (top - base)
        var at = to
        for (k in newest downTo oldest) {
            val start = fineEnd[k % FINE] - fine
            if (start > to) continue
            if (start < from) break
            if (fineDb[k % FINE] >= half) at = start
        }
        return at
    }

    private companion object {
        const val JUMP = 4f
        const val WEAK = 2f

        /** Steps of treble that hold the slowest swing, 27 ms at the low D of a bass, and a little more. */
        const val SWING = 28

        /** How far a wave departs from its last swing: ringing strings stay under 0.1, clear plucks pass 0.3. */
        const val FAINT = 0.12f
        const val CLEAR = 0.30f

        /** Frames of flux looked back over for what is not new: about 80 ms. */
        const val LATELY = 30
        const val KEEP = 128
        const val FINE = 256
    }
}
