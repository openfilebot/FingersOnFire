package fingersonfire.app

import android.content.Context
import android.util.Log
import cloud.filecoin.foc.cache.AutoQuota
import cloud.filecoin.foc.cache.Config
import cloud.filecoin.foc.cache.FocCache
import cloud.filecoin.foc.cache.FocChain
import cloud.filecoin.foc.cache.PieceRef
import cloud.filecoin.foc.cache.PieceVerificationMode
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.Duration
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.runBlocking
import fingersonfire.chart.FormatException
import fingersonfire.own.Pieces

/**
 * Published content, through foc-cache and nothing else. What it has kept is served from this device without a
 * connection. Every call waits, so it belongs on a worker thread.
 */
class FocPieces(private val context: Context, private val testnet: Boolean) : Pieces {
    private val cache by lazy {
        FocCache(
            context.applicationContext ?: context,
            Config(
                // Not the system's cache folder: that may be emptied when space runs short, and songs must still play.
                cacheDir = File(context.noBackupFilesDir, "pieces"),
                autoQuota = AutoQuota(),
                // What is published under an address never changes, so a copy does not go stale.
                blockTtl = Duration.ofDays(365_000),
                registryCacheTtl = Duration.ofDays(365_000),
                verificationMode = PieceVerificationMode.WHEN_PIECE_CID_V2,
            ),
        )
    }

    override fun piece(cid: String, calibration: Boolean, most: Int): ByteArray? = attempt {
        // Straight from the storage providers, which foc-cache finds on chain by the piece's address. No CDN.
        val ref = PieceRef(cid, 0L, emptyList(), chain = chain(calibration))
        // A file too large for one piece is published as a list of pieces; foc-cache tells which this is.
        val parts = cache.openFblSessionOrNull(ref, prefetchInBackground = false)
        if (parts == null) whole(ref, most) else parts.use {
            val size = it.size()
            if (size > most) tooLarge()
            val out = ByteArrayOutputStream()
            while (out.size() < size) {
                val b = it.readAt(out.size().toLong(), minOf(STEP.toLong(), size - out.size()).toInt())
                if (b.isEmpty()) break
                out.write(b)
            }
            if (out.size().toLong() == size) out.toByteArray() else null
        }
    }

    override fun clear(cid: String, most: Int): ByteArray? = attempt {
        // One raw block, by its IPFS address, from the gateways foc-cache knows and finds.
        whole(PieceRef(cid, 0L, emptyList(), chain = chain(testnet), ipfsIndexed = true, unixFsRoot = cid), most)
    }

    override fun drop(cid: String) { attempt { cache.remove(cid) } }

    override fun resident(cid: String) = attempt { cache.hasCompleteContent(cid) } == true

    // A clear package is already a readable Feedpak. Do not persist a second copy.
    override fun localClear(cid: String): File? = attempt {
        if (!cache.exists(cid)) return@attempt null
        cache.file(PieceRef(cid, 0L, emptyList(), chain = chain(testnet), ipfsIndexed = true, unixFsRoot = cid))
    }

    private suspend fun whole(ref: PieceRef, most: Int): ByteArray {
        val out = ByteArrayOutputStream()
        cache.stream(ref).collect { if (out.size() + it.size > most) tooLarge(); out.write(it) }
        return out.toByteArray()
    }

    /** Null for anything that went wrong on the way; what the player should be told apart is passed on. */
    private fun <T> attempt(body: suspend () -> T): T? = try {
        runBlocking { body() }
    } catch (e: FormatException) { throw e }
    catch (e: InterruptedException) { Thread.currentThread().interrupt(); null }
    catch (e: Exception) { Log.w("foc", "not fetched", e); null }

    private fun tooLarge(): Nothing = throw FormatException("This is too large to open safely.")
    private fun chain(calibration: Boolean) = if (calibration) FocChain.CALIBRATION else FocChain.MAINNET

    private companion object {
        const val STEP = 1 shl 20
    }
}
