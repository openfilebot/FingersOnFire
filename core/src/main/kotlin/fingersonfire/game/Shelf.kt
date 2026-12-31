package fingersonfire.game

import java.io.IOException
import fingersonfire.chart.FormatException
import fingersonfire.model.Pictures
import fingersonfire.own.Access
import fingersonfire.own.Account
import fingersonfire.own.Library
import fingersonfire.ui.SongCard

/** The library as the game sees it: what the account owns first, then a little of what it does not. */
class Shelf(private val library: Library, private val me: Account, private val decoder: Decoder, private val pictures: Pictures, private val forget: () -> Unit = {}) : Source {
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
        cards = all.filter { it.item.song }.map { e -> SongCard(e.item.id, e.item.title, name(e.item.by), 0.0, why(e.access), sample = e.access == Access.SAMPLE, owner = e.item.owner) }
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

    override fun open(id: String, rate: Int): Opened = Songs.open(library.open(find(id)), rate, decoder, pictures)
    override fun cover(id: String) = library.cover(find(id))?.let(pictures::cover)
    override fun gear(id: String): ByteArray = library.open(find(id))

    companion object {
        /** A model whose maker did not say what it is: it may be tried in any place. */
        const val ANY = -1
        private const val SHOWN = 40
        private const val START = "Connect your account to see the songs and gear you own."
    }
}
