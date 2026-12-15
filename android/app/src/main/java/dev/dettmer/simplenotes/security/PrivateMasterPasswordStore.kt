// Version: V2.2.0-heynote
package dev.dettmer.simplenotes.security

import android.content.Context
import android.util.Base64
import androidx.core.content.edit
import dev.dettmer.simplenotes.utils.Logger
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Arrays

/**
 * 跨端私密空间主密码安全存储与会话管理器（V2.2.0-heynote）。
 *
 * 设计要点：
 * 1. 主密码校验摘要：使用独立 16 字节随机 Salt + PBKDF2-HMAC-SHA256（100,000 次）计算校验哈希，
 *    绝不以明文形式存储主密码。输入错误密码时立即可判定失败，绝不用错误密钥静默尝试解密。
 * 2. 指纹/生物识别便捷解锁：主密码经本地 Android Keystore（[PrivateNoteCipher.encrypt]）安全封装后
 *    存放在独立 SharedPreferences 中；指纹解锁成功后自动解封到当前应用会话内存，切后台上锁时立即清零。
 * 3. 会话内存仅保存 `ByteArray`（UTF-8 编码），锁定或退出时执行 `Arrays.fill(bytes, 0)` 清零。
 */
object PrivateMasterPasswordStore {
    private const val TAG = "PrivateMasterPasswordStore"
    private const val PREFS_NAME = "heihei_private_master_pwd"
    private const val KEY_VERIFY_SALT = "verify_salt_b64"
    private const val KEY_VERIFY_HASH = "verify_hash_b64"
    private const val KEY_WRAPPED_PASSWORD = "wrapped_password_v1"

    private const val VERIFY_SALT_BYTES = 16
    private const val VERIFY_HASH_BYTES = 32

    private val lock = Any()
    private val secureRandom = SecureRandom()

    @Volatile
    private var appContext: Context? = null

    private var sessionPasswordUtf8: ByteArray? = null

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    private fun prefs(context: Context? = appContext) =
        (context ?: appContext)?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** 是否已设置跨端私密空间主密码。 */
    fun isConfigured(context: Context? = appContext): Boolean {
        val p = prefs(context) ?: return false
        return !p.getString(KEY_VERIFY_SALT, null).isNullOrBlank() &&
            !p.getString(KEY_VERIFY_HASH, null).isNullOrBlank()
    }

    /** 当前应用会话内存中是否已持有已验证的跨端主密码。 */
    fun hasSessionPassword(): Boolean = synchronized(lock) {
        sessionPasswordUtf8 != null
    }

    /** 获取当前会话中跨端主密码的 UTF-8 字节副本；未解锁返回 null。 */
    fun getSessionPasswordBytes(): ByteArray? = synchronized(lock) {
        sessionPasswordUtf8?.copyOf()
    }

    /** 校验输入密码是否与已保存的主密码哈希一致（常量时间比较）。 */
    fun verifyPassword(password: String, context: Context? = appContext): Boolean {
        val p = prefs(context) ?: return false
        val saltB64 = p.getString(KEY_VERIFY_SALT, null) ?: return false
        val hashB64 = p.getString(KEY_VERIFY_HASH, null) ?: return false
        if (password.isEmpty()) return false
        return try {
            val salt = Base64.decode(saltB64, Base64.DEFAULT)
            val expectedHash = Base64.decode(hashB64, Base64.DEFAULT)
            val pwdBytes = password.toByteArray(Charsets.UTF_8)
            try {
                val actualHash = PrivateNoteCipher.pbkdf2HmacSha256(
                    passwordUtf8 = pwdBytes,
                    salt = salt,
                    iterations = PrivateNoteCipher.V2_PBKDF2_ITERATIONS,
                    keyLengthBytes = VERIFY_HASH_BYTES
                )
                MessageDigest.isEqual(expectedHash, actualHash)
            } finally {
                Arrays.fill(pwdBytes, 0)
            }
        } catch (e: Exception) {
            Logger.w(TAG, "Failed to verify master password: ${e.message}")
            false
        }
    }

    /**
     * 校验主密码并写入会话内存；若本地尚未有 Keystore 封装副本则自动补写，便于后续指纹免输解锁。
     */
    fun unlockWithPassword(password: String, context: Context? = appContext): Boolean {
        if (!verifyPassword(password, context)) return false
        val pwdBytes = password.toByteArray(Charsets.UTF_8)
        setSessionPasswordBytes(pwdBytes)
        // 确保 Keystore 封装副本可用，支持后续生物识别快捷解锁
        val p = prefs(context)
        if (p != null && p.getString(KEY_WRAPPED_PASSWORD, null).isNullOrBlank()) {
            wrapPasswordToPrefs(password, p)
        }
        return true
    }

    /**
     * 通过 Android Keystore 解封本地封装的主密码到会话内存（供指纹/生物识别解锁成功后调用）。
     * @return true 表示成功解封并加载到会话内存；false 表示未配置或无法解封（需用户手输主密码）。
     */
    fun unlockFromBiometricWrap(context: Context? = appContext): Boolean {
        val p = prefs(context) ?: return false
        val wrapped = p.getString(KEY_WRAPPED_PASSWORD, null) ?: return false
        return when (val res = PrivateNoteCipher.decrypt(wrapped)) {
            is CipherResult.Success -> {
                if (verifyPassword(res.value, context)) {
                    setSessionPasswordBytes(res.value.toByteArray(Charsets.UTF_8))
                    true
                } else {
                    Logger.w(TAG, "Unwrapped master password failed hash verification")
                    false
                }
            }
            is CipherResult.Error -> {
                Logger.w(TAG, "Failed to unwrap master password via Keystore: ${res.message}")
                false
            }
        }
    }

    /**
     * 设置或更新跨端主密码：保存 PBKDF2 校验哈希 + Keystore 封装副本，并同步更新会话内存。
     */
    fun saveMasterPassword(newPassword: String, context: Context? = appContext): Boolean {
        val p = prefs(context) ?: return false
        if (newPassword.isEmpty()) return false
        val salt = ByteArray(VERIFY_SALT_BYTES).also { secureRandom.nextBytes(it) }
        val pwdBytes = newPassword.toByteArray(Charsets.UTF_8)
        val verifyHash = PrivateNoteCipher.pbkdf2HmacSha256(
            passwordUtf8 = pwdBytes,
            salt = salt,
            iterations = PrivateNoteCipher.V2_PBKDF2_ITERATIONS,
            keyLengthBytes = VERIFY_HASH_BYTES
        )
        val wrappedResult = PrivateNoteCipher.encrypt(newPassword)
        val wrapped = (wrappedResult as? CipherResult.Success)?.value
        if (wrapped == null) {
            Logger.w(TAG, "Keystore wrap unavailable when saving master password; biometric fast-unlock disabled")
        }

        p.edit {
            putString(KEY_VERIFY_SALT, Base64.encodeToString(salt, Base64.NO_WRAP))
            putString(KEY_VERIFY_HASH, Base64.encodeToString(verifyHash, Base64.NO_WRAP))
            if (wrapped != null) {
                putString(KEY_WRAPPED_PASSWORD, wrapped)
            } else {
                remove(KEY_WRAPPED_PASSWORD)
            }
        }
        setSessionPasswordBytes(pwdBytes)
        Logger.i(TAG, "Saved cross-device master password hash (biometricWrap=${wrapped != null})")
        return true
    }

    /** 锁定私密空间时立即清零会话内存中的主密码。 */
    fun clearSessionPassword() {
        synchronized(lock) {
            sessionPasswordUtf8?.let { Arrays.fill(it, 0) }
            sessionPasswordUtf8 = null
        }
    }

    private fun setSessionPasswordBytes(newBytes: ByteArray) {
        synchronized(lock) {
            sessionPasswordUtf8?.let { Arrays.fill(it, 0) }
            sessionPasswordUtf8 = newBytes
        }
    }

    private fun wrapPasswordToPrefs(password: String, p: android.content.SharedPreferences) {
        val wrapped = (PrivateNoteCipher.encrypt(password) as? CipherResult.Success)?.value ?: return
        p.edit { putString(KEY_WRAPPED_PASSWORD, wrapped) }
    }
}
// Version: V2.2.0-heynote
