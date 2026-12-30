package fingersonfire.game

import fingersonfire.chart.FormatException
import fingersonfire.chart.Json
import fingersonfire.chart.fill
import fingersonfire.chart.int
import fingersonfire.chart.list
import fingersonfire.chart.num
import fingersonfire.chart.obj
import fingersonfire.chart.text
import fingersonfire.rules.Entry
import fingersonfire.rules.Level
import fingersonfire.rules.Table

/** The arcade tables: the best five of every part, level and way of playing, kept on the device and nowhere else. */
internal class Scores(private val store: Store) {
    private val tables = LinkedHashMap<String, List<Entry>>()

    /** The letters used last, so that nobody has to spell twice. */
    var letters = "AAA"
        private set
    /** What was chosen last. */
    var song = ""
        private set
    var level = Level.MEDIUM
        private set
    var noFail = false
        private set

    init {
        val all = try { Json.parse((store.read(NAME) ?: "{}").toByteArray()).obj() } catch (e: FormatException) { emptyMap() }
        letters = all["letters"].text().filter { it in 'A'..'Z' || it in '0'..'9' }.takeIf { it.length == 3 } ?: letters
        song = all["song"].text()
        level = Level.entries.getOrNull(all["level"].int(1)) ?: level
        noFail = all["noFail"].int() == 1
        for ((k, v) in all["tables"].obj()) {
            val t = v.list().map { it.obj() }.mapNotNull { e -> e["name"].text().take(3).takeIf { it.isNotEmpty() }?.let { Entry(it, e["points"].num().toLong().coerceAtLeast(0), e["stars"].int().coerceIn(0, 6), e["clean"].int().coerceIn(0, 100)) } }
            if (t.isNotEmpty()) tables[k] = t.sortedByDescending { it.points }.take(Table.SIZE)
        }
    }

    private fun key(song: String, part: String, level: Level, keys: Boolean) = "$song/$part/${level.name.lowercase()}/${if (keys) "keys" else "guitar"}"

    /** What players have made there, without the house's own. */
    fun of(song: String, part: String, level: Level, keys: Boolean): List<Entry> = tables[key(song, part, level, keys)] ?: emptyList()

    fun add(song: String, part: String, level: Level, keys: Boolean, e: Entry) {
        val k = key(song, part, level, keys)
        tables[k] = ((tables[k] ?: emptyList()) + e).sortedByDescending { it.points }.take(Table.SIZE)
        letters = e.name
        save()
    }

    /** The most stars made with any part of a song, at any level. */
    fun stars(song: String) = tables.filterKeys { it.startsWith("$song/") }.values.flatten().maxOfOrNull { it.stars } ?: 0

    fun chose(song: String, level: Level, noFail: Boolean) { if (song == this.song && level == this.level && noFail == this.noFail) return; this.song = song; this.level = level; this.noFail = noFail; save() }

    fun forget() { tables.clear(); letters = "AAA"; save() }

    private fun save() = store.write(NAME, tables.entries.joinToString(",", """{"version":1,"letters":${quote(letters)},"song":${quote(song)},"level":${level.ordinal},"noFail":${if (noFail) 1 else 0},"tables":{""", "}}") { (k, t) ->
        quote(k) + ":[" + t.joinToString(",") { """{"name":${quote(it.name)},"points":${it.points},"stars":${it.stars},"clean":${it.clean}}""" } + "]"
    })

    private companion object { const val NAME = "arcade" }
}
