package fingersonfire.test

import kotlin.math.*
import fingersonfire.audio.*
import fingersonfire.chart.Json
import fingersonfire.chart.Part
import fingersonfire.chart.PartInfo
import fingersonfire.chart.ToneChange
import fingersonfire.game.*
import fingersonfire.ui.Settings

class MapStore : Store { val all = HashMap<String, String>(); override fun read(name: String) = all[name]; override fun write(name: String, text: String?) { if (text == null) all.remove(name) else all[name] = text } }

val toneTest = suite("tone") {
    case("tone lookup matches reverse scan across seeks, ties and instrument changes") {
        val bank = linkedMapOf("base" to Tone.CLEAN, "lead" to Tone.LEAD, "low" to Tone.BASS.copy(name = "Low"))
        val resolver = SongTones(bank)
        fun part(changes: List<ToneChange>, bass: Boolean = false) = Part(
            PartInfo("test", "tones", bass, emptyList(), 0, "", null), 600.0,
            emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), changes, emptyList())
        val names = listOf("base", "lead", "missing", "low")
        val data = List(4096) { ToneChange((it / 2) * 0.25, names[it % 4]) }
        var reads = 0
        val counted = object : AbstractList<ToneChange>() {
            override val size get() = data.size
            override fun get(index: Int): ToneChange { reads++; return data[index] }
        }
        val p = part(counted)
        val times = doubleArrayOf(-0.1, 0.0, 511.75, 0.25, 600.0, 0.249, 250.5, 2.1)
        val expected = times.map { t -> counted.lastOrNull { it.time <= t }?.let { bank[it.name] } ?: Tone.CLEAN }
        val before = reads
        resolver.at(p, 0.0)
        reads = 0
        for (i in times.indices) same(expected[i], resolver.at(p, times[i]))
        println("        tone reads across seeks: $before -> $reads")
        check(reads <= times.size * 14)
        val unordered = part(listOf(ToneChange(2.0, "lead"), ToneChange(1.0, "base")))
        same(Tone.CLEAN, resolver.at(unordered, 3.0))
        same(Tone.LEAD, resolver.at(p, 0.0))
        val low = part(listOf(ToneChange(0.0, "missing")), true)
        same(bank["low"], resolver.at(low, 1.0))
        same(Tone.CLEAN, resolver.at(part(emptyList()), 1.0))
        val none = SongTones(emptyMap())
        same(Tone.BASS, none.at(low, 1.0))
        same(null, none.at(p, 1.0))
    }
    val rate = 48_000
    fun play(t: Tone, x: FloatArray): FloatArray { val c = ToneChain(rate); c.tone = t; val out = FloatArray(x.size * 2); val b = FloatArray(192); val m = FloatArray(384); var i = 0; while (i + 192 <= x.size) { x.copyInto(b, 0, i, i + 192); m.fill(0f); c.add(b, 192, m, 1f); m.copyInto(out, i * 2); i += 192 }; return FloatArray(x.size) { out[2 * it] } }
    fun level(x: FloatArray, a: Double, b: Double) = sqrt((a * rate).toInt().rangeTo((b * rate).toInt() - 1).sumOf { (x[it] * x[it]).toDouble() } / ((b - a) * rate))
    val g = GuitarSynth(rate, 2); val riff = g.cable(g.render(List(8) { Pluck(0.2 + it * 0.4, it % 4, 40.0 + it * 3, 0.38) }, 6.0), 0.35f)
    case("every sound is about as loud, never too loud, and silent when the hands are off") {
        for (t in Tone.BUILT_IN + Tone.BASS) { val y = play(t, riff); same(true, y.all { it.isFinite() && abs(it) < 1.2f }, "${t.name}: ${y.maxOf { abs(it) }}"); val l = 20 * log10(level(y, 0.5, 3.0)); same(true, l in -32.0..-8.0, "${t.name} plays at $l dB"); val rest = 20 * log10(level(y, 5.2, 5.9) + 1e-9); same(true, rest < l - 35, "${t.name} hisses at $rest dB") }
    }
    case("the note stays the note: drive adds overtones of it, and no false ones") {
        val hz = 1244.5; val x = FloatArray(rate) { (0.3 * sin(2 * PI * hz * it / rate)).toFloat() }; val y = play(Tone.LEAD.copy(echo = 0f, room = 0f), x)
        fun at(f: Double): Double { var a = 0.0; var b = 0.0; for (i in rate / 2 until rate) { val w = 0.5 - 0.5 * cos(2 * PI * (i - rate / 2) / (rate / 2)); a += y[i] * w * cos(2 * PI * f * i / rate); b += y[i] * w * sin(2 * PI * f * i / rate) }; return hypot(a, b) }
        val own = at(hz); same(true, at(3 * hz) > own * 0.01, "no drive"); for (k in 14..40) { val fold = abs(((k * hz + rate / 2) % rate) - rate / 2); if ((1..18).none { abs(fold - it * hz) < 30 } && fold in 60.0..5000.0) same(true, at(fold) < own * 0.004, "a false note at ${fold.toInt()} Hz: ${20 * log10(at(fold) / own)} dB") }
    }
    case("changing the sound while playing makes no click") {
        val c = ToneChain(rate); c.tone = Tone.CLEAN; val x = FloatArray(rate) { (0.2 * sin(2 * PI * 110 * it / rate)).toFloat() }; val b = FloatArray(192); val all = ArrayList<Float>(); var i = 0
        while (i + 192 <= x.size) { if (i == 192 * 120) c.tone = Tone.CLEAN.copy(name = "other", treble = 0.4f); x.copyInto(b, 0, i, i + 192); val m = FloatArray(384); c.add(b, 192, m, 1f); for (k in 0 until 192) all += m[2 * k]; i += 192 }
        fun jump(a: Int, e: Int) = (a until e).maxOf { abs(all[it] - all[it - 1]) }
        same(true, jump(192 * 115, 192 * 160) < 1.6f * jump(10_000, 20_000), "jump ${jump(192 * 115, 192 * 160)} against ${jump(10_000, 20_000)}; at ${(192 * 115 until 192 * 160).maxByOrNull { abs(all[it] - all[it - 1]) }!! - 192 * 120} samples after the change: " + (192 * 115 until 192 * 160).maxByOrNull { abs(all[it] - all[it - 1]) }!!.let { m -> (m - 4..m + 4).map { "%.3f".format(all[it]) } })
    }
    case("the sample's rigs become sounds, by name") {
        val z = fingersonfire.chart.Zip.open(SampleSong.bytes); val t = Tone.fromRigs(Json.parse(z.read("rigs.json"))); println("        " + t.values.joinToString { "%s: drive %.2f%s".format(it.name, it.drive, if (it.forBass) ", bass" else "") }); same(true, t.isNotEmpty() && t.values.any { it.forBass })
    }
}

val progressTest = suite("progress") {
    case("catalog tuning combines with hearts and play order, including multi-part songs") {
        val c = Catalog(MapStore())
        val songs = listOf("a", "b", "c").map { fingersonfire.ui.SongCard(it, it, "", 0.0, null) }
        fun ids() = c.select(songs).map { it.id }
        c.filter("Drop D"); same(emptyList<String>(), ids())
        c.updateTunings(mapOf("a" to listOf("Standard", "Drop D"), "b" to listOf("Drop D")))
        c.played("b"); c.sort(fingersonfire.ui.SongOrder.MOST)
        same(listOf("b", "a"), ids())
        same(listOf("Standard", "Drop D", "Unknown"), c.choices)
        c.toggle("a"); c.showFavorites(true); same(listOf("a"), ids())
        c.filter("Standard"); same(listOf("a"), ids())
        c.filter("Unknown"); c.showFavorites(false); same(listOf("c"), ids())
        c.filter(null); same(listOf("b", "a", "c"), ids())
    }
    case("catalog orders all and favorite songs, persists counts and honors the current shelf") {
        val store = MapStore()
        val c = Catalog(store)
        val songs = listOf("z", "a", "b").map { fingersonfire.ui.SongCard(it, it, "", 0.0, null) }
        fun ids() = c.select(songs).map { it.id }
        c.toggle("z"); c.toggle("a"); c.played("b"); c.played("z"); c.played("z")
        same(listOf("z", "a", "b"), ids())
        c.sort(fingersonfire.ui.SongOrder.LEAST); same(listOf("a", "b", "z"), ids())
        c.sort(fingersonfire.ui.SongOrder.TITLE); same(listOf("a", "b", "z"), ids())
        c.sort(fingersonfire.ui.SongOrder.MOST); same(listOf("z", "b", "a"), ids())
        c.showFavorites(true); same(listOf("z", "a"), ids())
        same(listOf("a"), c.select(songs.drop(1)).map { it.id })
        c.toggle("z"); same(listOf("a"), ids())
        val restored = Catalog(store)
        same(c.order, restored.order); same(2, restored.plays("z")); same(false, restored.liked("z"))
        restored.clearPlays(); same(0, Catalog(store).plays("z")); same(true, Catalog(store).liked("a"))
        store.write("catalog", "{"); same(0, Catalog(store).plays("z"))
    }
    case("progress is kept, and survives being written and read, and being damaged") {
        val s = MapStore(); val p = Progress(s); p.part("0x1", "lead", "A \"song\"\n", "Lead", 3, 40); p.pass("0x1", "lead", "Part A", 0.8, 0.7, 12); p.pass("0x1", "lead", "Part A", 0.95, 0.7, 12); p.pass("0x1", "lead", "Part A", 0.5, 1.0, 12); p.proof("0x1", "lead", "Part A", true, 100)
        val q = Progress(s); same(p["0x1", "lead"], q["0x1", "lead"]); same(0.95, q["0x1", "lead"]!!.pieces["Part A"]!!.best); same(101L, q["0x1", "lead"]!!.pieces["Part A"]!!.memory.due); near(0.3, q.learned("0x1").toDouble(), 1e-6)
        val r = java.util.Random(1); repeat(3000) { val t = s.all["progress"]!!.toCharArray(); repeat(3) { t[r.nextInt(t.size)] = "{}[],:\"0a\\"[r.nextInt(10)] }; Progress(MapStore().also { it.all["progress"] = String(t) }).today(105, setOf("0x1")) }
    }
    case("a faster clean pass is better; a faster careless one is not") {
        val p = Progress(MapStore()); p.part("s", "l", "S", "Lead", 1, 10); val best = { p["s", "l"]!!.pieces["A"]!!.let { it.best to it.speed } }
        p.pass("s", "l", "A", 0.92, 0.7, 5); p.pass("s", "l", "A", 0.90, 0.8, 5); same(0.90 to 0.8, best()); p.pass("s", "l", "A", 0.7, 1.0, 5); same(0.90 to 0.8, best()); p.pass("s", "l", "A", 1.0, 0.75, 5); same(0.90 to 0.8, best())
    }
    case("today: a warm-up, what is due, the weakest, then the whole song; and only what can be opened") {
        val p = Progress(MapStore()); p.part("s", "l", "Song", "Lead", 4, 40); for ((n, c) in listOf("A" to .95, "B" to .95, "C" to .6)) p.pass("s", "l", n, c, 1.0, 10); p.proof("s", "l", "A", true, 90); p.proof("s", "l", "A", true, 91); p.proof("s", "l", "B", true, 90)
        same(listOf("s/l|A", "s/l|B", "s/l|C", "s/l|"), p.today(92, setOf("s")).map { it.id }); same(0, p.today(92, setOf("other")).size)
    }
    case("settings are kept, and out-of-range ones brought back") {
        val s = Settings(1.2f, 0.5f, true, true, true, true, 1.4f, 20, 38, false, true, 0.5f, 1.1f, 2); same(s, SettingsText.read(SettingsText.write(s))); same(Settings(), SettingsText.read("nonsense")); same(1.5f, SettingsText.read("""{"textSize":99}""").textSize)
    }
}
