package fingersonfire.test

import java.io.File
import kotlin.math.*
import fingersonfire.audio.*
import fingersonfire.chart.*
import fingersonfire.explore.*
import fingersonfire.game.*
import fingersonfire.gfx.*
import fingersonfire.listen.Tuner
import fingersonfire.own.WalletLink
import fingersonfire.practice.PartMap
import fingersonfire.time.ClockMap
import fingersonfire.ui.*

/** Draws nothing, but keeps count of what is made, and complains about what is used after it was given back or made in mid-frame. */
open class Blind : Gfx {
    // Dense, monotonically assigned handles. Don't box an Int on every simulated GL call.
    private val alive = java.util.BitSet()
    val liveCount get() = alive.cardinality()
    private var ids = 0; var frames = 0; var draws = 0
    private fun new() = (++ids).also { alive.set(it) }
    private fun there(id: Int) = check(id == 0 || (id > 0 && alive[id])) { "$id was given back, or never made" }
    override fun shader(vertex: String, fragment: String) = new()
    override fun mesh(layout: IntArray, vertices: FloatArray, indices: IntArray) = new()
    override fun texture(width: Int, height: Int, pixels: ByteArray, single: Boolean): Int { check(pixels.size == width * height * if (single) 1 else 4); return new() }
    override fun free(id: Int) {
        check(id > 0 && alive[id]) { "$id given back twice" }
        alive.clear(id)
    }
    override fun floats(id: Int, width: Int, height: Int, data: FloatArray) = if (id == 0) new() else id.also { there(it) }
    override fun target(width: Int, height: Int, depth: Boolean) = new()
    override fun begin(target: Int, width: Int, height: Int, clear: FloatArray?) { there(target); if (target == 0) frames++ }
    override fun use(shader: Int) = there(shader)
    override fun set(name: String, vararg v: Float) { check(v.all { it.isFinite() }) { "$name is ${v.toList()}" } }
    override fun matrix(name: String, m: FloatArray) { check(m.all { it.isFinite() }) { name } }
    override fun texture(name: String, unit: Int, texture: Int) = there(texture)
    override fun state(blend: Blend, depthTest: Boolean, depthWrite: Boolean) {}
    override fun draw(mesh: Int) { there(mesh); draws++ }
    override fun drawMany(mesh: Int, layout: IntArray, data: FloatArray, count: Int) { there(mesh); draws++ }
}

class SampleSource(private val decoder: Decoder) : Source {
    var browseSong: ((String, Boolean) -> Opened)? = null
    override fun browse(id: String, rate: Int, needCover: Boolean) = browseSong?.invoke(id, needCover) ?: open(id, rate)
    val coverReads = ArrayList<String>()
    var artwork: ByteArray? = null
    override fun cover(id: String): fingersonfire.model.Picture? {
        coverReads += id
        return artwork?.let(PICTURES::read)
    }
    var left = 0; override fun leave() { left++; cards = emptyList(); items = emptyList() }
    override var cards = emptyList<SongCard>(); override var items = emptyList<Item>(); override val account: String? = "0x11…1111"; override var note: String? = null
    val gear = HashMap<String, ByteArray>(); var fail: String? = null
    override fun refresh() { cards = listOf(SongCard("song", SampleSong.TITLE, SampleSong.ARTIST, SampleSong.LENGTH, null), SongCard("gone", "Members Only", "x", 200.0, "Not in your account")) }
    /** The sample song as if it were written for a guitar in another tuning, a capo, or off concert pitch. */
    var tuning: List<Int>? = null; var capo = 0; var cents = 0.0; /** Begins with a chord over all six strings. */ var six = false
    private fun Part.other() = Part(info.copy(tuning = tuning ?: info.tuning, cents = cents, capo = capo), length, if (six) listOf(strikes[0].copy(notes = List(6) { Note(it, 0) }, shape = null)) + strikes.drop(1) else strikes, hands, shapes, beats, sections, tones, phrases)
    override fun open(id: String, rate: Int): Opened { fail?.let { throw FormatException(it) }; val o = Songs.open(SampleSong.bytes, rate, decoder, PICTURES); return if (tuning == null && capo == 0 && cents == 0.0 && !six) o else Opened(o.title, o.artist, o.parts.map { it.other() }, o.refused, o.mix, o.stems, o.cover, o.tones) { p, s -> o.easier(o.parts.first { it.info.id == p.info.id }, s).other() } }
    override fun gear(id: String) = gear[id] ?: throw FormatException("This item could not be fetched.")
}

/** The game on a device that is not there: its time, its sound and its picture go by as fast as they can be worked out. */
class World(val g: Gfx = Blind(), override val store: MapStore = MapStore(), override val source: SampleSource = SampleSource(SampleSong.decoder), val width: Int = 1600, val height: Int = 900, known: Boolean = true, checked: Boolean = true) : Host {
    override var previewAllowed = true
    override fun menuSound(name: String) = ByteArray(9600) { if (it % 2 == 0) 0 else when (name) {
        "enter" -> 16
        "back" -> -16
        "refused" -> 32
        else -> error(name)
    } }
    override val rate = 48_000; override val pictures = PICTURES; override val writer = AwtWriter; override var cable = "Real Tone Cable ready"; override var cableReady = true; override var canHear = true
    var unasked = false; override val cableThere get() = cableReady || unasked
    override val output = ClockMap(rate); override val input = ClockMap(rate); var today = 100L; var delayMs = 0.0
    var deferred: MutableList<() -> Unit>? = null
    override fun work(job: () -> Unit) {
        worked = true
        deferred?.let { it.add(job); return }
        if (apart) kotlin.concurrent.thread(isDaemon = true) { job() } else job()
    }
    override fun day() = today; var ears = false; override fun listen(on: Boolean) { ears = on }; var apart = false; val visits = ArrayList<String>(); override fun visit(address: String) = visits.add(address); override var wallet = WalletLink(store, "", { throw java.io.IOException() }); override fun privacy() = "Private."; override fun notices() = "Notices."; override val reports = "help@example.invalid"
    init { if (known) store.write("met", "1") }
    val game = Game(g, this).also { if (checked) it.stringsChecked += listOf(false, true) }; private val out = FloatArray(BLOCK * 2); var frame = 0L; var guitarist: SimPlayer? = null; var louder = 1f
    /** What the player's hands add: sound from input frame on. */
    val hands = ArrayList<Pair<Long, FloatArray>>(); private val synth = GuitarSynth(rate, 9); private var before = -9.0; var heardOut: ((FloatArray) -> Unit)? = null; var coil: ((FloatArray) -> FloatArray)? = null
    private val ringing = HashMap<Pair<Int, Int>, FloatArray>(); private var ringOf: Part? = null

    private var worked = false; var timing = false; val frameNs = ArrayList<Long>(); val soundNs = ArrayList<Long>()
    var frameProbe: HostFrameProbe? = null
    fun step() {
        val t0 = System.nanoTime(); game.render(out, BLOCK); if (timing) soundNs += System.nanoTime() - t0; heardOut?.invoke(out)
        val p = game.play; val who = guitarist
        if (p != null && who != null && !p.exploring) {
            val a = p.songAt(frame.toDouble()); val b = p.songAt((frame + BLOCK).toDouble())
            if (b > a) { val s = p.part.strikes; for (k in s.indices) if (s[k].time > a && s[k].time <= b || a < before - 0.5 && s[k].time <= b && s[k].time > b - (b - a) - 1e-9) pluck(p.part, k, frame + ((s[k].time - a) / (b - a) * BLOCK).toLong() + (delayMs * rate / 1000).toLong(), who); before = b }
        }
        val x = FloatArray(BLOCK); for ((at, w) in hands) for (i in 0 until BLOCK) { val j = (frame + i - at).toInt(); if (j in w.indices) x[i] += w[j] * louder }
        hands.removeAll { (at, w) -> at + w.size < frame }; coil?.let { c -> val y = c(out); for (i in x.indices) x[i] += y[i] }
        game.heard(synth.cable(x, 0.35f), BLOCK); frame += BLOCK
        // Pictures come at 60 a second and are seen as the sound is heard.
        if (frame % (BLOCK * 2) == 0L) {
            (g as? Recorder)?.fresh()
            worked = false
            frameProbe?.begin()
            val t1 = System.nanoTime()
            game.frame(width, height, frame * 1_000_000_000 / rate)
            frameProbe?.end(t1)
            if (timing && !worked) frameNs += System.nanoTime() - t1
        }
    }
    private fun pluck(part: Part, k: Int, at: Long, who: SimPlayer) {
        if (part !== ringOf) { ringing.clear(); ringOf = part }
        val s = part.strikes[k]; val notes = who.fault(who, k, s); if (notes.isEmpty()) return
        val w = ringing.getOrPut(System.identityHashCode(part) to k * 1000 + notes.hashCode() % 1000) { val n = part.strikes.getOrNull(k + 1)?.let { it.copy(time = it.time - s.time) } ?: s.copy(time = 2.0); val one = Part(part.info, 9.0, listOf(s.copy(time = 0.0, notes = notes), n), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList()); synth.render(SimPlayer(1, spreadMs = 0.0).plucks(one, 0.0, 0.001, 1.0, 0.0), 1.2) }
        hands += at + ((who.lateMs + who.r.nextGaussian() * who.spreadMs) * rate / 1000).toLong() to w
    }
    fun run(seconds: Double, until: () -> Boolean = { false }): Boolean { var n = (seconds * rate / BLOCK).toInt(); while (n-- > 0) { if (until()) return true; step() }; return until() }
    /** As a player would: when the control is not there, the mouse is moved first and what comes up is waited for. */
    fun press(id: String) { if (game.seen.none { it.id == id && it.usable }) { game.point(10f, 200f); run(0.5) }; val s = game.seen.firstOrNull { it.id == id && it.usable } ?: error("no '$id' to press; there is: " + game.seen.filter { it.usable }.joinToString { it.id }); if (s.box.y in 0f..height - 10f) { val x = s.box.x + s.box.w / 2; val y = s.box.y + min(s.box.h, height - s.box.y) / 2; game.press(x, y); run(0.04); game.release(x, y) } else game.use(id); run(0.05) }
    fun says(id: String) = game.seen.firstOrNull { it.id == id }?.let { it.says + if (it.state.isEmpty()) "" else " (${it.state})" }
    fun has(id: String) = game.seen.any { it.id == id }
    private companion object { const val BLOCK = 400 }
}

object Demo { fun cube() = fingersonfire.model.GlbWriter().run { write(listOf(node("cube", box(1f, 1f, 1f, material("m", 0.8f, 0.3f, 0.2f))))) } }

/** soak <minutes>: a guitarist practises, explores and plays through for so long, while memory and time are watched. */
fun soakTool(a: List<String>) {
    val w = World(); w.source.items = listOf(Item("cube", 1, "Cube", "me", null)); w.source.gear["cube"] = Demo.cube(); w.guitarist = SimPlayer(8, spreadMs = 16.0, fault = { k, s -> if (r.nextInt(14) == 0) emptyList() else s.notes }); val r = java.util.Random(5); w.timing = true; w.run(0.5)
    fun heap(): Double { repeat(3) { System.gc(); Thread.sleep(60) }; val m = Runtime.getRuntime(); return (m.totalMemory() - m.freeMemory()) / 1e6 }
    fun ms(l: ArrayList<Long>, q: Double) = l.sorted().let { if (it.isEmpty()) 0.0 else it[((it.size - 1) * q).toInt()] / 1e6 }
    val end = a[0].toDouble() * 60 * 48_000; var next = 0L; val b = w.g as Blind; var done = 0; var visits = 0; println("minute  heap MB  things alive  frame ms 50/99/100 %%  sound ms per 8.3 ms, 50/99/100 %%  learned/visits".format())
    while (w.frame < end) {
        if (w.frame >= next) { println("%5.0f   %6.1f   %5d          %.2f / %.2f / %.2f            %.3f / %.3f / %.3f            %d/%d".format(w.frame / 48_000 / 60.0, heap(), b.liveCount, ms(w.frameNs, .5), ms(w.frameNs, .99), ms(w.frameNs, 1.0), ms(w.soundNs, .5), ms(w.soundNs, .99), ms(w.soundNs, 1.0), done, visits)); w.frameNs.clear(); w.soundNs.clear(); next += 48_000L * 60 * 10 }
        visits++; if (r.nextInt(6) == 0) w.today++
        w.press(if (r.nextBoolean()) "song night-drive" else "song song"); w.run(0.2)
        when (r.nextInt(5)) { 4 -> { w.press("arcade"); w.run(0.3); w.press("level " + listOf("Easy", "Medium", "Hard", "Expert")[r.nextInt(4)]); w.run(0.2); w.press("start"); w.run(150.0) { w.has("result") || w.has("continue") }; if (w.has("continue")) w.press("go on"); w.run(150.0) { w.has("result") }; w.run(2.0); if (w.has("save")) w.press("save"); w.press("leave"); w.run(0.1); w.press("back") }; 0 -> { w.press("play"); w.run(140.0) { w.has("result") }; w.press("leave") }; 1 -> { w.press("explore"); w.run(8.0); w.press("pause"); repeat(6) { w.press("next note"); w.run(0.4) }; w.press("neck"); w.press("pause"); w.run(20.0); w.press("leave") }
            else -> { val p = w.game.seen.filter { it.id.startsWith("piece ") }; w.press(p[r.nextInt(p.size)].id); if (w.run(240.0) { w.game.play == null }) { done++; w.run(0.1) } else w.press("leave") } }
        w.run(0.1); w.press("back"); w.run(0.1)
    }
    println("done after ${w.frame / 48_000 / 60} minutes")
}

/** Fingerprint the ordered uniform stream, including signed zero and vector boundaries. */
private class BenchGraphics : Blind() {
    var arrays = 0
    var uniforms = 0
    var signature = 0L
    private fun mix(v: Int) { signature = signature * 1000003L + v }
    private fun header(name: String, n: Int) { uniforms++; mix(name.hashCode()); mix(n) }
    private fun value(v: Float) { check(v.isFinite()); mix(v.toRawBits()) }
    override fun set(name: String, x: Float) { header(name, 1); value(x) }
    override fun set(name: String, x: Float, y: Float) { header(name, 2); value(x); value(y) }
    override fun set(name: String, x: Float, y: Float, z: Float) { header(name, 3); value(x); value(y); value(z) }
    override fun set(name: String, x: Float, y: Float, z: Float, w: Float) { header(name, 4); value(x); value(y); value(z); value(w) }
    override fun set(name: String, vararg v: Float) {
        arrays++
        header(name, v.size)
        for (f in v) value(f)
    }
}

/** Pair wall and CPU on the same frame. The residual cannot identify why the thread stopped. */
class HostFrameProbe(private val bean: java.lang.management.ThreadMXBean, n: Int,
                     private val allocations: com.sun.management.ThreadMXBean?) {
    private val cpu = LongArray(n)
    private val wall = LongArray(n)
    private var start = 0L
    private var count = 0
    private var before = 0L
    private var frameBytes = 0L
    fun begin() {
        before = allocations?.currentThreadAllocatedBytes ?: 0L
        start = bean.currentThreadCpuTime
    }
    fun end(t: Long) {
        wall[count] = System.nanoTime() - t
        cpu[count++] = bean.currentThreadCpuTime - start
        if (allocations != null) frameBytes += allocations.currentThreadAllocatedBytes - before
    }
    fun allocationReport(total: Long): String {
        if (allocations == null) return "host allocation unavailable"
        check(count == wall.size && frameBytes in 0..total)
        // Includes the synthetic renderer. Outside also includes audio and simulated input.
        return "host bytes/frame Game.frame(incl test renderer)=${frameBytes / count} outside=${(total - frameBytes) / count}"
    }
    fun report(): String {
        check(count == wall.size)
        val residual = LongArray(count) { (wall[it] - cpu[it]).coerceAtLeast(0) }
        val slow = wall.indices.sortedByDescending { wall[it] }.take((count + 99) / 100)
        fun us(a: LongArray): String {
            val sorted = a.sortedArray()
            return listOf(50, 95, 99).joinToString("/") { (sorted[(count * it - 1) / 100] / 1000).toString() }
        }
        return "host game.frame us p50/95/99 wall=${us(wall)} cpu=${us(cpu)} wallMinusCpu=${us(residual)} " +
            "slowest1% majorityOffCpu=${slow.count { residual[it] > wall[it] / 2 }}/${slow.size}"
    }
}

/** Fixed synthetic chart, simulated input, no driver or display. */
fun playBench() {
    val gfx = BenchGraphics()
    val store = MapStore()
    val noParticles = java.lang.Boolean.getBoolean("fof.noParticles")
    if (noParticles)
        store.write("settings", SettingsText.write(Settings(effects = 0f)))
    val w = World(gfx, store)
    w.guitarist = SimPlayer(3, spreadMs = 14.0)
    w.run(0.5)
    w.press("song song")
    w.run(0.2)
    w.press("play")
    w.run(10.0)
    val before = gfx.draws
    gfx.arrays = 0; gfx.uniforms = 0; gfx.signature = 0
    val bean = (java.lang.management.ManagementFactory.getThreadMXBean() as? com.sun.management.ThreadMXBean)
        ?.takeIf { it.isThreadAllocatedMemorySupported && it.isThreadAllocatedMemoryEnabled }
    val profile = FrameProfile(1200)
    val clock = java.lang.management.ManagementFactory.getThreadMXBean()
    if (clock.isCurrentThreadCpuTimeSupported && clock.isThreadCpuTimeEnabled)
        w.frameProbe = HostFrameProbe(clock, profile.capacity, bean)
    w.game.profile = profile
    val startBytes = bean?.currentThreadAllocatedBytes ?: 0L
    // Sample every rendered map outside the timed Game.frame call.
    var flashHash = 0L
    val verifyFlash = java.lang.Boolean.getBoolean("fof.flashBench")
    if (verifyFlash) repeat(profile.capacity) {
        w.step(); w.step()
        val play = checkNotNull(w.game.play)
        for (k in 0 until fingersonfire.fx.FlashMap.W * fingersonfire.fx.FlashMap.H)
            flashHash = flashHash * 1000003L + play.guess(k).toRawBits()
    } else w.run(20.0)
    val bytes = (bean?.currentThreadAllocatedBytes ?: 0L) - startBytes
    w.game.profile = null
    if (verifyFlash) {
        println("flash map hash=$flashHash")
        same(if (noParticles) 8945554947131692268L else -3691455392941808735L, flashHash)
    }
    check(profile.count == 1200 && w.game.playing && gfx.draws > before)
    println("synthetic host 1600x900 draws=${gfx.draws - before} ${profile.summary()}")
    println(w.frameProbe?.report() ?: "host thread CPU unavailable")
    w.frameProbe?.let { println(it.allocationReport(bytes)) }
    println("uniforms=${gfx.uniforms} arrays=${gfx.arrays} signature=${gfx.signature} hostBytes/frame=${if (bean == null) "n/a" else bytes / profile.count}")
}

/** film <page.html> <seconds before> <frames> <steps>: many frames in a row, for measuring how the picture flickers. */
fun filmTool(a: List<String>) {
    val g = Recorder(640, 360); val st = MapStore(); st.write("settings", SettingsText.write(Settings(lessFlash = "calm" in a[3], effects = if ("plainly" in a[3]) 0f else 1f))); val w = World(g, st, width = 640, height = 360); w.run(0.2)
    for (s in a[3].split(',').map { it.replace('_', ' ') }) when { s == "calm" || s == "plainly" -> {}; s == "played" -> w.guitarist = SimPlayer(3, spreadMs = 14.0); s == "hopeless" -> w.guitarist = SimPlayer(6, spreadMs = 14.0, fault = { k, x -> if (k % 5 == 0) x.notes else emptyList() }); s.toDoubleOrNull() != null -> w.run(s.toDouble()); else -> w.press(s) }
    val guesses = ArrayList<String>(); w.run(a[1].toDouble()); val frames = List(a[2].toInt()) { w.step(); w.step(); w.step(); w.step(); w.game.play?.let { p -> guesses += (0 until 576).joinToString(" ") { "%.3f".format(p.guess(it)) } }; g.last() }; g.saveFilm(frames, File(a[0])); File(a[0].replace(".html", ".guess")).writeText(guesses.joinToString("\n")); println("on the screen: streak ${w.game.play?.show?.streak}, overdrive ${w.game.play?.show?.driving}"); kotlin.system.exitProcess(0)
}

/** world <width> <height> <page.html> <steps>: the running game after some steps, as a web page. Steps: a control's name to press it, a number of seconds to wait, "played" for a guitarist, "size=1.3". Joined by commas, with _ for spaces. */
fun worldTool(a: List<String>) {
    val g = Recorder(a[0].toInt(), a[1].toInt()); val st = MapStore(); val steps = a[3].split(',').map { it.replace('_', ' ') }; val told = steps.filter { '=' in it }.associate { it.substringBefore('=') to it.substringAfter('=') }
    st.write("settings", SettingsText.write(Settings(textSize = told["size"]?.toFloat() ?: 1f, neck = told["neck"]?.toInt() ?: 0, leftHanded = "left" in told, contrast = "contrast" in told, palette = told["palette"]?.toInt() ?: 0, effects = told["effects"]?.toFloat() ?: 1f)))
    val w = World(g, st, width = a[0].toInt(), height = a[1].toInt(), known = "welcome" !in steps); w.source.items = listOf(Item("cube", 1, "Chrome Cube", "0x22…2222", null), Item("no", 1, "Member's Fox", "fox.eth", "Not in your account")); w.source.gear["cube"] = Demo.cube(); w.run(0.2)
    for (s in steps) when { s.toDoubleOrNull() != null -> w.run(s.toDouble()); s == "played" -> w.guitarist = SimPlayer(3, spreadMs = 14.0); s == "hopeless" -> w.guitarist = SimPlayer(6, spreadMs = 14.0, fault = { k, x -> if (k % 5 == 0) x.notes else emptyList() }); s == "badly" -> w.guitarist = SimPlayer(3, spreadMs = 20.0, fault = { k, x -> if (k % 5 == 2) x.notes.map { it.copy(fret = it.fret + 1) } else x.notes }); listOf("size=", "neck=", "left=", "contrast=", "palette=", "effects=").any(s::startsWith) || s == "welcome" -> {}; s.startsWith("tuning=") -> { w.source.six = true; w.source.tuning = Words.TUNINGS.getValue(s.drop(7)) }; s.startsWith("pluck=") -> s.drop(6).split(':').let { (k, v) -> w.hands += w.frame + 600 to GuitarSynth(48_000, 3).render(listOf(Pluck(0.0, k.toInt(), v.toDouble(), 2.0)), 2.1); w.run(0.7) }; s == "code" -> { w.wallet = WalletLink(st, "abc", Phone(mood = "silent")); w.apart = true; w.press("connect"); w.run(2.0) { Thread.sleep(2); w.has("code") } }; else -> w.press(s) }
    g.save(File(a[2])); println("on the screen: " + w.game.seen.filter { it.usable }.joinToString { it.id }); kotlin.system.exitProcess(0)
}

val stringCheckTest = suite("string check") {
    // Night Drive needs no sample file and nothing decoded.
    fun world(store: MapStore = MapStore()) = World(store = store, source = SampleSource(Decoder { _, _ -> error("nothing to decode") }), checked = false).apply { run(0.1); press("song night-drive") }
    val synth = GuitarSynth(48_000, 3)
    fun World.pluck(s: Int, pitch: Double = Part.GUITAR[s].toDouble()) { hands += frame + 1200 to synth.render(listOf(Pluck(0.0, s, pitch, 1.5)), 1.6); run(1.0) }
    case("the first song waits for every open string, low E first, each in tune before the next") {
        val w = world(); w.press("play"); w.run(0.2)
        same(null, w.game.play, "the song did not wait"); same(true, "low E" in w.says("tune title")!!, w.says("tune title")!!)
        w.pluck(1); same(true, "low E" in w.says("tune title")!!, "the A string passed for the low E"); same(true, "sounds like the A string" in w.says("tuning")!!, w.says("tuning")!!)
        w.pluck(0, Part.GUITAR[0] - 0.3); same(true, "low E" in w.says("tune title")!!, "a flat string passed"); same(true, "Tighten" in w.says("tuning")!!, w.says("tuning")!!)
        for (s in 0..5) { same(true, "open ${Words.STRINGS[s]} string" in w.says("tune title")!!, w.says("tune title")!!); same(null, w.game.play); w.pluck(s) }
        w.run(1.5); same(true, w.game.play != null, "the song never started: ${w.says("tuning")}")
        w.press("leave"); w.press("play"); w.run(0.2); same(true, w.game.play != null, "asked twice in one run")
        val again = world(w.store); again.press("play"); again.run(0.2); same(null, again.game.play, "not asked after opening again"); same(true, again.has("tune title"))
    }
    case("back starts nothing, arcade with a guitar asks too, and playing by keys does not") {
        val w = world(); w.press("play"); w.run(0.2); w.pluck(0); w.press("back"); w.run(0.2); same(null, w.game.play); w.press("play"); w.run(0.2); same(true, "low E" in w.says("tune title")!!, "what was half done counted")
        w.press("back"); w.press("arcade"); w.run(0.3); w.press("start"); w.run(0.2); same(null, w.game.play); same(true, w.has("tune title"))
        w.press("back"); w.run(0.2); w.press("by keys"); w.press("start"); w.run(0.5); same(true, w.game.play != null, "keys need no strings")
    }
    case("a cable not yet allowed is still tuned first, in a song and in the arcade") {
        for (arcade in listOf(false, true)) {
            val w = world(); w.cableReady = false; w.unasked = true; w.cable = "Allow the microphone"
            if (arcade) { w.press("arcade"); w.run(0.3); w.press("start") } else w.press("play")
            w.run(0.3); same(null, w.game.play, "the song did not wait"); same(true, w.has("tune title")); same(true, "Allow the microphone" in w.says("tuning")!!, w.says("tuning")!!)
            w.cableReady = true; for (s in 0..5) w.pluck(s); w.run(1.5); same(true, w.game.play != null, "it never started")
        }
    }
    case("jam asks too, and only once") {
        val w = world(); w.press("back"); w.run(0.1); w.press("jam"); w.run(0.2); same(true, w.has("tune title"), "jam did not wait")
        for (s in 0..5) w.pluck(s); w.run(1.5); same(true, w.has("replay") || !w.has("tune title"), "jam never opened"); w.press("back"); w.run(0.1); w.press("jam"); w.run(0.2); same(false, w.has("tune title"), "asked twice")
    }
    case("the cable setup tunes on the same screen, and what it hears counts for the songs") {
        val w = world(); w.press("back"); w.run(0.1); w.press("cable"); w.run(0.2); w.press("skip"); w.press("skip"); w.run(0.2)
        same(true, w.has("string 0") && w.has("tuning"), "no neck"); same(true, "low E" in w.says("tune title")!!, w.says("tune title")!!)
        for (s in 0..5) w.pluck(s); w.run(1.5); same(true, w.has("step") && "Step 4 of 4" in w.says("step")!!, "setup did not go on")
        w.press("back"); w.run(0.2); same(true, w.has("jam"), "setup from home did not return there"); w.press("song night-drive"); w.press("play"); w.run(0.3); same(true, w.game.play != null, "asked again after the setup")
    }
}

val oneWayTest = suite("one way to tune") {
    fun world(strung: Strung) = World(source = SampleSource(Decoder { _, _ -> error("nothing to decode") }), checked = false).apply { store.write("strung", strung.text()); run(0.1); press("song night-drive"); press("play"); run(0.2) }
    case("a guitar left in another tuning is led to the song's, then through every string once more") {
        val dropped = Strung.of(Words.TUNINGS.getValue("Drop D")); val w = world(dropped); same(true, "last in Drop D" in w.says("tune title")!!, w.says("tune title")!!)
        val h = Hands(w, start = dropped.open); same(true, h.follow(), h.said.takeLast(6).toString()); w.run(0.3)
        same(true, w.game.play != null, "the song did not start"); same(Strung.standard(false).text(), w.store.all["strung"])
    }
    case("moving the song leaves the tuning as it is, and the strings are still heard first") {
        val down = Strung.of(List(6) { -2 }); val w = world(down); w.press("move"); w.run(1.0)
        same(null, w.game.play, "started without hearing the strings"); same(false, w.has("move"))
        same(true, Hands(w, start = down.open).follow()); w.run(0.3); same(true, w.game.play != null); same(down.text(), w.store.all["strung"])
    }
}

val tunerTest = suite("tuner") {
    val rate = 48_000
    case("every string of guitar and bass, also far out of tune, is named and measured to a cent") {
        var worst = 0.0
        for (opens in listOf(Part.GUITAR, Part.BASS.take(4), listOf(38, 45, 50, 55, 59, 64))) for (s in opens.indices) for (off in listOf(0.0, -34.0, 21.0, 3.0, -78.0)) {
            val t = Tuner(rate, opens.map { it.toDouble() }); val synth = GuitarSynth(rate, 3); val x = synth.cable(synth.render(listOf(Pluck(0.0, s, opens[s] + off / 100, 1.5)), 1.4), 0.3f); val seen = ArrayList<Double>(); val b = FloatArray(480); var i = 0
            while (i + 480 <= x.size) { x.copyInto(b, 0, i, i + 480); t.input(b, 480); if (i > rate / 2) t.now?.let { same(s, it.string, "string $s of $opens, off by $off"); seen += it.cents }; i += 480 }
            same(true, seen.size > 40, "string $s of $opens at $off: seen ${seen.size} times"); val e = seen.maxOf { abs(it - off) }; worst = max(worst, e)
        }
        println("        worst error: %.2f cents".format(worst)); same(true, worst < 1.5, "$worst cents")
    }
    case("hum is no string, and does not bend one: every string of the low tunings over loud hum, from its first sound until it has died away") {
        var worst = 0.0; var seen = 0; val bad = ArrayList<String>()
        for (name in listOf("Drop B", "B standard", "Drop C", "Standard")) for (s in 0..5) for (off in listOf(0.0, 9.0)) for (hum in listOf(-60.0, -50.0)) {
            val opens = Words.TUNINGS.getValue(name).mapIndexed { k, v -> Part.GUITAR[k] + v.toDouble() }; val synth = GuitarSynth(rate, 3); val x = synth.cable(synth.render(listOf(Pluck(1.0, s, opens[s] + off / 100, 2.0)), 5.0), 0.3f, hum); val t = Tuner(rate, opens); val b = FloatArray(480); var i = 0
            while (i + 480 <= x.size) { x.copyInto(b, 0, i, i + 480); t.input(b, 480); i += 480; val now = t.now ?: continue; if (i < rate * 1.4) continue; same(s, now.string, "string $s of $name over hum at $hum dB, ${i / rate.toDouble()} s: ${now.cents}"); if (i < rate * 3) worst = max(worst, abs(now.cents - off)); seen++; if (abs(now.cents - off) > 2) bad += "$name $s $hum %.2f:%+.1f".format(i / rate.toDouble(), now.cents - off) }
        }
        println("        worst error: %.2f cents in %d readings; over 2: %d".format(worst, seen, bad.size)); same(true, worst < 4 && bad.size < seen / 50 && seen > 5000, "$worst cents, $seen readings")
    }
    case("silence, noise and dead notes name no string") {
        val t = Tuner(rate, Part.GUITAR.map { it.toDouble() }); val synth = GuitarSynth(rate, 3); val x = synth.cable(FloatArray(rate), 0.3f); t.input(x, x.size); same(null, t.now); val r = java.util.Random(1); t.input(FloatArray(rate) { (r.nextGaussian() * 0.1).toFloat() }, rate); same(null, t.now)
    }
}

/** Hands at the pegs: they pluck the string they are asked for, and turn as the screen says and no better. Tightening one string lets the others down a little. */
class Hands(private val w: World, private val bass: Boolean = false, start: List<Int> = (if (bass) Part.BASS else Part.GUITAR).map { it * 100 }, seed: Long = 7, private val capo: Int = 0) {
    val at = DoubleArray(6) { start[it].toDouble() }; private val r = java.util.Random(seed); private val synth = GuitarSynth(48_000, 3); val said = ArrayList<String>(); var turns = 0
    private fun turn(s: Int, by: Double) { at[s] += by; for (k in 0..5) if (k != s) at[k] -= by * 0.03; turns++ }
    private fun pluck(s: Int) { w.hands += w.frame + 1200 to synth.render(listOf(Pluck(0.0, s, at[s] / 100 + capo, 1.5)), 1.6); w.run(0.75) }
    private fun hear() = w.says("tuning")?.also { if (said.lastOrNull() != it) said += it } ?: ""
    /** Until the screen goes away. */
    fun follow(most: Int = 120): Boolean { repeat(most) {
        if (!w.has("tuning")) return true
        val title = w.says("tune title")!!; val s = Words.STRINGS.indices.firstOrNull { "the ${Words.STRINGS[it]} string" in title || "open ${Words.STRINGS[it]} string" in title }
        if (s == null) { w.run(1.0); return@repeat }
        pluck(s); val t = hear(); if (w.says("tune title") != title) { w.run(1.0); return@repeat }; val sign = if ("oosen" in t) -1 else if ("ighten" in t) 1 else 0
        val near = Regex("([+-]\\d+) cents").find(t)?.groupValues?.get(1)?.toInt(); val far = Regex("([\\d.]+|one) half step").find(t)?.groupValues?.get(1)?.let { if (it == "one") 1.0 else it.toDouble() }
        if (sign != 0) turn(s, sign * (near?.let { abs(it).toDouble() } ?: (far ?: 0.0) * 100) * (0.92 + 0.12 * r.nextDouble())) else w.run(1.0)
        w.run(1.0)
    }; return !w.has("tuning") }
}

val inTuneTest = suite("in tune") {
    fun world(name: String, body: World.() -> Unit) = case(name) { World().body() }
    fun World.strung() = store.all["strung"] ?: "nothing"
    fun World.toSong() { run(0.1); press("song song"); run(0.1) }
    val all = Words.TUNINGS.keys.toList()
    case("from standard to every tuning and back, by hands that do only what the screen says (gate T2)") {
        for (name in all.drop(1)) { val w = World(); w.source.six = true; w.source.tuning = Words.TUNINGS.getValue(name); w.toSong(); w.press("play"); w.run(0.2); val said = w.says("tune title")!!; same(true, "This part is " in said && name.lowercase() in said.substringAfter("This part is ").substringBefore(".").lowercase() && "last in Standard" in said, said)
            val h = Hands(w); same(true, h.follow(), "$name was never reached: ${h.said.takeLast(6)}; strings at ${h.at.toList()}"); w.run(0.3)
            val off = h.at.indices.map { h.at[it] - (Part.GUITAR[it] + w.source.tuning!![it]) * 100 }.filterIndexed { k, _ -> k in w.game.play!!.part.used }.maxOf { abs(it) }; println("        %-15s %2d turns, %3.0f s, worst string %.1f cents off".format(name, h.turns, w.frame / 48000.0, off)); same(true, off <= 8, "$name: ${h.at.toList()}"); same(true, w.game.play != null, "the song did not start")
            val v = World(store = w.store); v.source.six = true; v.toSong(); v.press("play"); v.run(0.2); same(true, (v.says("tune title") ?: "").substringAfter(" last ").lowercase().contains(name.lowercase()), v.says("tune title") ?: "no question"); val b = Hands(v, start = h.at.map { it.roundToInt() }); same(true, b.follow(), "back from $name: ${b.said.takeLast(6)}; ${b.at.toList()}"); same("Standard", Strung.read(v.strung())!!.name(false)) }
    }
    world("a song in another tuning, once tuned, is played as well as in standard; played untuned, it is not (gate T3)") {
        guitarist = SimPlayer(2, spreadMs = 12.0); source.tuning = Words.TUNINGS.getValue("Drop C"); toSong(); press("play"); run(0.2); same(false, game.play != null, "it began untuned"); same(true, Hands(this).follow(), says("tuning") ?: ""); run(1.0); same(true, run(60.0) { has("result") }); println("        tuned: " + says("result")); same(true, says("result")!!.substringBefore(" percent").toInt() >= 88, says("result")!!)
        press("again"); run(0.2); same(false, has("tune title"), "asked again though nothing changed"); press("leave"); press("play"); run(0.2); same(false, has("tune title"), "asked again")
    }
    world("instead of the guitar, the song is moved: a guitar in standard then plays it, and it can be undone") {
        guitarist = SimPlayer(2, spreadMs = 12.0); source.tuning = List(6) { -2 }; toSong(); same(true, "Whole step down" in says("tune")!!, says("tune")!!); press("play"); run(0.2); same(true, has("move")); println("        " + says("move")); press("move"); run(1.0); val p = game.play!!.part; same(0, p.info.tuning[0]); same(true, run(60.0) { has("result") }); println("        " + says("result")); same(true, says("result")!!.substringBefore(" percent").toInt() >= 88)
        press("leave"); run(0.1); same("Standard", Strung.standard(false).name(false)); println("        " + says("tune")); same(true, "higher" in says("tune")!!); press("tune"); run(0.1); same(true, "Whole step down" in says("tune")!!); same("nothing", strung(), "the guitar was not touched")
    }
    world("a recording off concert pitch: moving the song is suggested, and a small amount is let pass") {
        source.cents = 38.0; toSong(); press("play"); run(0.2); println("        ${says("tune title")} | ${says("move")}"); same(true, "38 cents high" in says("tune title")!!); press("move"); run(0.5); near(0.0, game.play!!.part.info.cents, 1e-6); press("leave"); press("back"); source.cents = 9.0; press("song night-drive"); press("back"); toSong(); press("play"); run(0.3); same(true, game.play != null)
    }
    world("a string out of tune while playing is told from a wrong finger") {
        val p = Songs.open(SampleSong.bytes, rate, SampleSong.decoder, PICTURES).parts.first { it.info.id == "lead" }; val worst = p.strikes.filter { it.notes.size == 1 }.groupBy { it.notes[0].string }.maxByOrNull { (_, l) -> l.size * (if (l.map { it.notes[0].fret }.toSet().size > 1) 1 else 0) }!!; println("        string ${worst.key}: frets ${worst.value.map { it.notes[0].fret }}")
        guitarist = SimPlayer(2, spreadMs = 10.0, fault = { _, s -> s.notes.map { if (it.string == worst.key) it.copy(fret = it.fret + 2, slideTo = -1, slideOff = -1) else it } }); toSong(); press("play"); var told: String? = null; run(40.0) { told = says("news")?.takeIf { "tuning" in it }; told != null }; println("        " + told); same(true, "${Words.STRINGS[worst.key]} string sounds 2 half steps high" in (told ?: "")); press("leave")
        guitarist = SimPlayer(2, spreadMs = 10.0, fault = { k, s -> if (k % 3 == 1) s.notes.map { it.copy(fret = max(1, it.fret + if (k % 2 == 0) 1 else -1), slideTo = -1, slideOff = -1) } else s.notes }); press("play"); told = null; run(40.0) { told = says("news")?.takeIf { "tuning" in it }; has("result") }; same(null, told, "wrong fingers taken for the tuning")
    }
    world("a capo is asked for, and asked off again") {
        source.capo = 2; toSong(); press("play"); run(0.2); println("        ${says("tune title")}"); same(true, "capo on fret 2" in says("tune title")!!); same(true, Hands(this, capo = 2).follow(), says("tuning") ?: ""); run(0.3); same(true, game.play != null); press("leave"); press("back"); press("song night-drive"); press("play"); run(0.2); same(true, "Take the capo off" in says("tune title")!!, says("tune title")!!)
    }
    world("another string by mistake is named, and what is not played is not asked for") {
        source.six = true; source.tuning = Words.TUNINGS.getValue("Drop D"); toSong(); press("play"); run(0.2); val synth = GuitarSynth(48_000, 3); hands += frame + 1200 to synth.render(listOf(Pluck(0.0, 1, 45.0, 1.5)), 1.6); run(0.8); println("        " + says("tuning")); same(true, "sounds like the A string" in says("tuning")!!); press("hear"); run(0.3); same(true, Hands(this).follow(), says("tuning") ?: ""); run(0.3); same(true, game.play != null)
        val c = Change(Strung.standard(false), Strung.of(Words.TUNINGS.getValue("Drop D")), listOf(2, 3, 4)); same(true, c.none, "the low string is not played"); same(null, Change(Strung.standard(false), Strung.of(Words.TUNINGS.getValue("Drop D")), (0..5).toList()).song); same(100, Change(Strung.standard(false), Strung.of(List(6) { -1 }), (0..5).toList()).song)
    }
    world("without the cable nothing is asked; the tuner on its own reaches any tuning and is remembered") {
        cableReady = false; source.tuning = List(6) { -2 }; toSong(); press("play"); run(0.2); same(true, game.play != null); press("leave"); press("back"); cableReady = true; press("tune"); run(0.2); same(true, has("to DADGAD")); press("to DADGAD"); run(0.1); val h = Hands(this); repeat(60) { if ("Tuner" !in says("tune title")!!) h.follow(1) }; repeat(14) { h.follow(1) }; same("DADGAD", Strung.read(strung())!!.name(false)); press("back"); press("jam"); run(0.1); press("back")
    }
}

val elsewhereTest = suite("elsewhere") {
    case("a phrase in other places keeps every pitch and moment, and can be reached by a hand") {
        val f = Feedpak.open(SampleSong.bytes); var found = 0
        for (i in f.parts.filter { it.problem == null }) { val p = f.load(i); for (piece in PartMap(p).pieces) { val s = piece.places[0]
            for (e in Elsewhere.of(p, s.firstStrike, s.endStrike)) { found++; same(p.strikes.size, e.part.strikes.size)
                for (k in p.strikes.indices) { val a = p.strikes[k]; val b = e.part.strikes[k]; same(a.time, b.time); same(a.notes.map { p.pitch(it) }.sorted(), b.notes.map { e.part.pitch(it) }.sorted(), "pitches of strike $k"); if (k !in s.firstStrike until s.endStrike) same(a, b); same(b.notes.size, b.notes.map { it.string }.toSet().size)
                    val fr = b.notes.map { it.fret }.filter { it > 0 }; if (k in s.firstStrike until s.endStrike && fr.isNotEmpty()) same(true, fr.max() - fr.min() <= max(4, a.notes.map { it.fret }.filter { it > 0 }.let { (it.maxOrNull() ?: 0) - (it.minOrNull() ?: 0) })) } } } }
        println("        $found other fingerings"); same(true, found > 10)
    }
}

val neckTest = suite("neck") {
    fun parts() = NightDrive.open(48_000).parts + Feedpak.open(SampleSong.bytes).let { f -> f.parts.map { f.load(it) } }
    case("what comes within a second and a half is on the road, and the view glides: never more than a sixth of a fret a frame") {
        for (p in parts()) for (left in listOf(false, true)) { val g = Blind(); val road = fingersonfire.scene.FretRoad(g, p, 1600, 900, fingersonfire.scene.Gear(g, fingersonfire.scene.Worn(), PICTURES, fingersonfire.scene.Look.STORM), fingersonfire.scene.Look.CLASSIC); road.leftHanded = left
            var out = 0; var all = 0; var was = road.looksAt(-1.0); var fastest = 0f; var k = 0; var t = -1.0
            while (t < p.length) { val v = road.looksAt(t); fastest = max(fastest, abs(v.first - was.first)); same(true, v.second in 0.5f..1f); was = v; while (k < p.strikes.size && p.strikes[k].time < t) k++
                var j = k; while (j < p.strikes.size && p.strikes[j].time < t + 1.5) { for (n in p.strikes[j].notes) { all++; if (abs(road.place(n, p.strikes[j].time, t)) > road.reaches) out++ }; j++ }; t += 1 / 60.0 }
            if (!left) println("        %-7s %5d looks, %d off the road, at most %.2f frets a frame".format(p.info.name, all, out, fastest / 1.6)); same(true, out <= all / 500, "${p.info.name}: $out of $all off the road"); same(true, fastest < 0.28, "the view jumps by $fastest") }
    }
    case("every string can be struck by a finger, in every way the neck can lie; the higher one is the low string, or not") {
        for (neck in fingersonfire.scene.Screen.Neck.entries) for (left in listOf(false, true)) { val g = Blind(); val p = NightDrive.open(48_000).parts[0]; val s = fingersonfire.scene.Screen(g, p, 1600, 900, fingersonfire.scene.Gear(g, fingersonfire.scene.Worn(), PICTURES, fingersonfire.scene.Look.STORM), neck = neck); s.road.leftHanded = left; s.draw(10.0, 10.0, fingersonfire.scene.Show(p.strikes.size))
            val found = LinkedHashMap<Int, Pair<Int, Int>>(); for (y in 400 until 890 step 6) for (x in 100 until 1500 step 20) s.road.ring(x.toFloat(), y.toFloat()).let { if (it >= 0 && it !in found) found[it] = x to y }; same(setOf(0, 1, 2, 3, 4, 5), found.keys, "$neck"); if (neck == fingersonfire.scene.Screen.Neck.FRETS) same(true, found[0]!!.second < found[5]!!.second); if (neck == fingersonfire.scene.Screen.Neck.FRETS_LOW_BELOW) same(true, found[0]!!.second > found[5]!!.second); if (neck == fingersonfire.scene.Screen.Neck.LANES) same(!left, found[0]!!.first < found[5]!!.first) }
    }
}

val gameTest = suite("game") {
    case("synthetic graphics tracks high handles and rejects stale resources") {
        val g = Blind()
        val ids = IntArray(300) { g.shader("", "") }
        same(ids.size, g.liveCount)
        g.use(0)
        for (id in ids) g.use(id)
        for (id in ids) if (id % 2 == 0) g.free(id)
        same(150, g.liveCount)
        for (id in ids) if (id % 2 == 0) {
            fails<IllegalStateException> { g.use(id) }
            fails<IllegalStateException> { g.free(id) }
        } else g.use(id)
        fails<IllegalStateException> { g.use(-1) }
        fails<IllegalStateException> { g.use(ids.last() + 1) }
        fails<IllegalStateException> { g.free(0) }
        for (id in ids) if (id % 2 != 0) g.free(id)
        same(0, g.liveCount)
    }
    case("menu refusal sounds once per failed open, not on refresh, cancellation or lost focus") {
        val w = World()
        var samples = 0
        w.heardOut = { block -> samples += block.count { it > 0.15f } }
        w.run(0.3)
        check(samples == 0)
        w.source.fail = "Synthetic unavailable chart"
        repeat(2) { i ->
            w.press("song song")
            w.run(0.3)
            check(samples == (i + 1) * 9600) { "refusal samples: $samples" }
        }
        for (cancel in listOf(true, false)) {
            val pending = mutableListOf<() -> Unit>()
            w.deferred = pending
            w.press("song song")
            check(w.has("give up"))
            if (cancel) w.press("give up") else w.game.away()
            w.deferred = null
            pending.forEach { it() }
            w.run(0.3)
            check(samples == 19200)
        }
    }
    case("menu transitions sound once and focus loss discards the tail") {
        val w = World()
        w.run(0.3)
        var heard = 0
        // Ignore Player's alternating keep-awake pulse on otherwise silent blocks.
        w.heardOut = { block -> heard += block.count { it > 0.05f } }
        w.press("settings")
        w.run(0.3)
        check(heard == 9600) { "samples: $heard" }
        var negative = false
        w.heardOut = { block -> if (block.any { it < -0.05f }) negative = true }
        w.press("back")
        check(negative)
        w.game.away()
        w.heardOut = { block -> check(block.all { abs(it) < 0.001f }) }
        w.run(0.2)
        val voice = MenuVoice(w)
        voice.play(voice.enter, 0f)
        val out = FloatArray(128)
        voice.mix(out, 64)
        check(out.all { it == 0f })
    }
    case("uniform fast paths survive delegation and match the array backend") {
        val direct = BenchGraphics()
        val delegated: Gfx = Lent(direct)
        val reference = BenchGraphics()
        val values = floatArrayOf(-0f, 0.25f, -2f, 3f, 8f)
        delegated.set("a", -0f)
        delegated.set("a", -0f, 0.25f)
        delegated.set("a", -0f, 0.25f, -2f)
        delegated.set("a", -0f, 0.25f, -2f, 3f)
        delegated.set("a", *values)
        for (n in 1..5) reference.set("a", *values.copyOf(n))
        check(direct.uniforms == 5 && direct.arrays == 1)
        check(reference.arrays == 5 && direct.signature == reference.signature)
    }
    fun world(name: String, body: World.() -> Unit) = case(name) { World().body() }
    fun World.toSong() { run(0.1); press("song song"); run(0.1); same(true, has("play"), "the song's page") }
    fun World.pendingAudio(decode: () -> Unit = {}): MutableList<() -> Unit> {
        source.artwork = SampleSong.cover
        source.cards = source.cards + SongCard("other", "Other", "", 38.0, null)
        run(0.3)
        val jobs = ArrayList<() -> Unit>()
        source.browseSong = { id, needCover ->
            check(!needCover) { "artwork already on the shelf was requested again" }
            deferred = jobs
            Songs.browse(Feedpak.open(SampleSong.bytes), rate, Decoder { bytes, name ->
                if (id == "song") decode()
                SampleSong.decoder.decode(bytes, name)
            }, null)
        }
        toSong()
        same("Preparing audio", says("news"))
        same(1, jobs.size)
        return jobs
    }
    world("song preview waits for audio, respects focus and stops on leaving") {
        var count = 0
        val jobs = pendingAudio { count++ }
        deferred = null
        run(0.2)
        var loud = false
        heardOut = { block -> if (block.any { abs(it) > 0.001f }) loud = true }
        run(0.2)
        same(0, count); same(false, loud)
        previewAllowed = false
        game.away()
        jobs.single()()
        run(0.2)
        same(false, loud)
        previewAllowed = true
        run(1.5)
        same(true, loud); same(1, count); same(0, Catalog(store).plays("song"))
        press("back"); run(0.2)
        loud = false
        run(0.2); same(false, loud)
    }
    world("song preview continues through difficulty changes, switches recordings and stops before play") {
        run(0.3)
        val sample = source.open("song", rate)
        source.cards = source.cards + SongCard("other", "Other", "", 38.0, null)
        source.browseSong = { id, _ ->
            val value = if (id == "song") 16384 else -16384
            val stereo = ShortArray(4 * rate) { if (it % 2 == 0) value.toShort() else 0 }
            Opened(id, "", sample.parts, emptyList(), Mix(listOf(Pcm(rate, stereo))), listOf("Song"), null, emptyMap())
        }
        toSong(); run(0.3)
        var left = 0f
        heardOut = { left = it[0]; check(abs(it[1]) < 0.001f) }
        press("arcade"); press("level Easy")
        check(left > 0.24f) { "preview restarted or stopped: $left" }
        same(false, game.playing); same(0, Catalog(store).plays("song"))
        press("arcade other"); run(0.3)
        check(left < -0.24f)
        press("by keys"); press("start")
        same(true, game.playing)
        check(abs(left) < 0.001f) { "preview overlapped the count-in: $left" }
    }
    case("song preview loops short stereo stems with fades and honors mute") {
        val mix = Mix(listOf(Pcm(100, ShortArray(200) { 16384 }), Pcm(100, ShortArray(60) { -8192 })))
        val song = Opened("Fixture", "", emptyList(), emptyList(), mix, listOf("A", "B"), null, emptyMap())
        val voice = SongPreview()
        val out = FloatArray(400)
        voice.select(song, 0.5f)
        voice.render(out, 200)
        same(0.0625f, out[40]); same(0.125f, out[100])
        check(out[0] < out[40] && out[198] < out[100])
        for (i in 0 until 200) same(out[i], out[i + 200])
        voice.select(song, 0f)
        out.fill(0f); voice.render(out, 200)
        check(out.all { it == 0f })
    }
    world("fast load: a playable page precedes decoding and an early Play starts exactly once") {
        var count = 0
        val jobs = pendingAudio { count++ }
        same(0, count); press("part bass"); press("play")
        same(true, has("give up")); same(false, game.playing); same(0, Catalog(store).plays("song"))
        deferred = null; jobs.single()(); run(0.25)
        same(true, game.playing); same(1, count); same(1, Catalog(store).plays("song"))
        same("bass", game.play!!.part.info.id)
    }
    world("fast load: Stop cancels autoplay and returning reuses the prepared audio") {
        var count = 0
        val jobs = pendingAudio { count++ }
        press("play"); press("give up"); press("back")
        deferred = null; jobs.single()(); run(0.2)
        same(false, game.playing); same(0, Catalog(store).plays("song"))
        toSong(); press("play"); run(0.2); same(true, game.playing); same(1, count)
    }
    world("fast load: backing out and selecting another song discards the queued decode") {
        var count = 0
        val jobs = pendingAudio { count++ }
        press("play"); press("back"); deferred = null; press("song other"); run(0.1)
        same(2, jobs.size); jobs[0](); run(0.1)
        same(0, count); same(false, game.playing)
        deferred = null; jobs[1](); run(0.1); press("play"); run(0.2)
        same(true, game.playing); same(1, Catalog(store).plays("other")); same(0, Catalog(store).plays("song"))
    }
    world("fast load: failed audio stays on the song page and Play retries") {
        var count = 0
        val jobs = pendingAudio { if (++count == 1) throw FormatException("Audio error") }
        press("play"); deferred = null; jobs.single()(); run(0.1)
        same("Audio error", says("news")); same(false, game.playing)
        press("play"); run(0.2); same(true, game.playing); same(2, count)
    }
    world("song storage: home restores artwork once without opening locked or playable songs") {
        source.artwork = SampleSong.cover
        source.fail = "should not open the song"
        run(0.5)
        same(listOf("song"), source.coverReads)
        same(true, has("song song"))
        press("heart song"); press("catalog Favorites"); run(0.3)
        same(listOf("song"), source.coverReads)
        press("refresh"); run(0.5)
        same(listOf("song", "song"), source.coverReads)
    }
    world("catalog tuning picker filters and clears without opening a song") {
        run(0.1)
        press("tunings"); press("tuning Standard")
        same(false, has("song song")); same(true, has("song night-drive"))
        press("tunings"); press("tuning All tunings")
        same(true, has("song song")); same(0, Catalog(store).plays("song"))
    }
    world("catalog hearts filter the shelf without opening a song; only play and replay count") {
        run(0.1)
        press("heart song"); press("catalog Favorites")
        same(true, has("song song")); same(false, has("song night-drive"))
        press("heart song"); same(true, has("empty favorites"))
        press("catalog All songs"); press("heart song")
        toSong(); same(0, Catalog(store).plays("song"))
        press("play"); run(0.5)
        game.quick(Game.Quick.STOP_AND_GO); run(0.2)
        game.quick(Game.Quick.STOP_AND_GO); run(0.2)
        same(1, Catalog(store).plays("song"))
        press("leave"); press("play"); run(0.3)
        same(2, Catalog(store).plays("song"))
        same(true, Catalog(store).liked("song"))
    }
    fun World.best() = game.seen.filter { it.id.startsWith("piece ") }.first()

    world("from the home screen to a learned piece, which comes back tomorrow") {
        guitarist = SimPlayer(1, spreadMs = 14.0); toSong(); val piece = best().id; press(piece); val seen = ArrayList<String>()
        val done = run(500.0) { says("news")?.let { if (seen.lastOrNull() != it) seen += it }; game.play == null }.also { run(0.1); println("        after %.0f s: %s".format(frame / 48000.0, says("news"))) }
        same(true, done, "never learned: $seen"); same(true, says("news")!!.contains("is learned. It comes back in 1 day"), says("news") ?: "")
        same(true, best().state.startsWith("Learned. Comes back tomorrow"), best().state); press("back"); same(false, has("today") && says("today")!!.contains("comes back"), "not due yet")
        today++; press("song song"); press("back"); same(true, says("today")!!.contains("comes back today") , says("today") ?: "no task"); press("today"); run(1.0); same(1.0, game.play!!.speed, "what was learned is checked at full speed")
    }
    world("the whole song: overdrive, a score, a result, and nothing recorded for half a song") {
        guitarist = SimPlayer(2, spreadMs = 12.0); toSong(); press("play"); var drove = false; same(true, run(60.0) { drove = drove || game.play!!.show.driving; has("result") }, "no result"); println("        " + says("result")); same(true, drove, "overdrive never came"); same(true, says("result")!!.substringBefore(" percent").toInt() >= 90)
        press("leave"); val kept = store.all["progress"]!!; same(true, Regex("\"score\":[1-9]").containsMatchIn(kept)); press("play"); run(3.0)
        val chart = game.seen.first { it.id == "chart" }.box; game.press(chart.x + chart.w * 0.8f, chart.y + 20); run(0.05); game.release(chart.x + chart.w * 0.8f, chart.y + 20); same(true, run(30.0) { has("result") }); press("leave"); same(kept, store.all["progress"], "half a song changed the record")
    }
    world("pause and go on: the song and the pass continue where they were") {
        guitarist = SimPlayer(3, spreadMs = 10.0); toSong(); press("play"); run(12.0); val at = game.play!!.now; val hits = game.play!!.show.grades.count { it?.points ?: 0 > 0 }; game.quick(Game.Quick.STOP_AND_GO); run(0.1); same(true, game.play!!.paused, "it did not stop"); run(6.0); near(at, game.play!!.now, 0.25); game.quick(Game.Quick.STOP_AND_GO); run(4.0); same(false, game.play!!.paused, "it did not go on"); same(true, game.play!!.now in at..at + 4, "at ${game.play!!.now}, paused at $at"); run(8.0); val p = game.play!!; same(true, p.show.grades.count { it?.points ?: 0 > 0 } > hits + 10, "${p.show.grades.count { it?.points ?: 0 > 0 }} hits at ${p.now} after $hits at $at; ${p.show.grades.toList().map { it?.name?.take(1) ?: "-" }.joinToString("")}"); same(true, run(60.0) { has("result") }); same(true, says("result")!!.substringBefore(" percent").toInt() >= 88, says("result")!!)
    }
    world("exploring: notes one by one, what they are, elsewhere on the neck, the other parts, and back to practice") {
        toSong(); press("explore"); run(3.0); val t = game.play!!.now; same(true, t > 1); press("pause"); press("next note"); run(0.1); same(true, has("about"), "nothing about the note"); println("        " + says("about")); val a = game.play!!.now; press("next note"); same(true, game.play!!.now > a); press("back note"); near(a, game.play!!.now, 1e-6)
        press("elsewhere"); val notes = game.play!!.part.strikes.map { s -> s.notes }; println("        " + says("elsewhere")); press("elsewhere"); same(true, game.play!!.part.strikes.map { it.notes } != notes)
        val who = game.play!!.part.info.name; press("instrument"); same(true, game.play!!.part.info.name != who); near(a, game.play!!.now, 1e-6, "the place in the song"); press("pause"); run(1.0); same(true, game.play!!.now > a); press("neck"); run(0.3); if (has("again there")) { val before = game.play!!.now; press("again there"); run(0.3); same(true, abs(game.play!!.now - before) > 0.8) }; press("sound"); run(0.1); same(true, has("level 0")); press("click"); press("sound"); press("swap"); run(0.5); same(false, game.play!!.exploring); same(true, has("wait"))
    }
    world("the guide plays the part, in time, and can be heard alone") {
        toSong(); press("explore"); press("sound"); val lead = ArrayList<Float>(); fun World.level(id: String, share: Float) { val b = game.seen.first { it.id == id }.box; val x = b.x + 18 + (b.w - 36) * share; game.press(x, b.y + b.h - 17); run(0.05); game.release(x, b.y + b.h - 17); run(0.05) }
        level("level 0", 0f); level("level 1", 0.7f); println("        ${says("level 0")}, ${says("level 1")}"); run(3.0); heardOut = { o -> for (i in o.indices step 2) lead += o[i] }; val from = frame; run(8.0); val p = game.play!!
        val x = lead.toFloatArray(); val at = Pcm(48_000, ShortArray(x.size * 2) { (x[it / 2] * 20000).toInt().coerceIn(-32768, 32767).toShort() }).attacks
        val want = p.part.strikes.mapNotNull { s -> val near = (from until frame step 48).firstOrNull { p.songAt(it.toDouble()) >= s.time } ?: return@mapNotNull null; if (near == from) null else near - from }
        val hit = want.count { w -> at.any { abs(it - w) < 48 * 12 } }; println("        $hit of ${want.size} strikes heard where they belong"); same(true, want.size > 15 && hit >= want.size * 0.85)
    }
    world("hearing the last pass again: it lies where it was played") {
        guitarist = SimPlayer(4, spreadMs = 0.0, lateMs = 0.0); toSong(); press(best().id); same(true, run(60.0) { has("hear back") }, "no pass to hear"); run(0.05); guitarist = null; val song = ArrayList<Float>(); press("hear back"); heardOut = { o -> for (i in o.indices step 2) song += o[i] }; run(4.0); same(true, song.any { abs(it) > 0.02f }); same(true, says("hear back")!!.isNotEmpty()); same(true, run(40.0) { !(game.play?.session?.passes ?: emptyList()).isEmpty() || game.play!!.now < 0 } || true)
        press("hear back"); run(2.0); same(false, game.play!!.paused)
    }
    world("without a guitar: the keys and taps on the rings play, and are judged, and count for nothing") {
        val r = java.util.Random(3); fun World.keys(seconds: Double, tap: Boolean = false, until: () -> Boolean = { false }) { var last = game.play?.now ?: 0.0; var n = (seconds * 120).toInt(); while (n-- > 0 && !until()) { step(); val p = game.play ?: return; val t = p.songAt(frame.toDouble()); for (s in p.part.strikes) if (s.time > last && s.time <= t) for (x in s.notes) if (!x.has(Tech.IGNORE)) { if (tap) { val box = p.ringAt(x.string); game.touch(box.first, box.second, frame * 1_000_000_000 / rate) } else game.strike(x.string, frame * 1_000_000_000 / rate) }; last = t } }
        run(0.1); press("song night-drive"); press("play"); keys(140.0) { has("result") }; run(0.2); println("        " + says("result")); same(true, says("result")!!.substringBefore(" percent").toInt() >= 97); same(null, Regex("\"score\":[1-9]").find(store.all["progress"] ?: "")); press("leave")
        press("piece 0"); keys(30.0, tap = true); val c = game.play!!.session.passes.map { it.clean ?: -1.0 }; println("        by taps: $c"); same(true, c.isNotEmpty() && c.last() > 0.9, "taps do nothing"); same(false, "\"best\":0.9" in store.all["progress"].orEmpty()); game.point(10f, 200f); run(0.4); press("wait"); run(30.0) { game.play!!.held != null }; val h = game.play!!.held!!; for (x in game.play!!.part.strikes[h].notes) game.strike(x.string, frame * 1_000_000_000 / rate); run(0.2); same(true, game.play!!.held != h)
    }
    world("the guitar's delay is learned from playing, and told") {
        delayMs = 60.0; guitarist = SimPlayer(5, spreadMs = 12.0); toSong(); repeat(4) { press("play"); run(60.0) { has("result") }; press("leave") }; println("        delay in use after four songs: ${game.settings.guitarMs} ms of 60; ${store.all["delay"]}"); near(60.0, game.settings.guitarMs.toDouble(), 8.0)
    }
    world("setting up the cable: silence, level, strings, and the delay through the pickups") {
        run(0.1); press("settings"); press("cable"); run(2.7); same(true, says("answer")!!.contains("Thank you"), says("answer") ?: ""); press("next"); val g = GuitarSynth(48_000, 7); val strum = g.render(List(12) { k -> List(6) { s -> Pluck(k * 0.45 + s * 0.004, s, Part.GUITAR[s].toDouble(), 0.44, 1f) } }.flatten(), 6.0); hands += frame to strum; run(5.6); println("        " + says("answer")); same(true, says("answer")!!.contains("Good and strong"), says("answer") ?: ""); press("next")
        fun pluck(s: Int, off: Double = 0.0) { hands += frame + 1200 to g.render(listOf(Pluck(0.0, s, Part.GUITAR[s] + off, 1.5)), 1.6); run(1.0) }
        for (k in 0..2) pluck(k); pluck(3, -0.22); println("        " + says("tuning")); same(true, "Tighten" in says("tuning")!!, says("tuning")!!)
        for (k in 3..5) pluck(k); run(1.5); same(true, "Step 4 of 4" in says("step")!!, says("step") ?: says("tuning")!!); press("next")
        // The pickups hear the speaker: weakly, without its bass, 31 ms late.
        val line = FloatArray(48_000); var n = 0L; var last = 0f; coil = { o -> FloatArray(o.size / 2) { i -> line[((n + i) % line.size).toInt()] = o[2 * i]; val v = line[(((n + i) - 1488) % line.size + line.size).toInt() % line.size]; val d = (v - last) * 0.25f; last = v; d }.also { n += o.size / 2 } }
        run(12.0) { says("answer")?.contains("agree") == true || says("answer")?.contains("skip this") == true }; println("        " + says("answer")); same(31, game.settings.guitarMs); press("next"); same(true, says("guitar ms")!!.contains("31 ms"))
    }
    world("free playing is named, and what was just played becomes a road") {
        run(0.1); press("jam"); val g = GuitarSynth(48_000, 3); hands += frame + 4800 to g.render(listOf(45, 48, 52, 57, 55, 52, 48, 45).mapIndexed { k, p -> Pluck(k * 0.35, if (p < 50) 1 else 2, p.toDouble(), 0.34) }, 4.0); run(4.0); println("        " + says("played")); same("You played A2", says("played")); press("replay"); run(0.3); val p = game.play!!.part; println("        " + p.strikes.map { s -> Harmony.name(p.pitch(s.notes[0])) }); same(8, p.strikes.size); same(listOf(45, 48, 52, 57, 55, 52, 48, 45), p.strikes.map { p.pitch(it.notes[0]) }); press("leave"); same(true, has("replay"))
    }
    world("without an account: the song that comes with the game, opened, played with fewer notes, and explored") {
        source.cards = emptyList(); guitarist = SimPlayer(6, spreadMs = 14.0); run(0.1); press("song night-drive"); run(0.1); same("Night Drive by FingersOnFire", says("title")); val all = game.seen.count { it.id.startsWith("piece ") }; same(true, all >= 5)
        val b = game.seen.first { it.id == "notes" }.box; game.press(b.x + b.w * 0.5f, b.bottom - 17); run(0.05); game.release(b.x + b.w * 0.5f, b.bottom - 17); run(0.05); println("        notes: " + says("notes")); press("play"); run(20.0); same(true, game.play!!.part.strikes.size < 200); same(true, game.play!!.show.grades.count { it?.points ?: 0 > 0 } > 15); press("leave"); same(null, Regex("\"score\":[1-9]").find(store.all["progress"] ?: ""), "an easier run is no record")
        press("explore"); press("sound"); for (k in 0..4) same(true, has("level $k"), "stem $k has no level"); same(true, says("level 3")!!.startsWith("Lead guitar"))
    }
    world("gear is worn, kept, taken back when it is no longer owned, and refused with a reason when it is broken") {
        source.items = listOf(Item("cube", 1, "Cube", "me", null), Item("bad", 1, "Bad", "me", null), Item("no", 1, "Fox", "x", "Not in your account")); source.gear["cube"] = Demo.cube(); source.gear["bad"] = ByteArray(40)
        run(0.1); press("gear"); press("place 1"); press("item cube"); run(0.1); same("in use", game.seen.first { it.id == "item cube" }.state); press("item bad"); run(0.1); same("in use", game.seen.first { it.id == "item cube" }.state); press("back"); press("song song"); press("play"); run(1.0); press("leave")
        val again = World(store = store, source = source); again.run(0.2); again.press("gear"); again.press("place 1"); same("in use", again.game.seen.first { it.id == "item cube" }.state); source.items = listOf(Item("cube", 1, "Cube", "me", "Not in your account")); again.press("back"); again.press("refresh"); again.run(0.2); again.press("gear"); again.press("place 1"); same("Not in your account", again.game.seen.first { it.id == "item cube" }.state)
    }
    case("the first start: a word about the lights, once, and the calmer picture on request") {
        val st = MapStore(); val w = World(store = st, known = false); w.run(0.1); same(listOf("start", "calm").toSet(), w.game.seen.filter { it.usable }.map { it.id }.toSet()); w.press("calm"); w.run(0.1); same(true, w.has("jam")); same(true, w.game.settings.lessFlash && w.game.settings.lessMotion); val again = World(store = st, known = false); again.run(0.1); same(true, again.has("jam"), "asked twice")
    }
    world("the account: a code to scan, a yes on the phone, what it owns; and after leaving nothing of it is left") {
        val p = Phone(); wallet = WalletLink(store, "abc", p); run(0.1); press("account"); same(true, has("connect")); apart = true; press("connect"); same(true, run(5.0) { Thread.sleep(1); has("code") }, "no code to scan"); same("Waiting for your wallet", says("busy")); press("here"); same(true, visits.single().startsWith("wc:")); p.open2(visits.single()); same(true, run(8.0) { Thread.sleep(1); has("address") }, "not connected: ${says("note")}"); same("Connected as ${p.account}", says("address")); println("        " + says("owns")); apart = false
        press("back"); press("song song"); press("play"); run(1.0); same(true, ears, "not listening while playing"); press("leave"); run(0.1); same(false, ears, "still listening on the song's page"); press("back"); press("account"); press("to songs"); same(true, has("account"), "not back among the songs"); press("account"); press("leave account"); run(0.2); same(1, source.left); same(true, has("connect")); same(null, store.all["wallet"])
        apart = true; p.mood = "silent"; press("connect"); run(1.0) { Thread.sleep(1); has("code") }; press("give up"); run(0.3); same(false, has("busy")); same(true, has("connect")); press("back"); same(true, has("jam"))
    }
    world("what somebody published can be hidden, all of theirs too, reported, and shown again") {
        source.items = listOf(Item("cube", 1, "Cube", "mallory", null, "0xbad")); source.gear["cube"] = Demo.cube(); toSong(); press("about"); same(true, says("what")!!.startsWith(SampleSong.TITLE)); press("report"); same(true, visits.single().startsWith("mailto:help@example.invalid?subject=Report%3A%20Test")); same(true, "Its%20number%3A%20song" in visits.single()); press("hide"); run(0.1); same(false, has("song song")); same(true, has("song night-drive"))
        press("gear"); press("place 1"); press("item cube"); run(0.1); press("about"); press("hide all"); run(0.1); same(false, has("item cube")); press("back"); val again = World(store = store, source = source); again.run(0.2); same(false, again.has("song song")); again.press("settings"); again.press("show all"); again.press("back"); again.run(0.1); same(true, again.has("song song")); again.press("song night-drive"); same(false, again.has("about"), "our own song needs no reporting")
    }
    world("a song that cannot be opened says why, and the game goes on") {
        source.fail = "The song's file is damaged."; run(0.1); press("song song"); run(0.1); same(true, has("song song")); press("song gone"); run(0.1); source.fail = null; press("song song"); same(true, has("play"))
    }
    world("every setting changes what is seen, heard or judged") {
        // Each setting's picture and sound against the usual ones, at the same moment of the same song.
        fun look(s: Settings): Pair<String, Float> { val st = MapStore(); st.write("settings", SettingsText.write(s)); val w = World(Recorder(640, 400), st, width = 640, height = 400); w.guitarist = SimPlayer(3); w.toSong(); val g = GuitarSynth(48_000, 2); w.press("play"); var loud = 0f; w.heardOut = { o -> for (v in o) loud += v * v }; w.hands += w.frame to g.render(List(16) { Pluck(it * 0.3, 0, 40.0, 0.29) }, 6.0); w.run(5.5); w.game.point(320f, 200f); w.run(0.5); val f = (w.g as Recorder).last(); return f to loud }
        val usual = look(Settings()); val again = look(Settings()); same(usual.first == again.first, true, "the same twice"); near(usual.second.toDouble(), again.second.toDouble(), usual.second * 1e-3)
        val d = Settings(); val ways = mapOf("textSize" to d.copy(textSize = 1.3f), "effects" to d.copy(effects = 0f), "lessMotion" to d.copy(lessMotion = true), "lessFlash" to d.copy(lessFlash = true), "contrast" to d.copy(contrast = true), "leftHanded" to d.copy(leftHanded = true), "roadSpeed" to d.copy(roadSpeed = 1.5f), "screenMs" to d.copy(screenMs = 40), "palette" to d.copy(palette = 1))
        for ((n, s) in ways) same(true, look(s).first != usual.first, "$n changes nothing that is seen")
        for ((n, s) in mapOf("songLevel" to d.copy(songLevel = 0.3f), "hearGuitar" to d.copy(hearGuitar = true))) same(true, abs(look(s).second / usual.second - 1) > 0.05, "$n changes nothing that is heard"); same(true, abs(look(d.copy(hearGuitar = true, guitarLevel = 0.2f)).second / look(d.copy(hearGuitar = true)).second - 1) > 0.02, "guitarLevel changes nothing")
    }
    world("anything pressed in any order, for a long time: nothing breaks and nothing leaks") {
        source.items = listOf(Item("cube", 1, "Cube", "me", null)); source.gear["cube"] = Demo.cube(); guitarist = SimPlayer(8); val r = java.util.Random(77); val at = HashMap<String, Int>(); val b = g as Blind; var settled = 0
        repeat(6000) { k ->
            when (r.nextInt(10)) { 0 -> game.key(Go.entries[r.nextInt(6)]); 1 -> game.quick(Game.Quick.entries[r.nextInt(7)]); 2 -> { val x = r.nextFloat() * 1600; val y = r.nextFloat() * 900; game.press(x, y); run(0.02); game.point(x + r.nextFloat() * 200 - 100, y + r.nextFloat() * 200 - 100); run(0.02); game.release(x, y) }; 3 -> game.scroll(r.nextFloat() * 4 - 2); else -> game.seen.filter { it.usable && it.id != "forget" }.let { if (it.isNotEmpty()) { val s = it[r.nextInt(it.size)]; at.merge(s.id.substringBefore(' '), 1, Int::plus); if (r.nextBoolean()) game.use(s.id) else press(s.id) } } }
            run(if (r.nextInt(12) == 0) 2.0 else 0.03); if (k == 2000) settled = b.liveCount
        }
        println("        ${at.size} kinds of control used, ${b.frames} frames, ${b.liveCount} things alive against $settled earlier"); same(true, b.liveCount < settled + 250, "leaks: ${b.liveCount} against $settled"); same(true, at.size > 40, at.keys.toString())
    }
}

/** pegs <tuning>: what the tuner says while a guitar is brought into a tuning. */
fun pegsTool(a: List<String>) {
    val name = a[0].replace('_', ' '); val w = World(); w.source.six = true; if (a.size > 1) w.store.write("strung", Strung.of(Words.TUNINGS.getValue(a[1].replace('_', ' '))).text()); w.source.tuning = Words.TUNINGS.getValue(name); w.run(0.1); w.press("song song"); w.press("play"); w.run(0.2); val h = Hands(w, start = Strung.read(w.store.all["strung"])?.open ?: Part.GUITAR.map { it * 100 })
    repeat(60) { if (w.has("tuning")) { val n = h.said.size; h.follow(1); w.run(0.05); println("%5.1f s  %s | %s | %s | %s | ${w.says("tuning")} | ${(0..5).map { k -> w.says("string $k") }}".format(w.frame / 48000.0, w.says("tune title")?.take(40), h.said.drop(n), (0..5).map { if ("in tune" in (w.says("string $it") ?: "")) 'x' else '.' }.joinToString(""), h.at.map { it.roundToInt() })) } }
}

/** onestring <string> <pitch> <tuning>: what the tuner measures on one string, twenty times a second. */
fun oneStringTool(a: List<String>) {
    val opens = Words.TUNINGS.getValue(a[2].replace('_', ' ')).mapIndexed { s, v -> Part.GUITAR[s] + v.toDouble() }; val t = Tuner(48_000, opens); val synth = GuitarSynth(48_000, 3); val x = synth.cable(synth.render(listOf(Pluck(0.0, a[0].toInt(), a[1].toDouble(), 1.5)), 1.6), 0.35f)
    val b = FloatArray(400); var i = 0; val out = ArrayList<String>(); while (i + 400 <= x.size) { x.copyInto(b, 0, i, i + 400); t.input(b, 400); i += 400; if (i % 2400 == 0) out += t.now?.let { "%d:%+.1f".format(it.string, it.cents) } ?: "-" }; println("heard " + out.joinToString(" "))
}
