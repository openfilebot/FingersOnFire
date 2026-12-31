package fingersonfire.game

import java.io.IOException
import fingersonfire.chart.FormatException
import fingersonfire.explore.Words
import fingersonfire.model.Pictures
import fingersonfire.own.Access
import fingersonfire.own.Account
import fingersonfire.own.Library
import fingersonfire.ui.SongCard

/** The library as the game sees it: what the account owns first, then a little of what it does not. */
class Shelf(private val library: Library, private val me: Account, private val decoder: Decoder, private val pictures: Pictures, private val forget: () -> Unit = {}, private val timing: (String) -> Unit = {}) : Source {
    @Volatile override var cards: List<SongCard> = emptyList()
        private set
    override var items: List<Item> = emptyList()
        private set
    override var note: String? = START
        private set
    override val account: String? get() = me.address?.let { it.take(6) + "…" + it.takeLast(4) }

    private fun why(a: Access) = when (a) { Access.LOCKED -> "Not in your account"; Access.UNKNOWN -> "Could not be checked"; else -> null }

    override fun refresh() {
        val before = note
        note = "Looking…"
        try { library.refresh() } catch (e: IOException) { note = before; show(); throw FormatException("There is no connection. What you opened before still works.") } catch (e: FormatException) { note = before; show(); throw e }
        show()
    }

    override fun leave() { forget(); library.leave(); show() }

    private fun show() {
        val (mine, others) = library.entries.partition { why(it.access) == null }
        val all = mine + others.take(SHOWN)
        cards = all.filter { it.item.song }.map { e ->
            val item = e.item
            val artist = item.by.takeUnless { it.equals(item.owner, true) || ADDRESS.matches(it.trim()) }.orEmpty()
            SongCard(item.id, item.title, artist, 0.0, why(e.access), sample = e.access == Access.SAMPLE,
                owner = item.owner, tunings = tuningLabels(item.tuning), published = true)
        }
        items = all.filter { !it.item.song }.map { e -> Item(e.item.id, e.item.slot?.ordinal ?: ANY, e.item.title, name(e.item.by), why(e.access), e.item.owner) }
        val songs = cards.count { it.state == null }
        note = when {
            me.address == null -> "Connect your account to see the songs and gear you own."
            songs == 0 -> "Your account holds no songs yet. Songs you get appear here by themselves."
            else -> null
        }
    }

    /** Addresses are long and say little. */
    private fun name(by: String) = if (Regex("0x[0-9a-fA-F]{40}").matches(by)) by.take(6) + "…" + by.takeLast(4) else by

    private fun find(id: String) = library.entries.firstOrNull { it.item.id == id }?.item ?: throw FormatException("This is no longer in your library.")

    override fun open(id: String, rate: Int) = browse(id, rate, true).also { it.prepare() }
    override fun browse(id: String, rate: Int, needCover: Boolean): Opened {
        val start = System.nanoTime()
        // Correlate concurrent loads without logging titles, CIDs or wallet information.
        val trace = { event: String -> timing("load=$start $event") }
        val item = find(id)
        val file = library.feedpak(item) { trace("source=$it") }
        trace("package_ms=${(System.nanoTime() - start) / 1_000_000}")
        val song = Songs.browse(file, rate, decoder, if (needCover) pictures else null, timing = trace)
        trace("page_total_ms=${(System.nanoTime() - start) / 1_000_000}")
        return song
    }
    override fun cover(id: String) = library.cover(find(id))?.let(pictures::cover)
    override fun localTunings(): Map<String, List<String>> = buildMap {
        val snapshot = cards
        for (entry in library.entries) {
            if (cards !== snapshot || Thread.currentThread().isInterrupted) break
            if (!entry.item.song || why(entry.access) != null) continue
            try {
                val info = library.localSong(entry.item)?.arrangements() ?: continue
                val labels = info.sortedBy { it.bass }.map { Words.tuning(it.tuning, it.bass) }.distinct()
                if (labels.isNotEmpty()) put(entry.item.id, labels)
            } catch (_: FormatException) { /* Leave the feed value in place. */ }
        }
    }
    override fun gear(id: String): ByteArray = library.open(find(id))

    companion object {
        private val ADDRESS = Regex("0x[0-9a-fA-F]{40}")
        internal fun tuningLabels(raw: String): List<String> = raw.replace("n/a", "", ignoreCase = true).split(',', ';', '/', '|').mapNotNull {
            val label = it.trim().replace(Regex("\\s+"), " ")
            when (label.lowercase().replace("♭", "b").replace("♯", "#")) {
                "", "unknown", "n/a", "other", "unspecified" -> null
                "e", "e standard", "standard e", "eadgbe" -> "Standard"
                "eb", "eb standard", "e flat standard", "d# standard", "half-step down" -> "Half step down"
                "d standard", "full step down" -> "Whole step down"
                "drop c#", "c# drop", "drop db" -> "Drop C sharp"
                else -> Words.TUNINGS.keys.firstOrNull { name -> name.equals(label, true) } ?: label.take(48)
            }
        }.distinct()
        /** A model whose maker did not say what it is: it may be tried in any place. */
        const val ANY = -1
        private const val SHOWN = 40
        private const val START = "Connect your account to see the songs and gear you own."
    }
}
