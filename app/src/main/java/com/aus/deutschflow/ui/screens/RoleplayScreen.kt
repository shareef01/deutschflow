package com.aus.deutschflow.ui.screens

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aus.deutschflow.data.model.RoleplayScenario
import com.aus.deutschflow.data.model.RoleplayScenarioCatalog
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import com.aus.deutschflow.R
import com.aus.deutschflow.ui.components.DeviceSpeechSettingsButton
import com.aus.deutschflow.ui.components.ErrorBanner
import com.aus.deutschflow.ui.components.GlassTextField
import com.aus.deutschflow.ui.components.GlassmorphicCard
import com.aus.deutschflow.ui.components.isAtConversationBottom
import com.aus.deutschflow.ui.components.openDeviceSpeechSettings
import kotlinx.coroutines.launch
import com.aus.deutschflow.ui.theme.*
import com.aus.deutschflow.ui.viewmodel.ChatMessage
import com.aus.deutschflow.ui.viewmodel.RoleplayViewModel
import com.aus.deutschflow.util.PermissionState
import com.aus.deutschflow.util.openAppSettings
import com.aus.deutschflow.util.recordAudioPermissionState

@Composable
fun RoleplayScreen(
    viewModel: RoleplayViewModel = hiltViewModel(),
    onOpenAppSettings: () -> Unit = {}
) {
    val messages by viewModel.messages.collectAsStateWithLifecycle()
    val conversationReady by viewModel.conversationReady.collectAsStateWithLifecycle()
    val isStarting by viewModel.isStarting.collectAsStateWithLifecycle()
    val isListening by viewModel.isListening.collectAsStateWithLifecycle()
    val isProcessing by viewModel.isProcessing.collectAsStateWithLifecycle()
    val isRecognizing by viewModel.isRecognizing.collectAsStateWithLifecycle()
    val partialText by viewModel.partialText.collectAsStateWithLifecycle()
    val error by viewModel.error.collectAsStateWithLifecycle()
    val errorNeedsSettings by viewModel.errorNeedsSettings.collectAsStateWithLifecycle()
    val hasApiKey by viewModel.hasApiKey.collectAsStateWithLifecycle()
    val ttsError by viewModel.ttsError.collectAsStateWithLifecycle()
    val recognitionError by viewModel.errorState.collectAsStateWithLifecycle()
    val errorOffersDeviceSettings by viewModel.errorOffersDeviceSettings.collectAsStateWithLifecycle()
    val permissionDenied by viewModel.permissionDenied.collectAsStateWithLifecycle()
    val selectedScenario by viewModel.selectedScenario.collectAsStateWithLifecycle()
    val haptic = LocalHapticFeedback.current
    val context = LocalContext.current

    var pendingScenarioId by rememberSaveable { mutableStateOf<String?>(null) }
    var showRestartConfirm by rememberSaveable { mutableStateOf(false) }

    // Roleplay was the one recording entry point with no permission handling at all:
    // the mic button went straight to the recogniser, so on a fresh install - or after
    // a revoke, or entering this tab first - tapping it raised a SecurityException
    // surfaced as a generic error, with no prompt and no route to Settings. Practice and
    // Transcript both already request it; this brings Roleplay in line.
    var askedForPermission by rememberSaveable { mutableStateOf(false) }
    var permissionRequestInProgress by remember { mutableStateOf(false) }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        permissionRequestInProgress = false
        if (granted) {
            viewModel.startListening()
        } else {
            // A transient denial still reports the error text; a permanent one is
            // surfaced by requestMicThenListen as a Settings affordance below.
            viewModel.onPermissionDenied()
        }
    }

    /** Mirrors Practice and Transcript: check, then ask again or offer Settings. */
    val requestMicThenListen: () -> Unit = {
        when (context.recordAudioPermissionState(askedForPermission)) {
            PermissionState.GRANTED -> viewModel.startListening()
            PermissionState.REQUESTABLE -> {
                askedForPermission = true
                permissionRequestInProgress = true
                micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            }
            PermissionState.DENIED_PERMANENTLY -> viewModel.onPermissionDenied()
        }
    }

    var showScenarioMenu by remember { mutableStateOf(false) }

    val listState = rememberLazyListState()

    // Used by the "jump to latest" control.
    val scope = rememberCoroutineScope()

    /**
     * Whether the conversation should follow its own tail.
     *
     * The list used to scroll to the bottom whenever a message arrived, which pulled
     * a reader away from whatever they had scrolled back to re-read. Now it follows
     * only a reader who was already at the end, and one who is not gets the "jump to
     * latest" control instead of losing their place.
     *
     * The latch is updated only when scrolling *settles* — by the reader or by us —
     * because the frames in between are not a position anybody chose. That is what
     * keeps our own `animateScrollToItem` from reading as "the reader scrolled away"
     * halfway through its animation.
     */
    var autoFollow by remember { mutableStateOf(true) }

    val atBottom by remember(listState) {
        derivedStateOf {
            val info = listState.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()
            isAtConversationBottom(
                lastVisibleIndex = last?.index ?: -1,
                lastVisibleOffset = last?.offset ?: 0,
                lastVisibleSize = last?.size ?: 0,
                totalItems = info.totalItemsCount,
                viewportEndOffset = info.viewportEndOffset
            )
        }
    }

    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress }
            .collect { scrolling -> if (!scrolling) autoFollow = atBottom }
    }

    // Whether the reader, rather than the app, was the last to scroll the list.
    var readerScrolled by remember { mutableStateOf(false) }

    LaunchedEffect(listState) {
        listState.interactionSource.interactions
            .collect { if (it is DragInteraction.Start) readerScrolled = true }
    }

    suspend fun scrollToLatest() {
        readerScrolled = false
        listState.animateScrollToItem(messages.size - 1)
    }

    LaunchedEffect(messages.size, isProcessing) {
        // The list goes on gliding after a flick, and the latch above still holds the
        // answer from before it. Compose would let our scroll cut the glide short and
        // take the reader back to the end, so leave it alone: the latch is right again
        // once the list settles.
        val readerIsScrolling = readerScrolled && listState.isScrollInProgress
        if (autoFollow && !readerIsScrolling && messages.isNotEmpty()) scrollToLatest()
    }
    // Open a scene only if there is nothing to come back to. The decision belongs
    // to the ViewModel: the saved conversation is read asynchronously, so this
    // composes while `messages` is still empty and used to start a new scene over
    // the one the user left.
    LifecycleStartEffect(viewModel) {
        viewModel.dismissTtsError()
        viewModel.openScenarioIfEmpty(selectedScenario.id)
        onStopOrDispose { viewModel.onLeavingScreen() }
    }

    // imePadding: the composer is at the bottom, and the keyboard would cover it.
    Column(modifier = Modifier.fillMaxSize().imePadding()) {
        // Scenario Header Bar
        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = MaterialTheme.colorScheme.surfaceContainer,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = Spacing.md, vertical = Spacing.xs),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Box(modifier = Modifier.weight(1f)) {
                    Column(
                        modifier = Modifier
                            .clickable(enabled = conversationReady && !isProcessing) { showScenarioMenu = true }
                            .padding(vertical = 4.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "${stringResource(R.string.roleplay_tab).uppercase()} • ${selectedScenario.cefrLevel}",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary,
                                letterSpacing = UppercaseLabelTracking
                            )
                            Icon(
                                imageVector = Icons.Default.ArrowDropDown,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                        Text(
                            text = stringResource(selectedScenario.titleRes),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }

                    DropdownMenu(
                        expanded = showScenarioMenu,
                        onDismissRequest = { showScenarioMenu = false }
                    ) {
                        RoleplayScenarioCatalog.SCENARIOS.forEach { scenario ->
                            DropdownMenuItem(
                                text = {
                                    Column {
                                        Text(
                                            text = "${stringResource(scenario.titleRes)} (${scenario.cefrLevel})",
                                            fontWeight = if (scenario.id == selectedScenario.id) FontWeight.Bold else FontWeight.Normal,
                                            color = if (scenario.id == selectedScenario.id) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                                        )
                                        Text(
                                            text = stringResource(scenario.contextRes),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                },
                                onClick = {
                                    showScenarioMenu = false
                                    if (scenario.id == selectedScenario.id) {
                                        if (messages.isEmpty()) viewModel.selectScenario(scenario)
                                    } else if (messages.isNotEmpty()) {
                                        pendingScenarioId = scenario.id
                                    } else {
                                        viewModel.selectScenario(scenario)
                                    }
                                }
                            )
                        }
                    }
                }

                IconButton(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        if (messages.isNotEmpty()) {
                            showRestartConfirm = true
                        } else {
                            viewModel.startSession(selectedScenario.id)
                        }
                    },
                    // Restarting mid-turn cleared the table and the list, then had
                    // its own opening line swallowed by the in-flight guard - so the
                    // reply to the *old* scene arrived as the new scene's first
                    // message, with no greeting before it. The web port disables the
                    // button for the same reason.
                    enabled = conversationReady && !isProcessing,
                    // No explicit size: below 48dp it also shrank the touch target,
                    // which IconButton otherwise keeps at the accessible minimum.
                ) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = stringResource(R.string.roleplay_restart_session),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }

        ScenarioBrief(selectedScenario)

        ErrorBanner(
            message = ttsError,
            modifier = Modifier.padding(horizontal = Spacing.md, vertical = Spacing.xs)
        )

        // Conversation Chat Timeline
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize(),
            contentPadding = PaddingValues(horizontal = Spacing.md, vertical = Spacing.md),
            verticalArrangement = Arrangement.spacedBy(Spacing.md)
        ) {
            // Keyed by position and role. The list is append-only, so an index is
            // stable for the life of a message; itemsIndexed rather than indexOf in a
            // key lambda, which would be a linear scan per row on every composition.
            itemsIndexed(messages, key = { index, message -> "$index-${message.role}" }) { _, message ->
                ChatBubble(message, onSpeak = { viewModel.speak(it) })
            }

            if (isProcessing) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(start = Spacing.sm),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp,
                            color = AppTheme.colors.azureGlow
                        )
                        Spacer(modifier = Modifier.width(Spacing.sm))
                        Text(
                            text = stringResource(R.string.roleplay_thinking_status),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            error?.let { message ->
                item {
                    GlassmorphicCard(
                        modifier = Modifier.fillMaxWidth(),
                        contentPadding = PaddingValues(Spacing.md)
                    ) {
                        Text(
                            text = message,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                        Spacer(modifier = Modifier.height(Spacing.xs))
                        if (errorNeedsSettings) {
                            TextButton(onClick = onOpenAppSettings) {
                                Text(stringResource(R.string.action_open_settings))
                            }
                        } else {
                            TextButton(onClick = { viewModel.retry() }) {
                                Text(stringResource(R.string.roleplay_retry))
                            }
                        }
                    }
                }
            }

            // Recognition-side failures (no speech heard, engine error) never reach
            // the AI error above, and the turn they ate never appears in the chat.
            // Show them so a failed turn is an explained dead end, not a silent one;
            // retrying is just tapping the microphone again.
            recognitionError?.let { message ->
                item {
                    ErrorBanner(
                        message = message,
                        action = when {
                            permissionDenied -> {
                                {
                                    TextButton(onClick = { context.openAppSettings() }) {
                                        Text(stringResource(R.string.action_open_settings))
                                    }
                                }
                            }
                            errorOffersDeviceSettings -> {
                                { DeviceSpeechSettingsButton(onClick = { openDeviceSpeechSettings(context) }) }
                            }
                            else -> null
                        }
                    )
                }
            }
        }

            // Offered only when the reader has scrolled away from the end — the same
            // condition that stops the list from following on its own.
            if (!autoFollow && messages.isNotEmpty()) {
                Surface(
                    onClick = {
                        scope.launch { scrollToLatest() }
                    },
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    contentColor = MaterialTheme.colorScheme.primary,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    shadowElevation = 4.dp,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = Spacing.sm)
                        .heightIn(min = 48.dp)
                ) {
                    Box(
                        modifier = Modifier.padding(horizontal = Spacing.md, vertical = Spacing.sm),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = stringResource(R.string.roleplay_jump_to_latest),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }

        RoleplayComposer(
            isStarting = isStarting,
            isListening = isListening,
            isProcessing = isProcessing || isRecognizing,
            composerEnabled = conversationReady && hasApiKey && !(errorNeedsSettings && messages.isEmpty()),
            partialText = partialText,
            onMicClick = {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                if (isStarting || isListening) viewModel.stopListeningAndSend()
                else if (!permissionRequestInProgress) requestMicThenListen()
            },
            onSend = { text ->
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                viewModel.sendInput(text)
            }
        )
    }

    val pendingScenario = pendingScenarioId?.let { RoleplayScenarioCatalog.findByIdOrTitle(it) }
    if (pendingScenario != null || showRestartConfirm) {
        AlertDialog(
            onDismissRequest = {
                pendingScenarioId = null
                showRestartConfirm = false
            },
            title = {
                Text(
                    text = stringResource(R.string.roleplay_reset_title),
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Text(
                    text = if (pendingScenario != null) {
                        stringResource(
                            R.string.roleplay_reset_switch_body,
                            stringResource(pendingScenario.titleRes)
                        )
                    } else {
                        stringResource(R.string.roleplay_reset_restart_body)
                    }
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val next = pendingScenario
                        pendingScenarioId = null
                        showRestartConfirm = false
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        if (next != null) {
                            viewModel.selectScenario(next)
                        } else {
                            viewModel.startSession(selectedScenario.id)
                        }
                    }
                ) {
                    Text(stringResource(R.string.roleplay_reset_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    pendingScenarioId = null
                    showRestartConfirm = false
                }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }
}

/**
 * Where the learner is and what they are trying to do. One line until it is asked
 * for, so a long conversation keeps the room.
 */
@Composable
private fun ScenarioBrief(scenario: RoleplayScenario) {
    // Keyed by scenario: a new scene starts with its brief folded again.
    var expanded by rememberSaveable(scenario.id) { mutableStateOf(false) }
    val goalsLabel = stringResource(R.string.roleplay_your_goals)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClickLabel = goalsLabel) { expanded = !expanded }
            .heightIn(min = 48.dp)
            .padding(horizontal = Spacing.md, vertical = Spacing.sm)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(scenario.contextRes),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = if (expanded) Int.MAX_VALUE else 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Spacer(modifier = Modifier.width(Spacing.sm))
            Text(
                text = goalsLabel,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary
            )
            Icon(
                imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp)
            )
        }
        AnimatedVisibility(visible = expanded) {
            Column(
                modifier = Modifier.padding(top = Spacing.xs),
                verticalArrangement = Arrangement.spacedBy(Spacing.xs)
            ) {
                scenario.goalRes.forEach { goal ->
                    Text(
                        text = "• " + stringResource(goal),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}

/**
 * One row: microphone, text field, send. Speaking used to be the only way to take a
 * turn, so a learner in a quiet office, or with no German recognition pack installed,
 * could not take part at all; everything after recognition only needs a string.
 *
 * The field stays editable while the reply is on its way, so the next line can be
 * drafted; only sending waits. It locks while listening, because a typed turn and a
 * spoken one would otherwise race to the same slot.
 */
@Composable
private fun RoleplayComposer(
    isStarting: Boolean,
    isListening: Boolean,
    isProcessing: Boolean,
    composerEnabled: Boolean,
    partialText: String,
    onMicClick: () -> Unit,
    onSend: (String) -> Unit
) {
    var typedText by rememberSaveable { mutableStateOf("") }
    val canSend = composerEnabled && typedText.isNotBlank() && !isProcessing && !isStarting && !isListening
    val send = {
        if (canSend) {
            onSend(typedText)
            typedText = ""
        }
    }
    val placeholder = stringResource(R.string.roleplay_type_placeholder)
    val micLabel = stringResource(
        when {
            isStarting -> R.string.speech_cancel_start
            isListening -> R.string.roleplay_send_turn
            else -> R.string.roleplay_start_speaking
        }
    )

    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Spacing.md, vertical = Spacing.sm)
        ) {
            if (isStarting || isListening) {
                Text(
                    text = if (isStarting) stringResource(R.string.speech_starting)
                    else partialText.ifBlank { stringResource(R.string.practice_waiting) },
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (partialText.isBlank()) MaterialTheme.colorScheme.onSurfaceVariant
                    else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(bottom = Spacing.sm)
                )
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
            ) {
                FilledIconButton(
                    onClick = onMicClick,
                    enabled = composerEnabled && !isProcessing,
                    modifier = Modifier.size(48.dp),
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = if (isListening) MaterialTheme.colorScheme.errorContainer
                        else MaterialTheme.colorScheme.primary,
                        contentColor = if (isListening) MaterialTheme.colorScheme.onErrorContainer
                        else MaterialTheme.colorScheme.onPrimary
                    )
                ) {
                    Icon(
                        imageVector = if (isStarting || isListening) Icons.Default.Stop else Icons.Default.Mic,
                        contentDescription = micLabel
                    )
                }
                GlassTextField(
                    value = typedText,
                    onValueChange = { typedText = it },
                    modifier = Modifier
                        .weight(1f)
                        .semantics { contentDescription = placeholder },
                    placeholder = placeholder,
                    enabled = composerEnabled && !isStarting && !isListening,
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Sentences,
                        imeAction = ImeAction.Send
                    ),
                    keyboardActions = KeyboardActions(onSend = { send() }),
                    minHeight = 48.dp
                )
                IconButton(
                    onClick = send,
                    enabled = canSend,
                    colors = IconButtonDefaults.iconButtonColors(
                        contentColor = MaterialTheme.colorScheme.primary
                    )
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.Send,
                        contentDescription = stringResource(R.string.roleplay_send)
                    )
                }
            }
        }
    }
}

@Composable
private fun ChatBubble(message: ChatMessage, onSpeak: (String) -> Unit) {
    val isAI = message.role == "assistant"
    val haptic = LocalHapticFeedback.current
    var showTranslation by rememberSaveable(message.content) { mutableStateOf(false) }

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (isAI) Alignment.Start else Alignment.End
    ) {
        Surface(
            shape = RoundedCornerShape(
                topStart = 16.dp,
                topEnd = 16.dp,
                bottomStart = if (isAI) 4.dp else 16.dp,
                bottomEnd = if (isAI) 16.dp else 4.dp
            ),
            color = if (isAI) MaterialTheme.colorScheme.surfaceContainerHigh
            else MaterialTheme.colorScheme.primaryContainer,
            border = BorderStroke(
                1.dp,
                if (isAI) MaterialTheme.colorScheme.outlineVariant
                else MaterialTheme.colorScheme.primary.copy(alpha = 0.3f)
            ),
            modifier = Modifier.widthIn(max = 300.dp)
        ) {
            Column(modifier = Modifier.padding(horizontal = Spacing.md, vertical = Spacing.sm)) {
                Text(
                    text = message.content,
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (isAI) MaterialTheme.colorScheme.onSurface
                    else MaterialTheme.colorScheme.onPrimaryContainer
                )

                if (isAI && !message.translation.isNullOrBlank()) {
                    AnimatedVisibility(visible = showTranslation) {
                        Column {
                            Spacer(modifier = Modifier.height(Spacing.xs))
                            HorizontalDivider(
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                                thickness = 0.5.dp
                            )
                            Spacer(modifier = Modifier.height(Spacing.xs))
                            Text(
                                text = message.translation,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }

        if (isAI) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(start = Spacing.xs, top = 2.dp)
            ) {
                IconButton(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onSpeak(message.content)
                    },
                    // No explicit size: below 48dp it also shrank the touch target,
                    // which IconButton otherwise keeps at the accessible minimum.
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.VolumeUp,
                        contentDescription = stringResource(R.string.roleplay_speak_message),
                        modifier = Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.primary
                    )
                }

                if (!message.translation.isNullOrBlank()) {
                    TextButton(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            showTranslation = !showTranslation
                        },
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) {
                        Text(
                            text = stringResource(
                                if (showTranslation) R.string.roleplay_hide_translation
                                else R.string.roleplay_show_translation
                            ),
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                }
            }
        }
    }
}

