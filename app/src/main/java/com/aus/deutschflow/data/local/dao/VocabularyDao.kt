package com.aus.deutschflow.data.local.dao

import androidx.room.*
import com.aus.deutschflow.data.local.entities.ARCHIVED_VOCABULARY_KEY
import com.aus.deutschflow.data.local.entities.VocabularyEntity
import com.aus.deutschflow.data.local.entities.germanKey
import com.aus.deutschflow.data.local.entities.sameVocabularySense
import kotlinx.coroutines.flow.Flow

/** The row [VocabularyDao.masteryCounts] returns; its column names are these fields. */
data class MasteryCounts(
    val totalWords: Int,
    val masteredWords: Int,
    val learningWords: Int,
    val newWords: Int
)

data class VocabularyIdentity(
    val id: Int, val germanTextKey: String, val remoteId: String,
    val germanText: String, val englishTranslation: String, val article: String
)

@Dao
interface VocabularyDao {
    @Query("SELECT id, germanTextKey, remoteId, germanText, englishTranslation, article FROM vocabulary WHERE germanTextKey != '__archived_deleted__'")
    suspend fun getVocabularyIdentities(): List<VocabularyIdentity>

    @Query("SELECT * FROM vocabulary WHERE germanTextKey != '__archived_deleted__' ORDER BY timestamp DESC")
    fun getAllVocabulary(): Flow<List<VocabularyEntity>>

    @Query("SELECT * FROM vocabulary WHERE germanTextKey != '__archived_deleted__' ORDER BY timestamp DESC")
    suspend fun getAllVocabularyList(): List<VocabularyEntity>

    /** How many, without reading any of them. See TranscriptDao.countTranscripts. */
    @Query("SELECT COUNT(*) FROM vocabulary WHERE germanTextKey != '__archived_deleted__'")
    fun countVocabulary(): Flow<Int>

    /**
     * The words ready for review: those whose nextReview has passed.
     *
     * Scheduled reviews come first, in the order they fell due; words never answered
     * (nextReview = 0) follow, newest first. Sorting on nextReview alone put every
     * unseen word ahead of every review, so a library with a backlog of new material
     * buried the reviews it was the scheduler's whole job to surface. A review has a
     * date it is owed on; new material does not.
     *
     * Archived placeholder rows (__archived_deleted__) are strictly excluded so they never
     * enter the study queue.
     */
    @Query(
        "SELECT * FROM vocabulary WHERE germanTextKey != '__archived_deleted__' AND nextReview <= :currentTime " +
            "ORDER BY CASE WHEN nextReview = 0 THEN 1 ELSE 0 END, nextReview ASC, timestamp DESC"
    )
    fun getDueVocabulary(currentTime: Long): Flow<List<VocabularyEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertVocabulary(vocabulary: VocabularyEntity)

    @Delete
    suspend fun deleteVocabulary(vocabulary: VocabularyEntity)

    @Update
    suspend fun updateVocabulary(vocabulary: VocabularyEntity)

    @Query("DELETE FROM vocabulary")
    suspend fun deleteAll()

    /**
     * The row holding this word, whatever case or umlaut spelling it was written in.
     *
     * Matched on the folded key rather than on germanText's NOCASE collation, which
     * only ever folded ASCII - see [VocabularyEntity.germanTextKey].
     */
    @Query("SELECT * FROM vocabulary WHERE germanTextKey = :key ORDER BY id LIMIT 1")
    suspend fun findByKey(key: String): VocabularyEntity?

    @Query("SELECT * FROM vocabulary WHERE germanTextKey = :key ORDER BY id")
    suspend fun findAllByKey(key: String): List<VocabularyEntity>

    @Query("SELECT * FROM vocabulary WHERE remoteId = :remoteId ORDER BY id LIMIT 1")
    suspend fun findByRemoteId(remoteId: String): VocabularyEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertSense(vocabulary: VocabularyEntity): Long

    /** Convenience for callers holding the word as the user wrote it. */
    suspend fun findByGermanText(germanText: String): VocabularyEntity? =
        findByKey(germanKey(germanText))

    @Query("DELETE FROM vocabulary WHERE id = :id")
    suspend fun deleteById(id: Int)

    @Query("SELECT COUNT(*) FROM vocabulary WHERE germanTextKey != '__archived_deleted__'")
    suspend fun countOnce(): Int

    @Query("SELECT * FROM vocabulary WHERE germanTextKey != '__archived_deleted__' ORDER BY id ASC LIMIT 1 OFFSET :offset")
    suspend fun nthById(offset: Int): VocabularyEntity?

    /**
     * The word of the day for [wordDay], read as one row rather than the library.
     *
     * The same choice as DailyWord.select - position `wordDay mod size` in id order -
     * but without materialising every row to make it. DailyWord used to load the whole
     * library for this, and it runs on every widget redraw, which follows every write
     * to the library. One transaction, so the count and the fetch see the same table.
     */
    @Transaction
    suspend fun wordOfTheDay(wordDay: Long): VocabularyEntity? {
        val size = countOnce()
        if (size == 0) return null
        return nthById(Math.floorMod(wordDay, size.toLong()).toInt())
    }

    /**
     * The library's mastery split, counted by SQLite rather than by loading every row.
     *
     * The Dashboard used to map the whole table on every change to it. The buckets are
     * those DashboardViewModel defines: never answered is new; answered and on an
     * interval of [masteredDays] or more is mastered; answered on a shorter one is
     * learning - one axis, so they always sum to the total.
     */
    @Query(
        "SELECT COUNT(*) AS totalWords, " +
            "COALESCE(SUM(CASE WHEN reviewCount > 0 AND `interval` >= :masteredDays THEN 1 ELSE 0 END), 0) AS masteredWords, " +
            "COALESCE(SUM(CASE WHEN reviewCount > 0 AND `interval` < :masteredDays THEN 1 ELSE 0 END), 0) AS learningWords, " +
            "COALESCE(SUM(CASE WHEN reviewCount = 0 THEN 1 ELSE 0 END), 0) AS newWords " +
            "FROM vocabulary WHERE germanTextKey != '__archived_deleted__'"
    )
    fun masteryCounts(masteredDays: Int): Flow<MasteryCounts>

    /** The row as it is now, for callers holding a snapshot that may have gone stale. */
    @Query("SELECT * FROM vocabulary WHERE id = :id")
    suspend fun findById(id: Int): VocabularyEntity?

    /**
     * Writes a review's outcome and nothing else.
     *
     * A review must not be a full-row `@Update`: Study holds the deck as snapshots
     * taken when the sitting began, and writing one of those back reverted any edit
     * the user had made in the library since - the word, its translation, its grammar.
     *
     * @return the number of rows changed; 0 when the word no longer exists.
     */
    @Query(
        "UPDATE vocabulary SET nextReview = :nextReview, `interval` = :interval, " +
            "easeFactor = :easeFactor, reviewCount = :reviewCount, lastModifiedAt = :lastModifiedAt, " +
            "lastStudiedAt = :lastStudiedAt WHERE id = :id"
    )
    suspend fun updateSchedule(
        id: Int,
        nextReview: Long,
        interval: Int,
        easeFactor: Float,
        reviewCount: Int,
        lastModifiedAt: Long,
        lastStudiedAt: Long
    ): Int

    /**
     * Moves a word's review history onto another row.
     *
     * review_events carries no foreign key, so nothing else keeps a card's history
     * attached when its id changes - and a merge or an undo is exactly that.
     */
    @Query("UPDATE review_events SET vocabularyId = :to WHERE vocabularyId = :from")
    suspend fun reassignReviewEvents(from: Int, to: Int)

    @Query(
        "SELECT MAX(reviewedAtTimestamp) FROM review_events " +
            "WHERE vocabularyId = :vocabularyId AND (isExtraPractice = 0 OR rating = 'AGAIN') " +
            "AND reviewedAtTimestamp > 0 AND reviewedAtTimestamp <= :maxTimestamp"
    )
    suspend fun latestStudyTimestampForVocab(vocabularyId: Int, maxTimestamp: Long): Long?

    /** Undo restores the original card identity even if another meaning was added. */
    @Transaction
    suspend fun restore(entry: VocabularyEntity) {
        val key = germanKey(entry.germanText)
        if (key == ARCHIVED_VOCABULARY_KEY || entry.germanTextKey == ARCHIVED_VOCABULARY_KEY) return
        if (findByRemoteId(entry.remoteId) != null) return

        // Room never reuses an automatically generated ID. If an explicit write
        // claimed it, the old ID can no longer safely identify its review events.
        val id = entry.id.takeIf { it != 0 && findById(it) == null } ?: 0
        insertSense(entry.copy(
            id = id,
            germanTextKey = key,
            lastModifiedAt = maxOf(entry.lastModifiedAt, System.currentTimeMillis())
        ))
    }

    /** Edit by ID. Repeated AI saves can enrich one matching sense. */
    @Transaction
    suspend fun save(entry: VocabularyEntity, separateSense: Boolean = false) {
        val key = germanKey(entry.germanText)
        if (key == ARCHIVED_VOCABULARY_KEY || entry.germanTextKey == ARCHIVED_VOCABULARY_KEY) return
        val now = System.currentTimeMillis()
        if (entry.id != 0) {
            val current = checkNotNull(findById(entry.id)) { "Vocabulary card no longer exists." }
            check(current.remoteId == entry.remoteId) { "Vocabulary card identity changed." }
            updateVocabulary(entry.copy(
                germanTextKey = key,
                remoteId = current.remoteId,
                nextReview = current.nextReview,
                interval = current.interval,
                easeFactor = current.easeFactor,
                reviewCount = current.reviewCount,
                lastModifiedAt = maxOf(current.lastModifiedAt, entry.lastModifiedAt, now),
                lastStudiedAt = current.lastStudiedAt
            ))
            return
        }

        val existing = if (separateSense) null else
            findAllByKey(key).filter { sameVocabularySense(it, entry) }.singleOrNull()
        if (existing == null) {
            insertSense(entry.copy(germanTextKey = key, lastModifiedAt = maxOf(entry.lastModifiedAt, now)))
        } else {
            updateVocabulary(existing.mergedWith(entry, now))
        }
    }
}
