package fingersonfire.practice

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Chooses the speed of each pass over a loop: up when it is clean, down when it is not, and finally a
 * proof pass that runs from two bars before the loop to two bars after it, because what works alone often
 * fails on the way in.
 */
class Climb(start: Double = 0.7) {
    enum class Next { AGAIN, FASTER, SLOWER, SPLIT, PROOF, DONE }

    private var hundredths = (start.coerceIn(0.25, 1.5) * 20).roundToInt() * 5
    private var cleanInARow = 0
    private var stuck = 0

    var speed: Double = hundredths / 100.0
        private set

    /** True while the pass to play is the proof. */
    var proving = false
        private set

    /** After a pass with this share of notes hit; null when it could not be heard, which changes nothing. */
    fun after(clean: Double?): Next {
        if (clean == null) return Next.AGAIN
        if (proving) {
            if (clean >= CLEAN) return Next.DONE
            proving = false
            cleanInARow = 1
            return Next.AGAIN
        }
        if (clean >= CLEAN) {
            cleanInARow++
            stuck = 0
            if (cleanInARow < 2) return Next.AGAIN
            cleanInARow = 0
            if (hundredths >= 100) { proving = true; return Next.PROOF }
            return go(5, Next.FASTER)
        }
        cleanInARow = 0
        if (++stuck >= STUCK) { stuck = 0; return Next.SPLIT }
        return if (clean < ROUGH && hundredths > 25) go(-5, Next.SLOWER) else Next.AGAIN
    }

    private fun go(by: Int, next: Next): Next {
        hundredths = max(25, min(100, hundredths + by))
        speed = hundredths / 100.0
        return next
    }

    companion object {
        const val CLEAN = 0.9
        const val ROUGH = 0.7
        const val STUCK = 6

        /** Where to begin: the fastest speed that was lately mostly right, else well under full speed. */
        fun startFrom(passes: List<Pass>): Double = passes.takeLast(12).filter { (it.clean ?: 0.0) >= 0.8 }.maxOfOrNull { it.speed } ?: 0.7
    }
}

/** When a piece should be played again so that it stays learned. Days are counted from any fixed day. */
data class Memory(val step: Int = -1, val due: Long = 0) {
    /** After a proof, clean or not, on [day]. */
    fun after(clean: Boolean, day: Long): Memory {
        val next = if (clean) min(step + 1, DAYS.size - 1) else max(0, step - 1)
        return Memory(next, day + DAYS[next])
    }

    val learned get() = step >= 0

    companion object { val DAYS = longArrayOf(1, 3, 7, 14, 30) }
}
