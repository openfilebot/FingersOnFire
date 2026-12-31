package fingersonfire.game

import fingersonfire.chart.FormatException
import fingersonfire.chart.Json
import fingersonfire.chart.flag
import fingersonfire.chart.int
import fingersonfire.chart.obj
import fingersonfire.chart.text
import fingersonfire.ui.SongCard
import fingersonfire.ui.SongOrder

/** Local to this player, like progress. Only IDs survive a refresh, never access rights. */
internal class Catalog(private val store: Store) {
    private val hearts = mutableSetOf<String>()
    private val counts = mutableMapOf<String, Int>()
    var favorites = false
        private set
    var order = SongOrder.DEFAULT
        private set
    var tuning: String? = null
        private set
    var choices: List<String> = emptyList()
        private set
    private val local = HashMap<String, List<String>>()
    fun resetTunings() { local.clear(); previous = null }
    fun updateTunings(values: Map<String, List<String>>) {
        local.putAll(values)
        previous = null
    }
    fun tunings(card: SongCard) = local[card.id] ?: card.tunings
    fun filter(value: String?) { tuning = value; previous = null }

    init {
        val data = try { Json.parse((store.read("catalog") ?: "{}").toByteArray()).obj() }
        catch (_: FormatException) { emptyMap() }
        order = SongOrder.entries.firstOrNull { it.name == data["order"].text() } ?: SongOrder.DEFAULT
        for ((id, value) in data["songs"].obj()) {
            val row = value.obj()
            if (row["heart"].flag()) hearts += id
            val n = row["plays"].int()
            if (n > 0) counts[id] = n
        }
    }

    fun liked(id: String) = id in hearts
    fun plays(id: String) = counts[id] ?: 0
    fun toggle(id: String) { if (!hearts.add(id)) hearts.remove(id); save() }
    fun played(id: String) {
        if (id.isBlank() || plays(id) == Int.MAX_VALUE) return
        counts[id] = plays(id) + 1
        save()
    }
    fun clearPlays() { counts.clear(); save() }
    fun sort(by: SongOrder) { order = by; save() }
    fun showFavorites(only: Boolean) { favorites = only; previous = null }

    // Home draws every frame. Sort only when the source cards or preferences change.
    private var previous: List<SongCard>? = null
    private var visible = emptyList<SongCard>()
    fun select(all: List<SongCard>): List<SongCard> {
        if (previous == all) return visible
        previous = all
        val available = all.flatMap { tunings(it).ifEmpty { listOf("Unknown") } }.distinct()
        choices = available.sortedWith(compareBy<String> { it == "Unknown" }.thenBy { it != "Standard" }.thenBy { it })
        val songs = all.filter { card ->
            (!favorites || liked(card.id)) && when (val wanted = tuning) {
                null -> true
                "Unknown" -> tunings(card).isEmpty()
                else -> wanted in tunings(card)
            }
        }
        val title = compareBy<SongCard, String>(String.CASE_INSENSITIVE_ORDER) { it.title }.thenBy { it.id }
        visible = when (order) {
            SongOrder.DEFAULT -> songs
            SongOrder.MOST -> songs.sortedWith(compareByDescending<SongCard> { plays(it.id) }.then(title))
            SongOrder.LEAST -> songs.sortedWith(compareBy<SongCard> { plays(it.id) }.then(title))
            SongOrder.TITLE -> songs.sortedWith(title)
        }
        return visible
    }

    private fun save() {
        previous = null
        store.write("catalog", (hearts + counts.keys).joinToString(",", """{"order":"${order.name}","songs":{""", "}}") { id ->
            """${quote(id)}:{"heart":${liked(id)},"plays":${plays(id)}}"""
        })
    }
}
