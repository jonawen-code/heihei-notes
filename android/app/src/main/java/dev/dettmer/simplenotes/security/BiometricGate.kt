package dev.dettmer.simplenotes.security

import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import dev.dettmer.simplenotes.R

@Composable
fun AppLockGate(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val activity = context as? FragmentActivity ?: run {
        content()
        return
    }

    val locked by AppLock.locked.collectAsState()
    if (!locked) {
        content()
        return
    }

    var promptVisible by remember { mutableStateOf(false) }

    fun launch() {
        if (promptVisible) return
        promptVisible = true
        showAppLockPrompt(
            activity = activity,
            onSuccess = {
                AppLock.unlock()
                promptVisible = false
            },
            onCancelled = { promptVisible = false },
            // fail-safe: if no auth available at unlock time, disable lock (can't lock user out)
            onUnrecoverable = {
                AppLock.setEnabled(activity, false)
                promptVisible = false
            }
        )
    }
    LaunchedEffect(locked) { if (locked) launch() }
    LockScreen(onUnlockClick = ::launch)
}

fun showAppLockPrompt(
    activity: FragmentActivity,
    onSuccess: () -> Unit,
    onCancelled: () -> Unit,
    onUnrecoverable: () -> Unit
) {
    when (AppLock.canAuthenticate(activity)) {
        BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED,
        BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE,
        BiometricManager.BIOMETRIC_ERROR_HW_UNAVAILABLE -> {
            onUnrecoverable()
            return
        }
    }
    val prompt = BiometricPrompt(
        activity,
        ContextCompat.getMainExecutor(activity),
        object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(r: BiometricPrompt.AuthenticationResult) =
                onSuccess()

            // covers lockout, cancellation, and other terminal errors
            override fun onAuthenticationError(code: Int, msg: CharSequence) = onCancelled()
            // single failed attempt: prompt stays open, no callback needed
        }
    )
    val info = BiometricPrompt.PromptInfo.Builder()
        .setTitle(activity.getString(R.string.app_lock_prompt_title))
        .setSubtitle(activity.getString(R.string.app_lock_prompt_subtitle))
        .setAllowedAuthenticators(AppLock.allowedAuthenticators())
        // no setNegativeButtonText — illegal when DEVICE_CREDENTIAL is allowed
        .build()
    prompt.authenticate(info)
}

/**
 * 复用系统生物识别 + 锁屏凭据门禁验证进入/解锁私密空间。
 * 兼容 minSdk 24（小米 MIX2S 至小新 Pad Pro / 荣耀 Magic9）。
 */
fun showPrivateSpacePrompt(
    activity: FragmentActivity,
    title: String = activity.getString(R.string.private_space_prompt_title),
    subtitle: String = activity.getString(R.string.private_space_prompt_subtitle),
    onSuccess: () -> Unit,
    onCancelled: () -> Unit = {},
    onUnavailable: () -> Unit = {}
) {
    when (AppLock.canAuthenticate(activity)) {
        BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED,
        BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE,
        BiometricManager.BIOMETRIC_ERROR_HW_UNAVAILABLE -> {
            onUnavailable()
            return
        }
    }
    val prompt = BiometricPrompt(
        activity,
        ContextCompat.getMainExecutor(activity),
        object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(r: BiometricPrompt.AuthenticationResult) =
                onSuccess()

            override fun onAuthenticationError(code: Int, msg: CharSequence) = onCancelled()
        }
    )
    val info = BiometricPrompt.PromptInfo.Builder()
        .setTitle(title)
        .setSubtitle(subtitle)
        .setAllowedAuthenticators(AppLock.allowedAuthenticators())
        .build()
    prompt.authenticate(info)
}

/** 高对比度私密笔记锁定遮罩（深炭底 + 纯白字 + 琥珀金图标，禁用默认淡紫）。 */
private val PrivateOverlayBg = Color(0xFF121820)
private val PrivateOverlayAccent = Color(0xFFFFB300)
private val PrivateOverlaySubtitle = Color(0xFFD0D8E2)

@Composable
fun PrivateSpaceLockOverlay(
    onUnlockClick: () -> Unit,
    onBackClick: () -> Unit
) {
    Surface(modifier = Modifier.fillMaxSize(), color = PrivateOverlayBg) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 32.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_lock),
                    contentDescription = null,
                    modifier = Modifier.size(52.dp),
                    tint = PrivateOverlayAccent
                )
                Text(
                    text = stringResource(R.string.private_space_locked_title),
                    style = MaterialTheme.typography.headlineSmall,
                    color = Color.White,
                    textAlign = TextAlign.Center
                )
                Text(
                    text = stringResource(R.string.private_space_locked_subtitle),
                    style = MaterialTheme.typography.bodyMedium,
                    color = PrivateOverlaySubtitle,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(8.dp))
                Button(
                    onClick = onUnlockClick,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = PrivateOverlayAccent,
                        contentColor = Color(0xFF121820)
                    )
                ) {
                    Text(stringResource(R.string.private_space_unlock_action))
                }
                OutlinedButton(
                    onClick = onBackClick,
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White)
                ) {
                    Text(stringResource(R.string.back))
                }
            }
        }
    }
}

@Composable
private fun LockScreen(onUnlockClick: () -> Unit) {
    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_lock),
                    contentDescription = null,
                    modifier = Modifier.size(48.dp),
                    tint = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = stringResource(R.string.app_lock_locked_title),
                    style = MaterialTheme.typography.headlineSmall
                )
                Spacer(modifier = Modifier.height(8.dp))
                Button(onClick = onUnlockClick) {
                    Text(stringResource(R.string.app_lock_unlock))
                }
            }
        }
    }
}
