package fingersonfire.rules

import kotlin.math.max
import kotlin.math.min

/**
 * Points, streak and overdrive while a song is played through. Every hit charges overdrive by how well it was
 * timed; a miss takes a little away. When it is full it starts by itself at the next bar, because a guitarist
 * has no hand free, and runs for [BARS] bars with every note worth double.
 */
class Score {
    var points = 0L
        private set
    var streak = 0
        private set
    var best = 0
        private set

    /** From 0 to 1. While overdrive runs, what is left of it. */
    var charge = 0f
        private set
    var driving = false
        private set
    private var endsAt = 0.0
    private var beganAt = 0.0

    val times get() = min(4, 1 + streak / 10) * if (driving) 2 else 1

    fun add(r: Result) {
        if (r.grade == Grade.UNHEARD) return
        if (r.hit) {
            streak++
            best = max(best, streak)
            points += r.grade.points.toLong() * times
            if (!driving) charge = min(1f, charge + r.grade.points / 100f / NOTES)
        } else {
            streak = 0
            if (!driving) charge = max(0f, charge - LOSS)
        }
    }

    internal val readyForBar get() = !driving && charge >= 1f

    /** At a bar line. [bar] is the bar's length in seconds of song. True when overdrive starts here. */
    fun bar(now: Double, bar: Double): Boolean {
        if (!readyForBar) return false
        driving = true
        beganAt = now
        endsAt = now + BARS * bar
        return true
    }

    /** True when overdrive ends here. */
    fun at(now: Double): Boolean {
        if (!driving) return false
        charge = ((endsAt - now) / (endsAt - beganAt)).toFloat().coerceIn(0f, 1f)
        if (now < endsAt) return false
        driving = false
        charge = 0f
        return true
    }

    companion object {
        /** Perfectly timed notes that fill it. */
        const val NOTES = 60
        const val BARS = 8
        const val LOSS = 0.04f
    }
}
