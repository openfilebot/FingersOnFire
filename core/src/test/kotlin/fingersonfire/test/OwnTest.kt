package fingersonfire.test

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.Random
import javax.crypto.Cipher
import javax.crypto.spec.*
import fingersonfire.chart.FormatException
import fingersonfire.own.*

// ---- a sealer and a packer, written from the references' own test code, to check the openers against
private fun bstr(b: ByteArray) = Cbor.head(2, b.size.toLong()) + b
private fun wrap(kek: ByteArray, key: ByteArray): ByteArray {
    val c = Cipher.getInstance("AES/ECB/NoPadding").also { it.init(Cipher.ENCRYPT_MODE, SecretKeySpec(kek, "AES")) }; var a = ByteArray(8) { 0xA6.toByte() }; val r = Array(key.size / 8) { key.copyOfRange(it * 8, it * 8 + 8) }
    for (j in 0..5) for (i in 1..r.size) { val e = c.doFinal(a + r[i - 1]); a = e.copyOf(8); a[7] = (a[7].toInt() xor (r.size * j + i)).toByte(); r[i - 1] = e.copyOfRange(8, 16) }
    return a + r.reduce { x, y -> x + y }
}
fun seal(kek: ByteArray, plain: ByteArray, chunk: Int = 4096): ByteArray {
    val cek = ByteArray(32) { (it + 0x40).toByte() }; val base = byteArrayOf(1, 2, 3, 4, 5, 6, 7)
    val header = byteArrayOf(0xA5.toByte(), 1) + Cbor.head(1, 65792) + byteArrayOf(5) + bstr(base) + byteArrayOf(16, 0x63) + "fee".toByteArray() + byteArrayOf(0x20) + Cbor.head(0, chunk.toLong()) + Cbor.head(1, 65788) + Cbor.head(0, plain.size.toLong())
    val out = ByteArrayOutputStream(); out.write(byteArrayOf(0xD8.toByte(), 0x60, 0x84.toByte()) + bstr(header) + byteArrayOf(0xA0.toByte(), 0xF6.toByte(), 0x81.toByte(), 0x83.toByte(), 0x40, 0xA1.toByte(), 1, 0x24) + bstr(wrap(kek, cek)))
    val n = maxOf(1, (plain.size + chunk - 1) / chunk)
    for (i in 0 until n) { val g = Cipher.getInstance("AES/GCM/NoPadding"); g.init(Cipher.ENCRYPT_MODE, SecretKeySpec(cek, "AES"), GCMParameterSpec(128, base + byteArrayOf(0, 0, (i shr 8).toByte(), i.toByte(), if (i == n - 1) 1 else 0))); g.updateAAD(Envelope.aad("Encrypt", header)); out.write(g.doFinal(plain, i * chunk, minOf(chunk, plain.size - i * chunk))) }
    return out.toByteArray()
}
private fun varint(n: Int): ByteArray { val o = ByteArrayOutputStream(); var v = n; while (v > 127) { o.write(v and 127 or 128); v = v ushr 7 }; o.write(v); return o.toByteArray() }
private fun cid(kind: Int, b: ByteArray) = byteArrayOf(1, kind.toByte(), 0x12, 0x20) + sha256(b)
private fun written(c: ByteArray): String { val s = StringBuilder("b"); var v = 0; var n = 0; for (x in c) { v = v shl 8 or (x.toInt() and 255); n += 8; while (n >= 5) { n -= 5; s.append("abcdefghijklmnopqrstuvwxyz234567"[v shr n and 31]); v = v and ((1 shl n) - 1) } }; if (n > 0) s.append("abcdefghijklmnopqrstuvwxyz234567"[v shl (5 - n) and 31]); return s.toString() }
/** A file as a container of blocks under one root, and its address. */
fun pack(b: ByteArray, block: Int = 1000, roots: Boolean = true): Pair<ByteArray, String> {
    val leaves = (0 until maxOf(1, (b.size + block - 1) / block)).map { b.copyOfRange(it * block, minOf(b.size, (it + 1) * block)) }
    val tree = leaves.fold(ByteArray(0)) { a, l -> val link = byteArrayOf(0x0A) + varint(36) + cid(0x55, l) + byteArrayOf(0x12, 0, 0x18) + varint(l.size); a + byteArrayOf(0x12) + varint(link.size) + link } + byteArrayOf(0x0A, 2, 8, 2)
    val root = cid(0x70, tree); val head = byteArrayOf(0xA2.toByte(), 0x65) + "roots".toByteArray() + (if (roots) byteArrayOf(0x81.toByte(), 0xD8.toByte(), 0x2A) + bstr(byteArrayOf(0) + root) else byteArrayOf(0x80.toByte())) + byteArrayOf(0x67) + "version".toByteArray() + byteArrayOf(1)
    return (leaves.map { cid(0x55, it) to it } + (root to tree)).fold(varint(head.size) + head) { a, (c, d) -> a + varint(c.size + d.size) + c + d } to written(root)
}

private const val ME = "0x1111111111111111111111111111111111111111"
private const val TOKEN = "0xabcDEF1234567890abcdef1234567890ABCDEF12"
private fun row(key: String, payload: String, more: String = "") = """{"key":"$key","owner":"0x2222222222222222222222222222222222222222","creator":"0xbeef","createdAt":"0x100","expiresAt":"0x200","attributes":[{"name":"grp","type":"str","value":"haven.guitar.full"},{"name":"payload","type":"bytes","value":"0x${payload.toByteArray().hex()}"}$more]}"""
private fun gateOf(chain: String = "BaseMainnet", n: String = "75", more: String = "") = """{\"version\":3,\"epoch\":0,\"chain\":\"$chain\",\"tokenAddress\":\"$TOKEN\",\"threshold\":\"$n\"$more}"""

/** Answers from a table, and fails the test when anything else is asked for. */
private class Desk(val rows: List<String>, val files: Map<String, ByteArray> = emptyMap(), var holds: String? = "0x4b") : Net {
    val asked = ArrayList<String>(); var status = 200; var error = ""
    override fun send(url: String, post: ByteArray?, headers: Map<String, String>, most: Int): Net.Reply {
        asked += url; val body = post?.let { String(it) }.orEmpty()
        return when {
            "arkiv" in url -> Net.Reply(status, (if (error.isEmpty()) { val at = Regex(""""offset":"0x([0-9a-f]+)"""").find(body)?.groupValues?.get(1)?.toInt(16) ?: 0; """{"jsonrpc":"2.0","id":1,"result":{"data":${rows.drop(at).take(100)},"blockNumber":"0x1"}}""" } else """{"error":{"message":"$error"}}""").toByteArray())
            "publicnode" in url -> { if (holds == null) throw IOException("no connection"); same(true, ME.drop(2).padStart(64, '0') in body, "the balance asked for"); Net.Reply(200, """[{"id":0,"result":"$holds"}]""".toByteArray()) }
            else -> files.entries.firstOrNull { it.key in url }?.let { Net.Reply(200, it.value) } ?: Net.Reply(404, ByteArray(0))
        }
    }
}
private class Me(override var address: String?) : Account { override fun sign(typedData: String) = throw AssertionError("nothing should be signed") }

/** Stands in for foc-cache: keeps what it fetched, and fetches from the desk's table only what it has not got. */
private class Store(val desk: Desk) : Pieces {
    val kept = HashMap<String, ByteArray>(); val dropped = ArrayList<String>(); val kinds = ArrayList<String>(); var online = true
    private fun get(cid: String): ByteArray? = kept[cid] ?: desk.files.entries.firstOrNull { online && it.key in cid }?.value?.also { kept[cid] = it; desk.asked += cid }
    override fun piece(cid: String, calibration: Boolean, most: Int) = get(cid).also { kinds += "piece" }
    override fun clear(cid: String, most: Int) = get(cid).also { kinds += "clear" }
    override fun resident(cid: String) = cid in kept
    var clearFile: java.io.File? = null
    override fun localClear(cid: String) = clearFile
    override fun drop(cid: String) { kept.remove(cid); dropped += cid }
}
private class Shoebox : Saved { val all = HashMap<String, ByteArray>(); override fun read(name: String) = all[name]; override fun write(name: String, data: ByteArray?) { if (data == null) all.remove(name) else all[name] = data } }
/** The address of exactly these bytes. */
private fun address(b: ByteArray) = written(cid(0x55, b))

val ownTest = suite("own") {
    val kek = ByteArray(32) { (it + 1).toByte() }; val r = Random(1); val file = ByteArray(10_000).also { r.nextBytes(it) }
    case("a sealed file opens with its key, and with nothing else") {
        for (n in listOf(0, 1, 4095, 4096, 4097, 10_000)) same(true, file.copyOf(n).contentEquals(Envelope.open(seal(kek, file.copyOf(n)), kek)), "$n bytes")
        fails<FormatException>("another key") { Envelope.open(seal(kek, file), ByteArray(32) { 9 }) }; same(true, Envelope.isOne(seal(kek, file))); same(false, Envelope.isOne(file))
    }
    case("a sealed file that was changed, cut or rearranged never opens: every seventh byte changed in turn") {
        val s = seal(kek, file.copyOf(9000)); val head = s.size - 9000 - 3 * 16
        for (i in s.indices step 7) fails<FormatException>("byte $i") { Envelope.open(s.clone().also { it[i] = (it[i].toInt() xor 1).toByte() }, kek) }
        for (cut in listOf(1, 16, 1000, 9000 - 8192 + 16, 4112 + 9000 - 8192 + 16)) fails<FormatException>("cut by $cut") { Envelope.open(s.copyOf(s.size - cut), kek) }
        fails<FormatException>("two chunks swapped") { Envelope.open(s.copyOf(head) + s.copyOfRange(head + 4112, head + 8224) + s.copyOfRange(head, head + 4112) + s.copyOfRange(head + 8224, s.size), kek) }
        fuzz("sealed", s, 5_000) { b -> if (!b.contentEquals(s)) { Envelope.open(b, kek); throw AssertionError("a changed file opened") } }
    }
    case("a container is proved by its address alone") {
        val (car, name) = pack(file); same(true, file.contentEquals(Car.open(car, name))); same(true, file.contentEquals(Car.open(pack(file, roots = false).first))); same(null, Car.open(file))
        fails<FormatException>("another file under this name") { Car.open(pack(file.clone().also { it[5]++ }).first, name) }
        for (i in 60 until car.size step 11) fails<FormatException>("byte $i") { val x = Car.open(car.clone().also { it[i] = (it[i].toInt() xor 1).toByte() }, name); if (x != null && x.contentEquals(file)) throw FormatException("unchanged") }
        fuzz("container", car, 5_000) { b -> Car.open(b, name)?.let { if (!it.contentEquals(file)) throw AssertionError("a changed file was accepted") } }
        same("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", Car.name("bafkreihdwdcefgh4dqkjv67uzcmw7ojee6xedzdetojuzjevtenxquvyku")); same(true, Car.name("QmdfTbBqBPQ7VNxZEYEj14VmRuZBkqFbiwReogJgS1zR1n") != null)
    }
    case("the index: songs and gear are recognised, strangers and unreadable gates left out") {
        val d = Desk(listOf(row("0x1", """{"fcid":"bafy","name":"x.feedpak","x":{"fingersonfire":{"kind":"song","version":1,"name":"My Song","sample":true}}}"""), row("0x2", """{"piece":"baga","gate":"${gateOf()}","x":{"fingersonfire":{"kind":"item","slot":"character","name":"Robot"}}}"""),
            row("0x3", """{"fcid":"bafy","name":"Riff.sloppak"}"""), row("0x4", """{"fcid":"bafy","name":"thing.glb"}"""), row("0x5", """{"fcid":"bafy","name":"holiday.jpg"}"""), row("0x6", """{"piece":"baga","name":"a.feedpak","gate":"${gateOf("Dogechain")}"}"""), row("0x7", "not json"), row("0x8", """{"name":"nowhere.feedpak"}""")))
        val all = Index(d).read().associateBy { it.id }; same(setOf("0x1", "0x2", "0x3", "0x4"), all.keys); same("My Song", all["0x1"]!!.title); same(Slot.CHARACTER, all["0x2"]!!.slot); same(Gate(Chain.BASE, TOKEN.lowercase(), 75.toBigInteger()), all["0x2"]!!.gate); same("Riff", all["0x3"]!!.title); same(null, all["0x4"]!!.slot); same(false, all["0x4"]!!.song)
        same(null, Chain.of("solana")); same(Chain.BASE, Chain.of("0x2105")); same(Chain.BASE, Chain.of("eip155:8453"))
    }
    case("the index is read page by page, and left alone for a minute when it says so") {
        var t = 0L; val d = Desk(List(250) { row("0x$it", """{"fcid":"bafy","name":"s$it.feedpak"}""") }); val i = Index(d, now = { t }); same(250, i.read().size); same(3, d.asked.size)
        d.error = "429 slow down"; fails<FormatException> { i.read() }; val n = d.asked.size; fails<FormatException> { i.read() }; same(n, d.asked.size, "asked again too soon"); t = 61_000; d.error = ""; same(250, i.read().size)
    }
    val gated = row("0x2", """{"piece":"baga","name":"Song.feedpak.enc","pt_hash":"${sha256(file).hex()}","gate":"${gateOf()}"}""")
    fun library(d: Desk, me: Me, key: KeyUnwrapper? = KeyUnwrapper { _, _ -> kek.clone() }) = Library(d, Index(d), me, key, Store(d))
    case("access: what is held opens, what is not stays locked, and a check that fails is neither") {
        fun of(holds: String?, me: String? = ME) = library(Desk(listOf(gated), holds = holds), Me(me)).also { it.refresh() }.entries.single().access
        same(Access.OPEN, of("0x4b")); same(Access.LOCKED, of("0x4a")); same(Access.UNKNOWN, of(null)); same(Access.UNKNOWN, of("0x")); same(Access.LOCKED, of("0x4b", null))
        same(Access.OPEN, of("0x" + "f".repeat(64)), "the largest balance there is")
    }
    case("opening: fetched, proved, unsealed, kept in memory, and fetched once") {
        val d = Desk(listOf(gated), mapOf("baga" to pack(seal(kek, file)).first)); val l = library(d, Me(ME)); l.refresh(); val o = l.entries.single().item
        same(true, file.contentEquals(l.open(o))); val n = d.asked.size; l.open(o); same(n, d.asked.size, "fetched again")
        fun why(d: Desk, me: Me = Me(ME), key: KeyUnwrapper? = KeyUnwrapper { _, _ -> kek.clone() }) = library(d, me, key).let { x -> x.refresh(); try { x.open(x.entries.single().item); "opened" } catch (e: FormatException) { e.message!! } }
        same(true, "changed after it was sealed" in why(Desk(listOf(gated), mapOf("baga" to seal(kek, file).also { it[500]++ }))))
        same("opened", why(Desk(listOf(gated), mapOf("baga" to seal(kek, file.copyOf(99))))), "song pt_hash is not required")
        same(true, "does not hold" in why(Desk(listOf(gated), holds = "0x1"))); same(true, "could not be checked" in why(Desk(listOf(gated), holds = null))); same(true, "Connect your account" in why(Desk(listOf(gated)), Me(null))); same(true, "cannot open sealed" in why(Desk(listOf(gated)), key = null)); same(true, "could not be fetched" in why(Desk(listOf(gated))))
    }
    fun onDisk(name: String, test: (java.io.File) -> Unit) = case("song storage: $name") {
        val root = java.nio.file.Files.createTempDirectory("fingers-songs").toFile()
        try { test(root) } finally { root.deleteRecursively() }
    }
    val song by lazy { zipOf("album/manifest.yaml" to "title: Test\ncover: art.png\n".toByteArray(), "album/art.png" to SampleSong.cover) }
    onDisk("offline restart uses the CID for cover and playback without keys, and disconnect removes it") { root ->
        val desk = Desk(listOf(gated), mapOf("baga" to seal(kek, song)))
        val box = Shoebox(); val pieces = Store(desk); val wallet = Me(ME)
        fun start(key: KeyUnwrapper?) = Library(desk, Index(desk, saved = box), wallet, key, pieces, box, unlocked = UnlockedStore(root))
        val first = start(KeyUnwrapper { _, _ -> kek.clone() }); first.refresh()
        same(true, song.contentEquals(first.open(first.entries.single().item)))
        same(listOf("baga"), pieces.dropped); same(true, pieces.kept.isEmpty())
        same(listOf("baga.feedpak"), root.walk().filter { it.isFile }.map { it.name }.toList())
        desk.status = 500; desk.holds = null; pieces.online = false
        val next = start(null); fails<FormatException> { next.refresh() }
        val item = next.entries.single().item
        same(true, SampleSong.cover.contentEquals(next.cover(item)))
        same(true, song.contentEquals(next.open(item))); same(listOf("piece"), pieces.kinds)
        wallet.address = TOKEN
        fails<FormatException> { next.open(item) }; fails<FormatException> { next.cover(item) }
        wallet.address = ME
        desk.status = 200; desk.holds = "0x0"; next.refresh()
        fails<FormatException> { next.open(next.entries.single().item) }
        fails<FormatException> { next.cover(next.entries.single().item) }
        next.leave(); same(null, UnlockedStore(root).find(ME, "baga"))
    }
    onDisk("a full playable song and its art survive a new record key and an offline restart") { root ->
        val listedSong = row("0x2", """{"piece":"baga","name":"Song.feedpak.enc","gate":"${gateOf()}","x":{"guitar":{"tuning":"E Standard / Drop D"}}}""")
        val desk = Desk(listOf(listedSong), mapOf("baga" to seal(kek, SampleSong.bytes)))
        val pieces = Store(desk); val box = Shoebox(); val wallet = Me(ME)
        val events = ArrayList<String>()
        fun shelf(net: Desk, keys: KeyUnwrapper?): fingersonfire.game.Shelf {
            val library = Library(net, Index(net, saved = box), wallet, keys, pieces, box, unlocked = UnlockedStore(root))
            return fingersonfire.game.Shelf(library, wallet, SampleSong.decoder, PICTURES, timing = { events += it })
        }
        val first = shelf(desk, KeyUnwrapper { _, _ -> kek.clone() })
        first.refresh()
        val card = first.cards.single()
        same(true, card.published); same("0x2", card.id); same("", card.artist)
        same(listOf("Standard", "Drop D"), card.tunings)
        val opened = first.open("0x2", 48000)
        same(SampleSong.TITLE, opened.title)
        same(true, opened.parts.isNotEmpty())
        same(64, opened.cover?.width)
        pieces.online = false
        val newRecord = Desk(listOf(gated.replaceFirst("0x2", "0x3")))
        shelf(newRecord, null).refresh()
        newRecord.status = 500; newRecord.holds = null
        val second = shelf(newRecord, null)
        fails<FormatException> { second.refresh() }
        same(64, second.cover("0x3")?.width)
        same(listOf("Standard"), second.localTunings()["0x3"])
        events.clear()
        val replay = second.browse("0x3", 48000, needCover = false)
        same(true, events.any { "source=local" in it })
        same(true, events.none { "decode_ms=" in it })
        same(null, replay.cover); same(false, replay.ready)
        val moved = replay.moved(1)
        same(false, moved.ready)
        moved.prepare(); replay.prepare()
        same(true, replay.ready); same(true, moved.mix === replay.mix)
        same(opened.mix.frames, replay.mix.frames)
        same(1, events.count { "decode_ms=" in it })
        println("        " + events.joinToString(" | ") { it.substringAfter(' ') })
        same(opened.title, replay.title)
        same(opened.parts.map { it.strikes.size }, replay.parts.map { it.strikes.size })
        same(opened.stems, replay.stems)
        same(listOf("piece"), pieces.kinds)
        same(1, root.walk().count { it.isFile })
    }
    onDisk("old ciphertext migrates on display only when the key is already local") { root ->
        val desk = Desk(listOf(gated)); val pieces = Store(desk); pieces.online = false
        var local = false
        val keys = object : KeyUnwrapper {
            override fun key(item: Owned, account: Account): ByteArray = error("interactive request")
            override fun cachedKey(item: Owned, wallet: String) = if (local) kek.clone() else null
        }
        val lib = Library(desk, Index(desk), Me(ME), keys, pieces, unlocked = UnlockedStore(root))
        lib.refresh(); val item = lib.entries.single().item
        same(null, lib.cover(item)); same(true, pieces.kinds.isEmpty())
        pieces.kept["baga"] = seal(kek, song)
        same(null, lib.cover(item)); same(true, pieces.kinds.isEmpty())
        local = true
        same(true, SampleSong.cover.contentEquals(lib.cover(item)))
        same(true, song.contentEquals(lib.open(item)))
        same(listOf("piece"), pieces.kinds); same(listOf("baga"), pieces.dropped)
    }
    onDisk("failed persistence or authentication never evicts the original") { root ->
        val desk = Desk(listOf(gated), mapOf("baga" to seal(kek, song))); val pieces = Store(desk)
        val blocked = root.resolve("blocked").apply { createNewFile() }
        fun start(dir: java.io.File, key: ByteArray) = Library(desk, Index(desk), Me(ME), KeyUnwrapper { _, _ -> key.clone() }, pieces, unlocked = UnlockedStore(dir)).also { it.refresh() }
        val first = start(blocked, kek)
        same(true, song.contentEquals(first.open(first.entries.single().item)))
        val wrong = start(root, ByteArray(32))
        fails<FormatException> { wrong.open(wrong.entries.single().item) }
        same(true, pieces.dropped.isEmpty()); same(true, pieces.resident("baga"))
        same(null, UnlockedStore(root).find(ME, "baga"))
    }
    onDisk("wallet isolation, safe paths, interrupted writes and replacement") { root ->
        val store = UnlockedStore(root)
        same(null, store.write("../bad", "baga", song) { true })
        same(null, store.write(ME, "../bad", song) { true })
        var checks = 0
        same(null, store.write(ME, "baga", song) { ++checks == 1 })
        same(true, root.walk().none { it.isFile })
        store.write(TOKEN, "baga", song) { true }
        same(null, store.find(ME, "baga"))
        same(true, song.contentEquals(store.find(TOKEN.lowercase(), "baga")!!.readBytes()))
        store.write(ME, "baga", song) { true }
        store.clear(ME); same(true, store.find(TOKEN, "baga") != null)
    }
    onDisk("clear artwork uses the original local package without downloading or copying it") { root ->
        val cid = address(song)
        val desk = Desk(listOf(row("a", """{"fcid":"ipfs://$cid","name":"A.feedpak"}""")))
        val pieces = Store(desk)
        pieces.clearFile = root.resolve("original").apply { writeBytes(song) }
        val lib = Library(desk, Index(desk), Me(null), null, pieces, unlocked = UnlockedStore(root))
        lib.refresh(); same(true, SampleSong.cover.contentEquals(lib.cover(lib.entries.single().item)))
        same(true, pieces.kinds.isEmpty()); same(1, root.walk().count { it.isFile })
    }
    case("a sealed file opens when its record also carries the lookup hash of its address") {
        val (car, root) = pack(seal(kek, file))
        val listed = row("0x2", """{"piece":"baga","name":"Song.feedpak.enc","pt_hash":"${sha256(file).hex()}","gate":"${gateOf()}"}""", """,{"name":"sha256_ct","type":"str","value":"${sha256(root.toByteArray()).hex()}"}""")
        val l = library(Desk(listOf(listed), mapOf("baga" to car)), Me(ME)); l.refresh(); same(true, file.contentEquals(l.open(l.entries.single().item)))
    }
    case("a clear file is proved by its address, and a wrong copy is thrown away") {
        fun clear(name: String, served: ByteArray): Pair<Library, Store> { val d = Desk(listOf(row("0x1", """{"fcid":"$name","name":"a.feedpak"}""")), mapOf(name to served)); val s = Store(d); return Library(d, Index(d), Me(null), null, s).also { it.refresh() } to s }
        val name = address(file); val (l, s) = clear(name, file); same(true, file.contentEquals(l.open(l.entries.single().item))); same(listOf("clear"), s.kinds)
        val (liar, t) = clear(name, ByteArray(50)); fails<FormatException> { liar.open(liar.entries.single().item) }; same(listOf(name), t.dropped)
        val tree = pack(file).second; val (other, u) = clear(tree, file); fails<FormatException>("the address of a tree") { other.open(other.entries.single().item) }; same(0, u.kinds.size)
    }
    case("without a connection: the list, what is held and what was opened are still there, until disconnecting") {
        val d = Desk(listOf(gated), mapOf("baga" to seal(kek, file))); val s = Store(d); val box = Shoebox()
        fun start() = Library(d, Index(d, saved = box), Me(ME), KeyUnwrapper { _, _ -> kek.clone() }, s, box)
        start().let { it.refresh(); it.open(it.entries.single().item) }
        d.status = 500; d.holds = null; s.online = false
        val l = start(); fails<FormatException>("the failure is still told") { l.refresh() }; same(Access.OPEN, l.entries.single().access); same(true, file.contentEquals(l.open(l.entries.single().item)))
        l.leave(); val after = start(); fails<FormatException> { after.refresh() }; same(Access.UNKNOWN, after.entries.single().access, "what was held is forgotten")
        d.status = 200; d.holds = "0x1"; after.refresh(); d.holds = null; after.refresh(); same(Access.LOCKED, after.entries.single().access, "a no is remembered as well")
    }
    case("another account sees nothing of the last one's") {
        val me = Me(ME); val d = Desk(listOf(gated), mapOf("baga" to seal(kek, file))); val l = library(d, me); l.refresh(); val o = l.entries.single().item; val b = l.open(o); me.address = "0x3333333333333333333333333333333333333333"
        l.leave(); same(0, l.entries.size); same(true, b.all { it == 0.toByte() }, "wiped"); fails<FormatException> { l.open(o) }
    }
    case("memory: what is in use stays, the longest unused goes") {
        val v = Vault(100); v.put("a", ByteArray(40)); v.put("b", ByteArray(40)); v.use(setOf("a")); v.get("b"); v.put("c", ByteArray(40)); same(null, v.get("b")); same(40, v.get("a")?.size); same(80L, v.bytes)
    }
}
