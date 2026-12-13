package co.freno.app

import android.app.Application
import co.freno.app.capture.CaptureRepository
import co.freno.app.capture.DraftNotifier
import co.freno.app.data.FrenoDatabase
import co.freno.app.data.FrenoRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class FrenoApp : Application() {
    private val database: FrenoDatabase by lazy { FrenoDatabase.build(this) }
    val repository: FrenoRepository by lazy { FrenoRepository(database, getSharedPreferences("freno", MODE_PRIVATE)) }

    /** Trabajo que sigue aunque no haya pantalla abierta (avisos del banco, botones de la notificación). */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val notifier: DraftNotifier by lazy { DraftNotifier(this) }
    val capture: CaptureRepository by lazy { CaptureRepository(database, repository, notifier) }
}
