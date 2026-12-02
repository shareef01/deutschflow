package com.aus.deutschflow.service

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.await
import com.aus.deutschflow.di.WorkerEntryPoint
import dagger.hilt.android.EntryPointAccessors
import com.aus.deutschflow.data.local.PreferenceManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.Duration
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

private const val TAG = "DailyWordWorker"

/**
 * Posts the word of the day, once a day.
 *
 * [DailyWordNotification] existed and worked, but its only caller was the "Test Daily
 * Notification" button in Settings - so the channel called "Daily German Word" and the
 * widget headed "WORD OF THE DAY" were promising a habit loop the app did not have.
 */
class DailyWordWorker(
    context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val entryPoint = EntryPointAccessors
            .fromApplication(applicationContext, WorkerEntryPoint::class.java)

        // showNotification returns a message when it could not post: notifications are
        // off, or the library is empty. Neither is fixed by retrying, and neither is a
        // failure of this run - tomorrow's will try again.
        entryPoint.dailyWordNotification().showNotification()

        // The widget's own updatePeriodMillis is a day long but is not aligned to
        // anything, so without this the home screen could go on showing yesterday's
        // word for hours after the notification announced today's.
        entryPoint.widgetUpdater().refresh()

        // Last, because it can end this run: re-anchoring cancels and re-enqueues the
        // periodic work, and this run is that work. The schedule only ever re-anchored
        // on a cold start (MainApp), so after a DST change the word kept arriving an
        // hour off for as long as the process lived - days, on a phone that rarely
        // kills it. Checking here as well fixes it from the next day's run onward.
        // Guarded: a scheduling hiccup must not turn a delivered word into a failed run.
        try {
            rescheduleIfZoneChanged(applicationContext, entryPoint.preferenceManager())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Could not re-anchor the daily word", e)
        }
        return Result.success()
    }

    companion object {

        /**
         * Enqueued on every launch under [ExistingPeriodicWorkPolicy.KEEP], so an
         * already-scheduled run keeps its place rather than being pushed back a day
         * each time the user opens the app.
         *
         * KEEP has one cost, which [rescheduleIfZoneChanged] pays: the initial delay
         * is honoured once and the work then repeats on elapsed time, so the 9am slot
         * is really "every 24 hours from whenever it was first scheduled". Fly from
         * Berlin to New York and the notification arrives at 3am, permanently, because
         * nothing ever re-enqueues it.
         */
        fun schedule(context: Context) {
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                UNIQUE_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request()
            )
        }

        /**
         * Re-anchors the daily slot when the device's UTC offset has changed.
         *
         * [ExistingPeriodicWorkPolicy.CANCEL_AND_REENQUEUE], not UPDATE. This used
         * to use UPDATE, on the reasoning that it "keeps the work's identity and
         * history and just moves it" - and it does keep the history, which is
         * exactly why it cannot move it. UPDATE copies `lastEnqueueTime` and
         * `periodCount` from the existing spec (WorkerUpdater.updateWorkImpl), and
         * WorkSpec.Companion.calculateNextRunTime takes
         * `lastEnqueueTime + intervalDuration` whenever `periodCount != 0`, reading
         * `initialDelay` only on a spec that has never run. So after the very first
         * notification the new delay was silently discarded, the offset was written
         * anyway, and the slot stayed on the old wall clock for good. Cancelling and
         * re-enqueuing resets both fields, which is what re-anchoring needs.
         *
         * The offset is remembered rather than the zone id, because a zone id can
         * change without the clock moving (a rename) and cannot change the delay
         * when it does.
         *
         * @return true when the schedule was actually moved, which the caller may
         * want for a log or a test.
         */
        suspend fun rescheduleIfZoneChanged(
            context: Context,
            preferences: PreferenceManager,
            now: ZonedDateTime = ZonedDateTime.now()
        ): Boolean = rescheduleMutex.withLock {
            val current = now.offset.totalSeconds
            if (preferences.dailyWordZoneOffset.first() == current) return@withLock false

            // The move and the record of it go together, uncancellably. Called from the
            // worker, the re-enqueue cancels the very run making the call, and a
            // cancellation landing between the two would leave the schedule moved but
            // the offset unrecorded - so every later run would move it again.
            withContext(NonCancellable) {
                WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                    UNIQUE_NAME,
                    ExistingPeriodicWorkPolicy.CANCEL_AND_REENQUEUE,
                    request(now)
                ).await()
                preferences.setDailyWordZoneOffset(current)
            }
            true
        }

        private fun request(now: ZonedDateTime = ZonedDateTime.now()) =
            PeriodicWorkRequestBuilder<DailyWordWorker>(1, TimeUnit.DAYS)
                .setInitialDelay(delayUntilNext(HOUR_OF_DAY, now), TimeUnit.MILLISECONDS)
                .build()

        /**
         * Milliseconds from [now] until the next [hourOfDay] in the device's zone.
         *
         * Returns tomorrow's slot when today's has already passed, so installing the
         * app at 9:30am does not fire a notification thirty seconds later.
         */
        internal fun delayUntilNext(
            hourOfDay: Int,
            now: ZonedDateTime = ZonedDateTime.now()
        ): Long {
            val todaysSlot = now.withHour(hourOfDay)
                .withMinute(0)
                .withSecond(0)
                .withNano(0)

            val target = if (todaysSlot.isAfter(now)) todaysSlot else todaysSlot.plusDays(1)
            return Duration.between(now, target).toMillis()
        }

        private val rescheduleMutex = Mutex()
        private const val UNIQUE_NAME = "daily-word"

        /**
         * Late enough to be awake, early enough to still be part of the day. The word
         * of the day rolls over at this same hour, so the announcement and the change
         * are one moment - see DailyWord.ROLLOVER_HOUR.
         */
        private const val HOUR_OF_DAY = DailyWord.ROLLOVER_HOUR
    }
}
