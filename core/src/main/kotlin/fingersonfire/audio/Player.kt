package fingersonfire.audio

import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToLong
import kotlin.math.tanh
import fingersonfire.chart.Beat
import fingersonfire.time.SongClock

/**
 * Plays a song and everything on top of it: loops, speed, click, lead-in and effects.
 *
 * [render] belongs to the audio thread; it does not allocate or wait. Every other function may be called
 * from the game. Each change of position or speed is told to [clock] with its exact output frame. [pitch] is how many
 * times higher the song sounds than it was recorded.
 */
class Player(private val mix: Mix, beats: List<Beat>, private val clock: SongClock, pitch: Double = 1.0) {
    private sealed interface Order
    private class Start(val at: Double, val lead: Double, val quiet: Boolean) : Order
    private object Stop : Order
    private class Speed(val speed: Double) : Order
    private class Loop(val from: Double, val to: Double) : Order
    private class Sound(val wave: FloatArray, val left: Float, val right: Float, val at: Long, val song: Boolean) : Order

    private val orders = ConcurrentLinkedQueue<Order>()
    private val rate = mix.rate
    private val plan = Plan()
    private val stretcher = Stretcher(mix, plan, pitch)
    private val hop = FloatArray(Stretcher.HOP * 2)
    private var hopAt = Stretcher.HOP

    private var playing = false
    private var gain = 0f
    private var stopping = false
    private var after: Start? = null
    private var frame = 0L
    private var quietUntil = 0L
    private var speed = 1.0
    private var loopFrom = 0.0
    private var loopTo = 0.0
    private var told = 0L

    private val beatAt: DoubleArray
    private val beatFirst: BooleanArray
    private val tick = click(rate, false)
    private val tock = click(rate, true)
    private var awake = 1e-6f

    private val waves = arrayOfNulls<FloatArray>(VOICES)
    private val starts = LongArray(VOICES)
    private val lefts = FloatArray(VOICES)
    private val rights = FloatArray(VOICES)
    private val ends = LongArray(VOICES)
    private val ofSong = BooleanArray(VOICES)
    private var voice = 0

    /** The part on the built-in guitar, at its strikes. */
    @Volatile var guide: Guide? = null

    /** The click on the song's beats. */
    @Volatile var clicking = false

    /** Level of the song, apart from the click and effects. */
    @Volatile var level = 1f

    init {
        // Two bars are added ahead of the first beat, for counting in.
        val lead = if (beats.size > 1) (1..8).map { beats[0].time - it * (beats[1].time - beats[0].time) }.reversed() else emptyList()
        beatAt = (lead + beats.map { it.time }).toDoubleArray()
        beatFirst = (List(lead.size) { it % 4 == 0 } + beats.map { it.bar >= 0 }).toBooleanArray()
    }

    /** Plays from [at], starting [lead] seconds of song earlier; with [quiet] only the click is heard until then. */
    fun play(at: Double, lead: Double = 0.0, quiet: Boolean = false) { orders += Start(at, max(0.0, lead), quiet) }

    fun stop() { orders += Stop }

    fun speed(speed: Double) { orders += Speed(speed.coerceIn(MIN_SPEED, MAX_SPEED)) }

    /** Goes round between two song times until [endLoop]. */
    fun loop(from: Double, to: Double) {
        require(to - from >= MIN_LOOP) { "a loop needs at least $MIN_LOOP s" }
        orders += Loop(from, to)
    }

    fun endLoop() { orders += Loop(0.0, 0.0) }

    /** Plays a short mono sound at once. [pan] goes from -1, left, to 1, right. */
    /** From output frame [at] on, or at once; with [song] it ends when the song is stopped. */
    fun sound(wave: FloatArray, gain: Float = 1f, pan: Float = 0f, at: Long = Long.MIN_VALUE, song: Boolean = false) {
        orders += Sound(wave, gain * minOf(1f, 1f - pan), gain * minOf(1f, 1f + pan), at, song)
    }

    /** Takes over the output at frame [at], before its first [render]. Audio thread. */
    fun from(at: Long) { frame = at; made = at }

    /** Lets [n] frames pass that another player made. Audio thread. */
    fun skip(n: Int) { frame += n; made = frame }

    /** Still playing or fading. Audio thread. */
    val sounding get() = playing

    /** The next output frame to be made. */
    @Volatile var made = 0L
        private set

    /** Writes the next [n] frames, interleaved. */
    fun render(out: FloatArray, n: Int) {
        while (true) obey(orders.poll() ?: break)
        for (i in 0 until n) {
            var l = 0f
            var r = 0f
            if (playing) {
                if (hopAt == Stretcher.HOP) fill()
                l = hop[2 * hopAt]
                r = hop[2 * hopAt + 1]
                hopAt++
                gain = if (stopping) max(0f, gain - FADE) else if (frame + i < quietUntil) 0f else minOf(1f, gain + FADE)
                l *= gain * level
                r *= gain * level
                if (stopping && gain == 0f) halt(frame + i + 1)
            }
            out[2 * i] = l
            out[2 * i + 1] = r
        }
        var top = 0f
        for (v in 0 until VOICES) voice(v, out, n)
        for (i in 0 until 2 * n) {
            val x = abs(out[i])
            if (x > top) top = x
            if (x > KNEE) out[i] = (KNEE + (1 - KNEE) * tanh((x - KNEE) / (1 - KNEE))) * if (out[i] < 0) -1 else 1
        }
        // An output fed pure silence may be put to sleep, and its clock then jumps when sound returns.
        if (top == 0f && n > 0) { out[0] = awake; out[1] = awake; awake = -awake }
        frame += n
        made = frame
    }

    private fun obey(o: Order) {
        when (o) {
            is Start -> if (playing) { after = o; stopping = true } else start(o, frame)
            Stop -> if (playing) { after = null; stopping = true }
            is Speed -> { speed = o.speed; if (playing) replan() }
            is Loop -> {
                loopFrom = o.from
                loopTo = o.to
                if (playing && !stopping) {
                    if (o.to > o.from && plan.at(stretcher.settled) >= o.to) { after = Start(o.from, 0.0, false); stopping = true } else replan()
                }
            }
            is Sound -> say(o.wave, if (o.at == Long.MIN_VALUE) frame else o.at, o.left, o.right, o.song)
        }
    }

    private fun start(s: Start, at: Long) {
        playing = true
        stopping = false
        gain = 0f
        quietUntil = if (s.quiet) at + (s.lead / speed * rate).roundToLong() else 0
        plan.begin(at, s.at - s.lead)
        stretcher.restart(at)
        hopAt = Stretcher.HOP
        clock.change(at, plan.at(at), speed)
        told = at
    }

    private fun halt(at: Long) {
        for (v in 0 until VOICES) if (waves[v] != null && ofSong[v]) ends[v] = at
        playing = false
        stopping = false
        val next = after
        after = null
        if (next != null) start(next, at) else clock.change(at, plan.at(at), 0.0)
    }

    /** From the first frame that is not already stretched, go on with the current speed and loop. */
    private fun replan() = plan.turn(stretcher.settled)

    private fun fill() {
        var from = stretcher.produced
        stretcher.next(hop)
        hopAt = 0
        val end = stretcher.produced
        while (from < end) {
            val event = plan.next(told)
            val to = minOf(event, end)
            if (from < to) { clicks(from, to); guide(from, to) }
            if (event >= end) break
            clock.change(event, plan.at(event), plan.speedAt(event))
            told = event
            from = event
        }
    }

    /** Clicks for the beats in a stretch of output with no jump in it. */
    private fun clicks(from: Long, to: Long) {
        if (!clicking && from >= quietUntil) return
        val a = plan.at(from)
        val v = plan.speedAt(from)
        val b = a + (to - from) / rate.toDouble() * v
        var lo = 0
        var hi = beatAt.size
        while (lo < hi) { val m = (lo + hi) ushr 1; if (beatAt[m] < a - 1e-9) lo = m + 1 else hi = m }
        while (lo < beatAt.size && beatAt[lo] < b - 1e-9) {
            say(if (beatFirst[lo]) tock else tick, from + ((beatAt[lo] - a) / v * rate).roundToLong(), 1f, 1f)
            lo++
        }
    }

    /** The guide's strikes in a stretch of output with no jump in it. */
    private fun guide(from: Long, to: Long) {
        val g = guide ?: return
        if (g.level <= 0f || from < quietUntil) return
        val a = plan.at(from)
        val v = plan.speedAt(from)
        val b = a + (to - from) / rate.toDouble() * v
        var lo = 0
        var hi = g.at.size
        while (lo < hi) { val m = (lo + hi) ushr 1; if (g.at[m] < a - 1e-9) lo = m + 1 else hi = m }
        while (lo < g.at.size && g.at[lo] < b - 1e-9) {
            g.waves[lo]?.let { say(it, from + ((g.at[lo] - a) / v * rate).roundToLong(), g.level, g.level, true) }
            lo++
        }
    }

    private fun say(wave: FloatArray, at: Long, left: Float, right: Float, song: Boolean = false) {
        var v = voice
        for (k in 0 until VOICES) if (waves[(voice + k) % VOICES] == null) { v = (voice + k) % VOICES; break }
        voice = (v + 1) % VOICES
        waves[v] = wave; starts[v] = at; lefts[v] = left; rights[v] = right; ends[v] = Long.MAX_VALUE; ofSong[v] = song
    }

    private fun voice(v: Int, out: FloatArray, n: Int) {
        val w = waves[v] ?: return
        val first = (frame - starts[v]).toInt()
        for (i in max(0, -first) until n) {
            val k = first + i
            if (k >= w.size) { waves[v] = null; return }
            val past = frame + i - ends[v]
            val a = if (past <= 0) 1f else 1 - past * FADE
            if (a <= 0f) { waves[v] = null; return }
            out[2 * i] += w[k] * lefts[v] * a
            out[2 * i + 1] += w[k] * rights[v] * a
        }
    }

    /** The route, as pieces of steady speed, each with its loop. A change adds a piece; heard ones are kept. */
    private inner class Plan : Route {
        private val from = LongArray(PIECES)
        private val song = DoubleArray(PIECES)
        private val pace = DoubleArray(PIECES) { 1.0 }
        private val a = DoubleArray(PIECES)
        private val b = DoubleArray(PIECES)
        private var count = 1

        fun begin(at: Long, song: Double) { count = 0; add(at, song) }

        fun turn(at: Long) {
            val s = at(at)
            if (from[(count - 1) % PIECES] == at) count--
            add(at, s)
        }

        private fun add(at: Long, s: Double) {
            val k = count++ % PIECES
            from[k] = at; song[k] = s; pace[k] = speed; a[k] = loopFrom
            b[k] = if (s < loopTo) loopTo else 0.0
        }

        private fun piece(frame: Long): Int {
            var k = count - 1
            while (k > 0 && k > count - PIECES && from[k % PIECES] > frame) k--
            return k
        }

        private fun straight(k: Int, frame: Long) = song[k] + (frame - from[k]) / rate.toDouble() * pace[k]

        override fun at(frame: Long): Double {
            val k = piece(frame) % PIECES
            val p = straight(k, frame)
            return p - wrapsAt(p, a[k], b[k]) * (b[k] - a[k])
        }

        fun speedAt(frame: Long) = pace[piece(frame) % PIECES]

        /** The next frame after [after] at which the route bends: a new piece, or the loop coming round. */
        fun next(after: Long): Long {
            val n = piece(after)
            val piece = if (n + 1 < count) from[(n + 1) % PIECES] else Long.MAX_VALUE
            val k = n % PIECES
            if (b[k] <= a[k]) return piece
            val done = wrapsAt(straight(k, after), a[k], b[k])
            val target = b[k] + done * (b[k] - a[k])
            var f = max(after + 1, from[k] + ((target - song[k]) / pace[k] * rate).roundToLong() - 1)
            while (wrapsAt(straight(k, f), a[k], b[k]) <= done) f++
            return minOf(f, piece)
        }
    }

    companion object {
        const val MIN_SPEED = 0.25
        const val MAX_SPEED = 1.5
        const val MIN_LOOP = 0.25
        private const val VOICES = 32
        private const val PIECES = 16
        private const val FADE = 1f / 240
        private const val KNEE = 0.9f
    }
}
