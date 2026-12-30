package fingersonfire.audio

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
import kotlin.math.tanh
import fingersonfire.chart.num
import fingersonfire.chart.obj
import fingersonfire.chart.objects
import fingersonfire.chart.text

/** A sound for the guitar, from a few numbers. Each is from 0 to 1 unless it says otherwise. */
data class Tone(val name: String, val drive: Float, val bass: Float = 0.5f, val middle: Float = 0.5f, val treble: Float = 0.5f, val echo: Float = 0f, val echoTime: Float = 0.35f, val room: Float = 0.12f, val forBass: Boolean = false) {
    companion object {
        val CLEAN = Tone("Clean", 0.12f, 0.5f, 0.45f, 0.6f, room = 0.22f)
        val CRUNCH = Tone("Crunch", 0.45f, 0.5f, 0.55f, 0.55f)
        val LEAD = Tone("Lead", 0.78f, 0.5f, 0.65f, 0.55f, echo = 0.22f, room = 0.18f)
        val BASS = Tone("Bass", 0.2f, 0.6f, 0.5f, 0.45f, room = 0.04f, forBass = true)
        val BUILT_IN = listOf(CLEAN, CRUNCH, LEAD)

        /**
         * The nearest thing to each sound in a song's rigs.json, by name. It is a likeness, not the same gear:
         * the amplifier's gain and tone knobs are followed, and drive pedals, echoes and reverbs add theirs.
         */
        fun fromRigs(json: Any?): Map<String, Tone> = json.obj()["rigs"].objects().take(64).associate { r ->
            val blocks = r["blocks"].objects()
            fun knob(b: Map<String, Any?>, word: String): Float? = b["params"].obj().entries.firstOrNull { it.key.substringAfterLast('_').equals(word, true) }?.value?.num()?.toFloat()
            val amp = blocks.firstOrNull { it["role"].text() == "amp" } ?: emptyMap()
            val names = blocks.map { it["name"].text().lowercase() }
            fun any(vararg w: String) = names.count { n -> w.any { it in n } }
            // Tone knobs run from about -15 to 15, gain from 0 to 100.
            fun tone(w: String) = ((knob(amp, w) ?: 0f) / 30f + 0.5f).coerceIn(0f, 1f)
            val gain = ((knob(amp, "Gain") ?: 30f) / 100f).coerceIn(0f, 1f)
            val bass = r["instrument"].text() == "bass"
            val name = r["name"].text().ifEmpty { "Tone" }.take(60)
            name to Tone(name, (gain * 0.75f + any("dist", "drive", "fuzz", "boost", "screamer") * 0.22f).coerceIn(0.05f, 1f) * if (bass) 0.7f else 1f, tone("Bass"), tone("Mid"), tone("Treble"), if (any("delay", "echo") > 0) 0.25f else 0f, 0.35f, 0.08f + 0.16f * min(2, any("reverb", "chamber", "plate", "spring", "room")), bass)
        }
    }
}

/**
 * What the player hears of their own guitar: a gate, drive, tone controls, a speaker, echo and a room. It is
 * needed because the Real Tone Cable takes the guitar's only socket. It changes only what is heard; notes are
 * always judged on the raw signal. Runs on the audio thread and allocates nothing after construction.
 */
class ToneChain(private val rate: Int) {
    private class Filter { var b0 = 1f; var b1 = 0f; var b2 = 0f; var a1 = 0f; var a2 = 0f; private var z1 = 0f; private var z2 = 0f
        fun run(x: Float): Float { val y = b0 * x + z1; z1 = b1 * x - a1 * y + z2; z2 = b2 * x - a2 * y; return y }
        fun clear() { z1 = 0f; z2 = 0f }
        /** Raises or cuts around [hz]. */
        fun peak(rate: Int, hz: Double, q: Double, db: Double) { val a = 10.0.pow(db / 40); val w = 2 * PI * hz / rate; val s = sin(w) / (2 * q); set(1 + s * a, -2 * cos(w), 1 - s * a, 1 + s / a, -2 * cos(w), 1 - s / a) }
        fun low(rate: Int, hz: Double, q: Double = 0.707) { val w = 2 * PI * hz / rate; val s = sin(w) / (2 * q); val c = cos(w); set((1 - c) / 2, 1 - c, (1 - c) / 2, 1 + s, -2 * c, 1 - s) }
        fun high(rate: Int, hz: Double, q: Double = 0.707) { val w = 2 * PI * hz / rate; val s = sin(w) / (2 * q); val c = cos(w); set((1 + c) / 2, -(1 + c), (1 + c) / 2, 1 + s, -2 * c, 1 - s) }
        private fun set(x0: Double, x1: Double, x2: Double, y0: Double, y1: Double, y2: Double) { b0 = (x0 / y0).toFloat(); b1 = (x1 / y0).toFloat(); b2 = (x2 / y0).toFloat(); a1 = (y1 / y0).toFloat(); a2 = (y2 / y0).toFloat() }
    }

    private val tight = Filter(); private val bass = Filter(); private val middle = Filter(); private val treble = Filter()
    private val speaker = Array(4) { Filter() }
    private val upA = Filter(); private val upB = Filter(); private val downA = Filter(); private val downB = Filter()
    private val echo = FloatArray(rate)
    private var echoAt = 0
    private val combs = Array(4) { FloatArray(rate * intArrayOf(297, 371, 411, 437)[it] / 10_000) }
    private val combAt = IntArray(4)
    private val combLow = FloatArray(4)
    private var level = 0f
    private var open = 0f
    private var before = 0f

    /** Below this level (RMS) the guitar is taken to be at rest. From calibration. */
    @Volatile var threshold = 0.004f
    @Volatile private var wanted = Tone.CLEAN
    private var now: Tone? = null
    private var fade = 1f
    private var gain = 1f
    private var out = 1f

    var tone: Tone
        get() = wanted
        set(t) { wanted = t }

    init { for (f in listOf(upA, upB, downA, downB)) f.low(rate * 2, rate * 0.42) }

    private fun use(t: Tone) {
        now = t
        gain = exp(ln(2.0) * (0.5 + t.drive * 7.5)).toFloat() * 2.2f
        out = 0.20f / (0.42f + 0.58f * t.drive)
        tight.high(rate, if (t.forBass) 30.0 else 70.0 + 110 * t.drive)
        bass.peak(rate, if (t.forBass) 70.0 else 120.0, 0.7, (t.bass - 0.5) * 18)
        middle.peak(rate, if (t.forBass) 500.0 else 720.0, 0.8, (t.middle - 0.5) * 16)
        treble.peak(rate, if (t.forBass) 2200.0 else 3200.0, 0.7, (t.treble - 0.5) * 18)
        speaker[0].high(rate, if (t.forBass) 38.0 else 82.0, 0.9)
        speaker[1].peak(rate, if (t.forBass) 90.0 else 130.0, 1.1, 3.0)
        speaker[2].peak(rate, 2600.0, 1.2, if (t.forBass) 1.0 else 4.0)
        speaker[3].low(rate, if (t.forBass) 4200.0 else 5000.0, 0.8)
        for (f in listOf(tight, bass, middle, treble) + speaker) f.clear()
    }

    /** Straight up to a point, then bending over: never past 0.9, however hard the strings are hit. */
    private fun soft(v: Float) = if (abs(v) < 0.5f) v else (if (v < 0) -1 else 1) * (0.5f + 0.4f * tanh((abs(v) - 0.5f) / 0.4f))

    /** Adds the guitar [x], as it came in, to the stereo [mix]. */
    fun add(x: FloatArray, n: Int, mix: FloatArray, volume: Float) {
        if (now == null) use(wanted)
        for (i in 0 until n) {
            // A change of sound dips to silence and back, so that it never clicks.
            if (wanted !== now) { fade = max(0f, fade - 0.002f); if (fade == 0f) use(wanted) } else fade = min(1f, fade + 0.002f)
            val s = x[i]
            level += (abs(s) - level) * if (abs(s) > level) 0.02f else 0.0004f
            val target = if (level > threshold * 0.7f) 1f else if (level < threshold * 0.35f) 0f else open
            open += (target - open) * if (target > open) 0.01f else 0.0003f
            val t = now!!
            val v = tight.run(s) * gain * open
            // Twice the rate through the drive: otherwise its new overtones would fold back as false notes.
            var d = 0f
            for (k in 0..1) {
                val u = upB.run(upA.run(if (k == 0) (v + before) * 0.5f else v))
                val y = tanh(u + 0.18f * t.drive) - tanh(0.18f * t.drive)
                d = downB.run(downA.run(y))
            }
            before = v
            var y = treble.run(middle.run(bass.run(d))) * out
            for (f in speaker) y = f.run(y)
            // The dip comes before the echo and the room, or they would play the jump back later.
            y *= fade
            val e = echo[(echoAt - (t.echoTime * rate).toInt() + echo.size) % echo.size]
            echo[echoAt] = y + e * 0.35f
            if (++echoAt == echo.size) echoAt = 0
            y += e * t.echo
            var l = 0f
            var r = 0f
            for (c in 0..3) {
                val b = combs[c]
                val w = b[combAt[c]]
                combLow[c] += (w - combLow[c]) * 0.4f
                b[combAt[c]] = y * 0.25f + combLow[c] * 0.80f
                if (++combAt[c] == b.size) combAt[c] = 0
                if (c % 2 == 0) l += w else r += w
            }
            mix[2 * i] += soft(y + l * t.room * 2) * volume
            mix[2 * i + 1] += soft(y + r * t.room * 2) * volume
        }
    }
}
