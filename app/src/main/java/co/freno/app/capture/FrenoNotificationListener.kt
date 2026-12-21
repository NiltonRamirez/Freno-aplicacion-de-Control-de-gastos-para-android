package co.freno.app.capture

import android.app.Notification
import android.os.Build
import android.os.Parcelable
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import co.freno.app.BuildConfig
import co.freno.app.FrenoApp
import co.freno.core.CaptureSources
import co.freno.core.IncomingNotification
import kotlinx.coroutines.launch

/**
 * Lee los avisos de los bancos y billeteras que Nilton activó en Ajustes y arma borradores de
 * gasto. Android solo lo enciende si Nilton le da a Freno "Acceso a notificaciones". Los textos se
 * procesan en el teléfono. En Freno Satélite, las compras se registran solas y solo salen por el
 * wifi de la casa hacia el Freno de Nilton, cifradas.
 */
class FrenoNotificationListener : NotificationListenerService() {

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName == packageName) return
        val n = sbn.notification ?: return
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        if (n.flags and Notification.FLAG_ONGOING_EVENT != 0) return
        val text = textOf(n) ?: return
        val title = n.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
        val incoming = IncomingNotification(
            packageName = sbn.packageName,
            title = title,
            // El título suele decir "Compra aprobada" o el banco; ayuda a reconocer el gasto.
            text = listOfNotNull(title?.takeIf { it.isNotBlank() }, text).joinToString(". "),
            postedAtMillis = sbn.postTime,
        )
        // Filtro barato antes de tocar la base de datos: solo fuentes conocidas o avisos con montos.
        if (CaptureSources.identify(incoming) == null) return
        if (!incoming.text.contains('$') && !incoming.text.contains("COP", ignoreCase = true) &&
            !incoming.text.contains("pesos", ignoreCase = true)
        ) return

        val app = application as FrenoApp
        if (BuildConfig.SATELLITE) {
            // Freno Satélite: la compra se registra sola, sin aprobación.
            app.scope.launch { runCatching { app.satelliteCapture.onNotification(incoming) } }
        } else {
            app.scope.launch { runCatching { app.capture.onNotification(incoming) } }
        }
    }

    /** Texto completo del aviso: el expandido si existe; en SMS, el último mensaje de la conversación. */
    private fun textOf(n: Notification): String? {
        val extras = n.extras
        extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.takeIf { it.isNotBlank() }?.let { return it }
        val messages = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            extras.getParcelableArray(Notification.EXTRA_MESSAGES, Parcelable::class.java)
        } else {
            @Suppress("DEPRECATION") extras.getParcelableArray(Notification.EXTRA_MESSAGES)
        }
        messages?.lastOrNull()?.let { last ->
            (last as? android.os.Bundle)?.getCharSequence("text")?.toString()?.takeIf { it.isNotBlank() }?.let { return it }
        }
        return extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.takeIf { it.isNotBlank() }
    }
}
