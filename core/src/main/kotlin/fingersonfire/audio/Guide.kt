package fingersonfire.audio

import java.util.concurrent.atomic.AtomicReferenceArray
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import fingersonfire.chart.Part
import fingersonfire.chart.Tech

/**
 * The part itself, played on the built-in guitar, so that it can be heard alone or along with the song. The
 * sound of each strike is made shortly before it is needed, away from the audio thread, and is let go after.
 */
class Guide(private val part: Part, private val rate: Int, val speed: Double) {
    internal val at = DoubleArray(part.strikes.size) { part.strikes[it].time }
    internal val waves = AtomicReferenceArray<FloatArray?>(at.size)
    @Volatile var level = 0f

    /** Strikes from [from] until [to] that have no sound yet. */
    fun missing(from: Double, to: Double): List<Int> = at.indices.filter { at[it] >= from && at[it] < to && waves[it] == null }

    fun make(k: Int) { waves[k] = wave(k) }

    /** Gives back what lies outside [from] to [to]. */
    fun forget(from: Double, to: Double) { for (k in at.indices) if (at[k] < from || at[k] > to) waves[k] = null }

    /** How long each note of a strike is held, in seconds at this speed. */
    private fun held(k: Int): List<Double> = part.strikes[k].let { s -> s.notes.map { n ->
        // A string rings until it is played again or the note ends; short notes ring into the next.
        val again = (k + 1 until min(at.size, k + 12)).firstOrNull { j -> part.strikes[j].notes.any { it.string == n.string } }?.let { at[it] - s.time } ?: 9.0
        val next = part.strikes.getOrNull(k + 1)?.let { it.time - s.time } ?: 1.0
        min(again, max(n.sustain, min(0.9, next + 0.05))) / speed
    } }

    /** Strikes with equal names sound the same, so that one need not be made twice. */
    fun name(k: Int): Any = part.strikes[k].notes.map { it.copy(finger = -1) } to held(k).map { (it * 500).toInt() }

    /** One strike as it sounds at this speed. */
    fun wave(k: Int): FloatArray {
        val s = part.strikes[k]
        val long = held(k)
        val plucks = s.notes.mapIndexedNotNull { i, n ->
            if (n.has(Tech.IGNORE)) return@mapIndexedNotNull null
            val held = long[i]
            val slide = if (n.slideTo >= 0) n.slideTo else n.slideOff
            Pluck(i * 0.004, n.string, part.pitch(n) + part.info.cents / 100, held.coerceIn(0.05, LONGEST), if (n.has(Tech.ACCENT)) 1f else 0.8f, n.has(Tech.PALM_MUTE), n.has(Tech.MUTE), n.has(Tech.HAMMER or Tech.PULL)) { t ->
                (if (n.bend > 0) n.bend * min(1.0, t / 0.12) else 0.0) +
                    (if (slide >= 0 && n.sustain > 0) (slide - n.fret) * ((t * speed / n.sustain - 0.6) / 0.4).coerceIn(0.0, 1.0) else 0.0) +
                    (if (n.has(Tech.VIBRATO)) 0.3 * sin(2 * PI * 5.5 * t) else 0.0)
            }
        }
        if (plucks.isEmpty()) return FloatArray(1)
        val gain = if (plucks.size > 2) 0.6f else 0.9f
        return GuitarSynth(rate, k.toLong()).render(plucks, min(LONGEST, plucks.maxOf { it.ring }) + 0.05).also { w -> for (i in w.indices) w[i] *= gain }
    }

    private companion object { const val LONGEST = 2.5 }
}
