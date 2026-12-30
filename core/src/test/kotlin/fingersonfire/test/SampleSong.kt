package fingersonfire.test

import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.imageio.ImageIO
import fingersonfire.audio.*
import fingersonfire.chart.*

/**
 * The song the tests play: made up here, note by note, so that they need no file from outside and hold nobody's music.
 *
 * Two-second bars from 8 s to 36 s. The lead plays a riff (8 to 16), a chorus with chords (16 to 24), the riff again
 * (24 to 32) and two bars of it to end. Each phrase has three levels: the bar's first beat, every beat, every note.
 */
object SampleSong {
    const val TITLE = "Test Pattern"
    const val ARTIST = "The Fixtures"
    const val LENGTH = 38.0
    const val FIRST_LINE = "This is a test"
    private const val BEAT = 0.5

    private class Event(val at: Double, val notes: List<Pair<Int, Int>>, val chord: Int = -1)
    private class Span(val name: String, val from: Double, val to: Double, val events: List<Event>)

    private val SHAPES = listOf("E5" to 0, "A5" to 5, "G5" to 3)
    private fun frets(root: Int) = listOf(root, root + 2, root + 2, -1, -1, -1)
    private fun chord(at: Double, k: Int) = Event(at, listOf(0 to SHAPES[k].second, 1 to SHAPES[k].second + 2, 2 to SHAPES[k].second + 2), k)

    private val SECTIONS = listOf("verse" to (8.0 to 16.0), "chorus" to (16.0 to 24.0), "verse" to (24.0 to 32.0), "outro" to (32.0 to 36.0))

    private fun spans(bar: (String, Int, Double) -> List<Event>) = SECTIONS.map { (name, t) ->
        Span(name, t.first, t.second, (0 until ((t.second - t.first) / 2).toInt()).flatMap { k -> bar(name, k, t.first + 2 * k) })
    }

    private val RIFF = listOf(
        listOf(1 to 5, 1 to 7, 2 to 5, 2 to 7, 2 to 5, 1 to 7, 2 to 8, 2 to 5),
        listOf(2 to 7, 2 to 5, 3 to 5, 3 to 7, 2 to 8, 2 to 7, 2 to 5, 1 to 7),
    )

    private val lead = spans { name, k, t ->
        if (name != "chorus") RIFF[k % 2].mapIndexed { i, n -> Event(t + i * BEAT / 2, listOf(n)) }
        else listOf(chord(t, 1), chord(t + BEAT, 2)) + RIFF[k % 2].drop(4).mapIndexed { i, n -> Event(t + 2 * BEAT + i * BEAT / 2, listOf(n)) }
    }
    private val rhythm = spans { name, k, t -> List(4) { i -> chord(t + i * BEAT, if (name == "chorus") 1 + k % 2 else 0) } }
    private val bass = spans { name, k, t ->
        val root = if (name == "chorus") listOf(1 to 0, 0 to 3)[k % 2] else 0 to 0
        listOf(root, root, root.first to root.second + 2, root.first to root.second + 3).mapIndexed { i, n -> Event(t + i * BEAT, listOf(n)) }
    }

    private fun list(items: List<String>) = items.joinToString(",", "[", "]")
    private fun notes(events: List<Event>) = list(events.filter { it.chord < 0 }.flatMap { e -> e.notes.map { (s, f) -> """{"t":${e.at},"s":$s,"f":$f}""" } })
    private fun chords(events: List<Event>) = list(events.filter { it.chord >= 0 }.map { e -> """{"t":${e.at},"id":${e.chord},"notes":${list(e.notes.map { (s, f) -> """{"s":$s,"f":$f}""" })}}""" })
    /** Where the hand lies for these: from the lowest fretted note, wide enough for the highest. */
    private fun anchor(time: Double, events: List<Event>): String {
        val frets = events.flatMap { e -> e.notes.map { it.second } }.filter { it > 0 }
        val low = frets.minOrNull() ?: 1
        return """{"time":$time,"fret":$low,"width":${maxOf(4, (frets.maxOrNull() ?: low) - low + 1)}}"""
    }
    private fun body(events: List<Event>, from: Double) = """"notes":${notes(events)},"chords":${chords(events)},"anchors":[${anchor(from, events)}]"""

    private fun chart(spans: List<Span>): String {
        val all = spans.flatMap { it.events }
        val templates = list(SHAPES.map { (name, root) -> """{"name":"$name","displayName":"$name","frets":${frets(root)},"fingers":[1,3,4,-1,-1,-1]}""" })
        val phrases = list(spans.map { s ->
            val levels = listOf(s.events.filter { (it.at - s.from) % 2.0 == 0.0 }, s.events.filter { (it.at - s.from) % BEAT == 0.0 }, s.events)
            """{"start_time":${s.from},"end_time":${s.to},"max_difficulty":2,"levels":${list(levels.mapIndexed { d, e -> """{"difficulty":$d,${body(e, s.from)}}""" })}}"""
        })
        val anchors = list(spans.map { anchor(it.from, it.events) })
        return """{"templates":$templates,"notes":${notes(all)},"chords":${chords(all)},"anchors":$anchors,"phrases":$phrases}"""
    }

    private val manifest = """
feedpak_version: 1.14.0
title: $TITLE
artist: $ARTIST
duration: $LENGTH
arrangements:
- {id: bass, name: Bass, file: arrangements/bass.json, type: bass, tuning: [0, 0, 0, 0, 0, 0], capo: 0}
- {id: lead, name: Lead, file: arrangements/lead.json, type: guitar, tuning: [0, 0, 0, 0, 0, 0], capo: 0}
- {id: rhythm, name: Rhythm, file: arrangements/rhythm.json, type: guitar, tuning: [0, 0, 0, 0, 0, 0], capo: 0}
stems:
- {id: full, file: stems/full.wav, default: true}
song_timeline: song_timeline.json
lyrics: lyrics.json
cover: cover.png
"""

    private fun timeline(): String {
        val beats = list(List((LENGTH / BEAT).toInt()) { k -> """{"time":${k * BEAT},"measure":${if (k % 4 == 0) k / 4 + 1 else -1}}""" })
        val sections = list((listOf("intro" to (0.0 to 8.0)) + SECTIONS).mapIndexed { k, (name, t) -> """{"name":"$name","number":${k + 1},"time":${t.first}}""" })
        return """{"beats":$beats,"sections":$sections}"""
    }

    private val words = FIRST_LINE.split(' ').let { w -> list(w.mapIndexed { k, s -> """{"t":${8 + k * BEAT},"d":0.4,"w":"$s${if (k == w.lastIndex) "+" else ""}"}""" }) }

    private fun amp(name: String, instrument: String, gain: Int) = """{"name":"$name","instrument":"$instrument","blocks":[{"role":"amp","name":"Amp","params":{"Amp_Gain":$gain}}]}"""
    private val rigs = """{"rigs":[${amp("clean", "guitar", 20)},${amp("low", "bass", 30)}]}"""

    val cover: ByteArray by lazy {
        val image = BufferedImage(64, 64, BufferedImage.TYPE_INT_RGB)
        for (y in 0 until 64) for (x in 0 until 64) image.setRGB(x, y, (x * 4 shl 16) or (y * 4 shl 8) or 128)
        ByteArrayOutputStream().also { ImageIO.write(image, "png", it) }.toByteArray()
    }

    /** What the three parts sound like together, as a 16-bit stereo WAV file. */
    private fun sound(song: Feedpak): ByteArray {
        val rate = 48_000
        val plucks = song.parts.flatMap { val p = song.load(it); SimPlayer(1, spreadMs = 0.0).plucks(p, 0.0, p.length, 1.0, 0.0) }
        val mono = GuitarSynth(rate, 11).render(plucks, LENGTH)
        val loudest = mono.maxOf { kotlin.math.abs(it) }
        val b = ByteBuffer.allocate(44 + mono.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(36 + mono.size * 4).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(2)
            .putInt(rate).putInt(rate * 4).putShort(4).putShort(16).put("data".toByteArray()).putInt(mono.size * 4)
        for (v in mono) { val s = (v / loudest * 20_000).toInt().toShort(); b.putShort(s).putShort(s) }
        return b.array()
    }

    /** Reads back the WAV files made here; the game itself is given a real decoder by the device. */
    val decoder = fingersonfire.game.Decoder { b, _ ->
        val data = ByteBuffer.wrap(b, 44, b.size - 44).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        Pcm(48_000, ShortArray(data.remaining()).also { data.get(it) })
    }

    val bytes: ByteArray by lazy {
        val files = arrayOf(
            "manifest.yaml" to manifest.toByteArray(), "arrangements/bass.json" to chart(bass).toByteArray(), "arrangements/lead.json" to chart(lead).toByteArray(),
            "arrangements/rhythm.json" to chart(rhythm).toByteArray(), "song_timeline.json" to timeline().toByteArray(), "lyrics.json" to words.toByteArray(),
            "rigs.json" to rigs.toByteArray(), "cover.png" to cover,
        )
        zipOf(*files, "stems/full.wav" to sound(Feedpak.open(zipOf(*files))))
    }

    /** Notes in each part, all levels in. */
    val noteCounts by lazy { listOf("lead" to lead, "rhythm" to rhythm, "bass" to bass).map { (id, s) -> id to s.sumOf { x -> x.events.sumOf { it.notes.size } } } }
}
