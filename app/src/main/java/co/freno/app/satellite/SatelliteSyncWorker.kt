package co.freno.app.satellite

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import co.freno.app.FrenoApp
import java.util.concurrent.TimeUnit

/**
 * Cada ~15 minutos, con wifi (red sin datos móviles), el Freno de Nilton busca los satélites y trae
 * los gastos nuevos. Android decide el momento exacto para cuidar la batería.
 */
class SatelliteSyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as FrenoApp
        runCatching { app.satelliteClient.syncAll(notify = true) }
        return Result.success()
    }

    companion object {
        private const val NAME = "satelites"

        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<SatelliteSyncWorker>(15, TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.UNMETERED).build())
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.KEEP, request)
        }

        fun cancel(context: Context) = WorkManager.getInstance(context).cancelUniqueWork(NAME)
    }
}
