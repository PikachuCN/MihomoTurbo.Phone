package com.mihomoturbo.phone.core

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.io.FileOutputStream
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * 封装 Keystore 加解密原语，便于在纯 JVM 单元测试中替换硬件 Keystore。
 */
internal interface VaultKeyCipher {
    fun encrypt(plaintext: ByteArray): Pair<ByteArray, ByteArray> // (iv, ciphertextWithTag)
    fun decrypt(iv: ByteArray, ciphertextWithTag: ByteArray): ByteArray
    fun resetKey()
}

/**
 * 基于 Android Keystore (AES-256-GCM) 的硬件保护密钥封装实现。
 */
internal class AndroidKeyStoreVaultCipher(
    private val keyAlias: String = DEFAULT_KEY_ALIAS,
) : VaultKeyCipher {

    override fun encrypt(plaintext: ByteArray): Pair<ByteArray, ByteArray> {
        val secretKey = getOrCreateKey()
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey)
        val ciphertext = cipher.doFinal(plaintext)
        val iv = cipher.iv
            ?: throw IllegalStateException("AndroidKeyStore 未返回 AES-GCM IV")
        return iv to ciphertext
    }

    override fun decrypt(iv: ByteArray, ciphertextWithTag: ByteArray): ByteArray {
        val secretKey = getExistingKey()
            ?: throw IllegalStateException("AndroidKeyStore 中不存在密库主密钥封装键")
        val cipher = Cipher.getInstance(TRANSFORMATION)
        val spec = GCMParameterSpec(GCM_TAG_BITS, iv)
        cipher.init(Cipher.DECRYPT_MODE, secretKey, spec)
        return cipher.doFinal(ciphertextWithTag)
    }

    override fun resetKey() {
        runCatching {
            val ks = loadKeyStore()
            if (ks.containsAlias(keyAlias)) {
                ks.deleteEntry(keyAlias)
            }
        }
        createKey()
    }

    private fun loadKeyStore(): KeyStore {
        return KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
    }

    private fun getExistingKey(): SecretKey? {
        val ks = loadKeyStore()
        if (!ks.containsAlias(keyAlias)) {
            return null
        }
        val entry = ks.getEntry(keyAlias, null) as? KeyStore.SecretKeyEntry
        return entry?.secretKey
    }

    private fun getOrCreateKey(): SecretKey {
        return getExistingKey() ?: createKey()
    }

    private fun createKey(): SecretKey {
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        val spec = KeyGenParameterSpec.Builder(
            keyAlias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    companion object {
        const val DEFAULT_KEY_ALIAS = "mihomoturbo_vpn_vault_kek_v1"
        private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_BITS = 128
    }
}

/**
 * 密库主密钥加载结果。
 */
data class VaultKeyResult(
    val masterKey: ByteArray?,
    val regenerated: Boolean = false,
    val error: String? = null,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is VaultKeyResult) return false
        return masterKey.contentEquals(other.masterKey) &&
            regenerated == other.regenerated &&
            error == other.error
    }

    override fun hashCode(): Int {
        var result = masterKey?.contentHashCode() ?: 0
        result = 31 * result + regenerated.hashCode()
        result = 31 * result + (error?.hashCode() ?: 0)
        return result
    }
}

/**
 * Android Keystore 硬件封装的 32 字节 VPN 密库主密钥管理器。
 *
 * - 随机生成 32 字节（256-bit）主密钥，仅在内存中作为 ByteArray 传给 Go 核心；
 * - 磁盘文件（filesDir/data/vault_key.bin）仅存储 Keystore AES-256-GCM 封装后的 IV + 密文，
 *   严禁以明文形式落盘。
 */
class VaultKeyManager internal constructor(
    private val keyFile: File,
    private val cipher: VaultKeyCipher,
    private val secureRandom: SecureRandom = SecureRandom(),
) {
    constructor(context: Context) : this(
        keyFile = File(File(context.applicationContext.filesDir, "data"), VAULT_KEY_FILE_NAME),
        cipher = AndroidKeyStoreVaultCipher(),
    )

    /**
     * 获取或创建 32 字节 VPN 密库主密钥。
     * 若已有加密封装文件则使用 AndroidKeyStore 解封；首次启动时生成随机密钥并原子落盘密文。
     */
    @Synchronized
    fun getOrCreateMasterKey(): VaultKeyResult {
        if (keyFile.exists() && keyFile.length() > 0L) {
            val unwrapped = runCatching { unwrapExistingKey() }
            if (unwrapped.isSuccess) {
                return VaultKeyResult(masterKey = unwrapped.getOrThrow())
            }
            // Keystore 密钥失效或封装文件损坏：备份原文件后重建新密钥，保证应用仍可正常启动
            val decryptError = unwrapped.exceptionOrNull()?.message ?: "密库主密钥解封失败"
            backupUnreadableFile()
            return runCatching {
                cipher.resetKey()
                val fresh = generateAndPersistWrappedKey()
                VaultKeyResult(
                    masterKey = fresh,
                    regenerated = true,
                    error = "原密库主密钥不可用，已重新生成：$decryptError",
                )
            }.getOrElse { recreateErr ->
                VaultKeyResult(
                    masterKey = null,
                    error = "重建 Keystore 密库主密钥失败: ${recreateErr.message ?: recreateErr.javaClass.simpleName}",
                )
            }
        }

        return runCatching {
            val fresh = generateAndPersistWrappedKey()
            VaultKeyResult(masterKey = fresh)
        }.getOrElse { err ->
            VaultKeyResult(
                masterKey = null,
                error = "初始化 Keystore 密库主密钥失败: ${err.message ?: err.javaClass.simpleName}",
            )
        }
    }

    private fun unwrapExistingKey(): ByteArray {
        val raw = keyFile.readBytes()
        if (raw.size <= HEADER_PREFIX_SIZE) {
            throw IllegalArgumentException("密库密钥封装文件格式过短")
        }
        for (i in MAGIC.indices) {
            if (raw[i] != MAGIC[i]) {
                throw IllegalArgumentException("密库密钥封装文件头无效")
            }
        }
        val version = raw[MAGIC.size].toInt() and 0xFF
        if (version != FORMAT_VERSION) {
            throw IllegalArgumentException("不支持的密库密钥封装版本: $version")
        }
        val ivLen = raw[MAGIC.size + 1].toInt() and 0xFF
        if (ivLen <= 0 || HEADER_PREFIX_SIZE + ivLen >= raw.size) {
            throw IllegalArgumentException("密库密钥封装 IV 长度无效: $ivLen")
        }
        val iv = raw.copyOfRange(HEADER_PREFIX_SIZE, HEADER_PREFIX_SIZE + ivLen)
        val ciphertext = raw.copyOfRange(HEADER_PREFIX_SIZE + ivLen, raw.size)
        val plaintext = cipher.decrypt(iv, ciphertext)
        if (plaintext.size != MASTER_KEY_BYTES) {
            plaintext.fill(0)
            throw IllegalStateException("解封后的主密钥长度异常: ${plaintext.size}")
        }
        return plaintext
    }

    private fun generateAndPersistWrappedKey(): ByteArray {
        val masterKey = ByteArray(MASTER_KEY_BYTES)
        secureRandom.nextBytes(masterKey)
        val (iv, ciphertext) = cipher.encrypt(masterKey)
        require(iv.isNotEmpty() && iv.size <= 255) { "AES-GCM IV 长度异常: ${iv.size}" }

        val blob = ByteArray(HEADER_PREFIX_SIZE + iv.size + ciphertext.size)
        MAGIC.copyInto(blob, destinationOffset = 0)
        blob[MAGIC.size] = FORMAT_VERSION.toByte()
        blob[MAGIC.size + 1] = iv.size.toByte()
        iv.copyInto(blob, destinationOffset = HEADER_PREFIX_SIZE)
        ciphertext.copyInto(blob, destinationOffset = HEADER_PREFIX_SIZE + iv.size)

        writeAtomic(keyFile, blob)
        return masterKey
    }

    private fun backupUnreadableFile() {
        runCatching {
            if (keyFile.exists()) {
                val backup = File(
                    keyFile.parentFile,
                    "${keyFile.name}.corrupt-${System.currentTimeMillis()}",
                )
                if (!keyFile.renameTo(backup)) {
                    keyFile.delete()
                }
            }
        }
    }

    private fun writeAtomic(target: File, content: ByteArray) {
        val parent = target.parentFile
        if (parent != null && !parent.exists()) {
            parent.mkdirs()
        }
        val tmp = File(parent, "${target.name}.tmp")
        FileOutputStream(tmp).use { fos ->
            fos.write(content)
            fos.flush()
            runCatching { fos.fd.sync() }
        }
        if (target.exists() && !tmp.renameTo(target)) {
            target.writeBytes(content)
            tmp.delete()
        } else if (!target.exists() && !tmp.renameTo(target)) {
            target.writeBytes(content)
            tmp.delete()
        }
    }

    companion object {
        const val MASTER_KEY_BYTES = 32
        const val VAULT_KEY_FILE_NAME = "vault_key.bin"
        private val MAGIC = byteArrayOf('M'.code.toByte(), 'T'.code.toByte(), 'V'.code.toByte(), 'K'.code.toByte())
        private const val FORMAT_VERSION = 1
        private const val HEADER_PREFIX_SIZE = 6 // 4 bytes magic + 1 byte version + 1 byte ivLen
    }
}
