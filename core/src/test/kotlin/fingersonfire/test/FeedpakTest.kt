package fingersonfire.test

import fingersonfire.chart.*

private const val MANIFEST = """
feedpak_version: 1.14.0
title: 1234
artist: Nobody
duration: 20
arrangements:
- id: Lead!
  name: Lead
  file: a/lead.json
  tuning: [-2, 0, 0, 0, 0, 0]
  capo: 2
  type: guitar
- id: lead
  file: a/other.json
  type: guitar
- id: seven
  file: a/lead.json
  type: guitar
  tuning: [0, 0, 0, 0, 0, 0, 0]
- id: sing
  file: a/lead.json
  type: vocals
stems:
- {id: full, file: full.ogg, default: true}
lyrics: words.json
"""

private const val LEAD = """{
 "tuning":[9,9,9,9,9,9],"capo":9,
 "templates":[{"name":"E5","displayName":"E5!","frets":[0,2,2,-1,-1,-1],"fingers":[-1,1,2,-1,-1,-1]}],
 "notes":[
  {"t":3,"s":5,"f":7,"sus":1.5,"bn":2,"bnv":[{"t":0.5,"v":1},{"t":1,"v":2}],"vb":true,"fg":3},
  {"t":1,"s":2,"f":5,"ho":true,"pm":1},
  {"t":1.004,"s":3,"f":5,"sl":9,"slu":-1,"ln":true},
  {"t":4,"s":0,"f":12,"hm":true}, {"t":5,"s":0,"f":0}, {"t":-3,"s":0,"f":1}, {"t":6,"s":1,"f":900}],
 "chords":[{"t":2,"id":0},{"t":2.5,"id":0,"hd":true,"notes":[{"s":1,"f":2,"fhm":true},{"s":0,"f":0}]}],
 "anchors":[{"time":4,"fret":7,"width":4},{"time":1,"fret":5,"width":4}],
 "handshapes":[{"chord_id":0,"start_time":2,"end_time":3,"arp":true},{"chord_id":7,"start_time":2,"end_time":3}],
 "phrases":[{"start_time":0,"end_time":2.4,"max_difficulty":2,"levels":[
   {"difficulty":0,"notes":[{"t":1,"s":2,"f":5}],"chords":[]},
   {"difficulty":2,"notes":[{"t":1,"s":2,"f":5},{"t":1.5,"s":2,"f":7}],"chords":[]}]}],
 "beats":[{"time":0,"measure":1},{"time":0.5,"measure":-1},{"time":2,"measure":2}],
 "sections":[{"name":"verse","number":1,"time":2},{"name":"intro","number":1,"time":0}],
 "tones":{"changes":[{"t":2,"name":"lead"}]}}"""

private const val WORDS = """[{"t":1,"d":0.2,"w":"Hel-"},{"t":1.3,"d":0.2,"w":"lo"},{"t":1.6,"d":0.2,"w":"you+"},
 {"t":2,"d":0.2,"w":"next"},{"t":9,"d":0.2,"w":"far"}]"""

private fun pack(manifest: String = MANIFEST, lead: String = LEAD, vararg more: Pair<String, String>, top: String = "") = zipOf(
    *(listOf("manifest.yaml" to manifest, "a/lead.json" to lead, "a/other.json" to "{}", "words.json" to WORDS) + more)
        .map { (n, s) -> top + n to s.toByteArray() }.toTypedArray(),
)

val feedpakTest = suite("feedpak") {
    case("manifest: names, ids, and parts that cannot be played say why") {
        val p = Feedpak.open(pack())
        same("1234", p.title)
        same(listOf("lead", "lead2", "seven"), p.parts.map { it.id })
        same("This part is for 7 strings. The highway has six.", p.parts[2].problem)
        fails<FormatException> { p.load(p.parts[2]) }
        same(listOf(Stem("full", "full", "full.ogg", true)), p.stems)
    }
    case("notes: every field, in time order, struck together when written together") {
        val part = Feedpak.open(pack()).let { it.load(it.parts[0]) }
        same(listOf(1.0, 2.0, 2.5, 3.0, 4.0, 5.0), part.strikes.map { it.time })
        val (a, b) = part.strikes[0].notes
        same(Tech.HAMMER or Tech.PALM_MUTE, a.tech); same(9, b.slideTo); same(-1, b.slideOff); same(Tech.LINK, b.tech)
        val bent = part.strikes[3].notes.single()
        same(listOf(BendPoint(0.5, 1.0), BendPoint(1.0, 2.0)), bent.bendCurve); near(2.0, bent.bend, 0.0)
        same(3, bent.finger); near(4.5, part.strikes[3].end, 1e-9)
    }
    case("chords: shape used when no notes are given, repeats and mutes kept") {
        val part = Feedpak.open(pack()).let { it.load(it.parts[0]) }
        same(listOf(0 to 0, 1 to 2, 2 to 2), part.strikes[1].notes.map { it.string to it.fret })
        same("E5!", part.strikes[1].shape?.name); same(true, part.strikes[2].repeat)
        same(listOf(0, 1), part.strikes[2].notes.map { it.string }); same(true, part.strikes[2].notes[1].has(Tech.MUTE))
        same(1, part.shapes.size); same(true, part.shapes[0].arpeggio)
    }
    case("catalog reads offsets from the chart only when absent from the manifest") {
        same(-2, Feedpak.open(pack()).arrangements().first().tuning.first())
        val legacy = MANIFEST.replace("  tuning: [-2, 0, 0, 0, 0, 0]", "")
        same(9, Feedpak.open(pack(legacy)).arrangements().first().tuning.first())
        same(false, Feedpak.open(pack(legacy, "{}")).arrangements().any { it.file == "a/lead.json" })
    }
    case("pitch: manifest tuning and capo win over the chart's; harmonics ring above the fret") {
        val part = Feedpak.open(pack()).let { it.load(it.parts[0]) }
        same(38 + 2, part.pitch(part.strikes[5].notes[0]), "open string under the capo")
        same(50 + 5, part.pitch(part.strikes[0].notes[0]), "fretted note")
        same(38 + 12, part.pitch(part.strikes[4].notes[0]), "harmonic with no node there falls back to its fret")
    }
    case("how far a recording lies from concert pitch: read, whole octaves left out, damage ignored, and moved to fit a guitar") {
        fun cents(v: String, inChart: Boolean = false) = Feedpak.open(if (inChart) pack(lead = LEAD.replaceFirst("\"capo\":9", "\"capo\":9,\"centOffset\":$v")) else pack(MANIFEST.replaceFirst("  capo: 2\n", "  capo: 2\n  centOffset: $v\n"))).let { it.load(it.parts[0]) }.info.cents
        same(-13.5, cents("-13.5")); same(35.0, cents("35", true)); same(0.0, cents("-1200")); same(0.0, cents("1e300")); same(0.0, cents("700")); same(-20.0, cents("-1220.0", true))
        val p = Feedpak.open(pack()).let { it.load(it.parts[0]) }; same(3800, p.opens[0]); same(4500, p.opens[1]); same(setOf(0, 1, 2, 3, 5), p.used)
        val m = p.moved(200); same(4000, m.opens[0]); same(p.pitch(p.strikes[0].notes[0]) + 2, m.pitch(m.strikes[0].notes[0])); same(p.opens, m.moved(-200).opens); val c = p.moved(-38); same(-38.0, c.info.cents); same(p.info.tuning[0], c.info.tuning[0]); same(p, p.moved(0))
    }
    case("hands, sections and beats") {
        val part = Feedpak.open(pack()).let { it.load(it.parts[0]) }
        same(listOf(Hand(1.0, 4.0, 5, 4), Hand(4.0, 20.0, 7, 4)), part.hands)
        same(listOf("intro" to 2.0, "verse" to 20.0), part.sections.map { it.name to it.end })
        same(listOf(0, -1, 1), part.beats.map { it.bar })
    }
    case("the song's timeline wins over a chart's, and a chart's own block over both") {
        val shared = "line.json" to """{"beats":[{"time":7,"measure":1}],"sections":[]}"""
        val a = Feedpak.open(pack(MANIFEST + "song_timeline: line.json\n", LEAD, shared)).let { it.load(it.parts[0]) }
        same(listOf(7.0), a.beats.map { it.time }); same(0, a.sections.size)
        val own = LEAD.replaceFirst("{", """{"rocksmith":{"beats":[{"time":8,"measure":1}]},""")
        val b = Feedpak.open(pack(MANIFEST + "song_timeline: line.json\n", own, shared)).let { it.load(it.parts[0]) }
        same(listOf(8.0), b.beats.map { it.time })
    }
    case("difficulty: each phrase at its share of its own hardest level") {
        val p = Feedpak.open(pack())
        same(1, p.load(p.parts[0], 0.0).noteCount); same(1, p.load(p.parts[0], 0.5).noteCount); same(2, p.load(p.parts[0], 0.9).noteCount)
        same(2, p.load(p.parts[0]).phrases.single().top)
    }
    case("lyrics: joined syllables, line ends and long gaps") {
        same(listOf("Hello you", "next", "far"), Feedpak.open(pack()).lyrics().map { l -> l.joinToString("") { it.text }.trim() })
    }
    case("one top folder is fine; unsafe paths, no manifest and newer versions are refused") {
        same("1234", Feedpak.open(pack(top = "song/")).title)
        fails<FormatException> { Feedpak.open(zipOf("x" to ByteArray(1))) }
        fails<FormatException> { Feedpak.open(pack(MANIFEST.replace("1.14.0", "2.0.0"))) }
        for (bad in listOf("../a.json", "/a.json", "a//b", "c:x", "a\\\\b")) {
            val p = Feedpak.open(pack(MANIFEST.replaceFirst("a/lead.json", "\"$bad\"")))
            fails<FormatException>(bad) { p.load(p.parts[0]) }
        }
    }
    case("damaged charts: 10,000") {
        fuzz("chart", LEAD.toByteArray(), 10_000) { b ->
            val p = Feedpak.open(zipOf("manifest.yaml" to MANIFEST.toByteArray(), "a/lead.json" to b))
            val part = p.load(p.parts[0]); part.strikes.forEach { s -> s.notes.forEach { part.pitch(it) } }
            p.load(p.parts[0], 0.3)
        }
    }
    case("the sample song: every note, nothing out of order, levels agree with the full chart") {
        val p = Feedpak.open(SampleSong.bytes)
        same(listOf("bass", "lead", "rhythm"), p.parts.map { it.id })
        for ((id, notes) in SampleSong.noteCounts) {
            val part = p.load(p.parts.first { it.id == id })
            same(notes, part.noteCount, "$id notes")
            same(true, part.strikes.zipWithNext().all { (a, b) -> a.time < b.time }, "$id in order")
            same(part.strikes, p.load(part.info, 0.999).strikes, "$id hardest level")
            same(76, part.beats.size); same(5, part.sections.size)
        }
        same(true, p.lyrics().first().joinToString("") { it.text }.startsWith(SampleSong.FIRST_LINE))
        same(true, p.cover().contentEquals(SampleSong.cover))
    }
}
