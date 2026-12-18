package com.aus.deutschflow.upgrade

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.aus.deutschflow.data.local.AppDatabase
import com.aus.deutschflow.data.local.entities.ReviewEventEntity
import com.aus.deutschflow.data.local.entities.TranscriptEntity
import com.aus.deutschflow.data.local.entities.VocabularyEntity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * App-upgrade data check (Round 4). Run in two steps by tools/upgrade/run.sh: "seed"
 * with the BASELINE build installed, then "verify" after the candidate was installed
 * over it with `adb install -r` (no uninstall). It writes to and reads from the app's
 * real database file, so what is checked is what a real upgrade would keep. Synthetic
 * data only, in a debug-suffixed package that cannot be a user's installed app.
 */
@RunWith(AndroidJUnit4::class)
class UpgradeDataTest {
    private val phase: String? get() = InstrumentationRegistry.getArguments().getString("upgradePhase")

    private fun open() = Room.databaseBuilder(
        ApplicationProvider.getApplicationContext<android.content.Context>(), AppDatabase::class.java, AppDatabase.NAME
    ).allowMainThreadQueries().build()

    @Test
    fun seed() = runBlocking<Unit> {
        assumeTrue(phase == "seed")
        val db = open()
        try {
            for (i in 1..40) {
                db.vocabularyDao().insertVocabulary(VocabularyEntity(
                    germanText = "Upgradewort$i", englishTranslation = "upgrade word $i", article = if (i % 2 == 0) "der" else "die",
                    interval = i, reviewCount = i % 5, nextReview = 1_900_000_000_000L + i, remoteId = "00000000-0000-4000-8000-%012d".format(i)
                ))
            }
            val first = db.vocabularyDao().getAllVocabularyList().first { it.germanText == "Upgradewort1" }
            db.reviewEventDao().insert(ReviewEventEntity(vocabularyId = first.id, rating = "GOOD", scheduledDays = 1, actualDays = 1,
                reviewedAtTimestamp = 1_700_000_000_000L, isExtraPractice = false, remoteId = "00000000-0000-4000-8000-0000000001ff"))
            db.transcriptDao().insertTranscript(TranscriptEntity(fullText = "Ich bleibe nach dem Update.", translation = "I stay after the update."))
        } finally { db.close() }
    }

    @Test
    fun verify() = runBlocking<Unit> {
        assumeTrue(phase == "verify")
        val db = open()
        try {
            val cards = db.vocabularyDao().getAllVocabularyList().filter { it.germanText.startsWith("Upgradewort") }
            assertEquals("cards survived the upgrade", 40, cards.size)
            val c7 = cards.first { it.germanText == "Upgradewort7" }
            assertEquals(7, c7.interval); assertEquals(2, c7.reviewCount); assertEquals("die", c7.article)
            assertEquals(1, db.reviewEventDao().getAllEventsList().count { it.remoteId.endsWith("1ff") })
            val owner = db.reviewEventDao().getAllEventsList().first { it.remoteId.endsWith("1ff") }.vocabularyId
            assertEquals("Upgradewort1", cards.first { it.id == owner }.germanText)
            assertEquals("I stay after the update.", db.transcriptDao().getAllTranscriptsList().single().translation)
        } finally { db.close() }
    }
}
