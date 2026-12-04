package com.mihomoturbo.phone.update

import com.mihomoturbo.phone.core.VaultKeyCipher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class UpdateTokenStoreTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun keystoreUpdateTokenStore_encryptsRoundTripsClearsAndNeverWritesPlaintext() {
        val dir = tempFolder.newFolder("token_store")
        val tokenFile = File(dir, KeystoreUpdateTokenStore.UPDATE_TOKEN_FILE_NAME)
        val cipher = InMemoryAesGcmCipher()
        val store = KeystoreUpdateTokenStore(tokenFile = tokenFile, cipher = cipher)

        assertFalse(store.hasToken())
        assertNull(store.readToken())

        val secretToken = "mt-r2-bearer-secret-token-2026-xyz"
        assertTrue(store.saveToken("  $secretToken  ").isSuccess)
        assertTrue(store.hasToken())
        assertTrue(tokenFile.isFile)

        // 验证磁盘密文绝不包含明文令牌
        val diskBytes = tokenFile.readBytes()
        assertFalse(
            "update_token.bin 不得明文包含访问令牌",
            containsSubArray(diskBytes, secretToken.toByteArray(StandardCharsets.UTF_8)),
        )

        // 验证解密读取精确一致
        assertEquals(secretToken, store.readToken())

        // 替换为新令牌
        val rotated = "mt-r2-rotated-token-999"
        assertTrue(store.saveToken(rotated).isSuccess)
        assertEquals(rotated, store.readToken())
        assertFalse(containsSubArray(tokenFile.readBytes(), rotated.toByteArray(StandardCharsets.UTF_8)))

        // 传入空白字符串等同清空
        assertTrue(store.saveToken("   ").isSuccess)
        assertFalse(store.hasToken())
        assertNull(store.readToken())
        assertFalse(tokenFile.exists())
    }

    @Test
    fun keystoreUpdateTokenStore_handlesCorruptFileAndRecoversInvalidatedKeyOnSave() {
        val dir = tempFolder.newFolder("token_recover")
        val tokenFile = File(dir, KeystoreUpdateTokenStore.UPDATE_TOKEN_FILE_NAME)
        val cipher = InMemoryAesGcmCipher(failNextEncrypt = true)
        val store = KeystoreUpdateTokenStore(tokenFile = tokenFile, cipher = cipher)

        // 损坏文件安全返回 null，不崩溃
        tokenFile.writeBytes("BAD_BLOB_DATA".toByteArray(StandardCharsets.UTF_8))
        assertNull(store.readToken())

        // 模拟 Keystore 密钥失效：首次 encrypt 抛异常，自动 resetKey 并重试成功
        assertTrue(store.saveToken("recovered-token").isSuccess)
        assertEquals(1, cipher.resetCount)
        assertEquals("recovered-token", store.readToken())

        assertTrue(store.clearToken().isSuccess)
        assertFalse(store.hasToken())
    }

    private fun containsSubArray(haystack: ByteArray, needle: ByteArray): Boolean {
        if (needle.isEmpty() || haystack.size < needle.size) return false
        for (i in 0..(haystack.size - needle.size)) {
            var match = true
            for (j in needle.indices) {
                if (haystack[i + j] != needle[j]) {
                    match = false
                    break
                }
            }
            if (match) return true
        }
        return false
    }

    private class InMemoryAesGcmCipher(
        private var failNextEncrypt: Boolean = false,
    ) : VaultKeyCipher {
        private var key: SecretKey = generateKey()
        private val random = SecureRandom()
        var resetCount: Int = 0

        override fun encrypt(plaintext: ByteArray): Pair<ByteArray, ByteArray> {
            if (failNextEncrypt) {
                failNextEncrypt = false
                throw IllegalStateException("Key permanently invalidated")
            }
            val iv = ByteArray(12).also { random.nextBytes(it) }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
            return iv to cipher.doFinal(plaintext)
        }

        override fun decrypt(iv: ByteArray, ciphertextWithTag: ByteArray): ByteArray {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
            return cipher.doFinal(ciphertextWithTag)
        }

        override fun resetKey() {
            resetCount++
            key = generateKey()
        }

        private fun generateKey(): SecretKey {
            val gen = KeyGenerator.getInstance("AES")
            gen.init(256)
            return gen.generateKey()
        }
    }
}
