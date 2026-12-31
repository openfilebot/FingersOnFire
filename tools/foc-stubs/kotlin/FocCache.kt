// Stand-ins with the signatures of the parts of foc-cache that the game uses, for checkApp. Nothing inside.
package cloud.filecoin.foc.cache

import android.content.Context
import java.io.Closeable
import java.io.File
import java.time.Duration
import kotlinx.coroutines.flow.Flow

enum class FocChain { MAINNET, CALIBRATION }
enum class PieceVerificationMode { STRICT, WHEN_PIECE_CID_V2, OFF }
data class AutoQuota(val fractionOfFree: Double = 0.5)
data class Config(
    val cacheDir: File,
    val autoQuota: AutoQuota? = null,
    val blockTtl: Duration = Duration.ofDays(30),
    val registryCacheTtl: Duration = Duration.ofDays(7),
    val verificationMode: PieceVerificationMode = PieceVerificationMode.STRICT,
)
data class PieceRef(
    val pieceCid: String,
    val size: Long,
    val providerServiceUrls: List<String>,
    val chain: FocChain = FocChain.MAINNET,
    val ipfsIndexed: Boolean = false,
    val unixFsRoot: String? = null,
)
class FblSession : Closeable {
    fun size(): Long = TODO()
    fun readAt(offset: Long, length: Int): ByteArray = TODO()
    override fun close() {}
}
class FocCache(context: Context, val config: Config) : Closeable {
    fun stream(ref: PieceRef): Flow<ByteArray> = TODO()
    suspend fun openFblSessionOrNull(manifestRef: PieceRef, prefetchInBackground: Boolean = true): FblSession? = TODO()
    fun remove(pieceCid: String): Boolean = TODO()
    fun hasCompleteContent(pieceCid: String): Boolean = TODO()
    fun exists(pieceCid: String): Boolean = TODO()
    suspend fun file(ref: PieceRef): File = TODO()
    override fun close() {}
}
