package com.aus.deutschflow.data.local

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.aus.deutschflow.data.local.backup.BackupManager
import com.aus.deutschflow.data.local.entities.VocabularyEntity
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Runs the vocabulary merge cases in contracts/backup-merge-fixtures.json, the same
 * file the web client's backup-merge-contract.test.ts reads, through the real
 * BackupManager export and import. Importing twice also checks idempotence.
 */
@RunWith(AndroidJUnit4::class)
class BackupMergeContractTest {

    private fun manager(db: AppDatabase) = BackupManager(
        database = db,
        vocabularyDao = db.vocabularyDao(),
        transcriptDao = db.transcriptDao(),
        userStatsDao = db.userStatsDao(),
        activityDao = db.activityDao(),
        roleplayDao = db.roleplayDao(),
        reviewEventDao = db.reviewEventDao()
    )

    @Test
    fun sharedMergeFixturesHoldOnAndroid() = runBlocking {
        val text = InstrumentationRegistry.getInstrumentation().context.assets
            .open("backup-merge-fixtures.json").bufferedReader().use { it.readText() }
        val fx = JSONObject(text)
        val cases = fx.getJSONArray("cases")
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            val name = c.getString("name")
            val source = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
            val target = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
            try {
                fun entity(o: JSONObject) = VocabularyEntity(
                    germanText = fx.getString("germanText"),
                    englishTranslation = fx.getString("englishTranslation"),
                    remoteId = fx.getString("remoteId"),
                    exampleSentence = o.getString("exampleSentence"),
                    plural = o.getString("plural"),
                    article = o.getString("article"),
                    lastModifiedAt = o.getLong("lastModifiedAt")
                )
                target.vocabularyDao().insertVocabulary(entity(c.getJSONObject("local")))
                source.vocabularyDao().insertVocabulary(entity(c.getJSONObject("incoming")))
                val archive = manager(source).exportBackup()
                repeat(2) { manager(target).importBackup(archive) }
                val rows = target.vocabularyDao().getAllVocabularyList()
                assertEquals("$name: one card", 1, rows.size)
                val expect = c.getJSONObject("expect")
                assertEquals("$name: exampleSentence", expect.getString("exampleSentence"), rows[0].exampleSentence)
                assertEquals("$name: plural", expect.getString("plural"), rows[0].plural)
                assertEquals("$name: article", expect.getString("article"), rows[0].article)
            } finally {
                source.close()
                target.close()
            }
        }
    }
}
