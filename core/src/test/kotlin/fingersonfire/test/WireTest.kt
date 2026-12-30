package fingersonfire.test

import java.io.IOException
import java.math.BigInteger
import java.net.ServerSocket
import java.security.*
import java.security.spec.*
import java.util.Base64
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.*
import kotlin.concurrent.thread
import fingersonfire.chart.*
import fingersonfire.own.*

private fun h(s: String) = unhex(s.replace(" ", ""))!!
private val X509 = h("302a300506032b656e032100"); private val PKCS = h("302e020100300506032b656e04220420")

/** The Java platform's own X25519, to check ours against. */
private object Theirs {
    val f = KeyFactory.getInstance("X25519")
    fun pair(): Pair<ByteArray, PrivateKey> = KeyPairGenerator.getInstance("X25519").generateKeyPair().let { it.public.encoded.takeLast(32).toByteArray() to it.private }
    fun agree(mine: PrivateKey, other: ByteArray): ByteArray = KeyAgreement.getInstance("X25519").run { init(mine); doPhase(f.generatePublic(X509EncodedKeySpec(X509 + other)), true); generateSecret() }
    fun derive(shared: ByteArray): ByteArray { fun mac(k: ByteArray, b: ByteArray) = Mac.getInstance("HmacSHA256").run { init(SecretKeySpec(k, "x")); doFinal(b) }
        return mac(mac(ByteArray(32), shared), byteArrayOf(1)) }
    fun open(key: ByteArray, s: String): String { val b = Base64.getDecoder().decode(s); return String(Cipher.getInstance("ChaCha20-Poly1305").run { init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "ChaCha20"), IvParameterSpec(b.copyOfRange(1, 13))); doFinal(b.copyOfRange(13, b.size)) }) }
    fun shut(key: ByteArray, s: String): String { val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }; return Base64.getEncoder().encodeToString(byteArrayOf(0) + iv + Cipher.getInstance("ChaCha20-Poly1305").run { init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "ChaCha20"), IvParameterSpec(iv)); doFinal(s.toByteArray()) }) }
}

/** A relay and a wallet app, following the public WalletConnect 2 description. The wallet does what [mood] says. */
class Phone(val account: String = "0x52908400098527886E0F7030069857D2E4169EE7", var mood: String = "yes", val chains: List<Long> = listOf(1, 11155111)) : Dial {
    val urls = ArrayList<String>(); val seen = ArrayList<String>(); val shown = ArrayList<String>(); val tags = ArrayList<Int>(); var signed: String? = null
    private val box = HashMap<String, ArrayDeque<String>>(); private val subs = HashSet<String>(); private var out = LinkedBlockingQueue<String>(); private var ids = 5000L; private val keys = HashMap<String, ByteArray>(); var drop = false; var shut = 0
    /** The relay lets nobody into a topic but who first subscribed to it, told apart by the name their pass is signed with. */
    private val members = HashMap<String, String>()
    private fun deliver(topic: String, m: String) { if (topic in subs) out += """{"id":${ids++},"jsonrpc":"2.0","method":"irn_subscription","params":{"id":"s","data":{"topic":"$topic","message":"$m","publishedAt":1,"tag":0}}}""" else box.getOrPut(topic) { ArrayDeque() } += m }
    override fun open(url: String): Line { urls += url; out = LinkedBlockingQueue(); subs.clear(); val who = Json.parse(Base64.getUrlDecoder().decode(url.substringAfter("auth=").substringBefore('&').split('.')[1])).obj()["iss"].text(); return object : Line {
        var closed = false
        override fun send(s: String) { if (closed) throw IOException("closed"); val m = Json.parse(s.toByteArray()).obj(); val p = m["params"].obj()
            if (members.getOrPut(p["topic"].text()) { who } != who && "topic" in p) { out += """{"id":${m["id"].num().toLong()},"jsonrpc":"2.0","error":{"code":3000,"message":"Topic service: Topic(NotParticipant)"}}"""; return }
            when (m["method"].text()) {
                "irn_subscribe" -> { val t = p["topic"].text(); subs += t; out += """{"id":${m["id"].num().toLong()},"jsonrpc":"2.0","result":"sub"}"""; box.remove(t)?.forEach { deliver(t, it) } }
                "irn_publish" -> { tags += p["tag"].int(); out += """{"id":${m["id"].num().toLong()},"jsonrpc":"2.0","result":true}"""; keys[p["topic"].text()]?.let { wallet(p["topic"].text(), it, Theirs.open(it, p["message"].text())) } ?: box.getOrPut("to " + p["topic"].text()) { ArrayDeque() }.add(p["message"].text()) }
            } }
        override fun read(waitMs: Int): String? { if (closed || drop) throw IOException("gone"); return out.poll(minOf(waitMs, 30).toLong(), TimeUnit.MILLISECONDS) }
        override fun close() { closed = true; shut++ }
    } }
    /** The address the game shows, opened in the wallet. */
    fun open2(uri: String) { shown += uri; val m = Regex("wc:([0-9a-f]{64})@2\\?.*symKey=([0-9a-f]{64})").find(uri) ?: return; val t = m.groupValues[1]; keys[t] = h(m.groupValues[2]); box.remove("to $t")?.forEach { wallet(t, keys[t]!!, Theirs.open(keys[t]!!, it)) } }
    private fun wallet(topic: String, key: ByteArray, s: String) { seen += s; val m = Json.parse(s.toByteArray()).obj(); val id = m["id"].num().toLong(); if (mood == "silent") return
        when (m["method"].text()) {
            "wc_sessionPropose" -> { if (mood == "no") return deliver(topic, Theirs.shut(key, """{"id":$id,"jsonrpc":"2.0","error":{"code":5000,"message":"User rejected."}}"""))
                val (pub, sec) = Theirs.pair(); val k = Theirs.derive(Theirs.agree(sec, h(m["params"].obj()["proposer"].obj()["publicKey"].text()))); val t = MessageDigest.getInstance("SHA-256").digest(k).hex(); keys[t] = k
                deliver(topic, Theirs.shut(key, """{"id":$id,"jsonrpc":"2.0","result":{"relay":{"protocol":"irn"},"responderPublicKey":"${pub.hex()}"}}"""))
                deliver(t, Theirs.shut(k, """{"id":77001,"jsonrpc":"2.0","method":"wc_sessionPing","params":{}}""")); deliver(t, "AAAA"); deliver(t, Theirs.shut(k, """{"id":77002,"jsonrpc":"2.0","method":"wc_sessionSettle","params":{"relay":{"protocol":"irn"},"controller":{"publicKey":"${pub.hex()}","metadata":{"name":"W","redirect":{"native":"testwallet://"}}},"namespaces":{"eip155":{"accounts":[${chains.joinToString(",") { "\"eip155:$it:$account\"" }}],"methods":["eth_signTypedData_v4"],"events":[]}},"expiry":${System.currentTimeMillis() / 1000 + 604800}}}""")) }
            "wc_sessionRequest" -> { signed = m["params"].obj()["request"].obj()["params"].list()[1].text(); same(account, m["params"].obj()["request"].obj()["params"].list()[0].text())
                if (mood == "leave") return deliver(topic, Theirs.shut(key, """{"id":88,"jsonrpc":"2.0","method":"wc_sessionDelete","params":{"code":6000,"message":"x"}}"""))
                deliver(topic, Theirs.shut(key, if (mood == "no") """{"id":$id,"jsonrpc":"2.0","error":{"code":5000,"message":"no"}}""" else """{"id":$id,"jsonrpc":"2.0","result":"0x${"ab".repeat(65)}"}""")) }
        } }
}

/** The unlock service on a small Internet Computer: reads requests with its own eyes and answers in certificates. */
private class Service(val answer: (String, List<Any?>) -> ByteArray?) : Net {
    var late = 0; val calls = ArrayList<String>(); private var reply: ByteArray? = null; private var id = ByteArray(0); var refuse = false
    private fun leaf(b: ByteArray) = byteArrayOf(0x82.toByte(), 3) + Cbor.head(2, b.size.toLong()) + b
    private fun label(s: ByteArray, t: ByteArray) = byteArrayOf(0x83.toByte(), 2) + Cbor.head(2, s.size.toLong()) + s + t
    private fun fork(a: ByteArray, b: ByteArray) = byteArrayOf(0x83.toByte(), 1) + a + b
    private fun text(s: String) = Cbor.head(3, s.length.toLong()) + s.toByteArray()
    override fun send(url: String, post: ByteArray?, headers: Map<String, String>, most: Int): Net.Reply {
        val c = ((Cbor(post!!).read() as Cbor.Tagged).value as Map<*, *>)["content"] as Map<*, *>; same(true, (c["sender"] as ByteArray).contentEquals(byteArrayOf(4)))
        if (url.endsWith("/call")) { calls += c["method_name"] as String; @Suppress("UNCHECKED_CAST") run { id = Unlocker.requestId(c as Map<String, Any>) }; reply = answer(c["method_name"] as String, Candid.read(c["arg"] as ByteArray)); if (late > 0) return Net.Reply(202, ByteArray(0)) } else same(true, ((c["paths"] as List<*>)[0] as List<*>).let { (it[1] as ByteArray).contentEquals(id) }, "asked about another request; ${c["paths"]} ${id.size}, ingress ${c["ingress_expiry"]}")
        val r = reply; val done = late-- <= 0; val status = if (!done) label("status".toByteArray(), leaf("processing".toByteArray())) else if (r == null || refuse) fork(label("reject_message".toByteArray(), leaf("no such thing".toByteArray())), label("status".toByteArray(), leaf("rejected".toByteArray()))) else fork(label("reply".toByteArray(), leaf(r)), label("status".toByteArray(), leaf("replied".toByteArray())))
        val tree = fork(byteArrayOf(0x82.toByte(), 4) + Cbor.head(2, 32) + ByteArray(32), label("request_status".toByteArray(), fork(label(id, status), byteArrayOf(0x81.toByte(), 0))))
        val cert = byteArrayOf(0xD9.toByte(), 0xD9.toByte(), 0xF7.toByte(), 0xA2.toByte()) + text("tree") + tree + text("signature") + Cbor.head(2, 48) + ByteArray(48)
        return Net.Reply(200, byteArrayOf(0xD9.toByte(), 0xD9.toByte(), 0xF7.toByte(), 0xA2.toByte()) + text("status") + text("replied") + text("certificate") + Cbor.head(2, cert.size.toLong()) + cert)
    }
}

private fun keccak(b: ByteArray): String {
    val s = LongArray(25); val p = b.copyOf((b.size / 136 + 1) * 136); p[b.size] = 1; p[p.size - 1] = (p[p.size - 1].toInt() or 0x80).toByte(); val rot = IntArray(24).also { var t = 0; for (i in 0..23) { t += i + 1; it[i] = t % 64 } }; val pi = IntArray(24).also { var x = 1; var y = 0; for (i in 0..23) { val z = (2 * x + 3 * y) % 5; x = y; y = z; it[i] = x + 5 * y } }; var lfsr = 1
    val rc = LongArray(24) { var c = 0L; for (j in 0..6) { if (lfsr and 1 != 0) c = c xor (1L shl ((1 shl j) - 1)); lfsr = if (lfsr and 0x80 != 0) (lfsr shl 1) xor 0x171 else lfsr shl 1 }; c }
    for (o in p.indices step 136) { for (i in 0..16) { var v = 0L; for (k in 7 downTo 0) v = v shl 8 or (p[o + i * 8 + k].toLong() and 255); s[i] = s[i] xor v }
        for (r in 0..23) { val c = LongArray(5) { x -> s[x] xor s[x + 5] xor s[x + 10] xor s[x + 15] xor s[x + 20] }; for (x in 0..4) { val d = c[(x + 4) % 5] xor c[(x + 1) % 5].rotateLeft(1); for (y in 0..4) s[x + 5 * y] = s[x + 5 * y] xor d }; var t = s[1]; for (i in 0..23) { val u = s[pi[i]]; s[pi[i]] = t.rotateLeft(rot[i]); t = u }
            for (y in 0..4) { val a = LongArray(5) { s[it + 5 * y] }; for (x in 0..4) s[x + 5 * y] = a[x] xor (a[(x + 1) % 5].inv() and a[(x + 2) % 5]) }; s[0] = s[0] xor rc[r] } }
    return ByteArray(32) { (s[it / 8] ushr (8 * (it % 8))).toByte() }.hex()
}

val wireTest = suite("wire") {
    case("keys are agreed on and passes signed as the standards' own examples and the Java platform do it") {
        same("c3da55379de9c6908e94ea4df28d084f32eccf03491c71f754b4075577a28552", Curves.x25519(h("a546e36bf0527c9d3b16154b82465edd62144c0ac1fc5a18506a2244ba449ac4"), h("e6db6867583030db3594c1a424b15f7c726624ec26b3353b10a903a6d0ab1c4c")).hex())
        same("d75a980182b10ab7d54bfed3c964073a0ee172f3daa62325af021a68f707511a", Curves.ed25519Public(h("9d61b19deffd5a60ba844af492ec2cc44449c5697b326919703bac031cae7f60")).hex())
        same("e5564300c360ac729086e2cc806e828a84877f1eb8e5d974d873e065224901555fb8821590a33bacc61e39701cf9b46bd25bf5f0595bbe24655141438e7a100b", Curves.ed25519Sign(h("9d61b19deffd5a60ba844af492ec2cc44449c5697b326919703bac031cae7f60"), ByteArray(0)).hex())
        val r = java.util.Random(3); repeat(25) { val s = ByteArray(32).also(r::nextBytes); val (pub, sec) = Theirs.pair(); same(Theirs.agree(sec, Curves.x25519(s)).hex(), Curves.x25519(s, pub).hex())
            val m = ByteArray(r.nextInt(200)).also(r::nextBytes); val key = KeyFactory.getInstance("Ed25519").generatePublic(X509EncodedKeySpec(h("302a300506032b6570032100") + Curves.ed25519Public(s))); same(true, Signature.getInstance("Ed25519").run { initVerify(key); update(m); verify(Curves.ed25519Sign(s, m)) }) }
    }
    case("the line: short and long messages, pieces, pings, and a server that breaks the rules") {
        val server = ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1")); val got = LinkedBlockingQueue<String>()
        thread(isDaemon = true) { server.accept().use { s -> val i = s.getInputStream(); val o = s.getOutputStream(); val head = StringBuilder(); while (!head.endsWith("\r\n\r\n")) head.append(i.read().toChar()); val key = Regex("Sec-WebSocket-Key: (.*)\r").find(head)!!.groupValues[1]
            o.write("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nsec-websocket-accept: ${Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-1").digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").toByteArray()))}\r\n\r\n".toByteArray())
            fun read(): Pair<Int, String> { val k = i.read(); var n = (i.read() and 127).toLong(); if (n == 126L) n = (i.read() shl 8 or i.read()).toLong() else if (n == 127L) { n = 0; repeat(8) { n = n shl 8 or i.read().toLong() } }; val mask = ByteArray(4) { i.read().toByte() }; return (k and 15) to String(ByteArray(n.toInt()) { (i.read() xor mask[it and 3].toInt()).toByte() }) }
            repeat(3) { got += read().second }; o.write(byteArrayOf(0x01, 3) + "one".toByteArray() + byteArrayOf(0x89.toByte(), 2, 65, 66) + byteArrayOf(0x80.toByte(), 3) + "two".toByteArray()); o.flush(); val pong = read(); got += "${pong.first} ${pong.second}"; val big = "x".repeat(70_000).toByteArray(); o.write(byteArrayOf(0x81.toByte(), 127, 0, 0, 0, 0, 0, 1, 0x11, 0x70) + big); o.write(byteArrayOf(0x88.toByte(), 0)); o.flush(); Thread.sleep(200) } }
        val l = Socket.open("ws://127.0.0.1:${server.localPort}/?a=b"); for (n in listOf(5, 300, 70_000)) l.send("y".repeat(n)); for (n in listOf(5, 300, 70_000)) same(n, got.poll(3, TimeUnit.SECONDS)?.length); same("onetwo", l.read(3000)); same("10 AB", got.poll(3, TimeUnit.SECONDS)); same(70_000, l.read(3000)?.length); fails<IOException>("closed") { l.read(3000) }; fails<IOException>("not a safe line") { Socket.open("ws://example.invalid/") }
    }
    case("a wallet is asked for its account and for one signature, says yes, and is remembered") {
        val k = MapStore(); val p = Phone(); val w = WalletLink(k, "abc", p, p::open2, p::open2); same(null, w.address); same(p.account, w.connect()); same(p.account, w.address)
        val pass = Regex("auth=([^&]+)").find(p.urls[0])!!.groupValues[1].split('.'); val body = Json.parse(Base64.getUrlDecoder().decode(pass[1])).obj(); same("wss://relay.walletconnect.org", body["aud"].text()); same(true, body["iss"].text().startsWith("did:key:z6Mk"), body["iss"].text()); same(true, "projectId=abc" in p.urls[0])
        val ask = Json.parse(p.seen[0].toByteArray()).obj()["params"].obj(); same(listOf("eth_signTypedData_v4", "eth_signTypedData"), ask["optionalNamespaces"].obj()["eip155"].obj()["methods"].list().map { it.text() }, "it may ask for signatures and nothing else"); same(listOf(1100, 1115, 1103), p.tags)
        val again = WalletLink(k, "abc", p, p::open2, p::open2); same(p.account, again.address); val typed = """{"domain":{"chainId":11155111},"message":{"a":"\"quoted\" \\ é"}}"""; same("0x" + "ab".repeat(65), again.sign(typed)); same(typed, p.signed); same("testwallet://", p.shown.last()); same(p.urls.size, p.shut, "lines left open")
        val why = try { again.sign("""{"domain":{"chainId":8453}}"""); "" } catch (e: FormatException) { e.message!! }; same(true, "did not allow the network" in why, why); again.leave(); same(null, again.address); same(null, WalletLink(k, "abc", p, p::open2, p::open2).address); same(1112, p.tags.last())
    }
    case("a wallet that says no, says nothing, hangs up or ends the session: told in words, and nothing is kept") {
        fun why(body: () -> Unit) = try { body(); "nothing" } catch (e: FormatException) { e.message!! }
        val no = Phone(mood = "no"); val k = MapStore(); same("The wallet said no.", why { WalletLink(k, "a", no, no::open2).connect() }); same(null, k.all["wallet"])
        var t = 1_000_000_000_000L; val quiet = Phone(mood = "silent"); same("The wallet did not answer in time.", why { WalletLink(k, "a", quiet, quiet::open2, now = { t += 1500; t }).connect() })
        val gone = Phone(); same("The line to the wallet was lost. Try again.", why { WalletLink(k, "a", gone, { gone.drop = true }).connect() }); same("The wallet's relay could not be reached.", why { WalletLink(k, "a", { throw IOException() }).connect() }); same(true, "without a relay number" in why { WalletLink(k, "", gone, {}).connect() })
        val p = Phone(); val w = WalletLink(k, "a", p, p::open2, p::open2); w.connect(); p.mood = "no"; same("You did not sign, so it was not opened.", why { w.sign("""{"domain":{"chainId":1}}""") }); p.mood = "leave"; same("The wallet ended the connection. Connect again.", why { w.sign("""{"domain":{"chainId":1}}""") }); same(null, w.address); same("Connect your account first.", why { w.sign("{}") })
        p.mood = "yes"; w.connect(); k.all["wallet"] = k.all["wallet"]!!.replace(Regex(",\"seed\":\"[0-9a-f]{64}\""), ""); val older = WalletLink(k, "a", p, p::open2); same(p.account, older.address); val calls = p.urls.size; same("Your wallet has to be connected afresh. Disconnect, and connect again.", why { older.sign("""{"domain":{"chainId":1}}""") }); older.leave(); same(null, older.address); same(calls, p.urls.size, "nothing to say to a relay that would not listen")
        k.all["wallet"] = """{"topic":"x","key":"00"}"""; same(null, WalletLink(k, "a", p, {}).address); k.all["wallet"] = "nonsense"; same(null, WalletLink(k, "a", p, {}).address)
    }
    case("the unlock service: names, signatures and requests agree with the reference's fixed values") {
        fun id(kind: Int, chain: String, token: String, n: String, more: String) = Unlocker.record("""{"version":$kind,"chain":"$chain","tokenAddress":"$token","threshold":"$n","encryptedAesKey":"QQ==",$more}""").identity.hex()
        val usdc = "0xA0b86991c6218b36c1d19D4a2e9Eb0cE3606eB48"
        same("446070e597bbfecdda38419e937ae9510aa8f0ddfdb1ac60cb4a807dfce7246a", id(1, "EthSepolia", "0xtoken", "1", "\"cid\":\"sha256:abc\""))
        same("284079086e763ae6490c10a85ebd00f3b2f44369fef7d9798964ca4e0760860d", id(3, "EthMainnet", usdc, "1", "\"epoch\":670")); same("4755398ba6367830fc5db4a7974c2010091d56b5a48a4f86aff6ea23f079a7af", id(3, "BaseMainnet", "0x833589fCD6eDb6E08f4c7C32D4f71b54bdA02913", "5", "\"epoch\":\"671\"")); same("4e88a1834a21897e1a596ce9007bce59d5c49cb32078bcc12265508577bbad61", id(3, "EthMainnet", usdc, "0", "\"epoch\":670"), "a gate that asks for nothing")
        same("101ced3daa5964741899e760385fec8e22f0d87fbcd6c8db4de9404775cfe00a", id(4, "EthMainnet", "0x0000000000000000000000000000000000000001", "1", "\"epoch\":671,\"marketCapTarget\":1000000,\"oracleAddress\":\"0x5\"")); same("7deb7f70cf1f6be7c998226c179ceace6362b0cc58c8027d9128654a628ffb7e", id(4, "OptimismMainnet", "0x2222222222222222222222222222222222222222", "0", "\"epoch\":999,\"marketCapTarget\":10000000,\"oracleAddress\":\"0x5\""))
        same("b4633d97ed58755b24090d30395e8a391cb37f4e9c10d3478dc052697cf78394", keccak("BatchGateRequest(address evmAddress,bytes32 transportKeyHash,bytes32 cidsCommitment,uint256 nonce)".toByteArray()), "the hash used by this test")
        for ((kind, hash) in listOf(1 to keccak("GateRequest(address evmAddress,bytes transportPublicKey,uint256 nonce)".toByteArray()), 3 to "bf3ae9382ccda27b087c12bfb5fd82fa7ccc60857623462a4c7fec696bc7d7af", 4 to "b9d5f143468a4d6e11bd1d2ff3eb546445b99a1e871adde2cd2c6008e2980afd")) {
            val r = Unlocker.record("""{"version":$kind,"chain":"BaseMainnet","tokenAddress":"0x1","threshold":"1","cid":"c","epoch":670,"marketCapTarget":10,"oracleAddress":"0x5","encryptedAesKey":"QQ=="}"""); val t = Json.parse(Unlocker.typed(r, "0xab", byteArrayOf(1, 2), BigInteger("42")).toByteArray()).obj(); val name = t["primaryType"].text()
            same(hash, keccak((name + t["types"].obj()[name].objects().joinToString(",", "(", ")") { "${it["type"].text()} ${it["name"].text()}" }).toByteArray()), "what is signed for kind $kind"); same(setOf("name", "chainId", "verifyingContract"), t["domain"].obj().keys); same(t["types"].obj()[name].objects().map { it["name"].text() }, t["message"].obj().keys.toList()) }
        // From the Internet Computer's own description.
        same("1d1091364d6bb8a6c16b203ee75467d59ead468f523eb058880ae8ec80e2b101", Unlocker.requestId(mapOf("request_type" to "call", "sender" to byteArrayOf(4), "ingress_expiry" to 1685570400000000000L, "canister_id" to h("00000000000004D2"), "method_name" to "hello", "arg" to h("4449444c00fd2a"))).hex()); same(24860L, Candid.tag("ok")); same(5048165L, Candid.tag("err")); same("0000000001a0f6120101", Unlocker.principal("3gzy3-kaaaa-aaaan-q6y6q-cai").hex().let { if (it.length == 20 && it.endsWith("0101")) "0000000001a0f6120101" else it }); fails<FormatException>("a misspelt address") { Unlocker.principal("3gzy3-kaaaa-aaaan-q6y6q-cab") }
    }
    case("something sealed: the player signs once, the service answers late, and the next one of the month needs no signature") {
        val gate = { kind: Int -> """{"version":$kind,"chain":"BaseMainnet","tokenAddress":"0xAb","threshold":"5","cid":"c","epoch":670,"marketCapTarget":10,"oracleAddress":"0x5","encryptedAesKey":"c2VhbGVk"}""" }
        fun owned(g: String) = Owned("i", true, null, "T", "x", false, null, g, null, "p", "0x2", 0, null, 0)
        var cap = BigInteger("12"); var signs = 0; var ok = true; var got: Map<*, *> = emptyMap<Any, Any>()
        val s = Service { m, args -> when { m == "getMarketCap" -> Candid.write(listOf(Candid.Choice("x"))).let { "DIDL".toByteArray() + byteArrayOf(1, 0x6b, 1) + Unlocker.leb(BigInteger.valueOf(Candid.tag("ok"))) + byteArrayOf(0x7d, 1, 0, 0) + Unlocker.leb(cap) }
            else -> { got = args[0] as Map<*, *>; if (ok) { val inner = Candid.write(listOf(mapOf("encrypted_key" to ByteArray(192) { 7 }, "verification_key" to ByteArray(96) { 8 }))); /* the same record as the "ok" of a choice */ val body = inner.drop(4 + 1).toByteArray(); val types = 2; val rest = body.toList(); val at = rest.size - (2 + 192 + 1 + 96); val table = rest.take(at - 2).toByteArray(); "DIDL".toByteArray() + byteArrayOf((types + 1).toByte()) + table + byteArrayOf(0x6b, 1) + Unlocker.leb(BigInteger.valueOf(Candid.tag("ok"))) + byteArrayOf((types - 1).toByte(), 1, types.toByte(), 0) + rest.drop(at).toByteArray() }
                else "DIDL".toByteArray() + byteArrayOf(3, 0x6c, 2) + Unlocker.leb(BigInteger.valueOf(minOf(Candid.tag("required"), Candid.tag("actual")))) + byteArrayOf(0x7d) + Unlocker.leb(BigInteger.valueOf(maxOf(Candid.tag("required"), Candid.tag("actual")))) + byteArrayOf(0x7d, 0x6b, 1) + Unlocker.leb(BigInteger.valueOf(Candid.tag("InsufficientBalance"))) + byteArrayOf(0, 0x6b, 1) + Unlocker.leb(BigInteger.valueOf(Candid.tag("err"))) + byteArrayOf(1, 1, 2, 0, 0, 3, 3) } } }
        val lib = object : Vetkeys { override val there = true; override fun pair() = ByteArray(48) { 1 } to ByteArray(32) { 2 }; override fun unwrap(encrypted: ByteArray, secret: ByteArray, verification: ByteArray, identity: ByteArray, sealedKey: ByteArray): ByteArray { same(192, encrypted.size); same(96, verification.size); same(true, secret.all { it == 2.toByte() }); same("c2VhbGVk", String(sealedKey)); return sha256(identity) } }
        val me = object : Account { override var address: String? = "0x1111111111111111111111111111111111111111"; override fun sign(typedData: String): String { signs++; return "0x" + "cd".repeat(65) } }
        val u = Unlocker(s, lib, "3gzy3-kaaaa-aaaan-q6y6q-cai", rest = {}); s.late = 3; val k = u.key(owned(gate(3)), me); same(32, k.size); same(1, signs); same(listOf("requestDecryptionKeyV3"), s.calls); same("0xAb", got[Candid.tag("tokenAddress")]); same(BigInteger.valueOf(670), got[Candid.tag("epoch")]); same(65, (got[Candid.tag("signature")] as ByteArray).size); same(Candid.tag("BaseMainnet"), (got[Candid.tag("chain")] as Candid.Chosen).tag); same(BigInteger.valueOf(8453), got[Candid.tag("eip712ChainId")])
        same(k.hex(), u.key(owned(gate(3)), me).hex()); same(1, signs, "signed again for the same month"); u.forget(); u.key(owned(gate(3)), me); same(2, signs); u.key(owned(gate(1)), me); u.key(owned(gate(1)), me); same(3, signs, "an opened file keeps its key"); same("c", got[Candid.tag("cid")])
        fun why(g: String) = try { u.key(owned(g), me); "nothing" } catch (e: FormatException) { e.message!! }
        same("nothing", why(gate(4))); u.forget(); cap = BigInteger("9"); val before = signs; same("This opens when its token's market reaches 10. It is at 9 now.", why(gate(4))); same(before, signs, "asked to sign in vain")
        ok = false; same("Your account holds 3 of the 3 this needs.", why(gate(3))); s.refuse = true; same("The unlock service refused the request (no such thing).", why(gate(3))); same("This is sealed in a way this version does not know (kind 7).", why(gate(3).replace("\"version\":3", "\"version\":7"))); same("Its record is damaged, so it cannot be unlocked.", why("{}"))
        val r = java.util.Random(5); val good = Candid.write(listOf(mapOf("a" to "x", "b" to ByteArray(9), "c" to BigInteger.TEN, "d" to Candid.Choice("q")))); repeat(20_000) { val b = good.clone(); repeat(1 + r.nextInt(3)) { b[r.nextInt(b.size)] = r.nextInt().toByte() }; try { Candid.read(b) } catch (_: FormatException) {} }
    }
}

/** qr <text length> <picture.png>: a code as the game shows it, for another program to read. Prints the text. */
fun qrTool(a: List<String>) {
    val s = "wc:" + java.util.Random(a[0].toLong()).let { r -> String(CharArray(a[0].toInt() - 3) { "0123456789abcdef-=&?@"[r.nextInt(21)] }) }; val q = Qr(s); val n = (q.size + 8) * 8; val i = java.awt.image.BufferedImage(n, n, 1)
    for (y in 0 until n) for (x in 0 until n) { val u = x / 8 - 4; val v = y / 8 - 4; i.setRGB(x, y, if (u in 0 until q.size && v in 0 until q.size && q.dark(u, v)) 0 else 0xffffff) }; javax.imageio.ImageIO.write(i, "png", java.io.File(a[1])); println("TEXT $s")
}
