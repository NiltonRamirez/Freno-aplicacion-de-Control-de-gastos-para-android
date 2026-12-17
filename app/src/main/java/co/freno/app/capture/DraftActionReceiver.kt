package co.freno.app.capture

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import co.freno.app.FrenoApp
import kotlinx.coroutines.launch

/** Botones Aprobar y Rechazar de la notificación de un borrador. No es exportado: solo Freno lo llama. */
class DraftActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra(DraftNotifier.EXTRA_DRAFT_ID) ?: return
        val app = context.applicationContext as FrenoApp
        val pending = goAsync()
        app.scope.launch {
            try {
                when (intent.action) {
                    ACTION_APPROVE -> app.capture.approve(id)
                    ACTION_REJECT -> app.capture.reject(id)
                }
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val ACTION_APPROVE = "co.freno.app.APROBAR_BORRADOR"
        const val ACTION_REJECT = "co.freno.app.RECHAZAR_BORRADOR"
    }
}
