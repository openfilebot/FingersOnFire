package fingersonfire.chart

import java.io.File
import java.io.IOException
import java.util.zip.CRC32
import java.util.zip.ZipFile
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.round

/**
 * A feedpak song in memory or on disk. Everything is found through manifest.yaml, never by file name. The
 * reading rules follow quickRS's reader; see docs/3-ANALYSIS.md.
 */
class Feedpak private constructor(private val names: Set<String>, private val top: String, private val manifest: Map<String, Any?>, private val read: (String) -> ByteArray) {
    val title = manifest["title"].text()
    val artist = manifest["artist"].text()
    val album = manifest["album"].text()
    val year = manifest["year"].int()
    val length = manifest["duration"].num().coerceIn(0.0, MAX_TIME)
    val parts: List<PartInfo> = readParts()
    val stems: List<Stem> = manifest["stems"].objects().filter { it["file"].text().isNotEmpty() }.map {
        val id = it["id"].text()
        Stem(id, it["name"].text().ifEmpty { id }, it["file"].text(), it["default"].flag())
    }

    private val parsed = HashMap<String, Any?>()
    private var parsedBytes = 0L

    fun has(path: String) = safe(path) && top + path in names

    fun bytes(path: String): ByteArray {
        if (!safe(path)) bad("The song names an unsafe path: $path")
        return read(top + path)
    }

    fun cover(): ByteArray? = manifest["cover"].text().takeIf { has(it) }?.let { bytes(it) }

    private fun json(path: String): Any? = parsed.getOrPut(path) {
        val b = bytes(path)
        parsedBytes += b.size
        if (parsedBytes > 2L * Limits.JSON_BYTES) bad("The song's charts are too large to read safely")
        Json.parse(b, comments = path.lowercase().endsWith(".jsonc"))
    }

    private fun readParts(): List<PartInfo> {
        val entries = manifest["arrangements"].objects()
        if (entries.size > Limits.PARTS) bad("The song has too many parts")
        val used = HashMap<String, Int>()
        return entries.mapNotNull { e ->
            val kind = e["type"].text().trim().lowercase()
            val file = e["file"].text()
            if (file.isEmpty() || kind !in setOf("", "guitar", "bass", "lead", "rhythm")) return@mapNotNull null
            val base = e["id"].text().lowercase().filter { it in 'a'..'z' || it in '0'..'9' }.ifEmpty { "part" }
            val n = used.merge(base, 1, Int::plus)!!
            val name = e["name"].text().ifEmpty { e["id"].text() }.ifEmpty { base }.take(MAX_NAME)
            val tuning = tuning(e["tuning"])
            PartInfo(
                id = if (n == 1) base else "$base$n",
                name = name,
                bass = kind == "bass" || kind.isEmpty() && (tuning.size in 4..5 || "bass" in name.lowercase()),
                tuning = tuning,
                capo = e["capo"].int().coerceIn(0, MAX_FRET),
                cents = cents(e["centOffset"]),
                file = file,
                problem = when {
                    tuning.size > Lanes.COUNT -> strings(tuning.size)
                    !safe(file) -> "This part's file has an unsafe name."
                    top + file !in names -> "This part's file is missing from the song."
                    else -> null
                },
            )
        }
    }

    /** Most packages carry offsets in the manifest. Older charts may specify them in the part. */
    fun arrangements(): List<PartInfo> = parts.mapNotNull { info ->
        if (info.problem != null) return@mapNotNull null
        val entry = manifest["arrangements"].objects().first { it["file"].text() == info.file }
        if (entry["tuning"].list().isNotEmpty()) return@mapNotNull info
        try {
            val offsets = json(info.file).obj()["tuning"]
            if (offsets.list().isEmpty()) null else info.copy(tuning = tuning(offsets))
        } catch (_: FormatException) { null }
    }

    private fun fixed(info: PartInfo, data: Map<String, Any?>): PartInfo {
        val entry = manifest["arrangements"].objects().first { it["file"].text() == info.file }
        return info.copy(
            tuning = if (entry["tuning"].list().isNotEmpty()) info.tuning else tuning(data["tuning"]),
            capo = if ("capo" in entry) info.capo else data["capo"].int().coerceIn(0, MAX_FRET),
            cents = if ("centOffset" in entry) info.cents else cents(data["centOffset"]),
        )
    }

    /** One part. [mastery] from 0 to 1 picks the difficulty, where the chart has levels. */
    fun load(info: PartInfo, mastery: Double = 1.0): Part {
        info.problem?.let { bad(it) }
        val chart = json(info.file) as? Map<*, *> ?: bad("${info.name}: the chart is damaged")
        val data = chart.obj()
        val fixed = fixed(info, data)
        val own = data["rocksmith"].obj()
        val (beats, sections) = timeline(own)
        val templates = data["templates"].list().map { template(it.obj()) }
        val phrases = data["phrases"].objects()
        val levels = if (mastery < 1.0) phrases.mapNotNull { pick(it, mastery) } else emptyList()
        val sources = levels.ifEmpty { listOf(data) }
        fun all(key: String) = sources.flatMap { it[key].objects() }

        val strikes = strikes(all("notes"), all("chords"), templates)
        val last = max(strikes.maxOfOrNull { it.end } ?: 0.0, beats.lastOrNull()?.time ?: 0.0)
        val end = if (length > 0) length else last
        val anchors = all("anchors").filter { ok(it["time"].num()) }.sortedBy { it["time"].num() }
        return Part(
            info = fixed,
            length = end,
            strikes = strikes,
            hands = anchors.mapIndexed { k, a ->
                val start = a["time"].num()
                val next = anchors.getOrNull(k + 1)?.get("time").num(max(end, start))
                Hand(start, next, a["fret"].int(1).coerceIn(0, MAX_FRET), a["width"].int(4).coerceIn(1, 24))
            },
            shapes = all("handshapes").mapNotNull { h ->
                val shape = templates.getOrNull(h["chord_id"].int()) ?: return@mapNotNull null
                val start = h["start_time"].num()
                if (!ok(start)) null else HeldShape(start, max(start, h["end_time"].num().coerceAtMost(MAX_TIME)), shape, h["arp"].flag())
            }.sortedBy { it.start },
            beats = beats,
            sections = sections.mapIndexed { k, s ->
                val start = at(s)
                Section(s["name"].text().take(MAX_NAME), s["number"].int(1), start, sections.getOrNull(k + 1)?.let(::at) ?: max(end, start))
            },
            tones = data["tones"].obj()["changes"].objects().map { ToneChange(it["t"].num(), it["name"].text().take(MAX_NAME)) }
                .filter { ok(it.time) }.sortedBy { it.time },
            phrases = phrases.map {
                val start = at(it)
                val hardest = if (it["levels"].objects().isEmpty()) 0 else it["max_difficulty"].int().coerceIn(0, MAX_LEVEL)
                Phrase(start, max(start, it["end_time"].num(start)), hardest)
            }.filter { ok(it.start) }.sortedBy { it.start },
        )
    }

    /** Lyrics as lines. A trailing '-' joins a syllable to the next; a '+' or a long gap ends the line. */
    fun lyrics(): List<List<Syllable>> {
        val file = manifest["lyrics"].text()
        if (!has(file)) return emptyList()
        val lines = ArrayList<List<Syllable>>()
        var line = ArrayList<Syllable>()
        for (s in json(file).objects().filter { ok(it["t"].num()) }.sortedBy { it["t"].num() }) {
            val raw = s["w"].text().trim()
            if (raw.isEmpty()) continue
            val start = s["t"].num()
            if (line.isNotEmpty() && start - line.last().end > LYRIC_GAP) { lines += line; line = ArrayList() }
            val word = raw.trimEnd('+')
            val text = if (word.endsWith("-")) word.dropLast(1) else "$word "
            line += Syllable(start, start + s["d"].num().coerceIn(0.05, MAX_SUSTAIN), text)
            if (raw.endsWith("+")) { lines += line; line = ArrayList() }
        }
        if (line.isNotEmpty()) lines += line
        return lines
    }

    /** Beats and sections: the chart's own block, else the song's timeline, else the first chart that has them. */
    private fun timeline(own: Map<String, Any?>): Pair<List<Beat>, List<Map<String, Any?>>> {
        val file = manifest["song_timeline"].text()
        val shared = if (has(file)) try { json(file).obj() } catch (e: FormatException) { emptyMap() } else emptyMap()
        val valid = shared.isNotEmpty() && listOf("beats", "sections").all { shared[it] == null || shared[it] is List<*> }
        fun find(key: String): List<Map<String, Any?>> {
            own[key].objects().let { if (it.isNotEmpty()) return it }
            if (valid) return shared[key].objects()
            for (p in parts) if (p.problem == null) {
                val found = try { json(p.file).obj()[key].objects() } catch (e: FormatException) { emptyList() }
                if (found.isNotEmpty()) return found
            }
            return emptyList()
        }
        val beats = find("beats").map { Beat(it["time"].num(), it["measure"].int(-1).let { m -> if (m > 0) m - 1 else if (m == 0) 0 else -1 }) }
        return beats.filter { ok(it.time) }.sortedBy { it.time } to find("sections").filter { ok(at(it)) }.sortedBy(::at)
    }

    /** The phrase's level for a mastery: that share of its hardest, or the nearest easier one it has. */
    private fun pick(phrase: Map<String, Any?>, mastery: Double): Map<String, Any?>? {
        val levels = phrase["levels"].objects().sortedBy { it["difficulty"].int() }
        val want = round(mastery.coerceAtLeast(0.0) * phrase["max_difficulty"].int().coerceIn(0, MAX_LEVEL)).toInt()
        return levels.lastOrNull { it["difficulty"].int() <= want } ?: levels.firstOrNull()
    }

    private fun strikes(singles: List<Map<String, Any?>>, chords: List<Map<String, Any?>>, templates: List<Shape>): List<Strike> {
        val all = ArrayList<Strike>(singles.size + chords.size)
        for (n in singles) note(n)?.let { all += Strike(n["t"].num(), listOf(it)) }
        for (c in chords) {
            val shape = templates.getOrNull(c["id"].int(-1))
            var notes = c["notes"].objects().mapNotNull(::note)
            if (notes.isEmpty() && shape != null)
                notes = shape.frets.take(Lanes.COUNT).mapIndexedNotNull { s, f -> if (f >= 0) Note(s, f) else null }
            if (notes.isNotEmpty()) all += Strike(c["t"].num(), notes, shape, c["hd"].flag())
        }
        // What starts together is played together, however the chart wrote it down.
        val out = ArrayList<Strike>(all.size)
        for (s in all.filter { ok(it.time) }.sortedBy { it.time }) {
            val before = out.lastOrNull()
            val joined = before != null && s.time - before.time < TOGETHER
            val notes = ((if (joined) before.notes else emptyList()) + s.notes).distinctBy { it.string }.sortedBy { it.string }
            if (joined) out[out.size - 1] = before.copy(notes = notes, shape = before.shape ?: s.shape, repeat = before.repeat || s.repeat)
            else out += s.copy(notes = notes)
        }
        return out
    }

    private fun note(d: Map<String, Any?>): Note? {
        val string = d["s"].int(-1)
        val fret = d["f"].int(-1)
        if (string in Lanes.COUNT until MAX_STRINGS) bad(strings(string + 1))
        if (string !in 0 until Lanes.COUNT || fret !in 0..MAX_FRET) return null
        fun fretOf(key: String) = d[key].int(-1).let { if (it in 0..MAX_FRET) it else -1 }
        val curve = d["bnv"].objects().take(MAX_BEND_POINTS)
            .map { BendPoint(it["t"].num().coerceIn(0.0, MAX_SUSTAIN), it["v"].num().coerceIn(0.0, MAX_BEND)) }.sortedBy { it.after }
        return Note(
            string = string,
            fret = fret,
            sustain = d["sus"].num().coerceIn(0.0, MAX_SUSTAIN),
            tech = TECHS.fold(0) { bits, (key, bit) -> if (d[key].flag()) bits or bit else bits },
            slideTo = fretOf("sl"),
            slideOff = fretOf("slu"),
            bend = max(d["bn"].num().coerceIn(0.0, MAX_BEND), curve.maxOfOrNull { it.steps } ?: 0.0),
            bendCurve = curve,
            finger = d["fg"].int(-1).let { if (it in 0..4) it else -1 },
        )
    }

    private fun template(t: Map<String, Any?>): Shape {
        fun six(v: Any?) = List(Lanes.COUNT) { k -> v.list().getOrNull(k).int(-1).let { if (it in 0..MAX_FRET) it else -1 } }
        return Shape(t["displayName"].text().ifEmpty { t["name"].text() }.take(MAX_NAME), six(t["frets"]), six(t["fingers"]))
    }

    companion object {
        const val MAX_TIME = 6 * 3600.0
        const val MAX_SUSTAIN = 600.0
        const val MAX_FRET = 36
        const val MAX_STRINGS = 12
        const val MAX_LEVEL = 63
        private const val MAX_BEND = 12.0
        private const val MAX_BEND_POINTS = 256
        private const val MAX_NAME = 128
        private const val LYRIC_GAP = 4.0
        private const val TOGETHER = 0.015

        private val TECHS = listOf(
            "ho" to Tech.HAMMER, "po" to Tech.PULL, "pm" to Tech.PALM_MUTE, "mt" to Tech.MUTE, "fhm" to Tech.MUTE,
            "hm" to Tech.HARMONIC, "hp" to Tech.PINCH, "tp" to Tech.TAP, "tr" to Tech.TREMOLO, "slp" to Tech.SLAP,
            "plk" to Tech.POP, "ac" to Tech.ACCENT, "ln" to Tech.LINK, "ig" to Tech.IGNORE, "vb" to Tech.VIBRATO,
        )

        private fun ok(t: Double) = t in 0.0..MAX_TIME
        private fun at(m: Map<String, Any?>) = (m["time"] ?: m["start_time"]).num()
        private fun strings(n: Int) = "This part is for $n strings. The highway has six."
        private fun tuning(v: Any?): List<Int> =
            v.list().take(MAX_STRINGS).map { it.int().coerceIn(-48, 48) }.ifEmpty { List(Lanes.COUNT) { 0 } }

        /**
         * How far a recording lies from concert pitch. Whole octaves in it mean that the chart is written an octave
         * away from the sound, not that the strings are; and what is left over a half step is damage.
         */
        private fun cents(v: Any?): Double {
            val c = v.num()
            if (!c.isFinite() || abs(c) > 2400) return 0.0
            val rest = c - 1200 * Math.round(c / 1200)
            return if (abs(rest) <= 100) rest else 0.0
        }

        private fun safe(p: String): Boolean =
            p.isNotEmpty() && '\\' !in p && ':' !in p && p.split('/').none { it.isEmpty() || it == ".." }

        private fun root(names: Set<String>) = if (MANIFEST in names) "" else {
                val found = names.filter { it.endsWith("/$MANIFEST") && it.count { c -> c == '/' } == 1 }
                (found.singleOrNull() ?: bad("This is not a feedpak song: it has no manifest")).removeSuffix(MANIFEST)
            }

        private fun manifest(bytes: ByteArray): Map<String, Any?> {
            val m = Yaml.parse(bytes) as? Map<*, *> ?: bad("The song's manifest is damaged")
            val major = m.obj()["feedpak_version"].text().substringBefore('.').toIntOrNull() ?: 1
            if (major > 1) bad("This song uses a newer feedpak version ($major). Update the game to play it.")
            return m.obj()
        }

        private fun ZipFile.member(name: String, limit: Long): ByteArray {
            val entry = getEntry(name) ?: bad("$name is missing")
            if (entry.size !in 0L..limit || entry.size > entry.compressedSize * 1032 + 64) bad("$name is too large")
            return getInputStream(entry).use { input ->
                val bytes = ByteArray(entry.size.toInt())
                java.io.DataInputStream(input).readFully(bytes)
                if (input.read() != -1 || CRC32().apply { update(bytes) }.value != entry.crc) bad("$name is damaged")
                bytes
            }
        }

        private fun <T> archive(file: File, read: (ZipFile) -> T): T = try {
            ZipFile(file).use(read)
        } catch (e: IOException) {
            throw FormatException("The saved song could not be read.", e)
        }

        private fun ZipFile.files(): Set<String> {
            val names = HashSet<String>()
            for (entry in entries()) {
                if (entry.isDirectory) continue
                if (!names.add(entry.name)) bad("A file is in the song twice")
            }
            return names
        }

        /** Read just two bounded members from disk, without loading audio or charts. */
        fun cover(file: File): ByteArray? = archive(file) { zip ->
            val top = root(zip.files())
            val path = manifest(zip.member(top + MANIFEST, Limits.YAML_BYTES.toLong()))["cover"].text()
            if (safe(path) && zip.getEntry(top + path) != null) zip.member(top + path, 12L shl 20) else null
        }

        /** Reopen only for the requested member. No descriptor is held across screens or worker jobs. */
        fun open(file: File): Feedpak = archive(file) { zip ->
            val names = zip.files()
            val top = root(names)
            val info = manifest(zip.member(top + MANIFEST, Limits.YAML_BYTES.toLong()))
            Feedpak(names, top, info) { name -> archive(file) { it.member(name, Limits.ZIP_MEMBER) } }
        }

        fun open(bytes: ByteArray): Feedpak {
            val zip = Zip.open(bytes)
            val top = root(zip.names)
            return Feedpak(zip.names, top, manifest(zip.read(top + MANIFEST)), zip::read)
        }

        private const val MANIFEST = "manifest.yaml"
    }
}
