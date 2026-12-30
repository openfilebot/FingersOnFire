package fingersonfire.own

import java.io.IOException
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import fingersonfire.chart.FormatException
import fingersonfire.chart.Json
import fingersonfire.chart.fill
import fingersonfire.chart.list
import fingersonfire.chart.num
import fingersonfire.chart.obj
import fingersonfire.chart.text

/** Small texts kept on the device by name. */
interface Keep { fun read(name: String): String?; fun write(name: String, text: String?) }

/**
 * The player's wallet, reached over WalletConnect 2: a relay passes messages it cannot read between the game and
 * the wallet app. The game asks for two things only: which account it is, and a signature when something sealed
 * is opened. It can never ask for a payment, because the session names only the signing of typed data.
 *
 * A line is open only while an answer is awaited. All calls block, so they belong on a worker thread.
 */
class WalletLink(
    private val keep: Keep,
    private val projectId: String,
    private val dial: Dial = Socket,
    /** Told of the address a wallet has to read, once there is one. */
    private val show: (String) -> Unit = {},
    /** Brings a wallet on this device to the front, if there is one, with an address it understands. */
    private val wake: (String) -> Unit = {},
    private val relay: String = "wss://relay.walletconnect.org",
    private val now: () -> Long = System::currentTimeMillis,
) : Account {
    /** [seed] is who the game was to the relay when it joined: the relay takes messages from nobody else. */
    private class Session(val topic: String, val key: ByteArray, val address: String, val chains: List<Long>, val back: String, val until: Long, val seed: ByteArray?)

    private val random = SecureRandom()
    @Volatile private var session: Session? = load()
    @Volatile private var line: Line? = null
    @Volatile private var stopped = false

    /** What the phone has to read while an account is being asked for, else null. */
    @Volatile var link: String? = null
        private set

    /** The player is wanted in the wallet, for a signature. */
    @Volatile var asking = false
        private set

    /** Stays known after the session has run out: what is already on the device opens without the wallet. */
    override val address: String? get() = session?.address

    private fun load(): Session? = try {
        keep.read(NAME)?.let { Json.parse(it.toByteArray()).obj() }?.let { o ->
            val key = unhex(o["key"].text()) ?: return@let null
            Session(o["topic"].text(), key, o["address"].text(), o["chains"].list().map { it.num().toLong() }, o["back"].text(), o["until"].num().toLong(), unhex(o["seed"].text())?.takeIf { it.size == 32 }).takeIf { key.size == 32 && ADDRESS.matches(it.address) }
        }
    } catch (e: FormatException) { null }

    private fun store(s: Session?) {
        session = s
        keep.write(NAME, s?.let { """{"topic":"${it.topic}","key":"${it.key.hex()}","address":"${it.address}","chains":${it.chains},"back":${quote(it.back)},"until":${it.until}${it.seed?.let { seed -> ",\"seed\":\"${seed.hex()}\"" }.orEmpty()}}""" })
    }

    /** Stops waiting, from another thread. */
    fun stop() { stopped = true; line?.close() }

    /** Asks for an account. Returns once the player has said yes in the wallet; says why if that does not happen. */
    fun connect(): String {
        if (projectId.isEmpty()) throw FormatException("This build cannot reach wallets: it was made without a relay number. See docs/6-BUILDING.md.")
        val shared = ByteArray(32).also(random::nextBytes)
        val pairing = ByteArray(32).also(random::nextBytes).hex()
        val secret = ByteArray(32).also(random::nextBytes)
        val until = now() / 1000 + WAIT_S
        val seed = ByteArray(32).also(random::nextBytes)
        return talk(seed) { l ->
            l.subscribe(pairing, shared)
            val chains = Chain.entries.joinToString(",") { "\"eip155:${it.id}\"" }
            val ask = l.send(pairing, shared, "wc_sessionPropose", """{"requiredNamespaces":{},"optionalNamespaces":{"eip155":{"chains":[$chains],"methods":["eth_signTypedData_v4","eth_signTypedData"],"events":["accountsChanged","chainChanged"]}},"relays":[{"protocol":"irn"}],"proposer":{"publicKey":"${Curves.x25519(secret).hex()}","metadata":$ABOUT},"expiryTimestamp":$until}""", 1100, true)
            link = "wc:$pairing@2?expiryTimestamp=$until&relay-protocol=irn&symKey=${shared.hex()}".also(show)
            val yes = l.answer(ask, pairing, until, "The wallet said no.").obj()
            val peer = unhex(yes["responderPublicKey"].text())?.takeIf { it.size == 32 } ?: throw FormatException("The wallet's answer could not be read.")
            val key = derive(Curves.x25519(secret, peer))
            val topic = sha256(key).hex()
            l.subscribe(topic, key)
            val settled = l.until(until) { t, m -> if (t == topic && m["method"].text() == "wc_sessionSettle") m else null } ?: throw FormatException("The wallet did not finish. Try again.")
            val p = settled["params"].obj()
            val accounts = p["namespaces"].obj()["eip155"].obj()["accounts"].list().map { it.text().split(':') }.filter { it.size == 3 && it[0] == "eip155" && ADDRESS.matches(it[2]) }
            val mine = accounts.firstOrNull()?.get(2) ?: throw FormatException("The wallet shared no account.")
            l.reply(topic, key, settled, 1103)
            val s = Session(topic, key, mine, accounts.filter { it[2].equals(mine, true) }.mapNotNull { it[1].toLongOrNull() }.distinct(), p["controller"].obj()["metadata"].obj()["redirect"].obj()["native"].text().take(200), p["expiry"].num().toLong(), seed)
            store(s)
            mine
        }
    }

    /** A signature over [typedData], given by the player in the wallet. */
    override fun sign(typedData: String): String {
        val s = session ?: throw FormatException("Connect your account first.")
        if (s.until * 1000 <= now()) throw FormatException("Your wallet's connection has run out. Disconnect, and connect again.")
        val seed = s.seed ?: throw FormatException("Your wallet has to be connected afresh. Disconnect, and connect again.")
        val chain = Json.parse(typedData.toByteArray()).obj()["domain"].obj()["chainId"].num().toLong()
        val on = if (chain in s.chains || s.chains.isEmpty()) chain else throw FormatException("Your wallet did not allow the network this is on. Disconnect, and connect again with that network switched on.")
        val until = now() / 1000 + WAIT_S
        return talk(seed) { l ->
            l.subscribe(s.topic, s.key)
            val ask = l.send(s.topic, s.key, "wc_sessionRequest", """{"request":{"method":"eth_signTypedData_v4","params":["${s.address}",${quote(typedData)}],"expiryTimestamp":$until},"chainId":"eip155:$on"}""", 1108, true)
            asking = true
            if (s.back.isNotEmpty()) wake(s.back)
            l.answer(ask, s.topic, until, "You did not sign, so it was not opened.").text().takeIf { SIGNATURE.matches(it) } ?: throw FormatException("The wallet's signature could not be read.")
        }
    }

    /** Ends the session on both sides, as far as the other can be reached. */
    fun leave() {
        val s = session ?: return
        store(null)
        val seed = s.seed ?: return
        try { talk(seed) { l -> l.send(s.topic, s.key, "wc_sessionDelete", """{"code":6000,"message":"The player disconnected."}""", 1112, false) } } catch (_: FormatException) {}
    }

    private fun <T> talk(seed: ByteArray, body: (Talk) -> T): T {
        stopped = false
        val l = try { dial.open("$relay/?auth=${pass(seed)}&projectId=$projectId") } catch (e: IOException) { throw FormatException("The wallet's relay could not be reached.") }
        line = l
        try { return body(Talk(l)) }
        catch (e: IOException) { throw FormatException(if (stopped) "Stopped." else "The line to the wallet was lost. Try again.") }
        finally { line = null; link = null; asking = false; l.close() }
    }

    /** A pass for the relay, signed with a key made for this one session: it says who is calling, not who the player is. */
    private fun pass(seed: ByteArray): String {
        fun part(s: String) = Base64.getUrlEncoder().withoutPadding().encodeToString(s.toByteArray())
        val t = now() / 1000
        val who = "did:key:z" + base58(byteArrayOf(0xED.toByte(), 1) + Curves.ed25519Public(seed))
        val body = part("""{"alg":"EdDSA","typ":"JWT"}""") + "." + part("""{"iss":"$who","sub":"${ByteArray(32).also(random::nextBytes).hex()}","aud":"$relay","iat":$t,"exp":${t + 86_400}}""")
        return body + "." + Base64.getUrlEncoder().withoutPadding().encodeToString(Curves.ed25519Sign(seed, body.toByteArray()))
    }

    /** One stretch of talking to the relay. */
    private inner class Talk(private val l: Line) {
        private val keys = HashMap<String, ByteArray>()
        private val early = ArrayDeque<Pair<String, Map<String, Any?>>>()
        private var last = 0L

        /** Rises always, also within one millisecond. */
        private fun id(): Long { last = maxOf(last + 1, now() * 1000 + random.nextInt(1000)); return last }

        private fun relay(method: String, params: String): Any? {
            val id = id()
            l.send("""{"id":$id,"jsonrpc":"2.0","method":"$method","params":$params}""")
            val end = now() + 20_000
            while (now() < end) {
                val m = l.read(2000)?.let { Json.parse(it.toByteArray()).obj() } ?: continue
                if ("method" in m) { take(m)?.let(early::addLast); continue }
                if (m["id"].num().toLong() != id) continue
                m["error"]?.let { throw FormatException("The wallet's relay refused: ${it.obj()["message"].text().take(120)}") }
                return m["result"]
            }
            throw FormatException("The wallet's relay did not answer.")
        }

        fun subscribe(topic: String, key: ByteArray) { keys[topic] = key; relay("irn_subscribe", """{"topic":"$topic"}""") }

        fun send(topic: String, key: ByteArray, method: String, params: String, tag: Int, wake: Boolean): Long {
            val id = id()
            publish(topic, key, """{"id":$id,"jsonrpc":"2.0","method":"$method","params":$params}""", tag, wake)
            return id
        }

        fun reply(topic: String, key: ByteArray, to: Map<String, Any?>, tag: Int) = publish(topic, key, """{"id":${to["id"].num().toLong()},"jsonrpc":"2.0","result":true}""", tag, false)

        private fun publish(topic: String, key: ByteArray, s: String, tag: Int, wake: Boolean) { relay("irn_publish", """{"topic":"$topic","message":"${lock(key, s)}","ttl":300,"tag":$tag,"prompt":$wake}""") }

        /** A message from the relay, thanked for and opened. Null when it is not for us or cannot be read. */
        private fun take(m: Map<String, Any?>): Pair<String, Map<String, Any?>>? {
            if (m["method"].text() != "irn_subscription") return null
            l.send("""{"id":${m["id"].num().toLong()},"jsonrpc":"2.0","result":true}""")
            val d = m["params"].obj()["data"].obj()
            val topic = d["topic"].text()
            val key = keys[topic] ?: return null
            return try { topic to Json.parse(unlock(key, d["message"].text()).toByteArray()).obj() } catch (e: FormatException) { null } catch (e: GeneralSecurityException) { null } catch (e: IllegalArgumentException) { null }
        }

        /** Reads until [found] finds what it looks for, answering small talk on the way. */
        fun <T> until(end: Long, found: (String, Map<String, Any?>) -> T?): T? {
            while (now() / 1000 < end) {
                val (topic, m) = early.removeFirstOrNull() ?: l.read(2000)?.let { s -> Json.parse(s.toByteArray()).obj().let { if ("method" in it) take(it) else null } } ?: continue
                found(topic, m)?.let { return it }
                val key = keys[topic] ?: continue
                when (m["method"].text()) {
                    "wc_sessionPing" -> reply(topic, key, m, 1115)
                    "wc_sessionEvent" -> reply(topic, key, m, 1111)
                    "wc_sessionUpdate" -> reply(topic, key, m, 1105)
                    "wc_sessionExtend" -> reply(topic, key, m, 1107)
                    "wc_sessionDelete" -> { reply(topic, key, m, 1113); if (session?.topic == topic) store(null); throw FormatException("The wallet ended the connection. Connect again.") }
                }
            }
            return null
        }

        fun answer(id: Long, topic: String, end: Long, no: String): Any? {
            val m = until(end) { t, m -> if (t == topic && "method" !in m && m["id"].num().toLong() == id) m else null } ?: throw FormatException("The wallet did not answer in time.")
            if (m["error"] != null) throw FormatException(no)
            return m["result"]
        }
    }

    internal companion object {
        private const val NAME = "wallet"
        private const val WAIT_S = 300L
        private val ADDRESS = Regex("0x[0-9a-fA-F]{40}")
        private val SIGNATURE = Regex("0x[0-9a-fA-F]{130}")
        const val BACK = "fingersonfire://wallet"
        private const val ABOUT = """{"name":"FingersOnFire","description":"A guitar game that plays the songs you own.","url":"https://fingersonfire.invalid","icons":[],"redirect":{"native":"$BACK"}}"""

        fun quote(s: String) = buildString { append('"'); for (c in s) when { c == '"' || c == '\\' -> append('\\').append(c); c < ' ' -> append("\\u%04x".fill(c.code)); else -> append(c) }; append('"') }

        /** HKDF with SHA-256, no salt and no label, for 32 bytes. */
        fun derive(shared: ByteArray): ByteArray {
            fun mac(key: ByteArray, b: ByteArray) = Mac.getInstance("HmacSHA256").also { it.init(SecretKeySpec(key, "HmacSHA256")) }.doFinal(b)
            return mac(mac(ByteArray(32), shared), byteArrayOf(1))
        }

        fun lock(key: ByteArray, s: String): String {
            val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
            val c = Cipher.getInstance("ChaCha20-Poly1305").also { it.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "ChaCha20"), IvParameterSpec(iv)) }
            return Base64.getEncoder().encodeToString(byteArrayOf(0) + iv + c.doFinal(s.toByteArray()))
        }

        fun unlock(key: ByteArray, s: String): String {
            val b = Base64.getDecoder().decode(s)
            if (b.size < 29 || b[0] != 0.toByte()) throw FormatException("not a message")
            val c = Cipher.getInstance("ChaCha20-Poly1305").also { it.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "ChaCha20"), IvParameterSpec(b, 1, 12)) }
            return String(c.doFinal(b, 13, b.size - 13))
        }

        fun base58(b: ByteArray): String {
            val letters = "123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz"
            var v = java.math.BigInteger(1, b)
            val out = StringBuilder()
            val n = java.math.BigInteger.valueOf(58)
            while (v.signum() > 0) { val (q, r) = v.divideAndRemainder(n); out.append(letters[r.toInt()]); v = q }
            for (x in b) if (x == 0.toByte()) out.append('1') else break
            return out.reverse().toString()
        }
    }
}
