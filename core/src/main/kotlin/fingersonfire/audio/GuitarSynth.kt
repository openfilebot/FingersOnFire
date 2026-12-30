package fingersonfire.audio

import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

fun midiHz(midi: Double) = 440.0 * 2.0.pow((midi - 69) / 12)

/**
 * One string plucked once. [ring] is how long it is held, unless the string is plucked again first.
 * [glide] gives half steps away from [pitch] at a time after the pluck, for bends, slides and vibrato.
 */
class Pluck(
    val at: Double,
    val string: Int,
    val pitch: Double,
    val ring: Double,
    val loud: Float = 1f,
    val palmMuted: Boolean = false,
    val dead: Boolean = false,
    /** Hammered, pulled or tapped: the string is not picked. */
    val soft: Boolean = false,
    val glide: ((Double) -> Double)? = null,
)

/**
 * A guitar string as a sum of partials: slightly sharp upper partials, strengths set by where the string
 * is picked and where the pickup sits, and faster decay higher up. It lets a player hear a part alone,
 * and stands in for a real guitar in tests.
 */
class GuitarSynth(private val rate: Int, seed: Long = 1) {
    private val random = Random(seed)

    fun render(plucks: List<Pluck>, seconds: Double): FloatArray {
        val out = FloatArray((seconds * rate).toInt())
        for (one in plucks.groupBy { it.string }.values) {
            val order = one.sortedBy { it.at }
            order.forEachIndexed { k, p -> string(out, p, min(p.ring, (order.getOrNull(k + 1)?.at ?: 1e9) - p.at)) }
        }
        return out
    }

    private fun string(out: FloatArray, p: Pluck, held: Double) {
        val from = (p.at * rate).toInt()
        if (from >= out.size || from < 0) return
        val release = 0.012
        val n = min(out.size - from, ((held + release) * rate).toInt())
        if (!p.soft) scrape(out, from, p)
        if (p.dead) return thud(out, from, p)
        val f0 = midiHz(p.pitch)
        val t60 = if (p.palmMuted) 0.35 else 5.0 * (110 / f0).pow(0.35)
        val bright = (if (p.palmMuted) 700.0 else 3200.0) * (0.6 + 0.6 * p.loud)
        val stiff = 6e-5 * (f0 / 110)
        val block = 32
        for (k in 1..min(40, (min(9000.0, rate * 0.45) / f0).toInt())) {
            val fk = k * f0 * sqrt(1 + stiff * k * k)
            var level = abs(sin(PI * k * 0.13)) * abs(sin(PI * k * 0.21)) / k * 2.2 / sqrt(1 + (fk / bright).pow(4))
            level *= p.loud * (if (p.soft) 0.55 else 1.0)
            if (level < 1e-5) continue
            val fall = exp(-ln(1000.0) * (1 + (fk / 1800).pow(1.3)) / (t60 * rate))
            var c = 1.0
            var s = 0.0
            var rc = 0.0
            var rs = 0.0
            var a = level
            for (i in 0 until n) {
                if (i % block == 0 && (i == 0 || p.glide != null)) {
                    val shift = p.glide?.invoke(i.toDouble() / rate) ?: 0.0
                    val w = 2 * PI * fk * 2.0.pow(shift / 12) / rate
                    rc = cos(w)
                    rs = sin(w)
                }
                val rise = min(1.0, i / (0.0008 * rate))
                val end = min(1.0, (n - i) / (release * rate))
                out[from + i] += (a * s * rise * end * 0.5).toFloat()
                val x = c * rc - s * rs
                s = c * rs + s * rc
                c = x
                a *= fall
            }
        }
    }

    /** The pick leaving the string: a few milliseconds of noise with plenty of treble. */
    private fun scrape(out: FloatArray, from: Int, p: Pluck) {
        var last = 0.0
        for (i in 0 until min(out.size - from, rate / 100)) {
            val x = random.nextGaussian()
            out[from + i] += ((x - last) * 0.035 * p.loud * exp(-i / (0.0018 * rate))).toFloat()
            last = x
        }
    }

    private fun thud(out: FloatArray, from: Int, p: Pluck) {
        var low = 0.0
        for (i in 0 until min(out.size - from, rate / 12)) {
            low += 0.08 * (random.nextGaussian() - low)
            out[from + i] += (low * 0.9 * p.loud * exp(-i / (0.014 * rate))).toFloat()
        }
    }

    /** What the Real Tone Cable makes of a guitar: 16 bits, mains hum, hiss, and a hard limit. */
    fun cable(x: FloatArray, gain: Float = 0.5f, humDb: Double = -72.0, hissDb: Double = -78.0, humHz: Double = 60.0): FloatArray {
        val hum = 10.0.pow(humDb / 20) * sqrt(2.0)
        val hiss = 10.0.pow(hissDb / 20)
        return FloatArray(x.size) { i ->
            val t = 2 * PI * humHz * i / rate
            val v = x[i] * gain + hum * (sin(t) + 0.5 * sin(3 * t + 1) + 0.25 * sin(5 * t + 2)) + hiss * random.nextGaussian()
            (max(-32768.0, min(32767.0, Math.rint(v * 32767))) / 32768).toFloat()
        }
    }
}
