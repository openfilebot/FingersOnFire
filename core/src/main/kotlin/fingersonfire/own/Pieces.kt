package fingersonfire.own

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException

/**
 * Where published content comes from: what is already on the device first, the network only for what is not.
 * On Android this is the library `foc-cache`, and nothing else in the game fetches content.
 */
interface Pieces {
    /** What a Filecoin provider keeps, whole; one stored in several parts comes back joined. Null when it cannot be had. */
    fun piece(cid: String, calibration: Boolean, most: Int): ByteArray?
    /** What is published in the clear, by its IPFS address. Null when it cannot be had. The caller proves it. */
    fun clear(cid: String, most: Int): ByteArray?
    /** Only complete local downloads are eligible for background migration. */
    fun resident(cid: String): Boolean = false
    fun localClear(cid: String): java.io.File? = null
    /** Remove a bad copy or release the ciphertext after its replacement is committed. */
    fun drop(cid: String)
}

/** What outlives the game being closed, by name. Writing null removes it. */
interface Saved {
    fun read(name: String): ByteArray?
    fun write(name: String, data: ByteArray?)

    /** Keeps nothing. */
    object None : Saved {
        override fun read(name: String): ByteArray? = null
        override fun write(name: String, data: ByteArray?) {}
    }
}

/** Several byte strings as one, each with its length before it. */
internal fun pack(parts: List<ByteArray>): ByteArray {
    val out = ByteArrayOutputStream()
    val d = DataOutputStream(out)
    d.writeInt(parts.size)
    for (p in parts) { d.writeInt(p.size); d.write(p) }
    d.flush()
    return out.toByteArray()
}

/** The reverse of [pack]. Empty when there is nothing, or it was damaged. */
internal fun unpack(b: ByteArray?): List<ByteArray> {
    if (b == null) return emptyList()
    return try {
        val d = DataInputStream(ByteArrayInputStream(b))
        List(d.readInt().also { if (it !in 0..100_000) throw IOException("damaged") }) {
            ByteArray(d.readInt().also { n -> if (n !in 0..b.size) throw IOException("damaged") }).also(d::readFully)
        }
    } catch (e: IOException) { emptyList() }
}
