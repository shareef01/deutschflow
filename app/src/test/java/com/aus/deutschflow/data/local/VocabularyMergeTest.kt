package com.aus.deutschflow.data.local

import com.aus.deutschflow.data.local.dao.MasteryCounts
import com.aus.deutschflow.data.local.dao.VocabularyDao
import com.aus.deutschflow.data.local.dao.VocabularyIdentity
import com.aus.deutschflow.data.local.entities.ARCHIVED_VOCABULARY_KEY
import com.aus.deutschflow.data.local.entities.ReviewEventEntity
import com.aus.deutschflow.data.local.entities.VocabularyEntity
import com.aus.deutschflow.data.local.entities.germanKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The rule that decides what a word looks like after being met twice.
 *
 * A pure function over a plain data class, so it is tested here rather than through a
 * database - and it is worth testing on its own because MIGRATION_6_7 has to reproduce
 * it in SQL for the duplicates that already exist, and the two have to agree.
 */
class VocabularyMergeTest {

    private fun word(
        id: Int = 1,
        german: String = "Hund",
        english: String = "dog",
        timestamp: Long = 1_000,
        example: String = "",
        article: String = "",
        plural: String = "",
        conjugation: String = "",
        lastModifiedAt: Long = 1_000
    ) = VocabularyEntity(
        id = id,
        germanText = german,
        englishTranslation = english,
        timestamp = timestamp,
        exampleSentence = example,
        article = article,
        plural = plural,
        conjugation = conjugation,
        lastModifiedAt = lastModifiedAt
    )

    @Test
    fun `an interrogation fills in the grammar a hand-typed word lacked`() {
        val typed = word(english = "dog")
        val interrogated = word(
            id = 0,
            english = "dog",
            timestamp = 2_000,
            example = "Der Hund schläft.",
            article = "der",
            plural = "Hunde"
        )

        val merged = typed.mergedWith(interrogated)

        assertEquals("der", merged.article)
        assertEquals("Hunde", merged.plural)
        assertEquals("Der Hund schläft.", merged.exampleSentence)
    }

    @Test
    fun `a blank field in the newcomer never erases what was already known`() {
        val known = word(
            example = "Der Hund schläft.",
            article = "der",
            plural = "Hunde",
            conjugation = "laufen"
        )

        // A word saved again from a transcript carries none of the grammar.
        val merged = known.mergedWith(word(id = 0, example = "", article = "", plural = ""))

        assertEquals("der", merged.article)
        assertEquals("Hunde", merged.plural)
        assertEquals("laufen", merged.conjugation)
        assertEquals("Der Hund schläft.", merged.exampleSentence)
    }

    @Test
    fun `the surviving row keeps its own id and spelling`() {
        val existing = word(id = 7, german = "Hund")

        val merged = existing.mergedWith(word(id = 0, german = "hund"))

        assertEquals(7, merged.id)
        // Re-saving a word should not silently recapitalise it in the library.
        assertEquals("Hund", merged.germanText)
    }

    @Test
    fun `the later timestamp wins, whichever side it is on`() {
        assertEquals(2_000, word(timestamp = 1_000).mergedWith(word(timestamp = 2_000)).timestamp)
        // An older sighting must not drag a word back down the list.
        assertEquals(2_000, word(timestamp = 2_000).mergedWith(word(timestamp = 1_000)).timestamp)
    }

    @Test
    fun `a newcomer's translation replaces the old one when it has any`() {
        val merged = word(english = "dog").mergedWith(word(id = 0, english = "hound"))

        assertEquals("hound", merged.englishTranslation)
    }

    @Test
    fun `mergedWith advances lastModifiedAt to max of existing, incoming, and now`() {
        val existing = word(lastModifiedAt = 1_000)
        val incoming = word(id = 0, lastModifiedAt = 2_000)
        val now = 3_000L

        val merged = existing.mergedWith(incoming, now = now)
        assertEquals(3_000L, merged.lastModifiedAt)

        // If incoming has a higher lastModifiedAt than now
        val futureIncoming = word(id = 0, lastModifiedAt = 5_000)
        val mergedFuture = existing.mergedWith(futureIncoming, now = now)
        assertEquals(5_000L, mergedFuture.lastModifiedAt)

        // If existing has higher lastModifiedAt
        val pastIncoming = word(id = 0, lastModifiedAt = 500)
        val mergedPast = word(lastModifiedAt = 4_000).mergedWith(pastIncoming, now = 2_000)
        assertEquals(4_000L, mergedPast.lastModifiedAt)
    }

    /** The lookup's "not a noun" placeholder must not erase a real article. */
    @Test
    fun `a none article never overwrites a real one`() {
        val noun = word(german = "Essen", english = "food", article = "das")
        val verb = word(id = 0, german = "essen", english = "to eat", article = "none")

        assertEquals("das", noun.mergedWith(verb).article)
    }

    @Test
    fun `a real article still replaces a none left by an older build`() {
        val stale = word(article = "none")
        assertEquals("der", stale.mergedWith(word(id = 0, article = "der")).article)
    }

    // --- choosing a schedule: the same ranking MIGRATION_12_13 / 14_15 use -------

    private fun scheduled(reviewCount: Int, interval: Int, ease: Float = 2.5f, next: Long = 0) =
        word().copy(reviewCount = reviewCount, interval = interval, easeFactor = ease, nextReview = next)

    @Test
    fun `the further-along schedule is taken whole`() {
        val fresh = scheduled(reviewCount = 0, interval = 0)
        val studied = scheduled(reviewCount = 6, interval = 40, ease = 2.7f, next = 99)

        val result = fresh.withFurthestScheduleOf(studied)

        assertEquals(6, result.reviewCount)
        assertEquals(40, result.interval)
        assertEquals(2.7f, result.easeFactor, 0.0001f)
        assertEquals(99L, result.nextReview)
    }

    @Test
    fun `a less-studied schedule never replaces a further one`() {
        val studied = scheduled(reviewCount = 6, interval = 40)
        val result = studied.withFurthestScheduleOf(scheduled(reviewCount = 0, interval = 0))
        assertEquals(6, result.reviewCount)
        assertEquals(40, result.interval)
    }

    @Test
    fun `interval breaks a tie on review count, and a full tie keeps this row`() {
        val shorter = scheduled(reviewCount = 3, interval = 6, ease = 2.1f)
        val longer = scheduled(reviewCount = 3, interval = 15, ease = 2.4f)

        assertEquals(15, shorter.withFurthestScheduleOf(longer).interval)
        assertEquals(2.4f, shorter.withFurthestScheduleOf(longer).easeFactor, 0.0001f)

        val twin = scheduled(reviewCount = 3, interval = 6, ease = 1.9f)
        assertEquals(2.1f, shorter.withFurthestScheduleOf(twin).easeFactor, 0.0001f)
    }

    @Test
    fun `choosing a schedule leaves the content alone`() {
        val content = word(english = "dog", article = "der")
        val result = content.withFurthestScheduleOf(scheduled(reviewCount = 4, interval = 10).copy(englishTranslation = "x"))
        assertEquals("dog", result.englishTranslation)
        assertEquals("der", result.article)
    }

    @Test
    fun `preserves a recent lapse over an older mastered schedule`() {
        val matureSurvivor = scheduled(reviewCount = 5, interval = 30, ease = 2.6f, next = 200_000L)
            .copy(lastModifiedAt = 1000L)
        val recentLapse = scheduled(reviewCount = 0, interval = 0, ease = 2.4f, next = 0L)
            .copy(lastModifiedAt = 5000L)

        val merged = matureSurvivor.withFurthestScheduleOf(
            recentLapse,
            now = 5000L,
            thisLastStudiedAt = 1000L,
            otherLastStudiedAt = 5000L
        )
        assertEquals(0, merged.reviewCount)
        assertEquals(0, merged.interval)
        assertEquals(0L, merged.nextReview)
        assertEquals(2.4f, merged.easeFactor, 0.0001f)
    }

    @Test
    fun `preserves a recent remastering over an older lapse`() {
        val lapsedSurvivor = scheduled(reviewCount = 0, interval = 0, ease = 2.3f, next = 0L)
            .copy(lastModifiedAt = 1000L)
        val remastered = scheduled(reviewCount = 4, interval = 15, ease = 2.5f, next = 300_000L)
            .copy(lastModifiedAt = 5000L)

        val merged = lapsedSurvivor.withFurthestScheduleOf(
            remastered,
            now = 5000L,
            thisLastStudiedAt = 1000L,
            otherLastStudiedAt = 5000L
        )
        assertEquals(4, merged.reviewCount)
        assertEquals(15, merged.interval)
        assertEquals(300_000L, merged.nextReview)
        assertEquals(2.5f, merged.easeFactor, 0.0001f)
    }

    @Test
    fun `preserves recent lapse even when content was edited after the lapse`() {
        // Survivor was mastered at T=1000, then had typo/content edited at T=9000
        val matureSurvivorEdited = scheduled(reviewCount = 5, interval = 30, ease = 2.6f, next = 200_000L)
            .copy(lastModifiedAt = 9000L)
        // Card lapsed at T=2000
        val recentLapse = scheduled(reviewCount = 0, interval = 0, ease = 2.4f, next = 0L)
            .copy(lastModifiedAt = 2000L)

        // Study timestamps (1000 vs 2000) determine that the lapse is the latest learning event,
        // ignoring lastModifiedAt (9000) from typographical edits.
        val merged = matureSurvivorEdited.withFurthestScheduleOf(
            recentLapse,
            now = 5000L,
            thisLastStudiedAt = 1000L,
            otherLastStudiedAt = 2000L
        )
        assertEquals(0, merged.reviewCount)
        assertEquals(0, merged.interval)
        assertEquals(0L, merged.nextReview)
        assertEquals(2.4f, merged.easeFactor, 0.0001f)
    }

    @Test
    fun `favors due or lapsed card when timestamps are tied to avoid burying review`() {
        val futureCard = scheduled(reviewCount = 3, interval = 20, ease = 2.5f, next = 150_000L)
            .copy(lastModifiedAt = 2000L)
        val dueCard = scheduled(reviewCount = 0, interval = 0, ease = 2.3f, next = 0L)
            .copy(lastModifiedAt = 2000L)

        val merged = futureCard.withFurthestScheduleOf(dueCard, now = 50_000L)
        assertEquals(0, merged.interval)
        assertEquals(0L, merged.nextReview)
        assertEquals(2.3f, merged.easeFactor, 0.0001f)
    }

    @Test
    fun `favors sooner review when both future schedules have tied timestamps`() {
        val furtherCard = scheduled(reviewCount = 4, interval = 25, ease = 2.6f, next = 250_000L)
            .copy(lastModifiedAt = 1000L)
        val soonerCard = scheduled(reviewCount = 3, interval = 10, ease = 2.5f, next = 100_000L)
            .copy(lastModifiedAt = 1000L)

        val merged = furtherCard.withFurthestScheduleOf(soonerCard, now = 50_000L)
        assertEquals(100_000L, merged.nextReview)
        assertEquals(10, merged.interval)
    }

    @Test
    fun `ensures unreviewed content edits never wipe out existing study progress`() {
        val studiedSurvivor = scheduled(reviewCount = 5, interval = 30, ease = 2.6f, next = 200_000L)
            .copy(lastModifiedAt = 1000L)
        val unreviewedEdit = scheduled(reviewCount = 0, interval = 0, ease = 2.5f, next = 0L)
            .copy(lastModifiedAt = 9000L)

        val merged = studiedSurvivor.withFurthestScheduleOf(unreviewedEdit, now = 9000L)
        assertEquals(5, merged.reviewCount)
        assertEquals(30, merged.interval)
        assertEquals(200_000L, merged.nextReview)
    }

    @Test
    fun `preserves recent lapse when incoming card had a content edit after the lapse`() {
        val lapsedSurvivor = scheduled(reviewCount = 0, interval = 0, ease = 2.4f, next = 0L)
            .copy(lastModifiedAt = 5000L)
        val editedMastered = scheduled(reviewCount = 5, interval = 30, ease = 2.6f, next = 200_000L)
            .copy(lastModifiedAt = 9000L) // Content edited after the lapse

        // Using actual study event timestamps: lapse occurred at 5000L, mature review was at 1000L
        val merged = lapsedSurvivor.withFurthestScheduleOf(
            other = editedMastered,
            now = 9000L,
            thisLastStudiedAt = 5000L,
            otherLastStudiedAt = 1000L
        )

        // The recent failure must be preserved and NOT postponed into the future
        assertEquals(0, merged.reviewCount)
        assertEquals(0, merged.interval)
        assertEquals(0L, merged.nextReview)
        assertEquals(2.4f, merged.easeFactor, 0.0001f)
    }

    @Test
    fun `preserves recent lapse even without study timestamps when content was edited later`() {
        // Without explicit review event timestamps, Safety-in-Favor-of-Recall prevents postponing lapsed cards
        val lapsedSurvivor = scheduled(reviewCount = 0, interval = 0, ease = 2.4f, next = 0L)
            .copy(lastModifiedAt = 5000L)
        val editedMastered = scheduled(reviewCount = 5, interval = 30, ease = 2.6f, next = 200_000L)
            .copy(lastModifiedAt = 9000L)

        val merged = lapsedSurvivor.withFurthestScheduleOf(
            other = editedMastered,
            now = 9000L
        )

        assertEquals(0, merged.reviewCount)
        assertEquals(0, merged.interval)
        assertEquals(0L, merged.nextReview)
    }

    @Test
    fun `archived deleted vocabulary key is protected and cannot collide with normal user words`() {
        assertEquals("__archived_deleted__", ARCHIVED_VOCABULARY_KEY)

        // Normal words with similar text never generate the reserved archived key
        assertNotEquals(ARCHIVED_VOCABULARY_KEY, germanKey("[Gelöscht]"))
        assertNotEquals(ARCHIVED_VOCABULARY_KEY, germanKey("geloescht"))
        assertNotEquals(ARCHIVED_VOCABULARY_KEY, germanKey("Gelöscht"))
        assertNotEquals(ARCHIVED_VOCABULARY_KEY, germanKey("Archived"))

        // The archived placeholder entity schedule is set to Long.MAX_VALUE so it never enters due reviews
        val archivedEntity = VocabularyEntity(
            id = 1,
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
        val now = System.currentTimeMillis()
        assertTrue("Archived placeholder nextReview must be in the infinite future", archivedEntity.nextReview > now)
        assertTrue("Archived placeholder nextReview must never fall due in 100 years", archivedEntity.nextReview > now + 100L * 365 * 24 * 3600 * 1000)
    }

    @Test
    fun `renaming a lapsed card preserves the mastered card and both histories`() = runTest {
        val rows = mutableMapOf<Int, VocabularyEntity>()
        val events = mutableListOf<ReviewEventEntity>()
        var nextId = 1

        val fakeDao = object : VocabularyDao {
            override suspend fun findAllByKey(key: String) = rows.values.filter { it.germanTextKey == key }
            override suspend fun findByRemoteId(remoteId: String) = rows.values.firstOrNull { it.remoteId == remoteId }
            override suspend fun insertSense(vocabulary: VocabularyEntity): Long {
                insertVocabulary(vocabulary)
                return rows.values.single { it.remoteId == vocabulary.remoteId }.id.toLong()
            }
            override suspend fun getVocabularyIdentities() =
                rows.values.map { VocabularyIdentity(it.id, it.germanTextKey, it.remoteId, it.germanText, it.englishTranslation, it.article) }
            override fun getAllVocabulary(): Flow<List<VocabularyEntity>> = emptyFlow()
            override suspend fun getAllVocabularyList(): List<VocabularyEntity> = rows.values.toList()
            override fun countVocabulary(): Flow<Int> = emptyFlow()
            override fun getDueVocabulary(currentTime: Long): Flow<List<VocabularyEntity>> = emptyFlow()
            override suspend fun insertVocabulary(vocabulary: VocabularyEntity) {
                val id = if (vocabulary.id == 0) nextId++ else vocabulary.id
                rows[id] = vocabulary.copy(id = id)
            }
            override suspend fun deleteVocabulary(vocabulary: VocabularyEntity) { rows.remove(vocabulary.id) }
            override suspend fun updateVocabulary(vocabulary: VocabularyEntity) { rows[vocabulary.id] = vocabulary }
            override suspend fun deleteAll() { rows.clear() }
            override suspend fun findByKey(key: String): VocabularyEntity? =
                rows.values.firstOrNull { it.germanTextKey == key }
            override suspend fun deleteById(id: Int) { rows.remove(id) }
            override suspend fun countOnce(): Int = rows.size
            override suspend fun nthById(offset: Int): VocabularyEntity? = rows.values.elementAtOrNull(offset)
            override fun masteryCounts(masteredDays: Int): Flow<MasteryCounts> = emptyFlow()
            override suspend fun findById(id: Int): VocabularyEntity? = rows[id]
            override suspend fun updateSchedule(
                id: Int,
                nextReview: Long,
                interval: Int,
                easeFactor: Float,
                reviewCount: Int,
                lastModifiedAt: Long,
                lastStudiedAt: Long
            ): Int = 1
            override suspend fun reassignReviewEvents(from: Int, to: Int) {
                for (i in events.indices) {
                    if (events[i].vocabularyId == from) {
                        events[i] = events[i].copy(vocabularyId = to)
                    }
                }
            }
            override suspend fun latestStudyTimestampForVocab(vocabularyId: Int, maxTimestamp: Long): Long? =
                events.filter {
                    it.vocabularyId == vocabularyId &&
                        (!it.isExtraPractice || it.rating == "AGAIN") &&
                        it.reviewedAtTimestamp in 1L..maxTimestamp
                }.maxOfOrNull { it.reviewedAtTimestamp }
        }

        val now = System.currentTimeMillis()
        val tenDaysAgo = now - 10 * 86_400_000L
        val yesterday = now - 1 * 86_400_000L

        // Card 1: "gehen" mastered 10 days ago, plus an extra-practice GOOD drill 1 hour ago
        fakeDao.insertVocabulary(
            VocabularyEntity(
                id = 1,
                germanText = "gehen",
                germanTextKey = germanKey("gehen"),
                englishTranslation = "to go",
                timestamp = tenDaysAgo,
                nextReview = now + 10 * 86_400_000L,
                interval = 20,
                easeFactor = 2.6f,
                reviewCount = 5,
                lastModifiedAt = now - 1_000L
            )
        )
        events.add(
            ReviewEventEntity(
                id = 1,
                vocabularyId = 1,
                rating = "GOOD",
                scheduledDays = 20,
                actualDays = 6,
                reviewedAtTimestamp = tenDaysAgo,
                isExtraPractice = false
            )
        )
        // Non-schedule-changing extra-practice drill after yesterday's lapse must NOT override the lapse
        events.add(
            ReviewEventEntity(
                id = 2,
                vocabularyId = 1,
                rating = "GOOD",
                scheduledDays = 20,
                actualDays = 9,
                reviewedAtTimestamp = now - 3_600_000L,
                isExtraPractice = true
            )
        )

        // Card 2: "laufen" lapsed yesterday with AGAIN (interval = 0, nextReview = 0)
        fakeDao.insertVocabulary(
            VocabularyEntity(
                id = 2,
                germanText = "laufen",
                germanTextKey = germanKey("laufen"),
                englishTranslation = "to run",
                timestamp = tenDaysAgo,
                nextReview = 0L,
                interval = 0,
                easeFactor = 2.3f,
                reviewCount = 0,
                lastModifiedAt = yesterday
            )
        )
        events.add(
            ReviewEventEntity(
                id = 3,
                vocabularyId = 2,
                rating = "AGAIN",
                scheduledDays = 10,
                actualDays = 10,
                reviewedAtTimestamp = yesterday,
                isExtraPractice = false
            )
        )

        // User renames Card 2 ("laufen") to "gehen", colliding with Card 1
        val card2 = fakeDao.findById(2)!!
        fakeDao.save(card2.copy(germanText = "gehen", englishTranslation = "to go / walk"))

        val renamed = fakeDao.findById(2)!!
        assertEquals("gehen", renamed.germanText)
        assertEquals(0, renamed.interval)
        assertEquals(0L, renamed.nextReview)
        assertEquals(0, renamed.reviewCount)
        assertEquals(2.3f, renamed.easeFactor, 0.0001f)
        assertEquals(20, fakeDao.findById(1)?.interval)
        assertEquals(listOf(1, 1, 2), events.map { it.vocabularyId })
    }
}
