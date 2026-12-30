package fingersonfire.time

import kotlin.math.abs

/**
 * Maps system time (monotonic nanoseconds) to the audio frame being heard, from the pairs the audio
 * output reports.
 *
 * A line is fitted through a sliding window, so one noisy pair does not move it and slow drift between
 * the two clocks is followed. Real outputs also step, by up to about 30 ms, when a device sleeps or
 * changes. A pair far from the line is therefore held back: if the next ones agree with it, the clock
 * has stepped and the map starts again from them; if not, it was an outlier. The method and its figures
 * come from FeetOnFire's measurements; see docs/3-ANALYSIS.md.
 *
 * One thread adds pairs. Any thread may read.
 */
class ClockMap(sampleRate: Int, window: Int = 40) {
    /** frame = [frame] + (ns - [ns]) * [slope] */
    private class Fit(val ns: Long, val frame: Double, val slope: Double)

    private val nominal = sampleRate / 1e9
    private val framesPerMs = sampleRate / 1000.0
    private val ns = LongArray(window.coerceAtLeast(MIN_FIT))
    private val frames = DoubleArray(ns.size)
    private var next = 0
    private val heldNs = LongArray(STEP_PAIRS)
    private val heldFrames = DoubleArray(STEP_PAIRS)
    private var held = 0
    private var heldError = 0.0

    @Volatile private var fit: Fit? = null

    @Volatile var pairs = 0
        private set

    /** Steps of the output followed so far, and the size of the last one (positive: sound jumped ahead). */
    @Volatile var steps = 0
        private set

    @Volatile var lastStepMs = 0.0
        private set

    /** True once the rate is measured rather than assumed. */
    val fitted: Boolean get() = pairs >= MIN_FIT

    fun reset() {
        pairs = 0
        next = 0
        held = 0
        fit = null
    }

    fun add(atNs: Long, frame: Double) {
        if (fitted) {
            val error = (frame - frameAt(atNs)) / framesPerMs
            if (abs(error) > STEP_MS) {
                if (held == 0) heldError = error
                val agrees = abs(error - heldError) <= STEP_MS
                if (agrees) {
                    heldNs[held] = atNs
                    heldFrames[held] = frame
                    if (++held < STEP_PAIRS) return
                    steps++
                    lastStepMs = heldError
                    pairs = 0
                    next = 0
                }
                val n = held
                held = 0
                for (k in 0 until n) put(heldNs[k], heldFrames[k])
                if (agrees) return
            } else held = 0
        }
        put(atNs, frame)
    }

    private fun put(atNs: Long, frame: Double) {
        ns[next] = atNs
        frames[next] = frame
        next = (next + 1) % ns.size
        val n = (pairs + 1).coerceAtMost(ns.size)
        // Relative to one pair, so that days of uptime do not cost precision.
        val ns0 = ns[0]
        val f0 = frames[0]
        var x = 0.0
        var y = 0.0
        for (k in 0 until n) { x += (ns[k] - ns0).toDouble(); y += frames[k] - f0 }
        x /= n
        y /= n
        var slope = fit?.slope ?: nominal
        if (n >= MIN_FIT) {
            var xx = 0.0
            var xy = 0.0
            for (k in 0 until n) {
                val dx = (ns[k] - ns0) - x
                xx += dx * dx
                xy += dx * (frames[k] - f0 - y)
            }
            slope = if (xx > 0) xy / xx else nominal
            // No real audio clock is off by a tenth of a percent.
            if (abs(slope / nominal - 1) > 1e-3) slope = nominal
        }
        val centre = x.toLong()
        fit = Fit(ns0 + centre, f0 + y - (x - centre) * slope, slope)
        pairs = n
    }

    /** The frame heard at a system time; 0 before the first pair. */
    fun frameAt(atNs: Long): Double = fit?.let { it.frame + (atNs - it.ns) * it.slope } ?: 0.0

    /** The system time at which a frame is heard. */
    fun nsAt(frame: Double): Long = fit?.let { it.ns + ((frame - it.frame) / it.slope).toLong() } ?: 0L

    companion object {
        const val MIN_FIT = 8
        const val STEP_MS = 1.5
        const val STEP_PAIRS = 3
    }
}
