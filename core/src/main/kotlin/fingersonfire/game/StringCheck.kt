package fingersonfire.game

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.log2
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import fingersonfire.audio.GuitarSynth
import fingersonfire.audio.Pluck
import fingersonfire.explore.Harmony
import fingersonfire.explore.Strung
import fingersonfire.explore.Words
import fingersonfire.listen.Tuned
import fingersonfire.listen.Tuner
import fingersonfire.scene.Screen
import fingersonfire.ui.CheckScreen

/**
 * Before the first song since the app was opened: every open string in turn, the low E first. The next string is
 * asked for only when this one is in tune, and none can be passed over.
 */
internal class StringCheck(private val d: Desk, val bass: Boolean) {
    enum class Out { BACK, READY }

    private val want = Strung.standard(bass)
    private val count = if (bass) 4 else 6
    private val tuner = Tuner(d.rate, want.open.take(count).map { it / 100.0 }).also { it.only = 0 }
    private var current = 0
    private var steady = 0
    private var last: Tuned? = null
    private var lastAt = -9.0
    private var over = -1.0
    private var hearing = false
    /** The string just finished still rings: until something new is plucked, that is not the next one. In Hz, and how loud it is. */
    private var ringing = 0.0
    private var softest = 0.0

    fun input(x: FloatArray, n: Int) = tuner.input(x, n)

    private fun heard(): Tuned? {
        val t = tuner.now
        if (ringing == 0.0) return t
        if (t != null && abs(1200 * log2(t.hz / ringing)) < 50 && tuner.level < 1.25 * softest) { softest = min(softest, tuner.level); return null }
        ringing = 0.0
        return t
    }

    private fun listen() {
        // A reading from before the input was lost says nothing about the guitar now.
        if (!d.host.cableReady) { last = null; steady = 0; tuner.only = current; return }
        val t = heard()
        if (t != null) { last = t; lastAt = d.seconds } else if (d.seconds - lastAt > 1.2) last = null
        // Right for a moment is not in tune yet: the needle passes the middle on its way.
        steady = if (t != null && abs(t.cents) <= CLOSE) steady + 1 else if (t != null || last == null) 0 else steady
        if (t == null || steady < HOLD) return
        steady = 0
        ringing = t.hz
        softest = tuner.level
        last = null
        current++
        d.idle.sound(CHIME, 0.35f)
        if (current == count) over = d.seconds + 0.9 else tuner.only = current
    }

    /** Another string than the one that is meant: too far from it, and close to where that other one stands. */
    private fun other(t: Tuned): Int? {
        if (abs(t.cents) < 130) return null
        val sounds = want.open[current] + t.cents
        return (0 until count).filter { it != current && abs(want.open[it] - sounds) < 60 }.minByOrNull { abs(want.open[it] - sounds) }
    }

    fun frame(): Out? {
        if (over < 0) listen()
        val done = current == count
        val t = last
        val wrong = if (done) null else t?.let(::other)
        val name = if (done) "" else Words.STRINGS[current]
        val say = when {
            done -> "Every string is in tune" to 2
            !d.host.cableReady -> d.host.cable to 0
            t == null -> "Pluck it and let it ring" to 0
            wrong != null -> "That sounds like the ${Words.STRINGS[wrong]} string. Play the $name string" to 0
            abs(t.cents) <= CLOSE -> "There. Hold it" to 2
            else -> "${if (t.cents > 0) "Loosen" else "Tighten"} it: ${Words.steps(t.cents.roundToInt())} to go" to 1
        }
        val v = CheckScreen.View(
            if (done) "Ready to play" else "Play the open $name string",
            if (done) "" else "String ${current + 1} of $count. The next one comes when this one is in tune.",
            List(count) { Harmony.name((want.open[it] / 100.0).roundToInt()) }, List(count) { Words.STRINGS[it] }, current,
            say.first, say.second, if (done || wrong != null) null else t?.cents,
        )
        val wish = CheckScreen().draw(d.ui, v, d.strings, d.neck == Screen.Neck.FRETS_LOW_BELOW, d.settings.leftHanded)
        if (wish == CheckScreen.Wish.BACK) return Out.BACK
        if (wish == CheckScreen.Wish.HEAR && !done) hear()
        if (!done || d.seconds <= over) return null
        d.strung(bass, want)
        return Out.READY
    }

    /** The note that is wanted, on the built-in guitar. */
    private fun hear() {
        if (hearing) return
        hearing = true
        val s = current
        d.away(null, { GuitarSynth(d.rate, 5).render(listOf(Pluck(0.0, s, want.open[s] / 100.0, 2.4)), 2.5) }) { d.idle.sound(it, 0.6f); hearing = false }
    }

    private val CHIME = FloatArray(d.rate / 3) { i -> val t = i.toDouble() / d.rate; (listOf(880.0, 1320.0).withIndex().sumOf { (k, hz) -> if (t < k * 0.07) 0.0 else sin(2 * PI * hz * (t - k * 0.07)) * exp(-(t - k * 0.07) * 14) } * 0.35).toFloat() }

    private companion object {
        /** In tune, in hundredths of a half step, for so many frames. */
        const val CLOSE = 4.0
        const val HOLD = 22
    }
}
