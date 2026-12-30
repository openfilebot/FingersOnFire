package fingersonfire.own

import java.io.ByteArrayOutputStream
import java.security.GeneralSecurityException
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import fingersonfire.chart.FormatException
import fingersonfire.chart.fill

private fun bad(why: String): Nothing = throw FormatException("This file could not be opened: $why.")

fun sha256(b: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(b)
fun ByteArray.hex() = joinToString("") { "%02x".fill(it) }
fun unhex(s: String): ByteArray? {
    val h = s.removePrefix("0x")
    if (h.length % 2 != 0 || h.any { Character.digit(it, 16) < 0 }) return null
    return ByteArray(h.length / 2) { (Character.digit(h[2 * it], 16) * 16 + Character.digit(h[2 * it + 1], 16)).toByte() }
}

/** The part of CBOR that sealed envelopes use. Lengths must be stated, and nesting is limited. */
internal class Cbor(private val b: ByteArray, var at: Int = 0, private val deep: Int = 12) {
    class Tagged(val tag: Long, val value: Any?)

    fun read(depth: Int = 0): Any? {
        if (depth > deep) bad("its envelope is damaged")
        val head = byte()
        val n = size(head and 31)
        return when (head shr 5) {
            0 -> n
            1 -> -1 - n
            2 -> bytes(n)
            3 -> String(bytes(n), Charsets.UTF_8)
            4 -> List(count(n)) { read(depth + 1) }
            5 -> LinkedHashMap<Any?, Any?>().also { m -> repeat(count(n)) { val k = read(depth + 1); if (m.put(k, read(depth + 1)) != null) bad("its envelope is damaged") } }
            6 -> Tagged(n, read(depth + 1))
            else -> when (n) { 20L -> false; 21L -> true; 22L, 23L -> null; else -> bad("its envelope is damaged") }
        }
    }

    private fun byte(): Int { if (at >= b.size) bad("it is cut short"); return b[at++].toInt() and 255 }
    private fun size(low: Int): Long {
        if (low < 24) return low.toLong()
        val n = when (low) { 24 -> 1; 25 -> 2; 26 -> 4; 27 -> 8; else -> bad("its envelope is damaged") }
        var v = 0L
        repeat(n) { v = v shl 8 or byte().toLong() }
        if (v < 0) bad("its envelope is damaged")
        return v
    }
    private fun count(n: Long): Int { if (n > 4096) bad("its envelope is damaged"); return n.toInt() }
    private fun bytes(n: Long): ByteArray { if (n > b.size - at) bad("it is cut short"); return b.copyOfRange(at, at + n.toInt()).also { at += n.toInt() } }

    companion object {
        fun head(kind: Int, n: Long): ByteArray = when {
            n < 24 -> byteArrayOf((kind shl 5 or n.toInt()).toByte())
            n < 256 -> byteArrayOf((kind shl 5 or 24).toByte(), n.toByte())
            n < 65536 -> byteArrayOf((kind shl 5 or 25).toByte(), (n shr 8).toByte(), n.toByte())
            n < 1L shl 32 -> byteArrayOf((kind shl 5 or 26).toByte(), (n shr 24).toByte(), (n shr 16).toByte(), (n shr 8).toByte(), n.toByte())
            else -> ByteArray(9) { if (it == 0) (kind shl 5 or 27).toByte() else (n shr (8 * (8 - it))).toByte() }
        }
    }
}

/**
 * Opens a Filecoin Encryption Envelope (FRC-0120): a COSE header, then AES-256-GCM in chunks. Each chunk's
 * nonce carries its number and whether it is the last, so chunks cannot be reordered, repeated or cut off.
 * Nothing is handed out unless every chunk proves genuine.
 */
object Envelope {
    private const val STREAM = -65793L
    private const val GCM = 3L
    private const val KEY_WRAP = -5L

    fun isOne(b: ByteArray) = b.size > 2 && (b[0] == 0xD8.toByte() && b[1] == 0x60.toByte() || b[0] == 0xD0.toByte())

    /** [key] wraps the file's own key, or is that key when the envelope names no recipient. */
    fun open(b: ByteArray, key: ByteArray): ByteArray {
        if (key.size != 32) bad("its key is damaged")
        val reader = Cbor(b)
        val top = reader.read() as? Cbor.Tagged ?: bad("it is not a sealed file")
        val parts = top.value as? List<*> ?: bad("its envelope is damaged")
        val header = parts.getOrNull(0) as? ByteArray ?: bad("its envelope is damaged")
        val says = Cbor(header).read() as? Map<*, *> ?: bad("its envelope is damaged")
        val own = when (top.tag) {
            96L -> (parts.getOrNull(3) as? List<*>).orEmpty().firstNotNullOfOrNull { r ->
                val p = r as? List<*> ?: return@firstNotNullOfOrNull null
                val how = (p.getOrNull(1) as? Map<*, *>)?.get(1L) ?: (p.getOrNull(0) as? ByteArray)?.takeIf { it.isNotEmpty() }?.let { (Cbor(it).read() as? Map<*, *>)?.get(1L) }
                if (how == KEY_WRAP) unwrap(key, p.getOrNull(2) as? ByteArray ?: return@firstNotNullOfOrNull null) else null
            } ?: bad("this key does not open it")
            16L -> key
            else -> bad("it is sealed in a way this version cannot open")
        }
        val aad = aad(if (top.tag == 96L) "Encrypt" else "Encrypt0", header)
        val nonce = says[5L] as? ByteArray ?: bad("its envelope is damaged")
        val from = reader.at
        return try {
            when (says[1L]) {
                GCM -> gcm(own, nonce, aad, b, from, b.size - from)
                STREAM -> stream(own, nonce, aad, b, from, says)
                else -> bad("it is sealed in a way this version cannot open")
            }
        } catch (e: GeneralSecurityException) {
            throw FormatException("This file could not be opened: it was changed after it was sealed, or the key is another's.", e)
        } finally {
            if (own !== key) own.fill(0)
        }
    }

    private fun stream(key: ByteArray, base: ByteArray, aad: ByteArray, b: ByteArray, from: Int, says: Map<*, *>): ByteArray {
        val chunk = (says[-1L] as? Long)?.takeIf { it in 1..(64L shl 20) }?.toInt() ?: bad("its envelope is damaged")
        if (base.size != 7) bad("its envelope is damaged")
        val out = ByteArrayOutputStream(b.size - from)
        var at = from
        var n = 0
        do {
            val size = minOf(chunk + 16, b.size - at)
            val last = at + size == b.size
            val nonce = base + byteArrayOf((n ushr 24).toByte(), (n ushr 16).toByte(), (n ushr 8).toByte(), n.toByte(), if (last) 1 else 0)
            out.write(gcm(key, nonce, aad, b, at, size))
            at += size
            n++
        } while (at < b.size)
        (says[-65789L] as? Long)?.let { if (it != out.size().toLong()) bad("it is not as long as it says") }
        return out.toByteArray()
    }

    private fun gcm(key: ByteArray, nonce: ByteArray, aad: ByteArray, b: ByteArray, from: Int, size: Int): ByteArray {
        if (size < 16) bad("it is cut short")
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
        c.updateAAD(aad)
        return c.doFinal(b, from, size)
    }

    internal fun aad(kind: String, header: ByteArray) =
        byteArrayOf(0x83.toByte()) + Cbor.head(3, kind.length.toLong()) + kind.toByteArray() + Cbor.head(2, header.size.toLong()) + header + byteArrayOf(0x40)

    /** AES key unwrap, RFC 3394. Null when [key] is not the one it was wrapped with. */
    internal fun unwrap(key: ByteArray, wrapped: ByteArray): ByteArray? {
        if (wrapped.size % 8 != 0 || wrapped.size < 24 || wrapped.size > 72) return null
        val n = wrapped.size / 8 - 1
        val r = wrapped.copyOfRange(8, wrapped.size)
        val block = ByteArray(16)
        wrapped.copyInto(block, 0, 0, 8)
        val c = Cipher.getInstance("AES/ECB/NoPadding")
        c.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"))
        for (j in 5 downTo 0) for (i in n downTo 1) {
            val t = n * j + i
            block[7] = (block[7].toInt() xor t).toByte()
            r.copyInto(block, 8, (i - 1) * 8, i * 8)
            c.doFinal(block, 0, 16).copyInto(block)
            block.copyInto(r, (i - 1) * 8, 8, 16)
        }
        return if ((0 until 8).all { block[it] == 0xA6.toByte() }) r else null
    }
}

/**
 * Reads a content-addressed container (CARv1). Every block is hashed and must match its own name, and the
 * blocks must be the ones the file's root lists, in order. Asked for by [root], nobody on the way can have
 * changed a byte.
 */
object Car {
    private const val RAW = 0x55L
    private const val TREE = 0x70L

    /** The file inside, or null when this is not a container. */
    fun open(b: ByteArray, root: String? = null): ByteArray? {
        val (head, start) = varint(b, 0) ?: return null
        if (head !in 1..4096 || start + head > b.size || b[start].toInt() and 0xE0 != 0xA0) return null
        val says = try { Cbor(b, start).read() as? Map<*, *> } catch (e: FormatException) { null } ?: return null
        if (says["version"] != 1L) return null
        val roots = (says["roots"] as? List<*>).orEmpty().mapNotNull { ((it as? Cbor.Tagged)?.value as? ByteArray)?.drop(1)?.toByteArray() }
        val blocks = HashMap<String, Pair<Int, Int>>()
        val raws = ArrayList<String>()
        val trees = HashMap<String, ByteArray>()
        var at = start + head.toInt()
        while (at < b.size) {
            val (size, from) = varint(b, at) ?: bad("its container is damaged")
            if (size <= 0 || size > b.size - from) bad("it is cut short")
            val (kind, digest, n) = cid(b, from) ?: bad("its container is damaged")
            val body = from + n
            val end = from + size.toInt()
            if (body > end) bad("its container is damaged")
            val data = if (kind == TREE) b.copyOfRange(body, end) else null
            val hash = MessageDigest.getInstance("SHA-256").run { update(b, body, end - body); digest() }
            if (!hash.contentEquals(digest)) bad("part of it is not what it should be")
            val name = digest.hex()
            when (kind) { RAW -> { raws += name; blocks[name] = body to end }; TREE -> trees[name] = data!!; else -> bad("its container is of a kind this version cannot read") }
            at = end
        }
        val top = when {
            root != null -> name(root) ?: bad("its address is not one this version knows")
            roots.size == 1 -> cid(roots[0], 0)?.second?.hex() ?: bad("its container is damaged")
            trees.isEmpty() && raws.size == 1 -> raws[0]
            else -> trees.keys.filter { t -> trees.values.none { v -> links(v).any { it == t } } }.singleOrNull() ?: bad("its container names no root")
        }
        val order = ArrayList<String>()
        fun walk(n: String, depth: Int) {
            if (depth > 32 || order.size > 1_000_000) bad("its container is damaged")
            val tree = trees[n]
            if (tree == null) { if (n !in blocks) bad("part of it is missing"); order += n } else links(tree).forEach { walk(it, depth + 1) }
        }
        walk(top, 0)
        val out = ByteArrayOutputStream(b.size)
        for (n in order) blocks[n]!!.let { (a, e) -> out.write(b, a, e - a) }
        return out.toByteArray()
    }

    private fun varint(b: ByteArray, from: Int): Pair<Long, Int>? {
        var v = 0L
        var at = from
        for (shift in 0..56 step 7) {
            if (at >= b.size) return null
            val x = b[at++].toLong()
            v = v or ((x and 127) shl shift)
            if (x >= 0) return v to at
        }
        return null
    }

    /** What kind of block, its SHA-256, and how many bytes the name takes. */
    private fun cid(b: ByteArray, from: Int): Triple<Long, ByteArray, Int>? {
        if (from + 34 <= b.size && b[from] == 0x12.toByte() && b[from + 1] == 0x20.toByte()) return Triple(TREE, b.copyOfRange(from + 2, from + 34), 34)
        val (version, a) = varint(b, from) ?: return null
        val (kind, c) = varint(b, a) ?: return null
        val (hash, d) = varint(b, c) ?: return null
        val (size, e) = varint(b, d) ?: return null
        return if (version == 1L && hash == 0x12L && size == 32L && e + 32 <= b.size) Triple(kind, b.copyOfRange(e, e + 32), e + 32 - from) else null
    }

    /** The hashes a tree block points to, in order. */
    private fun links(b: ByteArray): List<String> {
        val out = ArrayList<String>()
        var at = 0
        while (at < b.size) {
            val (tag, a) = varint(b, at) ?: bad("its container is damaged")
            val (n, c) = varint(b, a) ?: bad("its container is damaged")
            if (tag and 7 != 2L || n < 0 || n > b.size - c) bad("its container is damaged")
            val end = c + n.toInt()
            if (tag == 0x12L) {
                var p = c
                while (p < end) {
                    val (t, q) = varint(b, p) ?: bad("its container is damaged")
                    val (m, r) = varint(b, q) ?: bad("its container is damaged")
                    if (t and 7 == 0L) { p = r - 0; continue }
                    if (t and 7 != 2L || m < 0 || m > end - r) bad("its container is damaged")
                    if (t == 0x0AL) out += (cid(b, r) ?: bad("its container is damaged")).second.hex()
                    p = r + m.toInt()
                }
            }
            at = end
        }
        return out
    }

    /** The hash in a written address: base32 (b...) or the older base58 (Qm...). */
    internal fun name(s: String): String? {
        val b = when {
            s.startsWith("b") -> base(s.drop(1), "abcdefghijklmnopqrstuvwxyz234567", 5)
            s.startsWith("Qm") -> base58(s)
            else -> null
        } ?: return null
        return cid(b, 0)?.takeIf { it.third == b.size }?.second?.hex()
    }

    private fun base(s: String, letters: String, bits: Int): ByteArray? {
        val out = ByteArrayOutputStream()
        var held = 0
        var n = 0
        for (c in s) {
            val v = letters.indexOf(c)
            if (v < 0) return null
            held = held shl bits or v
            n += bits
            if (n >= 8) { n -= 8; out.write(held shr n and 255); held = held and ((1 shl n) - 1) }
        }
        return out.toByteArray()
    }

    private fun base58(s: String): ByteArray? {
        var v = java.math.BigInteger.ZERO
        for (c in s) { val k = "123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz".indexOf(c); if (k < 0) return null; v = v * java.math.BigInteger.valueOf(58) + java.math.BigInteger.valueOf(k.toLong()) }
        return v.toByteArray().dropWhile { it == 0.toByte() }.toByteArray()
    }
}
