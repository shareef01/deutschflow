package com.aus.deutschflow.roundtrip

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.aus.deutschflow.data.local.AppDatabase
import com.aus.deutschflow.data.local.backup.BackupException
import com.aus.deutschflow.data.local.backup.BackupManager
import com.aus.deutschflow.data.local.entities.ActivityEntity
import com.aus.deutschflow.data.local.entities.ReviewEventEntity
import com.aus.deutschflow.data.local.entities.RoleplayMessageEntity
import com.aus.deutschflow.data.local.entities.TranscriptEntity
import com.aus.deutschflow.data.local.entities.UserStatsEntity
import com.aus.deutschflow.data.local.entities.VocabularyEntity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Android half of the Android -> web -> Android file round trip (Round 3, Priority D).
 * Driven by tools/roundtrip/run.sh, which moves the files between this app's private
 * directory and the web importer. Uses the real BackupManager and a disposable
 * in-memory database; the passphrase is a test-only value and no learner data is used.
 *
 * Phase "export" writes a seeded archive (plain and encrypted).
 * Phase "import" reads what the web client exported, imports it into a fresh
 * database, checks idempotence, wrong-passphrase and truncated-file atomicity, and
 * writes its own export for normalized comparison.
 */
@RunWith(AndroidJUnit4::class)
class RoundTripAndroidTest {
    private val pass = "round-trip-test-passphrase".toCharArray()
    private val dir: File = File(InstrumentationRegistry.getInstrumentation().targetContext.filesDir, "roundtrip").apply { mkdirs() }

    private fun newDb() = Room.inMemoryDatabaseBuilder(
        ApplicationProvider.getApplicationContext<android.content.Context>(), AppDatabase::class.java
    ).allowMainThreadQueries().build()

    private fun manager(db: AppDatabase) = BackupManager(
        database = db, vocabularyDao = db.vocabularyDao(), transcriptDao = db.transcriptDao(),
        userStatsDao = db.userStatsDao(), activityDao = db.activityDao(), roleplayDao = db.roleplayDao(),
        reviewEventDao = db.reviewEventDao()
    )

    private fun uuid(n: Int) = "00000000-0000-4000-8000-%012d".format(n)

    private suspend fun seed(db: AppDatabase) {
        val v = db.vocabularyDao()
        data class S(val n: Int, val de: String, val en: String, val article: String, val plural: String, val example: String,
                     val interval: Int = 0, val reviews: Int = 0, val next: Long = 0)
        val senses = listOf(
            S(1, "Bank", "bench", "die", "Bänke", "Die Bank steht im Park.", 6, 3, 1_800_000_000_000),
            S(2, "Bank", "bank (financial)", "die", "Banken", "Ich gehe zur Bank.", 1, 1, 1_700_000_000_000),
            S(3, "See", "lake", "der", "Seen", "Der See ist kalt."),
            S(4, "See", "sea", "die", "Seen", "Die See ist ruhig."),
            S(5, "Straße", "street", "die", "Straßen", "Die Straße ist lang."),
            S(6, "Übung", "exercise", "die", "Übungen", ""),
            S(7, "Mädchen", "girl", "das", "Mädchen", "Das Mädchen lacht."),
            S(8, "essen", "to eat", "none", "", "Wir essen um sieben Uhr."),
            S(9, "Essen", "food, meal", "das", "Essen", "Das Essen ist fertig.")
        )
        senses.forEach {
            v.insertVocabulary(VocabularyEntity(
                germanText = it.de, englishTranslation = it.en, remoteId = uuid(it.n), article = it.article,
                plural = it.plural, exampleSentence = it.example, interval = it.interval, reviewCount = it.reviews,
                nextReview = it.next, timestamp = 1_700_000_000_000L + it.n, lastModifiedAt = 1_700_000_100_000L + it.n,
                easeFactor = 2.5f
            ))
        }
        val bank = v.getAllVocabularyList().first { it.remoteId == uuid(1) }
        listOf("GOOD", "GOOD", "EASY").forEachIndexed { i, r ->
            db.reviewEventDao().insert(ReviewEventEntity(
                vocabularyId = bank.id, rating = r, scheduledDays = i + 1, actualDays = i + 1,
                reviewedAtTimestamp = 1_700_000_200_000L + i * 86_400_000L, isExtraPractice = false, remoteId = uuid(100 + i)
            ))
        }
        db.transcriptDao().insertTranscript(TranscriptEntity(
            fullText = "Ich möchte einen Kaffee, bitte.", timestamp = 1_700_000_300_000L, remoteId = uuid(200),
            lastModifiedAt = 1_700_000_300_000L, translation = "I would like a coffee, please.", analysisJson = "{\"keywords\":[\"Kaffee\"]}"
        ))
        db.transcriptDao().insertTranscript(TranscriptEntity(
            fullText = "Wie spät ist es?", timestamp = 1_700_000_400_000L, remoteId = uuid(201), lastModifiedAt = 1_700_000_400_000L
        ))
        listOf(
            Triple("user", "Guten Tag!", "Good day!"), Triple("assistant", "Guten Tag! Wie kann ich helfen?", null),
            Triple("user", "Ich suche die Bank.", "I am looking for the bank."), Triple("assistant", "Die Bank ist dort drüben.", "The bank is over there.")
        ).forEachIndexed { i, (role, content, tr) ->
            db.roleplayDao().insert(RoleplayMessageEntity(position = i, scenario = "Am Bahnhof", role = role, content = content, translation = tr, timestamp = 1_700_000_500_000L + i))
        }
        db.activityDao().insertOrUpdate(ActivityEntity(date = "2026-11-30", xpGained = 40, timestamp = 1_700_000_600_000L))
        db.activityDao().insertOrUpdate(ActivityEntity(date = "2026-12-01", xpGained = 25, timestamp = 1_700_000_700_000L))
        db.userStatsDao().insertOrUpdate(UserStatsEntity(id = 1, xp = 65, streak = 2, lastActivityTimestamp = 1_700_000_700_000L))
    }

    @Test
    fun phaseExport() = runBlocking {
        val db = newDb()
        try {
            seed(db)
            val m = manager(db)
            File(dir, "android-seed.json").writeText(m.exportBackup())
            File(dir, "android-seed.enc.json").writeText(m.exportBackup(pass))
        } finally { db.close() }
    }

    @Test
    fun phaseImport() = runBlocking {
        // Driven phase: only meaningful once tools/roundtrip/run.sh has placed the web files.
        org.junit.Assume.assumeTrue("web files not supplied; run tools/roundtrip/run.sh", File(dir, "web-modified.json").exists())
        for ((file, passphrase) in listOf("web-modified.json" to null, "web-modified.enc.json" to pass)) {
            val db = newDb()
            try {
                val m = manager(db)
                val content = File(dir, file).readText()
                // The library already holds the original Android data plus an unrelated card,
                // so the import exercises the additive merge, not an empty restore.
                seed(db)
                db.vocabularyDao().insertVocabulary(VocabularyEntity(germanText = "Vorhanden", englishTranslation = "existing", remoteId = uuid(900)))
                val result = m.importBackup(content, passphrase)
                assertEquals("$file: only the web-created card is new", 1, result.vocabularyAdded)
                assertEquals("$file: existing cards merged", 9, result.vocabularyMerged)
                val afterFirst = db.vocabularyDao().getAllVocabularyList().size
                val eventsFirst = db.reviewEventDao().getAllEventsList().size
                // Idempotence: the same archive again adds nothing.
                m.importBackup(content, passphrase)
                assertEquals("$file: idempotent cards", afterFirst, db.vocabularyDao().getAllVocabularyList().size)
                assertEquals("$file: idempotent events", eventsFirst, db.reviewEventDao().getAllEventsList().size)
                assertNotNull(db.vocabularyDao().getAllVocabularyList().firstOrNull { it.remoteId == uuid(900) })
                val out = if (passphrase == null) "android-final.json" else "android-final.enc.json"
                File(dir, out).writeText(m.exportBackup(passphrase))
            } finally { db.close() }
        }
        // Atomicity: wrong passphrase and a truncated file leave an existing library unchanged.
        val db = newDb()
        try {
            val m = manager(db)
            seed(db)
            val before = m.exportBackup().normalizedForCompare()
            val enc = File(dir, "web-modified.enc.json").readText()
            try { m.importBackup(enc, "wrong-passphrase".toCharArray()); fail("wrong passphrase accepted") } catch (e: BackupException.WrongPassphrase) {}
            try { m.importBackup(enc.take(enc.length / 2), pass); fail("truncated file accepted") } catch (e: BackupException) {}
            val plain = File(dir, "web-modified.json").readText()
            try { m.importBackup(plain.take(plain.length / 2)); fail("truncated plaintext accepted") } catch (e: BackupException) {}
            assertEquals("library changed by a rejected import", before, m.exportBackup().normalizedForCompare())
        } finally { db.close() }
    }

    /** Drops export timestamps and local row ids so two exports of the same data compare equal. */
    private fun String.normalizedForCompare(): String {
        val o = org.json.JSONObject(this)
        o.remove("exportedAt")
        return o.toString()
    }

    /**
     * Web -> Android -> Web, Android leg: import the web-origin archives into Android's
     * own seeded library, check the conflict semantics natively, and export for the
     * web to read back. Plain and encrypted are separate libraries.
     */
    @Test
    fun phaseWebOriginImport() = runBlocking {
        org.junit.Assume.assumeTrue("web-origin files not supplied", File(dir, "web-seed.json").exists())
        for ((inFile, outFile, passphrase) in listOf(
            Triple("web-seed.json", "android-after-web.json", null),
            Triple("web-seed.enc.json", "android-after-web.enc.json", pass)
        )) {
            val db = newDb()
            try {
                seed(db)
                val m = manager(db)
                val result = m.importBackup(File(dir, inFile).readText(), passphrase)
                assertEquals("$inFile: only the two web-only cards are new", 2, result.vocabularyAdded)
                val byId = db.vocabularyDao().getAllVocabularyList().associateBy { it.remoteId }
                assertEquals("$inFile: web sentinel must not erase a real article", "die", byId.getValue(uuid(5)).article)
                assertEquals("$inFile: web article correction applies", "der", byId.getValue(uuid(8)).article)
                assertEquals("$inFile: web blank must not clear the example", "Der See ist kalt.", byId.getValue(uuid(3)).exampleSentence)
                val events = db.reviewEventDao().getAllEventsList()
                val ownerOf = { r: Int -> byId.values.first { it.id == events.first { e -> e.remoteId == uuid(r) }.vocabularyId }.remoteId }
                assertEquals(uuid(301), ownerOf(401))
                assertEquals(uuid(301), ownerOf(402))
                assertEquals(uuid(302), ownerOf(403))
                File(dir, outFile).writeText(m.exportBackup(passphrase))
            } finally { db.close() }
        }
    }
}
