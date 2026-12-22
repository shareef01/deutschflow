package com.aus.deutschflow.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SearchOff
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.AutoStories
import androidx.compose.material3.TextButton
import androidx.compose.material3.*
import androidx.compose.material3.windowsizeclass.WindowSizeClass
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.runtime.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import com.aus.deutschflow.R
import com.aus.deutschflow.data.local.entities.NO_ARTICLE
import com.aus.deutschflow.data.local.entities.VocabularyEntity
import com.aus.deutschflow.ui.viewmodel.VocabularyViewModel
import com.aus.deutschflow.ui.viewmodel.VocabularySort
import com.aus.deutschflow.ui.components.EmptyState
import com.aus.deutschflow.ui.components.ErrorBanner
import com.aus.deutschflow.ui.components.SearchInput
import com.aus.deutschflow.ui.theme.motionDuration
import com.aus.deutschflow.ui.theme.Motion
import com.aus.deutschflow.ui.theme.ActionButtonHeight
import com.aus.deutschflow.ui.theme.SelectionDefaults
import com.aus.deutschflow.ui.theme.AppTheme
import com.aus.deutschflow.ui.theme.Spacing
import com.aus.deutschflow.ui.theme.glassSurface
import kotlinx.coroutines.launch
import com.aus.deutschflow.ui.components.OnLeavingScreen
import kotlinx.coroutines.delay

@Composable
fun VocabularyScreen(
    windowSizeClass: WindowSizeClass,
    /** A word to open on arrival - the daily notification's or the widget's. */
    openWordId: Int? = null,
    onWordOpened: () -> Unit = {},
    onDetailVisibilityChange: (Boolean) -> Unit = {},
    viewModel: VocabularyViewModel = hiltViewModel()
) {
    val vocabularyList by viewModel.vocabularyList.collectAsStateWithLifecycle()
    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
    val sortMode by viewModel.sortMode.collectAsStateWithLifecycle()
    val allVocabulary by viewModel.allVocabulary.collectAsStateWithLifecycle()
    val ttsError by viewModel.ttsError.collectAsStateWithLifecycle()
    val writeError by viewModel.error.collectAsStateWithLifecycle()

    // Ids rather than entities, and saveable rather than remembered: VocabularyEntity
    // is not Parcelable, and rotating used to drop whichever word was open and
    // discard anything half-typed into the edit dialog.
    var editingId by rememberSaveable { mutableStateOf<Int?>(null) }
    var selectedId by rememberSaveable { mutableStateOf<Int?>(null) }
    var isAdding by rememberSaveable { mutableStateOf(false) }

    // Taken as the selection and handed back at once, so it opens the word one time
    // rather than pinning it open. By id: the list may arrive a frame later, and the
    // detail resolves when it does - or not at all, if the word has since been deleted.
    LaunchedEffect(openWordId) {
        if (openWordId != null) {
            selectedId = openWordId
            onWordOpened()
        }
    }

    val selectedItem = vocabularyList.firstOrNull { it.id == selectedId }
    val editingItem = vocabularyList.firstOrNull { it.id == editingId }

    // The model's own example when the word came from a translation, and a generated
    // one only for words typed in by hand.
    //
    // Held per word: the generator picks at random, so composing it inline would
    // reshuffle the sentence on every recomposition. Keyed on the resolved word
    // rather than on selectedId, because the list arrives a frame after a restored
    // id does - keying on the id alone left the sentence permanently blank after a
    // rotation.
    val exampleSentence = remember(selectedItem?.germanText, selectedItem?.exampleSentence) {
        selectedItem?.run {
            exampleSentence.ifBlank { viewModel.exampleFor(germanText) }
        }.orEmpty()
    }

    LaunchedEffect(Unit) { viewModel.dismissTtsError() }

    // The voice is a @Singleton and outlives this screen; without this a word
    // spoken here keeps playing after the user switches tabs or backgrounds the
    // app. Same discipline the recording screens apply to the microphone.
    OnLeavingScreen { viewModel.stopSpeaking() }

    // Undo rather than a confirmation dialog: a confirmation taxes every deletion to
    // protect the rare mistaken one, where Undo costs nothing until it is needed.
    // Same pattern History already uses for transcripts.
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val deletedMessage = stringResource(R.string.library_word_deleted)
    val undoLabel = stringResource(R.string.action_undo)

    val onDeleteWithUndo: (VocabularyEntity) -> Unit = { word ->
        viewModel.deleteVocabulary(word)
        // Closing the detail pane too, if the deleted word was the one open in it.
        if (selectedId == word.id) selectedId = null
        scope.launch {
            val result = snackbarHostState.showSnackbar(
                message = deletedMessage,
                actionLabel = undoLabel
            )
            if (result == SnackbarResult.ActionPerformed) viewModel.restoreVocabulary(word)
        }
    }

    val isExpanded = windowSizeClass.widthSizeClass == WindowWidthSizeClass.Expanded

    LaunchedEffect(isExpanded, selectedItem != null) {
        onDetailVisibilityChange(!isExpanded && selectedItem != null)
    }

    // On a compact width the detail view is a state swap inside this destination
    // rather than a destination of its own, so without this the system back gesture
    // leaves the library altogether instead of closing the word.
    BackHandler(enabled = !isExpanded && selectedItem != null) {
        selectedId = null
    }

    Box(modifier = Modifier.fillMaxSize()) {
    Column(modifier = Modifier.fillMaxSize()) {
        // Speak buttons sit in both the list rows and the detail pane, so the banner
        // goes above whichever of the two is currently showing.
        // A failed write outranks a failed voice: one means the library did not
        // change, the other means a word was not read aloud.
        ErrorBanner(
            writeError?.let { stringResource(it) } ?: ttsError,
            modifier = Modifier.padding(horizontal = 16.dp)
        )

        // Cleared once the user has had a chance to read it, so it does not outlive
        // the action that caused it - the same rule the recogniser's timed reset uses.
        LaunchedEffect(writeError) {
            if (writeError != null) {
                delay(ERROR_VISIBLE_MS)
                viewModel.dismissError()
            }
        }

        if (isExpanded) {
            Row(modifier = Modifier.fillMaxSize()) {
                Column(modifier = Modifier.weight(1f).padding(end = Spacing.sm)) {
                    VocabularyListContent(
                        searchQuery = searchQuery,
                        onSearchChange = { viewModel.setSearchQuery(it) },
                        vocabularyList = vocabularyList,
                        statsList = allVocabulary,
                        sortMode = sortMode,
                        onSortChange = { viewModel.setSortMode(it) },
                        onItemClick = { selectedId = it.id },
                        onEdit = { editingId = it.id },
                        onDelete = onDeleteWithUndo,
                        onSpeak = { viewModel.speak(it) },
                        onAdd = { isAdding = true }
                    )
                }
                // The same hairline the navigation bar uses for its divider: the one
                // divider language in the app.
                VerticalDivider(
                    thickness = Dp.Hairline,
                    color = MaterialTheme.colorScheme.outlineVariant
                )
                Column(modifier = Modifier.weight(1f).padding(end = Spacing.sm)) {
                    VocabularyDetailScreen(
                        item = selectedItem,
                        exampleSentence = exampleSentence,
                        onClose = { selectedId = null },
                        onEdit = { editingId = it.id },
                        onDelete = onDeleteWithUndo,
                        // The list stays beside it, so there is nothing to go back to.
                        showBack = false,
                        onSpeak = { viewModel.speak(it) }
                    )
                }
            }
        } else {
            val fade = motionDuration(Motion.STANDARD)
            AnimatedContent(
                targetState = selectedItem != null,
                transitionSpec = { fadeIn(tween(fade)) togetherWith fadeOut(tween(fade)) },
                label = "vocabContent"
            ) { isDetailVisible ->
                if (isDetailVisible) {
                    VocabularyDetailScreen(
                        item = selectedItem,
                        exampleSentence = exampleSentence,
                        onClose = { selectedId = null },
                        onEdit = { editingId = it.id },
                        onDelete = onDeleteWithUndo,
                        onSpeak = { viewModel.speak(it) }
                    )
                } else {
                    VocabularyListContent(
                        searchQuery = searchQuery,
                        onSearchChange = { viewModel.setSearchQuery(it) },
                        vocabularyList = vocabularyList,
                        statsList = allVocabulary,
                        sortMode = sortMode,
                        onSortChange = { viewModel.setSortMode(it) },
                        onItemClick = { selectedId = it.id },
                        onEdit = { editingId = it.id },
                        onDelete = onDeleteWithUndo,
                        onSpeak = { viewModel.speak(it) },
                        onAdd = { isAdding = true }
                    )
                }
            }
        }
    }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = Spacing.md)
        )
    }

    if (editingItem != null) {
        EditVocabularyDialog(
            item = editingItem,
            onDismiss = { editingId = null },
            onSave = { updatedItem ->
                viewModel.updateVocabulary(updatedItem)
                editingId = null
            }
        )
    }

    if (isAdding) {
        AddVocabularyDialog(
            onDismiss = { isAdding = false },
            onSave = { german, english, article ->
                viewModel.addVocabulary(german, english, article)
                isAdding = false
            }
        )
    }
}

@Composable
private fun VocabularyListContent(
    searchQuery: String,
    onSearchChange: (String) -> Unit,
    vocabularyList: List<VocabularyEntity>,
    statsList: List<VocabularyEntity>,
    sortMode: VocabularySort,
    onSortChange: (VocabularySort) -> Unit,
    onItemClick: (VocabularyEntity) -> Unit,
    onEdit: (VocabularyEntity) -> Unit,
    onDelete: (VocabularyEntity) -> Unit,
    onSpeak: (String) -> Unit,
    onAdd: () -> Unit
) {
    val haptic = LocalHapticFeedback.current

    // The screen had one emptiness where it needed two. `vocabularyList` is empty
    // both when the library holds nothing and when a search matched nothing, and
    // the header was drawn for both - which is how three zeroes and a pair of sort
    // chips ended up sitting above "Your library is empty", offering to sort and
    // count things that do not exist.
    val libraryIsEmpty = statsList.isEmpty()

    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = Spacing.md)
                .imePadding()
        ) {
            Spacer(modifier = Modifier.height(Spacing.sm))

            if (!libraryIsEmpty) {
            // The same glass input History uses - one component, one stroke.
            SearchInput(
                value = searchQuery,
                onValueChange = onSearchChange,
                modifier = Modifier.fillMaxWidth(),
                placeholder = stringResource(R.string.library_search_hint)
            )

            Spacer(modifier = Modifier.height(Spacing.sm))

            // What the library holds, in three real numbers: words, multi-word
            // phrases, and how many carry the model's example sentence. Nothing is
            // invented here - these are counts of what is actually stored.
            VocabularyStatsStrip(statsList)

            Spacer(modifier = Modifier.height(Spacing.sm))

            // Order the rows by recency or by the German word. Search stays in the
            // field above; this only changes order, so the two never fight.
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // The chips scroll sideways instead of squeezing the add button off-screen at large font
                // sizes or narrow widths; the button always keeps its full 48 dp.
                Row(
                    modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FilterChip(
                        selected = sortMode == VocabularySort.NEWEST,
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onSortChange(VocabularySort.NEWEST)
                        },
                        label = { Text(stringResource(R.string.library_sort_newest)) },
                        colors = SelectionDefaults.filterChipColors()
                    )
                    FilterChip(
                        selected = sortMode == VocabularySort.ALPHABETICAL,
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onSortChange(VocabularySort.ALPHABETICAL)
                        },
                        label = { Text(stringResource(R.string.library_sort_alphabetical)) },
                        colors = SelectionDefaults.filterChipColors()
                    )
                }
                // Lives in the header, not over the list: a floating button sat on top of the
                // rows' "More actions" and could hide it in portrait and in landscape (DF-Q-010).
                FilledIconButton(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onAdd()
                    },
                    modifier = Modifier.size(48.dp),
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary
                    )
                ) {
                    Icon(Icons.Default.Add, contentDescription = stringResource(R.string.library_add_word))
                }
            }

            Spacer(modifier = Modifier.height(Spacing.sm))
            }

            val listFade = motionDuration(Motion.STANDARD)
            AnimatedContent(
                targetState = vocabularyList.isEmpty(),
                transitionSpec = { fadeIn(tween(listFade)) togetherWith fadeOut(tween(listFade)) },
                label = "vocabList"
            ) { isEmpty ->
                if (isEmpty && !libraryIsEmpty) {
                    // A search that matched nothing is not an empty library, and
                    // saying "Your library is empty" over a library that holds
                    // fifty words is simply false. The way out is the query, so
                    // that is what the action clears.
                    EmptyState(
                        icon = Icons.Default.SearchOff,
                        message = stringResource(R.string.library_no_match_title),
                        description = stringResource(R.string.library_no_match_body, searchQuery),
                        action = {
                            TextButton(onClick = { onSearchChange("") }) {
                                Text(stringResource(R.string.library_clear_search))
                            }
                        }
                    )
                } else if (isEmpty) {
                    EmptyState(
                        icon = Icons.Default.AutoStories,
                        message = stringResource(R.string.library_empty_title),
                        // The library no longer depends on a working API key, so say so.
                        description = stringResource(R.string.library_empty_body),
                        // Named, and in the middle of the screen. The `+` in the
                        // corner was the only way in, and an unlabelled icon is a
                        // guess - especially as the body text says "Add a word"
                        // while pointing at nothing.
                        action = if (libraryIsEmpty) {
                            {
                                Button(
                                    onClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        onAdd()
                                    },
                                    modifier = Modifier.heightIn(min = ActionButtonHeight),
                                    shape = MaterialTheme.shapes.medium
                                ) {
                                    Icon(Icons.Default.Add, contentDescription = null)
                                    Spacer(modifier = Modifier.width(Spacing.sm))
                                    Text(stringResource(R.string.library_add_word))
                                }
                            }
                        } else null
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(Spacing.sm),
                        contentPadding = PaddingValues(bottom = Spacing.md)
                    ) {
                        items(vocabularyList, key = { it.id }) { item ->
                            VocabularyItem(
                                item = item,
                                onOpen = { onItemClick(item) },
                                onEdit = { onEdit(item) },
                                onDelete = { onDelete(item) },
                                onSpeak = { onSpeak(item.germanText) }
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Three real counts of what the library holds, in one quiet card: words, multi-word
 * phrases, and how many carry the model's example sentence. Real numbers only —
 * nothing here invents a status the app does not yet track.
 */
@Composable
private fun VocabularyStatsStrip(vocabularyList: List<VocabularyEntity>) {
    val words = vocabularyList.size
    val phrases = vocabularyList.count { it.germanText.trim().contains(' ') }
    val withExample = vocabularyList.count { it.exampleSentence.isNotBlank() }

    Box(modifier = Modifier.fillMaxWidth().glassSurface(shape = MaterialTheme.shapes.medium)) {
        Row(modifier = Modifier.padding(horizontal = Spacing.md, vertical = Spacing.sm)) {
            StatCell(Modifier.weight(1f), words.toString(), stringResource(R.string.library_stat_words))
            StatCell(Modifier.weight(1f), phrases.toString(), stringResource(R.string.library_stat_phrases))
            StatCell(Modifier.weight(1f), withExample.toString(), stringResource(R.string.library_stat_examples))
        }
    }
}

@Composable
private fun StatCell(modifier: Modifier, value: String, label: String) {
    val maxLabelLines = if (LocalDensity.current.fontScale >= 1.5f) 2 else 1
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = maxLabelLines,
            overflow = TextOverflow.Ellipsis,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center
        )
    }
}

@Composable
private fun VocabularyItem(
    item: VocabularyEntity,
    onOpen: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onSpeak: () -> Unit
) {
    val haptic = LocalHapticFeedback.current

    // Glass, like the history rows: the two content lists are the same kind of
    // thing, so they sit on the same surface. A solid card here was the one
    // panel left over from the pre-glass design pass.
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .glassSurface()
            .clickable {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onOpen()
            }
    ) {
        Row(
            modifier = Modifier
                .padding(start = Spacing.md, top = Spacing.sm, end = Spacing.sm, bottom = Spacing.sm)
                .fillMaxWidth(),
            // Top, not centre. Entries are whole sentences, so the text block is
            // often three lines tall and the controls sat stranded in the middle of
            // it, reading as though they belonged to the second line.
            verticalAlignment = Alignment.Top
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(top = Spacing.sm, end = Spacing.sm)
            ) {
                // The German first and loudest, its article as quiet grammar beside
                // it, the meaning underneath: three things, three weights. Mirrors
                // VocabularyItem in web/src/app/(app)/vocabulary/page.tsx.
                val article = item.displayArticle()
                Row(verticalAlignment = Alignment.Bottom) {
                    if (article != null) {
                        Text(
                            text = article,
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.alignByBaseline()
                        )
                        Spacer(modifier = Modifier.width(Spacing.sm))
                    }
                    Text(
                        text = item.germanText,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.alignByBaseline()
                    )
                }
                Spacer(modifier = Modifier.height(2.dp))
                val plural = item.plural.trim()
                Text(
                    text = buildAnnotatedString {
                        append(item.englishTranslation)
                        if (plural.isNotEmpty()) {
                            withStyle(SpanStyle(color = AppTheme.colors.onSurfaceMuted)) {
                                append("  ·  ")
                                // Non-breaking, so a long meaning wraps the whole
                                // "Plural: Feierabende" to the next line rather than
                                // leaving "Plural:" stranded at the end of this one.
                                append(stringResource(R.string.word_sheet_plural, plural).replace(' ', ' '))
                            }
                        }
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            IconButton(onClick = {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                onSpeak()
            }) {
                Icon(
                    imageVector = Icons.Default.PlayArrow,
                    contentDescription = stringResource(R.string.action_speak),
                    tint = MaterialTheme.colorScheme.primary
                )
            }

            // Edit and delete move behind a menu. Three competing targets crowded the
            // text, and the one that destroys a word without asking was the easiest
            // of them to hit by accident.
            Box {
                var menuOpen by rememberSaveable { mutableStateOf(false) }

                IconButton(onClick = { menuOpen = true }) {
                    Icon(
                        imageVector = Icons.Default.MoreVert,
                        contentDescription = stringResource(R.string.library_more_actions),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.action_edit)) },
                        leadingIcon = { Icon(Icons.Default.Edit, contentDescription = null) },
                        onClick = {
                            menuOpen = false
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onEdit()
                        }
                    )
                    DropdownMenuItem(
                        text = {
                            Text(
                                stringResource(R.string.action_delete),
                                color = MaterialTheme.colorScheme.error
                            )
                        },
                        leadingIcon = {
                            Icon(
                                Icons.Default.Delete,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error
                            )
                        },
                        onClick = {
                            menuOpen = false
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            onDelete()
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun EditVocabularyDialog(
    item: VocabularyEntity,
    onDismiss: () -> Unit,
    onSave: (VocabularyEntity) -> Unit
) {
    VocabularyEditorDialog(
        title = stringResource(R.string.library_dialog_edit_title),
        confirmLabel = stringResource(R.string.library_dialog_edit_confirm),
        stateKey = item.id,
        initialGerman = item.germanText,
        initialEnglish = item.englishTranslation,
        initialArticle = item.article.takeUnless { it == NO_ARTICLE }.orEmpty(),
        onDismiss = onDismiss,
        onSave = { german, english, article ->
            onSave(item.copy(germanText = german, englishTranslation = english, article = article))
        }
    )
}

@Composable
private fun AddVocabularyDialog(
    onDismiss: () -> Unit,
    onSave: (german: String, english: String, article: String) -> Unit
) {
    VocabularyEditorDialog(
        title = stringResource(R.string.library_dialog_add_title),
        confirmLabel = stringResource(R.string.library_dialog_add_confirm),
        stateKey = ADD_DIALOG_STATE_KEY,
        initialGerman = "",
        initialEnglish = "",
        initialArticle = "",
        onDismiss = onDismiss,
        onSave = onSave
    )
}

private val ARTICLES = setOf("der", "die", "das")

private const val ADD_DIALOG_STATE_KEY = "add-vocabulary"

@Composable
private fun VocabularyEditorDialog(
    title: String,
    confirmLabel: String,
    stateKey: Any,
    initialGerman: String,
    initialEnglish: String,
    initialArticle: String,
    onDismiss: () -> Unit,
    onSave: (german: String, english: String, article: String) -> Unit
) {
    var germanText by rememberSaveable(stateKey) { mutableStateOf(initialGerman) }
    var translation by rememberSaveable(stateKey) { mutableStateOf(initialEnglish) }
    var germanTouched by rememberSaveable(stateKey) { mutableStateOf(false) }
    var translationTouched by rememberSaveable(stateKey) { mutableStateOf(false) }
    val haptic = LocalHapticFeedback.current

    // Saving blank fields used to be allowed, which wrote two empty strings over a
    // real entry and left an unreachable, unreadable row in the library.
    var article by rememberSaveable(stateKey) { mutableStateOf(initialArticle) }
    val articleValue = article.trim().lowercase()
    val articleValid = article == initialArticle || articleValue.isEmpty() || articleValue in ARTICLES
    val isValid = germanText.isNotBlank() && translation.isNotBlank() && articleValid

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = germanText,
                    onValueChange = {
                        germanTouched = true
                        germanText = it
                    },
                    label = { Text(stringResource(R.string.library_field_german)) },
                    isError = germanTouched && germanText.isBlank(),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = translation,
                    onValueChange = {
                        translationTouched = true
                        translation = it
                    },
                    label = { Text(stringResource(R.string.library_field_translation)) },
                    isError = translationTouched && translation.isBlank(),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = article,
                    onValueChange = { article = it },
                    label = { Text(stringResource(R.string.library_field_article)) },
                    singleLine = true,
                    isError = !articleValid,
                    supportingText = if (!articleValid) {
                        { Text(stringResource(R.string.library_article_error)) }
                    } else null,
                    modifier = Modifier.fillMaxWidth()
                )
                if (stateKey == ADD_DIALOG_STATE_KEY) {
                    Text(
                        stringResource(R.string.library_add_sense_hint),
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        },
        confirmButton = {
            Button(
                enabled = isValid,
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onSave(germanText.trim(), translation.trim(), articleValue)
                }
            ) {
                Text(confirmLabel)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        }
    )
}

/** How long a failed-write banner stays up before it clears itself. */
private const val ERROR_VISIBLE_MS = 4_000L

/** "der", "die", "das" - or null for a verb, a phrase, or the model's "none". */
internal fun VocabularyEntity.displayArticle(): String? =
    article.trim().takeIf { it.isNotEmpty() && it != NO_ARTICLE }
