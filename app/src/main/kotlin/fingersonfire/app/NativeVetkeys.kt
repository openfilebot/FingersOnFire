package fingersonfire.app

import haven.mobile.core.haven.aol.vetkeys.VetKeysNative
import fingersonfire.own.Vetkeys

/** The unlock library, when the build has it; see docs/6-BUILDING.md. */
object NativeVetkeys : Vetkeys {
    override val there get() = VetKeysNative.isAvailable
    override fun pair(): Pair<ByteArray, ByteArray> { val p = VetKeysNative.nativeTransportKeypair(); return checkNotNull(p[0]) to checkNotNull(p[1]) }
    override fun unwrap(encrypted: ByteArray, secret: ByteArray, verification: ByteArray, identity: ByteArray, sealedKey: ByteArray): ByteArray =
        checkNotNull(VetKeysNative.nativeUnwrapContentKey(encrypted, secret, verification, identity, sealedKey))
}
