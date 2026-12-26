// Version: V2.6.8-heynote
package dev.dettmer.simplenotes.security

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import dev.dettmer.simplenotes.models.Note
import dev.dettmer.simplenotes.models.NoteType
import dev.dettmer.simplenotes.utils.Logger
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.MessageDigest
import java.security.ProviderException
import java.security.SecureRandom
import java.util.Arrays
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * 私密笔记加解密结果：显式区分成功与失败原因，避免解密异常直接导致应用崩溃。
 */
sealed interface CipherResult {
    data class Success(val value: String) : CipherResult

    data class Error(
        val reason: CipherErrorReason,
        val message: String,
        val cause: Throwable? = null
    ) : CipherResult

    val isSuccess: Boolean
        get() = this is Success

    fun getOrNull(): String? = (this as? Success)?.value
}

enum class CipherErrorReason {
    /** Android Keystore 不可用或密钥生成/读取失败。 */
    KEYSTORE_UNAVAILABLE,

    /** 解密时未找到主密钥（例如更换设备或清除密钥后读取旧密文）。 */
    KEY_NOT_FOUND,

    /** 密文为空、Base64 非法、长度不足或版本头不支持。 */
    INVALID_FORMAT,

    /** GCM 认证标签校验失败（密钥不匹配或密文被篡改/损坏）。 */
    AUTHENTICATION_FAILED,

    /** 其他加解密异常。 */
    CRYPTO_ERROR
}

/**
 * 轻量级私密笔记加解密工具类（AES-256-GCM + Android Keystore）。
 *
 * 兼容性说明（minSdk 24，覆盖小米 MIX2S 至荣耀 Magic9）：
 * - 使用 API 23+ 标准 `KeyGenParameterSpec` 与 `android.util.Base64`（不依赖 API 26+ `java.util.Base64`）。
 * - 不强制启用 API 28+ StrongBox，避免部分国产机型 TEE/StrongBox 实现差异导致异常或卡顿。
 * - 密钥本身不绑定生物识别失效策略，防止更换系统指纹/面容后密钥永久作废；访问鉴权由上层私密区锁控制。
 *
 * 密文二进制格式（Base64 NO_WRAP 编码后输出）：
 * `[1 byte 版本号 = 0x01] || [12 bytes GCM IV] || [GCM 密文 + 16 bytes AuthTag]`
 */
class PrivateNoteCipher internal constructor(
    private val keyProvider: (createIfMissing: Boolean) -> SecretKey?,
    private val keyExistsCheck: () -> Boolean,
    private val keyDeleteAction: () -> Boolean,
    private val base64Encoder: (ByteArray) -> String = { Base64.encodeToString(it, Base64.NO_WRAP) },
    private val base64Decoder: (String) -> ByteArray = { Base64.decode(it, Base64.DEFAULT) }
) {
    constructor(keyAlias: String = DEFAULT_KEY_ALIAS) : this(
        keyProvider = { create -> getOrCreateAndroidKeyStoreKey(keyAlias, create) },
        keyExistsCheck = { hasAndroidKeyStoreKey(keyAlias) },
        keyDeleteAction = { deleteAndroidKeyStoreKey(keyAlias) }
    )

    /**
     * 使用 AES-256-GCM 加密明文字符串，成功时返回单行 Base64 密文。
     */
    @Suppress("TooGenericExceptionCaught")
    fun encrypt(plaintext: String): CipherResult {
        val key = try {
            keyProvider(true)
        } catch (e: Exception) {
            Logger.e(TAG, "Failed to obtain master key for encryption", e)
            return CipherResult.Error(
                reason = CipherErrorReason.KEYSTORE_UNAVAILABLE,
                message = "无法访问 Android Keystore 主密钥: ${e.message ?: e.javaClass.simpleName}",
                cause = e
            )
        } ?: return CipherResult.Error(
            reason = CipherErrorReason.KEYSTORE_UNAVAILABLE,
            message = "无法生成或获取私密笔记主密钥"
        )

        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key)
            val iv = cipher.iv
            if (iv == null || iv.size != GCM_IV_BYTES) {
                return CipherResult.Error(
                    reason = CipherErrorReason.CRYPTO_ERROR,
                    message = "生成的 GCM IV 长度异常: ${iv?.size ?: 0}"
                )
            }
            val encryptedBytes = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
            val payload = ByteArray(1 + GCM_IV_BYTES + encryptedBytes.size)
            payload[0] = FORMAT_VERSION_V1
            System.arraycopy(iv, 0, payload, 1, GCM_IV_BYTES)
            System.arraycopy(encryptedBytes, 0, payload, 1 + GCM_IV_BYTES, encryptedBytes.size)
            CipherResult.Success(base64Encoder(payload))
        } catch (e: GeneralSecurityException) {
            Logger.e(TAG, "Encryption failed", e)
            CipherResult.Error(
                reason = CipherErrorReason.CRYPTO_ERROR,
                message = "私密内容加密失败: ${e.message ?: e.javaClass.simpleName}",
                cause = e
            )
        } catch (e: ProviderException) {
            Logger.e(TAG, "Keystore provider error during encryption", e)
            CipherResult.Error(
                reason = CipherErrorReason.KEYSTORE_UNAVAILABLE,
                message = "Keystore 加密提供程序异常: ${e.message ?: e.javaClass.simpleName}",
                cause = e
            )
        } catch (e: Exception) {
            Logger.e(TAG, "Unexpected error during encryption", e)
            CipherResult.Error(
                reason = CipherErrorReason.CRYPTO_ERROR,
                message = "加密发生未知异常: ${e.message ?: e.javaClass.simpleName}",
                cause = e
            )
        }
    }

    /**
     * 解密由 [encrypt] 生成的 Base64 密文字符串；任何格式、密钥或校验异常均安全返回 [CipherResult.Error]。
     */
    @Suppress("TooGenericExceptionCaught", "ReturnCount")
    fun decrypt(ciphertextBase64: String): CipherResult {
        val trimmed = ciphertextBase64.trim()
        if (trimmed.isEmpty()) {
            return CipherResult.Error(
                reason = CipherErrorReason.INVALID_FORMAT,
                message = "密文为空，无法解密"
            )
        }

        val payload = try {
            base64Decoder(trimmed)
        } catch (e: IllegalArgumentException) {
            return CipherResult.Error(
                reason = CipherErrorReason.INVALID_FORMAT,
                message = "密文 Base64 编码格式无效",
                cause = e
            )
        }

        if (payload.size < MIN_PAYLOAD_BYTES) {
            return CipherResult.Error(
                reason = CipherErrorReason.INVALID_FORMAT,
                message = "密文长度不足（实际 ${payload.size} 字节，至少需要 $MIN_PAYLOAD_BYTES 字节）"
            )
        }

        val version = payload[0]
        if (version != FORMAT_VERSION_V1) {
            return CipherResult.Error(
                reason = CipherErrorReason.INVALID_FORMAT,
                message = "不支持的密文格式版本: $version"
            )
        }

        val key = try {
            keyProvider(false)
        } catch (e: Exception) {
            Logger.e(TAG, "Failed to access master key for decryption", e)
            return CipherResult.Error(
                reason = CipherErrorReason.KEYSTORE_UNAVAILABLE,
                message = "无法访问 Android Keystore 主密钥: ${e.message ?: e.javaClass.simpleName}",
                cause = e
            )
        } ?: return CipherResult.Error(
            reason = CipherErrorReason.KEY_NOT_FOUND,
            message = "未找到对应的私密笔记主密钥，可能来自其他设备或密钥已重置"
        )

        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            val spec = GCMParameterSpec(GCM_TAG_BITS, payload, 1, GCM_IV_BYTES)
            cipher.init(Cipher.DECRYPT_MODE, key, spec)
            val plainBytes = cipher.doFinal(payload, 1 + GCM_IV_BYTES, payload.size - 1 - GCM_IV_BYTES)
            CipherResult.Success(String(plainBytes, Charsets.UTF_8))
        } catch (e: AEADBadTagException) {
            Logger.w(TAG, "GCM authentication failed during decryption")
            CipherResult.Error(
                reason = CipherErrorReason.AUTHENTICATION_FAILED,
                message = "密文校验失败：主密钥不匹配或密文已损坏",
                cause = e
            )
        } catch (e: GeneralSecurityException) {
            Logger.w(TAG, "Decryption failed: ${e.message}")
            CipherResult.Error(
                reason = CipherErrorReason.CRYPTO_ERROR,
                message = "私密内容解密失败: ${e.message ?: e.javaClass.simpleName}",
                cause = e
            )
        } catch (e: ProviderException) {
            Logger.e(TAG, "Keystore provider error during decryption", e)
            CipherResult.Error(
                reason = CipherErrorReason.KEYSTORE_UNAVAILABLE,
                message = "Keystore 解密提供程序异常: ${e.message ?: e.javaClass.simpleName}",
                cause = e
            )
        } catch (e: Exception) {
            Logger.e(TAG, "Unexpected error during decryption", e)
            CipherResult.Error(
                reason = CipherErrorReason.CRYPTO_ERROR,
                message = "解密发生未知异常: ${e.message ?: e.javaClass.simpleName}",
                cause = e
            )
        }
    }

    /** 检查当前 Android Keystore 中是否已存在私密笔记主密钥。 */
    fun hasMasterKey(): Boolean = keyExistsCheck()

    /** 删除当前主密钥（仅在重置私密区等明确场景下调用）。 */
    fun deleteMasterKey(): Boolean = keyDeleteAction()

    /**
     * 私密笔记读取解密结果。
     * 未解锁或解密失败时保留原始 `ENC_V1:` 密文占位，避免泄露明文或误覆盖真实密文。
     */
    data class DecryptedNoteResult(
        val note: Note,
        val decryptionError: CipherResult.Error? = null
    )

    companion object {
        private const val TAG = "PrivateNoteCipher"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val AES_KEY_BITS = 256
        private const val GCM_IV_BYTES = 12
        private const val GCM_TAG_BITS = 128
        private const val GCM_TAG_BYTES = 16
        private const val FORMAT_VERSION_V1: Byte = 0x01
        private const val FORMAT_VERSION_V2: Byte = 0x02
        private const val MIN_PAYLOAD_BYTES = 1 + GCM_IV_BYTES + GCM_TAG_BYTES
        internal const val V2_SALT_BYTES = 16
        internal const val V2_KEY_BYTES = 32
        internal const val V2_PBKDF2_ITERATIONS = 100_000
        private const val MIN_V2_PAYLOAD_BYTES = 1 + V2_SALT_BYTES + GCM_IV_BYTES + GCM_TAG_BYTES

        const val DEFAULT_KEY_ALIAS = "heihei_private_note_master_key"
        const val ENCRYPTED_PREFIX = "ENC_V1:"
        const val ENCRYPTED_PREFIX_V1 = "ENC_V1:"
        const val ENCRYPTED_PREFIX_V2 = "ENC_V2:"

        private val keyLock = Any()
        private val secureRandom = SecureRandom()
        private val defaultInstance: PrivateNoteCipher by lazy { PrivateNoteCipher(DEFAULT_KEY_ALIAS) }

        // V2.6.8-heynote: 会话级内存缓存（仅在私密空间已解锁期间有效，lock() 时立即清零销毁）
        private val derivedKeyCache = ConcurrentHashMap<String, ByteArray>()
        private val plaintextCache = ConcurrentHashMap<String, String>()

        /** V2.6.8-heynote: 清零并销毁所有会话级派生密钥与解密明文缓存。 */
        fun clearSessionCaches() {
            val iter = derivedKeyCache.entries.iterator()
            while (iter.hasNext()) {
                val entry = iter.next()
                Arrays.fill(entry.value, 0)
                iter.remove()
            }
            plaintextCache.clear()
        }

        private fun passwordDigestKey(passwordUtf8: ByteArray): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(passwordUtf8)
            return Base64.encodeToString(digest, Base64.NO_WRAP)
        }

        private fun deriveV2KeyBytes(
            passwordUtf8: ByteArray,
            salt: ByteArray,
            iterations: Int = V2_PBKDF2_ITERATIONS,
            keyLengthBytes: Int = V2_KEY_BYTES,
            useCache: Boolean = true
        ): ByteArray {
            val cacheKey = if (useCache) {
                "${passwordDigestKey(passwordUtf8)}:${Base64.encodeToString(salt, Base64.NO_WRAP)}:$iterations:$keyLengthBytes"
            } else {
                null
            }
            if (cacheKey != null) {
                derivedKeyCache[cacheKey]?.let { return it.copyOf() }
            }

            // V2.6.8-heynote: API 26+ 且纯 ASCII 密码优先走原生 SecretKeyFactory（Conscrypt C 实现），
            // 与 Web Crypto API 100% 字节级一致且显著快于纯 Kotlin 循环；其余情况自动回退 RFC 2898 实现。
            val isAscii = passwordUtf8.all { it >= 0 }
            val derived = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && isAscii) {
                val chars = CharArray(passwordUtf8.size) { passwordUtf8[it].toInt().toChar() }
                try {
                    val spec = PBEKeySpec(chars, salt, iterations, keyLengthBytes * 8)
                    val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                    val encoded = factory.generateSecret(spec).encoded
                    spec.clearPassword()
                    encoded
                } catch (e: Exception) {
                    Logger.w(TAG, "SecretKeyFactory PBKDF2 unavailable, falling back to Kotlin impl: ${e.message}")
                    pbkdf2HmacSha256(passwordUtf8, salt, iterations, keyLengthBytes)
                } finally {
                    Arrays.fill(chars, '\u0000')
                }
            } else {
                pbkdf2HmacSha256(passwordUtf8, salt, iterations, keyLengthBytes)
            }

            if (cacheKey != null && PrivateSpaceLock.isUnlocked.value) {
                derivedKeyCache.putIfAbsent(cacheKey, derived.copyOf())
            }
            return derived
        }

        fun encrypt(plaintext: String): CipherResult = defaultInstance.encrypt(plaintext)

        fun decrypt(ciphertextBase64: String): CipherResult = defaultInstance.decrypt(ciphertextBase64)

        fun hasMasterKey(): Boolean = defaultInstance.hasMasterKey()

        fun deleteMasterKey(): Boolean = defaultInstance.deleteMasterKey()

        fun isV1EncryptedPayload(text: String): Boolean = text.startsWith(ENCRYPTED_PREFIX_V1)

        fun isV2EncryptedPayload(text: String): Boolean = text.startsWith(ENCRYPTED_PREFIX_V2)

        fun isEncryptedPayload(text: String): Boolean =
            isV1EncryptedPayload(text) || isV2EncryptedPayload(text)

        /**
         * 标准 RFC 2898 PBKDF2-HMAC-SHA256 密钥派生（直接使用 UTF-8 密码字节流），
         * 兼容 Android API 24+ 并与浏览器 Web Crypto API `PBKDF2` + `SHA-256` 100% 字节级互通。
         */
        internal fun pbkdf2HmacSha256(
            passwordUtf8: ByteArray,
            salt: ByteArray,
            iterations: Int = V2_PBKDF2_ITERATIONS,
            keyLengthBytes: Int = V2_KEY_BYTES
        ): ByteArray {
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(passwordUtf8, "HmacSHA256"))
            val hLen = mac.macLength
            val blockCount = (keyLengthBytes + hLen - 1) / hLen
            val output = ByteArray(blockCount * hLen)
            val saltBlock = ByteArray(salt.size + 4)
            System.arraycopy(salt, 0, saltBlock, 0, salt.size)

            for (blockIndex in 1..blockCount) {
                saltBlock[salt.size] = (blockIndex ushr 24).toByte()
                saltBlock[salt.size + 1] = (blockIndex ushr 16).toByte()
                saltBlock[salt.size + 2] = (blockIndex ushr 8).toByte()
                saltBlock[salt.size + 3] = blockIndex.toByte()

                var u = mac.doFinal(saltBlock)
                val t = u.copyOf()
                for (iter in 1 until iterations) {
                    u = mac.doFinal(u)
                    for (j in t.indices) {
                        t[j] = (t[j].toInt() xor u[j].toInt()).toByte()
                    }
                }
                System.arraycopy(t, 0, output, (blockIndex - 1) * hLen, hLen)
            }
            return output.copyOf(keyLengthBytes)
        }

        /**
         * V2.2.0-heynote 跨端加密（AES-256-GCM + PBKDF2-HMAC-SHA256 100,000 次）：
         * 二进制布局：`[0x02] || [16B Salt] || [12B IV] || [AES-256-GCM 密文 + 16B AuthTag]`
         */
        @Suppress("TooGenericExceptionCaught")
        fun encryptV2(plaintext: String, passwordUtf8: ByteArray): CipherResult {
            val salt = ByteArray(V2_SALT_BYTES).also { secureRandom.nextBytes(it) }
            val iv = ByteArray(GCM_IV_BYTES).also { secureRandom.nextBytes(it) }
            var derivedKeyBytes: ByteArray? = null
            return try {
                derivedKeyBytes = pbkdf2HmacSha256(passwordUtf8, salt, V2_PBKDF2_ITERATIONS, V2_KEY_BYTES)
                val keySpec = SecretKeySpec(derivedKeyBytes, "AES")
                val cipher = Cipher.getInstance(TRANSFORMATION)
                cipher.init(Cipher.ENCRYPT_MODE, keySpec, GCMParameterSpec(GCM_TAG_BITS, iv))
                val encryptedBytes = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))

                val payload = ByteArray(1 + V2_SALT_BYTES + GCM_IV_BYTES + encryptedBytes.size)
                payload[0] = FORMAT_VERSION_V2
                System.arraycopy(salt, 0, payload, 1, V2_SALT_BYTES)
                System.arraycopy(iv, 0, payload, 1 + V2_SALT_BYTES, GCM_IV_BYTES)
                System.arraycopy(encryptedBytes, 0, payload, 1 + V2_SALT_BYTES + GCM_IV_BYTES, encryptedBytes.size)
                CipherResult.Success(Base64.encodeToString(payload, Base64.NO_WRAP))
            } catch (e: GeneralSecurityException) {
                Logger.e(TAG, "V2 encryption failed", e)
                CipherResult.Error(
                    reason = CipherErrorReason.CRYPTO_ERROR,
                    message = "跨端私密内容加密失败: ${e.message ?: e.javaClass.simpleName}",
                    cause = e
                )
            } catch (e: Exception) {
                Logger.e(TAG, "Unexpected error during V2 encryption", e)
                CipherResult.Error(
                    reason = CipherErrorReason.CRYPTO_ERROR,
                    message = "跨端加密发生未知异常: ${e.message ?: e.javaClass.simpleName}",
                    cause = e
                )
            } finally {
                derivedKeyBytes?.let { Arrays.fill(it, 0) }
            }
        }

        /**
         * V2.2.0-heynote 跨端解密（兼容浏览器 Web Crypto API 生成的 ENC_V2 密文）。
         */
        @Suppress("TooGenericExceptionCaught", "ReturnCount")
        fun decryptV2(ciphertextBase64: String, passwordUtf8: ByteArray): CipherResult {
            val trimmed = ciphertextBase64.trim()
            if (trimmed.isEmpty()) {
                return CipherResult.Error(
                    reason = CipherErrorReason.INVALID_FORMAT,
                    message = "密文为空，无法解密"
                )
            }
            // V2.6.8-heynote: 会话级明文缓存命中时直接返回，避免列表刷新重复执行 100,000 次 PBKDF2
            if (PrivateSpaceLock.isUnlocked.value) {
                plaintextCache[trimmed]?.let { return CipherResult.Success(it) }
            }
            val payload = try {
                Base64.decode(trimmed, Base64.DEFAULT)
            } catch (e: IllegalArgumentException) {
                return CipherResult.Error(
                    reason = CipherErrorReason.INVALID_FORMAT,
                    message = "ENC_V2 密文 Base64 编码格式无效",
                    cause = e
                )
            }
            if (payload.size < MIN_V2_PAYLOAD_BYTES) {
                return CipherResult.Error(
                    reason = CipherErrorReason.INVALID_FORMAT,
                    message = "ENC_V2 密文长度不足（实际 ${payload.size} 字节，至少需要 $MIN_V2_PAYLOAD_BYTES 字节）"
                )
            }
            if (payload[0] != FORMAT_VERSION_V2) {
                return CipherResult.Error(
                    reason = CipherErrorReason.INVALID_FORMAT,
                    message = "不支持的 ENC_V2 格式版本: ${payload[0]}"
                )
            }

            val salt = payload.copyOfRange(1, 1 + V2_SALT_BYTES)
            val ivOffset = 1 + V2_SALT_BYTES
            val ctOffset = ivOffset + GCM_IV_BYTES
            var derivedKeyBytes: ByteArray? = null
            return try {
                derivedKeyBytes = deriveV2KeyBytes(
                    passwordUtf8 = passwordUtf8,
                    salt = salt,
                    iterations = V2_PBKDF2_ITERATIONS,
                    keyLengthBytes = V2_KEY_BYTES,
                    useCache = PrivateSpaceLock.isUnlocked.value
                )
                val keySpec = SecretKeySpec(derivedKeyBytes, "AES")
                val cipher = Cipher.getInstance(TRANSFORMATION)
                cipher.init(Cipher.DECRYPT_MODE, keySpec, GCMParameterSpec(GCM_TAG_BITS, payload, ivOffset, GCM_IV_BYTES))
                val plainBytes = cipher.doFinal(payload, ctOffset, payload.size - ctOffset)
                val decoded = String(plainBytes, Charsets.UTF_8)
                if (decoded.indexOf('\uFFFD') >= 0) {
                    Logger.w(TAG, "V2 decrypted text contains UTF-8 replacement char (\\uFFFD) — aborting")
                    return CipherResult.Error(
                        reason = CipherErrorReason.AUTHENTICATION_FAILED,
                        message = "解密结果包含非法 UTF-8 字符，请检查跨端主密码"
                    )
                }
                if (PrivateSpaceLock.isUnlocked.value) {
                    plaintextCache[trimmed] = decoded
                }
                CipherResult.Success(decoded)
            } catch (e: AEADBadTagException) {
                Logger.w(TAG, "V2 GCM authentication failed during decryption")
                CipherResult.Error(
                    reason = CipherErrorReason.AUTHENTICATION_FAILED,
                    message = "跨端主密码不匹配或 ENC_V2 密文已损坏",
                    cause = e
                )
            } catch (e: GeneralSecurityException) {
                Logger.w(TAG, "V2 decryption failed: ${e.message}")
                CipherResult.Error(
                    reason = CipherErrorReason.CRYPTO_ERROR,
                    message = "跨端私密内容解密失败: ${e.message ?: e.javaClass.simpleName}",
                    cause = e
                )
            } catch (e: Exception) {
                Logger.e(TAG, "Unexpected error during V2 decryption", e)
                CipherResult.Error(
                    reason = CipherErrorReason.CRYPTO_ERROR,
                    message = "跨端解密发生未知异常: ${e.message ?: e.javaClass.simpleName}",
                    cause = e
                )
            } finally {
                derivedKeyBytes?.let { Arrays.fill(it, 0) }
            }
        }

        /**
         * V2.4.0-heynote: 纯密码派生加密入口（彻底禁止回退到绑定硬件 Keystore 的 ENC_V1）：
         * - 空字符串或已带有 `ENC_V1:` / `ENC_V2:` 前缀的密文原样返回（幂等）；
         * - 落盘前执行 UTF-8 合法性检查（禁止包含 `\uFFFD` 乱码替换符）；
         * - 一律使用用户跨端主密码通过 PBKDF2-HMAC-SHA256 + 随机 Salt/IV 加密为自包含 `ENC_V2:`；
         *   若尚未设置或未解锁跨端主密码，明确报错返回 [CipherResult.Error]，绝不静默回退 `ENC_V1:`。
         */
        fun encryptWithPrefix(plaintext: String): CipherResult {
            if (plaintext.isEmpty() || isEncryptedPayload(plaintext)) {
                return CipherResult.Success(plaintext)
            }
            if (plaintext.indexOf('\uFFFD') >= 0) {
                return CipherResult.Error(
                    reason = CipherErrorReason.INVALID_FORMAT,
                    message = "明文包含非法 UTF-8 乱码字符，已阻止加密写入"
                )
            }
            if (!PrivateMasterPasswordStore.isConfigured()) {
                return CipherResult.Error(
                    reason = CipherErrorReason.KEY_NOT_FOUND,
                    message = "请先在「安全设置」中设置跨端私密主密码（ENC_V2），再加密私密笔记"
                )
            }
            val pwdBytes = PrivateMasterPasswordStore.getSessionPasswordBytes()
                ?: return CipherResult.Error(
                    reason = CipherErrorReason.KEY_NOT_FOUND,
                    message = "跨端私密空间尚未解锁，无法使用 ENC_V2 加密"
                )
            return try {
                when (val result = encryptV2(plaintext, pwdBytes)) {
                    is CipherResult.Success -> CipherResult.Success(ENCRYPTED_PREFIX_V2 + result.value)
                    is CipherResult.Error -> result
                }
            } finally {
                Arrays.fill(pwdBytes, 0)
            }
        }

        /**
         * 双版本自动识别解密：
         * - `ENC_V2:` → 跨端主密码 PBKDF2-HMAC-SHA256 + AES-256-GCM 解密；
         * - `ENC_V1:` → 原有 Android Keystore AES-256-GCM 解密；
         * - 无前缀的历史/未加密文本原样透传。
         */
        fun decryptWithPrefix(stored: String): CipherResult {
            if (stored.isEmpty()) return CipherResult.Success(stored)
            if (isV2EncryptedPayload(stored)) {
                val pwdBytes = PrivateMasterPasswordStore.getSessionPasswordBytes()
                    ?: return CipherResult.Error(
                        reason = CipherErrorReason.KEY_NOT_FOUND,
                        message = "请先通过跨端私密主密码解锁后再查看此笔记"
                    )
                return try {
                    decryptV2(stored.removePrefix(ENCRYPTED_PREFIX_V2), pwdBytes)
                } finally {
                    Arrays.fill(pwdBytes, 0)
                }
            }
            if (isV1EncryptedPayload(stored)) {
                return decrypt(stored.removePrefix(ENCRYPTED_PREFIX_V1))
            }
            return CipherResult.Success(stored)
        }

        /** 判断私密笔记当前磁盘形态是否仍包含旧版 `ENC_V1:` 密文。 */
        fun noteHasV1Ciphertext(note: Note): Boolean {
            if (!note.isPrivate) return false
            if (isV1EncryptedPayload(note.content)) return true
            return note.checklistItems?.any { isV1EncryptedPayload(it.text) } == true
        }

        /**
         * 使用指定跨端主密码字节流，将已解密或明文形态的私密笔记强制加密为 `ENC_V2:`。
         */
        @Throws(IOException::class)
        fun encryptNoteWithV2Password(note: Note, passwordUtf8: ByteArray): Note {
            if (!note.isPrivate) return note
            val encryptedContent = encryptRequiredV2(note.content, passwordUtf8)
            val encryptedItems = if (note.noteType == NoteType.CHECKLIST && note.checklistItems != null) {
                note.checklistItems.map { item ->
                    if (item.text.isEmpty()) {
                        item
                    } else {
                        item.copy(text = encryptRequiredV2(item.text, passwordUtf8))
                    }
                }
            } else {
                note.checklistItems
            }
            return note.copy(content = encryptedContent, checklistItems = encryptedItems)
        }

        @Throws(IOException::class)
        private fun encryptRequiredV2(text: String, passwordUtf8: ByteArray): String {
            if (text.isEmpty()) return text
            return when (val res = encryptV2(text, passwordUtf8)) {
                is CipherResult.Success -> ENCRYPTED_PREFIX_V2 + res.value
                is CipherResult.Error -> throw IOException(res.message, res.cause)
            }
        }

        /**
         * 在持久化或导出前对私密笔记执行 AES-256-GCM 加密。
         * 加密失败时抛出 [IOException]，严禁静默落盘明文。
         */
        @Throws(IOException::class)
        fun encryptNote(note: Note): Note {
            if (!note.isPrivate) return note
            val encryptedContent = encryptRequired(note.content)
            val encryptedItems = if (note.noteType == NoteType.CHECKLIST && note.checklistItems != null) {
                note.checklistItems.map { item ->
                    if (item.text.isEmpty() || isEncryptedPayload(item.text)) {
                        item
                    } else {
                        item.copy(text = encryptRequired(item.text))
                    }
                }
            } else {
                note.checklistItems
            }
            return note.copy(content = encryptedContent, checklistItems = encryptedItems)
        }

        fun decryptNoteForDisplay(note: Note, isUnlocked: Boolean): DecryptedNoteResult {
            if (!note.isPrivate || !isUnlocked) {
                return DecryptedNoteResult(note = note, decryptionError = null)
            }

            var firstError: CipherResult.Error? = null
            val decryptedContent = if (isEncryptedPayload(note.content)) {
                when (val res = decryptWithPrefix(note.content)) {
                    is CipherResult.Success -> res.value
                    is CipherResult.Error -> {
                        firstError = res
                        note.content
                    }
                }
            } else {
                note.content
            }

            val decryptedItems = if (note.noteType == NoteType.CHECKLIST && note.checklistItems != null) {
                note.checklistItems.map { item ->
                    if (isEncryptedPayload(item.text)) {
                        when (val res = decryptWithPrefix(item.text)) {
                            is CipherResult.Success -> item.copy(text = res.value)
                            is CipherResult.Error -> {
                                if (firstError == null) firstError = res
                                item
                            }
                        }
                    } else {
                        item
                    }
                }
            } else {
                note.checklistItems
            }

            return DecryptedNoteResult(
                note = note.copy(content = decryptedContent, checklistItems = decryptedItems),
                decryptionError = firstError
            )
        }

        @Throws(IOException::class)
        private fun encryptRequired(text: String): String {
            if (text.isEmpty() || isEncryptedPayload(text)) return text
            return when (val res = encryptWithPrefix(text)) {
                is CipherResult.Success -> res.value
                is CipherResult.Error -> throw IOException(res.message, res.cause)
            }
        }

        private fun getOrCreateAndroidKeyStoreKey(alias: String, createIfMissing: Boolean): SecretKey? =
            synchronized(keyLock) {
                val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
                val existing = keyStore.getKey(alias, null) as? SecretKey
                when {
                    existing != null -> existing
                    !createIfMissing -> null
                    else -> {
                        val spec = KeyGenParameterSpec.Builder(
                            alias,
                            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
                        )
                            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                            .setKeySize(AES_KEY_BITS)
                            .setRandomizedEncryptionRequired(true)
                            .build()
                        KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE).run {
                            init(spec)
                            generateKey()
                        }
                    }
                }
            }

        @Suppress("TooGenericExceptionCaught")
        private fun hasAndroidKeyStoreKey(alias: String): Boolean = synchronized(keyLock) {
            try {
                val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
                keyStore.containsAlias(alias)
            } catch (e: Exception) {
                Logger.w(TAG, "Failed to check keystore alias '$alias': ${e.message}")
                false
            }
        }

        @Suppress("TooGenericExceptionCaught")
        private fun deleteAndroidKeyStoreKey(alias: String): Boolean = synchronized(keyLock) {
            try {
                val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
                if (keyStore.containsAlias(alias)) {
                    keyStore.deleteEntry(alias)
                }
                true
            } catch (e: Exception) {
                Logger.w(TAG, "Failed to delete keystore alias '$alias': ${e.message}")
                false
            }
        }
    }
}
// Version: V2.6.8-heynote
