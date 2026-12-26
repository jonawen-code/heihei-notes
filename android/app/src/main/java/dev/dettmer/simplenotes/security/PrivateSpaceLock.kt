// Version: V2.6.8-heynote
package dev.dettmer.simplenotes.security

import android.content.Context
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import dev.dettmer.simplenotes.storage.NotesStorage
import dev.dettmer.simplenotes.utils.Logger
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 私密空间会话级解锁状态管理器（V2.2.0-heynote）。
 *
 * 与整机级 [AppLock] 相互独立：
 * - 冷启动默认锁定（`isUnlocked = false`）。
 * - 指纹/生物识别解锁时，若已配置跨端主密码则自动解封加载至会话内存，免去每次手输密码。
 * - App 切入后台（`ProcessLifecycleOwner.onStop`）或用户退出私密空间时立即重新锁定、
 *   清零内存中的主密码字节并清理存储缓存。
 */
object PrivateSpaceLock {
    private const val TAG = "PrivateSpaceLock"

    private val initialized = AtomicBoolean(false)
    private val _isUnlocked = MutableStateFlow(false)
    val isUnlocked: StateFlow<Boolean> = _isUnlocked.asStateFlow()

    fun init(context: Context? = null) {
        context?.let { PrivateMasterPasswordStore.init(it) }
        if (!initialized.compareAndSet(false, true)) return
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStop(owner: LifecycleOwner) {
                if (_isUnlocked.value) {
                    Logger.d(TAG, "🔒 App backgrounded — locking private space immediately")
                    lock()
                }
            }
        })
    }

    fun unlock() {
        if (PrivateMasterPasswordStore.isConfigured() && !PrivateMasterPasswordStore.hasSessionPassword()) {
            val restored = PrivateMasterPasswordStore.unlockFromBiometricWrap()
            Logger.d(TAG, "🔑 Cross-device master password biometric unwrap: restored=$restored")
        }
        _isUnlocked.value = true
        NotesStorage.invalidateAllCaches()
        Logger.d(TAG, "🔓 Private space unlocked")
    }

    /**
     * 使用跨端私密主密码解锁：仅在哈希校验通过后才解锁，密码错误绝不尝试静默解密。
     */
    fun unlockWithMasterPassword(password: String): Boolean {
        if (!PrivateMasterPasswordStore.unlockWithPassword(password)) {
            return false
        }
        _isUnlocked.value = true
        NotesStorage.invalidateAllCaches()
        Logger.d(TAG, "🔓 Private space unlocked via cross-device master password")
        return true
    }

    fun lock() {
        val wasUnlocked = _isUnlocked.value
        _isUnlocked.value = false
        PrivateMasterPasswordStore.clearSessionPassword()
        PrivateNoteCipher.clearSessionCaches()
        NotesStorage.invalidateAllCaches()
        if (wasUnlocked) {
            Logger.d(TAG, "🔒 Private space locked, session key cleared and storage caches cleared")
        }
    }
}
// Version: V2.6.8-heynote
