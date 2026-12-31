package com.polemarxos.serverdashboard.work

import android.content.Context
import androidx.work.*
import com.polemarxos.serverdashboard.Hub
import com.polemarxos.serverdashboard.data.DebugLog
import com.polemarxos.serverdashboard.data.Store
import java.util.concurrent.TimeUnit

/** The check while the app is closed. Android allows it every 15 minutes at the soonest. */
class Check(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        // Left over from a version that checked without being asked.
        if (!Store.settings.value.alerts) { WorkManager.getInstance(applicationContext).cancelUniqueWork(NAME); return Result.success() }
        DebugLog.log("background check")
        Hub.checkAll()
        return Result.success()
    }

    companion object {
        private const val NAME = "check"

        /** With the alerts off nothing stays scheduled. Also called at every start of the app, so that a lost schedule comes back. */
        fun schedule(context: Context) {
            val w = WorkManager.getInstance(context)
            val every = Store.settings.value.every
            if (!Store.settings.value.alerts || Store.servers.value.isEmpty()) { w.cancelUniqueWork(NAME); return }
            w.enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.UPDATE,
                PeriodicWorkRequestBuilder<Check>(every.toLong(), TimeUnit.MINUTES)
                    .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build())
        }
    }
}
