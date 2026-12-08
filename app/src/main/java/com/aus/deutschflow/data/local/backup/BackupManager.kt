package com.aus.deutschflow.data.local.backup

import androidx.room.withTransaction
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.aus.deutschflow.data.local.AppDatabase
import com.aus.deutschflow.data.local.dao.*
import com.aus.deutschflow.data.local.entities.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeParseException
import java.util.*
import javax.inject.Inject
import javax.inject.Singleton

private fun normalizeBackupEase(value: Double): Double =
    if (value == 1.3f.toDouble()) 1.3 else value

private const val MAX_STUDY_CLOCK_SKEW_MS = 86_400_000L
private val xpAwardId = Regex("[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}")

private fun JSONObject.awardTotal(): Long = keys().asSequence().sumOf { getLong(it) }

private fun mergeActivity(existing: ActivityEntity, incoming: ActivityEntity): ActivityEntity {
    val awards = existing.xpAwardsJson?.let(::JSONObject) ?: JSONObject()
    val incomingAwards = incoming.xpAwardsJson?.let(::JSONObject) ?: JSONObject()
    val legacyXp = maxOf(existing.xpGained - awards.awardTotal(), incoming.xpGained - incomingAwards.awardTotal())
    for (id in incomingAwards.keys()) {
        val amount = incomingAwards.getInt(id)
        if (awards.has(id) && awards.getInt(id) != amount) {
            throw BackupException.InvalidFormat("Conflicting XP award amounts.")
        }
        awards.put(id, amount)
    }
    val mergedXp = legacyXp + awards.awardTotal()
    val dailyLimit = if (maxOf(existing.xpGained, incoming.xpGained) > MAX_DAILY_XP) Int.MAX_VALUE else MAX_DAILY_XP
    if (mergedXp > dailyLimit) {
        throw BackupException.InvalidFormat("Merged daily XP exceeds the backup limit.")
    }
    val dailyXp = mergedXp.toInt()
    return existing.copy(
        xpGained = dailyXp,
        timestamp = when {
            dailyXp == existing.xpGained && existing.xpGained > incoming.xpGained -> existing.timestamp
            dailyXp == incoming.xpGained && incoming.xpGained > existing.xpGained -> incoming.timestamp
            else -> maxOf(existing.timestamp, incoming.timestamp)
        },
        xpAwardsJson = awards.takeIf { it.length() > 0 }?.toString(),
    )
}

@Singleton
class BackupManager private constructor(
    private val database: AppDatabase?,
    private val vocabularyDao: VocabularyDao,
    private val transcriptDao: TranscriptDao,
    private val userStatsDao: UserStatsDao,
    private val activityDao: ActivityDao,
    private val roleplayDao: RoleplayDao,
    private val reviewEventDao: ReviewEventDao,
    @Suppress("UNUSED_PARAMETER") unitTestMarker: Boolean
) {
    @Inject
    constructor(
        database: AppDatabase,
        vocabularyDao: VocabularyDao,
        transcriptDao: TranscriptDao,
        userStatsDao: UserStatsDao,
        activityDao: ActivityDao,
        roleplayDao: RoleplayDao,
        reviewEventDao: ReviewEventDao
    ) : this(
        database,
        vocabularyDao,
        transcriptDao,
        userStatsDao,
        activityDao,
        roleplayDao,
        reviewEventDao,
        false
    )

    internal constructor(
        vocabularyDao: VocabularyDao,
        transcriptDao: TranscriptDao,
        userStatsDao: UserStatsDao,
        activityDao: ActivityDao,
        roleplayDao: RoleplayDao,
        reviewEventDao: ReviewEventDao
    ) : this(
        null,
        vocabularyDao,
        transcriptDao,
        userStatsDao,
        activityDao,
        roleplayDao,
        reviewEventDao,
        true
    )

    private data class ExportSnapshot(
        val vocabulary: List<VocabularyEntity>,
        val transcripts: List<TranscriptEntity>,
        val userStats: UserStatsEntity?,
        val activityLog: List<ActivityEntity>,
        val roleplay: List<RoleplayMessageEntity>,
        val reviewEvents: List<ReviewEventEntity>,
    )

    private suspend fun readExportSnapshot(): ExportSnapshot = ExportSnapshot(
        vocabularyDao.getAllVocabularyList().filter { it.germanTextKey != ARCHIVED_VOCABULARY_KEY },
        transcriptDao.getAllTranscriptsList(),
        userStatsDao.getUserStatsOnce(),
        activityDao.getAllActivity(),
        roleplayDao.getConversation(),
        reviewEventDao.getAllEventsList(),
    )

    private suspend fun exportPlaintext(): String {
        val (vocabulary, transcripts, userStats, activityLog, roleplay, reviewEvents) =
            if (database != null) {
                database.withTransaction { readExportSnapshot() }
            } else {
                readExportSnapshot()
            }

        val latestStudyTime = minOf(MAX_FUTURE_TIMESTAMP, System.currentTimeMillis() + MAX_STUDY_CLOCK_SKEW_MS)
        val lastStudiedByVocabId = mutableMapOf<Int, Long>()
        for (ev in reviewEvents) {
            if ((!ev.isExtraPractice || ev.rating == "AGAIN") && ev.reviewedAtTimestamp in 1L..latestStudyTime) {
                lastStudiedByVocabId[ev.vocabularyId] =
                    maxOf(lastStudiedByVocabId[ev.vocabularyId] ?: 0L, ev.reviewedAtTimestamp)
            }
        }

        val exportedVocabularyIds = vocabulary.mapTo(HashSet()) { it.id }
        val backupObj = JSONObject().apply {
            put("format", BACKUP_FORMAT)
            val hasLegacyXp = (userStats?.xp ?: 0) > MAX_LIFETIME_XP || activityLog.any { it.xpGained > MAX_DAILY_XP }
            put("version", if (hasLegacyXp) LEGACY_XP_BACKUP_VERSION else CURRENT_BACKUP_VERSION)
            val isoFormat = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }
            put("exportedAt", isoFormat.format(Date()))

            put("vocabulary", JSONArray().apply {
                vocabulary.forEach { item ->
                    put(JSONObject().apply {
                        put("id", item.id)
                        put("germanText", item.germanText)
                        put("germanTextKey", item.germanTextKey)
                        put("englishTranslation", item.englishTranslation)
                        put("timestamp", item.timestamp)
                        put("exampleSentence", item.exampleSentence)
                        put("article", item.article)
                        put("plural", item.plural)
                        put("conjugation", item.conjugation)
                        put("synonyms", item.synonyms)
                        put("antonyms", item.antonyms)
                        put("nextReview", item.nextReview)
                        put("interval", item.interval)
                        put("easeFactor", normalizeBackupEase(item.easeFactor.toDouble()))
                        put("reviewCount", item.reviewCount)
                        put("remoteId", item.remoteId)
                        put("lastModifiedAt", item.lastModifiedAt)
                        val storedLastStudied = item.lastStudiedAt.takeIf { it in 1L..latestStudyTime } ?: 0L
                        val exportedLastStudied = maxOf(
                            storedLastStudied,
                            lastStudiedByVocabId[item.id] ?: 0L
                        )
                        if (exportedLastStudied > 0L) {
                            put("lastStudiedAt", exportedLastStudied)
                        }
                    })
                }
            })

            put("transcripts", JSONArray().apply {
                transcripts.forEach { item ->
                    put(JSONObject().apply {
                        put("id", item.id)
                        put("fullText", item.fullText)
                        put("timestamp", item.timestamp)
                        put("remoteId", item.remoteId)
                        put("lastModifiedAt", item.lastModifiedAt)
                        put("translation", item.translation)
                        put("analysisJson", item.analysisJson)
                    })
                }
            })

            put("userStats", JSONArray().apply {
                if (userStats != null) {
                    put(JSONObject().apply {
                        put("id", userStats.id)
                        put("xp", userStats.xp)
                        put("streak", userStats.streak)
                        put("lastActivityTimestamp", userStats.lastActivityTimestamp)
                    })
                }
            })

            put("activityLog", JSONArray().apply {
                activityLog.forEach { item ->
                    put(JSONObject().apply {
                        put("date", item.date)
                        put("xpGained", item.xpGained)
                        put("timestamp", item.timestamp)
                        item.xpAwardsJson?.let { put("xpAwards", JSONObject(it)) }
                    })
                }
            })

            put("reviewEvents", JSONArray().apply {
                reviewEvents.forEach { item ->
                    put(JSONObject().apply {
                        put("id", item.id)
                        val linkedId = item.vocabularyId.takeIf { it in exportedVocabularyIds }
                        put("vocabularyId", linkedId ?: JSONObject.NULL)
                        put("rating", item.rating)
                        put("scheduledDays", item.scheduledDays)
                        put("actualDays", item.actualDays)
                        put("reviewedAtTimestamp", item.reviewedAtTimestamp)
                        put("isExtraPractice", item.isExtraPractice)
                        put("remoteId", item.remoteId)
                    })
                }
            })

            put("roleplayMessages", JSONArray().apply {
                roleplay.forEach { item ->
                    put(JSONObject().apply {
                        put("position", item.position)
                        put("scenario", item.scenario)
                        put("role", item.role)
                        put("content", item.content)
                        put("translation", item.translation ?: JSONObject.NULL)
                        put("timestamp", item.timestamp)
                    })
                }
            })
        }

        // Validate own export before offering it
        validateBackupJson(backupObj)

        val plainJson = backupObj.toString()
        if (utf8ByteLength(plainJson) > MAX_PLAINTEXT_BACKUP_BYTES) {
            throw BackupException.CapacityExceeded("Plaintext backup exceeds maximum supported size (50 MB).")
        }
        return plainJson
    }

    suspend fun exportBackup(passphrase: CharArray? = null): String = withContext(Dispatchers.IO) {
        val plainJson = exportPlaintext()
        if (passphrase != null && passphrase.isNotEmpty()) {
            BackupCrypto.encrypt(plainJson, passphrase)
        } else {
            plainJson
        }
    }

    suspend fun exportToStream(outputStream: OutputStream, passphrase: CharArray? = null): Unit = withContext(Dispatchers.IO) {
        val plainJson = exportPlaintext()
        if (passphrase != null && passphrase.isNotEmpty()) {
            outputStream.buffered().use { BackupCrypto.encryptToStream(plainJson, passphrase, it) }
        } else {
            outputStream.bufferedWriter(Charsets.UTF_8).use { it.write(plainJson) }
        }
    }

    suspend fun importFromStream(inputStream: InputStream, passphrase: CharArray? = null): BackupImportResult = withContext(Dispatchers.IO) {
        // The encoded document is only needed during parsing. Release it before
        // AES-GCM allocates buffers for the parsed ciphertext.
        val archive = parseArchive(readBackupText(inputStream))
        restoreArchive(unpackArchive(archive, passphrase))
    }

    suspend fun importBackup(content: String, passphrase: CharArray? = null): BackupImportResult = withContext(Dispatchers.IO) {
        restoreArchive(unpackArchive(parseArchive(content), passphrase))
    }

    private fun parseArchive(content: String): JSONObject {
        if (content.isBlank()) {
            throw BackupException.InvalidFormat("Backup content is empty.")
        }
        if (content.length > MAX_ENCRYPTED_BACKUP_FILE_BYTES) {
            throw BackupException.CapacityExceeded("Backup exceeds maximum supported encoded size (70 MB).")
        }
        // Same early rejection as readBackupText: only an encrypted envelope may exceed the
        // plaintext cap, so without its marker there is no point paying for a JSON parse
        // that would copy the oversize values again.
        val exceedsPlaintextLimit = utf8ByteLength(content) > MAX_PLAINTEXT_BACKUP_BYTES
        if (exceedsPlaintextLimit && !content.contains(ENCRYPTED_FORMAT_MARKER_TEXT)) {
            throw BackupException.CapacityExceeded("Plaintext backup exceeds 50 MB size limit.")
        }

        val rawObj = try {
            parseBackupObject(content)
        } catch (e: BackupException) {
            throw e
        } catch (e: Exception) {
            throw BackupException.InvalidFormat("Malformed JSON payload.")
        }

        if (exceedsPlaintextLimit && !BackupCrypto.isEncryptedBackup(rawObj)) {
            throw BackupException.CapacityExceeded("Plaintext backup exceeds 50 MB size limit.")
        }
        return rawObj
    }

    private fun unpackArchive(archive: JSONObject, passphrase: CharArray?): JSONObject {
        if (!BackupCrypto.isEncryptedBackup(archive)) return archive
        val decryptedPlain = BackupCrypto.decrypt(archive, passphrase)
        if (utf8ByteLength(decryptedPlain) > MAX_PLAINTEXT_BACKUP_BYTES) {
            throw BackupException.CapacityExceeded("Decrypted backup exceeds 50 MB limit.")
        }
        return try {
            parseBackupObject(decryptedPlain)
        } catch (e: BackupException) {
            throw e
        } catch (e: Exception) {
            throw BackupException.CorruptedData("Decrypted backup is not valid JSON.")
        }
    }

    private suspend fun restoreArchive(backupObj: JSONObject): BackupImportResult {
        validateBackupJson(backupObj)

        return try {
            if (database != null) {
                database.withTransaction {
                    applyImport(backupObj)
                }
            } else {
                applyImport(backupObj)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: BackupException) {
            throw e
        } catch (e: Exception) {
            throw BackupException.StorageError("Storage error during backup import: ${e.message}", e)
        }
    }

    internal suspend fun applyImport(backup: JSONObject): BackupImportResult {
        val now = System.currentTimeMillis()
        val latestStudyTime = minOf(MAX_FUTURE_TIMESTAMP, now + MAX_STUDY_CLOCK_SKEW_MS)
        var vocabularyAdded = 0
        var vocabularyMerged = 0
        var transcriptsAdded = 0
        var reviewEventsAdded = 0
        var roleplayMessagesAdded = 0
        var roleplayMessagesSkipped = 0

        val backupIdToPersistedId = mutableMapOf<Int, Int>()

        // Pre-index latest schedule-governing incoming review timestamp per vocabulary id
        val incomingLatestReviewByVocabId = mutableMapOf<Int, Long>()
        if (backup.has("reviewEvents")) {
            val revArr = backup.getJSONArray("reviewEvents")
            for (i in 0 until revArr.length()) {
                val r = revArr.getJSONObject(i)
                val vId = r.optInt("vocabularyId", 0)
                val ts = r.optLong("reviewedAtTimestamp", 0L)
                val isExtra = r.optBoolean("isExtraPractice", false)
                val rating = r.optString("rating", "")
                if (vId > 0 && (!isExtra || rating == "AGAIN") && ts in 1L..latestStudyTime) {
                    incomingLatestReviewByVocabId[vId] = maxOf(incomingLatestReviewByVocabId[vId] ?: 0L, ts)
                }
            }
        }

        // 1. Vocabulary
        val vocabArray = backup.getJSONArray("vocabulary")
        val identities = if (vocabArray.length() > 0) vocabularyDao.getVocabularyIdentities() else emptyList()
        val legacyBackup = backup.optInt("version") < 4
        val byKey = if (legacyBackup) identities.groupBy { it.germanTextKey } else emptyMap()
        val byRemoteId = identities.groupBy { it.remoteId.lowercase(Locale.ROOT) }
        val matchedIds = mutableSetOf<Int>()
        for (i in 0 until vocabArray.length()) {
            val row = vocabArray.getJSONObject(i)
            val germanText = row.getString("germanText").trim()
            val englishTranslation = row.getString("englishTranslation").trim()
            if (germanText.isBlank() || englishTranslation.isBlank()) continue

            val oldBackupId = row.optInt("id", 0)
            val storedId = row.optString("remoteId").trim().lowercase(Locale.ROOT)
            val article = row.optString("article", "")
            val remoteId = storedId.takeIf(UUID_REGEX::matches)
                ?: legacyVocabularyId(germanText, englishTranslation, article)
            val lastModifiedAt = row.optLong("lastModifiedAt", row.optLong("timestamp", now))

            val incomingReviewTimestamp = if (oldBackupId > 0) incomingLatestReviewByVocabId[oldBackupId] ?: 0L else 0L
            val rawStudyField = row.optLong("lastStudiedAt", 0L)
            val incomingStudyField = if (rawStudyField in 1L..latestStudyTime) rawStudyField else 0L
            val otherLastStudied = maxOf(incomingStudyField, incomingReviewTimestamp)

            val incoming = VocabularyEntity(
                id = 0,
                germanText = germanText,
                germanTextKey = germanKey(germanText),
                englishTranslation = englishTranslation,
                timestamp = row.optLong("timestamp", now),
                exampleSentence = row.optString("exampleSentence", ""),
                article = article,
                plural = row.optString("plural", ""),
                conjugation = row.optString("conjugation", ""),
                synonyms = row.optString("synonyms", ""),
                antonyms = row.optString("antonyms", ""),
                nextReview = row.optLong("nextReview", 0L),
                interval = row.optInt("interval", 0),
                easeFactor = normalizeBackupEase(row.optDouble("easeFactor", 2.5)).toFloat(),
                reviewCount = row.optInt("reviewCount", 0),
                remoteId = remoteId,
                lastModifiedAt = lastModifiedAt,
                lastStudiedAt = otherLastStudied
            )

            val idMatches = byRemoteId[remoteId] ?: byRemoteId[storedId].orEmpty()
            if (idMatches.size > 1) {
                throw BackupException.InvalidFormat("Multiple local cards have the same vocabulary identity.")
            }
            val idMatch = idMatches.singleOrNull()
            val match = idMatch ?: if (UUID_REGEX.matches(storedId)) {
                null
            } else {
                byKey[incoming.germanTextKey]?.filter {
                    sameVocabularySense(
                        incoming.germanText, incoming.englishTranslation, incoming.article,
                        it.germanText, it.englishTranslation, it.article
                    )
                }?.singleOrNull()
            }
            if (match != null && !matchedIds.add(match.id)) {
                throw BackupException.InvalidFormat("Multiple backup cards match the same vocabulary card.")
            }
            val existing = match?.let { checkNotNull(vocabularyDao.findById(it.id)) }
            if (existing != null) {
                val existingEventTimestamp = reviewEventDao.latestReviewTimestamp(existing.id, latestStudyTime) ?: 0L
                val sanitizedExistingLastStudied = existing.lastStudiedAt.takeIf { it in 1L..latestStudyTime } ?: 0L
                val thisLastStudied = maxOf(sanitizedExistingLastStudied, existingEventTimestamp)
                val renamed = existing.germanTextKey != incoming.germanTextKey
                val incomingIsNewer = incoming.lastModifiedAt > existing.lastModifiedAt
                val current = existing.copy(lastStudiedAt = sanitizedExistingLastStudied)
                val merged = when {
                    idMatch == null -> current.mergedWith(incoming, now)
                    incomingIsNewer -> current.mergedWith(incoming, incoming.lastModifiedAt)
                        .copy(germanText = incoming.germanText, germanTextKey = incoming.germanTextKey)
                    !renamed -> current.mergedWith(incoming, current.lastModifiedAt).copy(
                        englishTranslation = current.englishTranslation.ifBlank { incoming.englishTranslation },
                        exampleSentence = current.exampleSentence.ifBlank { incoming.exampleSentence },
                        article = current.article.takeUnless { it.isBlank() || it == "none" } ?: incoming.article,
                        plural = current.plural.ifBlank { incoming.plural },
                        conjugation = current.conjugation.ifBlank { incoming.conjugation },
                        synonyms = current.synonyms.ifBlank { incoming.synonyms },
                        antonyms = current.antonyms.ifBlank { incoming.antonyms }
                    )
                    else -> current
                }.withFurthestScheduleOf(
                        other = incoming,
                        now = now,
                        thisLastStudiedAt = thisLastStudied,
                        otherLastStudiedAt = otherLastStudied
                    )
                vocabularyDao.updateVocabulary(merged)
                if (oldBackupId > 0) backupIdToPersistedId[oldBackupId] = existing.id
                vocabularyMerged++
            } else {
                val insertedId = vocabularyDao.insertSense(incoming).toInt()
                if (oldBackupId > 0) backupIdToPersistedId[oldBackupId] = insertedId
                vocabularyAdded++
            }
        }

        // 2. Transcripts
        val transcriptsArray = backup.getJSONArray("transcripts")
        for (i in 0 until transcriptsArray.length()) {
            val row = transcriptsArray.getJSONObject(i)
            val fullText = row.getString("fullText").trim()
            if (fullText.isBlank()) continue

            val timestamp = row.optLong("timestamp", now)
            val remoteId = row.optString("remoteId").trim().lowercase(Locale.ROOT).ifBlank {
                deterministicTranscriptId(fullText, timestamp)
            }
            val lastModifiedAt = row.optLong("lastModifiedAt", timestamp)

            val incoming = TranscriptEntity(
                id = 0,
                fullText = fullText,
                timestamp = timestamp,
                remoteId = remoteId,
                lastModifiedAt = lastModifiedAt,
                translation = row.optString("translation", ""),
                analysisJson = row.optString("analysisJson", "")
            )

            val existing = transcriptDao.findByRemoteId(remoteId)
                ?: transcriptDao.findByContentAndTimestamp(fullText, timestamp)
            if (existing == null) {
                transcriptDao.insertTranscript(incoming)
                transcriptsAdded++
            } else if (incoming.lastModifiedAt > existing.lastModifiedAt) {
                transcriptDao.insertTranscript(
                    incoming.copy(
                        id = existing.id,
                        translation = incoming.translation.ifBlank { existing.translation },
                        analysisJson = incoming.analysisJson.ifBlank { existing.analysisJson }
                    )
                )
            } else if (
                (existing.translation.isBlank() && incoming.translation.isNotBlank()) ||
                (existing.analysisJson.isBlank() && incoming.analysisJson.isNotBlank())
            ) {
                transcriptDao.insertTranscript(
                    existing.copy(
                        translation = existing.translation.ifBlank { incoming.translation },
                        analysisJson = existing.analysisJson.ifBlank { incoming.analysisJson }
                    )
                )
            }
        }

        // 3. User Stats & Activity Log
        val statsArray = backup.getJSONArray("userStats")
        val currentStats = userStatsDao.getUserStatsOnce() ?: UserStatsEntity(id = 1, xp = 0, streak = 0, lastActivityTimestamp = 0L)
        var mergedXp = currentStats.xp
        var mergedLastActivity = currentStats.lastActivityTimestamp
        var incomingStreak = 0

        if (statsArray.length() > 0) {
            val statsObj = statsArray.getJSONObject(0)
            mergedXp = maxOf(currentStats.xp, statsObj.optInt("xp", 0))
            mergedLastActivity = maxOf(currentStats.lastActivityTimestamp, statsObj.optLong("lastActivityTimestamp", 0L))
            incomingStreak = statsObj.optInt("streak", 0)
        }

        val activityArray = backup.getJSONArray("activityLog")
        for (i in 0 until activityArray.length()) {
            val row = activityArray.getJSONObject(i)
            val date = row.getString("date")
            val incomingActivity = ActivityEntity(
                date = date,
                xpGained = row.optInt("xpGained", 0),
                timestamp = row.optLong("timestamp", 0L),
                xpAwardsJson = row.optJSONObject("xpAwards")?.toString(),
            )
            val existingActivity = activityDao.getActivityForDate(date)
            activityDao.insertOrUpdate(
                if (existingActivity == null) incomingActivity else mergeActivity(existingActivity, incomingActivity)
            )
        }

        val allActivity = activityDao.getAllActivity()
        val activeActivity = allActivity.filter { it.xpGained > 0 }
        val allDates = activeActivity.map { it.date }
        val loggedXpLimit = maxOf(MAX_LIFETIME_XP, allActivity.maxOfOrNull { it.xpGained } ?: 0)
        val loggedXp = allActivity.sumOf { it.xpGained.toLong() }.coerceAtMost(loggedXpLimit.toLong()).toInt()
        val latestActiveTimestamp = activeActivity.maxOfOrNull { it.timestamp } ?: 0L
        mergedLastActivity = maxOf(mergedLastActivity, latestActiveTimestamp)
        val finalStreak = if (allDates.isNotEmpty()) {
            calculateStreakFromDates(allDates)
        } else {
            maxOf(currentStats.streak, incomingStreak)
        }
        if (mergedLastActivity == 0L && finalStreak > 0 && allDates.isNotEmpty()) {
            val tomorrowEpoch = LocalDate.now().toEpochDay() + 1
            val latestDate = allDates
                .filter { isValidCalendarDate(it) }
                .map { LocalDate.parse(it) }
                .filter { it.toEpochDay() <= tomorrowEpoch }
                .maxOrNull()
            if (latestDate != null) {
                mergedLastActivity = latestDate.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
            }
        }

        userStatsDao.insertOrUpdate(
            currentStats.copy(
                xp = maxOf(mergedXp, loggedXp),
                streak = finalStreak,
                lastActivityTimestamp = mergedLastActivity
            )
        )

        // 4. Roleplay Messages
        if (backup.has("roleplayMessages")) {
            val roleplayArray = backup.getJSONArray("roleplayMessages")
            if (roleplayArray.length() > 0) {
                val incomingRoleplay = (0 until roleplayArray.length()).map { i ->
                    val row = roleplayArray.getJSONObject(i)
                    RoleplayMessageEntity(
                        position = row.getInt("position"),
                        scenario = row.getString("scenario"),
                        role = row.getString("role"),
                        content = row.getString("content"),
                        translation = if (row.isNull("translation")) null else row.optString("translation"),
                        timestamp = row.optLong("timestamp", now)
                    )
                }
                val currentConv = roleplayDao.getConversation()
                val isSameConversation =
                    currentConv.size == incomingRoleplay.size &&
                        currentConv.indices.all { idx ->
                            currentConv[idx].position == incomingRoleplay[idx].position &&
                                currentConv[idx].role == incomingRoleplay[idx].role &&
                                currentConv[idx].content == incomingRoleplay[idx].content &&
                                currentConv[idx].scenario == incomingRoleplay[idx].scenario
                        }
                if (!isSameConversation) {
                    val hasLocalUserTurns = currentConv.any { it.role == "user" }
                    if (currentConv.isEmpty() || !hasLocalUserTurns) {
                        if (currentConv.isNotEmpty()) {
                            roleplayDao.deleteAll()
                        }
                        for (msg in incomingRoleplay) {
                            roleplayDao.insert(msg)
                        }
                        roleplayMessagesAdded = incomingRoleplay.size
                    } else {
                        roleplayMessagesSkipped = incomingRoleplay.size
                    }
                }
            }
        }

        // 5. Review Events
        if (backup.has("reviewEvents")) {
            val reviewArray = backup.getJSONArray("reviewEvents")
            for (i in 0 until reviewArray.length()) {
                val row = reviewArray.getJSONObject(i)
                val originalVocabId = if (row.isNull("vocabularyId")) 0 else row.optInt("vocabularyId", 0)
                var targetVocabId: Int? = if (originalVocabId > 0) backupIdToPersistedId[originalVocabId] else null
                if (targetVocabId != null && vocabularyDao.findById(targetVocabId) == null) {
                    targetVocabId = null
                }
                if (targetVocabId == null || targetVocabId <= 0) {
                    // Do not silently discard valid review events!
                    // Link orphaned/unresolvable review events to an explicit archived deleted vocabulary entity.
                    targetVocabId = getOrCreateArchivedVocabularyId()
                }

                val remoteId = row.optString("remoteId").trim().lowercase(Locale.ROOT).ifBlank { UUID.randomUUID().toString() }
                val existing = reviewEventDao.findByRemoteId(remoteId)
                if (existing == null) {
                    reviewEventDao.insert(
                        ReviewEventEntity(
                            id = 0,
                            vocabularyId = targetVocabId,
                            rating = row.getString("rating"),
                            scheduledDays = row.getInt("scheduledDays"),
                            actualDays = row.getInt("actualDays"),
                            reviewedAtTimestamp = row.getLong("reviewedAtTimestamp"),
                            isExtraPractice = row.optBoolean("isExtraPractice", false),
                            remoteId = remoteId
                        )
                    )
                    reviewEventsAdded++
                }
            }
        }

        return BackupImportResult(
            vocabularyAdded = vocabularyAdded,
            vocabularyMerged = vocabularyMerged,
            transcriptsAdded = transcriptsAdded,
            reviewEventsAdded = reviewEventsAdded,
            roleplayMessagesAdded = roleplayMessagesAdded,
            roleplayMessagesSkipped = roleplayMessagesSkipped
        )
    }

    private suspend fun getOrCreateArchivedVocabularyId(): Int {
        val existing = vocabularyDao.findByKey(ARCHIVED_VOCABULARY_KEY)
        if (existing != null) return existing.id
        val archived = VocabularyEntity(
            id = 0,
            germanText = "[Gelöscht]",
            germanTextKey = ARCHIVED_VOCABULARY_KEY,
            englishTranslation = "[Archived / Deleted Word]",
            timestamp = 0L,
            nextReview = Long.MAX_VALUE, // never appears in due review decks
            interval = 0,
            reviewCount = 0,
            remoteId = "00000000-0000-4000-8000-000000000000",
            lastModifiedAt = 0L
        )
        vocabularyDao.insertVocabulary(archived)
        return vocabularyDao.findByKey(ARCHIVED_VOCABULARY_KEY)?.id ?: 0
    }

    companion object {
        private const val MIN_READ_BUFFER_BYTES = 64 * 1024
        private const val UTF8_VALIDATION_CHUNK_CHARS = 8 * 1024

        // The quoted format value every encrypted envelope carries. Only an envelope can
        // legitimately be larger than the plaintext cap, so its absence lets an oversize
        // file be rejected from the byte count alone.
        private const val ENCRYPTED_FORMAT_MARKER_TEXT = "\"${BackupCrypto.ENCRYPTED_FORMAT}\""
        private val ENCRYPTED_FORMAT_MARKER = ENCRYPTED_FORMAT_MARKER_TEXT.toByteArray(Charsets.UTF_8)

        private class BoundedBytes(val bytes: ByteArray, val size: Int)

        /**
         * Reads a whole backup file and decodes it as strict UTF-8, keeping peak memory
         * near twice the file size so import works within the normal app heap.
         *
         * Sizes are enforced on the raw byte count before any String exists: more than
         * [maxBytes] fails while reading, and more than [maxPlaintextBytes] fails unless the
         * bytes contain the encrypted envelope's format marker. A plaintext file that happens
         * to contain the marker still reaches importBackup, which applies the plaintext cap
         * to the decoded text, so the marker check only decides how early we fail.
         */
        internal fun readBackupText(
            inputStream: InputStream,
            maxBytes: Int = MAX_STREAM_READ_BYTES,
            maxPlaintextBytes: Int = MAX_PLAINTEXT_BACKUP_BYTES
        ): String {
            val buffer = readBoundedBytes(inputStream, maxBytes)
            if (buffer.size == 0) {
                throw BackupException.InvalidFormat("Backup file is empty.")
            }
            if (buffer.size > maxPlaintextBytes &&
                !containsBytes(buffer.bytes, buffer.size, ENCRYPTED_FORMAT_MARKER)
            ) {
                throw BackupException.CapacityExceeded("Plaintext backup exceeds 50 MB size limit.")
            }
            return decodeUtf8Strict(buffer.bytes, buffer.size)
        }

        private fun readBoundedBytes(inputStream: InputStream, maxBytes: Int): BoundedBytes {
            // available() is usually the file length for SAF streams. Sizing from it means
            // the buffer is allocated once instead of doubling, where the old and new arrays
            // would briefly coexist.
            val hint = try {
                inputStream.available()
            } catch (e: java.io.IOException) {
                0
            }
            var buffer = ByteArray(hint.coerceIn(minOf(MIN_READ_BUFFER_BYTES, maxBytes), maxBytes))
            var size = 0
            while (true) {
                if (size == buffer.size) {
                    // Probe a single byte before growing, so an exact hint never grows and a
                    // file one byte over maxBytes is caught without buffering it.
                    val next = inputStream.read()
                    if (next == -1) break
                    if (size >= maxBytes) {
                        throw BackupException.CapacityExceeded("Backup exceeds maximum supported encoded size (70 MB).")
                    }
                    buffer = buffer.copyOf(minOf(maxBytes.toLong(), buffer.size * 2L).toInt())
                    buffer[size++] = next.toByte()
                    continue
                }
                val read = inputStream.read(buffer, size, buffer.size - size)
                if (read == -1) break
                size += read
            }
            return BoundedBytes(buffer, size)
        }

        private fun containsBytes(haystack: ByteArray, size: Int, needle: ByteArray): Boolean {
            outer@ for (start in 0..size - needle.size) {
                for (j in needle.indices) {
                    if (haystack[start + j] != needle[j]) continue@outer
                }
                return true
            }
            return false
        }

        private fun decodeUtf8Strict(bytes: ByteArray, size: Int): String {
            var isAscii = true
            for (i in 0 until size) {
                if (bytes[i] < 0) {
                    isAscii = false
                    break
                }
            }
            if (isAscii) {
                // Every encrypted envelope and most plaintext exports are pure ASCII. On ART
                // this constructor builds a compressed one-byte-per-char String straight from
                // the array, while the Charset constructors go through a char[] twice the size.
                @Suppress("DEPRECATION", "PLATFORM_CLASS_MAPPED_TO_KOTLIN")
                return java.lang.String(bytes, 0, 0, size).toString()
            }
            // String(bytes, UTF_8) silently substitutes U+FFFD, so validate strictly first
            // through a small reusable buffer rather than decoding into a full-size copy.
            val decoder = Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
            val input = ByteBuffer.wrap(bytes, 0, size)
            val scratch = CharBuffer.allocate(UTF8_VALIDATION_CHUNK_CHARS)
            try {
                while (true) {
                    val result = decoder.decode(input, scratch, true)
                    if (result.isError) result.throwException()
                    scratch.clear()
                    if (result.isUnderflow) break
                }
            } catch (e: CharacterCodingException) {
                throw BackupException.InvalidFormat("Backup contains invalid UTF-8 byte sequences: ${e.message}")
            }
            return String(bytes, 0, size, Charsets.UTF_8)
        }

        /**
         * Android's JSONTokener descends recursively and accepts comments and
         * single-quoted strings. Cap nesting before parsing and require standard
         * quote and comment syntax so those extensions cannot hide delimiters.
         */
        internal fun parseBackupObject(content: String): JSONObject {
            var depth = 0
            var inString = false
            var escaped = false
            for (character in content) {
                if (inString) {
                    when {
                        escaped -> escaped = false
                        character == '\\' -> escaped = true
                        character == '"' -> inString = false
                    }
                } else {
                    when (character) {
                        '"' -> inString = true
                        '{', '[' -> if (++depth > 32) {
                            throw BackupException.InvalidFormat("Backup exceeds maximum JSON nesting.")
                        }
                        '}', ']' -> if (--depth < 0) {
                            throw BackupException.InvalidFormat("Malformed backup JSON.")
                        }
                        '\'', '/', '#' -> throw BackupException.InvalidFormat("Malformed backup JSON.")
                    }
                }
            }
            return JSONObject(content)
        }

        fun isValidCalendarDate(dateStr: String): Boolean {
            if (!Regex("""^\d{4}-\d{2}-\d{2}$""").matches(dateStr)) return false
            return try {
                val parsed = LocalDate.parse(dateStr)
                parsed.year in 2000..2100
            } catch (e: DateTimeParseException) {
                false
            }
        }

        private fun legacyVocabularyId(german: String, english: String, article: String): String {
            val seed = "deutschflow-vocabulary:" + listOf(german, english, article)
                .joinToString("") { "${it.length}:$it" }
            val bytes = MessageDigest.getInstance("SHA-256").digest(seed.toByteArray(Charsets.UTF_8))
            val uuid = ByteBuffer.wrap(bytes)
            val high = (uuid.long and 0xffffffffffff0fffUL.toLong()) or 0x8000L
            val low = (uuid.long and 0x3fffffffffffffffL) or Long.MIN_VALUE
            return UUID(high, low).toString()
        }

        fun deterministicTranscriptId(fullText: String, timestamp: Long): String =
            UUID.nameUUIDFromBytes("transcript:$fullText:$timestamp".toByteArray(Charsets.UTF_8)).toString()

        fun calculateStreakFromDates(dates: List<String>, today: LocalDate = LocalDate.now()): Int {
            val todayEpoch = today.toEpochDay()
            val yesterdayEpoch = todayEpoch - 1
            val tomorrowEpoch = todayEpoch + 1

            val validDates = dates.filter { isValidCalendarDate(it) }
                .map { LocalDate.parse(it) }
                .filter { it.toEpochDay() <= tomorrowEpoch }
                .distinct()
                .sortedDescending()

            if (validDates.isEmpty()) return 0

            val latestEpoch = validDates.first().toEpochDay()

            if (latestEpoch != todayEpoch && latestEpoch != yesterdayEpoch && latestEpoch != tomorrowEpoch) {
                return 0
            }

            var streak = 0
            var expectedEpoch = latestEpoch
            for (date in validDates) {
                val currentEpoch = date.toEpochDay()
                if (currentEpoch == expectedEpoch) {
                    streak++
                    expectedEpoch--
                } else if (currentEpoch < expectedEpoch) {
                    break
                }
            }
            return streak
        }

        private fun requireOptionalInt(
            row: JSONObject,
            key: String,
            default: Int,
            min: Int,
            max: Int,
            errorMessage: String
        ): Int {
            if (!row.has(key)) return default
            val raw = row.opt(key)
            if (raw !is Number) throw BackupException.InvalidFormat(errorMessage)
            val d = raw.toDouble()
            if (!d.isFinite() || d % 1.0 != 0.0 || d < min.toDouble() || d > max.toDouble()) {
                throw BackupException.InvalidFormat(errorMessage)
            }
            return d.toInt()
        }

        private fun requireOptionalLong(
            row: JSONObject,
            key: String,
            default: Long,
            min: Long,
            max: Long,
            errorMessage: String
        ): Long {
            if (!row.has(key)) return default
            val num = row.opt(key) as? Number ?: throw BackupException.InvalidFormat(errorMessage)
            val value = when (num) {
                is Int -> num.toLong()
                is Long -> num
                else -> {
                    val d = num.toDouble()
                    if (!d.isFinite() || d % 1.0 != 0.0 || d < min.toDouble() || d > max.toDouble()) {
                        throw BackupException.InvalidFormat(errorMessage)
                    }
                    d.toLong()
                }
            }
            if (value !in min..max) throw BackupException.InvalidFormat(errorMessage)
            return value
        }

        fun validateBackupJson(backup: JSONObject) {
            if (backup.optString("format") != BACKUP_FORMAT) {
                throw BackupException.InvalidFormat("Not a DeutschFlow library export.")
            }
            val version = requireOptionalInt(
                backup,
                "version",
                -1,
                1,
                Int.MAX_VALUE,
                "Invalid backup version."
            )
            if (version <= 0) {
                throw BackupException.InvalidFormat("Invalid backup version.")
            }
            if (version > LEGACY_XP_BACKUP_VERSION) {
                throw BackupException.UnsupportedVersion("Backup was made by a newer version of DeutschFlow.")
            }

            for (collection in listOf("vocabulary", "transcripts", "userStats", "activityLog")) {
                if (!backup.has(collection) || backup.optJSONArray(collection) == null) {
                    throw BackupException.InvalidFormat("Malformed backup: $collection must be an array.")
                }
            }

            val statsArray = backup.getJSONArray("userStats")
            if (statsArray.length() > MAX_USER_STATS_ROWS) {
                throw BackupException.InvalidFormat("User stats count exceeds limit ($MAX_USER_STATS_ROWS).")
            }

            // Validate vocabulary
            val vocabArray = backup.getJSONArray("vocabulary")
            val vocabIds = mutableSetOf<Int>()
            val vocabKeys = mutableSetOf<String>()
            val vocabRemoteIds = mutableSetOf<String>()
            for (i in 0 until vocabArray.length()) {
                val row = vocabArray.optJSONObject(i) ?: throw BackupException.InvalidFormat("Vocabulary item must be an object.")
                val germanText = row.optString("germanText", "").trim()
                val translation = row.optString("englishTranslation", "").trim()
                if (germanText.isEmpty() || translation.isEmpty()) {
                    throw BackupException.InvalidFormat("Vocabulary text and translation are required.")
                }
                val key = germanKey(germanText)
                if (key == ARCHIVED_VOCABULARY_KEY) {
                    throw BackupException.InvalidFormat("Reserved vocabulary spelling.")
                }
                if (version < 4 && !vocabKeys.add(key)) {
                    throw BackupException.InvalidFormat("Duplicate vocabulary canonical key in backup.")
                }
                val remoteId = row.optString("remoteId", "").trim().lowercase(Locale.ROOT)
                if (version >= 4 && !UUID_REGEX.matches(remoteId)) {
                    throw BackupException.InvalidFormat("Vocabulary UUID is required.")
                }
                if (remoteId.isNotEmpty()) {
                    if (vocabRemoteIds.contains(remoteId)) {
                        throw BackupException.InvalidFormat("Duplicate vocabulary remoteId in backup.")
                    }
                    vocabRemoteIds.add(remoteId)
                }
                if (row.has("id")) {
                    val id = requireOptionalInt(row, "id", 0, 1, Int.MAX_VALUE, "Invalid vocabulary id.")
                    if (vocabIds.contains(id)) throw BackupException.InvalidFormat("Duplicate vocabulary id.")
                    vocabIds.add(id)
                }
                requireOptionalLong(row, "timestamp", 0L, 0L, MAX_FUTURE_TIMESTAMP, "Invalid vocabulary timestamp.")
                requireOptionalLong(row, "lastModifiedAt", 0L, 0L, MAX_FUTURE_TIMESTAMP, "Invalid vocabulary lastModifiedAt.")
                val interval = requireOptionalInt(row, "interval", 0, 0, 365, "Invalid SRS interval.")
                val reviewCount = requireOptionalInt(row, "reviewCount", 0, 0, 100_000, "Invalid review count.")
                val nextReview = requireOptionalLong(row, "nextReview", 0L, 0L, MAX_FUTURE_TIMESTAMP, "Invalid nextReview timestamp.")
                val easeFactor = if (row.has("easeFactor")) {
                    (row.opt("easeFactor") as? Number)?.toDouble()?.let(::normalizeBackupEase)
                        ?: throw BackupException.InvalidFormat("Invalid ease factor.")
                } else 2.5
                if (row.has("lastStudiedAt")) {
                    val studiedAt = (row.opt("lastStudiedAt") as? Number)?.toDouble()
                    val latestStudyTime = minOf(MAX_FUTURE_TIMESTAMP, System.currentTimeMillis() + MAX_STUDY_CLOCK_SKEW_MS)
                    if (studiedAt == null || studiedAt !in 0.0..latestStudyTime.toDouble() || studiedAt % 1 != 0.0) {
                        throw BackupException.InvalidFormat("Invalid lastStudiedAt timestamp.")
                    }
                }

                if (easeFactor !in 1.3..3.0) throw BackupException.InvalidFormat("Invalid ease factor.")

                val isNew = interval == 0 && reviewCount == 0 && nextReview == 0L
                val isLearned = interval > 0 && reviewCount > 0 && nextReview > 0L
                if (!isNew && !isLearned) {
                    throw BackupException.InvalidFormat("Incoherent vocabulary SRS schedule.")
                }
            }

            // Validate transcripts
            val transcriptsArray = backup.getJSONArray("transcripts")
            val transcriptRemoteIds = mutableSetOf<String>()
            val transcriptContent = mutableSetOf<String>()
            for (i in 0 until transcriptsArray.length()) {
                val row = transcriptsArray.optJSONObject(i) ?: throw BackupException.InvalidFormat("Transcript item must be an object.")
                val fullText = row.optString("fullText", "").trim()
                if (fullText.isEmpty()) throw BackupException.InvalidFormat("Transcript text is required.")
                val ts = requireOptionalLong(row, "timestamp", 0L, 0L, MAX_FUTURE_TIMESTAMP, "Invalid transcript timestamp.")
                requireOptionalLong(row, "lastModifiedAt", 0L, 0L, MAX_FUTURE_TIMESTAMP, "Invalid transcript lastModifiedAt.")
                val remoteId = row.optString("remoteId", "").trim().lowercase(Locale.ROOT)
                if (remoteId.isNotEmpty()) {
                    if (transcriptRemoteIds.contains(remoteId)) {
                        throw BackupException.InvalidFormat("Duplicate transcript remoteId in backup.")
                    }
                    transcriptRemoteIds.add(remoteId)
                }
                val contentKey = "$fullText:$ts"
                if (transcriptContent.contains(contentKey)) {
                    throw BackupException.InvalidFormat("Duplicate transcript content in backup.")
                }
                transcriptContent.add(contentKey)
            }

            val lifetimeXpLimit = if (version >= LEGACY_XP_BACKUP_VERSION) Int.MAX_VALUE else MAX_LIFETIME_XP
            val dailyXpLimit = if (version >= LEGACY_XP_BACKUP_VERSION) Int.MAX_VALUE else MAX_DAILY_XP

            // Validate userStats
            for (i in 0 until statsArray.length()) {
                val row = statsArray.optJSONObject(i) ?: throw BackupException.InvalidFormat("User stats item must be an object.")
                requireOptionalInt(row, "xp", 0, 0, lifetimeXpLimit, "Invalid XP in stats.")
                requireOptionalInt(row, "streak", 0, 0, MAX_STREAK, "Invalid streak in stats.")
                requireOptionalLong(row, "lastActivityTimestamp", 0L, 0L, MAX_FUTURE_TIMESTAMP, "Invalid timestamp in stats.")
            }

            // Validate activityLog
            val activityArray = backup.getJSONArray("activityLog")
            val activityDates = mutableSetOf<String>()
            for (i in 0 until activityArray.length()) {
                val row = activityArray.optJSONObject(i) ?: throw BackupException.InvalidFormat("Activity log item must be an object.")
                val date = row.optString("date", "")
                if (!isValidCalendarDate(date)) {
                    throw BackupException.InvalidFormat("Invalid calendar date in activity log: \"$date\".")
                }
                if (activityDates.contains(date)) {
                    throw BackupException.InvalidFormat("Duplicate calendar date in activity log: \"$date\".")
                }
                activityDates.add(date)
                val xpGained = requireOptionalInt(row, "xpGained", 0, 0, dailyXpLimit, "Invalid xpGained in activity log.")
                requireOptionalLong(row, "timestamp", 0L, 0L, MAX_FUTURE_TIMESTAMP, "Invalid timestamp in activity log.")
                if (row.has("xpAwards")) {
                    val awards = row.optJSONObject("xpAwards")?.takeIf { version >= 3 }
                        ?: throw BackupException.InvalidFormat("Invalid XP awards.")
                    var awardXp = 0L
                    for (id in awards.keys()) {
                        val amount = (awards.opt(id) as? Number)?.toDouble()
                        if (!xpAwardId.matches(id) || amount == null ||
                            amount !in 1.0..MAX_DAILY_XP.toDouble() || amount % 1 != 0.0
                        ) {
                            throw BackupException.InvalidFormat("Invalid XP award.")
                        }
                        awardXp += amount.toInt()
                        if (awardXp > xpGained) throw BackupException.InvalidFormat("XP awards exceed daily XP.")
                    }
                }
            }

            // Validate reviewEvents
            if (backup.has("reviewEvents")) {
                val reviewArray = backup.optJSONArray("reviewEvents") ?: throw BackupException.InvalidFormat("reviewEvents must be an array.")
                val reviewRemoteIds = mutableSetOf<String>()
                for (i in 0 until reviewArray.length()) {
                    val row = reviewArray.optJSONObject(i) ?: throw BackupException.InvalidFormat("Review event must be an object.")
                    val hasVocab = row.has("vocabularyId") && !row.isNull("vocabularyId")
                    if (hasVocab) {
                        requireOptionalInt(row, "vocabularyId", -1, 0, Int.MAX_VALUE, "Invalid review event vocabulary ID.")
                    }
                    val rating = row.optString("rating", "")
                    if (rating !in listOf("AGAIN", "HARD", "GOOD", "EASY")) {
                        throw BackupException.InvalidFormat("Invalid review event rating.")
                    }
                    requireOptionalInt(row, "scheduledDays", 0, 0, 365, "Invalid review scheduled days.")
                    requireOptionalInt(row, "actualDays", 0, 0, Int.MAX_VALUE, "Invalid review actual days.")
                    requireOptionalLong(row, "reviewedAtTimestamp", 0L, 0L, MAX_FUTURE_TIMESTAMP, "Invalid review timestamp.")
                    val remoteId = row.optString("remoteId", "").trim()
                    if (!UUID_REGEX.matches(remoteId)) throw BackupException.InvalidFormat("Invalid review event remoteId UUID.")
                    val canonicalRemoteId = remoteId.lowercase(Locale.ROOT)
                    if (reviewRemoteIds.contains(canonicalRemoteId)) {
                        throw BackupException.InvalidFormat("Duplicate review event remoteId in backup.")
                    }
                    reviewRemoteIds.add(canonicalRemoteId)
                }
            }

            // Validate roleplayMessages
            if (backup.has("roleplayMessages")) {
                val roleplayArray = backup.optJSONArray("roleplayMessages") ?: throw BackupException.InvalidFormat("roleplayMessages must be an array.")
                val positions = mutableSetOf<Int>()
                var scenario: String? = null
                for (i in 0 until roleplayArray.length()) {
                    val row = roleplayArray.optJSONObject(i) ?: throw BackupException.InvalidFormat("Roleplay message must be an object.")
                    val role = row.optString("role", "")
                    if (role !in listOf("user", "assistant")) throw BackupException.InvalidFormat("Invalid roleplay role.")
                    val content = row.optString("content", "").trim()
                    val scn = row.optString("scenario", "").trim()
                    if (content.isEmpty() || scn.isEmpty()) throw BackupException.InvalidFormat("Roleplay content and scenario are required.")
                    val pos = requireOptionalInt(row, "position", -1, 0, Int.MAX_VALUE, "Invalid or duplicate roleplay message position.")
                    if (positions.contains(pos)) throw BackupException.InvalidFormat("Invalid or duplicate roleplay message position.")
                    positions.add(pos)
                    if (scenario != null && scenario != scn) throw BackupException.InvalidFormat("Roleplay session contains mismatched scenarios.")
                    scenario = scn
                    requireOptionalLong(row, "timestamp", 0L, 0L, MAX_FUTURE_TIMESTAMP, "Invalid roleplay timestamp.")
                }
            }
        }
    }
}
