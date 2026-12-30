package fingersonfire.game

import kotlin.math.max
import fingersonfire.chart.Json
import fingersonfire.chart.fill
import fingersonfire.chart.flag
import fingersonfire.chart.int
import fingersonfire.chart.num
import fingersonfire.chart.obj
import fingersonfire.chart.text
import fingersonfire.practice.Memory
import fingersonfire.ui.Settings
import fingersonfire.ui.Task

/** Small texts kept on the device, by name: settings and progress. Never songs or gear. */
typealias Store = fingersonfire.own.Keep

data class PieceProgress(val memory: Memory = Memory(), val best: Double = 0.0, val speed: Double = 0.0, val strikes: Int = 0)
data class PartProgress(val title: String, val part: String, val pieces: Map<String, PieceProgress>, val of: Int, val best: Double = 0.0, val score: Long = 0, val total: Int = 1)

internal fun quote(s: String) = buildString { append('"'); for (c in s) when { c == '"' || c == '\\' -> append('\\').append(c); c < ' ' -> append("\\u%04x".fill(c.code)); else -> append(c) }; append('"') }

/** What the player has learned, one record for each part of each song. */
class Progress(private val store: Store) {
    private val parts = LinkedHashMap<String, PartProgress>()

    init {
        // A damaged file must not cost the player the game: what can be read is kept.
        val all = try { Json.parse((store.read(NAME) ?: "{}").toByteArray()).obj() } catch (e: fingersonfire.chart.FormatException) { emptyMap() }
        for ((k, v) in all["parts"].obj()) parts[k] = v.obj().let { p ->
            PartProgress(p["title"].text(), p["part"].text(), p["pieces"].obj().mapValues { (_, x) -> x.obj().let { o -> PieceProgress(Memory(o["step"].int(-1).coerceIn(-1, 4), o["due"].num().toLong()), o["best"].num().coerceIn(0.0, 1.0), o["speed"].num().coerceIn(0.0, 2.0), o["n"].int()) } }, p["of"].int(1), p["best"].num().coerceIn(0.0, 1.0), p["score"].num().toLong(), p["total"].int(1))
        }
    }

    operator fun get(song: String, part: String): PartProgress? = parts["$song/$part"]
    fun learned(song: String): Float = parts.filterKeys { it.startsWith("$song/") }.values.maxOfOrNull { p -> p.pieces.values.filter { it.memory.learned }.sumOf { it.strikes }.toFloat() / max(1, p.total) }?.coerceIn(0f, 1f) ?: 0f

    fun part(song: String, part: String, title: String, name: String, of: Int, total: Int) { val k = "$song/$part"; if (k !in parts) parts[k] = PartProgress(title, name, emptyMap(), of, total = total) }

    /** After a pass over a piece. */
    fun pass(song: String, part: String, piece: String, clean: Double, speed: Double, strikes: Int) = change(song, part) { p ->
        val o = p.pieces[piece] ?: PieceProgress()
        // Cleaner counts for more than faster, until it is clean; then faster does.
        val better = minOf(clean, 0.9) > minOf(o.best, 0.9) + 1e-9 || clean >= 0.9 && o.best >= 0.9 && (speed > o.speed + 1e-9 || speed > o.speed - 1e-9 && clean > o.best)
        p.copy(pieces = p.pieces + (piece to o.copy(best = if (better) clean else o.best, speed = if (better) speed else o.speed, strikes = strikes)))
    }

    /** After a proof, passed or not. */
    fun proof(song: String, part: String, piece: String, clean: Boolean, day: Long) = change(song, part) { p -> val o = p.pieces[piece] ?: PieceProgress(); p.copy(pieces = p.pieces + (piece to o.copy(memory = o.memory.after(clean, day)))) }

    /** After the whole song. True for a new best. */
    fun through(song: String, part: String, clean: Double, score: Long): Boolean { val p = parts["$song/$part"] ?: return false; val new = p.score > 0 && score > p.score; change(song, part) { it.copy(best = max(it.best, clean), score = max(it.score, score)) }; return new }

    private fun change(song: String, part: String, f: (PartProgress) -> PartProgress) { val k = "$song/$part"; parts[k] = f(parts[k] ?: return); save() }

    private fun save() = store.write(NAME, parts.entries.joinToString(",", """{"version":1,"parts":{""", "}}") { (k, p) ->
        """${quote(k)}:{"title":${quote(p.title)},"part":${quote(p.part)},"of":${p.of},"total":${p.total},"best":${p.best},"score":${p.score},"pieces":{${p.pieces.entries.joinToString(",") { (n, x) -> """${quote(n)}:{"step":${x.memory.step},"due":${x.memory.due},"best":${x.best},"speed":${x.speed},"n":${x.strikes}}""" }}}}"""
    })

    fun forget() { parts.clear(); store.write(NAME, null) }

    /** Today's practice: something known to warm up, what is due, the weakest that was begun, then the whole song. */
    fun today(day: Long, usable: Set<String>): List<Task> {
        class One(val key: String, val p: PartProgress, val piece: String, val x: PieceProgress)
        val all = parts.filterKeys { it.substringBeforeLast('/') in usable }.flatMap { (k, p) -> p.pieces.map { (n, x) -> One(k, p, n, x) } }
        if (all.isEmpty()) return emptyList()
        val due = all.filter { it.x.memory.learned && it.x.memory.due <= day }.sortedBy { it.x.memory.due }.take(3)
        val warm = all.filter { it.x.memory.learned && it !in due }.maxByOrNull { it.x.memory.step }
        val weak = all.filter { !it.x.memory.learned }.minByOrNull { minOf(it.x.best, 0.9) * 2 + it.x.speed }
        val out = ArrayList<Task>()
        fun add(o: One, what: String, why: String, minutes: Int) { out += Task("${o.key}|${o.piece}", what, why, minutes) }
        warm?.let { add(it, "Warm up with ${it.piece} of ${it.p.title}", "You know this one. One clean pass is enough.", 2) }
        for (o in due) add(o, "${o.piece} of ${o.p.title} comes back today", if (day - o.x.memory.due > 1) "It was due ${day - o.x.memory.due} days ago." else "Playing it now is what makes it stay.", 3)
        weak?.let { add(it, "${it.piece} of ${it.p.title}", if (it.x.best == 0.0) "You have not played this part yet." else "Best so far: ${(it.x.best * 100).toInt()} % at ${(it.x.speed * 100).toInt()} % speed.", 6) }
        (weak ?: due.firstOrNull() ?: warm)?.let { out += Task("${it.key}|", "${it.p.title} from start to end", "To put it together.", 4) }
        return out
    }

    private companion object { const val NAME = "progress" }
}

/** Settings as text, and back. What is missing or damaged takes its usual value. */
object SettingsText {
    fun write(s: Settings) = """{"textSize":${s.textSize},"effects":${s.effects},"lessMotion":${s.lessMotion},"lessFlash":${s.lessFlash},"contrast":${s.contrast},"leftHanded":${s.leftHanded},"roadSpeed":${s.roadSpeed},"screenMs":${s.screenMs},"guitarMs":${s.guitarMs},"learnTiming":${s.learnTiming},"hearGuitar":${s.hearGuitar},"songLevel":${s.songLevel},"guitarLevel":${s.guitarLevel},"palette":${s.palette},"neck":${s.neck}}"""
    fun read(t: String?): Settings {
        val d = Settings()
        val o = try { Json.parse((t ?: return d).toByteArray()).obj() } catch (e: fingersonfire.chart.FormatException) { return d }
        fun f(k: String, x: Float, lo: Float, hi: Float) = o[k].num(x.toDouble()).toFloat().coerceIn(lo, hi)
        fun b(k: String, x: Boolean) = if (k in o) o[k].flag() else x
        return Settings(f("textSize", d.textSize, 0.9f, 1.5f), f("effects", d.effects, 0f, 1f), b("lessMotion", false), b("lessFlash", false), b("contrast", false), b("leftHanded", false), f("roadSpeed", 1f, 0.5f, 1.8f), o["screenMs"].int(0).coerceIn(-100, 150), o["guitarMs"].int(0).coerceIn(-100, 250), b("learnTiming", true), b("hearGuitar", false), f("songLevel", 1f, 0f, 1.5f), f("guitarLevel", 0.8f, 0f, 1.5f), o["palette"].int(0).coerceIn(0, 2), o["neck"].int(0).coerceIn(0, 2))
    }
}
