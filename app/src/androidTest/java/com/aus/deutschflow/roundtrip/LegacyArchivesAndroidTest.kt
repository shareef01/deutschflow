package com.aus.deutschflow.roundtrip

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.aus.deutschflow.data.local.AppDatabase
import com.aus.deutschflow.data.local.backup.BackupManager
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The same hand-written v1-v3 archives that web/tests/legacy-archives.test.ts reads
 * (contracts/legacy-archives, packaged as test assets), read by the real Android
 * importer. These are not produced by the current serializer.
 */
@RunWith(AndroidJUnit4::class)
class LegacyArchivesAndroidTest {
    @Test
    fun versionsOneToThreeImportKeepTextAndAreIdempotent() = runBlocking {
        val assets = InstrumentationRegistry.getInstrumentation().context.assets
        for (v in 1..3) {
            val text = assets.open("legacy-archives/v$v.json").bufferedReader().use { it.readText() }
            val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<android.content.Context>(), AppDatabase::class.java)
                .allowMainThreadQueries().build()
            try {
                val m = BackupManager(db, db.vocabularyDao(), db.transcriptDao(), db.userStatsDao(), db.activityDao(), db.roleplayDao(), db.reviewEventDao())
                m.importBackup(text)
                val cards = db.vocabularyDao().getAllVocabularyList()
                assertEquals("v$v", listOf("Mädchen", "Straße", "essen"), cards.map { it.germanText }.sorted())
                assertEquals("v$v article", "die", cards.first { it.germanText == "Straße" }.article)
                assertEquals("v$v transcripts", 1, db.transcriptDao().getAllTranscriptsList().size)
                m.importBackup(text)
                assertEquals("v$v idempotent", 3, db.vocabularyDao().getAllVocabularyList().size)
                assertEquals("v$v idempotent transcripts", 1, db.transcriptDao().getAllTranscriptsList().size)
            } finally { db.close() }
        }
    }
}
