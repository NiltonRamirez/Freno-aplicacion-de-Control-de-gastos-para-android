package co.freno.app.ui.spend

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.SheetValue
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.ui.Alignment
import androidx.compose.material3.Switch
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import co.freno.app.ui.AppUiState
import co.freno.app.ui.components.AmountKeypad
import co.freno.app.ui.components.accountIcon
import co.freno.core.AccountKind
import co.freno.app.ui.components.CategoryChips
import co.freno.app.ui.theme.DeficitRed
import co.freno.core.CategoryKind
import co.freno.core.ExpenseStatus
import co.freno.core.ImpactCalculator
import co.freno.core.Money
import co.freno.core.PaymentMethod

private val INSTALLMENTS = listOf(1, 2, 3, 6, 12, 24, 36)

/** Hoja "Quiero gastar" con el freno (PLAN.md, secciones 5.4 y 7.2). */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SpendSheet(
    state: AppUiState,
    onDismiss: () -> Unit,
    onDecide: (amount: Long, categoryId: String, method: PaymentMethod, note: String?, status: ExpenseStatus, accountId: String?) -> Unit,
) {
    val categories = state.activeCategories
    val defaultCategory = categories.firstOrNull { it.kind == CategoryKind.VARIABLE }?.id ?: categories.firstOrNull()?.id.orEmpty()

    var amountText by rememberSaveable { mutableStateOf("") }
    var categoryId by rememberSaveable { mutableStateOf(defaultCategory) }
    // "cuenta:<id>" para una de tus cuentas (efectivo o débito), "efectivo"/"debito" si aún no hay
    // cuentas, o el id de la tarjeta.
    val defaultKey = state.ledger.moneyAccounts.firstOrNull()?.let { "cuenta:${it.id}" } ?: "efectivo"
    var methodKey by rememberSaveable { mutableStateOf(defaultKey) }
    var installments by rememberSaveable { mutableStateOf(1) }
    var interestFree by rememberSaveable { mutableStateOf(false) }
    var note by rememberSaveable { mutableStateOf("") }
    var askConfirm by remember { mutableStateOf(false) }
    var askDiscard by remember { mutableStateOf(false) }

    // Hay algo que se perdería si la hoja se cierra.
    val dirty = amountText.isNotEmpty() || note.isNotBlank() || categoryId != defaultCategory ||
        methodKey != defaultKey || installments != 1 || interestFree

    // La hoja nunca se oculta sola: deslizar hacia abajo, tocar fuera o el botón atrás
    // solo abren la pregunta "¿Cerrar?". La X cierra directo si no hay nada escrito.
    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { target ->
            if (target == SheetValue.Hidden) {
                askDiscard = true
                false
            } else {
                true
            }
        },
    )
    fun requestClose() {
        if (dirty) askDiscard = true else onDismiss()
    }

    val amount = amountText.toLongOrNull() ?: 0L
    val account = methodKey.removePrefix("cuenta:").takeIf { methodKey.startsWith("cuenta:") }
        ?.let { id -> state.ledger.moneyAccounts.firstOrNull { it.id == id } }
    val method: PaymentMethod = when {
        account != null -> if (account.kind == AccountKind.EFECTIVO) PaymentMethod.Efectivo else PaymentMethod.Debito
        methodKey == "efectivo" -> PaymentMethod.Efectivo
        methodKey == "debito" -> PaymentMethod.Debito
        else -> PaymentMethod.Tarjeta(methodKey, installments, interestFree)
    }
    val impact = ImpactCalculator.compute(amount, categoryId, method, state.impactContext())
    fun decide(status: ExpenseStatus) = onDecide(amount, categoryId, method, note.trim().ifEmpty { null }, status, account?.id)

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        // Encabezado fijo: título y monto siempre visibles mientras se usa el teclado.
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    "Quiero gastar",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = { requestClose() }) {
                    Icon(Icons.Filled.Close, contentDescription = "Cerrar")
                }
            }
            Text(Money.format(amount), style = MaterialTheme.typography.displayMedium, fontWeight = FontWeight.Bold)
        }
        HorizontalDivider()
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(top = 12.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Categoría", style = MaterialTheme.typography.labelLarge)
            CategoryChips(categories, categoryId) { categoryId = it }

            Text("Pagar con", style = MaterialTheme.typography.labelLarge)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                val accounts = state.ledger.moneyAccounts.map { "cuenta:${it.id}" to "${accountIcon(it.kind)} ${it.name}" }
                val options = accounts.ifEmpty { listOf("efectivo" to "💵 Efectivo", "debito" to "🏦 Débito") } +
                    state.cards.map { it.id to "💳 ${it.name}" }
                options.forEach { (key, label) ->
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
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    INSTALLMENTS.forEach { n ->
                        FilterChip(
                            selected = installments == n,
                            onClick = { installments = n },
                            label = { Text("$n") },
                            modifier = Modifier.height(44.dp),
                        )
                    }
                }
                InterestFreeSwitch(interestFree) { interestFree = it }
            }

            ImpactPanel(impact.rescueWarning, impact.metrics.map { it.text to it.danger })

            AmountKeypad(amountText) { amountText = it }

            OutlinedTextField(
                value = note,
                onValueChange = { note = it.take(80) },
                label = { Text("Nota (opcional)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            Button(
                onClick = { decide(ExpenseStatus.PAUSADO) },
                enabled = amount > 0,
                modifier = Modifier.fillMaxWidth().height(56.dp),
            ) { Text("Pausar 24 h", style = MaterialTheme.typography.titleMedium) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(
                    onClick = { decide(ExpenseStatus.DESCARTADO) },
                    enabled = amount > 0,
                    modifier = Modifier.weight(1f).height(48.dp),
                ) { Text("No lo compro") }
                TextButton(
                    onClick = { askConfirm = true },
                    enabled = amount > 0,
                    modifier = Modifier.weight(1f).height(48.dp),
                ) { Text("Confirmar gasto") }
            }
        }
    }

    if (askDiscard) {
        AlertDialog(
            onDismissRequest = { askDiscard = false },
            title = { Text(if (dirty) "¿Salir sin decidir?" else "¿Cerrar Quiero gastar?") },
            text = {
                Text(if (dirty) "Se perderá lo que escribiste en este gasto." else "No has escrito nada todavía.")
            },
            confirmButton = {
                TextButton(onClick = { askDiscard = false; onDismiss() }) { Text(if (dirty) "Salir" else "Cerrar") }
            },
            dismissButton = { TextButton(onClick = { askDiscard = false }) { Text("Seguir editando") } },
        )
    }

    if (askConfirm) {
        val categoryName = state.category(categoryId)?.name.orEmpty()
        AlertDialog(
            onDismissRequest = { askConfirm = false },
            title = { Text("¿Seguro?") },
            text = { Text("Vas a registrar ${Money.format(amount)} en $categoryName con ${state.methodLabel(method, account?.id)}.") },
            confirmButton = {
                TextButton(onClick = { askConfirm = false; decide(ExpenseStatus.CONFIRMADO) }) { Text("Sí, registrar") }
            },
            dismissButton = { TextButton(onClick = { askConfirm = false }) { Text("Mejor no") } },
        )
    }
}

@Composable
private fun ImpactPanel(warning: String?, metrics: List<Pair<String, Boolean>>) {
    if (warning == null && metrics.isEmpty()) {
        Text("Escribe el monto para ver su impacto.", style = MaterialTheme.typography.bodyMedium)
        return
    }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (warning != null) {
                Text(warning, color = DeficitRed, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyLarge)
            }
            metrics.forEach { (text, danger) ->
                Text(
                    "• $text",
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (danger) DeficitRed else Color.Unspecified,
                )
            }
        }
    }
}

/** Interruptor para compras con tarjeta que no cobran intereses (promociones, cuotas sin interés). */
@Composable
fun InterestFreeSwitch(checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(Modifier.weight(1f)) {
            Text("Sin intereses", style = MaterialTheme.typography.bodyLarge)
            Text("Promoción o cuotas sin interés", style = MaterialTheme.typography.bodySmall)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
