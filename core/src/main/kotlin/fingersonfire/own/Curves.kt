package fingersonfire.own

import java.math.BigInteger
import java.security.MessageDigest

/**
 * The two curve operations the wallet link needs, written out because not every device offers them: agreeing on
 * a key (X25519, RFC 7748) and signing a pass for the relay (Ed25519, RFC 8032). Keys here live for minutes and
 * open no funds; the arithmetic does not take equal time for every key, so it must not be used for lasting ones.
 */
internal object Curves {
    private val P = BigInteger.ONE.shiftLeft(255) - BigInteger.valueOf(19)
    private val L = BigInteger.ONE.shiftLeft(252) + BigInteger("27742317777372353535851937790883648493")
    private val TWO = BigInteger.valueOf(2)
    private val D = (BigInteger.valueOf(-121665) * BigInteger.valueOf(121666).modInverse(P)).mod(P)

    private fun little(b: ByteArray) = BigInteger(1, b.reversedArray())
    private fun little(v: BigInteger) = ByteArray(32).also { o -> val b = v.toByteArray(); for (i in b.indices) { val k = b.size - 1 - i; if (k < 32) o[k] = b[i] } }

    /** The key both sides arrive at; with [point] left out, the public half of [secret]. */
    fun x25519(secret: ByteArray, point: ByteArray = ByteArray(32).also { it[0] = 9 }): ByteArray {
        val k = secret.copyOf(32)
        k[0] = (k[0].toInt() and 248).toByte()
        k[31] = (k[31].toInt() and 127 or 64).toByte()
        val n = little(k)
        val x1 = little(point.copyOf(32).also { it[31] = (it[31].toInt() and 127).toByte() }).mod(P)
        var x2 = BigInteger.ONE; var z2 = BigInteger.ZERO; var x3 = x1; var z3 = BigInteger.ONE
        val a24 = BigInteger.valueOf(121665)
        for (t in 254 downTo 0) {
            val bit = n.testBit(t)
            if (bit) { val x = x2; x2 = x3; x3 = x; val z = z2; z2 = z3; z3 = z }
            val a = x2 + z2; val aa = (a * a).mod(P); val b = x2 - z2; val bb = (b * b).mod(P); val e = aa - bb
            val da = ((x3 - z3) * a).mod(P); val cb = ((x3 + z3) * b).mod(P)
            x3 = (da + cb).let { it * it }.mod(P); z3 = ((da - cb).let { it * it }.mod(P) * x1).mod(P)
            x2 = (aa * bb).mod(P); z2 = (e * (aa + a24 * e)).mod(P)
            if (bit) { val x = x2; x2 = x3; x3 = x; val z = z2; z2 = z3; z3 = z }
        }
        return little((x2 * z2.modPow(P - TWO, P)).mod(P))
    }

    /** A point as x, y, z and x*y, each over z. */
    private class Point(val x: BigInteger, val y: BigInteger, val z: BigInteger, val t: BigInteger)

    private val BASE = run {
        val y = (BigInteger.valueOf(4) * BigInteger.valueOf(5).modInverse(P)).mod(P)
        val yy = (y * y).mod(P)
        val xx = ((yy - BigInteger.ONE) * (D * yy + BigInteger.ONE).modInverse(P)).mod(P)
        var x = xx.modPow((P + BigInteger.valueOf(3)).shiftRight(3), P)
        if ((x * x - xx).mod(P).signum() != 0) x = (x * TWO.modPow((P - BigInteger.ONE).shiftRight(2), P)).mod(P)
        if (x.testBit(0)) x = P - x
        Point(x, y, BigInteger.ONE, (x * y).mod(P))
    }

    private fun add(p: Point, q: Point): Point {
        val a = ((p.y - p.x) * (q.y - q.x)).mod(P); val b = ((p.y + p.x) * (q.y + q.x)).mod(P)
        val c = (TWO * p.t * q.t * D).mod(P); val d = (TWO * p.z * q.z).mod(P)
        val e = b - a; val f = d - c; val g = d + c; val h = b + a
        return Point((e * f).mod(P), (g * h).mod(P), (f * g).mod(P), (e * h).mod(P))
    }

    private fun times(n: BigInteger): ByteArray {
        var sum = Point(BigInteger.ZERO, BigInteger.ONE, BigInteger.ONE, BigInteger.ZERO)
        for (k in n.bitLength() - 1 downTo 0) { sum = add(sum, sum); if (n.testBit(k)) sum = add(sum, BASE) }
        val i = sum.z.modInverse(P)
        val x = (sum.x * i).mod(P)
        return little((sum.y * i).mod(P)).also { if (x.testBit(0)) it[31] = (it[31].toInt() or 128).toByte() }
    }

    private fun sha512(vararg b: ByteArray) = MessageDigest.getInstance("SHA-512").let { d -> b.forEach(d::update); d.digest() }
    private fun half(seed: ByteArray): Pair<BigInteger, ByteArray> { val h = sha512(seed); h[0] = (h[0].toInt() and 248).toByte(); h[31] = (h[31].toInt() and 63 or 64).toByte(); return little(h.copyOf(32)) to h.copyOfRange(32, 64) }

    fun ed25519Public(seed: ByteArray): ByteArray = times(half(seed).first)

    fun ed25519Sign(seed: ByteArray, message: ByteArray): ByteArray {
        val (a, prefix) = half(seed)
        val r = little(sha512(prefix, message)).mod(L)
        val big = times(r)
        val k = little(sha512(big, times(a), message)).mod(L)
        return big + little((r + k * a).mod(L))
    }
}
