// Version: V2.2.0-heynote
package dev.dettmer.simplenotes.ui.settings.screens

import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.biometric.BiometricManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.SecurityUpdateGood
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import dev.dettmer.simplenotes.R
import dev.dettmer.simplenotes.security.AppLock
import dev.dettmer.simplenotes.security.PrivateSpaceLock
import dev.dettmer.simplenotes.security.showAppLockPrompt
import dev.dettmer.simplenotes.security.showPrivateSpacePrompt
import dev.dettmer.simplenotes.ui.settings.SettingsViewModel
import dev.dettmer.simplenotes.ui.settings.components.SegmentLabel
import dev.dettmer.simplenotes.ui.settings.components.SettingsActionCard
import dev.dettmer.simplenotes.ui.settings.components.SettingsGroup
import dev.dettmer.simplenotes.ui.settings.components.SettingsPickerCard
import dev.dettmer.simplenotes.ui.settings.components.SettingsScaffold
import dev.dettmer.simplenotes.ui.settings.components.SettingsSegmentedRow
import dev.dettmer.simplenotes.ui.settings.components.SettingsSwitchCard

// Abbau: TECH_DEBT_ROADMAP.md §4 (Bestand, keinem Refactoring-Slice zugeordnet)
@Suppress("LongMethod")
@Composable
fun SecuritySettingsScreen(viewModel: SettingsViewModel, onBack: () -> Unit) {
    val context = LocalContext.current
    val activity = context as? FragmentActivity
    val appLockEnabled by viewModel.appLockEnabled.collectAsState()
    val appLockGraceMs by viewModel.appLockGraceMs.collectAsState()
    val privateEncState by viewModel.privateEncryptionState.collectAsState()
    var showNoBiometricDialog by remember { mutableStateOf(false) }
    var showMasterPasswordDialog by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        viewModel.refreshPrivateEncryptionState()
    }

    if (showNoBiometricDialog) {
        AlertDialog(
            onDismissRequest = { showNoBiometricDialog = false },
            title = { Text(stringResource(R.string.app_lock_no_biometric_title)) },
            text = { Text(stringResource(R.string.app_lock_no_biometric_message)) },
            confirmButton = {
                TextButton(onClick = {
                    showNoBiometricDialog = false
                    val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        @Suppress("InlinedApi")
                        Intent(Settings.ACTION_BIOMETRIC_ENROLL).apply {
                            putExtra(
                                Settings.EXTRA_BIOMETRIC_AUTHENTICATORS_ALLOWED,
                                AppLock.allowedAuthenticators()
                            )
                        }
                    } else {
                        Intent(Settings.ACTION_SECURITY_SETTINGS)
                    }
                    runCatching { context.startActivity(intent) }
                }) { Text(stringResource(R.string.app_lock_open_settings)) }
            },
            dismissButton = {
                TextButton(onClick = { showNoBiometricDialog = false }) {
                    Text(stringResource(R.string.cancel))
                }
            }
        )
    }

    if (showMasterPasswordDialog) {
        CrossDeviceMasterPasswordDialog(
            isChangeMode = privateEncState.isConfigured,
            isBusy = privateEncState.isBusy,
            onDismiss = { if (!privateEncState.isBusy) showMasterPasswordDialog = false },
            onSubmit = { oldPwd, newPwd, onError ->
                viewModel.saveCrossDeviceMasterPassword(oldPwd, newPwd) { ok, msg ->
                    if (ok) {
                        showMasterPasswordDialog = false
                    } else {
                        onError(msg)
                    }
                }
            }
        )
    }

    val onToggle: (Boolean) -> Unit = { checked ->
        if (!checked) {
            // Settings is already behind the lock — no re-auth needed
            viewModel.setAppLockEnabled(false)
        } else if (activity != null) {
            when (AppLock.canAuthenticate(context)) {
                BiometricManager.BIOMETRIC_SUCCESS -> showAppLockPrompt(
                    activity = activity,
                    onSuccess = {
                        viewModel.setAppLockEnabled(true)
                    },
                    onCancelled = { /* toggle stays off */ },
                    onUnrecoverable = { showNoBiometricDialog = true }
                )
                else -> showNoBiometricDialog = true
            }
        }
    }

    val migratePromptSubtitle = stringResource(R.string.private_v2_migrate_prompt_subtitle)
    val onMigrateV1Click: () -> Unit = {
        if (PrivateSpaceLock.isUnlocked.value) {
            viewModel.migrateLegacyV1NotesToV2()
        } else if (activity != null) {
            showPrivateSpacePrompt(
                activity = activity,
                subtitle = migratePromptSubtitle,
                onSuccess = {
                    PrivateSpaceLock.unlock()
                    viewModel.migrateLegacyV1NotesToV2()
                },
                onCancelled = {},
                onUnavailable = { showNoBiometricDialog = true }
            )
        } else {
            showNoBiometricDialog = true
        }
    }

    SettingsScaffold(
        title = stringResource(R.string.settings_security),
        onBack = onBack
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .verticalScroll(rememberScrollState())
                .padding(vertical = 8.dp)
        ) {
            SettingsGroup(
                title = stringResource(R.string.app_lock_section),
                rows = buildList {
                    add { pos ->
                        SettingsSwitchCard(
                            icon = Icons.Filled.Lock,
                            title = stringResource(R.string.app_lock_toggle),
                            subtitle = stringResource(R.string.app_lock_toggle_subtitle),
                            checked = appLockEnabled,
                            onCheckedChange = onToggle,
                            groupPosition = pos
                        )
                    }
                    if (appLockEnabled) {
                        add { pos ->
                            SettingsPickerCard(
                                icon = Icons.Filled.Timer,
                                title = stringResource(R.string.app_lock_timeout_title),
                                groupPosition = pos
                            ) {
                                GraceTimeSelector(currentMs = appLockGraceMs, onSelected = { viewModel.setAppLockGraceMs(it) })
                            }
                        }
                    }
                },
                footer = stringResource(R.string.app_lock_info)
            )

            Spacer(modifier = Modifier.height(12.dp))

            SettingsGroup(
                title = stringResource(R.string.private_v2_section_title),
                rows = buildList {
                    add { pos ->
                        SettingsActionCard(
                            icon = Icons.Filled.Key,
                            title = stringResource(
                                if (privateEncState.isConfigured) {
                                    R.string.private_v2_password_change_title
                                } else {
                                    R.string.private_v2_password_set_title
                                }
                            ),
                            subtitle = stringResource(
                                if (privateEncState.isConfigured) {
                                    R.string.private_v2_password_configured_subtitle
                                } else {
                                    R.string.private_v2_password_set_subtitle
                                }
                            ),
                            groupPosition = pos,
                            enabled = !privateEncState.isBusy,
                            onClick = { showMasterPasswordDialog = true }
                        )
                    }
                    if (privateEncState.isConfigured) {
                        add { pos ->
                            val hasLegacy = privateEncState.legacyV1Count > 0
                            SettingsActionCard(
                                icon = Icons.Filled.SecurityUpdateGood,
                                title = stringResource(R.string.private_v2_migrate_title),
                                subtitle = if (hasLegacy) {
                                    stringResource(R.string.private_v2_migrate_subtitle_pending, privateEncState.legacyV1Count)
                                } else {
                                    stringResource(R.string.private_v2_migrate_subtitle_done, privateEncState.totalPrivateCount)
                                },
                                groupPosition = pos,
                                enabled = hasLegacy && !privateEncState.isBusy,
                                onClick = onMigrateV1Click,
                                trailing = {
                                    if (privateEncState.isBusy) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(20.dp),
                                            strokeWidth = 2.dp
                                        )
                                    }
                                }
                            )
                        }
                    }
                },
                footer = stringResource(R.string.private_v2_section_footer)
            )
        }
    }
}

@Composable
private fun CrossDeviceMasterPasswordDialog(
    isChangeMode: Boolean,
    isBusy: Boolean,
    onDismiss: () -> Unit,
    onSubmit: (oldPassword: String?, newPassword: String, onError: (String) -> Unit) -> Unit
) {
    var oldPassword by remember { mutableStateOf("") }
    var newPassword by remember { mutableStateOf("") }
    var confirmPassword by remember { mutableStateOf("") }
    var errorText by remember { mutableStateOf<String?>(null) }

    val tooShortMsg = stringResource(R.string.private_v2_error_too_short)
    val mismatchMsg = stringResource(R.string.private_v2_error_mismatch)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                stringResource(
                    if (isChangeMode) R.string.private_v2_password_change_title
                    else R.string.private_v2_password_set_title
                )
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (isChangeMode) {
                    OutlinedTextField(
                        value = oldPassword,
                        onValueChange = {
                            oldPassword = it
                            errorText = null
                        },
                        label = { Text(stringResource(R.string.private_v2_old_password_label)) },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                OutlinedTextField(
                    value = newPassword,
                    onValueChange = {
                        newPassword = it
                        errorText = null
                    },
                    label = { Text(stringResource(R.string.private_v2_new_password_label)) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = confirmPassword,
                    onValueChange = {
                        confirmPassword = it
                        errorText = null
                    },
                    label = { Text(stringResource(R.string.private_v2_confirm_password_label)) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth()
                )
                if (!errorText.isNullOrBlank()) {
                    Text(
                        text = errorText!!,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !isBusy,
                onClick = {
                    if (newPassword.length < 4) {
                        errorText = tooShortMsg
                        return@TextButton
                    }
                    if (newPassword != confirmPassword) {
                        errorText = mismatchMsg
                        return@TextButton
                    }
                    onSubmit(if (isChangeMode) oldPassword else null, newPassword) { msg ->
                        errorText = msg
                    }
                }
            ) {
                Text(stringResource(R.string.ok))
            }
        },
        dismissButton = {
            TextButton(enabled = !isBusy, onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        }
    )
}

@Composable
private fun GraceTimeSelector(currentMs: Long, onSelected: (Long) -> Unit) {
    val options = listOf(
        0L to R.string.app_lock_timeout_immediately,
        30_000L to R.string.app_lock_timeout_30s,
        60_000L to R.string.app_lock_timeout_1min,
        300_000L to R.string.app_lock_timeout_5min
    )
    SettingsSegmentedRow(options = options.map { it.first }, selected = currentMs, onSelect = onSelected) { ms ->
        SegmentLabel(stringResource(options.first { it.first == ms }.second))
    }
}
// Version: V2.2.0-heynote
