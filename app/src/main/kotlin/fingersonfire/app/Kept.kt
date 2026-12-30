package fingersonfire.app

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Log
import java.io.File
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import fingersonfire.own.Saved

/** What must outlive the game being closed, one file to a name, in a folder that is left out of backups. */
class Kept(private val folder: File) : Saved {
    @Synchronized override fun read(name: String): ByteArray? = try {
        File(folder, name).takeIf { it.isFile }?.readBytes()
    } catch (e: IOException) { null }

    @Synchronized override fun write(name: String, data: ByteArray?) {
        try {
            val file = File(folder, name)
            if (data == null) { file.delete(); return }
            folder.mkdirs()
            val next = File(folder, "$name.new")
            next.writeBytes(data)
            if (!next.renameTo(file)) next.delete()
        } catch (e: IOException) { Log.w("kept", "not written", e) }
    }
}

/** The same, sealed with a key that stays inside the device's keystore. For what opens sealed content. */
class Locked(private val inner: Saved) : Saved {
    override fun read(name: String): ByteArray? {
        val b = inner.read(name) ?: return null
        if (b.size <= NONCE) return null
        return try {
            val c = Cipher.getInstance(HOW)
            c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, b, 0, NONCE))
            c.doFinal(b, NONCE, b.size - NONCE)
        } catch (e: GeneralSecurityException) { null }
    }

    override fun write(name: String, data: ByteArray?) {
        if (data == null) { inner.write(name, null); return }
        try {
            val c = Cipher.getInstance(HOW)
            c.init(Cipher.ENCRYPT_MODE, key())
            inner.write(name, c.iv + c.doFinal(data))
        } catch (e: GeneralSecurityException) { Log.w("kept", "not sealed", e) }
    }

    @Synchronized private fun key(): SecretKey {
        val store = KeyStore.getInstance(STORE).apply { load(null) }
        (store.getKey(NAME, null) as? SecretKey)?.let { return it }
        val make = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, STORE)
        make.init(
            KeyGenParameterSpec.Builder(NAME, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build(),
        )
        return make.generateKey()
    }

    private companion object {
        const val STORE = "AndroidKeyStore"
        const val NAME = "fingersonfire.kept"
        const val HOW = "AES/GCM/NoPadding"
        const val NONCE = 12
    }
}
