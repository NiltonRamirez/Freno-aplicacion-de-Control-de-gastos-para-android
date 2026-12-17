package co.freno.app.ui.investments

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import co.freno.app.ui.AppUiState
import co.freno.app.ui.components.AccountChips
import co.freno.app.ui.components.MoneyField
import co.freno.app.ui.components.SectionTitle
import co.freno.app.ui.components.formatDay
import co.freno.app.ui.settings.formatPercent
import co.freno.app.ui.settings.parsePercent
import co.freno.app.ui.theme.DeficitRed
import co.freno.core.Investment
import co.freno.core.InvestmentCalculator
import co.freno.core.InvestmentMovementKind
import co.freno.core.InvestmentType
import co.freno.core.Money
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/** Inversiones: cajitas y CDT, movimientos de saldo y patrimonio neto. */
@Composable
fun InvestmentsScreen(
    state: AppUiState,
    onSave: (Investment) -> Unit,
    onTransfer: (fromId: String?, toId: String?, amount: Long, note: String?, accountId: String?) -> Unit,
    onAdjust: (investmentId: String, bankBalance: Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    var editing by remember { mutableStateOf<Investment?>(null) }
    // Pair(origen inicial, destino inicial) del diálogo de mover saldo. null = cerrado.
    var transferFrom by remember { mutableStateOf<String?>(null) }
    var showTransfer by remember { mutableStateOf(false) }
    var yieldFor by remember { mutableStateOf<Investment?>(null) }
    val summary = state.investmentSummary

    LazyColumn(
        modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item { Text("Inversiones", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold) }
        item {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Total invertido", style = MaterialTheme.typography.labelLarge)
                    Text(Money.format(summary.total), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                    Line("Disponible ya", summary.available)
                    Line("Bloqueado en CDT", summary.locked)
                    Line("Rinde aprox. al mes", summary.monthlyYield)
                    HorizontalDivider()
                    Line("Deudas", -summary.debtTotal)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Patrimonio neto", fontWeight = FontWeight.SemiBold)
                        Text(
                            Money.format(summary.netWorth),
                            fontWeight = FontWeight.SemiBold,
                            color = if (summary.netWorth < 0) DeficitRed else Color.Unspecified,
                        )
                    }
                }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                FilledTonalButton(
                    onClick = { editing = newInvestment(state.today) },
                    modifier = Modifier.weight(1f).height(48.dp),
                ) {
                    Icon(Icons.Filled.Add, contentDescription = null)
                    Text(" Agregar")
                }
                OutlinedButton(
                    onClick = { transferFrom = null; showTransfer = true },
                    enabled = state.activeInvestments.isNotEmpty(),
                    modifier = Modifier.weight(1f).height(48.dp),
                ) { Text("Mover saldo") }
            }
        }
        if (state.activeInvestments.isEmpty()) {
            item {
                Text(
                    "Agrega tus cajitas y CDT para ver cuánto rinden y cuándo tienes el dinero disponible.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
        items(state.activeInvestments, key = { it.id }) { inv ->
            InvestmentCard(
                state, inv,
                onMove = { transferFrom = inv.id; showTransfer = true },
                onAdjust = { yieldFor = inv },
                onEdit = { editing = inv },
            )
        }
        if (state.investmentMovements.isNotEmpty()) {
            item { SectionTitle("Movimientos de este mes") }
            items(state.investmentMovements, key = { "m-" + it.id }) { m ->
                val title = when (m.kind) {
                    InvestmentMovementKind.APERTURA -> "Apertura de ${state.investmentName(m.toId)}"
                    InvestmentMovementKind.RENDIMIENTO -> "Rendimiento de ${state.investmentName(m.toId)}"
                    InvestmentMovementKind.AJUSTE -> "Ajuste de ${state.investmentName(m.toId)} al saldo del banco"
                    InvestmentMovementKind.TRANSFERENCIA -> "${state.investmentName(m.fromId)} → ${state.investmentName(m.toId)}"
                }
                ListItem(
                    headlineContent = { Text(title) },
                    supportingContent = { Text(listOfNotNull(formatDay(m.date), m.note).joinToString(" · ")) },
                    trailingContent = {
                        Text(
                            (if (m.kind == InvestmentMovementKind.RENDIMIENTO || (m.kind == InvestmentMovementKind.AJUSTE && m.amount > 0)) "+" else "") +
                                Money.format(m.amount),
                            fontWeight = FontWeight.SemiBold,
                        )
                    },
                )
            }
        }
        item {
            Text(
                "Mover saldo entre tu cuenta, cajitas y CDT no cuenta como gasto ni como ingreso.",
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }

    editing?.let { inv ->
        InvestmentDialog(
            inv,
            today = state.today,
            onDismiss = { editing = null },
            onSave = { editing = null; onSave(it) },
        )
    }
    if (showTransfer) {
        TransferDialog(
            state,
            initialFrom = transferFrom,
            onDismiss = { showTransfer = false },
            onConfirm = { from, to, amount, note, accountId -> showTransfer = false; onTransfer(from, to, amount, note, accountId) },
        )
    }
    yieldFor?.let { inv ->
        AdjustDialog(inv, onDismiss = { yieldFor = null }, onSave = { balance -> yieldFor = null; onAdjust(inv.id, balance) })
    }
}

private fun newInvestment(today: LocalDate) =
    Investment("", "", null, InvestmentType.CAJITA, 0, null, today.toString())

@Composable
private fun Line(label: String, amount: Long) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        Text(Money.format(amount), style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun InvestmentCard(state: AppUiState, inv: Investment, onMove: () -> Unit, onAdjust: () -> Unit, onEdit: () -> Unit) {
    val today = state.today
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                (if (inv.type == InvestmentType.CDT) "🔒 CDT · " else "🐷 Cajita · ") + inv.name +
                    (inv.institution?.let { " · $it" } ?: ""),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Text(Money.format(inv.balance), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Text(inv.rateEA?.let { "Tasa ${formatPercent(it)} EA" } ?: "Agrega la tasa EA para ver cuánto rinde")
            when (inv.type) {
                InvestmentType.CAJITA -> {
                    Text("Disponible siempre")
                    val daily = InvestmentCalculator.dailyYield(inv)
                    val monthly = InvestmentCalculator.monthlyYield(inv)
                    if (daily != null && monthly != null) {
                        Text("Rinde aprox. ${Money.format(daily)} al día · ${Money.format(monthly)} al mes")
                        Text("El rendimiento se suma solo cada día.", style = MaterialTheme.typography.bodySmall)
                    }
                }
                InvestmentType.CDT -> {
                    val days = InvestmentCalculator.daysToMaturity(inv, today)
                    val maturity = inv.maturityDate
                    Text(
                        when {
                            maturity == null -> "Agrega la fecha de vencimiento"
                            days != null && days > 0 -> "Bloqueado hasta el ${formatDay(maturity)} (faltan $days días)"
                            else -> "Venció el ${formatDay(maturity)}: el dinero ya está disponible"
                        },
                    )
                    InvestmentCalculator.cdtProjection(inv)?.let { p ->
                        Text(
                            "Al vencer recibirás aprox. ${Money.format(p.netAtMaturity)}: intereses ${Money.format(p.grossInterest)} " +
                                "menos retención del 4 % (${Money.format(p.withholding)})",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = onMove) { Text("Mover") }
                if (inv.type == InvestmentType.CAJITA) TextButton(onClick = onAdjust) { Text("Ajustar al banco") }
                TextButton(onClick = onEdit) { Text("Editar") }
            }
        }
    }
}

private fun LocalDate.toUtcMillis(): Long = atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
private fun Long.toLocalDate(): LocalDate = Instant.ofEpochMilli(this).atZone(ZoneOffset.UTC).toLocalDate()

/** Botón que muestra una fecha y abre el calendario para cambiarla. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DateField(label: String, value: LocalDate?, onChange: (LocalDate) -> Unit) {
    var open by remember { mutableStateOf(false) }
    OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth().height(48.dp)) {
        Text("$label: " + (value?.let { formatDay(it.toString()) + " " + it.year } ?: "elegir"))
    }
    if (open) {
        val pickerState = rememberDatePickerState(initialSelectedDateMillis = value?.toUtcMillis())
        DatePickerDialog(
            onDismissRequest = { open = false },
            confirmButton = {
                TextButton(onClick = {
                    pickerState.selectedDateMillis?.let { onChange(it.toLocalDate()) }
                    open = false
                }) { Text("Listo") }
            },
            dismissButton = { TextButton(onClick = { open = false }) { Text("Cancelar") } },
        ) {
            DatePicker(state = pickerState)
        }
    }
}

@Composable
private fun InvestmentDialog(inv: Investment, today: LocalDate, onDismiss: () -> Unit, onSave: (Investment) -> Unit) {
    val isNew = inv.id.isEmpty()
    var type by remember { mutableStateOf(inv.type) }
    var name by remember { mutableStateOf(inv.name) }
    var institution by remember { mutableStateOf(inv.institution.orEmpty()) }
    var amount by remember { mutableStateOf(if (inv.balance > 0) inv.balance.toString() else "") }
    var rate by remember { mutableStateOf(inv.rateEA?.let { formatPercent(it).removeSuffix(" %") }.orEmpty()) }
    var start by remember { mutableStateOf(LocalDate.parse(inv.startDate)) }
    var maturity by remember { mutableStateOf(inv.maturityDate?.let { LocalDate.parse(it) }) }
    var confirmDelete by remember { mutableStateOf(false) }

    val balance = amount.toLongOrNull() ?: 0
    val maturityOk = type == InvestmentType.CAJITA || (maturity != null && maturity!!.isAfter(start))
    fun current(archived: Boolean = inv.archived) = inv.copy(
        name = name.trim(),
        institution = institution.trim().ifEmpty { null },
        type = type,
        balance = balance,
        rateEA = parsePercent(rate),
        startDate = start.toString(),
        maturityDate = if (type == InvestmentType.CDT) maturity?.toString() else null,
        archived = archived,
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (isNew) "Nueva inversión" else "Editar ${inv.name}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (isNew) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = type == InvestmentType.CAJITA, onClick = { type = InvestmentType.CAJITA }, label = { Text("Cajita") })
                        FilterChip(selected = type == InvestmentType.CDT, onClick = { type = InvestmentType.CDT }, label = { Text("CDT") })
                    }
                    Text(
                        if (type == InvestmentType.CAJITA) "Disponible siempre: puedes sacar el dinero cuando quieras."
                        else "Bloqueado: el dinero vuelve a estar disponible en la fecha de vencimiento.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(30) },
                    label = { Text(if (type == InvestmentType.CAJITA) "Nombre (ej.: Cajita viaje)" else "Nombre (ej.: CDT 180 días)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = institution,
                    onValueChange = { institution = it.take(30) },
                    label = { Text("Entidad (ej.: Nu, Bancolombia)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                MoneyField(if (isNew) "Monto" else "Saldo actual", amount, { amount = it })
                if (isNew) {
                    Text(
                        "El monto se anota como un movimiento desde tu cuenta. No cuenta como gasto.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                OutlinedTextField(
                    value = rate,
                    onValueChange = { rate = it.filter { ch -> ch.isDigit() || ch == ',' || ch == '.' }.take(6) },
                    label = { Text("Rendimiento EA (%)") },
                    supportingText = { Text("Ej.: 10,5. Déjalo vacío si no lo sabes.") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (type == InvestmentType.CDT) {
                    DateField("Apertura", start) { start = it }
                    Text("Plazo", style = MaterialTheme.typography.labelLarge)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(listOf(30L, 60L, 90L, 180L, 360L)) { days ->
                            FilterChip(
                                selected = maturity == start.plusDays(days),
                                onClick = { maturity = start.plusDays(days) },
                                label = { Text("$days días") },
                            )
                        }
                    }
                    DateField("Disponible el", maturity) { maturity = it }
                    if (maturity != null && !maturityOk) {
                        Text("La fecha de vencimiento debe ser después de la apertura.", color = DeficitRed)
                    }
                }
                if (!isNew) {
                    TextButton(onClick = { confirmDelete = true }) { Text("Eliminar inversión", color = DeficitRed) }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onSave(current()) },
                enabled = name.isNotBlank() && maturityOk && (!isNew || balance > 0),
            ) { Text("Guardar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("¿Eliminar ${inv.name}?") },
            text = {
                Text(
                    if (inv.balance > 0) "Todavía tiene ${Money.format(inv.balance)}. Primero muévelo a tu cuenta con \"Mover\" y luego elimínala."
                    else "Deja de aparecer en tus inversiones. Sus movimientos se conservan.",
                )
            },
            confirmButton = {
                if (inv.balance == 0L) {
                    TextButton(onClick = { confirmDelete = false; onSave(current(archived = true)) }) {
                        Text("Eliminar", color = DeficitRed)
                    }
                } else {
                    TextButton(onClick = { confirmDelete = false }) { Text("Entendido") }
                }
            },
            dismissButton = if (inv.balance == 0L) {
                { TextButton(onClick = { confirmDelete = false }) { Text("Cancelar") } }
            } else {
                null
            },
        )
    }
}

@Composable
private fun TransferDialog(
    state: AppUiState,
    initialFrom: String?,
    onDismiss: () -> Unit,
    onConfirm: (String?, String?, Long, String?, String?) -> Unit,
) {
    // "" = tu cuenta, para distinguirlo de "sin elegir".
    val options = listOf("" to "Tu cuenta") + state.activeInvestments.map { it.id to it.name }
    var from by remember { mutableStateOf(initialFrom ?: "") }
    var to by remember { mutableStateOf(if (initialFrom == null) state.activeInvestments.firstOrNull()?.id ?: "" else "") }
    var amount by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var accountId by remember { mutableStateOf(state.ledger.moneyAccounts.firstOrNull()?.id) }

    fun inv(id: String) = state.activeInvestments.firstOrNull { it.id == id }
    val value = amount.toLongOrNull() ?: 0
    val error = InvestmentCalculator.validateTransfer(inv(from), inv(to), value, state.today)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Mover saldo") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Desde", style = MaterialTheme.typography.labelLarge)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(options, key = { "f" + it.first }) { (id, label) ->
                        FilterChip(selected = from == id, onClick = { from = id }, label = { Text(label) })
                    }
                }
                Text("Hacia", style = MaterialTheme.typography.labelLarge)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(options, key = { "t" + it.first }) { (id, label) ->
                        FilterChip(selected = to == id, onClick = { to = id }, label = { Text(label) })
                    }
                }
                if (state.ledger.ready && (from.isEmpty() || to.isEmpty())) {
                    Text(if (from.isEmpty()) "¿De cuál de tus cuentas sale?" else "¿A cuál de tus cuentas llega?", style = MaterialTheme.typography.labelLarge)
                    AccountChips(state.ledger, accountId) { accountId = it }
                }
                MoneyField("Monto", amount, { amount = it })
                inv(from)?.let { f ->
                    TextButton(onClick = { amount = f.balance.toString() }) { Text("Usar todo (${Money.format(f.balance)})") }
                }
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it.take(60) },
                    label = { Text("Nota (opcional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (error != null && value > 0) Text(error, color = DeficitRed)
                Text("No cuenta como gasto ni como ingreso.", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(from.ifEmpty { null }, to.ifEmpty { null }, value, note.trim().ifEmpty { null }, accountId) },
                enabled = error == null,
            ) { Text("Mover") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

@Composable
private fun AdjustDialog(inv: Investment, onDismiss: () -> Unit, onSave: (Long) -> Unit) {
    var amount by remember { mutableStateOf("") }
    val value = amount.toLongOrNull()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Ajustar ${inv.name}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "La app suma el rendimiento cada día. Si tu banco muestra un saldo un poco distinto " +
                        "(por redondeo o porque cambió la tasa), escríbelo aquí y la app se iguala.",
                )
                Text("Saldo en la app: ${Money.format(inv.balance)}", style = MaterialTheme.typography.labelLarge)
                MoneyField("Saldo que muestra tu banco", amount, { amount = it })
                if (value != null) {
                    val diff = value - inv.balance
                    Text("Diferencia: " + (if (diff > 0) "+" else "") + Money.format(diff), style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(value ?: inv.balance) }, enabled = value != null) { Text("Ajustar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}
