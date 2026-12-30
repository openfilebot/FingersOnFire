package fingersonfire.test

import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Random
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import fingersonfire.chart.*

fun zipOf(vararg files: Pair<String, ByteArray>): ByteArray = ByteArrayOutputStream().also { o ->
    ZipOutputStream(o).use { z -> for ((n, b) in files) { z.putNextEntry(ZipEntry(n)); z.write(b); z.closeEntry() } }
}.toByteArray()

/** The sample song stays in its own folder; it is never copied into this repository. */
val sample: ByteArray? = File("../sampletrack.feedpak").takeIf { it.isFile }?.readBytes()

private fun json(s: String, comments: Boolean = false) = Json.parse(s.toByteArray(), comments)
private fun yaml(s: String) = Yaml.parse(s.trimIndent().toByteArray())

private fun damage(b: ByteArray, r: Random): ByteArray {
    if (b.isEmpty()) return b
    val at = r.nextInt(b.size)
    val n = 1 + r.nextInt(16)
    val end = (at + n).coerceAtMost(b.size)
    return when (r.nextInt(6)) {
        0 -> b.clone().also { it[at] = r.nextInt(256).toByte() }
        1 -> b.copyOfRange(0, at)
        2 -> b.copyOfRange(0, at) + b.copyOfRange(end, b.size)
        3 -> b.copyOfRange(0, end) + b.copyOfRange(at, b.size)
        4 -> b.copyOfRange(0, at) + ByteArray(n).also { r.nextBytes(it) } + b.copyOfRange(at, b.size)
        else -> b.clone().also { it[at] = "{}[]\"':-,|>#&* \n\\0"[r.nextInt(18)].code.toByte() }
    }
}

/** Damages [seed] many times: the reader may succeed or refuse, and nothing else. */
fun fuzz(what: String, seed: ByteArray, times: Int, read: (ByteArray) -> Unit) {
    val r = Random(20261229)
    repeat(times) { n ->
        var b = seed
        repeat(1 + r.nextInt(4)) { b = damage(b, r) }
        try { read(b) } catch (e: FormatException) { /* refused */ } catch (e: Throwable) {
            throw AssertionError("$what, round $n: $e", e)
        }
    }
}

val containersTest = suite("containers") {
    case("JSON values") {
        val v = json("""{"a":[1,-2.5e2,true,null],"b":"x\n\u00e9\"","c":{}}""").obj()
        same(listOf(1.0, -250.0, true, null), v["a"].list()); same("x\n\u00e9\"", v["b"].text())
    }
    case("JSON refuses what is not JSON") {
        for (s in listOf("", "{", "[1,]", "{\"a\":1,}", "[1 2]", "01x", "\"a", "nul", "1 2", "[1e999]", "// a\n1"))
            fails<FormatException>(s) { json(s) }
        fails<FormatException>("depth") { json("[".repeat(100_000)) }
    }
    case("JSON comments keep text that looks like one") {
        same("http://x", json("/* a */ {\"u\": \"http://x\" // b\n}", true).obj()["u"].text())
    }
    case("YAML as song tools write it") {
        val v = yaml("""
            # a song
            title: '007: It''s "On"'   # not a comment inside
            number: 007
            empty:
            arrangements:
            - id: lead
              tuning:
              - 0
              - -2
              capo: 0
            - id: bass
              tuning: [0, 0, -1, {deep: "a, b"}]
            nested:
              on: true
              text: |
                one
                  two
              folded: >-
                a
                b
            long: a name that goes on
              over two lines
            quote: "a\
              \ b\u00e9"
        """).obj()
        same("007: It's \"On\"", v["title"].text()); same("007", v["number"].text()); same(7, v["number"].int())
        same(null, v["empty"])
        val parts = v["arrangements"].objects()
        same(listOf("lead", "bass"), parts.map { it["id"].text() }); same(-2, parts[0]["tuning"].list()[1].int())
        same("a, b", parts[1]["tuning"].list()[3].obj()["deep"].text())
        same("one\n  two\n", v["nested"].obj()["text"].text()); same("a b", v["nested"].obj()["folded"].text())
        same("a name that goes on over two lines", v["long"].text()); same("a b\u00e9", v["quote"].text())
    }
    case("YAML refuses anchors, aliases, tags and tabs") {
        for (s in listOf("a: &x 1", "a: *x", "a: !!python/object 1", "a:\n\tb: 1", "a: [1, 2", "a: \"x", "a: 1\n  b: 2"))
            fails<FormatException>(s) { Yaml.parse(s.toByteArray()) }
    }
    case("zip round trip, stored and deflated") {
        val big = ByteArray(200_000) { (it % 7).toByte() }
        val z = Zip.open(zipOf("a/b.txt" to "hi".toByteArray(), "big" to big, "none" to ByteArray(0)))
        same(setOf("a/b.txt", "big", "none"), z.names); same("hi", String(z.read("a/b.txt")))
        same(true, big.contentEquals(z.read("big"))); same(0, z.read("none").size)
        fails<FormatException> { z.read("other") }
    }
    case("zip that lies about a size is refused before memory is taken") {
        val b = zipOf("x" to ByteArray(5000))
        val at = b.indices.first { b[it] == 0x50.toByte() && b[it + 1] == 0x4B.toByte() && b[it + 2] == 1.toByte() && b[it + 3] == 2.toByte() }
        fun claim(n: Int) = b.clone().also { for (k in 0..3) it[at + 24 + k] = (n ushr (8 * k)).toByte() }
        for (n in listOf(4999, 5001, 400_000_000)) fails<FormatException>("$n") { Zip.open(claim(n)).read("x") }
        same(5000, Zip.open(claim(5000)).read("x").size)
    }
    case("damaged JSON, YAML and zips: 30,000 of each") {
        fuzz("JSON", """{"notes":[{"t":1.5,"s":0,"f":3,"bnv":[{"t":0,"v":1}]}],"n":"a\u0041"}""".toByteArray(), 30_000) { Json.parse(it, true) }
        fuzz("YAML", "title: \"a b\"\nlist:\n- id: x\n  t: [0, {a: 1}]\n- 'y'\ntext: |\n  one\n  two\nfold: >\n  a\n".toByteArray(), 30_000) { Yaml.parse(it) }
        fuzz("zip", zipOf("manifest.yaml" to "title: x\n".toByteArray(), "a/b" to ByteArray(300) { it.toByte() }), 30_000) { b ->
            Zip.open(b).let { z -> z.names.forEach { z.read(it) } }
        }
    }
    case("the sample song opens") {
        val z = Zip.open(sample ?: return@case println("        (sample song not found: skipped)"))
        val m = Yaml.parse(z.read("manifest.yaml")).obj()
        same("South Park Theme", m["title"].text()); near(38.127, m["duration"].num(), 1e-9)
        for (p in m["arrangements"].objects()) {
            val chart = Json.parse(z.read(p["file"].text())).obj()
            val singles = chart["notes"].list().size
            val chords = chart["chords"].objects()
            if (p["type"].text() != "vocals") {
                same(p["event_count"].int(), singles + chords.size, "${p["id"].text()} events")
                same(p["note_count"].int(), singles + chords.sumOf { it["notes"].list().size }, "${p["id"].text()} notes")
            }
        }
    }
}
