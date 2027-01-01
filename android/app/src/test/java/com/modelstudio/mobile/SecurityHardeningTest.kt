package com.modelstudio.mobile

import com.modelstudio.mobile.runtime.AesGcmMessageCipher
import com.modelstudio.mobile.runtime.BrowserPrivacyGuard
import com.modelstudio.mobile.runtime.MessageCipher
import com.modelstudio.mobile.runtime.PassthroughMessageCipher
import com.modelstudio.mobile.runtime.PrivilegeGatePolicy
import com.modelstudio.mobile.runtime.SecretRedactor
import com.modelstudio.mobile.runtime.SecurityAuditLog
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.crypto.AEADBadTagException
import javax.crypto.KeyGenerator

class SecurityHardeningTest {
    private fun testKey() = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    @Test
    fun aesGcmMessageCipherEncryptsDecryptsAndUsesUniqueIv() {
        val cipher = AesGcmMessageCipher { testKey() }
        val aad = "part:chat-1:0".toByteArray()
        val plain = "Top secret conversation transcript".toByteArray()
        val c1 = cipher.encrypt(aad, plain)
        val c2 = cipher.encrypt(aad, plain)
        assertTrue(MessageCipher.hasMagicHeader(c1))
        assertFalse(c1.contentEquals(c2))
        assertFalse(c1.decodeToString().contains("Top secret"))
        assertArrayEquals(plain, cipher.decrypt(aad, c1))
        assertArrayEquals(plain, cipher.decrypt(aad, c2))
    }

    @Test
    fun aesGcmMessageCipherReadsLegacyPlaintextTransparently() {
        val cipher = AesGcmMessageCipher { testKey() }
        val legacy = """{"id":"m1","role":"user","text":"legacy row"}""".toByteArray()
        assertFalse(cipher.isEncrypted(legacy))
        assertArrayEquals(legacy, cipher.decrypt("part:chat-1:0".toByteArray(), legacy))
    }

    @Test(expected = AEADBadTagException::class)
    fun aesGcmMessageCipherRejectsWrongAad() {
        val cipher = AesGcmMessageCipher { testKey() }
        val sealed = cipher.encrypt("part:chat-A:0".toByteArray(), "payload".toByteArray())
        cipher.decrypt("part:chat-B:0".toByteArray(), sealed)
    }

    @Test(expected = AEADBadTagException::class)
    fun aesGcmMessageCipherRejectsTamperedCiphertext() {
        val cipher = AesGcmMessageCipher { testKey() }
        val aad = "pending:q1".toByteArray()
        val sealed = cipher.encrypt(aad, "hello world".toByteArray())
        sealed[sealed.lastIndex] = (sealed.last().toInt() xor 0xFF).toByte()
        cipher.decrypt(aad, sealed)
    }

    @Test
    fun aesGcmMessageCipherHandlesLargeMultiChunkPayload() {
        val cipher = AesGcmMessageCipher { testKey() }
        val large = ByteArray(300_000) { (it % 251).toByte() }
        val aad = "part:big:7".toByteArray()
        val sealed = cipher.encrypt(aad, large)
        assertArrayEquals(large, cipher.decrypt(aad, sealed))
    }

    @Test
    fun passthroughCipherReturnsUnmodifiedBytes() {
        val data = "plain".toByteArray()
        assertArrayEquals(data, PassthroughMessageCipher.encrypt(ByteArray(0), data))
        assertArrayEquals(data, PassthroughMessageCipher.decrypt(ByteArray(0), data))
    }

    @Test
    fun secretRedactorMasksProviderApiKeysAndTokens() {
        val samples = listOf(
            "OPENAI_API_KEY=sk-proj-1234567890abcdefghij",
            "ANTHROPIC_API_KEY=sk-ant-api03-1234567890abcdef",
            "Google key AIza" + "0123456789".repeat(3),
            "OAuth ya29.a0AfH6SMC1234567890abcdef",
            "GitHub ghp_" + "1234567890".repeat(3),
            "PAT github_pat_1234567890_abcdefghij1234567890",
            "AWS AKIA" + "EXAMPLE0".repeat(2),
            "Authorization: Bearer supersecrettokenvalue123",
            "https://alice:s3cr3tpass@example.com/repo.git",
            "adb pair 127.0.0.1:41235 482910",
            "--api-key mysecretkey99",
            "-----BEGIN RSA PRIVATE KEY-----\nMIIEowIBAAKCAQEA\n-----END RSA PRIVATE KEY-----",
        )
        for (sample in samples) {
            val cleaned = SecretRedactor.redact(sample)
            assertTrue("Expected redaction for: $sample -> $cleaned", cleaned.contains("[REDACTED]"))
            assertTrue("Expected containsSecret=true for: $sample", SecretRedactor.containsSecret(sample))
        }
        assertFalse(SecretRedactor.containsSecret("Normal git status output on branch main"))
    }

    @Test
    fun privilegeGatePolicyEnforcesOptInAndGraceWindow() {
        var now = 10_000L
        val policy = PrivilegeGatePolicy(graceWindowMs = 60_000L) { now }
        assertFalse(policy.requiresVerification("exec"))

        policy.requireBiometricForPrivileged = true
        assertFalse(policy.requiresVerification("status"))
        assertTrue(policy.requiresVerification("exec"))
        assertTrue(policy.requiresVerification("install"))

        policy.markVerified()
        assertFalse(policy.requiresVerification("exec"))
        assertEquals(60_000L, policy.remainingGraceMs())

        now += 59_999L
        assertFalse(policy.requiresVerification("tap"))
        now += 1L
        assertTrue(policy.requiresVerification("tap"))

        policy.markVerified()
        policy.lockNow()
        assertTrue(policy.requiresVerification("exec"))
    }

    @Test
    fun securityAuditLogRedactsSecretsAndBoundsSize() {
        val dir = java.nio.file.Files.createTempDirectory("audit-test").toFile()
        try {
            val file = File(dir, "audit.json")
            val log = SecurityAuditLog(file, maxEntries = 5)
            repeat(8) { idx ->
                log.record("exec", "curl -H 'Authorization: Bearer secretTokenValue$idx' --api-key sk-proj-1234567890abcdef", "ALLOWED", "SHIZUKU")
            }
            val entries = log.read()
            assertEquals(5, entries.size)
            entries.forEach { entry ->
                assertFalse(entry.detail.contains("secretTokenValue"))
                assertFalse(entry.detail.contains("sk-proj-"))
                assertTrue(entry.detail.contains("[REDACTED]"))
            }
            log.clear()
            assertTrue(log.read().isEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun browserPrivacyGuardBlocksPasswordAndCookieExtraction() {
        assertNotNull(BrowserPrivacyGuard.validateEvalScript("document.cookie"))
        assertNotNull(BrowserPrivacyGuard.validateEvalScript("window.localStorage.getItem('token')"))
        assertNotNull(BrowserPrivacyGuard.validateEvalScript("sessionStorage.getItem('auth')"))
        assertNotNull(BrowserPrivacyGuard.validateEvalScript("document.querySelector('input[type=\"password\"]').value"))
        assertNull(BrowserPrivacyGuard.validateEvalScript("document.title"))
        assertNull(BrowserPrivacyGuard.validateEvalScript("document.querySelector('#submit-btn').innerText"))

        assertTrue(BrowserPrivacyGuard.isSensitiveSelector("input[type=password]"))
        assertTrue(BrowserPrivacyGuard.isSensitiveSelector("#user-password"))
        assertTrue(BrowserPrivacyGuard.isSensitiveSelector("input[name='cc-number']"))
        assertFalse(BrowserPrivacyGuard.isSensitiveSelector("#search-query"))
    }
}
