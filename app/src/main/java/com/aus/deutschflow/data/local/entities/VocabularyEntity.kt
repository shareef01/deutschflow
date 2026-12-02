package com.aus.deutschflow.data.local.entities

import androidx.compose.runtime.Immutable
import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import java.text.Normalizer
import java.util.UUID

/** Locale-independent spelling lookup. Card identity belongs to [VocabularyEntity.remoteId]. */
fun germanKey(text: String): String = Normalizer.normalize(text, Normalizer.Form.NFC)
    .trim()
    .lowercase()
    .replace("ä", "ae")
    .replace("ö", "oe")
    .replace("ü", "ue")

/** Conservative match for repeated content where there is no shared card identity. */
fun sameVocabularySense(a: VocabularyEntity, b: VocabularyEntity): Boolean =
    sameVocabularySense(a.germanText, a.englishTranslation, a.article, b.germanText, b.englishTranslation, b.article)

fun sameVocabularySense(
    german: String, english: String, article: String,
    otherGerman: String, otherEnglish: String, otherArticle: String
): Boolean {
    fun canonical(text: String) = Normalizer.normalize(text.trim(), Normalizer.Form.NFC)
    fun articleKey(text: String) = text.trim().lowercase().takeUnless { it == NO_ARTICLE }.orEmpty()
    return canonical(german) == canonical(otherGerman) &&
        canonical(english) == canonical(otherEnglish) &&
        articleKey(article) == articleKey(otherArticle)
}

/**
 * The loose fold, for *matching* rather than for identity.
 *
 * [germanKey] plus ß→ss, so it also matches Strasse to Straße and Masse to Maße.
 * Deliberately never used as a uniqueness key: see [germanKey] for why that would
 * destroy rows. Use it to *find* candidates, then disambiguate on the word as
 * written.
 *
 * No production caller yet. Search ([com.aus.deutschflow.util.GermanQuery]) and speech
 * scoring both fold with [PracticeViewModel.foldGerman], so neither needs this today -
 * both are unaffected by the stricter identity key either way, which is why nothing
 * had to change when [germanKey] was tightened. It exists as the named, tested
 * statement of the loose rule, and as somewhere for a future substring or fuzzy
 * search to fold to instead of writing the fold inline a third time.
 *
 * Mirrors germanMatchKey in web/src/lib/db/schema.ts.
 */
fun germanMatchKey(text: String): String = germanKey(text).replace("ß", "ss")

/**
 * The article the word lookup reports for a word that is not a noun.
 *
 * A placeholder rather than an article, so it is never stored or merged as one - see
 * [VocabularyEntity.mergedWith]. Rows written before that rule may still carry it, and
 * the screens already hide it.
 */
const val NO_ARTICLE = "none"

/**
 * Reserved internal identity key for archived/deleted vocabulary references.
 * Used exclusively to preserve historical review events without fake ID 0 or foreign key violations.
 * Strictly filtered out from learning decks, vocabulary counts, mastery metrics, and user merges.
 */
const val ARCHIVED_VOCABULARY_KEY = "__archived_deleted__"

/**
 * Immutable so Compose treats the vocabulary list as skippable when it is handed to a
 * composable unchanged; the DAO only ever swaps whole entities, never mutates one.
 */
@Immutable
@Entity(
    tableName = "vocabulary",
    indices = [
        Index(value = ["timestamp"]),
        Index(value = ["germanTextKey"]),
        Index(value = ["remoteId"]),
        // Index for the SRS engine: the study screen only wants cards ready for review.
        Index(value = ["nextReview"])
    ]
)
data class VocabularyEntity(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    @ColumnInfo(collate = ColumnInfo.NOCASE)
    val germanText: String,
    /** Folded lookup key. More than one card can have this spelling. */
    @ColumnInfo(defaultValue = "''")
    val germanTextKey: String = germanKey(germanText),
    val englishTranslation: String,
    val timestamp: Long = System.currentTimeMillis(),
    @ColumnInfo(defaultValue = "''")
    val exampleSentence: String = "",
    @ColumnInfo(defaultValue = "''")
    val article: String = "",
    @ColumnInfo(defaultValue = "''")
    val plural: String = "",
    @ColumnInfo(defaultValue = "''")
    val conjugation: String = "",
    @ColumnInfo(defaultValue = "''")
    val synonyms: String = "",
    @ColumnInfo(defaultValue = "''")
    val antonyms: String = "",

    // Spaced Repetition (SRS) fields — Ebbinghaus Engine
    /** Timestamp when the word is next due for review. 0 means it's a new word. */
    @ColumnInfo(defaultValue = "0")
    val nextReview: Long = 0,
    /** Current interval in days between reviews. */
    @ColumnInfo(defaultValue = "0")
    val interval: Int = 0,
    /** The difficulty multiplier (SuperMemo-2 style). Defaults to 2.5. */
    @ColumnInfo(defaultValue = "2.5")
    val easeFactor: Float = 2.5f,
    /** How many times this word has been successfully reviewed. */
    @ColumnInfo(defaultValue = "0")
    val reviewCount: Int = 0,

    // Stable identity and modification metadata used by backup merging.
    /** UUID that survives export/import without exposing the local Room id. */
    @ColumnInfo(defaultValue = "''")
    val remoteId: String = UUID.randomUUID().toString(),
    /** When this record was last touched, used by deterministic merge rules. */
    @ColumnInfo(defaultValue = "0")
    val lastModifiedAt: Long = System.currentTimeMillis(),
    /**
     * Timestamp of the most recent schedule-governing review (or 0 if never studied).
     * Persisted directly on the row so that backups without raw review_events and
     * in-app renames/merges preserve recency of study without hidden placeholder state.
     */
    @ColumnInfo(defaultValue = "0")
    val lastStudiedAt: Long = 0
) {

    fun mergedWith(incoming: VocabularyEntity, now: Long = System.currentTimeMillis()): VocabularyEntity = copy(
        englishTranslation = incoming.englishTranslation.ifBlank { englishTranslation },
        exampleSentence = incoming.exampleSentence.ifBlank { exampleSentence },
        // "none" is the model's way of saying "not a noun", and it is not a value to
        // keep: written over a real article it erased the der/die/das the library
        // already had - interrogating the verb "essen" stripped "das" from "Essen",
        // which shares its key. It merges as the blank it means.
        article = incoming.article.takeUnless { it.isBlank() || it == NO_ARTICLE } ?: article,
        plural = incoming.plural.ifBlank { plural },
        conjugation = incoming.conjugation.ifBlank { conjugation },
        synonyms = incoming.synonyms.ifBlank { synonyms },
        antonyms = incoming.antonyms.ifBlank { antonyms },
        timestamp = maxOf(timestamp, incoming.timestamp),
        // The schedule is this row's. Content merges field by field, but a schedule
        // is four fields that only mean something together; choosing between two of
        // them is [withFurthestScheduleOf]'s job, not a field-wise blend.
        nextReview = nextReview,
        interval = interval,
        easeFactor = easeFactor,
        reviewCount = reviewCount,
        lastModifiedAt = maxOf(lastModifiedAt, incoming.lastModifiedAt, now),
        lastStudiedAt = lastStudiedAt
    )

    /**
     * Pedagogical Spaced-Repetition Schedule Merge Policy:
     *
     * 1. UNREVIEWED vs STUDIED:
     *    A card with no study history (reviewCount == 0, interval == 0, nextReview == 0, easeFactor == 2.5f)
     *    never overwrites an actively studied card.
     *
     * 2. RECENCY OF STUDY (Anti-Lapse-Erasure Principle):
     *    When both cards have been studied, the schedule from the more recent interaction
     *    (higher lastStudiedAt) is authoritative. If a learner recently failed a card (interval == 0),
     *    an older copy with a large interval MUST NOT erase the lapse.
     *
     * 3. SAFETY IN FAVOR OF RECALL (Tied Timestamps):
     *    If timestamps are tied, a due or lapsed card (nextReview <= now || interval == 0) takes
     *    priority over a future schedule.
     */
    fun withFurthestScheduleOf(
        other: VocabularyEntity,
        now: Long = System.currentTimeMillis(),
        thisLastStudiedAt: Long = 0L,
        otherLastStudiedAt: Long = 0L
    ): VocabularyEntity {
        val survivorStudied = maxOf(this.lastStudiedAt, thisLastStudiedAt)
        val otherStudied = maxOf(other.lastStudiedAt, otherLastStudiedAt)
        val latestStudied = maxOf(survivorStudied, otherStudied)

        fun isUnreviewed(e: VocabularyEntity, studiedAt: Long) =
            studiedAt <= 0L && e.reviewCount == 0 && e.interval == 0 && e.nextReview == 0L &&
                kotlin.math.abs(e.easeFactor - 2.5f) < 0.001f

        val thisUnreviewed = isUnreviewed(this, survivorStudied)
        val otherUnreviewed = isUnreviewed(other, otherStudied)

        if (thisUnreviewed && !otherUnreviewed) {
            return copy(
                nextReview = other.nextReview,
                interval = other.interval,
                easeFactor = other.easeFactor,
                reviewCount = other.reviewCount,
                lastStudiedAt = latestStudied
            )
        }
        if (!thisUnreviewed && otherUnreviewed) {
            return if (survivorStudied != this.lastStudiedAt) copy(lastStudiedAt = survivorStudied) else this
        }
        if (thisUnreviewed && otherUnreviewed) {
            return this
        }

        // Compare dedicated study timestamps (actual review event time or lastStudiedAt)
        // rather than lastModifiedAt, which changes on typographical or content edits.
        if (otherStudied > 0L || survivorStudied > 0L) {
            if (otherStudied > survivorStudied) {
                return copy(
                    nextReview = other.nextReview,
                    interval = other.interval,
                    easeFactor = other.easeFactor,
                    reviewCount = other.reviewCount,
                    lastStudiedAt = otherStudied
                )
            }
            if (survivorStudied > otherStudied) {
                return if (survivorStudied != this.lastStudiedAt) copy(lastStudiedAt = survivorStudied) else this
            }
        }

        val thisIsDueOrLapsed = this.nextReview <= now || this.interval == 0
        val otherIsDueOrLapsed = other.nextReview <= now || other.interval == 0

        if (otherIsDueOrLapsed && !thisIsDueOrLapsed) {
            return copy(
                nextReview = other.nextReview,
                interval = other.interval,
                easeFactor = other.easeFactor,
                reviewCount = other.reviewCount,
                lastStudiedAt = latestStudied
            )
        }
        if (thisIsDueOrLapsed && !otherIsDueOrLapsed) {
            return if (latestStudied != this.lastStudiedAt) copy(lastStudiedAt = latestStudied) else this
        }

        if (!thisIsDueOrLapsed && !otherIsDueOrLapsed) {
            if (other.nextReview < this.nextReview) {
                return copy(
                    nextReview = other.nextReview,
                    interval = other.interval,
                    easeFactor = other.easeFactor,
                    reviewCount = other.reviewCount,
                    lastStudiedAt = latestStudied
                )
            }
            if (this.nextReview < other.nextReview) {
                return if (latestStudied != this.lastStudiedAt) copy(lastStudiedAt = latestStudied) else this
            }
        }

        val otherIsFurther = compareValuesBy(other, this, { it.reviewCount }, { it.interval }) > 0
        if (!otherIsFurther) {
            return if (latestStudied != this.lastStudiedAt) copy(lastStudiedAt = latestStudied) else this
        }
        return copy(
            nextReview = other.nextReview,
            interval = other.interval,
            easeFactor = other.easeFactor,
            reviewCount = other.reviewCount,
            lastStudiedAt = latestStudied
        )
    }
}
