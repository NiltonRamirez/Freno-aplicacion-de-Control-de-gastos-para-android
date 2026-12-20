package co.freno.app.ui.capture

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import co.freno.app.ui.AppUiState
import co.freno.app.ui.components.CategoryChips
import co.freno.app.ui.components.MoneyField
import co.freno.app.ui.components.formatDay
import co.freno.app.ui.theme.DeficitRed
import co.freno.core.BOGOTA
import co.freno.core.CaptureKind
import co.freno.core.CaptureRules
import co.freno.core.CaptureSources
import co.freno.core.ExpenseDraft
import co.freno.core.Money
import co.freno.core.PaymentMethod
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

private val hourFormat = DateTimeFormatter.ofPattern("h:mm a")
private val INSTALLMENTS = listOf(1, 2, 3, 6, 12, 24, 36)

/** Bandeja "Por revisar": gastos leídos de los avisos del banco que esperan tu decisión. */
@Composable
fun DraftsScreen(
    state: AppUiState,
    /** Borrador a abrir en edición al entrar (desde la notificación). */
    initialEditId: String?,
    onApprove: (id: String, edited: ExpenseDraft?) -> Unit,
    onReject: (id: String) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val pending = state.capture.pending
    var editingId by remember(initialEditId) { mutableStateOf(initialEditId) }

    LazyColumn(
        modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Text("Por revisar", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                TextButton(onClick = onClose) { Text("Cerrar") }
            }
        }
        item {
            Text(
                "Gastos e ingresos leídos de los avisos de tu banco. Nada se registra hasta que lo apruebes.",
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        if (pending.isEmpty()) {
            item {
                Text(
                    "No hay gastos por revisar. Cuando tu banco avise una compra, aparecerá aquí y en una notificación.",
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.padding(top = 24.dp),
                )
            }
        }
        items(pending, key = { it.id }) { d ->
            DraftCard(
                state = state,
                draft = d,
                onApprove = { onApprove(d.id, null) },
                onReject = { onReject(d.id) },
                onEdit = { editingId = d.id },
            )
        }
    }

    // Si el borrador ya se decidió (por ejemplo, desde la notificación), no hay nada que editar.
    editingId?.let { id -> pending.firstOrNull { it.id == id } }?.let { draft ->
        DraftEditDialog(
            state = state,
            draft = draft,
            onDismiss = { editingId = null },
            onApprove = { edited -> editingId = null; onApprove(draft.id, edited) },
            onReject = { editingId = null; onReject(draft.id) },
        )
    }
}

private fun sourceName(id: String) = CaptureSources.byId(id)?.name ?: "Aviso"

/** "Salario de enero" si la llegada es el salario; si no, "Ingreso extra". */
private fun incomeLabel(d: ExpenseDraft): String =
    CaptureRules.parseRecurringMarker(d.categoryId)?.let { (_, month) ->
        "Salario de " + month.month.getDisplayName(TextStyle.FULL, Locale.forLanguageTag("es-CO"))
    } ?: "Ingreso extra"

private fun whenLabel(d: ExpenseDraft): String {
    val at = Instant.ofEpochMilli(d.postedAtMillis).atZone(BOGOTA)
    return "${formatDay(d.date)}, ${at.format(hourFormat)}"
}

@Composable
private fun DraftCard(
    state: AppUiState,
    draft: ExpenseDraft,
    onApprove: () -> Unit,
    onReject: () -> Unit,
    onEdit: () -> Unit,
) {
    if (draft.kind == CaptureKind.INGRESO) {
        IncomeDraftCard(draft, onApprove, onReject, onEdit)
        return
    }
    val category = draft.categoryId?.let(state::category)
    Card(Modifier.fillMaxWidth().clickable(onClick = onEdit)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(Money.format(draft.amount), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Text(
                (if (draft.kind == CaptureKind.TRANSFERENCIA) "Envío" else "Compra") +
                    (draft.merchant?.let { " en $it" } ?: " (sin comercio en el aviso)"),
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                "${sourceName(draft.sourceId)} · ${whenLabel(draft)} · ${state.methodLabel(draft.method)}" +
                    (draft.cardLast4?.let { " (*$it)" } ?: ""),
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                category?.let { "${it.icon} ${it.name}" } ?: "Sin categoría: toca para elegir una",
                style = MaterialTheme.typography.bodyMedium,
                color = if (category == null) DeficitRed else MaterialTheme.colorScheme.onSurface,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
                OutlinedButton(onClick = onReject, modifier = Modifier.weight(1f).height(48.dp)) { Text("Rechazar") }
                OutlinedButton(onClick = onEdit, modifier = Modifier.weight(1f).height(48.dp)) { Text("Editar") }
                Button(onClick = onApprove, enabled = category != null, modifier = Modifier.weight(1f).height(48.dp)) { Text("Aprobar") }
            }
        }
    }
}

@Composable
private fun IncomeDraftCard(draft: ExpenseDraft, onApprove: () -> Unit, onReject: () -> Unit, onEdit: () -> Unit) {
    Card(Modifier.fillMaxWidth().clickable(onClick = onEdit)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("+ " + Money.format(draft.amount), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Text(
                incomeLabel(draft) + (draft.merchant?.let { " de $it" } ?: ""),
                style = MaterialTheme.typography.titleMedium,
            )
            Text("Llegó a ${sourceName(draft.sourceId)} · ${whenLabel(draft)}", style = MaterialTheme.typography.bodyMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
                OutlinedButton(onClick = onReject, modifier = Modifier.weight(1f).height(48.dp)) { Text("Rechazar") }
                OutlinedButton(onClick = onEdit, modifier = Modifier.weight(1f).height(48.dp)) { Text("Editar") }
                Button(onClick = onApprove, modifier = Modifier.weight(1f).height(48.dp)) { Text("Aprobar") }
            }
        }
    }
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun DraftEditDialog(
    state: AppUiState,
    draft: ExpenseDraft,
    onDismiss: () -> Unit,
    onApprove: (ExpenseDraft) -> Unit,
    onReject: () -> Unit,
) {
    var amount by remember { mutableStateOf(draft.amount.toString()) }
    var merchant by remember { mutableStateOf(draft.merchant.orEmpty()) }
    var note by remember { mutableStateOf(draft.userNote.orEmpty()) }
    var categoryId by remember { mutableStateOf(draft.categoryId?.takeIf { id -> state.activeCategories.any { it.id == id } }) }
    var methodKey by remember {
        mutableStateOf(
            when (val m = draft.method) {
                PaymentMethod.Efectivo -> "efectivo"
                PaymentMethod.Debito -> "debito"
                is PaymentMethod.Tarjeta -> m.debtId.takeIf { id -> state.cards.any { it.id == id } } ?: "debito"
            },
        )
    }
    var installments by remember { mutableStateOf((draft.method as? PaymentMethod.Tarjeta)?.installments ?: 1) }
    var showRaw by remember { mutableStateOf(false) }

    val value = amount.toLongOrNull() ?: 0
    val income = draft.kind == CaptureKind.INGRESO
    // El salario se registra con su propio nombre y no lleva nota; el resto sí.
    val salary = income && CaptureRules.parseRecurringMarker(draft.categoryId) != null
    val method: PaymentMethod = when (methodKey) {
        "efectivo" -> PaymentMethod.Efectivo
        "debito" -> PaymentMethod.Debito
        else -> PaymentMethod.Tarjeta(methodKey, installments)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (income) "Revisar ingreso" else "Revisar gasto") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("${sourceName(draft.sourceId)} · ${whenLabel(draft)}", style = MaterialTheme.typography.bodyMedium)
                MoneyField("Valor", amount, { amount = it })
                OutlinedTextField(
                    value = merchant,
                    onValueChange = { merchant = it.take(40) },
                    label = {
                        Text(
                            when (draft.kind) {
                                CaptureKind.TRANSFERENCIA -> "A quién"
                                CaptureKind.INGRESO -> "De quién (opcional)"
                                CaptureKind.COMPRA -> "Comercio"
                            },
                        )
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (!salary) {
                    OutlinedTextField(
                        value = note,
                        onValueChange = { note = it.take(80) },
                        label = { Text("Nota (opcional)") },
                        placeholder = { Text(if (income) "Ej.: pago del arriendo de la finca" else "Ej.: almuerzo con el equipo") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (income) {
                    Text(
                        "${incomeLabel(draft)}: entra a ${sourceName(draft.sourceId)} y suma a lo libre del mes.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                if (!income) {
                    Text("Categoría", style = MaterialTheme.typography.labelLarge)
                    CategoryChips(state.activeCategories, categoryId) { categoryId = it }
                    Text("Pagado con", style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        (listOf("efectivo" to "💵 Efectivo", "debito" to "🏦 Débito") + state.cards.map { it.id to "💳 ${it.name}" })
                            .forEach { (key, label) ->
                                FilterChip(
                                    selected = methodKey == key,
                                    onClick = { methodKey = key },
                                    label = { Text(label) },
                                    modifier = Modifier.height(44.dp),
                                )
                            }
                    }
                    if (method is PaymentMethod.Tarjeta) {
                        Text("Cuotas", style = MaterialTheme.typography.labelLarge)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            INSTALLMENTS.forEach { n ->
                                FilterChip(selected = installments == n, onClick = { installments = n }, label = { Text("$n") })
                            }
                        }
                        draft.cardLast4?.let {
                            Text("Freno recordará que la tarjeta *$it es esta.", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                TextButton(onClick = { showRaw = !showRaw }) { Text(if (showRaw) "Ocultar aviso original" else "Ver aviso original") }
                if (showRaw) Text(draft.rawText, style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = onReject) { Text(if (income) "Rechazar: no es un ingreso" else "Rechazar: no es un gasto", color = DeficitRed) }
            }
        },
        confirmButton = {
            Button(
                enabled = value > 0 && (income || categoryId != null),
                onClick = {
                    onApprove(
                        if (income) {
                            draft.copy(amount = value, merchant = merchant.trim().ifEmpty { null }, userNote = note.trim().ifEmpty { null })
                        } else {
                            draft.copy(
                                amount = value,
                                merchant = merchant.trim().ifEmpty { null },
                                categoryId = categoryId,
                                method = method,
                                userNote = note.trim().ifEmpty { null },
                            )
                        },
                    )
                },
            ) { Text("Aprobar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Después") } },
    )
}
