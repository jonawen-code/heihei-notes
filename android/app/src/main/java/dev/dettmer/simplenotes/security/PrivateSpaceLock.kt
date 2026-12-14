package dev.dettmer.simplenotes.security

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
 * 私密空间会话级解锁状态管理器。
 *
 * 与整机级 [AppLock] 相互独立：
 * - 冷启动默认锁定（`isUnlocked = false`）。
 * - App 切入后台（`ProcessLifecycleOwner.onStop`）或用户退出私密空间时立即重新锁定并清理内存缓存。
 */
object PrivateSpaceLock {
    private const val TAG = "PrivateSpaceLock"

    private val initialized = AtomicBoolean(false)
    private val _isUnlocked = MutableStateFlow(false)
    val isUnlocked: StateFlow<Boolean> = _isUnlocked.asStateFlow()

    fun init() {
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
        _isUnlocked.value = true
        NotesStorage.invalidateAllCaches()
        Logger.d(TAG, "🔓 Private space unlocked")
    }

    fun lock() {
        val wasUnlocked = _isUnlocked.value
        _isUnlocked.value = false
        NotesStorage.invalidateAllCaches()
        if (wasUnlocked) {
            Logger.d(TAG, "🔒 Private space locked and storage caches cleared")
        }
    }
}
