package com.aus.deutschflow.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Login
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import com.aus.deutschflow.BuildConfig
import com.aus.deutschflow.R
import com.aus.deutschflow.ui.components.DestructiveActionButton
import com.aus.deutschflow.ui.components.GlassmorphicCard
import com.aus.deutschflow.ui.components.PrimaryActionButton
import com.aus.deutschflow.ui.components.SecondaryActionButton
import com.aus.deutschflow.ui.theme.*
import com.aus.deutschflow.ui.viewmodel.SettingsViewModel

@Composable
fun SettingsScreen(viewModel: SettingsViewModel = hiltViewModel()) {
    val uriHandler = LocalUriHandler.current
    val totalVocab by viewModel.totalVocabulary.collectAsStateWithLifecycle()
    val totalTranscripts by viewModel.totalTranscripts.collectAsStateWithLifecycle()
    val userStats by viewModel.userStats.collectAsStateWithLifecycle()
    val hasApiKey by viewModel.hasApiKey.collectAsStateWithLifecycle()
    val selectedDialect by viewModel.selectedDialect.collectAsStateWithLifecycle()
    val selectedCefrLevel by viewModel.selectedCefrLevel.collectAsStateWithLifecycle()
    val isAutoPlay by viewModel.isAutoPlayEnabled.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    val messageArgs by viewModel.messageArgs.collectAsStateWithLifecycle()
    val context = LocalContext.current

    // Granted or denied, the button still has to do something visible: on grant we post
    // the test notification the user asked for, and on denial the existing
    // "notifications off" message stands in for it. The denial branch was missing, so a
    // refusal - including the instant one Android gives after two - did nothing at all.
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) viewModel.testNotification() else viewModel.onNotificationPermissionDenied()
    }

    var apiKeyInput by remember(hasApiKey) { mutableStateOf("") }
    // Cleared once the key is stored, not on the tap: a save the Keystore refuses
    // leaves what the user typed in place to try again. See SettingsViewModel.apiKeySaved.
    LaunchedEffect(viewModel) {
        viewModel.apiKeySaved.collect { apiKeyInput = "" }
    }
    var isApiKeyVisible by remember { mutableStateOf(false) }
    var showDeleteConfirm by rememberSaveable { mutableStateOf(false) }
    var showExportPassphraseDialog by rememberSaveable { mutableStateOf(false) }
    var showImportPassphraseDialog by rememberSaveable { mutableStateOf(false) }
    var exportPassphrase by remember { mutableStateOf("") }
    var importPassphrase by remember { mutableStateOf("") }
    var pendingExportUri by rememberSaveable { mutableStateOf<android.net.Uri?>(null) }
    var pendingImportUri by rememberSaveable { mutableStateOf<android.net.Uri?>(null) }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            pendingExportUri = uri
            showExportPassphraseDialog = true
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            pendingImportUri = uri
            viewModel.importBackup(
                openInputStream = { context.contentResolver.openInputStream(uri) },
                passphrase = null,
                onPassphraseNeeded = {
                    showImportPassphraseDialog = true
                }
            )
        }
    }

    val haptic = LocalHapticFeedback.current

    val dialects = mapOf(
        stringResource(R.string.settings_dialect_de) to "de-DE",
        stringResource(R.string.settings_dialect_at) to "de-AT",
        stringResource(R.string.settings_dialect_ch) to "de-CH"
    )

    val cefrLevels = listOf(
        stringResource(R.string.settings_cefr_none) to "",
        stringResource(R.string.settings_cefr_a1) to "A1",
        stringResource(R.string.settings_cefr_a2) to "A2",
        stringResource(R.string.settings_cefr_b1) to "B1",
        stringResource(R.string.settings_cefr_b2) to "B2",
        stringResource(R.string.settings_cefr_c1) to "C1+"
    )

    val stackWideControls = LocalDensity.current.fontScale >= 1.5f

    Column(modifier = Modifier.fillMaxSize()) {
        // Pinned above the scrolling content so outcomes from actions at the bottom
        // (import/export backup, daily reminder, wipe) are immediately visible.
        val currentMessage = message
        if (currentMessage != null) {
            GlassmorphicCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = Spacing.md, vertical = Spacing.xs),
                contentPadding = PaddingValues(horizontal = Spacing.md, vertical = Spacing.sm)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = if (messageArgs.isEmpty()) {
                            stringResource(currentMessage)
                        } else {
                            stringResource(currentMessage, *messageArgs.toTypedArray())
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(
                        onClick = { viewModel.dismissMessage() },
                        // No explicit size: below 48dp it also shrank the touch target,
                        // which IconButton otherwise keeps at the accessible minimum.
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = stringResource(R.string.action_close),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }

    Column(
        modifier = Modifier
            .weight(1f)
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = Spacing.md, vertical = Spacing.sm),
        verticalArrangement = Arrangement.spacedBy(Spacing.md)
    ) {
        // Section 2: AI Configuration
        SettingsSectionHeader(stringResource(R.string.settings_section_ai))
        GlassmorphicCard(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(Spacing.lg)
        ) {
            val apiKeyBadge: @Composable () -> Unit = {
                Surface(
                    color = if (hasApiKey) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.surfaceContainerHighest,
                    shape = CircleShape
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = Spacing.sm, vertical = 2.dp)
                    ) {
                        Icon(
                            imageVector = if (hasApiKey) Icons.Default.Lock else Icons.Default.Key,
                            contentDescription = null,
                            tint = if (hasApiKey) MaterialTheme.colorScheme.onTertiaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(12.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = if (hasApiKey) stringResource(R.string.settings_api_key_active) else stringResource(R.string.settings_api_key_not_set),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = if (hasApiKey) MaterialTheme.colorScheme.onTertiaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            if (stackWideControls) {
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                    Text(
                        text = stringResource(R.string.settings_api_key_label),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    apiKeyBadge()
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
                ) {
                    Text(
                        text = stringResource(R.string.settings_api_key_label),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f)
                    )
                    apiKeyBadge()
                }
            }

            Spacer(modifier = Modifier.height(Spacing.xs))
            Text(
                text = stringResource(R.string.settings_ai_privacy),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(Spacing.sm))

            OutlinedTextField(
                value = apiKeyInput,
                onValueChange = { apiKeyInput = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = {
                    Text(
                        if (hasApiKey) stringResource(R.string.settings_api_key_placeholder_saved)
                        else stringResource(R.string.settings_api_key_placeholder)
                    )
                },
                visualTransformation = if (isApiKeyVisible) VisualTransformation.None else PasswordVisualTransformation(),
                shape = MaterialTheme.shapes.medium,
                trailingIcon = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { isApiKeyVisible = !isApiKeyVisible }) {
                            Icon(
                                imageVector = if (isApiKeyVisible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                contentDescription = stringResource(
                                    if (isApiKeyVisible) R.string.settings_api_key_hide
                                    else R.string.settings_api_key_show
                                )
                            )
                        }
                        if (apiKeyInput.isNotBlank()) {
                            IconButton(onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                viewModel.saveApiKey(apiKeyInput)
                            }) {
                                Icon(
                                    imageVector = Icons.Default.Save,
                                    contentDescription = stringResource(R.string.action_save),
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = {
                    if (apiKeyInput.isNotBlank()) {
                        viewModel.saveApiKey(apiKeyInput)
                    }
                })
            )

            // The one way to withdraw the key short of clearing the app's data, which
            // would take the library with it. Only offered when there is a key to remove.
            if (hasApiKey) {
                TextButton(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        viewModel.removeApiKey()
                    },
                    modifier = Modifier.align(Alignment.End)
                ) {
                    Text(
                        text = stringResource(R.string.settings_api_key_remove),
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }

            Spacer(modifier = Modifier.height(Spacing.md))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            Spacer(modifier = Modifier.height(Spacing.md))

            Text(
                text = stringResource(R.string.settings_cefr_level),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(modifier = Modifier.height(Spacing.xs))
            Text(
                text = stringResource(R.string.settings_cefr_level_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(Spacing.xs))

            cefrLevels.forEach { (label, code) ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clip(MaterialTheme.shapes.small)
                        .selectable(
                            selected = (selectedCefrLevel == code),
                            role = Role.RadioButton,
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                viewModel.saveCefrLevel(code)
                            }
                        )
                        .padding(vertical = Spacing.xs, horizontal = Spacing.xs),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(
                        selected = (selectedCefrLevel == code),
                        onClick = null
                    )
                    Spacer(modifier = Modifier.width(Spacing.sm))
                    Text(
                        text = label,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = if (selectedCefrLevel == code) FontWeight.Bold else FontWeight.Normal,
                        color = if (selectedCefrLevel == code) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }

        // Section 3: Speech & Audio Settings
        SettingsSectionHeader(stringResource(R.string.settings_section_audio))
        GlassmorphicCard(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(Spacing.lg)
        ) {
            // Autoplay Audio Switch Row
            // One control for a screen reader: the row carries the switch role, state and click
            // action and merges its text children into the name; the Switch itself is
            // presentational (onCheckedChange = null), so there is no second focus target.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .toggleable(
                        value = isAutoPlay,
                        role = Role.Switch,
                        onValueChange = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            viewModel.setAutoPlayEnabled(it)
                        }
                    ),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.settings_autoplay),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = stringResource(R.string.settings_autoplay_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(checked = isAutoPlay, onCheckedChange = null)
            }

            Spacer(modifier = Modifier.height(Spacing.xs))
            Text(
                text = stringResource(R.string.settings_tts_privacy_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(modifier = Modifier.height(Spacing.md))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            Spacer(modifier = Modifier.height(Spacing.md))

            // Dialect Selector
            Text(
                text = stringResource(R.string.settings_dialect_header),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(modifier = Modifier.height(Spacing.xs))

            dialects.forEach { (label, code) ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clip(MaterialTheme.shapes.small)
                        .selectable(
                            selected = (selectedDialect == code),
                            role = Role.RadioButton,
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                viewModel.saveDialect(code)
                            }
                        )
                        .padding(vertical = Spacing.xs, horizontal = Spacing.xs),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(
                        selected = (selectedDialect == code),
                        onClick = null
                    )
                    Spacer(modifier = Modifier.width(Spacing.sm))
                    Text(
                        text = label,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = if (selectedDialect == code) FontWeight.Bold else FontWeight.Normal,
                        color = if (selectedDialect == code) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }

        // Section 4: Learning Progress & Notifications
        SettingsSectionHeader(stringResource(R.string.settings_section_learning))
        GlassmorphicCard(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(Spacing.lg)
        ) {
            val streak = userStats?.currentStreak() ?: 0
            if (stackWideControls) {
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                    StatGridItem(Modifier.fillMaxWidth(), stringResource(R.string.settings_stat_vocabulary), totalVocab.toString())
                    StatGridItem(Modifier.fillMaxWidth(), stringResource(R.string.settings_stat_sessions), totalTranscripts.toString())
                    StatGridItem(Modifier.fillMaxWidth(), stringResource(R.string.settings_stat_xp), (userStats?.xp ?: 0).toString())
                    StatGridItem(
                        Modifier.fillMaxWidth(),
                        stringResource(R.string.settings_stat_streak),
                        pluralStringResource(R.plurals.settings_stat_streak_days, streak, streak)
                    )
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
                ) {
                    StatGridItem(Modifier.weight(1f), stringResource(R.string.settings_stat_vocabulary), totalVocab.toString())
                    StatGridItem(Modifier.weight(1f), stringResource(R.string.settings_stat_sessions), totalTranscripts.toString())
                }
                Spacer(modifier = Modifier.height(Spacing.sm))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
                ) {
                    StatGridItem(Modifier.weight(1f), stringResource(R.string.settings_stat_xp), (userStats?.xp ?: 0).toString())
                    StatGridItem(
                        Modifier.weight(1f),
                        stringResource(R.string.settings_stat_streak),
                        pluralStringResource(R.plurals.settings_stat_streak_days, streak, streak)
                    )
                }
            }

            Spacer(modifier = Modifier.height(Spacing.md))

            SecondaryActionButton(
                text = stringResource(R.string.settings_test_notification),
                icon = {
                    Icon(
                        imageVector = Icons.Default.NotificationsActive,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                },
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                        context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
                        PackageManager.PERMISSION_GRANTED
                    ) {
                        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    } else {
                        viewModel.testNotification()
                    }
                },
                modifier = Modifier.fillMaxWidth()
            )
        }

        // Section 5: Backup & Recovery
        SettingsSectionHeader(stringResource(R.string.settings_section_backup))
        GlassmorphicCard(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(Spacing.lg)
        ) {
            Text(
                text = stringResource(R.string.settings_backup_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(Spacing.md))
            val exportButton: @Composable (Modifier) -> Unit = { buttonModifier ->
                PrimaryActionButton(
                    text = stringResource(R.string.settings_export_backup),
                    icon = {
                        Icon(
                            imageVector = Icons.Default.Upload,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                    },
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        val timestamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
                        exportLauncher.launch("deutschflow-backup-$timestamp.json")
                    },
                    modifier = buttonModifier
                )
            }
            val importButton: @Composable (Modifier) -> Unit = { buttonModifier ->
                SecondaryActionButton(
                    text = stringResource(R.string.settings_import_backup),
                    icon = {
                        Icon(
                            imageVector = Icons.Default.Download,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                    },
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        importLauncher.launch(arrayOf("application/json", "*/*"))
                    },
                    modifier = buttonModifier
                )
            }
            if (stackWideControls) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(Spacing.sm)
                ) {
                    exportButton(Modifier.fillMaxWidth())
                    importButton(Modifier.fillMaxWidth())
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
                ) {
                    exportButton(Modifier.weight(1f))
                    importButton(Modifier.weight(1f))
                }
            }
        }

        // Section 6: Data Management
        SettingsSectionHeader(stringResource(R.string.settings_section_data))
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm)
        ) {
            Text(
                text = stringResource(R.string.settings_storage_local),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            DestructiveActionButton(
                text = stringResource(R.string.settings_clear),
                icon = {
                    Icon(
                        imageVector = Icons.Default.DeleteForever,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                },
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    showDeleteConfirm = true
                },
                modifier = Modifier.fillMaxWidth()
            )
        }

        // App Version Footer
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = Spacing.md),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = stringResource(R.string.app_name),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = stringResource(R.string.settings_version, BuildConfig.VERSION_NAME),
                style = MaterialTheme.typography.labelSmall,
                color = AppTheme.colors.onSurfaceMuted
            )
            // Play requires the policy to be reachable from inside the app, not only
            // from the store listing. It is the public /privacy page of the web client.
            val privacyUrl = stringResource(R.string.privacy_policy_url)
            TextButton(onClick = { uriHandler.openUri(privacyUrl) }) {
                Text(stringResource(R.string.settings_privacy_policy))
            }
        }

        Spacer(modifier = Modifier.height(Spacing.md))
    }
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            icon = { Icon(Icons.Default.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
            title = { Text(stringResource(R.string.settings_wipe_title), fontWeight = FontWeight.Bold) },
            text = { Text(stringResource(R.string.settings_wipe_body)) },
            confirmButton = {
                Button(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        viewModel.clearAllProgress()
                        showDeleteConfirm = false
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    )
                ) {
                    Text(stringResource(R.string.settings_wipe_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) {
                    Text(stringResource(R.string.settings_wipe_cancel))
                }
            }
        )
    }

    if (showExportPassphraseDialog) {
        ExportPassphraseDialog(
            passphrase = exportPassphrase,
            onPassphraseChange = { exportPassphrase = it },
            onDismiss = {
                showExportPassphraseDialog = false
                exportPassphrase = ""
            },
            onConfirm = {
                val uri = pendingExportUri
                val pass = exportPassphrase.ifBlank { null }
                showExportPassphraseDialog = false
                exportPassphrase = ""
                if (uri != null) {
                    viewModel.exportBackup(
                        openOutputStream = { context.contentResolver.openOutputStream(uri) },
                        passphrase = pass
                    )
                }
            }
        )
    }

    if (showImportPassphraseDialog) {
        AlertDialog(
            onDismissRequest = {
                showImportPassphraseDialog = false
                importPassphrase = ""
            },
            title = { Text(stringResource(R.string.settings_backup_passphrase_import_title), fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                    Text(
                        text = stringResource(R.string.message_backup_passphrase_required),
                        style = MaterialTheme.typography.bodyMedium
                    )
                    OutlinedTextField(
                        value = importPassphrase,
                        onValueChange = { importPassphrase = it },
                        label = { Text(stringResource(R.string.settings_backup_passphrase_import_hint)) },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    enabled = importPassphrase.isNotBlank(),
                    onClick = {
                        val uri = pendingImportUri
                        val pass = importPassphrase
                        showImportPassphraseDialog = false
                        importPassphrase = ""
                        if (uri != null && pass.isNotBlank()) {
                            viewModel.importBackup(
                                openInputStream = { context.contentResolver.openInputStream(uri) },
                                passphrase = pass
                            )
                        }
                    }
                ) {
                    Text(stringResource(R.string.settings_backup_passphrase_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    showImportPassphraseDialog = false
                    importPassphrase = ""
                }) {
                    Text(stringResource(R.string.settings_wipe_cancel))
                }
            }
        )
    }
}

@Composable
private fun SettingsSectionHeader(title: String) {
    Text(
        text = title.uppercase(),
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.primary,
        letterSpacing = UppercaseLabelTracking,
        modifier = Modifier
            .padding(start = Spacing.xs, top = Spacing.xs)
            .semantics { heading() }
    )
}

@Composable
private fun StatGridItem(modifier: Modifier, label: String, value: String) {
    Column(
        modifier = modifier
            .clip(MaterialTheme.shapes.small)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .padding(Spacing.md),
        horizontalAlignment = Alignment.Start
    ) {
        Text(
            text = value,
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontWeight = FontWeight.Medium,
            letterSpacing = UppercaseLabelTracking
        )
    }
}

/**
 * Asks for the optional backup passphrase. A blank passphrase still exports plain JSON, as it always
 * has; the dialog now says plainly what that means (DF-Q-008).
 */
@Composable
internal fun ExportPassphraseDialog(
    passphrase: String,
    onPassphraseChange: (String) -> Unit,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_backup_passphrase_title), fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                Text(
                    text = stringResource(R.string.settings_backup_passphrase_hint),
                    style = MaterialTheme.typography.bodyMedium
                )
                Text(
                    text = stringResource(R.string.settings_backup_plain_warning),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
                OutlinedTextField(
                    value = passphrase,
                    onValueChange = onPassphraseChange,
                    label = { Text(stringResource(R.string.settings_backup_passphrase_import_hint)) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(onClick = onConfirm) {
                Text(stringResource(R.string.settings_backup_passphrase_confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.settings_wipe_cancel))
            }
        }
    )
}
