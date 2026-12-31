package fingersonfire.own

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.math.BigInteger
import java.security.SecureRandom
import fingersonfire.chart.FormatException
import fingersonfire.chart.Json
import fingersonfire.chart.int
import fingersonfire.chart.obj
import fingersonfire.chart.text

/**
 * The part of unlocking that needs pairings on a curve: the library `haven_vetkeys`, the same one the Haven app
 * uses. [there] is false when a build was made without it.
 */
interface Vetkeys {
    val there: Boolean
    /** A public key of 48 bytes and its secret of 32, for one request. */
    fun pair(): Pair<ByteArray, ByteArray>
    fun unwrap(encrypted: ByteArray, secret: ByteArray, verification: ByteArray, identity: ByteArray, sealedKey: ByteArray): ByteArray
}

/**
 * Asks the unlock service, a program on the Internet Computer, for the key of something sealed. The service
 * checks a signature by the account and its balance, and answers with a key only this request can open.
 *
 * Records of the third and fourth kind are sealed for a gate and a month rather than one by one: then one
 * signature opens them all. What the service answered is kept, locked, until the account is disconnected, so that
 * what was opened once opens again without a connection or a signature.
 */
class Unlocker(
    private val net: Net,
    private val keys: Vetkeys,
    private val canister: String,
    private val host: String = "https://ic0.app",
    private val now: () -> Long = System::currentTimeMillis,
    private val rest: (Long) -> Unit = Thread::sleep,
    /** Must keep what it is given unreadable to others. */
    private val saved: Saved = Saved.None,
) : KeyUnwrapper {
    private class Opened(val encrypted: ByteArray, val secret: ByteArray, val verification: ByteArray)

    /** What the record says, as far as it is needed. Texts are kept as written: they are part of the key's name. */
    internal class Record(val kind: Int, val chain: Chain, val token: String, val threshold: BigInteger, val cid: String, val epoch: BigInteger, val target: BigInteger?, val oracle: String, val sealedKey: String) {
        // A gate that asks for nothing has one key for all time.
        val month: BigInteger = if (threshold.signum() == 0) BigInteger.ZERO else epoch
        val name = when (kind) { 1 -> "accessol:${chain.wire}:$token:$threshold:$cid"; 3 -> "accessol_v3:${chain.wire}:$token:$threshold:$month"; else -> "accessol_v4:${chain.wire}:$token:$threshold:$month:$target" }
        val identity: ByteArray = sha256(name.toByteArray())
    }

    private val open = HashMap<String, Opened>()

    /** Forgets every key, when the account changes. */
    @Synchronized fun forget() { open.values.forEach { it.secret.fill(0) }; open.clear(); saved.write(SAVED, null) }

    private fun kept(): LinkedHashMap<String, Opened> = LinkedHashMap<String, Opened>().also { m ->
        for (four in unpack(saved.read(SAVED)).chunked(4)) if (four.size == 4) m[String(four[0])] = Opened(four[1], four[2], four[3])
    }

    private fun keep(place: String, o: Opened?) {
        val all = kept()
        if (o == null) all.remove(place) else all[place] = o
        saved.write(SAVED, pack(all.entries.flatMap { listOf(it.key.toByteArray(), it.value.encrypted, it.value.secret, it.value.verification) }))
    }

    private fun unwrap(o: Opened, r: Record): ByteArray {
        val key = try { keys.unwrap(o.encrypted, o.secret.copyOf(), o.verification, r.identity, r.sealedKey.toByteArray()) } catch (e: IllegalStateException) { throw FormatException("The seal could not be opened.") }
        if (key.size != 32) throw FormatException("The seal could not be opened.")
        return key
    }

    /** Background artwork must never request a signature or contact the unlock service. */
    @Synchronized override fun cachedKey(item: Owned, wallet: String): ByteArray? {
        if (!keys.there) return null
        val r = record(item.gateText)
        val place = "$wallet ${r.name}"
        val savedKey = open[place] ?: kept()[place] ?: return null
        return unwrap(savedKey, r)
    }

    @Synchronized override fun key(item: Owned, account: Account): ByteArray {
        val r = record(item.gateText)
        if (!keys.there) throw FormatException("This is sealed, and this build was made without the library that opens seals. See docs/6-BUILDING.md.")
        if (canister.isEmpty()) throw FormatException("This is sealed, and this build does not know the unlock service.")
        val who = account.address ?: throw FormatException("Connect your account to open this.")
        val place = "$who ${r.name}"
        (open[place] ?: kept()[place])?.let { o ->
            try { return unwrap(o, r).also { open[place] = o } } catch (e: FormatException) { open.remove(place); keep(place, null) }
        }
        val o = ask(r, who, account)
        val key = unwrap(o, r)
        // Kept only once it has opened something.
        open[place] = o
        keep(place, o)
        return key
    }

    private fun ask(r: Record, who: String, account: Account): Opened {
        if (r.target != null) reached(r)?.let { throw FormatException(it) }
        val (public, secret) = keys.pair()
        val nonce = BigInteger(1, ByteArray(32).also { SecureRandom().nextBytes(it); it[31] = (it[31].toInt() or 1).toByte() })
        val signed = account.sign(typed(r, who, public, nonce))
        val signature = unhex(signed.removePrefix("0x"))?.takeIf { it.size == 65 } ?: throw FormatException("The wallet's signature could not be read.")
        val fields = linkedMapOf<String, Any>("chain" to Candid.Choice(r.chain.wire), "tokenAddress" to r.token, "threshold" to r.threshold, "evmAddress" to who, "transportPublicKey" to public, "nonce" to nonce, "signature" to signature, "eip712ChainId" to BigInteger.valueOf(r.chain.id), "eip712VerifyingContract" to NOBODY)
        if (r.kind == 1) fields["cid"] = r.cid else fields["epoch"] = r.epoch
        if (r.target != null) { fields["marketCapTarget"] = r.target; fields["oracleAddress"] = r.oracle }
        val answer = Candid.read(call(if (r.kind == 1) "requestDecryptionKey" else "requestDecryptionKeyV${r.kind}", Candid.write(listOf(fields)))).firstOrNull() as? Candid.Chosen ?: throw odd("it is not a yes or a no")
        if (answer.tag != Candid.tag("ok")) throw FormatException(why(answer.value))
        val got = answer.value as? Map<*, *> ?: throw odd("a yes with nothing in it")
        return Opened(got[Candid.tag("encrypted_key")] as? ByteArray ?: throw odd("no key in it"), secret, got[Candid.tag("verification_key")] as? ByteArray ?: throw odd("no checking key in it"))
    }

    /** For something that opens once a token's market has grown: asked first, so that nobody signs in vain. */
    private fun reached(r: Record): String? {
        val a = try { Candid.read(call("getMarketCap", Candid.write(listOf(Candid.Choice(r.chain.wire), r.token, r.oracle)))).firstOrNull() as? Candid.Chosen } catch (e: FormatException) { return null } ?: return null
        val cap = a.value as? BigInteger ?: return null
        return if (a.tag == Candid.tag("ok") && cap < r.target!!) "This opens when its token's market reaches ${r.target}. It is at $cap now." else null
    }

    private fun why(e: Any?): String {
        val c = e as? Candid.Chosen ?: return "The unlock service refused."
        val says = (c.value as? String).orEmpty().take(120)
        fun number(k: String) = ((c.value as? Map<*, *>)?.get(Candid.tag(k)) ?: "?").toString()
        return when (c.tag) {
            Candid.tag("InsufficientBalance") -> "Your account holds ${number("actual")} of the ${number("required")} this needs."
            Candid.tag("InvalidSignature") -> "The signature was not accepted. Try once more."
            Candid.tag("NonceAlreadyUsed") -> "That request had been sent before. Try once more."
            Candid.tag("EvmRpcError") -> "Your balance could not be checked just now. Try again in a moment."
            Candid.tag("VetKDError") -> "The unlock service had a fault. Try again in a moment."
            Candid.tag("MarketCapNotReached") -> "This opens when its token's market reaches ${number("required")}. It is at ${number("actual")} now."
            Candid.tag("InvalidEpoch") -> "This opens later. If it should be open, check this device's clock."
            Candid.tag("InvalidThreshold"), Candid.tag("InvalidAddress"), Candid.tag("InvalidOracle") -> "Its record is damaged${if (says.isEmpty()) "" else " ($says)"}."
            else -> "The unlock service refused."
        }
    }

    // ---- calling a program on the Internet Computer
    internal fun call(method: String, arg: ByteArray): ByteArray {
        val to = principal(canister)
        val until = (now() + 300_000) * 1_000_000
        val content = linkedMapOf<String, Any>("request_type" to "call", "canister_id" to to, "method_name" to method, "arg" to arg, "sender" to byteArrayOf(4), "ingress_expiry" to until)
        val id = requestId(content)
        var status = status(send("api/v3/canister/$canister/call", content), id)
        var wait = 1000L
        val end = now() + 150_000
        while (status == null) {
            if (now() > end) throw FormatException("The unlock service took too long. Try again.")
            rest(wait)
            wait = minOf(wait * 3 / 2, 5000)
            status = status(send("api/v2/canister/$canister/read_state", linkedMapOf("request_type" to "read_state", "paths" to listOf(listOf("request_status".toByteArray(), id)), "sender" to byteArrayOf(4), "ingress_expiry" to (now() + 240_000) * 1_000_000)), id)
        }
        return status
    }

    private fun send(path: String, content: Map<String, Any>): Map<*, *> {
        val r = try { net.send("$host/$path", byteArrayOf(0xD9.toByte(), 0xD9.toByte(), 0xF7.toByte()) + cbor(mapOf("content" to content)), mapOf("Content-Type" to "application/cbor"), 1 shl 20) } catch (e: IOException) { throw FormatException("The unlock service could not be reached.") }
        if (r.status == 202 && r.body.isEmpty()) return emptyMap<Any, Any>()
        if (r.status !in 200..299) throw FormatException("The unlock service could not be reached (${r.status}).")
        val got = "${path.substringAfterLast('/')}: HTTP ${r.status}, ${r.body.size} bytes"
        return bare(try { Cbor(r.body).read() } catch (e: FormatException) { throw odd(got) }) as? Map<*, *> ?: throw odd(got)
    }

    /** The reply inside a certificate, or null while there is none yet. */
    private fun status(answer: Map<*, *>, id: ByteArray): ByteArray? {
        if (answer["status"] == "non_replicated_rejection") throw FormatException("The unlock service refused the request (${answer["reject_message"].toString().take(120)}).")
        val sealed = answer["certificate"] as? ByteArray ?: return null
        // A certificate's tree has two steps for each fork, and many forks.
        val tree = (bare(Cbor(sealed, deep = 200).read()) as? Map<*, *>)?.get("tree") ?: throw odd("a certificate with no tree")
        fun at(leaf: String) = find(tree, listOf("request_status".toByteArray(), id, leaf.toByteArray()))
        return when (at("status")?.let { String(it) }) {
            "replied" -> at("reply") ?: throw odd("answered, but the answer is missing")
            "rejected" -> throw FormatException("The unlock service refused the request (${at("reject_message")?.let { String(it) }?.take(120) ?: "no reason given"}).")
            "done" -> throw FormatException("The unlock service's answer came too late. Try again.")
            else -> null
        }
    }

    private fun odd(what: String) = FormatException("The unlock service's answer could not be read ($what).")

    internal companion object {
        private const val SAVED = "keys"
        private const val NOBODY = "0x0000000000000000000000000000000000000000"

        fun record(gate: String?): Record {
            val broken = FormatException("Its record is damaged, so it cannot be unlocked.")
            val g = Json.parse((gate ?: throw broken).toByteArray()).obj()
            fun whole(k: String): BigInteger? = g[k].let { v -> if (v is Number) v.toDouble().takeIf { it >= 0 && it < 9e15 && it == Math.floor(it) }?.let { BigInteger.valueOf(it.toLong()) } else v.text().trim().takeIf { Regex("0|[1-9][0-9]{0,77}").matches(it) }?.toBigInteger() }
            val kind = g["version"].int()
            val chain = Chain.of(g["chain"].text())
            val token = g["tokenAddress"].text()
            val key = g["encryptedAesKey"].text()
            if (chain == null || token.isEmpty() || key.isEmpty()) throw broken
            if (kind !in listOf(1, 3, 4)) throw FormatException("This is sealed in a way this version does not know (kind $kind).")
            val threshold = whole("threshold") ?: if (kind == 1) BigInteger.ONE else throw broken
            val cid = g["cid"].text()
            val epoch = whole("epoch")
            val target = if (kind == 4) whole("marketCapTarget") ?: throw broken else null
            if (kind == 1 && cid.isEmpty() || kind != 1 && epoch == null || kind == 4 && g["oracleAddress"].text().isEmpty()) throw broken
            return Record(kind, chain, token, if (kind == 1) threshold.max(BigInteger.ONE) else threshold, cid, epoch ?: BigInteger.ZERO, target, g["oracleAddress"].text(), key)
        }

        /** What the player signs: it names the account, this one request, and what for. */
        fun typed(r: Record, who: String, public: ByteArray, nonce: BigInteger): String {
            val name = if (r.kind == 1) "GateRequest" else "GateRequestV${r.kind}"
            val fields = arrayListOf(Triple("evmAddress", "address", who), Triple("transportPublicKey", "bytes", "0x" + public.hex()))
            if (r.kind != 1) fields += Triple("epoch", "uint256", r.epoch.toString())
            if (r.target != null) fields += Triple("marketCapTarget", "uint256", r.target.toString())
            fields += Triple("nonce", "uint256", nonce.toString())
            fun types(l: List<Pair<String, String>>) = l.joinToString(",", "[", "]") { (n, t) -> """{"name":"$n","type":"$t"}""" }
            return """{"types":{"EIP712Domain":${types(listOf("name" to "string", "chainId" to "uint256", "verifyingContract" to "address"))},"$name":${types(fields.map { it.first to it.second })}},"primaryType":"$name","domain":{"name":"HavenAOL","chainId":${r.chain.id},"verifyingContract":"$NOBODY"},"message":{${fields.joinToString(",") { (n, _, v) -> "\"$n\":\"$v\"" }}}}"""
        }

        private fun bare(v: Any?): Any? = if (v is Cbor.Tagged) bare(v.value) else v

        /** The leaf at a path of a certificate's tree. */
        private fun find(tree: Any?, path: List<ByteArray>, depth: Int = 0): ByteArray? {
            val t = tree as? List<*> ?: return null
            if (depth > 200) return null
            return when ((t.getOrNull(0) as? Number)?.toInt()) {
                1 -> find(t.getOrNull(1), path, depth + 1) ?: find(t.getOrNull(2), path, depth + 1)
                2 -> if (path.isNotEmpty() && (t.getOrNull(1) as? ByteArray)?.contentEquals(path[0]) == true) find(t.getOrNull(2), path.drop(1), depth + 1) else null
                3 -> if (path.isEmpty()) t.getOrNull(1) as? ByteArray else null
                else -> null
            }
        }

        private fun cbor(v: Any): ByteArray = when (v) {
            is String -> v.toByteArray().let { Cbor.head(3, it.size.toLong()) + it }
            is ByteArray -> Cbor.head(2, v.size.toLong()) + v
            is Long -> Cbor.head(0, v)
            is List<*> -> v.fold(Cbor.head(4, v.size.toLong())) { a, x -> a + cbor(x!!) }
            is Map<*, *> -> v.entries.fold(Cbor.head(5, v.size.toLong())) { a, (k, x) -> a + cbor(k!!) + cbor(x!!) }
            else -> throw IllegalArgumentException()
        }

        /** A request's name: a hash that does not depend on the order in which it was written down. */
        fun requestId(m: Map<String, Any>): ByteArray {
            fun hash(v: Any): ByteArray = when (v) { is String -> sha256(v.toByteArray()); is ByteArray -> sha256(v); is Long -> sha256(leb(BigInteger.valueOf(v))); is List<*> -> sha256(v.fold(ByteArray(0)) { a, x -> a + hash(x!!) }); else -> throw IllegalArgumentException() }
            return sha256(m.map { (k, v) -> sha256(k.toByteArray()) + hash(v) }.sortedWith { a, b -> for (i in a.indices) { val d = (a[i].toInt() and 255) - (b[i].toInt() and 255); if (d != 0) return@sortedWith d }; 0 }.fold(ByteArray(0)) { a, b -> a + b })
        }

        fun leb(v: BigInteger): ByteArray { val o = ByteArrayOutputStream(); var x = v; do { val b = x.toInt() and 127; x = x.shiftRight(7); o.write(if (x.signum() == 0) b else b or 128) } while (x.signum() != 0); return o.toByteArray() }

        /** A program's address from its text, whose first bytes guard against misspelling. */
        fun principal(s: String): ByteArray {
            var v = 0; var n = 0
            val o = ByteArrayOutputStream()
            for (c in s.replace("-", "").lowercase()) { val k = "abcdefghijklmnopqrstuvwxyz234567".indexOf(c); if (k < 0) throw FormatException("The unlock service's address is wrong."); v = v shl 5 or k; n += 5; if (n >= 8) { n -= 8; o.write(v shr n); v = v and ((1 shl n) - 1) } }
            val b = o.toByteArray()
            val sum = java.util.zip.CRC32().also { if (b.size > 4) it.update(b, 4, b.size - 4) }.value
            if (b.size !in 5..33 || BigInteger(1, b.copyOf(4)).toLong() != sum) throw FormatException("The unlock service's address is wrong.")
            return b.copyOfRange(4, b.size)
        }
    }
}

/** Candid, the way programs on the Internet Computer write values: as much of it as the unlock service uses. */
internal object Candid {
    /** One of several named things, with nothing attached. */
    class Choice(val name: String)
    /** The same as read back: names are lost and only their numbers remain; see [tag]. */
    class Chosen(val tag: Long, val value: Any?)

    fun tag(name: String): Long = name.toByteArray().fold(0L) { h, b -> (h * 223 + (b.toInt() and 255)) and 0xffffffffL }

    private const val NULL = 0x7f; private const val NAT = 0x7d; private const val NAT8 = 0x7b; private const val TEXT = 0x71
    private const val OPT = 0x6e; private const val VEC = 0x6d; private const val RECORD = 0x6c; private const val VARIANT = 0x6b

    /** Texts, whole numbers, bytes, choices, and maps of those. */
    fun write(args: List<Any>): ByteArray {
        val types = ArrayList<ByteArray>()
        fun leb(n: Long) = Unlocker.leb(BigInteger.valueOf(n))
        fun type(v: Any): ByteArray = when (v) {
            is String -> byteArrayOf(TEXT.toByte())
            is BigInteger -> byteArrayOf(NAT.toByte())
            else -> {
                val t = when (v) {
                    is ByteArray -> byteArrayOf(VEC.toByte(), NAT8.toByte())
                    is Choice -> byteArrayOf(VARIANT.toByte(), 1) + leb(tag(v.name)) + byteArrayOf(NULL.toByte())
                    is Map<*, *> -> sorted(v).let { f -> val inner = f.map { (k, x) -> leb(k) + type(x) }; inner.fold(byteArrayOf(RECORD.toByte()) + leb(f.size.toLong())) { a, b -> a + b } }
                    else -> throw IllegalArgumentException()
                }
                val at = types.indexOfFirst { it.contentEquals(t) }.let { if (it >= 0) it else types.size.also { types += t } }
                leb(at.toLong())
            }
        }
        fun value(v: Any): ByteArray = when (v) {
            is String -> v.toByteArray().let { leb(it.size.toLong()) + it }
            is BigInteger -> Unlocker.leb(v)
            is ByteArray -> leb(v.size.toLong()) + v
            is Choice -> byteArrayOf(0)
            is Map<*, *> -> sorted(v).fold(ByteArray(0)) { a, (_, x) -> a + value(x) }
            else -> throw IllegalArgumentException()
        }
        val heads = args.map(::type)
        return "DIDL".toByteArray() + types.fold(leb(types.size.toLong())) { a, b -> a + b } + heads.fold(leb(args.size.toLong())) { a, b -> a + b } + args.fold(ByteArray(0)) { a, v -> a + value(v) }
    }

    private fun sorted(m: Map<*, *>): List<Pair<Long, Any>> = m.map { (k, v) -> tag(k as String) to v!! }.sortedBy { it.first }

    /** Records come back as maps from number to value. */
    fun read(b: ByteArray): List<Any?> = Reader(b).all()

    private class Reader(private val b: ByteArray) {
        private var at = 0
        private class Type(val kind: Int, val inner: Int = 0, val fields: List<Pair<Long, Int>> = emptyList())
        private val types = ArrayList<Type>()
        private fun bad(): Nothing = throw FormatException("The unlock service's answer could not be read (reply of ${b.size} bytes, at byte $at).")
        private fun byte(): Int { if (at >= b.size) bad(); return b[at++].toInt() and 255 }
        private fun big(): BigInteger { var v = BigInteger.ZERO; var s = 0; while (true) { val x = byte(); v = v or BigInteger.valueOf((x and 127).toLong()).shiftLeft(s); s += 7; if (x and 128 == 0) return v; if (s > 700) bad() } }
        private fun count(most: Int = 1 shl 20): Int { val v = big(); if (v.bitLength() > 31 || v.toInt() > most) bad(); return v.toInt() }
        private fun number() = big().let { if (it.bitLength() > 32) bad() else it.toLong() }
        /** A type: a place in the table, or below nought one of the plain ones. */
        private fun ref(): Int { var v = 0L; var s = 0; while (true) { val x = byte(); v = v or ((x and 127).toLong() shl s); s += 7; if (x and 128 == 0) { if (x and 64 != 0 && s < 64) v = v or (-1L shl s); break }; if (s > 35) bad() }; return v.toInt() }

        fun all(): List<Any?> {
            if (b.size < 6 || String(b, 0, 4) != "DIDL") bad()
            at = 4
            repeat(count(200)) {
                when (val k = ref()) {
                    -18, -19 -> types += Type(k, ref())
                    -20, -21 -> types += Type(k, fields = List(count(200)) { number() to ref() })
                    else -> bad()
                }
            }
            return List(count(20)) { ref() }.map { value(it, 0) }
        }

        private fun value(t: Int, depth: Int): Any? {
            if (depth > 30) bad()
            if (t >= 0) {
                val y = types.getOrNull(t) ?: bad()
                return when (y.kind) {
                    -18 -> if (byte() == 0) null else value(y.inner, depth + 1)
                    -19 -> { val n = count(); if (y.inner == -5) { if (n > b.size - at) bad(); b.copyOfRange(at, at + n).also { at += n } } else List(n.also { if (it > b.size - at) bad() }) { value(y.inner, depth + 1) } }
                    -20 -> y.fields.associate { (k, x) -> k to value(x, depth + 1) }
                    else -> y.fields.getOrNull(count(200))?.let { (k, x) -> Chosen(k, value(x, depth + 1)) } ?: bad()
                }
            }
            return when (t) {
                -1, -16 -> null
                -2 -> byte() != 0
                -3 -> big()
                -5 -> byte().toLong()
                -8 -> { var v = 0L; for (k in 0..7) v = v or (byte().toLong() shl (8 * k)); v }
                -15 -> { val n = count(); if (n > b.size - at) bad(); String(b, at, n).also { at += n } }
                else -> bad()
            }
        }
    }
}
