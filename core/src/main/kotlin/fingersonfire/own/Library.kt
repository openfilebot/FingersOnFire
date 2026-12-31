package fingersonfire.own

import java.io.IOException
import java.io.File
import java.math.BigInteger
import fingersonfire.chart.FormatException
import fingersonfire.chart.Feedpak
import fingersonfire.chart.Json
import fingersonfire.chart.flag
import fingersonfire.chart.int
import fingersonfire.chart.list
import fingersonfire.chart.num
import fingersonfire.chart.obj
import fingersonfire.chart.objects
import fingersonfire.chart.text

/** One request over the network. Android makes it real; tests answer it themselves. Never called on the game's thread. */
interface Net {
    class Reply(val status: Int, val body: ByteArray)

    /** [most] is the largest answer worth having. Throws [java.io.IOException] when there is no connection. */
    fun send(url: String, post: ByteArray? = null, headers: Map<String, String> = emptyMap(), most: Int = 8 shl 20): Reply
}

enum class Chain(val wire: String, val id: Long, val rpc: String) {
    ETHEREUM("EthMainnet", 1, "https://ethereum-rpc.publicnode.com"),
    SEPOLIA("EthSepolia", 11155111, "https://ethereum-sepolia-rpc.publicnode.com"),
    BASE("BaseMainnet", 8453, "https://base-rpc.publicnode.com"),
    BASE_SEPOLIA("BaseSepolia", 84532, "https://base-sepolia-rpc.publicnode.com"),
    OPTIMISM("OptimismMainnet", 10, "https://optimism-rpc.publicnode.com"),
    OPTIMISM_SEPOLIA("OptimismSepolia", 11155420, "https://optimism-sepolia-rpc.publicnode.com"),
    ARBITRUM("ArbitrumOne", 42161, "https://arbitrum-one-rpc.publicnode.com"),
    ARBITRUM_SEPOLIA("ArbitrumSepolia", 421614, "https://arbitrum-sepolia-rpc.publicnode.com");

    companion object {
        /** Null for one that is not known. It must never be taken for another: that would ask the wrong chain. */
        fun of(s: String): Chain? = entries.firstOrNull { it.wire == s } ?: s.removePrefix("eip155:").let { n -> (if (n.startsWith("0x")) n.drop(2).toLongOrNull(16) else n.toLongOrNull())?.let { id -> entries.firstOrNull { it.id == id } } }
    }
}

/** Who may open something: holders of [amount] of a token, in the token's smallest unit. */
data class Gate(val chain: Chain, val token: String, val amount: BigInteger) {
    override fun toString() = "${chain.wire}:$token:$amount"
}

enum class Slot { STAGE, CHARACTER, GUITAR, NOTE, PLATE, EFFECTS }

/** A song or an item in the index. [slot] is null for a song, and for a model whose maker did not say what it is. */
class Owned(
    val id: String, val song: Boolean, val slot: Slot?, val title: String, val by: String, val sample: Boolean, val gate: Gate?, val gateText: String?,
    /** Where it is: in the clear, or sealed. */
    val clear: String?, val sealed: String?,
    val owner: String, val size: Long, val plainHash: String?, val block: Long,
    val tuning: String = "",
)

enum class Access { SAMPLE, OPEN, LOCKED, UNKNOWN }

/** The player's account. Signing asks the player each time. */
interface Account {
    val address: String?
    fun sign(typedData: String): String
}

/** Gets the key of sealed content from the unlock service; see docs/4-DESIGN.md, section 7. */
fun interface KeyUnwrapper {
    fun key(item: Owned, account: Account): ByteArray
    fun cachedKey(item: Owned, wallet: String): ByteArray? = null
}

/** Reads the index of what has been published. It allows few calls, so everything is read once a refresh. */
class Index(private val net: Net, private val url: String = "https://rpc.rabdi.db-chain.testnet.arkiv.network", private val apiKey: String = "", private val now: () -> Long = System::currentTimeMillis, private val saved: Saved = Saved.None) {
    private var restUntil = 0L

    fun read(): List<Owned> {
        val out = LinkedHashMap<String, Owned>()
        val pages = ArrayList<ByteArray>()
        for (page in 0 until PAGES) {
            if (now() < restUntil) throw FormatException("The library has been asked too often. Try again in a minute.")
            val r = net.send(url, ask(page * SIZE).toByteArray(), mapOf("Content-Type" to "application/json") + if (apiKey.isEmpty()) emptyMap() else mapOf("X-API-KEY" to apiKey))
            val answer = if (r.status in 200..299) Json.parse(r.body).obj() else emptyMap()
            val error = answer["error"].obj()["message"].text()
            if (r.status == 429 || Regex("\\b429\\b").containsMatchIn(error) || "ANON_COST_LIMITED" in error) { restUntil = now() + REST_MS; throw FormatException("The library has been asked too often. Try again in a minute.") }
            if (r.status !in 200..299 || error.isNotEmpty() || answer["result"] == null) throw FormatException("The library could not be read just now (${if (error.isEmpty()) r.status else error}).")
            val rows = answer["result"].obj()["data"].objects()
            for (row in rows) read(row)?.let { out.putIfAbsent(it.id, it) }
            pages += r.body
            if (rows.size < SIZE) break
        }
        saved.write(SAVED, pack(pages))
        return out.values.sortedByDescending { it.block }
    }

    /** What the last complete reading found, for when the network is not there. */
    fun kept(): List<Owned> {
        val out = LinkedHashMap<String, Owned>()
        for (page in unpack(saved.read(SAVED))) {
            val rows = try { Json.parse(page).obj()["result"].obj()["data"].objects() } catch (e: FormatException) { continue }
            for (row in rows) read(row)?.let { out.putIfAbsent(it.id, it) }
        }
        return out.values.sortedByDescending { it.block }
    }

    internal fun ask(offset: Int) = """{"jsonrpc":"2.0","id":1,"method":"arkiv_query","params":["grp = str('haven.guitar.full')",{"select":{"key":true,"owner":true,"creator":true,"createdAt":true,"updatedAt":false,"expiresAt":true,"creationFlags":false,"attributeSchema":false,"attributes":true},"limit":"0x${SIZE.toString(16)}"${if (offset > 0) ""","offset":"0x${offset.toString(16)}"""" else ""}}]}"""

    companion object {
        private const val SIZE = 100
        private const val SAVED = "index"
        private const val PAGES = 20
        private const val REST_MS = 60_000L

        private fun whole(v: Any?): BigInteger? = when (v) {
            is Number -> if (v.toDouble() >= 0 && v.toDouble() < 9e15) BigInteger.valueOf(v.toLong()) else null
            is String -> v.trim().let { s -> if (s.startsWith("0x")) s.drop(2).toBigIntegerOrNull(16) else s.toBigIntegerOrNull() }?.takeIf { it.signum() >= 0 }
            else -> null
        }

        /** One row, or null when it is not for this game or cannot be read. One bad row must not spoil the rest. */
        internal fun read(row: Map<String, Any?>): Owned? = try { parse(row) } catch (e: FormatException) { null }

        private fun parse(row: Map<String, Any?>): Owned? {
            val says = HashMap<String, Any?>()
            for (a in row["attributes"].objects()) says[a["name"].text()] = a["value"]
            val payload = unhex(says["payload"].text())?.let { Json.parse(it).obj() } ?: return null
            val mark = payload["x"].obj()["fingersonfire"].obj()
            val guitar = payload["x"].obj()["guitar"].obj()
            val name = payload["name"].text().ifEmpty { says["name"].text() }.removeSuffix(".enc")
            val ending = name.substringAfterLast('.', "").lowercase()
            val song = if (mark.isEmpty()) ending == "feedpak" || ending == "sloppak" else mark["kind"].text() == "song"
            val item = if (mark.isEmpty()) ending == "glb" || ending == "gltf" else mark["kind"].text() == "item"
            if (!song && !item || mark.isNotEmpty() && mark["version"].int(1) != 1) return null
            val gateJson = payload["gate"].let { if (it is String) it else null } ?: payload["gate"]?.let { null }
            val g = gateJson?.let { Json.parse(it.toByteArray()).obj() } ?: payload["gate"].obj()
            val nested = g["gate"].obj().ifEmpty { g }
            val chain = Chain.of(nested["chain"].text().ifEmpty { says["gate_chain"].text() })
            val token = nested["tokenAddress"].text().ifEmpty { says["gate_token"].text() }
            val amount = whole(nested["threshold"] ?: says["gate_threshold"])
            val gated = g.isNotEmpty() || says["gate_token"] != null || says["gate_chain"] != null
            // A gate that cannot be read is still a gate. Better to leave the thing out than to show it as free.
            val gate = if (!gated) null else if (chain != null && amount != null && Regex("0x[0-9a-fA-F]{40}").matches(token)) Gate(chain, token.lowercase(), amount) else return null
            val clear = payload["fcid"].text().ifEmpty { null }
            val sealed = payload["piece"].text().ifEmpty { null }
            if (clear == null && sealed == null) return null
            return Owned(
                id = row["key"].text().ifEmpty { return null }, song = song, slot = Slot.entries.firstOrNull { it.name.equals(mark["slot"].text(), true) }.takeIf { item },
                title = listOf(mark["name"].text(), guitar["title"].text(), says["title"].text(), payload["title"].text(), name.substringBeforeLast('.')).firstOrNull { it.isNotBlank() }?.take(200) ?: "Untitled",
                by = if (song) guitar["artist"].text().ifBlank { mark["author"].text() }.take(100)
                    else mark["author"].text().ifEmpty { row["owner"].text() }.take(100),
                sample = (mark["sample"].flag() || says["sample"].flag()) && clear != null,
                tuning = listOf(guitar, mark, payload, says).firstNotNullOfOrNull { fields ->
                    fields["tuning"].text().trim().takeIf { it.isNotEmpty() }?.take(100)
                }.orEmpty(),
                gate = gate, gateText = gateJson, clear = clear, sealed = sealed, owner = row["owner"].text().lowercase(), size = payload["size"].num().toLong(),
                plainHash = if (song) null else payload["pt_hash"].text().removePrefix("sha256:").lowercase().ifEmpty { null },
                block = whole(row["createdAt"])?.toLong() ?: 0,
            )
        }
    }
}

/** What was opened, ready in memory. What is in use is kept; of the rest, the longest unused goes first. */
class Vault(private val most: Long = 512L shl 20) {
    private val held = LinkedHashMap<String, ByteArray>(16, 0.75f, true)
    private val inUse = HashSet<String>()
    var bytes = 0L
        private set

    @Synchronized fun get(id: String): ByteArray? = held[id]
    @Synchronized fun use(ids: Set<String>) { inUse.clear(); inUse += ids; trim() }
    @Synchronized fun put(id: String, b: ByteArray) { held.put(id, b)?.let { bytes -= it.size }; bytes += b.size; trim(id) }
    @Synchronized fun clear() { held.values.forEach { it.fill(0) }; held.clear(); inUse.clear(); bytes = 0 }
    private fun trim(new: String? = null) {
        val i = held.entries.iterator()
        while (bytes > most && i.hasNext()) { val e = i.next(); if (e.key !in inUse && e.key != new) { bytes -= e.value.size; i.remove() } }
    }
}

/** Everything the account may use. All calls that reach the network belong on a worker thread. */
class Library(private val net: Net, private val index: Index, private val account: Account, private val unwrapper: KeyUnwrapper?, private val pieces: Pieces, private val saved: Saved = Saved.None, private val vault: Vault = Vault(), private val unlocked: UnlockedStore? = null) {
    class Entry(val item: Owned, val access: Access)

    @Volatile var entries: List<Entry> = emptyList()
        private set
    @Volatile private var seenBy: String? = null
    private val locks = Array(16) { Any() }
    private fun lock(cid: String) = locks[cid.hashCode() and 15]

    fun refresh() {
        val who = account.address
        if (who != seenBy) { vault.clear(); entries = emptyList(); seenBy = who }
        var failed: Exception? = null
        // Without a connection, what was read last time is shown, and the failure is still reported.
        val all = try { index.read() } catch (e: IOException) { failed = e; index.kept() } catch (e: FormatException) { failed = e; index.kept() }
        if (failed != null && all.isEmpty()) throw failed
        val holds = if (who == null) emptyMap() else remembered(who, holds(all.mapNotNull { it.gate }.toSet(), who))
        // The account may have changed while the network was slow: then this answer is another's.
        if (account.address != who) return
        entries = all.map { Entry(it, access(it, who, holds)) }
        failed?.let { throw it }
    }

    /** Forgets everything of the last account at once. */
    fun leave() {
        val wallet = seenBy ?: account.address
        entries = emptyList()
        seenBy = null
        vault.clear()
        saved.write(HOLDS, null)
        if (wallet != null) unlocked?.clear(wallet)
    }

    /** A chain's answer replaces what was known. Where no answer came, the last one stands. */
    private fun remembered(who: String, fresh: Map<Gate, Boolean>): Map<Gate, Boolean> {
        val all = LinkedHashMap<String, Boolean>()
        for (line in saved.read(HOLDS)?.let { String(it) }.orEmpty().lines()) if (' ' in line) all[line.substringBeforeLast(' ')] = line.substringAfterLast(' ') == "yes"
        for ((gate, yes) in fresh) all["$who $gate"] = yes
        if (fresh.isNotEmpty()) saved.write(HOLDS, all.entries.joinToString("\n") { "${it.key} ${if (it.value) "yes" else "no"}" }.toByteArray())
        return all.entries.filter { it.key.startsWith("$who ") }.mapNotNull { (k, v) -> gate(k.substringAfter(' '))?.let { it to v } }.toMap()
    }

    private fun gate(s: String): Gate? {
        val p = s.split(':')
        return if (p.size == 3) Chain.of(p[0])?.let { c -> p[2].toBigIntegerOrNull()?.let { Gate(c, p[1], it) } } else null
    }

    private fun access(o: Owned, who: String?, holds: Map<Gate, Boolean>): Access = when {
        o.sample -> Access.SAMPLE
        o.gate == null -> Access.OPEN
        who == null -> Access.LOCKED
        else -> when (holds[o.gate]) { true -> Access.OPEN; false -> Access.LOCKED; null -> Access.UNKNOWN }
    }

    /** Asks each chain for balances. A gate whose answer does not come is left out: unknown is not "no". */
    private fun holds(gates: Set<Gate>, who: String): Map<Gate, Boolean> {
        if (!Regex("0x[0-9a-fA-F]{40}").matches(who)) return emptyMap()
        val out = HashMap<Gate, Boolean>()
        for ((chain, some) in gates.groupBy { it.chain }) {
            val tokens = some.map { it.token }.distinct()
            val ask = tokens.withIndex().joinToString(",", "[", "]") { (k, t) -> """{"jsonrpc":"2.0","id":$k,"method":"eth_call","params":[{"to":"$t","data":"0x70a08231${who.drop(2).lowercase().padStart(64, '0')}"},"latest"]}""" }
            val r = try { net.send(chain.rpc, ask.toByteArray(), mapOf("Content-Type" to "application/json")) } catch (e: java.io.IOException) { continue }
            if (r.status !in 200..299) continue
            val answers = try { Json.parse(r.body) } catch (e: FormatException) { continue }
            for (a in if (answers is List<*>) answers.objects() else listOf(answers.obj())) {
                val token = tokens.getOrNull(a["id"].int(-1)) ?: continue
                val held = a["result"].text().takeIf { it.length in 3..66 && it.startsWith("0x") }?.drop(2)?.toBigIntegerOrNull(16) ?: continue
                for (g in some) if (g.token == token) out[g] = held >= g.amount
            }
        }
        return out
    }

    private fun allowed(o: Owned): String? {
        val who = account.address
        if (who != seenBy) throw FormatException("The account changed. Refresh the library.")
        val entry = entries.firstOrNull { it.item === o } ?: throw FormatException("This is no longer in your library.")
        when (entry.access) {
            Access.LOCKED -> throw FormatException(if (account.address == null) "Connect your account to open this." else "Your account does not hold what this needs.")
            Access.UNKNOWN -> throw FormatException("It could not be checked whether you own this. Try again in a moment.")
            else -> {}
        }
        return who
    }

    private fun current(o: Owned, who: String?) =
        account.address == who && seenBy == who && entries.any { it.item === o }

    private fun Owned.piece() = sealed?.takeUnless { sample && clear != null }
    private fun Owned.raw() = clear!!.removePrefix("ipfs://").let { Regex("/ipfs/([^/?#]+)").find(it)?.groupValues?.get(1) ?: it }

    fun open(o: Owned): ByteArray = load(o, { file -> file.readBytes().also { Feedpak.open(it) } }, {}) { bytes, _ -> bytes }

    /** On a disk hit, keep the package file-backed instead of copying all audio into the vault. */
    fun feedpak(o: Owned, origin: (String) -> Unit): Feedpak =
        load(o, { file -> Feedpak.open(file) }, origin) { bytes, parsed -> parsed ?: Feedpak.open(bytes) }

    /** Access is checked before every hit, including a file opened under an older Arkiv record. */
    private fun <T : Any> load(o: Owned, disk: (File) -> T, origin: (String) -> Unit, read: (ByteArray, Feedpak?) -> T): T {
        val who = allowed(o)
        val most = (if (o.song) MOST_SONG else MOST_ITEM)
        if (o.size > most) throw FormatException("This is too large to open safely.")
        val cid = o.piece()
        val key = if (o.song) "song:${cid ?: o.raw()}" else "gear:${o.id}"
        return synchronized(lock(cid ?: key)) {
            if (!current(o, who)) throw FormatException("The account changed while this was being opened.")
            vault.get(key)?.let { origin("memory"); return@synchronized read(it, null) }
            var parsed: Feedpak? = null
            val b = when {
                cid == null -> { origin("clear"); fetchClear(o, most) }
                o.song && who != null && unlocked != null -> {
                    val local = unlocked.find(who, cid)?.let { file ->
                        try { disk(file) }
                        catch (_: IOException) { null }
                        catch (_: FormatException) { null }
                    }
                    if (local != null) {
                        origin("local")
                        if (pieces.resident(cid)) pieces.drop(cid)
                        if (!current(o, who)) throw FormatException("The account changed while this was being opened.")
                        return@synchronized local
                    }
                    origin("unlock")
                    unseal(o, most).also {
                        parsed = Feedpak.open(it)
                        persist(o, who, cid, it)
                    }
                }
                else -> { origin("unlock"); unseal(o, most) }
            }
            if (!o.song && o.plainHash != null && sha256(b).hex() != o.plainHash) throw FormatException("This is not the file its record describes, so it was not opened.")
            if (!current(o, who)) throw FormatException("The account changed while this was being opened.")
            vault.put(key, b)
            read(b, parsed)
        }
    }

    private fun persist(o: Owned, who: String, cid: String, b: ByteArray): File? {
        val file = unlocked?.write(who, cid, b) { current(o, who) } ?: return null
        pieces.drop(cid)
        return file
    }

    /** Inspect downloaded arrangements only. Filtering cannot prompt, fetch or unlock songs. */
    fun localSong(o: Owned): Feedpak? {
        if (!o.song) return null
        val who = allowed(o)
        val cid = o.piece()
        val file = if (cid != null) unlocked?.find(who ?: return null, cid) else {
            val raw = o.raw()
            if (!raw.startsWith("bafkrei") || Car.name(raw) == null || !pieces.resident(raw)) return null
            pieces.localClear(raw)
        }
        return file?.let { Feedpak.open(it) }?.takeIf { current(o, who) }
    }

    /** Only local data, never interactive unlocking. Migrate older cached songs on first display. */
    fun cover(o: Owned): ByteArray? {
        if (!o.song) return null
        val who = allowed(o)
        val cid = o.piece()
        val file = if (cid == null) {
            val raw = o.raw()
            if (!raw.startsWith("bafkrei") || Car.name(raw) == null) return null
            pieces.localClear(raw)
        } else {
            if (who == null || unlocked == null || !Regex("[a-z0-9]{1,200}").matches(cid)) return null
            synchronized(lock(cid)) {
                unlocked.find(who, cid) ?: run {
                    if (!current(o, who) || !pieces.resident(cid)) return null
                    val key = unwrapper?.cachedKey(o, who) ?: return null
                    val bytes = try { unseal(o, MOST_SONG, key) } finally { key.fill(0) }
                    Feedpak.open(bytes)
                    persist(o, who, cid, bytes)
                }
            }
        } ?: return null
        val art = Feedpak.cover(file)
        return art?.takeIf { current(o, who) }
    }

    private fun unseal(o: Owned, most: Int, cached: ByteArray? = null): ByteArray {
        val how = unwrapper ?: throw FormatException("This is sealed, and this version cannot open sealed files.")
        if (!Regex("[a-z0-9]+").matches(o.sealed!!)) throw FormatException("Its record is damaged.")
        val test = o.gate?.chain?.name?.endsWith("SEPOLIA") == true
        val stored = pieces.piece(o.sealed, test, most + (most shr 4)) ?: throw FormatException("It could not be fetched just now.")
        val inside = Car.open(stored) ?: stored
        // A record's `sha256_ct` is not checked here: despite the name it hashes the text of the file's root address, for
        // looking records up, not any bytes. The sealed file authenticates itself as it opens.
        val key = cached ?: how.key(o, account)
        return try { Envelope.open(inside, key) } finally { key.fill(0) }
    }

    /** Clear content is one block, proved by its own address, so nobody on the way can change a byte. */
    private fun fetchClear(o: Owned, most: Int): ByteArray {
        val cid = o.raw()
        val name = Car.name(cid) ?: throw FormatException("Its address is not one this version knows.")
        // Only the address of the bytes themselves. The address of a tree of blocks would fetch its top block alone.
        if (!cid.startsWith("bafkrei")) throw FormatException("It is published in a way this version cannot read.")
        val b = pieces.clear(cid, most) ?: throw FormatException("It could not be fetched just now.")
        if (b.size > most) throw FormatException("This is too large to open safely.")
        if (sha256(b).hex() != name) { pieces.drop(cid); throw FormatException("This is not the file its address names, so it was not opened.") }
        return b
    }

    companion object {
        private const val HOLDS = "holds"
        const val MOST_SONG = 256 shl 20
        const val MOST_ITEM = 64 shl 20
    }
}
