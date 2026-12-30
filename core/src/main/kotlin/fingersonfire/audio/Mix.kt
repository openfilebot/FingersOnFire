package fingersonfire.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** A song's stems, played together. Gains may be changed while playing. */
class Mix(val stems: List<Pcm>) {
    init {
        require(stems.isNotEmpty() && stems.all { it.rate == stems[0].rate }) { "stems need one sample rate" }
    }

    val rate = stems[0].rate
    val frames = stems.maxOf { it.frames }
    val gains = FloatArray(stems.size) { 1f }

    /** Attacks of any stem; two that nearly coincide are one. */
    val attacks: IntArray by lazy {
        val out = ArrayList<Int>()
        for (a in stems.flatMap { it.attacks.asList() }.sorted()) if (out.isEmpty() || a - out.last() > rate / 25) out += a
        out.toIntArray()
    }
}

/** The same sound at another sample rate, by windowed-sinc interpolation. Done once, when a song is opened. */
fun Pcm.at(newRate: Int): Pcm {
    if (newRate == rate) return this
    fun gcd(a: Int, b: Int): Int = if (b == 0) a else gcd(b, a % b)
    val g = gcd(rate, newRate)
    val up = newRate / g
    val down = rate / g
    val cut = min(1.0, newRate.toDouble() / rate) * 0.96
    val half = ceil(32 / cut).toInt()
    val taps = 2 * half
    val table = Array(up) { p ->
        val shift = p.toDouble() / up
        val row = FloatArray(taps) { k ->
            val x = k - half + 1 - shift
            val sinc = if (abs(x) < 1e-9) cut else sin(PI * x * cut) / (PI * x)
            (sinc * kaiser(x / half)).toFloat()
        }
        val sum = row.sum()
        for (k in row.indices) row[k] /= sum
        row
    }
    val n = (frames.toLong() * up / down).toInt()
    val out = ShortArray(n * 2)
    for (i in 0 until n) {
        val at = i.toLong() * down
        val base = (at / up).toInt() - half + 1
        val row = table[(at % up).toInt()]
        var l = 0f
        var r = 0f
        for (k in maxOf(0, -base) until min(taps, frames - base)) {
            l += data[2 * (base + k)] * row[k]
            r += data[2 * (base + k) + 1] * row[k]
        }
        out[2 * i] = l.roundToInt().coerceIn(-32768, 32767).toShort()
        out[2 * i + 1] = r.roundToInt().coerceIn(-32768, 32767).toShort()
    }
    return Pcm(newRate, out)
}

private const val BETA = 9.0

private fun kaiser(x: Double): Double = if (abs(x) >= 1) 0.0 else bessel(BETA * sqrt(1 - x * x)) / bessel(BETA)

private fun bessel(x: Double): Double {
    var term = 1.0
    var sum = 1.0
    for (k in 1..40) { term *= (x / (2 * k)) * (x / (2 * k)); sum += term }
    return sum
}

/** The click: a short, bright tick; the first beat of a bar is higher. */
fun click(rate: Int, first: Boolean): FloatArray {
    val hz = if (first) 1760.0 else 1175.0
    return FloatArray(rate / 25) { i ->
        val t = i.toDouble() / rate
        (0.6 * cos(2 * PI * hz * t) * kotlin.math.exp(-t * 110) * (1 - i.toDouble() / (rate / 25))).toFloat()
    }
}

internal fun wrapsAt(position: Double, from: Double, to: Double): Long =
    if (to <= from || position < to) 0 else floor((position - to) / (to - from)).toLong() + 1
