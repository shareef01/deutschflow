package com.aus.deutschflow.ui.navigation

import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.material3.windowsizeclass.WindowSizeClass
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import com.aus.deutschflow.ui.theme.motionDuration
import com.aus.deutschflow.ui.theme.Motion
import com.aus.deutschflow.R
import com.aus.deutschflow.ui.screens.*

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun MainNavigation(
    navController: NavHostController,
    windowSizeClass: WindowSizeClass,
    /** A word to open in the library - from the daily notification or the widget. */
    openWordId: Int? = null,
    /** Called once the library has taken [openWordId], so it is opened only once. */
    onWordOpened: () -> Unit = {}
) {
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route
    val useNavigationRail = windowSizeClass.widthSizeClass != WindowWidthSizeClass.Compact
    val haptic = LocalHapticFeedback.current

    // The word lives in the library, wherever the user happens to be.
    LaunchedEffect(openWordId) {
        if (openWordId != null) navigateToTab(navController, Screen.Vocabulary)
    }

    val currentScreen = when (currentRoute) {
        Screen.Transcript.route -> Screen.Transcript
        Screen.Vocabulary.route -> Screen.Vocabulary
        Screen.Study.route -> Screen.Study
        Screen.Practice.route -> Screen.Practice
        Screen.Settings.route -> Screen.Settings
        else -> Screen.Transcript
    }
    val isOnSettings = currentRoute == Screen.Settings.route

    // No background gradient at all. A tinted wash behind every screen bands badly on
    // a dark ground and competes with the surfaces in front of it. Depth is carried
    // entirely by the surface/surfaceContainer elevation ramp from here on.

    // Pinned, not collapsing: the title is the only thing telling you which tab you
    // are on, so it stays. What this adds is the scrolled state - the bar takes a
    // raised container colour the moment content passes beneath it, so the edge is
    // visible. Without it the bar and the ground were the same value, and content
    // scrolling under the title simply appeared to be sliced in half.
    val topBarScrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()

    // On a short screen with the keyboard up (landscape at a large font and display size) the title bar
    // alone can take everything the keyboard leaves, so the typed field has no room at all. The bar steps
    // aside for the Transcript screen until the keyboard goes; the status-bar inset is kept.
    val density = LocalDensity.current
    val collapseTopBar = currentRoute == Screen.Transcript.route && topBarMustYield(
        imeVisible = WindowInsets.isImeVisible,
        windowHeight = with(density) { LocalWindowInfo.current.containerSize.height.toDp() },
        imeHeight = with(density) { WindowInsets.ime.getBottom(density).toDp() },
        statusBarHeight = with(density) { WindowInsets.statusBars.getTop(density).toDp() }
    )

    // Hoisted: enter/exit transition lambdas are not composable scopes.
    val navEnter = motionDuration(Motion.STANDARD)
    val navExit = motionDuration(Motion.STANDARD)

    Scaffold(
        modifier = Modifier
            .background(MaterialTheme.colorScheme.background)
            .nestedScroll(topBarScrollBehavior.nestedScrollConnection),
        topBar = {
            if (collapseTopBar) {
                Spacer(Modifier.windowInsetsTopHeight(WindowInsets.statusBars))
            } else CenterAlignedTopAppBar(
                scrollBehavior = topBarScrollBehavior,
                title = {
                    Text(
                        text = stringResource(currentScreen.title),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                },
                navigationIcon = {
                    // Settings is not in the nav items, so without this it is a dead
                    // end on any layout where the destination list is not on screen.
                    if (isOnSettings) {
                        IconButton(onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            if (!navController.popBackStack()) {
                                navigateToTab(navController, Screen.Transcript)
                            }
                        }) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = stringResource(R.string.action_back),
                                tint = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                },
                actions = {
                    if (!isOnSettings) {
                        IconButton(onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            navigateToDetail(navController, Screen.Settings)
                        }) {
                            Icon(
                                imageVector = Icons.Default.Settings,
                                contentDescription = stringResource(R.string.nav_settings),
                                tint = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    // Solid, like the bottom bar: a transparent bar let the content
                    // scroll straight through the title, and the two edges of the
                    // screen disagreed about what an edge was.
                    containerColor = MaterialTheme.colorScheme.background,
                    // One step up the elevation ramp once anything is underneath, so
                    // the bar reads as a surface over the content rather than a hole
                    // the content vanishes into.
                    scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer
                )
            )
        },
        bottomBar = {
            // Settings is a full-screen sub-destination pushed on top of the tabs,
            // not a tab itself, so it keeps its back arrow and sheds the tab bar.
            // Showing both at once was the contradiction this resolves: a screen that
            // both walked back up the stack and advertised itself as a primary tab.
            if (!useNavigationRail && !isOnSettings) {
                // A solid container with a hairline above it. At 80% alpha over a
                // near-black ground the bar had no edge at all, so the five
                // destinations looked like they were floating on the content.
                // Column, because Scaffold measures this slot as a single layout and
                // two siblings would be drawn on top of each other.
                Column {
                HorizontalDivider(
                    thickness = Dp.Hairline,
                    color = MaterialTheme.colorScheme.outlineVariant
                )
                NavigationBar(
                    containerColor = MaterialTheme.colorScheme.background,
                    tonalElevation = 0.dp
                ) {
                    // Four destinations fit cleanly up to 1.6x; keep labels with ellipsis
                    // rather than dropping all text prematurely for low-vision users.
                    val labelsFit = LocalDensity.current.fontScale <= 1.6f

                    navItems.forEach { screen ->
                        val isSelected = currentRoute == screen.route
                        NavigationBarItem(
                            icon = { Icon(screen.icon, contentDescription = stringResource(screen.title)) },
                            label = if (labelsFit) {
                                {
                                    Text(
                                        text = stringResource(screen.title),
                                        style = MaterialTheme.typography.labelSmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            } else null,
                            // Always, when there are labels at all: with labels only on
                            // the selected item the bar was four unexplained grey
                            // glyphs and one word, and the row jumped sideways as the
                            // label appeared and vanished.
                            alwaysShowLabel = true,
                            selected = isSelected,
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                navigateToTab(navController, screen)
                            },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = MaterialTheme.colorScheme.primary,
                                selectedTextColor = MaterialTheme.colorScheme.primary,
                                unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                indicatorColor = MaterialTheme.colorScheme.primaryContainer
                            )
                        )
                    }
                }
                }
            }
        }
    ) { innerPadding ->
        Row(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .padding(innerPadding)
                // Marks the bar's share as handled, so a screen's imePadding adds
                // only the part of the keyboard that rises above the bottom bar.
                // Without it the bar's height was counted twice, leaving a gap the
                // size of the bar between the keyboard and the field.
                .consumeWindowInsets(innerPadding)
        ) {
            // Above compact width there is no bottom bar, so the rail is the only
            // way to reach the other destinations - including on a phone in
            // landscape, which reports an expanded width. Like the bottom bar it
            // steps aside for Settings, which is a detail screen, not a destination.
            if (useNavigationRail && !isOnSettings) {
                NavigationRail(
                    containerColor = Color.Transparent,
                    modifier = Modifier.fillMaxHeight()
                ) {
                    // Centred while every destination fits; scrolls when the height cannot hold them
                    // (landscape at a large font and display size), so none is ever out of reach.
                    Box(
                        modifier = Modifier.weight(1f),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            modifier = Modifier.verticalScroll(rememberScrollState()),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            navItems.forEach { screen ->
                                val isSelected = currentRoute == screen.route
                                NavigationRailItem(
                                    icon = { Icon(screen.icon, contentDescription = stringResource(screen.title)) },
                                    label = {
                                        Text(
                                            text = stringResource(screen.title),
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    },
                                    selected = isSelected,
                                    onClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        navigateToTab(navController, screen)
                                    },
                                    colors = NavigationRailItemDefaults.colors(
                                        selectedIconColor = MaterialTheme.colorScheme.primary,
                                        selectedTextColor = MaterialTheme.colorScheme.primary,
                                        unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                        unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                        indicatorColor = MaterialTheme.colorScheme.primaryContainer
                                    )
                                )
                            }
                        }
                    }
                }
            }

            NavHost(
                navController = navController,
                startDestination = Screen.Transcript.route,
                modifier = Modifier.fillMaxSize(),
                enterTransition = {
                    fadeIn(animationSpec = tween(navEnter)) + scaleIn(initialScale = 0.98f)
                },
                exitTransition = {
                    fadeOut(animationSpec = tween(navExit))
                }
            ) {
                composable(Screen.Transcript.route) {
                    TranscriptScreen(
                        viewModel = hiltViewModel(),
                        onOpenAppSettings = { navigateToDetail(navController, Screen.Settings) }
                    )
                }
                composable(Screen.Vocabulary.route) {
                    LibraryScreen(
                        windowSizeClass = windowSizeClass,
                        onStartTranscript = { navigateToTab(navController, Screen.Transcript) },
                        openWordId = openWordId,
                        onWordOpened = onWordOpened
                    )
                }
                composable(Screen.Study.route) {
                    StudyScreen(
                        viewModel = hiltViewModel(),
                        onStartTranscript = { navigateToTab(navController, Screen.Transcript) }
                    )
                }
                composable(Screen.Practice.route) {
                    // Both, explicitly. A NavBackStackEntry's default factory is not
                    // Hilt-aware, so the `= viewModel()` default on the second
                    // parameter reached the plain NewInstanceFactory and threw
                    // "Cannot create an instance of RoleplayViewModel" - crashing the
                    // tab on every open since the roleplay pane was added.
                    PracticeScreen(
                        viewModel = hiltViewModel(),
                        roleplayViewModel = hiltViewModel(),
                        onOpenAppSettings = { navigateToDetail(navController, Screen.Settings) }
                    )
                }
                composable(Screen.Settings.route) { SettingsScreen(hiltViewModel()) }
            }
        }
    }
}

/**
 * Switches between the five tab destinations, keeping one of them on the stack.
 */
private fun navigateToTab(navController: NavHostController, screen: Screen) {
    navController.navigate(screen.route) {
        popUpTo(navController.graph.startDestinationId) {
            saveState = true
        }
        launchSingleTop = true
        restoreState = true
    }
}

/**
 * Pushes a non-tab destination on top of wherever the user already is.
 *
 * Settings used to go through [navigateToTab], which popped the current tab before
 * pushing - so opening Settings from History and pressing back landed on Transcript.
 */
private fun navigateToDetail(navController: NavHostController, screen: Screen) {
    navController.navigate(screen.route) {
        launchSingleTop = true
    }
}

/** The height the typed field row needs: the touch-target floor. */
private val TypedRowMinHeight = 48.dp

/** The pinned title bar's own height (Material's default). */
private val TitleBarHeight = 64.dp

/**
 * True when, with the title bar present, the keyboard would leave less than the typed field needs.
 * Pure arithmetic on the window, the keyboard and the status bar - nothing about a device.
 */
internal fun topBarMustYield(imeVisible: Boolean, windowHeight: Dp, imeHeight: Dp, statusBarHeight: Dp): Boolean =
    imeVisible && windowHeight - imeHeight - statusBarHeight - TitleBarHeight < TypedRowMinHeight
