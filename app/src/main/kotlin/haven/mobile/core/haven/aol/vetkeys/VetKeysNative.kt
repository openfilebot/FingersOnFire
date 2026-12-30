package haven.mobile.core.haven.aol.vetkeys

/**
 * The door to `libhaven_vetkeys.so`. Package, class and function names are part of that library's interface and
 * must stay as they are, or the names no longer meet.
 */
internal object VetKeysNative {
    val isAvailable: Boolean = try { System.loadLibrary("haven_vetkeys"); true } catch (_: UnsatisfiedLinkError) { false } catch (_: SecurityException) { false }

    /** A public key of 48 bytes and its secret of 32. Throws [IllegalStateException]. */
    @JvmStatic external fun nativeTransportKeypair(): Array<ByteArray?>

    /** The content key of 32 bytes. Throws [IllegalStateException] with the library's reason. */
    @JvmStatic external fun nativeUnwrapContentKey(encVetKey: ByteArray, transportSecret: ByteArray, verificationKey: ByteArray, derivationInput: ByteArray, sealedKeyUtf8: ByteArray): ByteArray?
}
