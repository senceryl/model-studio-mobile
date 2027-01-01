package com.modelstudio.mobile.runtime

internal object PassthroughMessageCipher : MessageCipher {
    override fun encrypt(aad: ByteArray, plaintext: ByteArray): ByteArray = plaintext
    override fun decrypt(aad: ByteArray, payload: ByteArray): ByteArray = payload
}
