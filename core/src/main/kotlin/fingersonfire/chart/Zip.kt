package fingersonfire.chart

import java.util.zip.CRC32
import java.util.zip.DataFormatException
import java.util.zip.Inflater

/** A zip held in memory. Members are inflated one at a time, never past the size the archive declares. */
class Zip private constructor(private val b: ByteArray, private val entries: Map<String, Entry>) {
    private class Entry(val method: Int, val crc: Long, val packed: Long, val size: Long, val local: Long)

    val names: Set<String> get() = entries.keys

    fun size(name: String): Long = entries[name]?.size ?: 0L

    fun read(name: String): ByteArray {
        val e = entries[name] ?: bad("$name is missing")
        if (e.size > Limits.ZIP_MEMBER) bad("$name is ${e.size} bytes, too large to read safely")
        if (e.local + 30 > b.size || u32(b, e.local) != LOCAL) bad("$name is damaged")
        val start = e.local + 30 + u16(b, e.local + 26) + u16(b, e.local + 28)
        if (start + e.packed > b.size) bad("$name is cut short")
        // Deflate cannot expand more than about 1032 times, so a larger claim is a lie: do not allocate for it.
        if (e.method == STORED && e.size != e.packed || e.size > e.packed * 1032 + 64) bad("$name is damaged")
        val out = if (e.method == STORED) b.copyOfRange(start.toInt(), (start + e.packed).toInt())
        else inflate(name, start.toInt(), e.packed.toInt(), e.size.toInt())
        if (CRC32().apply { update(out) }.value != e.crc) bad("$name is damaged")
        return out
    }

    private fun inflate(name: String, from: Int, packed: Int, size: Int): ByteArray {
        val out = ByteArray(size)
        val z = Inflater(true)
        try {
            z.setInput(b, from, packed)
            var at = 0
            while (at < size) {
                val n = z.inflate(out, at, size - at)
                if (n == 0) bad("$name is damaged")
                at += n
            }
            if (!z.finished() && z.inflate(ByteArray(1)) > 0) bad("$name is larger than it claims")
            if (!z.finished()) bad("$name is damaged")
        } catch (e: DataFormatException) {
            throw FormatException("$name is damaged", e)
        } finally {
            z.end()
        }
        return out
    }

    companion object {
        private const val EOCD = 0x06054b50L
        private const val CENTRAL = 0x02014b50L
        private const val LOCAL = 0x04034b50L
        private const val STORED = 0
        private const val DEFLATED = 8

        private fun u16(b: ByteArray, at: Long) = (b[at.toInt()].toInt() and 255) or ((b[at.toInt() + 1].toInt() and 255) shl 8)
        private fun u32(b: ByteArray, at: Long) = u16(b, at).toLong() or (u16(b, at + 2).toLong() shl 16)

        fun open(b: ByteArray): Zip {
            var at = b.size - 22L
            val stop = (b.size - 22L - 0xFFFF).coerceAtLeast(0)
            while (at >= stop && !(u32(b, at) == EOCD && at + 22 + u16(b, at + 20) <= b.size)) at--
            if (at < stop) bad("This is not a zip file")
            val count = u16(b, at + 10)
            val size = u32(b, at + 12)
            val from = u32(b, at + 16)
            if (count == 0xFFFF || size == 0xFFFFFFFFL || from == 0xFFFFFFFFL) bad("Zip64 files are not supported")
            if (from + size > at) bad("The zip file is cut short")
            val entries = LinkedHashMap<String, Entry>()
            var p = from
            repeat(count) {
                if (p + 46 > from + size || u32(b, p) != CENTRAL) bad("The zip file's list is damaged")
                val flags = u16(b, p + 8)
                val method = u16(b, p + 10)
                val nameSize = u16(b, p + 28)
                val next = p + 46 + nameSize + u16(b, p + 30) + u16(b, p + 32)
                if (next > from + size) bad("The zip file's list is damaged")
                val name = String(b, (p + 46).toInt(), nameSize, Charsets.UTF_8)
                if (!name.endsWith("/")) {
                    if (flags and 1 != 0) bad("$name is encrypted")
                    if (method != STORED && method != DEFLATED) bad("$name uses an unsupported compression")
                    val e = Entry(method, u32(b, p + 16), u32(b, p + 20), u32(b, p + 24), u32(b, p + 42))
                    if (entries.put(name, e) != null) bad("$name is in the zip file twice")
                }
                p = next
            }
            return Zip(b, entries)
        }
    }
}
