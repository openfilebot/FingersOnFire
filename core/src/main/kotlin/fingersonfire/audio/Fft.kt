package fingersonfire.audio

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** In-place complex FFT of a power-of-two size. Allocates only when made. */
class Fft(val size: Int) {
    private val cos = FloatArray(size / 2) { cos(2 * PI * it / size).toFloat() }
    private val sin = FloatArray(size / 2) { sin(2 * PI * it / size).toFloat() }
    private val swap: IntArray

    init {
        require(size >= 2 && size.countOneBits() == 1) { "FFT size $size" }
        val bits = size.countTrailingZeroBits()
        swap = IntArray(size) { Integer.reverse(it) ushr (32 - bits) }
    }

    fun forward(re: FloatArray, im: FloatArray) = run(re, im, -1f)

    /** Real circular window for spectral flux. Return unwindowed energy and
     * write only the requested prefix of the spectrum. */
    internal fun windowPrefix(samples: FloatArray, start: Int, window: FloatArray,
                              re: FloatArray, im: FloatArray, bins: Int): Float {
        require(bins in 1..size && start in 0 until size)
        var energy = 0f
        for (i in 0 until size) {
            val v = samples[(start + i) and (size - 1)]
            energy += v * v
            re[swap[i]] = v * window[i]
        }
        im.fill(0f)
        // The first butterfly has real inputs and twiddle (1, -0).
        // Adding +0 preserves the full transform's treatment of a negative zero.
        var i = 0
        while (i < size) {
            val a = re[i]
            val b = re[i + 1] + 0f
            re[i] = a + b
            re[i + 1] = a - b
            i += 2
        }
        stages(re, im, -1f, bins, 2)
        return energy
    }

    /** The inverse, scaled so that forward then inverse gives the input back. */
    fun inverse(re: FloatArray, im: FloatArray) {
        run(re, im, 1f)
        val k = 1f / size
        for (i in 0 until size) { re[i] *= k; im[i] *= k }
    }

    private fun run(re: FloatArray, im: FloatArray, sign: Float) {
        for (i in 0 until size) {
            val j = swap[i]
            if (j > i) {
                val a = re[i]; re[i] = re[j]; re[j] = a
                val b = im[i]; im[i] = im[j]; im[j] = b
            }
        }
        stages(re, im, sign, size, 1)
    }

    // Later stages combine equal offsets from two groups. Once half >= bins,
    // no offset >= bins can feed the requested prefix.
    private fun stages(re: FloatArray, im: FloatArray, sign: Float, bins: Int, firstHalf: Int) {
        var half = firstHalf
        while (half < size) {
            val stride = size / (2 * half)
            val width = minOf(half, bins)
            var from = 0
            while (from < size) {
                var w = 0
                for (i in from until from + width) {
                    val j = i + half
                    val c = cos[w]
                    val s = sign * sin[w]
                    val x = re[j] * c - im[j] * s
                    val y = re[j] * s + im[j] * c
                    re[j] = re[i] - x; im[j] = im[i] - y
                    re[i] += x; im[i] += y
                    w += stride
                }
                from += 2 * half
            }
            half *= 2
        }
    }
}
