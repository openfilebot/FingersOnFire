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
        var half = 1
        while (half < size) {
            val stride = size / (2 * half)
            var from = 0
            while (from < size) {
                var w = 0
                for (i in from until from + half) {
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
