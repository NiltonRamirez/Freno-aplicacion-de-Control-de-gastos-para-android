package co.freno.app.satellite

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import co.freno.app.MainActivity
import co.freno.app.R
import co.freno.app.ui.capture.canPostNotifications
import co.freno.core.Money
import co.freno.core.SatelliteException
import co.freno.core.SatelliteProtocol
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import kotlin.coroutines.resume

/** Cómo terminó una sincronización con los satélites. */
data class SyncResult(
    val reached: Int,
    val paired: Int,
    val newCount: Int,
    val newAmount: Long,
    val personNames: List<String>,
    val error: String? = null,
) {
    fun message(): String = when {
        paired == 0 -> "Aún no hay celulares emparejados."
        newCount > 0 -> "Llegaron $newCount gasto${if (newCount == 1) "" else "s"} de ${personNames.joinToString(" y ")} por ${Money.format(newAmount)}."
        reached > 0 -> "Todo al día: no hay gastos nuevos."
        else -> error ?: "No encontré el celular satélite en este wifi. ¿Están los dos en la casa con Freno Satélite abierto alguna vez hoy?"
    }
}

/**
 * Lado del Freno de Nilton: busca en el wifi de la casa los celulares con Freno Satélite emparejados,
 * se conecta a cada uno y trae los gastos nuevos. Solo habla con direcciones de la red local.
 */
class SatelliteClient(private val context: Context, private val persons: PersonsRepository, private val ownerName: String) {
    private val lock = Mutex()

    /** Trae los gastos de todos los satélites. Con [notify], avisa con una notificación si llegaron gastos. */
    suspend fun syncAll(notify: Boolean = false): SyncResult = lock.withLock {
        withContext(Dispatchers.IO) {
            val satellites = persons.satellites()
            if (satellites.isEmpty()) return@withContext SyncResult(0, 0, 0, 0, emptyList())
            var reached = 0
            var newCount = 0
            var newAmount = 0L
            val names = linkedSetOf<String>()
            var lastError: String? = null
            val pending = satellites.associateBy { it.id }.toMutableMap()

            // Primero donde estaba la última vez (rápido); luego se buscan los demás en la red.
            for (s in satellites) {
                val host = s.lastHost ?: continue
                val port = s.lastPort ?: continue
                val r = runCatching { fetchFrom(host, port, connectTimeout = 1_500) }
                r.getOrNull()?.let { stored ->
                    reached++; newCount += stored.newCount; newAmount += stored.newAmount; names += stored.personNames
                    pending.remove(s.id)
                }
                (r.exceptionOrNull() as? SatelliteException)?.let { lastError = it.message }
            }
            if (pending.isNotEmpty()) {
                val found = discover(pending.keys, timeoutMs = 8_000)
                for ((_, address) in found) {
                    val r = runCatching { fetchFrom(address.first, address.second, connectTimeout = 3_000) }
                    r.getOrNull()?.let { stored ->
                        reached++; newCount += stored.newCount; newAmount += stored.newAmount; names += stored.personNames
                    }
                    (r.exceptionOrNull() as? SatelliteException)?.let { lastError = it.message }
                }
            }
            val result = SyncResult(reached, satellites.size, newCount, newAmount, names.toList(), lastError)
            if (notify && newCount > 0) showArrived(result)
            result
        }
    }

    /** Una conversación con el satélite en [host]:[port]. Devuelve lo que se guardó. */
    private suspend fun fetchFrom(host: String, port: Int, connectTimeout: Int): StoredBatch {
        val address = InetAddress.getByName(host)
        // Solo la red de la casa: nada de direcciones públicas.
        if (!(address.isSiteLocalAddress || address.isLinkLocalAddress)) throw SatelliteException("Dirección fuera del wifi de la casa.")
        val personsList = persons.satellitePersons()
        var stored: StoredBatch? = null
        var satelliteId: String? = null
        Socket().use { socket ->
            socket.connect(InetSocketAddress(address, port), connectTimeout)
            socket.soTimeout = 15_000
            SatelliteProtocol.fetch(
                socket.getInputStream(), socket.getOutputStream(),
                keyFor = { id -> satelliteId = id; runBlocking { persons.keyFor(id) } },
                persons = personsList,
                ownerName = ownerName,
                store = { batch -> runBlocking { persons.storeBatch(batch) }.also { stored = it }.receivedIds },
            )
        }
        satelliteId?.let { persons.markSynced(it, host, port) }
        return stored ?: StoredBatch(emptyList(), 0, 0, emptyList())
    }

    /** Busca en la red local los satélites con esos ids y devuelve dónde está cada uno. */
    private suspend fun discover(wanted: Set<String>, timeoutMs: Long): Map<String, Pair<String, Int>> {
        val nsd = context.getSystemService(NsdManager::class.java) ?: return emptyMap()
        val found = Channel<NsdServiceInfo>(Channel.UNLIMITED)
        val listener = object : NsdManager.DiscoveryListener {
            override fun onServiceFound(info: NsdServiceInfo) { found.trySend(info) }
            override fun onStartDiscoveryFailed(serviceType: String?, errorCode: Int) { found.close() }
            override fun onStopDiscoveryFailed(serviceType: String?, errorCode: Int) {}
            override fun onDiscoveryStarted(serviceType: String?) {}
            override fun onDiscoveryStopped(serviceType: String?) {}
            override fun onServiceLost(info: NsdServiceInfo?) {}
        }
        val result = mutableMapOf<String, Pair<String, Int>>()
        val started = runCatching { nsd.discoverServices(SatelliteProtocol.SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener) }.isSuccess
        if (!started) return emptyMap()
        try {
            withTimeoutOrNull(timeoutMs) {
                for (info in found) {
                    val name = info.serviceName ?: continue
                    if (!name.startsWith(SatelliteProtocol.SERVICE_PREFIX)) continue
                    // Si hay un nombre repetido, Android le agrega " (2)": se mira solo el id.
                    val id = name.removePrefix(SatelliteProtocol.SERVICE_PREFIX).substringBefore(' ')
                    if (id !in wanted || id in result) continue
                    resolve(nsd, info)?.let { result[id] = it }
                    if (result.keys.containsAll(wanted)) break
                }
            }
        } finally {
            runCatching { nsd.stopServiceDiscovery(listener) }
        }
        return result
    }

    @Suppress("DEPRECATION") // resolveService sigue funcionando en Android 15; la API nueva pide 34+.
    private suspend fun resolve(nsd: NsdManager, info: NsdServiceInfo): Pair<String, Int>? = withTimeoutOrNull(5_000) {
        suspendCancellableCoroutine { cont ->
            nsd.resolveService(
                info,
                object : NsdManager.ResolveListener {
                    override fun onResolveFailed(serviceInfo: NsdServiceInfo?, errorCode: Int) {
                        if (cont.isActive) cont.resume(null)
                    }

                    override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                        val host = serviceInfo.host?.hostAddress
                        if (cont.isActive) cont.resume(host?.let { it to serviceInfo.port })
                    }
                },
            )
        }
    }

    @SuppressLint("MissingPermission") // canPostNotifications() revisa el permiso justo antes.
    private fun showArrived(r: SyncResult) {
        if (!canPostNotifications(context) || !NotificationManagerCompat.from(context).areNotificationsEnabled()) return
        val manager = context.getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(CHANNEL) == null) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, "Gastos de personas a cargo", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "Gastos que llegan desde Freno Satélite."
                },
            )
        }
        val open = PendingIntent.getActivity(
            context, 7001, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_freno)
            .setContentTitle("Gastos de ${r.personNames.joinToString(" y ")}")
            .setContentText(r.message())
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        runCatching { NotificationManagerCompat.from(context).notify(7001, n) }
    }

    private companion object {
        const val CHANNEL = "personas"
    }
}
