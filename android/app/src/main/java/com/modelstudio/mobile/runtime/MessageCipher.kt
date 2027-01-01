package com.modelstudio.mobile.runtime

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Envelope cipher for encrypting SQLite transcript & queue blobs at rest.
 * Format: MAGIC (8 bytes) || IV (12 bytes) || AES-256-GCM ciphertext+tag.
 * Legacy unencrypted rows (without MAGIC prefix) remain readable for zero-loss upgrades.
 */
internal interface MessageCipher {
    fun encrypt(aad: ByteArray, plaintext: ByteArray): ByteArray
    fun decrypt(aad: ByteArray, payload: ByteArray): ByteArray
    fun isEncrypted(payload: ByteArray): Boolean = hasMagicHeader(payload)

    companion object {
        internal val MAGIC = byteArrayOf(
            'M'.code.toByte(),
            'S'.code.toByte(),
            'E'.code.toByte(),
            'N'.code.toByte(),
            'C'.code.toByte(),
            '1'.code.toByte(),
            0x00,
            0x01,
        )
        internal const val IV_BYTES = 12
        internal const val TAG_BITS = 128

        fun hasMagicHeader(payload: ByteArray): Boolean {
            if (payload.size < MAGIC.size + IV_BYTES + 16) return false
            for (i in MAGIC.indices) {
                if (payload[i] != MAGIC[i]) return false
            }
            return true
        }
    }
}

internal class AesGcmMessageCipher(
    private val keyProvider: () -> SecretKey,
) : MessageCipher {
    private val secretKey: SecretKey by lazy(keyProvider)

    override fun encrypt(aad: ByteArray, plaintext: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, secretKey)
        if (aad.isNotEmpty()) cipher.updateAAD(aad)
        val iv = cipher.iv
        require(iv.size == MessageCipher.IV_BYTES) { "Unexpected GCM IV length: ${iv.size}" }
        val ciphertext = cipher.doFinal(plaintext)
        return ByteArray(MessageCipher.MAGIC.size + iv.size + ciphertext.size).apply {
            System.arraycopy(MessageCipher.MAGIC, 0, this, 0, MessageCipher.MAGIC.size)
            System.arraycopy(iv, 0, this, MessageCipher.MAGIC.size, iv.size)
            System.arraycopy(ciphertext, 0, this, MessageCipher.MAGIC.size + iv.size, ciphertext.size)
        }
    }

    override fun decrypt(aad: ByteArray, payload: ByteArray): ByteArray {
        // Transparently read legacy plaintext rows written before encryption-at-rest was enabled.
        if (!MessageCipher.hasMagicHeader(payload)) return payload
        val ivOffset = MessageCipher.MAGIC.size
        val ctOffset = ivOffset + MessageCipher.IV_BYTES
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.DECRYPT_MODE,
            secretKey,
            GCMParameterSpec(MessageCipher.TAG_BITS, payload, ivOffset, MessageCipher.IV_BYTES),
        )
        if (aad.isNotEmpty()) cipher.updateAAD(aad)
        return cipher.doFinal(payload, ctOffset, payload.size - ctOffset)
    }
}

internal object KeystoreMessageCipherFactory {
    private const val DEFAULT_ALIAS = "studio-conversations-db-v1"

    // KeyStore availability can change during startup (for example before first unlock).
    // Lazy retries failed lookups and never changes the storage format on an error.
    fun create(alias: String = DEFAULT_ALIAS, marker: java.io.File? = null): MessageCipher =
        AesGcmMessageCipher { getOrCreateKey(alias, marker) }

    @Synchronized
    private fun getOrCreateKey(alias: String, marker: java.io.File?): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existing = store.getKey(alias, null) as? SecretKey
        if (existing != null) {
            if (marker != null && !marker.exists()) durableConfig(marker, "1")
            return existing
        }
        check(!store.containsAlias(alias) && marker?.exists() != true) { "Device key unavailable" }
        val spec = KeyGenParameterSpec.Builder(
            alias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(spec)
            generateKey().also { if (marker != null) durableConfig(marker, "1") }
        }
    }
}
