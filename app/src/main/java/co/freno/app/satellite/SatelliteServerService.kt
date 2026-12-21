package co.freno.app.satellite

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import co.freno.app.BuildConfig
import co.freno.app.FrenoApp
import co.freno.app.MainActivity
import co.freno.app.R
import co.freno.core.SatelliteProtocol
import kotlinx.coroutines.runBlocking
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

/**
 * Freno Satélite escuchando en el wifi de la casa. Se anuncia en la red local como
 * "frenosat-<id>" y le entrega al Freno de Nilton los gastos pendientes, cifrados con la clave del
 * emparejamiento. Solo atiende conexiones de la red local. Corre como servicio en primer plano (con
 * una notificación discreta) para que Android no lo cierre.
 */
class SatelliteServerService : Service() {
    @Volatile private var server: ServerSocket? = null
    private var registration: NsdManager.RegistrationListener? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val app = application as FrenoApp
        val config = app.satelliteStore.config.value
        if (config == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(config.ownerName), type)
        if (server == null) start(config.satelliteId)
        return START_STICKY
    }

    private fun start(satelliteId: String) {
        val socket = ServerSocket(0)
        server = socket
        thread(name = "freno-satelite", isDaemon = true) {
            while (!socket.isClosed) {
                val client = runCatching { socket.accept() }.getOrNull() ?: break
                thread(isDaemon = true) { handle(client) }
            }
        }
        val info = NsdServiceInfo().apply {
            serviceName = SatelliteProtocol.SERVICE_PREFIX + satelliteId
            serviceType = SatelliteProtocol.SERVICE_TYPE
            port = socket.localPort
        }
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(serviceInfo: NsdServiceInfo?) {}
            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo?, errorCode: Int) {}
            override fun onServiceUnregistered(serviceInfo: NsdServiceInfo?) {}
            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo?, errorCode: Int) {}
        }
        registration = listener
        runCatching { getSystemService(NsdManager::class.java).registerService(info, NsdManager.PROTOCOL_DNS_SD, listener) }
    }

    private fun handle(client: Socket) {
        client.use { s ->
            val remote = s.inetAddress
            // Solo la red de la casa.
            if (!(remote.isSiteLocalAddress || remote.isLinkLocalAddress || remote.isLoopbackAddress)) return
            s.soTimeout = 15_000
            val app = application as FrenoApp
            val store = app.satelliteStore
            val config = store.config.value ?: return
            runCatching {
                val ack = SatelliteProtocol.serve(
                    s.getInputStream(), s.getOutputStream(), config.satelliteId, config.key,
                    pending = { runBlocking { store.expenses.getPending().map { it.toDomain() } } },
                    now = store::nowIso,
                )
                runBlocking {
                    if (ack.received.isNotEmpty()) store.expenses.markSent(ack.received, store.nowIso())
                    store.expenses.deleteSentBefore(java.time.LocalDate.now(co.freno.core.BOGOTA).minusMonths(6).toString())
                }
                store.synced(ack.persons, ack.ownerName)
            }
        }
    }

    override fun onDestroy() {
        registration?.let { l -> runCatching { getSystemService(NsdManager::class.java).unregisterService(l) } }
        registration = null
        runCatching { server?.close() }
        server = null
        super.onDestroy()
    }

    private fun notification(ownerName: String): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(CHANNEL) == null) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, "Conexión con el Freno principal", NotificationManager.IMPORTANCE_MIN).apply {
                    description = "Mantiene a Freno Satélite listo para pasar los gastos por el wifi de la casa."
                    setShowBadge(false)
                },
            )
        }
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_freno)
            .setContentTitle("Freno Satélite activo")
            .setContentText("Los gastos pasan a $ownerName cuando estén en el wifi de la casa.")
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setContentIntent(open)
            .build()
    }

    companion object {
        private const val CHANNEL = "satelite"
        private const val NOTIFICATION_ID = 4242

        /** Lo enciende si este es Freno Satélite y ya está emparejado. */
        fun startIfPaired(context: Context) {
            if (!BuildConfig.SATELLITE) return
            val app = context.applicationContext as FrenoApp
            if (app.satelliteStore.config.value == null) return
            runCatching { ContextCompat.startForegroundService(context, Intent(context, SatelliteServerService::class.java)) }
        }

        fun restart(context: Context) {
            context.stopService(Intent(context, SatelliteServerService::class.java))
            startIfPaired(context)
        }
    }
}

/** Al prender el celular, Freno Satélite vuelve a escuchar en el wifi. */
class SatelliteBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            SatelliteServerService.startIfPaired(context)
        }
    }
}
