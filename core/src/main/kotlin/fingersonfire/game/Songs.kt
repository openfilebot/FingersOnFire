package fingersonfire.game

import fingersonfire.audio.Mix
import fingersonfire.audio.Pcm
import fingersonfire.audio.Tone
import fingersonfire.audio.at
import fingersonfire.chart.Feedpak
import fingersonfire.chart.FormatException
import fingersonfire.chart.Json
import fingersonfire.chart.Part
import fingersonfire.model.Pictures
import fingersonfire.practice.Easier

/** Turns a compressed stem into sound. Android and the tests each have their own. */
fun interface Decoder { fun decode(b: ByteArray, name: String): Pcm }

/** Opens a song file: reads its parts, and brings its stems to the device's rate and into memory. */
object Songs {
    /** Sound held at once, at most: 16-bit stereo takes about 11 MB a minute. */
    const val SOUND_BYTES = 260L * 1024 * 1024

    fun open(b: ByteArray, rate: Int, decoder: Decoder, pictures: Pictures, most: Long = SOUND_BYTES): Opened {
        val f = Feedpak.open(b)
        val refused = ArrayList<Pair<String, String>>()
        val parts = ArrayList<Part>()
        for (i in f.parts) {
            val why = i.problem
            if (why != null) { refused += i.name to why; continue }
            // One damaged part does not cost the others.
            try { val p = f.load(i); if (p.strikes.isEmpty()) refused += i.name to "This part has no notes." else parts += p } catch (e: FormatException) { refused += i.name to (e.message ?: "This part is damaged.") }
        }
        val named = parts.map { p -> p.info.id to p }
        val (mix, stems) = sound(f, rate, decoder, most)
        mix.attacks // found now, not while the audio waits
        val tones = if (f.has("rigs.json")) try { Tone.fromRigs(Json.parse(f.bytes("rigs.json"))) } catch (e: FormatException) { emptyMap() } else emptyMap()
        val cover = try { f.cover()?.let(pictures::cover) } catch (e: FormatException) { null }
        return Opened(f.title.ifEmpty { "Untitled" }, f.artist, named.map { it.second }, refused, mix, stems, cover, tones) { p, share ->
            // The chart's own easier levels, where it has them.
            if (p.phrases.none { it.top > 0 }) Easier.of(p, share)
            else f.parts.firstOrNull { it.id == p.info.id }?.let { synchronized(f) { f.load(it, share) } }?.takeIf { it.strikes.isNotEmpty() } ?: p
        }
    }

    private fun sound(f: Feedpak, rate: Int, decoder: Decoder, most: Long): Pair<Mix, List<String>> {
        if (f.stems.isEmpty()) throw FormatException("This song has no sound in it.")
        // A stem that is off by default is usually the full mix beside its own parts: both at once would double it.
        val each = (f.length * rate * 4).toLong().coerceAtLeast(1)
        val on = f.stems.filter { it.on }.ifEmpty { f.stems.take(1) }
        val all = if (each * f.stems.size <= most) f.stems else on
        val separate = each * all.size <= most
        var sum: ShortArray? = null
        val out = ArrayList<Pcm>()
        for (s in all) {
            val p = decoder.decode(f.bytes(s.file), s.file).at(rate)
            if (separate) { out += p; continue }
            // Too long to keep apart: mixed into one as they are read.
            val a = sum
            if (a == null) sum = p.data else { val m = if (p.data.size > a.size) p.data else a; val o = if (m === a) p.data else a; for (i in o.indices) m[i] = (m[i] + o[i]).coerceIn(-32768, 32767).toShort(); sum = m }
        }
        if (!separate) return Mix(listOf(Pcm(rate, sum!!))) to listOf("Song")
        val mix = Mix(out)
        all.forEachIndexed { k, s -> mix.gains[k] = if (s in on) 1f else 0f }
        return mix to all.map { it.name.ifEmpty { it.id }.replaceFirstChar(Char::uppercase).take(30) }
    }
}
