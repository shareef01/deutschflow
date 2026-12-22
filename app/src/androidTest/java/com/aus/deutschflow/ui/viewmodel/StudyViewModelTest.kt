package com.aus.deutschflow.ui.viewmodel

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aus.deutschflow.awaitCondition
import com.aus.deutschflow.data.local.AppDatabase
import com.aus.deutschflow.TestPreferencesRule
import com.aus.deutschflow.data.local.entities.VocabularyEntity
import com.aus.deutschflow.data.local.entities.ReviewEventEntity
import com.aus.deutschflow.data.local.entities.ActivityEntity
import com.aus.deutschflow.data.local.entities.UserStatsEntity
import com.aus.deutschflow.data.local.backup.BackupManager
import org.json.JSONObject
import com.aus.deutschflow.service.ReviewQuality
import com.aus.deutschflow.service.SRSEngine
import com.aus.deutschflow.service.TTSHelper
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/**
 * What a review does, end to end: it banks XP once, it schedules the card, and it
 * files the day's activity.
 *
 * XP was a race once. "Got it!" read the stats row, computed the new total in Kotlin
 * and wrote it back, all outside a transaction, so two taps in quick succession both
 * read before either wrote and one award vanished. `rewardCurrentCard` now does the
 * read-modify-write inside `database.withTransaction`, and [everyAnsweredCardIsBanked]
 * is what would notice if that came apart.
 *
 * The old once-per-session guard (`awardedCardIds`) is gone, and does not need
 * replacing: a card answered at GOOD or better leaves the queue, so there is nothing
 * left on screen to bank a second time. [aCardLeavesTheSessionOnceItIsAnswered] is
 * the test that holds that line.
 *
 * The awards are fired at the real main looper, exactly as the screen fires them, and
 * the test then waits - see [awaitCondition] for why a test dispatcher cannot be used
 * here.
 */
@RunWith(AndroidJUnit4::class)
class StudyViewModelTest {

    @get:Rule
    val store = TestPreferencesRule("study-viewmodel-test")

    private lateinit var database: AppDatabase
    private lateinit var viewModel: StudyViewModel
    private lateinit var tts: TTSHelper

    @Before
    fun setup() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()

        tts = TTSHelper(context)
        viewModel = StudyViewModel(
            database = database,
            vocabularyDao = database.vocabularyDao(),
            userStatsDao = database.userStatsDao(),
            activityDao = database.activityDao(),
            preferenceManager = store.preferences,
            ttsHelper = tts,
            srsEngine = SRSEngine()
        )
    }

    /** A text longer than the engine accepts: TTSHelper reports it at once, without needing a voice. */
    private fun failTheVoice() {
        viewModel.speak("a".repeat(android.speech.tts.TextToSpeech.getMaxSpeechInputLength() + 1))
        assertTrue("the voice error never appeared", viewModel.ttsError.value != null)
    }

    @Test
    fun aVoiceErrorDoesNotStayPinnedWhenTheCardIsSkipped() = runBlocking {
        startSessionOf(2)
        failTheVoice()
        viewModel.skipCard()
        assertEquals(null, viewModel.ttsError.value)
    }

    @Test
    fun aVoiceErrorDoesNotStayPinnedWhenTheCardIsGraded() = runBlocking {
        startSessionOf(2)
        failTheVoice()
        answerRevealed(ReviewQuality.GOOD)
        assertTrue(awaitCondition { viewModel.studyList.value.size == 1 && !viewModel.isSubmitting.value })
        assertEquals(null, viewModel.ttsError.value)
    }

    @Test
    fun aFreshVoiceErrorOnTheNextCardStillShows() = runBlocking {
        startSessionOf(2)
        failTheVoice()
        viewModel.skipCard()
        assertEquals(null, viewModel.ttsError.value)
        failTheVoice()
        assertTrue(viewModel.ttsError.value != null)
    }

    @After
    fun teardown() {
        database.close()
    }

    private suspend fun xp(): Int? = database.userStatsDao().getUserStatsOnce()?.xp

    @Test
    fun elapsedTimeUsesPreviousReviewEvenWhenCardWasSavedToday() = runBlocking {
        startSessionOf(1)
        val card = viewModel.studyList.value.first()
        database.reviewEventDao().insert(ReviewEventEntity(
            vocabularyId = card.id, rating = "AGAIN", scheduledDays = 0, actualDays = 0,
            reviewedAtTimestamp = System.currentTimeMillis() - 2 * 86_400_000L - 60_000L,
            isExtraPractice = false
        ))
        answerRevealed(ReviewQuality.GOOD)
        assertTrue(awaitCondition {
            database.reviewEventDao().getAllEvents().first().size == 2 && !viewModel.isSubmitting.value
        })
        assertEquals(2, database.reviewEventDao().getAllEvents().first().first().actualDays)
    }

    @Test
    fun reviewAtImportedXpLimitsRemainsExportable() = runBlocking {
        val date = LocalDate.now().toString()
        database.userStatsDao().insertOrUpdate(UserStatsEntity(xp = 10_000_000))
        database.activityDao().insertOrUpdate(ActivityEntity(date = date, xpGained = 99_997))
        startSessionOf(1)
        answerRevealed(ReviewQuality.GOOD)
        assertTrue(awaitCondition {
            database.reviewEventDao().getAllEventsList().isNotEmpty() && !viewModel.isSubmitting.value
        })

        val activity = requireNotNull(database.activityDao().getActivityForDate(date))
        assertEquals(100_000, activity.xpGained)
        val awards = JSONObject(requireNotNull(activity.xpAwardsJson))
        assertEquals(3, awards.getInt(awards.keys().next()))
        assertEquals(10_000_000, xp())

        val backups = BackupManager(database, database.vocabularyDao(), database.transcriptDao(),
            database.userStatsDao(), database.activityDao(), database.roleplayDao(), database.reviewEventDao())
        val export = JSONObject(backups.exportBackup())
        assertEquals(1, export.getJSONArray("reviewEvents").length())

        val review = export.getJSONArray("reviewEvents").getJSONObject(0)
        database.vocabularyDao().deleteById(review.getInt("vocabularyId"))
        val afterDeletion = JSONObject(backups.exportBackup()).getJSONArray("reviewEvents").getJSONObject(0)
        assertTrue(afterDeletion.isNull("vocabularyId"))
        assertEquals(review.getString("remoteId"), afterDeletion.getString("remoteId"))
    }

    /** Seeds [count] words and starts a session over them. */
    private suspend fun startSessionOf(count: Int) {
        repeat(count) {
            database.vocabularyDao().insertVocabulary(
                VocabularyEntity(germanText = "wort$it", englishTranslation = "word$it")
            )
        }
        viewModel.startSession()
        awaitCondition { viewModel.studyList.value.size == count }
    }

    /**
     * Answers [times] cards well, waiting for each award to land *and* for the
     * ViewModel to be ready for the next one.
     *
     * Sequential on purpose: `submitReview` reads the card at the current index when
     * it is called and writes the queue back from a coroutine, so firing them without
     * waiting would review one card several times over rather than several cards once.
     *
     * Two things this used to get wrong, which together made the test fail on a
     * loaded CI emulator roughly two runs in five:
     *
     * - [awaitCondition] returns false on timeout and the result was dropped, so a
     *   slow award did not fail here. The loop carried on and the shortfall surfaced
     *   as a baffling total in whichever assertion ran last.
     * - Waiting on the XP alone is not enough. `submitReview` clears `isSubmitting`
     *   in a `finally` that runs *after* the transaction commits, so the award is
     *   visible for a moment while the re-entry guard is still up - and a review
     *   fired in that window is refused outright, costing that card its ten points.
     *   That is the guard working as designed; the test simply has to respect it.
     */
    /**
     * Submits a grade the way a learner can: the answer has to be showing first.
     *
     * `submitReview` refuses a grade on an unrevealed card, because "Again" on a
     * card nobody has read resets its interval and review count — scheduling an
     * unseen word as one just failed. These tests drive the ViewModel directly, so
     * they have to perform the reveal a tap on the card would perform.
     */
    private fun answerRevealed(quality: ReviewQuality) {
        viewModel.flipCard()
        viewModel.submitReview(quality)
    }

    private suspend fun answerWell(times: Int) {
        repeat(times) { n ->
            answerRevealed(ReviewQuality.GOOD)
            assertTrue(
                "card ${n + 1} of $times was never banked: its award did not land, or " +
                    "the ViewModel was still submitting when the next review came due",
                awaitCondition {
                    xp() == (n + 1) * StudyViewModel.XP_PER_CARD && !viewModel.isSubmitting.value
                }
            )
        }
    }

    @Test
    fun everyAnsweredCardIsBanked() = runBlocking {
        startSessionOf(CARDS)

        answerWell(CARDS)

        assertEquals(
            "all $CARDS cards should be counted; a shortfall means a review was " +
                "refused or an award was lost",
            CARDS * StudyViewModel.XP_PER_CARD,
            xp()
        )
        assertTrue("the deck should be spent", viewModel.studyList.value.isEmpty())
    }

    @Test
    fun aCardLeavesTheSessionOnceItIsAnswered() = runBlocking {
        startSessionOf(1)

        answerWell(1)

        // Nothing on screen to bank again - the queue is what enforces once-per-card
        // now, so holding "Got it!" down cannot mint XP.
        repeat(9) { answerRevealed(ReviewQuality.GOOD) }
        awaitCondition(timeoutMs = 1_000) { viewModel.studyList.value.isEmpty() }

        assertEquals(
            "answering one card should bank it once, not ten times",
            StudyViewModel.XP_PER_CARD,
            xp()
        )
    }

    /**
     * A grade on an unrevealed card must not be written at all.
     *
     * "Again" resets the interval and the review count, so grading a card the
     * learner has not read schedules an unseen word as one just failed. This is the
     * regression test for the guard: the same call that banks a card once the answer
     * is showing must bank nothing — no XP, no schedule change, card still in the
     * queue — while it is not.
     */
    @Test
    fun aGradeBeforeTheAnswerIsShownIsRefused() = runBlocking {
        startSessionOf(1)
        val dealt = viewModel.studyList.value.first()

        viewModel.submitReview(ReviewQuality.AGAIN)
        awaitCondition(timeoutMs = 1_000) { !viewModel.isSubmitting.value }

        // `xp()` is null until the first award creates the stats row; no row is
        // exactly what "nothing banked" looks like before a review has landed.
        assertEquals("an unrevealed grade must not bank XP", 0, xp() ?: 0)
        assertEquals("the card must still be in the sitting", 1, viewModel.studyList.value.size)
        assertEquals(
            "the card's schedule must be untouched",
            dealt.reviewCount,
            database.vocabularyDao().findById(dealt.id)?.reviewCount
        )

        // The same grade lands once the reveal has happened.
        answerRevealed(ReviewQuality.GOOD)
        awaitCondition(timeoutMs = 2_000) {
            xp() == StudyViewModel.XP_PER_CARD && !viewModel.isSubmitting.value
        }
        assertTrue("revealing, then grading, must bank the card", viewModel.studyList.value.isEmpty())
    }

    /**
     * Again is the one grade that keeps the card. It banks nothing, and the word stays
     * due, so the session can come back to it before the sitting is over.
     */
    @Test
    fun againKeepsTheCardAndBanksNothing() = runBlocking {
        startSessionOf(2)

        val card = viewModel.studyList.value.first()

        answerRevealed(ReviewQuality.AGAIN)
        // The ease penalty, not the review count: a seeded card already has
        // reviewCount 0, so waiting on that would be true before the write landed
        // and would let this test pass without the code doing anything.
        //
        // And the submit finishing, not just the write: the deck is reordered after
        // the transaction commits, and isSubmitting only drops once it has been. On a
        // slow emulator the ease could be visible while the deck was still the old
        // one, and the move-to-the-end assertion below read it too early.
        assertTrue(awaitCondition {
            database.vocabularyDao().findByGermanText(card.germanText)?.easeFactor == 2.3f &&
                !viewModel.isSubmitting.value
        })

        val written = database.vocabularyDao().findByGermanText(card.germanText)
        assertEquals("Again costs ease", 2.3f, written?.easeFactor ?: 0f, 0.0001f)
        assertEquals("and leaves the card due now", 0L, written?.nextReview)
        assertEquals("Again is not a success, so nothing is banked", null, xp())
        assertEquals("the card goes to the back, it does not leave", 2, viewModel.studyList.value.size)
        assertEquals(
            "with the failed card moved to the end",
            card.germanText,
            viewModel.studyList.value.last().germanText
        )
    }

    /**
     * Hard is a correct answer: the scheduler grows its interval, and it banks XP and
     * keeps the streak like Good. It used to bank nothing, so the honest rating for a
     * struggle was the one that cost the learner.
     */
    @Test
    fun hardIsACorrectAnswerAndBanksXp() = runBlocking {
        startSessionOf(1)

        answerRevealed(ReviewQuality.HARD)

        assertTrue(awaitCondition { xp() == StudyViewModel.XP_PER_CARD && !viewModel.isSubmitting.value })
        assertEquals(1, database.userStatsDao().getUserStatsOnce()?.streak)
        assertTrue("a correct answer leaves the session", viewModel.studyList.value.isEmpty())
    }

    /**
     * The point of the scheduler: a word answered well is not offered again the same
     * day. Before the SRS this deliberately went the other way - re-entering the tab
     * re-offered everything - so the change of behaviour is worth pinning down.
     */
    @Test
    fun aCardAnsweredWellIsNotDueAgainToday() = runBlocking {
        startSessionOf(1)
        answerWell(1)

        viewModel.startSession()
        awaitCondition { viewModel.hasLoaded.value }

        assertTrue(
            "a card scheduled for tomorrow should not be in today's session",
            viewModel.studyList.value.isEmpty()
        )
        assertEquals(
            "and it should still be banked exactly once",
            StudyViewModel.XP_PER_CARD,
            xp()
        )
    }

    @Test
    fun awardsOnOneDayLeaveTheStreakAtOne() = runBlocking {
        startSessionOf(CARDS)

        answerWell(CARDS)

        assertEquals(
            "awards within a single day are one day of the streak, however many there are",
            1,
            database.userStatsDao().getUserStatsOnce()?.streak
        )
    }

    /** The same day's awards accumulate into one heatmap square, rather than replacing it. */
    @Test
    fun theDaysActivityAccumulatesInOneRow() = runBlocking {
        startSessionOf(3)

        answerWell(3)

        val today = LocalDate.now().format(DateTimeFormatter.ISO_LOCAL_DATE)
        // "0000-01-01" is simply a bound low enough to mean "every row".
        val log = database.activityDao().getActivitySince("0000-01-01").first()

        assertEquals("one row per day", 1, log.size)
        assertEquals(today, log.first().date)
        assertEquals(3 * StudyViewModel.XP_PER_CARD, log.first().xpGained)
    }

    /**
     * The deck is a set of snapshots, and it survives a trip to the library. A review
     * used to write its snapshot back whole, so a correction made there in the
     * meantime was silently reverted the moment the card was answered.
     */
    @Test
    fun aReviewKeepsAnEditMadeInTheLibraryMidSession() = runBlocking {
        startSessionOf(1)
        val dealt = viewModel.studyList.value.first()

        // The user fixes the word in the library while the sitting is open.
        database.vocabularyDao().save(dealt.copy(germanText = "Haus", englishTranslation = "house"))

        answerRevealed(ReviewQuality.GOOD)
        assertTrue(awaitCondition {
            database.vocabularyDao().findById(dealt.id)?.reviewCount == 1 && !viewModel.isSubmitting.value
        })

        val written = database.vocabularyDao().findById(dealt.id)
        assertEquals("the edit must survive the review", "Haus", written?.germanText)
        assertEquals("house", written?.englishTranslation)
        assertEquals("and the review must still land", 1, written?.interval)
    }

    /**
     * A card deleted from the library mid-session is not there to review. It used to
     * bank XP and file a review event against an id no row held any more.
     */
    @Test
    fun aCardDeletedMidSessionBanksNothingAndLeavesNoHistory() = runBlocking {
        startSessionOf(2)
        val dealt = viewModel.studyList.value.first()

        database.vocabularyDao().deleteById(dealt.id)

        answerRevealed(ReviewQuality.GOOD)
        assertTrue(awaitCondition {
            viewModel.studyList.value.size == 1 && !viewModel.isSubmitting.value
        })

        assertEquals("no XP for a word that no longer exists", null, xp())
        assertTrue(
            "no review event for a deleted word",
            database.reviewEventDao().getAllEvents().first().isEmpty()
        )
        assertEquals("it was not a review", 0, viewModel.sessionReviewedCount.value)
        assertEquals("nor did it come back", null, database.vocabularyDao().findById(dealt.id))
    }

    /**
     * A skip that lands while a rating is still being written must not move the deck.
     *
     * submitReview raises isSubmitting before it launches, so a skipCard called right
     * after it always lands inside the write. It used to move the index on top of the
     * removal, so the deck showed the card *two* past the one just rated.
     */
    @Test
    fun aSkipDuringASubmitDoesNotMoveTheDeck() = runBlocking {
        startSessionOf(3)
        val dealt = viewModel.studyList.value
        val next = dealt[1]

        answerRevealed(ReviewQuality.GOOD)
        viewModel.skipCard()

        assertTrue(awaitCondition {
            viewModel.studyList.value.size == 2 && !viewModel.isSubmitting.value
        })
        val shown = viewModel.studyList.value[viewModel.currentIndex.value]
        assertEquals("the card after the rated one should be on screen", next.id, shown.id)
    }

    @Test
    fun anEmptyLibraryBanksNothing() = runBlocking {
        viewModel.startSession()
        awaitCondition { viewModel.hasLoaded.value }

        answerRevealed(ReviewQuality.GOOD)

        // No card on screen, so nothing to bank and nothing to crash on.
        awaitCondition(timeoutMs = 1_000) { xp() != null }
        assertEquals(null, xp())
    }

    private companion object {
        const val CARDS = 10
    }
}
