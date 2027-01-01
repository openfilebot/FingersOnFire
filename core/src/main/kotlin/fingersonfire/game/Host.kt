package fingersonfire.game

import java.util.concurrent.atomic.AtomicLong
import fingersonfire.audio.Mix
import fingersonfire.audio.Tone
import fingersonfire.chart.Part
import fingersonfire.explore.Harmony
import fingersonfire.model.Picture
import fingersonfire.model.Pictures
import fingersonfire.own.WalletLink
import fingersonfire.practice.PartMap
import fingersonfire.time.ClockMap
import fingersonfire.ui.SongCard
import fingersonfire.ui.Writer

/**
 * Charts are ready for browsing. The original and transposed charts share one audio preparation.
 * [easier] reads a part again with a share of its notes, where the chart has levels.
 */
class Opened(
    val title: String, val artist: String, val parts: List<Part>,
    /** Parts that cannot be played here, each with its reason. */
    val refused: List<Pair<String, String>>,
    private val audio: Lazy<Pair<Mix, List<String>>>, val cover: Picture?, val tones: Map<String, Tone>,
    /** How far all of it has been moved to fit the guitar, in hundredths of a half step, and what it was before. */
    val by: Int = 0, private val before: Opened? = null,
    val easier: (Part, Double) -> Part = { p, _ -> p },
) {
    constructor(title: String, artist: String, parts: List<Part>, refused: List<Pair<String, String>>,
        mix: Mix, stems: List<String>, cover: Picture?, tones: Map<String, Tone>,
        easier: (Part, Double) -> Part = { p, _ -> p },
    ) : this(title, artist, parts, refused, lazyOf(mix to stems), cover, tones, easier = easier)

    val ready get() = audio.isInitialized()
    fun prepare() { audio.value }
    val mix get() = audio.value.first
    val stems get() = audio.value.second
    val maps = parts.map { PartMap(it) }
    val harmony = Harmony(parts)

    /** As the song was opened. */
    val plain get() = before ?: this

    /** The song sounding [by] higher than it was recorded: its parts are then for a guitar tuned that much higher. */
    fun moved(by: Int): Opened {
        val o = plain
        if (by == 0) return o
        return Opened(o.title, o.artist, o.parts.map { it.moved(by) }, o.refused, o.audio, o.cover, o.tones, by, o) { p, share -> o.easier(o.parts.first { it.info.id == p.info.id }, share).moved(by) }
    }
}

/** An item of gear of the account's. [slot] is its place, see [Game.SLOTS]; [why] says why it may not be used. */
class Item(val id: String, val slot: Int, val name: String, val by: String, val why: String?, val owner: String = "")

/** Where songs and gear come from. All but the plain values may take long and are called off the game's thread. */
interface Source {
    val cards: List<SongCard>
    val items: List<Item>
    val account: String?
    /** Something to tell the player about the library, such as why it is empty. */
    val note: String?
    fun refresh()
    /** Forgets everything of the account at once. */
    fun leave()
    fun open(id: String, rate: Int): Opened
    fun browse(id: String, rate: Int, needCover: Boolean): Opened = open(id, rate)
    fun localTunings(): Map<String, List<String>> = emptyMap()
    fun cover(id: String): Picture? = null
    fun gear(id: String): ByteArray
}

/** What the game needs from the device. */
interface Host {
    /** Automatic song previews require foreground audio focus. */
    val previewAllowed: Boolean get() = true
    /** Short 48 kHz mono signed little-endian PCM16 assets. */
    fun menuSound(name: String): ByteArray = byteArrayOf()
    val rate: Int
    val store: Store
    val pictures: Pictures
    val writer: Writer
    val source: Source
    /** The input in the player's words: which cable is in use, or what is wrong. */
    val cable: String
    val cableReady: Boolean
    /** A cable is plugged in and may be listened to, though the player may not have been asked yet. What is played with it is tuned first. */
    val cableThere: Boolean get() = cableReady
    /** Any input at all may be listened to. Without one, a song goes by the output's clock and is played by keys. */
    val canHear: Boolean get() = true
    /** Runs something slow elsewhere. */
    fun work(job: () -> Unit)
    /** Days since some fixed day, by the player's own midnight. */
    fun day(): Long
    /** The system clock's readings of the two audio streams. */
    val output: ClockMap
    val input: ClockMap
    /** The two clocks above are real: until both have been read, nothing that is heard can be placed in time. */
    val clocked: Boolean get() = false
    /** The player pressed the line that says how the input stands. */
    fun askForInput() {}
    /** Listens to the guitar, or lets go of the input. It is held only while a screen has use for it. */
    fun listen(on: Boolean)
    val wallet: WalletLink
    /** Opens an address of another app, such as a wallet's. False when no app on this device takes it. */
    fun visit(address: String): Boolean
    fun privacy(): String
    fun notices(): String
    /** Where reports about published content go, as a mail address, or empty. */
    val reports: String get() = ""
}

/** Sound going from one thread to another. One writes, one reads, and neither waits. */
internal class Pipe(size: Int) {
    private val data = FloatArray(size)
    private val wrote = AtomicLong()
    private var read = 0L

    /** Samples that were not read in time and are lost, since the last [take]. */
    var lost = 0L
        private set

    /** Returns how many have been put in over all time. */
    fun put(x: FloatArray, n: Int): Long {
        val w = wrote.get()
        for (i in 0 until n) data[((w + i) % data.size).toInt()] = x[i]
        wrote.set(w + n)
        return w + n
    }

    /** Takes up to [n]. When more than [behind] are waiting, the oldest are passed over. */
    fun take(x: FloatArray, n: Int, behind: Int = data.size / 2): Int {
        val w = wrote.get()
        lost = maxOf(0, w - read - behind)
        read += lost
        val k = minOf(n.toLong(), w - read).toInt()
        for (i in 0 until k) x[i] = data[((read + i) % data.size).toInt()]
        read += k
        return k
    }
}
