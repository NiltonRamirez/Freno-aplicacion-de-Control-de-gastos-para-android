package co.freno.app.capture

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import co.freno.app.MainActivity
import co.freno.app.R
import co.freno.core.CaptureKind
import co.freno.core.ExpenseDraft
import co.freno.core.Money

/**
 * Notificación propia de Freno por cada borrador: "¿Registro este gasto?" con Aprobar, Rechazar y
 * Editar. Aprobar solo aparece si Freno tiene una categoría sugerida; si no, Editar abre la app.
 */
class DraftNotifier(private val context: Context) {

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(CHANNEL) != null) return
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "Gastos por revisar", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "Gastos leídos de los avisos de tu banco, esperando que los apruebes."
            },
        )
    }

    fun canNotify(): Boolean =
        (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) &&
            NotificationManagerCompat.from(context).areNotificationsEnabled()

    @SuppressLint("MissingPermission") // canNotify() revisa el permiso justo antes.
    fun show(draft: ExpenseDraft, sourceName: String, methodLabel: String, categoryLabel: String?) {
        if (!canNotify()) return // El borrador igual queda en la bandeja "Por revisar".
        ensureChannel()
        val income = draft.kind == CaptureKind.INGRESO
        val what = if (draft.kind == CaptureKind.TRANSFERENCIA) "Envío" else "Compra"
        val title = (if (income) "¿Registro este ingreso? " else "¿Registro este gasto? ") + Money.format(draft.amount)
        val text = if (income) {
            listOfNotNull(draft.merchant?.let { "De $it" }, methodLabel, categoryLabel).joinToString(" · ")
        } else {
            listOfNotNull(
                "$what${draft.merchant?.let { " en $it" } ?: ""}",
                methodLabel,
                categoryLabel ?: "Sin categoría",
            ).joinToString(" · ")
        }

        val builder = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_freno)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText("$text\nLeído de $sourceName. Nada se registra hasta que lo apruebes."))
            .setContentIntent(openIntent(draft.id))
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setWhen(draft.postedAtMillis)
            .setShowWhen(true)
        val ready = income || draft.categoryId != null
        if (ready) builder.addAction(0, "Aprobar", actionIntent(draft.id, DraftActionReceiver.ACTION_APPROVE))
        builder.addAction(0, "Rechazar", actionIntent(draft.id, DraftActionReceiver.ACTION_REJECT))
        builder.addAction(0, if (ready) "Editar" else "Elegir categoría", openIntent(draft.id))

        try {
            NotificationManagerCompat.from(context).notify(TAG, notificationId(draft.id), builder.build())
        } catch (_: SecurityException) {
            // Permiso retirado justo ahora: el borrador sigue en la bandeja.
        }
    }

    fun cancel(draftId: String) = NotificationManagerCompat.from(context).cancel(TAG, notificationId(draftId))

    private fun notificationId(draftId: String) = draftId.hashCode()

    private fun openIntent(draftId: String): PendingIntent {
        val intent = Intent(context, MainActivity::class.java)
            .setAction(ACTION_OPEN_DRAFT)
            .putExtra(EXTRA_DRAFT_ID, draftId)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        return PendingIntent.getActivity(
            context, notificationId(draftId), intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun actionIntent(draftId: String, action: String): PendingIntent {
        val intent = Intent(context, DraftActionReceiver::class.java)
            .setAction(action)
            .putExtra(EXTRA_DRAFT_ID, draftId)
        val code = notificationId(draftId) * 31 + action.hashCode()
        return PendingIntent.getBroadcast(context, code, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    companion object {
        const val CHANNEL = "borradores"
        const val TAG = "borrador"
        const val ACTION_OPEN_DRAFT = "co.freno.app.ABRIR_BORRADOR"
        const val EXTRA_DRAFT_ID = "draftId"
    }
}
