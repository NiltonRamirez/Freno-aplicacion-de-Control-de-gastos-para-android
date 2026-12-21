package co.freno.app

import android.app.Application
import co.freno.app.capture.CaptureRepository
import co.freno.app.capture.DraftNotifier
import co.freno.app.data.FrenoDatabase
import co.freno.app.data.FrenoRepository
import co.freno.app.satellite.PersonsRepository
import co.freno.app.satellite.SatelliteCapture
import co.freno.app.satellite.SatelliteClient
import co.freno.app.satellite.SatelliteServerService
import co.freno.app.satellite.SatelliteStore
import co.freno.app.satellite.SatelliteSyncWorker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Una sola base de código, dos apps (BuildConfig.SATELLITE):
 * - Freno (principal): el de Nilton. Usa la base de datos completa.
 * - Freno Satélite: el de una persona a cargo. Solo usa [satelliteStore] y [satelliteCapture].
 */
class FrenoApp : Application() {
    private val database: FrenoDatabase by lazy { FrenoDatabase.build(this) }
    val repository: FrenoRepository by lazy { FrenoRepository(database, getSharedPreferences("freno", MODE_PRIVATE)) }

    /** Trabajo que sigue aunque no haya pantalla abierta (avisos del banco, botones de la notificación). */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val notifier: DraftNotifier by lazy { DraftNotifier(this) }
    val capture: CaptureRepository by lazy { CaptureRepository(database, repository, notifier) }

    // Freno principal: personas a cargo y los celulares satélite emparejados.
    val persons: PersonsRepository by lazy { PersonsRepository(database, repository) }
    val satelliteClient: SatelliteClient by lazy { SatelliteClient(this, persons, OWNER_NAME) }

    // Freno Satélite.
    val satelliteStore: SatelliteStore by lazy { SatelliteStore(this) }
    val satelliteCapture: SatelliteCapture by lazy { SatelliteCapture(this, satelliteStore) }

    override fun onCreate() {
        super.onCreate()
        if (BuildConfig.SATELLITE) {
            SatelliteServerService.startIfPaired(this)
        } else {
            scope.launch {
                runCatching { if (persons.satellites().isNotEmpty()) SatelliteSyncWorker.schedule(this@FrenoApp) }
            }
        }
    }

    companion object {
        /** Nombre con el que el satélite muestra a quién le pasa los gastos. */
        const val OWNER_NAME = "Nilton"
    }
}
