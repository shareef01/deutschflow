package com.aus.deutschflow.data.local

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aus.deutschflow.data.local.dao.MasteryCounts
import com.aus.deutschflow.data.local.dao.VocabularyDao
import com.aus.deutschflow.service.DailyWord
import com.aus.deutschflow.data.local.entities.ARCHIVED_VOCABULARY_KEY
import com.aus.deutschflow.data.local.entities.ReviewEventEntity
import com.aus.deutschflow.data.local.entities.VocabularyEntity
import com.aus.deutschflow.data.local.entities.germanKey
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class VocabularyDaoTest {

    private lateinit var database: AppDatabase
    private lateinit var dao: VocabularyDao

    @Before
    fun setup() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            AppDatabase::class.java
        ).allowMainThreadQueries().build()
        dao = database.vocabularyDao()
    }

    @After
    fun teardown() {
        database.close()
    }

    @Test
    fun insertAndGetAllVocabulary() = runBlocking {
        val item = VocabularyEntity(germanText = "Lernen", englishTranslation = "Learn")
        dao.insertVocabulary(item)
        
        val allItems = dao.getAllVocabulary().first()
        assertEquals(1, allItems.size)
        assertEquals("Lernen", allItems[0].germanText)
    }

    @Test
    fun deleteVocabulary() = runBlocking {
        val item = VocabularyEntity(id = 1, germanText = "Lernen", englishTranslation = "Learn")
        dao.insertVocabulary(item)
        dao.deleteVocabulary(item)

        val allItems = dao.getAllVocabulary().first()
        assertTrue(allItems.isEmpty())
    }

    @Test
    fun staleContentEditsAndRenamesKeepTheCommittedSchedule() = runBlocking {
        dao.save(VocabularyEntity(germanText = "Haus", englishTranslation = "house"))
        val snapshot = dao.getAllVocabularyList().single()
        dao.updateSchedule(snapshot.id, 2_000_000_000_000L, 6, 2.4f, 2, 10_000L, 10_000L)
        dao.save(snapshot.copy(englishTranslation = "a house"))
        val edited = requireNotNull(dao.findById(snapshot.id))
        assertEquals("a house", edited.englishTranslation)
        assertEquals(2, edited.reviewCount)
        assertEquals(6, edited.interval)
        assertEquals(2_000_000_000_000L, edited.nextReview)
        assertEquals(2.4f, edited.easeFactor, 0.001f)
        dao.save(snapshot.copy(germanText = "Gebäude", englishTranslation = "building"))
        val renamed = requireNotNull(dao.findById(snapshot.id))
        assertEquals("Gebäude", renamed.germanText)
        assertEquals(edited.nextReview, renamed.nextReview)
        assertEquals(edited.interval, renamed.interval)
        assertEquals(edited.reviewCount, renamed.reviewCount)
        assertEquals(snapshot.remoteId, renamed.remoteId)
    }

    // --- save: the one way a word enters or changes -----------------------------

    @Test
    fun savingAWordTheLibraryDoesNotHaveInsertsIt() = runBlocking {
        dao.save(VocabularyEntity(germanText = "Hund", englishTranslation = "dog"))

        val saved = dao.getAllVocabulary().first()
        assertEquals(1, saved.size)
        assertEquals("Hund", saved.first().germanText)
    }

    @Test
    fun savingTheSameWordAgainEnrichesItRatherThanCopyingIt() = runBlocking {
        dao.save(VocabularyEntity(germanText = "Hund", englishTranslation = "dog", article = "der"))
        // A second lookup provides the example and plural.
        dao.save(
            VocabularyEntity(
                germanText = "Hund",
                englishTranslation = "dog",
                exampleSentence = "Der Hund schläft.",
                article = "der",
                plural = "Hunde"
            )
        )

        val saved = dao.getAllVocabulary().first()
        assertEquals("one word, not two", 1, saved.size)
        assertEquals("der", saved.first().article)
        assertEquals("Hunde", saved.first().plural)
        assertEquals("Der Hund schläft.", saved.first().exampleSentence)
    }

    @Test
    fun nounAndVerbCanShareTheSameLookupKey() = runBlocking {
        dao.save(VocabularyEntity(germanText = "Essen", englishTranslation = "food", article = "das"))
        dao.save(VocabularyEntity(germanText = "essen", englishTranslation = "to eat"))

        val saved = dao.findAllByKey(germanKey("Essen"))
        assertEquals(setOf("food", "to eat"), saved.map { it.englishTranslation }.toSet())
        assertEquals(2, saved.map { it.remoteId }.toSet().size)
    }

    @Test
    fun editingAWordInPlaceIsNotTreatedAsASecondSighting() = runBlocking {
        dao.save(
            VocabularyEntity(
                germanText = "Hund",
                englishTranslation = "dog",
                article = "der"
            )
        )
        val stored = dao.getAllVocabulary().first().first()

        // The user corrects the translation. An explicit edit wins outright - it is a
        // correction, not another sighting - so a blank field here would clear.
        dao.save(stored.copy(englishTranslation = "hound"))

        val saved = dao.getAllVocabulary().first()
        assertEquals(1, saved.size)
        assertEquals("hound", saved.first().englishTranslation)
        assertEquals("der", saved.first().article)
        assertEquals(stored.id, saved.first().id)
    }

    @Test
    fun renamingAWordOntoAnExistingSpellingKeepsBothCards() = runBlocking {
        dao.save(
            VocabularyEntity(
                germanText = "Hund",
                englishTranslation = "dog",
                article = "der"
            )
        )
        dao.save(
            VocabularyEntity(
                germanText = "Hnud",
                englishTranslation = "dog, mistyped",
                exampleSentence = "Der Hund schläft."
            )
        )
        val typo = dao.getAllVocabulary().first().first { it.germanText == "Hnud" }

        dao.save(typo.copy(germanText = "Hund"))

        val saved = dao.findAllByKey(germanKey("Hund"))
        assertEquals(2, saved.size)
        assertEquals("der", saved.single { it.id != typo.id }.article)
        val edited = saved.single { it.id == typo.id }
        assertEquals("Der Hund schläft.", edited.exampleSentence)
        assertEquals("dog, mistyped", edited.englishTranslation)
    }

    // --- queries that replaced whole-library reads ------------------------------

    /**
     * The word of the day is now chosen in SQL; it must be exactly the word the
     * pure rule (DailyWord.select) picks from the full list, day after day - including
     * after a deletion leaves a gap in the ids.
     */
    @Test
    fun theOneRowWordOfTheDayMatchesTheRule() = runBlocking {
        assertEquals("an empty library has none", null, dao.wordOfTheDay(20_000L))
        repeat(7) { dao.save(VocabularyEntity(germanText = "wort$it", englishTranslation = "word$it")) }
        dao.deleteById(dao.getAllVocabulary().first().minOf { it.id } + 2)

        val all = dao.getAllVocabulary().first()
        for (day in 20_000L until 20_014L) {
            assertEquals("day $day", DailyWord.select(all, day), dao.wordOfTheDay(day))
        }
    }

    /** The Dashboard's split, counted in SQL, matches the buckets it used to compute. */
    @Test
    fun masteryCountsSplitTheLibraryOnOneAxis() = runBlocking {
        assertEquals(MasteryCounts(0, 0, 0, 0), dao.masteryCounts(21).first())

        dao.save(VocabularyEntity(germanText = "neu", englishTranslation = "new"))
        dao.save(VocabularyEntity(germanText = "lernend", englishTranslation = "learning", reviewCount = 2, interval = 6))
        dao.save(VocabularyEntity(germanText = "sicher", englishTranslation = "mastered", reviewCount = 5, interval = 40))
        dao.save(VocabularyEntity(germanText = "grenze", englishTranslation = "boundary", reviewCount = 3, interval = 21))

        assertEquals(MasteryCounts(totalWords = 4, masteredWords = 2, learningWords = 1, newWords = 1), dao.masteryCounts(21).first())
    }

    // --- learning data across merge and undo -------------------------------------

    private suspend fun stored(german: String): VocabularyEntity =
        requireNotNull(dao.findByGermanText(german)) { "$german was never stored" }

    private suspend fun recordReview(vocabularyId: Int) =
        database.reviewEventDao().insert(
            ReviewEventEntity(
                vocabularyId = vocabularyId,
                rating = "GOOD",
                scheduledDays = 1,
                actualDays = 1,
                reviewedAtTimestamp = System.currentTimeMillis(),
                isExtraPractice = false
            )
        )

    private suspend fun eventIds(): List<Int> =
        database.reviewEventDao().getAllEvents().first().map { it.vocabularyId }

    @Test
    fun renamingAStudiedCardOntoANewOneKeepsItsProgressAndHistory() = runBlocking {
        dao.save(VocabularyEntity(germanText = "Hund", englishTranslation = "dog"))
        dao.save(
            VocabularyEntity(
                germanText = "Hnud",
                englishTranslation = "dog",
                nextReview = 123_456L,
                interval = 40,
                easeFactor = 2.7f,
                reviewCount = 6
            )
        )
        val twin = stored("Hund")
        val studied = stored("Hnud")
        recordReview(studied.id)
        recordReview(studied.id)

        dao.save(studied.copy(germanText = "Hund"))

        assertEquals(2, dao.findAllByKey(germanKey("Hund")).size)
        assertEquals(twin, dao.findById(twin.id))
        val renamed = requireNotNull(dao.findById(studied.id))
        assertEquals(studied.remoteId, renamed.remoteId)
        assertEquals(6, renamed.reviewCount)
        assertEquals(40, renamed.interval)
        assertEquals(2.7f, renamed.easeFactor, 0.0001f)
        assertEquals(123_456L, renamed.nextReview)
        assertEquals(listOf(studied.id, studied.id), eventIds())
    }

    /** The other way round: renaming a new card onto a studied one must not reset it. */
    @Test
    fun renamingANewCardOntoAStudiedOneKeepsTheStudiedSchedule() = runBlocking {
        dao.save(
            VocabularyEntity(
                germanText = "Hund",
                englishTranslation = "dog",
                interval = 40,
                reviewCount = 6
            )
        )
        dao.save(VocabularyEntity(germanText = "Hnud", englishTranslation = "dog"))

        val studied = stored("Hund")
        val fresh = stored("Hnud")
        dao.save(fresh.copy(germanText = "Hund"))

        assertEquals(2, dao.findAllByKey(germanKey("Hund")).size)
        assertEquals(studied, dao.findById(studied.id))
        assertEquals(0, dao.findById(fresh.id)?.reviewCount)
        assertEquals(0, dao.findById(fresh.id)?.interval)
    }

    /**
     * Undo used to re-save the word under a fresh id, which cut it off from every
     * review it had ever had. The id is free - the table is AUTOINCREMENT - so it
     * comes back under its own.
     */
    @Test
    fun undoingADeleteBringsTheWordBackWithItsHistory() = runBlocking {
        dao.save(
            VocabularyEntity(
                germanText = "Übung",
                englishTranslation = "exercise",
                interval = 12,
                reviewCount = 3
            )
        )
        val word = stored("Übung")
        recordReview(word.id)

        dao.deleteVocabulary(word)
        dao.restore(word)

        val back = stored("Übung")
        assertEquals("same id, so the history is attached again", word.id, back.id)
        assertEquals(12, back.interval)
        assertEquals(3, back.reviewCount)
        assertEquals(listOf(word.id), eventIds())
    }

    /** Undo restores the original card beside a newly typed card. */
    @Test
    fun undoingAfterTheSpellingWasSavedAgainRestoresTheOriginalCard() = runBlocking {
        dao.save(
            VocabularyEntity(
                germanText = "Übung",
                englishTranslation = "exercise",
                interval = 12,
                reviewCount = 3
            )
        )
        val word = stored("Übung")
        recordReview(word.id)
        dao.deleteVocabulary(word)

        // Typed in again before Undo was pressed.
        dao.save(VocabularyEntity(germanText = "übung", englishTranslation = "practice"))
        val retyped = stored("Übung")

        dao.restore(word)

        val saved = dao.findAllByKey(germanKey("Übung"))
        assertEquals(2, saved.size)
        assertEquals(retyped, dao.findById(retyped.id))
        val restored = requireNotNull(dao.findById(word.id))
        assertEquals(word.remoteId, restored.remoteId)
        assertEquals(3, restored.reviewCount)
        assertEquals(12, restored.interval)
        assertEquals(listOf(word.id), eventIds())
    }

    @Test
    fun archivedDeletedVocabularyPlaceholderIsStrictlyIsolatedFromUserDecksAndStats() = runBlocking {
        // 1. Insert internal archived placeholder row directly
        val archived = VocabularyEntity(
            id = 100,
            germanText = "[Gelöscht]",
            germanTextKey = ARCHIVED_VOCABULARY_KEY,
            englishTranslation = "[Archived / Deleted Word]",
            timestamp = 0L,
            nextReview = Long.MAX_VALUE,
            interval = 0,
            reviewCount = 0,
            remoteId = "00000000-0000-4000-8000-000000000000",
            lastModifiedAt = 0L
        )
        dao.insertVocabulary(archived)

        // 2. Verified excluded from user-facing flows
        val allFlow = dao.getAllVocabulary().first()
        assertTrue("Archived placeholder must never appear in getAllVocabulary flow", allFlow.isEmpty())

        val allList = dao.getAllVocabularyList()
        assertTrue("Archived placeholder must never appear in getAllVocabularyList", allList.isEmpty())

        val due = dao.getDueVocabulary(Long.MAX_VALUE).first()
        assertTrue("Archived placeholder must never appear in getDueVocabulary queue", due.isEmpty())

        val countFlow = dao.countVocabulary().first()
        assertEquals("countVocabulary must be 0", 0, countFlow)

        val countOnce = dao.countOnce()
        assertEquals("countOnce must be 0", 0, countOnce)

        val wotd = dao.wordOfTheDay(12345L)
        assertEquals("wordOfTheDay must be null when only archived placeholder exists", null, wotd)

        val mastery = dao.masteryCounts(21).first()
        assertEquals("masteryCounts totalWords must be 0", 0, mastery.totalWords)

        // 3. User attempts to save or claim ARCHIVED_VOCABULARY_KEY are rejected
        dao.save(VocabularyEntity(germanText = "[Gelöscht]", germanTextKey = ARCHIVED_VOCABULARY_KEY, englishTranslation = "should not save"))
        dao.save(VocabularyEntity(germanText = ARCHIVED_VOCABULARY_KEY, englishTranslation = "should not save"))
        assertEquals("User save cannot create normal card with archived key", 0, dao.countOnce())

        // 4. User attempts to restore ARCHIVED_VOCABULARY_KEY are rejected
        dao.restore(archived.copy(id = 0, englishTranslation = "restored evil"))
        assertEquals("User restore cannot recreate archived key as user card", 0, dao.countOnce())

        // 5. Normal word insertion behaves normally alongside archived placeholder
        dao.save(VocabularyEntity(germanText = "Baum", englishTranslation = "tree"))
        assertEquals(1, dao.countOnce())
        val allAfterNormal = dao.getAllVocabularyList()
        assertEquals(1, allAfterNormal.size)
        assertEquals("Baum", allAfterNormal[0].germanText)
    }
}
