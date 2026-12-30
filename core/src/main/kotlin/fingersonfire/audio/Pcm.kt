package fingersonfire.audio

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max

/** Decoded stereo sound in memory: 16-bit, left and right interleaved. */
class Pcm(val rate: Int, val data: ShortArray) {
    val frames: Int get() = data.size / 2
    val seconds: Double get() = frames.toDouble() / rate

    /** Frames at which something is struck: where stretching must not smear the sound. */
    val attacks: IntArray by lazy { findAttacks(this) }
}

/**
 * Attacks by spectral flux: the summed rise of the log spectrum against two frames earlier. Peaks that
 * stand well over their surroundings are moved to the start of the steepest rise in level.
 */
internal fun findAttacks(pcm: Pcm): IntArray {
    val n = 1024
    val hop = 256
    val count = (pcm.frames - n) / hop
    if (count < 8) return IntArray(0)
    val fft = Fft(n)
    val window = FloatArray(n) { (0.5 - 0.5 * kotlin.math.cos(2 * Math.PI * (it + 0.5) / n)).toFloat() }
    val re = FloatArray(n)
    val im = FloatArray(n)
    val bins = n / 2
    val logs = Array(3) { FloatArray(bins) }
    val flux = FloatArray(count)
    for (f in 0 until count) {
        for (i in 0 until n) {
            val at = (f * hop + i) * 2
            re[i] = (pcm.data[at] + pcm.data[at + 1]) * window[i] / 65536f
            im[i] = 0f
        }
        fft.forward(re, im)
        val now = logs[f % 3]
        val then = logs[(f + 1) % 3]
        var sum = 0f
        for (k in 2 until bins) {
            now[k] = ln(1f + 100f * kotlin.math.sqrt(re[k] * re[k] + im[k] * im[k]))
            if (f >= 2) sum += max(0f, now[k] - then[k])
        }
        flux[f] = sum / bins
    }
    val gap = (0.06 * pcm.rate).toInt()
    val out = ArrayList<Int>()
    val around = FloatArray(41)
    for (f in 2 until count) {
        val v = flux[f]
        var peak = v > 0.04f
        for (k in max(0, f - 4)..minOf(count - 1, f + 4)) if (flux[k] > v || flux[k] == v && k < f) peak = false
        if (!peak) continue
        for (k in around.indices) around[k] = flux.getOrElse(f - 20 + k) { 0f }
        around.sort()
        if (v < 2.2f * around[20] + 0.02f) continue
        val at = refine(pcm, f * hop + n / 2)
        if (out.isEmpty() || at - out.last() >= gap) out += at
    }
    return out.toIntArray()
}

private fun refine(pcm: Pcm, near: Int): Int {
    val block = 32
    val from = (near - 768).coerceAtLeast(2)
    val blocks = 40
    var best = 0f
    var at = near
    var before = level(pcm, from, block)
    for (b in 1 until blocks) {
        val now = level(pcm, from + b * block, block)
        val rise = now - before
        if (rise > best) { best = rise; at = from + b * block }
        before = 0.7f * before + 0.3f * now
    }
    return at
}

private fun level(pcm: Pcm, from: Int, n: Int): Float {
    var s = 0f
    for (i in from until from + n) {
        if (i + 1 > pcm.frames) break
        s += abs(pcm.data[i * 2] - pcm.data[i * 2 - 2]) + abs(pcm.data[i * 2 + 1] - pcm.data[i * 2 - 1])
    }
    return s
}
