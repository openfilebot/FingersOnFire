package fingersonfire.audio

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/** The arcade's few sounds of its own: short, and high enough to stay out of the guitar's way. */
class Chimes(private val rate: Int) {
    /** Notes one after another, [gap] seconds apart, each dying away at [fade] a second. */
    private fun run(notes: List<Double>, gap: Double, fade: Double, dull: Double = 0.4): FloatArray {
        val out = FloatArray(((notes.size * gap + 5 / fade) * rate).toInt())
        notes.forEachIndexed { k, hz ->
            val from = (k * gap * rate).toInt()
            for (i in from until out.size) { val t = (i - from) / rate.toDouble(); val a = exp(-t * fade) * min(1.0, t * 400); out[i] += ((sin(2 * PI * hz * t) + dull * sin(4 * PI * hz * t) + dull * dull * sin(6 * PI * hz * t)) * a * 0.22).toFloat() }
        }
        return out
    }

    val star = run(listOf(988.0, 1319.0, 1976.0), 0.07, 9.0)
    val tick = run(listOf(660.0), 0.05, 26.0)
    val enter = run(listOf(784.0, 1175.0), 0.06, 14.0)
    val record = run(listOf(784.0, 988.0, 1175.0, 1568.0, 2093.0), 0.09, 6.0)

    /** Everything running down, as a record does when its power is cut. */
    val fall = FloatArray((rate * 1.1).toInt()).also { o ->
        var turn = 0.0
        for (i in o.indices) { val t = i / rate.toDouble(); turn += 2 * PI * 330 * 0.12.pow(t / 1.1) / rate; o[i] = ((sin(turn) + 0.5 * sin(2 * turn) + 0.25 * sin(3 * turn)) * 0.22 * min(1.0, t * 200) * (1 - t / 1.1)).toFloat() }
    }
}
