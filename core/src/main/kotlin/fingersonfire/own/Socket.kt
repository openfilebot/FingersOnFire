package fingersonfire.own

import java.io.BufferedInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.net.URI
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/** A line on which texts come and go. */
interface Line {
    fun send(s: String)
    /** The next text, or null when none came within [waitMs]. */
    fun read(waitMs: Int): String?
    fun close()
}

fun interface Dial { fun open(url: String): Line }

/** A WebSocket (RFC 6455) of the plainest kind: texts, over TLS. One thread at a time. */
class Socket private constructor(private val s: java.net.Socket, private val input: InputStream, private val output: OutputStream) : Line {
    private val random = SecureRandom()

    override fun send(s: String) = frame(1, s.toByteArray())

    private fun frame(kind: Int, b: ByteArray) {
        val head = java.io.ByteArrayOutputStream()
        head.write(0x80 or kind)
        when { b.size < 126 -> head.write(0x80 or b.size); b.size < 65536 -> { head.write(0x80 or 126); head.write(b.size shr 8); head.write(b.size) }; else -> { head.write(0x80 or 127); for (k in 7 downTo 0) head.write((b.size.toLong() shr (8 * k)).toInt()) } }
        // What a client sends is masked, so that nothing between can be fooled into reading it as something else.
        val mask = ByteArray(4).also(random::nextBytes)
        head.write(mask)
        for (i in b.indices) head.write(b[i].toInt() xor mask[i and 3].toInt())
        output.write(head.toByteArray())
        output.flush()
    }

    private fun byte(): Int = input.read().also { if (it < 0) throw IOException("the line was closed") }
    private fun bytes(n: Int) = ByteArray(n).also { b -> var at = 0; while (at < n) { val k = input.read(b, at, n - at); if (k < 0) throw IOException("the line was closed"); at += k } }

    override fun read(waitMs: Int): String? {
        val whole = java.io.ByteArrayOutputStream()
        while (true) {
            s.soTimeout = if (whole.size() == 0) waitMs.coerceAtLeast(1) else SLOW
            val first = try { byte() } catch (e: SocketTimeoutException) { if (whole.size() == 0) return null else throw e }
            s.soTimeout = SLOW
            val second = byte()
            if (second and 0x80 != 0) throw IOException("the relay broke the rules of the line")
            val n = when (val k = second and 127) { 126 -> (byte() shl 8 or byte()).toLong(); 127 -> (0 until 8).fold(0L) { a, _ -> a shl 8 or byte().toLong() }; else -> k.toLong() }
            if (n < 0 || n + whole.size() > MOST) throw IOException("a message was too long")
            val b = bytes(n.toInt())
            when (first and 15) {
                0, 1, 2 -> { whole.write(b); if (first and 0x80 != 0) return String(whole.toByteArray()) }
                8 -> throw IOException("the relay closed the line")
                9 -> frame(10, b)
                else -> {}
            }
        }
    }

    override fun close() { try { frame(8, byteArrayOf(3, 0xE8.toByte())) } catch (_: IOException) {}; try { s.close() } catch (_: IOException) {} }

    companion object : Dial {
        private const val MOST = 4 shl 20
        private const val SLOW = 20_000

        override fun open(url: String): Line {
            val u = URI(url)
            val safe = u.scheme == "wss"
            if (!safe && u.host != "127.0.0.1") throw IOException("only safe lines are used")
            val port = if (u.port > 0) u.port else if (safe) 443 else 80
            val plain = java.net.Socket()
            try {
                plain.connect(InetSocketAddress(u.host, port), SLOW)
                plain.soTimeout = SLOW
                plain.tcpNoDelay = true
                val s = if (!safe) plain else ((SSLSocketFactory.getDefault() as SSLSocketFactory).createSocket(plain, u.host, port, true) as SSLSocket).also { t ->
                    // Without this the name on the certificate would not be compared with the one asked for.
                    t.sslParameters = t.sslParameters.also { it.endpointIdentificationAlgorithm = "HTTPS" }
                    t.startHandshake()
                }
                val key = Base64.getEncoder().encodeToString(ByteArray(16).also { SecureRandom().nextBytes(it) })
                val path = (u.rawPath.ifEmpty { "/" }) + (u.rawQuery?.let { "?$it" } ?: "")
                s.getOutputStream().run { write("GET $path HTTP/1.1\r\nHost: ${u.host}${if (u.port > 0) ":${u.port}" else ""}\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Key: $key\r\nSec-WebSocket-Version: 13\r\n\r\n".toByteArray()); flush() }
                val input = BufferedInputStream(s.getInputStream())
                val head = StringBuilder()
                while (!head.endsWith("\r\n\r\n")) { val c = input.read(); if (c < 0 || head.length > 16_384) throw IOException("the relay did not answer"); head.append(c.toChar()) }
                val lines = head.lines()
                val want = Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-1").digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").toByteArray()))
                if (" 101" !in lines[0]) throw IOException("the relay refused (${lines[0].substringAfter(' ').take(40)})")
                if (lines.none { it.substringBefore(':').trim().equals("Sec-WebSocket-Accept", true) && it.substringAfter(':').trim() == want }) throw IOException("the relay's answer does not fit")
                return Socket(s, input, s.getOutputStream())
            } catch (e: IOException) { plain.close(); throw e }
        }
    }
}
