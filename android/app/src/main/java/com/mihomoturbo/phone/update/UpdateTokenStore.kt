package com.mihomoturbo.phone.update

import android.content.Context
import com.mihomoturbo.phone.core.AndroidKeyStoreVaultCipher
import com.mihomoturbo.phone.core.VaultKeyCipher
import java.io.File
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * 在线升级服务器访问令牌安全存储接口（便于 JVM 单元测试替换硬件 Keystore）。
 */
interface UpdateTokenRepository {
    fun hasToken(): Boolean
    fun readToken(): String?
    fun saveToken(token: String): Result<Unit>
    fun clearToken(): Result<Unit>
}

/**
 * 默认空实现（供不涉及令牌持久化的单元测试使用）。
 */
object NoOpUpdateTokenRepository : UpdateTokenRepository {
    override fun hasToken(): Boolean = false
    override fun readToken(): String? = null
    override fun saveToken(token: String): Result<Unit> = Result.success(Unit)
    override fun clearToken(): Result<Unit> = Result.success(Unit)
}

/**
 * 基于 Android Keystore（AES-256-GCM）的升级服务器访问令牌密文存储器。
 *
 * - 磁盘文件 `filesDir/data/update_token.bin` 仅保存头部标识 + IV + AES-GCM 密文与认证标签，严禁明文落盘；
 * - 复用 [VaultKeyCipher] 与 [AndroidKeyStoreVaultCipher] 原语，使用独立别名 `mihomoturbo_update_token_kek_v1`；
 * - 所有写入均经临时文件 `fsync` 后原子替换，读取后立即清零明文字节数组。
 */
class KeystoreUpdateTokenStore internal constructor(
    private val tokenFile: File,
    private val cipher: VaultKeyCipher,
) : UpdateTokenRepository {

    constructor(context: Context) : this(
        tokenFile = File(File(context.applicationContext.filesDir, "data"), UPDATE_TOKEN_FILE_NAME),
        cipher = AndroidKeyStoreVaultCipher(keyAlias = KEY_ALIAS),
    )

    @Synchronized
    override fun hasToken(): Boolean {
        return tokenFile.isFile && tokenFile.length() > HEADER_PREFIX_SIZE
    }

    @Synchronized
    override fun readToken(): String? {
        if (!tokenFile.isFile || tokenFile.length() <= HEADER_PREFIX_SIZE) {
            return null
        }
        return runCatching {
            val raw = tokenFile.readBytes()
            if (raw.size <= HEADER_PREFIX_SIZE) {
                return null
            }
            for (i in MAGIC.indices) {
                if (raw[i] != MAGIC[i]) {
                    return null
                }
            }
            val version = raw[MAGIC.size].toInt() and 0xFF
            if (version != FORMAT_VERSION) {
                return null
            }
            val ivLen = raw[MAGIC.size + 1].toInt() and 0xFF
            if (ivLen <= 0 || HEADER_PREFIX_SIZE + ivLen >= raw.size) {
                return null
            }
            val iv = raw.copyOfRange(HEADER_PREFIX_SIZE, HEADER_PREFIX_SIZE + ivLen)
            val ciphertext = raw.copyOfRange(HEADER_PREFIX_SIZE + ivLen, raw.size)
            val plaintext = cipher.decrypt(iv, ciphertext)
            try {
                String(plaintext, StandardCharsets.UTF_8).trim().ifEmpty { null }
            } finally {
                plaintext.fill(0)
            }
        }.getOrNull()
    }

    @Synchronized
    override fun saveToken(token: String): Result<Unit> {
        val trimmed = token.trim()
        if (trimmed.isEmpty()) {
            return clearToken()
        }
        val plainBytes = trimmed.toByteArray(StandardCharsets.UTF_8)
        return try {
            val (iv, ciphertext) = runCatching {
                cipher.encrypt(plainBytes)
            }.getOrElse {
                // 若硬件 Keystore 密钥因系统安全策略失效，重置专用封装键后重试一次
                cipher.resetKey()
                cipher.encrypt(plainBytes)
            }
            require(iv.isNotEmpty() && iv.size <= 255) { "AES-GCM IV 长度异常: ${iv.size}" }

            val blob = ByteArray(HEADER_PREFIX_SIZE + iv.size + ciphertext.size)
            MAGIC.copyInto(blob, destinationOffset = 0)
            blob[MAGIC.size] = FORMAT_VERSION.toByte()
            blob[MAGIC.size + 1] = iv.size.toByte()
            iv.copyInto(blob, destinationOffset = HEADER_PREFIX_SIZE)
            ciphertext.copyInto(blob, destinationOffset = HEADER_PREFIX_SIZE + iv.size)

            writeAtomic(tokenFile, blob)
            Result.success(Unit)
        } catch (t: Throwable) {
            Result.failure(IllegalStateException("加密保存升级访问令牌失败：${t.message ?: t.javaClass.simpleName}", t))
        } finally {
            plainBytes.fill(0)
        }
    }

    @Synchronized
    override fun clearToken(): Result<Unit> {
        return runCatching {
            val tmp = File(tokenFile.parentFile, "${tokenFile.name}.tmp")
            if (tmp.exists()) {
                tmp.delete()
            }
            if (tokenFile.exists() && !tokenFile.delete()) {
                throw IllegalStateException("无法删除已存储的升级访问令牌文件")
            }
            Unit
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
        val moved = runCatching {
            Files.move(
                tmp.toPath(),
                target.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE,
            )
            true
        }.getOrElse {
            runCatching {
                Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
                true
            }.getOrDefault(false)
        }
        if (!moved && !tmp.renameTo(target)) {
            target.writeBytes(content)
            tmp.delete()
        }
    }

    companion object {
        const val KEY_ALIAS = "mihomoturbo_update_token_kek_v1"
        const val UPDATE_TOKEN_FILE_NAME = "update_token.bin"
        private val MAGIC = byteArrayOf('M'.code.toByte(), 'T'.code.toByte(), 'U'.code.toByte(), 'T'.code.toByte())
        private const val FORMAT_VERSION = 1
        private const val HEADER_PREFIX_SIZE = 6 // 4 bytes magic + 1 byte version + 1 byte ivLen
    }
}
