package co.freno.app.satellite

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import co.freno.app.MainActivity
import co.freno.app.R
import co.freno.app.ui.capture.canPostNotifications
import co.freno.core.BOGOTA
import co.freno.core.CaptureKind
import co.freno.core.CaptureRules
import co.freno.core.CaptureSources
import co.freno.core.ExpenseDraft
import co.freno.core.IncomingNotification
import co.freno.core.Money
import co.freno.core.ParsedCapture
import co.freno.core.PaymentMethod
import co.freno.core.SatelliteExpense
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant
import java.util.UUID

/**
 * Freno Satélite: cada compra que avisa el banco (Nu, y los demás bancos conocidos) se registra sola,
 * sin pedir aprobación. Nilton la revisa y le pone comentarios en su Freno.
 */
class SatelliteCapture(private val context: Context, private val store: SatelliteStore) {
    private val lock = Mutex()

    /** Bancos y billeteras que lee el satélite: los conocidos (no "Otras apps" ni "Otros SMS"). */
    private val sources = CaptureSources.known.map { it.id }.toSet()

    suspend fun onNotification(n: IncomingNotification): SatExpenseEntity? {
        val config = store.config.value ?: return null
        val source = CaptureSources.identify(n)?.takeIf { it.id in sources } ?: return null
        val parsed = source.parse(n.text) ?: return null
        if (parsed.kind != CaptureKind.COMPRA) return null
        val saved = lock.withLock {
            val recent = store.expenses.getSince(n.postedAtMillis - CaptureRules.DUPLICATE_WINDOW_MILLIS).map { it.asDraft() }
            if (CaptureRules.isDuplicate(parsed, n.postedAtMillis, recent)) return@withLock null
            val e = entity(parsed, config.personId, n.postedAtMillis)
            store.expenses.upsert(e)
            e
        } ?: return null
        showRegistered(saved, source.name)
        return saved
    }

    /** Un gasto anotado a mano en el satélite. */
    suspend fun addManual(amount: Long, description: String?, personId: String, withCard: Boolean, date: String) {
        val now = store.nowIso()
        store.expenses.upsert(
            SatExpenseEntity(
                id = UUID.randomUUID().toString(),
                personId = personId,
                amount = amount,
                merchant = description?.trim()?.ifEmpty { null },
                note = null,
                date = date,
                method = if (withCard) SatelliteExpense.METHOD_CARD else SatelliteExpense.METHOD_OTHER,
                cardLast4 = null,
                origin = SatelliteExpense.ORIGIN_MANUAL,
                createdAt = now,
                postedAtMillis = System.currentTimeMillis(),
                sentAt = null,
            ),
        )
    }

    private fun entity(p: ParsedCapture, personId: String, postedAtMillis: Long) = SatExpenseEntity(
        id = UUID.randomUUID().toString(),
        personId = personId,
        amount = p.amount,
        merchant = p.merchant,
        note = null,
        date = Instant.ofEpochMilli(postedAtMillis).atZone(BOGOTA).toLocalDate().toString(),
        method = SatelliteExpense.METHOD_CARD,
        cardLast4 = p.cardLast4,
        origin = SatelliteExpense.ORIGIN_NOTIFICATION,
        createdAt = store.nowIso(),
        postedAtMillis = postedAtMillis,
        sentAt = null,
    )

    private fun SatExpenseEntity.asDraft() = ExpenseDraft(
        id = id, sourceId = "", amount = amount, merchant = merchant, cardLast4 = cardLast4, kind = CaptureKind.COMPRA,
        method = PaymentMethod.Efectivo, categoryId = null, date = date, postedAtMillis = postedAtMillis, rawText = "",
    )

    @SuppressLint("MissingPermission") // canPostNotifications() revisa el permiso justo antes.
    private fun showRegistered(e: SatExpenseEntity, sourceName: String) {
        if (!canPostNotifications(context) || !NotificationManagerCompat.from(context).areNotificationsEnabled()) return
        val manager = context.getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(CHANNEL) == null) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, "Gastos registrados", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Cada compra que Freno Satélite registra sola."
                },
            )
        }
        val open = PendingIntent.getActivity(
            context, 0, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_freno)
            .setContentTitle("Registrado: ${Money.format(e.amount)}")
            .setContentText(listOfNotNull(e.merchant, sourceName).joinToString(" · "))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        runCatching { NotificationManagerCompat.from(context).notify(e.id.hashCode(), n) }
    }

    private companion object {
        const val CHANNEL = "registrados"
    }
}
