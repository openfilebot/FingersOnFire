package fingersonfire.own

import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/** Private, non-backup storage. The CID names the published piece, not the bytes after opening it. */
class UnlockedStore(private val root: File) {
    private fun folder(wallet: String): File? =
        if (ADDRESS.matches(wallet)) File(root, wallet.lowercase()) else null

    private fun target(wallet: String, cid: String): File? =
        if (CID.matches(cid)) folder(wallet)?.let { File(it, "$cid.feedpak") } else null

    fun find(wallet: String, cid: String): File? = target(wallet, cid)?.takeIf {
        it.isFile && it.length() in 1L..Library.MOST_SONG.toLong()
    }

    /** Never expose a partial package. A failed write leaves the original download alone. */
    fun write(wallet: String, cid: String, bytes: ByteArray, current: () -> Boolean): File? {
        val file = target(wallet, cid) ?: return null
        if (bytes.size !in 1..Library.MOST_SONG) return null
        val dir = file.parentFile ?: return null
        val part = File(dir, "$cid.part")
        return try {
            if (!current()) return null
            dir.mkdirs()
            FileOutputStream(part).use { it.write(bytes); it.fd.sync() }
            synchronized(this) {
                if (current() && part.renameTo(file)) file else null
            }
        } catch (_: IOException) {
            null
        } finally {
            part.delete()
        }
    }

    @Synchronized fun clear(wallet: String) { folder(wallet)?.deleteRecursively() }

    private companion object {
        val ADDRESS = Regex("0x[0-9a-fA-F]{40}")
        val CID = Regex("[a-z0-9]{1,200}")
    }
}
