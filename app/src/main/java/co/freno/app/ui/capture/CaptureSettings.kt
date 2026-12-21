package co.freno.app.ui.capture

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import co.freno.app.ui.AppUiState
import co.freno.app.ui.theme.DeficitRed
import co.freno.core.CaptureSourceConfig
import co.freno.core.CaptureSources
import co.freno.core.PaymentMethod

internal fun hasListenerAccess(context: Context): Boolean =
    NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)

internal fun canPostNotifications(context: Context): Boolean =
    Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

/** Ajustes → "Gastos desde avisos del banco": permisos, fuentes activas y tarjetas por sus 4 dígitos. */
@Composable
@OptIn(ExperimentalLayoutApi::class)
fun CaptureSettingsCard(
    state: AppUiState,
    onSaveSource: (CaptureSourceConfig) -> Unit,
    onLinkCard: (last4: String, debtId: String?) -> Unit,
) {
    val context = LocalContext.current
    // Se vuelve a mirar cada vez que regresas a la app (por ejemplo, desde los ajustes de Android).
    var refresh by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { refresh++ }
    val listening = remember(refresh) { hasListenerAccess(context) }
    var canNotify by remember(refresh) { mutableStateOf(canPostNotifications(context)) }
    val askNotify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { canNotify = it }

    var editingSource by remember { mutableStateOf<CaptureSourceConfig?>(null) }
    var editingLink by remember { mutableStateOf<Pair<String, String?>?>(null) }

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                "Freno lee los avisos de compra de tus bancos y te pregunta si registra el gasto. " +
                    "Nada se registra sin tu aprobación y los avisos no salen del teléfono.",
                style = MaterialTheme.typography.bodyMedium,
            )
            if (listening) {
                Text("✅ Acceso a notificaciones activo", style = MaterialTheme.typography.bodyLarge)
            } else {
                Text("Freno aún no puede leer los avisos.", style = MaterialTheme.typography.bodyLarge, color = DeficitRed)
                FilledTonalButton(
                    onClick = { context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) },
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                ) { Text("Dar acceso a notificaciones") }
                Text(
                    "Busca Freno en la lista y actívalo. Si Android no te deja, ve a Ajustes > Aplicaciones > Freno > " +
                        "⋮ > Permitir ajustes restringidos, y vuelve a intentarlo.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            if (!canNotify) {
                FilledTonalButton(
                    onClick = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) askNotify.launch(Manifest.permission.POST_NOTIFICATIONS)
                    },
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                ) { Text("Permitir avisos de Freno") }
                Text(
                    "Sin este permiso los gastos igual llegan a \"Por revisar\" en el Inicio, pero sin los botones Aprobar y Rechazar en la notificación.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }

    Text("Bancos y billeteras", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 8.dp))
    state.capture.sources.forEach { config ->
        val source = CaptureSources.byId(config.sourceId) ?: return@forEach
        ListItem(
            modifier = Modifier.clickable { editingSource = config },
            headlineContent = { Text(source.name) },
            supportingContent = {
                Text(
                    when {
                        !config.enabled -> "Apagado"
                        else -> "Compras sin tarjeta conocida: " + state.methodLabel(config.defaultMethod ?: PaymentMethod.Debito)
                    },
                )
            },
            trailingContent = { Switch(checked = config.enabled, onCheckedChange = { onSaveSource(config.copy(enabled = it)) }) },
        )
        HorizontalDivider()
    }

    Text("Tarjetas por sus 4 últimos dígitos", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 8.dp))
    Text(
        "Si el aviso dice \"*1234\", Freno usa la tarjeta asociada. También lo aprende cuando corriges un gasto.",
        style = MaterialTheme.typography.bodySmall,
    )
    state.capture.cardLinks.forEach { (last4, debtId) ->
        ListItem(
            modifier = Modifier.clickable { editingLink = last4 to debtId },
            headlineContent = { Text("*$last4") },
            supportingContent = { Text(state.debts.firstOrNull { it.id == debtId }?.name ?: "Tarjeta eliminada") },
            trailingContent = { Text("Editar") },
        )
        HorizontalDivider()
    }
    FilledTonalButton(onClick = { editingLink = "" to null }, modifier = Modifier.fillMaxWidth().height(48.dp)) {
        Text("Asociar tarjeta")
    }

    editingSource?.let { config ->
        val name = CaptureSources.byId(config.sourceId)?.name.orEmpty()
        var method by remember(config) { mutableStateOf(config.defaultMethod ?: PaymentMethod.Debito) }
        AlertDialog(
            onDismissRequest = { editingSource = null },
            title = { Text(name) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "¿Con qué se pagan las compras de $name cuando el aviso no trae una tarjeta conocida?",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        (listOf(PaymentMethod.Debito, PaymentMethod.Efectivo) + state.cards.map { PaymentMethod.Tarjeta(it.id, 1) })
                            .forEach { m ->
                                FilterChip(selected = method == m, onClick = { method = m }, label = { Text(state.methodLabel(m)) })
                            }
                    }
                }
            },
            confirmButton = {
                Button(onClick = { onSaveSource(config.copy(defaultMethod = method)); editingSource = null }) { Text("Guardar") }
            },
            dismissButton = { TextButton(onClick = { editingSource = null }) { Text("Cancelar") } },
        )
    }

    editingLink?.let { (initialLast4, initialDebt) ->
        var last4 by remember(initialLast4) { mutableStateOf(initialLast4) }
        var debtId by remember(initialLast4) { mutableStateOf(initialDebt ?: state.cards.firstOrNull()?.id) }
        AlertDialog(
            onDismissRequest = { editingLink = null },
            title = { Text("Asociar tarjeta") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = last4,
                        onValueChange = { last4 = it.filter(Char::isDigit).take(4) },
                        label = { Text("Últimos 4 dígitos") },
                        enabled = initialLast4.isEmpty(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        state.cards.forEach { c ->
                            FilterChip(selected = debtId == c.id, onClick = { debtId = c.id }, label = { Text(c.name) })
                        }
                    }
                    if (initialLast4.isNotEmpty()) {
                        TextButton(onClick = { onLinkCard(initialLast4, null); editingLink = null }) {
                            Text("Quitar asociación", color = DeficitRed)
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = last4.length == 4 && debtId != null,
                    onClick = { onLinkCard(last4, debtId); editingLink = null },
                ) { Text("Guardar") }
            },
            dismissButton = { TextButton(onClick = { editingLink = null }) { Text("Cancelar") } },
        )
    }
}
