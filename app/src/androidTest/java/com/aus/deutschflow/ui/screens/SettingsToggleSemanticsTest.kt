package com.aus.deutschflow.ui.screens

import android.content.Context
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.room.Room
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aus.deutschflow.R
import com.aus.deutschflow.TestPreferencesRule
import com.aus.deutschflow.data.local.AppDatabase
import com.aus.deutschflow.service.DailyWord
import com.aus.deutschflow.service.DailyWordNotification
import com.aus.deutschflow.ui.theme.DeutschflowTheme
import com.aus.deutschflow.ui.viewmodel.SettingsViewModel
import com.aus.deutschflow.ui.widget.WidgetUpdater
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * DF-P7-001: the "Auto-play German audio" switch was a separate, unlabelled node, so a screen reader
 * announced a bare switch. It must be ONE control in the merged accessibility tree that carries the
 * label, the Switch role, the checked state and the toggle action, with no second focusable
 * toggle node. Compose semantics are what TalkBack reads; this is a structural test, not a
 * TalkBack run (see PHASE8-ACCESSIBILITY-REPORT.md). Real Settings screen and ViewModel, in-memory
 * database, isolated preferences, no network.
 */
@RunWith(AndroidJUnit4::class)
class SettingsToggleSemanticsTest {

    @get:Rule val store = TestPreferencesRule("settings-toggle-semantics-test")

    private lateinit var context: Context
    private lateinit var database: AppDatabase
    private var scenario: ActivityScenario<ComponentActivity>? = null
    private var activityRef: ComponentActivity? = null

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        val backup = com.aus.deutschflow.data.local.backup.BackupManager(
            database = database, vocabularyDao = database.vocabularyDao(), transcriptDao = database.transcriptDao(),
            userStatsDao = database.userStatsDao(), activityDao = database.activityDao(),
            roleplayDao = database.roleplayDao(), reviewEventDao = database.reviewEventDao()
        )
        val vm = SettingsViewModel(
            database = database, vocabularyDao = database.vocabularyDao(), transcriptDao = database.transcriptDao(),
            userStatsDao = database.userStatsDao(), preferenceManager = store.preferences,
            dailyWordNotification = DailyWordNotification(context, DailyWord(database.vocabularyDao())),
            activityDao = database.activityDao(), roleplayDao = database.roleplayDao(),
            widgetUpdater = WidgetUpdater(context), backupManager = backup
        )
        scenario = ActivityScenario.launch(ComponentActivity::class.java).onActivity { activity ->
            activityRef = activity
            activity.setContent { DeutschflowTheme { SettingsScreen(viewModel = vm) } }
        }
        assertTrue("settings never composed", await { toggles().isNotEmpty() })
    }

    @After
    fun teardown() { scenario?.close(); database.close() }

    private fun label() = context.getString(R.string.settings_autoplay)

    private fun toggles(): List<SemanticsNode> {
        val out = mutableListOf<SemanticsNode>()
        onMain { findAll { it.config.getOrNull(SemanticsProperties.ToggleableState) != null }.let(out::addAll) }
        return out
    }

    @Test
    fun theAutoPlaySwitchIsOneLabelledControlWithRoleStateAndAction() {
        val t = toggles()
        assertEquals("exactly one toggleable node in the merged tree (no duplicate focus target)", 1, t.size)
        val n = t.single()
        assertEquals(Role.Switch, n.config.getOrNull(SemanticsProperties.Role))
        val names = n.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
        assertTrue("the control's name must include '${label()}', was $names", names.any { it.contains(label()) })
        assertNotNull("exposes a click/toggle action", n.config.getOrNull(SemanticsActions.OnClick))
        assertTrue("the state is reported", n.config[SemanticsProperties.ToggleableState] in listOf(ToggleableState.On, ToggleableState.Off))
        // No other node anywhere carries the switch role (e.g. a bare child Switch).
        var switchRoles = 0
        onMain { switchRoles = findAll { it.config.getOrNull(SemanticsProperties.Role) == Role.Switch }.size }
        assertEquals(1, switchRoles)
    }

    @Test
    fun activatingTheControlChangesStateAndPersistsIt() {
        val before = runBlocking { store.preferences.isAutoPlayEnabled.first() }
        var ok = false
        onMain { ok = toggles().single().config.getOrNull(SemanticsActions.OnClick)!!.action!!.invoke() }
        assertTrue(ok)
        assertTrue("state flipped in the UI", await { toggles().single().config[SemanticsProperties.ToggleableState] ==
            (if (before) ToggleableState.Off else ToggleableState.On) })
        assertTrue("and persisted", await { runBlocking { store.preferences.isAutoPlayEnabled.first() } == !before })
        onMain { toggles().single().config.getOrNull(SemanticsActions.OnClick)!!.action!!.invoke() }
        assertTrue("toggling back restores it", await { runBlocking { store.preferences.isAutoPlayEnabled.first() } == before })
    }

    @Test
    fun everyChoiceRowIsOneLabelledSelectableRadioButton() {
        var radios: List<SemanticsNode> = emptyList()
        onMain { radios = findAll { it.config.getOrNull(SemanticsProperties.Role) == Role.RadioButton } }
        assertTrue("CEFR and dialect rows are present", radios.size >= 6)
        radios.forEach { r ->
            val txt = r.config.getOrNull(SemanticsProperties.Text).orEmpty()
            assertTrue("a radio row has a text name", txt.isNotEmpty())
            assertNotNull(r.config.getOrNull(SemanticsProperties.Selected))
        }
    }

    // ---- helpers (no compose-test rule) ----
    private fun findAll(pred: (SemanticsNode) -> Boolean): List<SemanticsNode> {
        val found = mutableListOf<SemanticsNode>()
        val root = composeRootIn(activityRef!!.window.decorView)
        if (root != null) {
            fun walk(n: SemanticsNode) { if (pred(n)) found += n; n.children.forEach(::walk) }
            walk(root.semanticsOwner.rootSemanticsNode)
        }
        return found
    }
    private fun onMain(block: () -> Unit) {
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) block()
        else requireNotNull(scenario).onActivity { block() }
    }
    private fun await(timeoutMs: Long = 8_000, cond: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) { if (cond()) return true; Thread.sleep(100) }
        return false
    }
    private fun composeRootIn(view: View): ViewRootForTest? = when (view) {
        is ViewRootForTest -> view
        is ViewGroup -> (0 until view.childCount).firstNotNullOfOrNull { composeRootIn(view.getChildAt(it)) }
        else -> null
    }
}
