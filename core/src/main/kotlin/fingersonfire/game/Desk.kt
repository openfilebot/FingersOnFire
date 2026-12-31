package fingersonfire.game

import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import fingersonfire.audio.Chimes
import fingersonfire.audio.Mix
import fingersonfire.audio.Pcm
import fingersonfire.audio.Player
import fingersonfire.audio.ToneChain
import fingersonfire.chart.FormatException
import fingersonfire.chart.Part
import fingersonfire.explore.Strung
import fingersonfire.fx.Recipe
import fingersonfire.gfx.Gfx
import fingersonfire.gfx.Lent
import fingersonfire.listen.LearnedOffset
import fingersonfire.listen.TimedRun
import fingersonfire.scene.Gear
import fingersonfire.scene.Look
import fingersonfire.scene.Screen
import fingersonfire.scene.Worn
import fingersonfire.time.SongClock
import fingersonfire.ui.Settings
import fingersonfire.ui.Ui

/** What every screen shares: the device, the settings, the sound going out and the guitar coming in. */
internal class Desk(val g: Gfx, val host: Host) {
    val rate = host.rate
    val ui = Ui(g, host.writer)
    val progress = Progress(host.store)
    val catalog = Catalog(host.store)
    val scores = Scores(host.store)
    val chimes by lazy { Chimes(host.rate) }
    var width = 0
    var height = 0
    /** Seconds of running time, at the frame being drawn. */
    var seconds = 0.0
    var pointerAt = -10.0

    // ---- slow things
    private val done = ConcurrentLinkedQueue<() -> Unit>()

    /** What the player waits for now, or null. */
    var busy: String? = null
        private set
    /** What went wrong last, in words for the player. */
    var note: String? = null
    private var turn = 0

    /** Does [job] elsewhere and then [then] here. With [saying], the player waits for it, and may turn back. */
    fun <T> away(saying: String?, job: () -> T, failed: () -> Unit = {}, then: (T) -> Unit) {
        if (saying != null) { if (busy != null) return; busy = saying }
        val mine = if (saying != null) ++turn else 0
        host.work {
            val r = try { Result.success(job()) } catch (e: FormatException) { Result.failure(e) } catch (e: OutOfMemoryError) { Result.failure(FormatException("There is not enough memory for this.")) }
            catch (e: Exception) { Result.failure(FormatException("That did not work (${e.javaClass.simpleName}).")) }
            done += {
                if (saying == null || mine == turn) {
                    if (saying != null) { busy = null; note = null }
                    r.fold(then) { note = it.message; failed() }
                }
            }
        }
    }

    /** The player does not want to wait any more. */
    fun giveUp() { turn++; busy = null }

    // ---- sound going out
    /** Plays the delay test, and keeps the output awake and counted between songs. */
    val idle = Player(Mix(listOf(Pcm(rate, ShortArray(2)))), emptyList(), SongClock(rate))
    @Volatile var onAir: Player? = null
    private var was: Player? = null
    val chain = ToneChain(rate)
    private val toEars = Pipe(rate / 2)
    private val own = FloatArray(8192)

    /** The next [n] frames, interleaved. Returns the count of all frames so far. Audio thread. */
    fun render(out: FloatArray, n: Int): Long {
        // The one before fades out first; the next then takes over the count exactly where it stands.
        val before = was
        val p = if (before != null && before !== onAir && before.sounding) before else onAir
        if (p !== was) { p?.from(idle.made); was = p }
        if (p != null) { p.render(out, n); idle.skip(n) } else idle.render(out, n)
        if (settings.hearGuitar) {
            val k = toEars.take(own, minOf(n, own.size), n * 2 + rate / 200)
            if (k > 0) chain.add(own, k, out, settings.guitarLevel)
        }
        return idle.made
    }

    // ---- the guitar coming in
    private val toGame = Pipe(rate * 4)
    private val chunk = FloatArray(4096)

    /** Frames of input taken so far, with those that were lost. */
    var heard = 0L
        private set
    /** The loudest of late, from 0 to 1. */
    var level = 0f
        private set

    /** What the input brought. Returns the count of all of it so far. Input thread. */
    fun input(x: FloatArray, n: Int): Long { if (settings.hearGuitar) toEars.put(x, n); return toGame.put(x, n) }

    /** Hands over what has come in: [take] is given the sound, its length, and how much was lost just before it. */
    fun listen(take: (FloatArray, Int, Long) -> Unit) {
        while (true) (done.poll() ?: break)()
        var top = 0f
        while (true) {
            val n = toGame.take(chunk, chunk.size, rate * 3)
            heard += toGame.lost
            if (n == 0) break
            for (i in 0 until n) top = max(top, abs(chunk[i]))
            take(chunk, n, toGame.lost)
            heard += n
        }
        level = max(top, level * 0.92f)
    }



    // ---- time
    /** The output frame that was heard when input frame [f] was played. */
    fun heardAt(f: Double): Double {
        val late = settings.guitarMs / 1000.0 * rate
        val o = host.output
        val i = host.input
        return (if (i.fitted && o.fitted) o.frameAt(i.nsAt(f)) else if (host.clocked) return Double.NEGATIVE_INFINITY else f) - late
    }

    /** The output frame heard when a picture drawn now is seen, at system time [ns]. */
    fun shownAt(ns: Long): Double = (if (host.output.fitted) host.output.frameAt(ns) else idle.made.toDouble()) + settings.screenMs / 1000.0 * rate

    /** The output frame that is being heard now. */
    fun heardNow(): Long = (if (host.output.fitted) host.output.frameAt((seconds * 1e9).toLong()) else idle.made.toDouble()).toLong()

    // ---- settings
    @Volatile var settings: Settings = SettingsText.read(host.store.read("settings"))
        private set
    var threshold = host.store.read("threshold")?.toFloatOrNull()?.takeIf { it in 0.0015f..0.03f } ?: 0.004f
        private set
    /** Where the guitar's delay in use comes from, in words. */
    var delayBy = host.store.read("delay") ?: ""
        private set
    var changed: () -> Unit = {}

    init { chain.threshold = threshold }

    fun change(s: Settings, by: String? = null) {
        val moved = s.guitarMs != settings.guitarMs
        if (moved || by != null) { delayBy = by ?: "Delay set by hand: ${s.guitarMs} ms"; host.store.write("delay", delayBy) }
        if (moved) runs.clear()
        settings = s
        host.store.write("settings", SettingsText.write(s))
        changed()
    }

    fun threshold(t: Float) { threshold = t; host.store.write("threshold", "$t"); chain.threshold = t }

    private val runs = ArrayList<TimedRun>()

    /** What is left of the guitar's delay, learned from playing. Returns what to tell the player when it changes. */
    fun learn(song: String, offs: List<Double>): String? {
        if (!settings.learnTiming) return null
        runs += TimedRun(song, offs, settings.guitarMs.toDouble())
        if (runs.size > 8) runs.removeAt(0)
        val to = LearnedOffset.decide(runs, settings.guitarMs.toDouble())?.roundToInt()?.coerceIn(-100, 250) ?: return null
        if (to == settings.guitarMs) return null
        val from = settings.guitarMs
        change(settings.copy(guitarMs = to), "Delay learned from your playing: $to ms")
        return "Your playing says the guitar's delay is $to ms, not $from. Changed."
    }

    // ---- how the player's guitar and bass are tuned, as last heard or told
    private fun name(bass: Boolean) = if (bass) "strung-bass" else "strung"
    fun strung(bass: Boolean): Strung = Strung.read(host.store.read(name(bass))) ?: Strung.standard(bass)
    fun strung(bass: Boolean, to: Strung) = host.store.write(name(bass), to.text())

    // ---- what the player does not want to see
    /** Names of things and of publishers. */
    val hidden = LinkedHashSet(host.store.read("hidden")?.lines()?.filter { it.isNotEmpty() } ?: emptyList())
    fun hides(id: String, owner: String) = id in hidden || owner.isNotEmpty() && "by $owner" in hidden
    fun hide(what: String?) { if (what == null) hidden.clear() else hidden += what; host.store.write("hidden", hidden.joinToString("\n").ifEmpty { null }) }

    // ---- gear
    var worn = Worn()
        set(w) { field = w; stale = true }
    var effects: Map<String, Recipe>? = null
    private var stale = true
    private var lent = Lent(g)
    private var ready: Gear? = null

    /** The gear in use, made ready once and kept. Never in the middle of a frame. */
    fun gear(): Gear {
        val r = ready
        if (r != null && !stale) return r
        lent.close()
        lent = Lent(g)
        stale = false
        return try { Gear(lent, worn, host.pictures, Look.STORM) } catch (e: FormatException) { note = e.message; worn = Worn(); stale = false; Gear(lent, worn, host.pictures, Look.STORM) }.also { ready = it }
    }

    val strings get() = Look.PALETTES[settings.palette]
    val neck get() = Screen.Neck.entries[settings.neck]

    /** Parts of the songs opened since the game began, for finding a riff in other songs. */
    val met = LinkedHashMap<String, Pair<String, List<Part>>>()
}
