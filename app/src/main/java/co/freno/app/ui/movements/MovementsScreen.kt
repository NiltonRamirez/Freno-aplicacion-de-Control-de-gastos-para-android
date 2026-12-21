package co.freno.app.ui.movements

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import co.freno.app.ui.AppUiState
import co.freno.app.ui.components.AccountChips
import co.freno.app.ui.components.CategoryChips
import co.freno.core.AccountKind
import co.freno.core.LedgerSync
import co.freno.app.ui.components.MoneyField
import co.freno.app.ui.components.SectionTitle
import co.freno.app.ui.components.formatDay
import co.freno.app.ui.components.formatMonth
import co.freno.app.ui.spend.InterestFreeSwitch
import co.freno.app.ui.theme.DeficitRed
import co.freno.core.BOGOTA
import co.freno.core.Expense
import co.freno.core.ExpenseStatus
import co.freno.core.ExtraIncome
import co.freno.core.Money
import co.freno.core.PaymentMethod
import kotlinx.coroutines.delay
import java.time.Duration
import java.time.ZonedDateTime

/** Gastos del mes (editar / borrar), compras en pausa e ingresos extra. */
@Composable
fun MovementsScreen(
    state: AppUiState,
    onAddIncome: (amount: Long, note: String?, toAccountId: String?) -> Unit,
    onDeleteIncome: (String) -> Unit,
    onUpdateExpense: (Expense) -> Unit,
    onDeleteExpense: (String) -> Unit,
    onResolvePaused: (Expense, Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    var now by remember { mutableStateOf(ZonedDateTime.now(BOGOTA)) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(30_000)
            now = ZonedDateTime.now(BOGOTA)
        }
    }
    var showIncomeDialog by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<Expense?>(null) }
    var deletingIncome by remember { mutableStateOf<ExtraIncome?>(null) }
    var buying by remember { mutableStateOf<Expense?>(null) }

    val expenses = state.monthExpenses.filter { it.status != ExpenseStatus.PAUSADO }

    LazyColumn(
        modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            Text(
                "Movimientos de ${formatMonth(state.today)}",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
            )
        }
        item {
            FilledTonalButton(onClick = { showIncomeDialog = true }, modifier = Modifier.fillMaxWidth().height(48.dp)) {
                Icon(Icons.Filled.Add, contentDescription = null)
                Text("  Anotar ingreso extra")
            }
        }

        if (state.pausedExpenses.isNotEmpty()) {
            item { SectionTitle("En pausa (lista de deseos)") }
            items(state.pausedExpenses, key = { "p-" + it.id }) { e ->
                PausedCard(state, e, now, onBuy = { buying = e }, onDrop = { onResolvePaused(e, false) })
            }
        }

        if (state.extraIncomes.isNotEmpty()) {
            item { SectionTitle("Ingresos extra") }
            items(state.extraIncomes, key = { "i-" + it.id }) { income ->
                ListItem(
                    headlineContent = { Text("+" + Money.format(income.amount), fontWeight = FontWeight.SemiBold) },
                    supportingContent = { Text(listOfNotNull(formatDay(income.date), income.note).joinToString(" · ")) },
                    trailingContent = {
                        IconButton(onClick = { deletingIncome = income }) {
                            Icon(Icons.Filled.Delete, contentDescription = "Borrar ingreso")
                        }
                    },
                )
            }
        }

        item { SectionTitle("Gastos") }
        if (expenses.isEmpty()) {
            item { Text("Aún no hay gastos este mes. Usa \"Quiero gastar\" para registrar uno.") }
        }
        items(expenses, key = { "e-" + it.id }) { e ->
            val category = state.category(e.categoryId)
            val avoided = e.status == ExpenseStatus.DESCARTADO
            ListItem(
                modifier = Modifier.clickable { editing = e },
                headlineContent = {
                    Text(
                        "${category?.icon.orEmpty()} ${category?.name ?: "Sin categoría"}",
                        color = if (avoided) MaterialTheme.colorScheme.outline else Color.Unspecified,
                    )
                },
                supportingContent = {
                    val person = e.personId?.let { id -> state.persons.firstOrNull { it.id == id } }
                    val parts = listOfNotNull(
                        person?.let { "👤 ${it.name}" },
                        formatDay(e.date),
                        if (avoided) "No lo compraste" else state.methodLabel(e.method, e.accountId),
                        e.note,
                        e.comment?.let { "💬 $it" },
                    )
                    Text(parts.joinToString(" · "))
                },
                trailingContent = {
                    Text(
                        Money.format(e.amount),
                        fontWeight = FontWeight.SemiBold,
                        color = if (avoided) MaterialTheme.colorScheme.outline else Color.Unspecified,
                    )
                },
            )
            HorizontalDivider()
        }
    }

    if (showIncomeDialog) {
        IncomeDialog(
            state = state,
            onDismiss = { showIncomeDialog = false },
            onSave = { amount, note, accountId -> showIncomeDialog = false; onAddIncome(amount, note, accountId) },
        )
    }
    editing?.let { e ->
        EditExpenseDialog(
            state = state,
            expense = e,
            onDismiss = { editing = null },
            onSave = { editing = null; onUpdateExpense(it) },
            onDelete = { editing = null; onDeleteExpense(e.id) },
        )
    }
    deletingIncome?.let { income ->
        AlertDialog(
            onDismissRequest = { deletingIncome = null },
            title = { Text("¿Borrar ingreso?") },
            text = { Text("Se quita ${Money.format(income.amount)} del libre de este mes.") },
            confirmButton = {
                TextButton(onClick = { deletingIncome = null; onDeleteIncome(income.id) }) { Text("Borrar", color = DeficitRed) }
            },
            dismissButton = { TextButton(onClick = { deletingIncome = null }) { Text("Cancelar") } },
        )
    }
    buying?.let { e ->
        AlertDialog(
            onDismissRequest = { buying = null },
            title = { Text("¿Seguro?") },
            text = { Text("Lo pensaste 24 horas. Se registra ${Money.format(e.amount)} con fecha de hoy.") },
            confirmButton = { TextButton(onClick = { buying = null; onResolvePaused(e, true) }) { Text("Sí, comprar") } },
            dismissButton = { TextButton(onClick = { buying = null }) { Text("Mejor no") } },
        )
    }
}

@Composable
private fun PausedCard(state: AppUiState, e: Expense, now: ZonedDateTime, onBuy: () -> Unit, onDrop: () -> Unit) {
    val until = e.pausedUntil?.let { runCatching { ZonedDateTime.parse(it) }.getOrNull() }
    val left = until?.let { Duration.between(now, it) }
    val ready = left == null || left.isNegative || left.isZero
    val category = state.category(e.categoryId)
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                "${category?.icon.orEmpty()} ${Money.format(e.amount)} · ${category?.name.orEmpty()}",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            e.note?.let { Text(it) }
            if (ready) {
                Text("¿Todavía lo quieres?", style = MaterialTheme.typography.bodyLarge)
            } else {
                Text("Faltan ${left!!.toHours()} h ${left.toMinutes() % 60} min para decidir")
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onDrop, modifier = Modifier.height(44.dp)) { Text("Ya no") }
                if (ready) OutlinedButton(onClick = onBuy, modifier = Modifier.height(44.dp)) { Text("Comprar") }
            }
        }
    }
}

@Composable
private fun IncomeDialog(state: AppUiState, onDismiss: () -> Unit, onSave: (Long, String?, String?) -> Unit) {
    var amount by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var accountId by remember { mutableStateOf(state.ledger.moneyAccounts.firstOrNull()?.id) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Ingreso extra") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Suma al libre de este mes. Ej.: prima, trabajo extra, una venta.")
                MoneyField("Monto", amount, { amount = it })
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it.take(60) },
                    label = { Text("De dónde viene (opcional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (state.ledger.ready) {
                    Text("¿A qué cuenta llegó?", style = MaterialTheme.typography.labelLarge)
                    AccountChips(state.ledger, accountId) { accountId = it }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onSave(amount.toLongOrNull() ?: 0, note.trim().ifEmpty { null }, accountId) },
                enabled = (amount.toLongOrNull() ?: 0) > 0,
            ) { Text("Guardar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

@Composable
private fun EditExpenseDialog(
    state: AppUiState,
    expense: Expense,
    onDismiss: () -> Unit,
    onSave: (Expense) -> Unit,
    onDelete: () -> Unit,
) {
    var amount by remember { mutableStateOf(expense.amount.toString()) }
    var categoryId by remember { mutableStateOf(expense.categoryId) }
    var method by remember { mutableStateOf(expense.method) }
    var accountId by remember { mutableStateOf(expense.accountId) }
    var note by remember { mutableStateOf(expense.note.orEmpty()) }
    var comment by remember { mutableStateOf(expense.comment.orEmpty()) }
    val person = expense.personId?.let { id -> state.persons.firstOrNull { it.id == id } }
    var confirmDelete by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (person != null) "Gasto de ${person.name}" else "Editar gasto") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                MoneyField("Monto", amount, { amount = it })
                Text("Categoría", style = MaterialTheme.typography.labelLarge)
                CategoryChips(state.activeCategories, categoryId) { categoryId = it }
                Text("Pagado con", style = MaterialTheme.typography.labelLarge)
                // Tus cuentas (si ya existen) y las tarjetas. La clave distingue cuentas de tarjetas.
                val accountOptions = state.ledger.moneyAccounts.map { a ->
                    val m = if (a.kind == AccountKind.EFECTIVO) PaymentMethod.Efectivo else PaymentMethod.Debito
                    Option("cuenta:${a.id}", m, a.id, a.name)
                }
                val options: List<Option> =
                    accountOptions.ifEmpty {
                        listOf(
                            Option("efectivo", PaymentMethod.Efectivo, null, "Efectivo"),
                            Option("debito", PaymentMethod.Debito, null, "Débito"),
                        )
                    } + state.cards.map { card ->
                        val current = (method as? PaymentMethod.Tarjeta)?.takeIf { it.debtId == card.id }
                        Option(
                            "tarjeta:${card.id}",
                            PaymentMethod.Tarjeta(card.id, current?.installments ?: 1, current?.interestFree ?: false),
                            null,
                            card.name,
                        )
                    }
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(options, key = { it.key }) { o ->
                        val current = method
                        val selected = when {
                            o.method is PaymentMethod.Tarjeta && current is PaymentMethod.Tarjeta -> o.method.debtId == current.debtId
                            o.accountId != null -> o.accountId == (accountId ?: LedgerSync.sourceAccountId(expense.copy(method = current)))
                            else -> o.method == current
                        }
                        FilterChip(
                            selected = selected,
                            onClick = { method = o.method; accountId = o.accountId },
                            label = { Text(o.label) },
                        )
                    }
                }
                (method as? PaymentMethod.Tarjeta)?.let { card ->
                    InterestFreeSwitch(card.interestFree) { method = card.copy(interestFree = it) }
                }
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it.take(80) },
                    label = { Text("Nota") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (person != null || expense.comment != null) {
                    OutlinedTextField(
                        value = comment,
                        onValueChange = { comment = it.take(200) },
                        label = { Text("Comentario") },
                        placeholder = { Text("Por ejemplo: remedios del mes") },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (expense.remoteId != null) {
                        Text("Llegó de Freno Satélite.", style = MaterialTheme.typography.bodySmall)
                    }
                }
                Spacer(Modifier.height(4.dp))
                TextButton(onClick = { confirmDelete = true }) { Text("Eliminar gasto", color = DeficitRed) }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onSave(
                        expense.copy(
                            amount = amount.toLongOrNull() ?: 0,
                            categoryId = categoryId,
                            method = method,
                            accountId = if (method is PaymentMethod.Tarjeta) null else accountId,
                            note = note.trim().ifEmpty { null },
                            comment = comment.trim().ifEmpty { null },
                        ),
                    )
                },
                enabled = (amount.toLongOrNull() ?: 0) > 0,
            ) { Text("Guardar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("¿Eliminar este gasto?") },
            text = { Text("Se borra ${Money.format(expense.amount)} del historial. No se puede deshacer.") },
            confirmButton = {
                TextButton(onClick = { confirmDelete = false; onDelete() }) { Text("Eliminar", color = DeficitRed) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancelar") } },
        )
    }
}

/** Una opción de "Pagado con": una de tus cuentas o una tarjeta. */
private data class Option(val key: String, val method: PaymentMethod, val accountId: String?, val label: String)
