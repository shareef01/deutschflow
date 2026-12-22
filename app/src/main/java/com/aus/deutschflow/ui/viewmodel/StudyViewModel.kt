package com.aus.deutschflow.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.room.withTransaction
import com.aus.deutschflow.data.local.AppDatabase
import com.aus.deutschflow.data.local.PreferenceManager
import com.aus.deutschflow.data.local.dao.ActivityDao
import com.aus.deutschflow.data.local.dao.UserStatsDao
import com.aus.deutschflow.data.local.dao.VocabularyDao
import com.aus.deutschflow.data.local.entities.ReviewEventEntity
import com.aus.deutschflow.data.local.entities.UserStatsEntity
import com.aus.deutschflow.data.local.entities.MAX_LIFETIME_XP
import com.aus.deutschflow.data.local.entities.MAX_STREAK
import com.aus.deutschflow.data.local.entities.VocabularyEntity
import com.aus.deutschflow.service.IntervalBadge
import com.aus.deutschflow.service.ReviewQuality
import com.aus.deutschflow.service.SRSEngine
import com.aus.deutschflow.service.TTSHelper
import dagger.hilt.android.lifecycle.HiltViewModel
import android.util.Log
import com.aus.deutschflow.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import javax.inject.Inject

@HiltViewModel
class StudyViewModel @Inject constructor(
    private val database: AppDatabase,
    private val vocabularyDao: VocabularyDao,
    private val userStatsDao: UserStatsDao,
    private val activityDao: ActivityDao,
    private val preferenceManager: PreferenceManager,
    private val ttsHelper: TTSHelper,
    private val srsEngine: SRSEngine
) : ViewModel() {

    val ttsError: StateFlow<String?> = ttsHelper.error

    private val _studyList = MutableStateFlow<List<VocabularyEntity>>(emptyList())
    val studyList: StateFlow<List<VocabularyEntity>> = _studyList

    private val _currentIndex = MutableStateFlow(0)
    val currentIndex: StateFlow<Int> = _currentIndex

    private val _isFlipped = MutableStateFlow(false)
    val isFlipped: StateFlow<Boolean> = _isFlipped

    private val _hasLoaded = MutableStateFlow(false)
    val hasLoaded: StateFlow<Boolean> = _hasLoaded

    private val _sessionReviewedCount = MutableStateFlow(0)
    val sessionReviewedCount: StateFlow<Int> = _sessionReviewedCount

    private val _initialSessionSize = MutableStateFlow(0)
    val initialSessionSize: StateFlow<Int> = _initialSessionSize

    /**
     * True when this sitting is extra practice rather than the scheduler's queue.
     *
     * Nothing was due, so the whole library was offered instead. That is worth
     * keeping - a user who has cleared their queue should still be able to drill -
     * but a bonus sitting must not be indistinguishable from a scheduled one, which
     * it was: answering Good on a card due in 90 days re-multiplied its interval
     * from today, so practising early pushed the material further away.
     */
    private val _isExtraPractice = MutableStateFlow(false)
    val isExtraPractice: StateFlow<Boolean> = _isExtraPractice

    /** A review that could not be written, so the screen can say so rather than lie. */
    private val _reviewError = MutableStateFlow<Int?>(null)
    val reviewError: StateFlow<Int?> = _reviewError

    fun dismissReviewError() {
        _reviewError.value = null
    }

    /**
     * True while a review is being persisted. The feedback buttons stay rendered
     * but inert for that window: without it, two rapid taps both capture the same
     * card and list — two SRS updates on one card, double XP, and the second
     * splice overwriting the first from a stale snapshot.
     */
    private val _isSubmitting = MutableStateFlow(false)
    val isSubmitting: StateFlow<Boolean> = _isSubmitting

    val allWordsCount: StateFlow<Int> = vocabularyDao.countVocabulary()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    /**
     * Due cards still waiting in this sitting, for the Dashboard's banner; null until
     * the deck has loaded, so the banner never says "all caught up" before it knows.
     * See [remainingDueCount].
     */
    val dueCount: StateFlow<Int?> =
        combine(_hasLoaded, _studyList, _isExtraPractice) { loaded, list, extra ->
            if (loaded) remainingDueCount(list.size, extra) else null
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    /**
     * Loads the session if none is in progress; a no-op otherwise.
     *
     * This is what the screen calls on entry. StudySessionContent leaves
     * composition whenever the user switches to the Dashboard tab, so a plain
     * [startSession] on every entry reshuffled the deck and zeroed the counters
     * mid-session each time the user came back to Flashcards.
     *
     * The guard is a plain boolean set on the caller's thread, not [hasLoaded]:
     * the load runs in a coroutine, so two entries before the first one lands
     * would both see `hasLoaded == false` and both launch. [hasLoaded] itself
     * only flips once the deck is on screen, so the loading spinner never
     * doubles as a completion view. Genuinely new sittings still go through
     * [startSession] or [restartSession], which reload unconditionally.
     */
    private var sessionKickoffDone = false

    /**
     * True when the last deck that landed held nothing, i.e. the library was empty.
     *
     * Such a deck is not a session in progress - there is no position, flip or count
     * to protect - so [ensureSessionStarted] reloads it. Without this, a library that
     * filled up after the first entry (a backup import in Settings, a word added in
     * the Library) left the Dashboard saying "all caught up" and Flashcards empty
     * until the process died, because the guard had already been spent on nothing.
     */
    private var loadedEmptyDeck = false

    fun ensureSessionStarted() {
        if (!needsKickoff(sessionKickoffDone, loadedEmptyDeck)) return
        sessionKickoffDone = true
        // Cleared here rather than when the load lands, so a second entry before
        // it does is still a no-op and the deck is loaded once.
        loadedEmptyDeck = false
        startSession()
    }

    fun startSession() {
        launchGuarded(TAG, onError = ::sessionLoadFailed) {
            val now = System.currentTimeMillis()
            val dueList = vocabularyDao.getDueVocabulary(now).firstOrNull().orEmpty()
            val isExtra = dueList.isEmpty()
            // The whole library only when it is actually the deck: it used to be read on
            // every session start and then thrown away whenever anything was due.
            val targetList = if (isExtra) {
                vocabularyDao.getAllVocabulary().firstOrNull().orEmpty()
            } else {
                dueList
            }

            _currentIndex.value = 0
            _isFlipped.value = false
            _isExtraPractice.value = isExtra
            _studyList.value = targetList.shuffled()
            _sessionReviewedCount.value = 0
            _initialSessionSize.value = targetList.size
            loadedEmptyDeck = targetList.isEmpty()
            _hasLoaded.value = true
        }
    }

    /** Re-drills the whole library. Always extra practice, by definition. */
    fun restartSession() {
        // Arm the kickoff guard, same as ensureSessionStarted does: the deck
        // below is a session in progress the moment it lands, and a tab switch
        // during a drill-again sitting must not reshuffle it. A failed load
        // re-arms in sessionLoadFailed, so the retry path is unaffected.
        sessionKickoffDone = true
        launchGuarded(TAG, onError = ::sessionLoadFailed) {
            val allList = vocabularyDao.getAllVocabulary().firstOrNull().orEmpty()
            _currentIndex.value = 0
            _isFlipped.value = false
            _isExtraPractice.value = true
            _studyList.value = allList.shuffled()
            _sessionReviewedCount.value = 0
            _initialSessionSize.value = allList.size
            loadedEmptyDeck = allList.isEmpty()
        }
    }

    /**
     * A session that could not be loaded is reported through the same banner a
     * failed review uses: the deck is stale or absent either way, and the user
     * should hear about it rather than study from a lie. The string is the
     * review one - a load failure leaves the previous sitting on screen, so
     * "try answering the card again" is still the honest instruction.
     *
     * The kickoff guard is re-armed so leaving and returning to the tab retries
     * the load; a disk hiccup should not end studying for the process's lifetime.
     */
    private fun sessionLoadFailed(e: Exception) {
        sessionKickoffDone = false
        _reviewError.value = R.string.study_review_not_saved
    }


    fun flipCard() {
        _isFlipped.value = !_isFlipped.value
    }

    fun submitReview(quality: ReviewQuality) {
        // Set before the launch, not inside it: two taps in the same frame both
        // read the old value and both got through — the same re-entry discipline
        // RoleplayViewModel.sendInput applies.
        if (_isSubmitting.value) return
        // Nothing to grade until the card has been turned over. The four buttons
        // were live from the moment a card was dealt, so a card the learner had
        // not read could be rated — and "Again" resets the interval and the review
        // count, which schedules an unseen word as forgotten. Guarded here as well
        // as in the screen, so no other caller can skip the reveal.
        if (!_isFlipped.value) return
        val currentList = _studyList.value
        val index = _currentIndex.value
        val card = currentList.getOrNull(index) ?: return
        _isSubmitting.value = true

        val extraPractice = _isExtraPractice.value

        viewModelScope.launch {
            try {
                val now = System.currentTimeMillis()

                // One transaction, so the card's schedule, review event, and the XP it earned commit
                // together or not at all. Extra practice awards 0 XP to prevent XP farming.
                //
                // The card is re-read inside it rather than trusted from the deck. The deck
                // is a set of snapshots from when the sitting began, and it deliberately
                // survives a trip to the library - so a snapshot written back whole undid
                // any edit made there in the meantime, and a card deleted there still
                // banked XP and filed a review against a row that no longer existed.
                // Null means exactly that: the word is gone, and nothing is written.
                val persisted = database.withTransaction {
                    val fresh = vocabularyDao.findById(card.id) ?: return@withTransaction null
                    val rescheduled = srsEngine.calculateNextReview(fresh, quality, now)
                    val schedule = scheduleFor(fresh, rescheduled, quality, extraPractice)
                    val actualDays = elapsedReviewDays(database.reviewEventDao().latestReviewTimestamp(fresh.id), now)
                    val nextLastStudiedAt =
                        if (!extraPractice || quality == ReviewQuality.AGAIN) now else fresh.lastStudiedAt
                    // The schedule only: the word, its translation and its grammar are
                    // the library's, and whatever the library holds now is what stays.
                    vocabularyDao.updateSchedule(
                        id = fresh.id,
                        nextReview = schedule.nextReview,
                        interval = schedule.interval,
                        easeFactor = schedule.easeFactor,
                        reviewCount = schedule.reviewCount,
                        lastModifiedAt = maxOf(fresh.lastModifiedAt, now),
                        lastStudiedAt = nextLastStudiedAt
                    )
                    // Hard counts. It is a correct answer - SRSEngine treats it as a
                    // success and grows the interval - but it used to earn nothing and
                    // not keep the streak, so the honest rating for a struggle was the
                    // one that cost the learner, which teaches them to press Good instead.
                    if (!extraPractice && quality != ReviewQuality.AGAIN) {
                        awardXp(XP_PER_CARD)
                    }
                    database.reviewEventDao().insert(
                        ReviewEventEntity(
                            vocabularyId = fresh.id,
                            rating = quality.name,
                            scheduledDays = fresh.interval,
                            actualDays = actualDays,
                            reviewedAtTimestamp = now,
                            isExtraPractice = extraPractice
                        )
                    )
                    schedule
                }

                // A deleted card was not reviewed; it just leaves the deck.
                if (persisted != null) _sessionReviewedCount.value++

                val newList = currentList.toMutableList().apply {
                    removeAt(index)
                    // Again keeps the card for later in this sitting - as it is now,
                    // with the library's current text, not the snapshot it was dealt as.
                    if (quality == ReviewQuality.AGAIN && persisted != null) add(persisted)
                }

                _studyList.value = newList

                if (newList.isEmpty()) {
                    _currentIndex.value = 0
                    // Re-arm the kickoff guard: the sitting is over, so the next
                    // entry into the Flashcards tab must load a fresh deck rather
                    // than resurrect this completion screen for the rest of the
                    // process's lifetime. A mid-session tab switch still finds
                    // the guard set and does not reshuffle.
                    sessionKickoffDone = false
                } else if (index >= newList.size) {
                    _currentIndex.value = 0
                }

                _isFlipped.value = false
                // A voice failure on the card just answered must not stay pinned over the next one.
                ttsHelper.dismissError()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Never fatal. The transaction rolled back, so the card is exactly
                // where it was and the user can answer it again.
                Log.w(TAG, "Could not record the review", e)
                _reviewError.value = R.string.study_review_not_saved
            } finally {
                _isSubmitting.value = false
            }
        }
    }

    /**
     * What to actually write for this answer.
     *
     * On a scheduled review, the engine's answer. On extra practice, a success
     * changes nothing - the card was not due, and rewarding the user for drilling by
     * pushing the word further away is the opposite of what they asked for. A
     * failure still counts: finding out early that a card is not known is real
     * information, and the schedule should hear it.
     */
    private fun scheduleFor(
        original: VocabularyEntity,
        rescheduled: VocabularyEntity,
        quality: ReviewQuality,
        extraPractice: Boolean
    ): VocabularyEntity = when {
        !extraPractice -> rescheduled
        quality == ReviewQuality.AGAIN -> rescheduled
        else -> original
    }

    fun skipCard() {
        // Inert while a review is being written, like the rating buttons. submitReview
        // removes the card by the index it captured at tap time and leaves the index
        // where it was, so a skip landing in between moved the index on top of the
        // removal: the card on screen changed under the user, and the one after the
        // rated card was passed over without being chosen.
        if (_isSubmitting.value) return
        val size = _studyList.value.size
        if (size > 0) {
            _currentIndex.value = (_currentIndex.value + 1) % size
            _isFlipped.value = false
            ttsHelper.dismissError()
        }
    }

    /**
     * Computes a concise learner-facing preview badge (e.g. "< 10m", "1d", "4d", "7d")
     * for the given word and quality rating. The screen resolves it, so it follows
     * the UI language.
     *
     * Extra practice writes nothing for a successful answer - see [scheduleFor] - so
     * the badge must be the interval the card keeps, not the one the engine would
     * have chosen. It promised "3mo" on a card ten minutes from now and then left the
     * schedule exactly where it was.
     */
    fun getIntervalPreview(item: VocabularyEntity, quality: ReviewQuality): IntervalBadge {
        val preview = if (_isExtraPractice.value && quality != ReviewQuality.AGAIN) {
            item
        } else {
            srsEngine.calculateNextReview(item, quality)
        }
        return SRSEngine.intervalBadge(preview.interval)
    }

    fun autoPlay(text: String) {
        // No onError: the voice failing is already reported through ttsError,
        // and a preference read that fails has nowhere more specific to go.
        launchGuarded(TAG) {
            if (preferenceManager.isAutoPlayEnabled.first()) {
                ttsHelper.speak(text)
            }
        }
    }

    /**
     * Silences the engine when the screen goes away.
     *
     * TTSHelper is a @Singleton and was only ever torn down in
     * MainActivity.onDestroy behind `isFinishing`, which is false when the app is
     * merely backgrounded - so a word spoken here kept playing after the user
     * switched tabs or left the app. The microphone was already released on both
     * paths; the voice was not.
     */
    fun stopSpeaking() {
        ttsHelper.stop()
    }

    fun speak(text: String) {
        ttsHelper.speak(text)
    }

    fun dismissTtsError() {
        ttsHelper.dismissError()
    }

    /**
     * Adds the points, advances the streak and records the day.
     *
     * Called from inside [submitReview]'s transaction rather than opening one of its
     * own, so it commits with the card it belongs to. It used to launch a second
     * coroutine, which meant the re-entry guard could drop before this landed and an
     * exception here had nowhere to go but the default handler.
     */
    private suspend fun awardXp(points: Int) {
        val stats = userStatsDao.getUserStatsOnce() ?: UserStatsEntity()
        val now = System.currentTimeMillis()
        val dateStr = LocalDate.now().format(DateTimeFormatter.ISO_LOCAL_DATE)

        userStatsDao.insertOrUpdate(
            stats.copy(
                xp = stats.xp + points.coerceAtMost((MAX_LIFETIME_XP - stats.xp).coerceAtLeast(0)),
                streak = nextStreak(stats.streak, stats.lastActivityTimestamp, now).coerceAtMost(MAX_STREAK),
                lastActivityTimestamp = now
            )
        )

        // The heatmap's row for today.
        activityDao.addXp(dateStr, points)
    }

    companion object {
        private const val TAG = "StudyViewModel"

        const val XP_PER_CARD = 10

        /**
         * The daily goal ring's target, written once: the Dashboard drew its own
         * literal 50 with nothing tying it to what a reviewed card pays out.
         */
        const val DAILY_XP_GOAL = XP_PER_CARD * 5

        /**
         * Due cards still waiting in this sitting.
         *
         * Derived from the live queue, not the load-time snapshot: a scheduled sitting
         * holds exactly the due cards, a success removes one and Again re-queues it
         * (it is due again at once), so the queue length is the count. Extra practice
         * is by definition nothing due. Mirrors remainingDueCount in web/src/hooks/useStudy.ts.
         */
        /**
         * Whether a screen entry should load a deck: when no sitting has been kicked
         * off, or when the one that was held nothing. See [loadedEmptyDeck].
         */
        internal fun needsKickoff(kickoffDone: Boolean, loadedEmptyDeck: Boolean): Boolean =
            !kickoffDone || loadedEmptyDeck

        internal fun remainingDueCount(queueSize: Int, isExtraPractice: Boolean): Int =
            if (isExtraPractice) 0 else queueSize

        /** A first review has no preceding review interval; card creation is unrelated. */
        internal fun elapsedReviewDays(previousReview: Long?, now: Long): Int =
            previousReview?.let { maxOf(0L, (now - it) / 86_400_000L).toInt() } ?: 0

        internal fun nextStreak(currentStreak: Int, lastActivity: Long, now: Long): Int {
            if (lastActivity <= 0L || currentStreak <= 0) return 1
            return when (daysBetween(lastActivity, now)) {
                0L -> currentStreak
                1L -> currentStreak + 1
                else -> 1
            }
        }

        private fun daysBetween(from: Long, to: Long): Long {
            val zone = ZoneId.systemDefault()
            return ChronoUnit.DAYS.between(
                Instant.ofEpochMilli(from).atZone(zone).toLocalDate(),
                Instant.ofEpochMilli(to).atZone(zone).toLocalDate()
            )
        }
    }
}
