package co.freno.app.ui.cards

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import co.freno.app.ui.AppUiState
import co.freno.app.ui.PlatformBackHandler
import co.freno.app.ui.components.AccountChips
import co.freno.app.ui.components.MoneyField
import co.freno.app.ui.components.SectionTitle
import co.freno.app.ui.components.formatDay
import co.freno.app.ui.settings.formatPercent
import co.freno.app.ui.spend.InterestFreeSwitch
import co.freno.app.ui.theme.DeficitRed
import co.freno.core.CardCalculator
import co.freno.core.CardCharge
import co.freno.core.CardStatement
import co.freno.core.ChargeStatus
import co.freno.core.Debt
import co.freno.core.DebtPayment
import co.freno.core.Money
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import java.util.Locale

private val locale = Locale.forLanguageTag("es-CO")
private val shortDate = DateTimeFormatter.ofPattern("d MMM", locale)
private val monthYear = DateTimeFormatter.ofPattern("MMM yyyy", locale)
private val inputDate = DateTimeFormatter.ofPattern("dd/MM/uuuu").withResolverStyle(ResolverStyle.STRICT)

private fun LocalDate.short(): String = format(shortDate)
private fun LocalDate.input(): String = format(inputDate)
private fun parseInputDate(text: String): LocalDate? = runCatching { LocalDate.parse(text.trim(), inputDate) }.getOrNull()

/** Tarjetas: historial de cargos de cada una y el próximo cargo estimado. */
@Composable
fun CardsScreen(
    state: AppUiState,
    onSaveCharge: (CardCharge) -> Unit,
    onDeleteCharge: (String) -> Unit,
    onPay: (debtId: String, amount: Long, date: String, fromAccountId: String?) -> Unit,
    onDeletePayment: (String) -> Unit,
    onSaveCard: (Debt) -> Unit,
    modifier: Modifier = Modifier,
) {
    var openId by rememberSaveable { mutableStateOf<String?>(null) }
    val open = openId?.let { id -> state.cards.firstOrNull { it.id == id } }
    PlatformBackHandler(enabled = open != null) { openId = null }
    if (open != null) {
        CardDetail(state, open, onBack = { openId = null }, onSaveCharge, onDeleteCharge, onPay, onDeletePayment, onSaveCard, modifier)
        return
    }

    LazyColumn(
        modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { Text("Tarjetas", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold) }
        if (state.cards.isEmpty()) {
            item { Text("No tienes tarjetas. Agrégalas en Ajustes, Deudas.") }
            return@LazyColumn
        }
        item {
            val total = state.cards.sumOf { state.nextStatement(it).total }
            Text(
                "Próximos cargos de todas tus tarjetas: ${Money.format(total)}. Toca una para ver sus compras y cuotas.",
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        items(state.cards, key = { it.id }) { card ->
            val next = state.nextStatement(card)
            val active = state.chargesOf(card.id).count { !CardCalculator.status(it, card, state.today).finished }
            Card(Modifier.fillMaxWidth().clickable { openId = card.id }) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(card.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text("Próximo cargo estimado", style = MaterialTheme.typography.labelLarge)
                    Text(Money.format(next.total), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    Text(datesLine(card, next), style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "Saldo ${Money.format(card.balance)} · " +
                            if (active == 1) "1 compra con cuotas pendientes" else "$active compras con cuotas pendientes",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        }
    }
}

private fun datesLine(card: Debt, s: CardStatement): String =
    if (card.cutoffDay == null) "Corte: fin de mes (pon el día de corte de tu extracto)"
    else "Corte ${s.cut.short()}" + (s.due?.let { " · pagas hasta el ${it.short()}" } ?: "")

@Composable
private fun CardDetail(
    state: AppUiState,
    card: Debt,
    onBack: () -> Unit,
    onSaveCharge: (CardCharge) -> Unit,
    onDeleteCharge: (String) -> Unit,
    onPay: (debtId: String, amount: Long, date: String, fromAccountId: String?) -> Unit,
    onDeletePayment: (String) -> Unit,
    onSaveCard: (Debt) -> Unit,
    modifier: Modifier,
) {
    var editing by remember { mutableStateOf<CardCharge?>(null) }
    var paying by remember { mutableStateOf(false) }
    var editingDates by remember { mutableStateOf(false) }
    var showFinished by rememberSaveable { mutableStateOf(false) }
    var deletingPayment by remember { mutableStateOf<DebtPayment?>(null) }

    val today = state.today
    val next = state.nextStatement(card)
    val withStatus = state.chargesOf(card.id).map { it to CardCalculator.status(it, card, today) }
    val active = withStatus.filterNot { it.second.finished }.sortedByDescending { it.first.date }
    val finished = withStatus.filter { it.second.finished }.sortedByDescending { it.first.date }
    val payments = state.paymentsOf(card.id)

    LazyColumn(
        modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item { TextButton(onClick = onBack) { Text("← Tarjetas") } }
        item { Text(card.name, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold) }
        item {
            Text(
                listOfNotNull(
                    "Saldo ${Money.format(card.balance)}",
                    card.rateEM?.let { "Tasa ${formatPercent(it)} mensual" },
                ).joinToString(" · "),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (card.cutoffDay == null) "Sin día de corte" else
                        "Corta el ${card.cutoffDay}" + (card.paymentDay?.let { " · pagas el $it" } ?: ""),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { editingDates = true }) { Text("Cambiar fechas") }
            }
        }
        item { NextChargeCard(card, next) }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Button(onClick = { paying = true }, modifier = Modifier.weight(1f).height(48.dp)) { Text("Registrar pago") }
                OutlinedButton(
                    onClick = { editing = CardCharge("", card.id, "", today.toString(), 0, 1) },
                    modifier = Modifier.weight(1f).height(48.dp),
                ) {
                    Icon(Icons.Filled.Add, contentDescription = null)
                    Text(" Agregar cargo")
                }
            }
        }

        item { SectionTitle("Próximos meses") }
        item {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    CardCalculator.upcoming(card, state.cardCharges, today, 6).forEach { s ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Corte ${s.cut.short()} ${s.cut.year}")
                            Text(Money.format(s.total), fontWeight = FontWeight.SemiBold)
                        }
                    }
                    Text(
                        "Solo con las compras que ya cargaste. Las compras nuevas suben estos valores.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }

        item { SectionTitle("Compras con cuotas pendientes (${active.size})") }
        if (active.isEmpty()) {
            item { Text("No hay compras pendientes. Agrega las de tu extracto con \"Agregar cargo\".") }
        }
        items(active, key = { "a-" + it.first.id }) { (c, s) ->
            ChargeRow(c, s, onClick = { editing = c })
        }

        if (finished.isNotEmpty()) {
            item {
                TextButton(onClick = { showFinished = !showFinished }) {
                    Text(if (showFinished) "Ocultar compras pagadas" else "Ver compras pagadas (${finished.size})")
                }
            }
            if (showFinished) {
                items(finished, key = { "f-" + it.first.id }) { (c, s) -> ChargeRow(c, s, onClick = { editing = c }) }
            }
        }

        item { SectionTitle("Pagos") }
        if (payments.isEmpty()) {
            item { Text("Aún no registras pagos a esta tarjeta.") }
        }
        items(payments, key = { "p-" + it.id }) { p ->
            ListItem(
                headlineContent = { Text(Money.format(p.amount), fontWeight = FontWeight.SemiBold) },
                supportingContent = { Text("Pago del ${formatDay(p.date)}") },
                trailingContent = {
                    IconButton(onClick = { deletingPayment = p }) { Icon(Icons.Filled.Delete, contentDescription = "Borrar pago") }
                },
            )
            HorizontalDivider()
        }
    }

    editing?.let { c ->
        ChargeDialog(
            charge = c,
            card = card,
            today = today,
            onDismiss = { editing = null },
            onSave = { editing = null; onSaveCharge(it) },
            onDelete = { editing = null; onDeleteCharge(c.id) },
        )
    }
    if (paying) {
        PayDialog(
            state,
            card,
            today,
            onDismiss = { paying = false },
            onPay = { amount, date, accountId -> paying = false; onPay(card.id, amount, date, accountId) },
        )
    }
    if (editingDates) {
        DatesDialog(card, onDismiss = { editingDates = false }, onSave = { editingDates = false; onSaveCard(it) })
    }
    deletingPayment?.let { p ->
        AlertDialog(
            onDismissRequest = { deletingPayment = null },
            title = { Text("¿Borrar este pago?") },
            text = { Text("Se devuelven ${Money.format(p.amount)} al saldo de ${card.name} y deja de contar como gasto.") },
            confirmButton = {
                TextButton(onClick = { deletingPayment = null; onDeletePayment(p.id) }) { Text("Borrar", color = DeficitRed) }
            },
            dismissButton = { TextButton(onClick = { deletingPayment = null }) { Text("Cancelar") } },
        )
    }
}

@Composable
private fun NextChargeCard(card: Debt, s: CardStatement) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Próximo cargo estimado", style = MaterialTheme.typography.labelLarge)
            Text(Money.format(s.total), style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold)
            Text(datesLine(card, s), style = MaterialTheme.typography.bodyMedium)
            Line("Cuotas (capital) de ${s.lines.size} compras", s.capital)
            Line("Intereses", s.interest)
            if (s.fees > 0) Line("Cuota de manejo y seguro", s.fees)
            if (card.rateEM == null && s.lines.any { !it.charge.interestFree && it.of > 1 }) {
                Text(
                    "Falta la tasa de la tarjeta: sin ella no se calculan los intereses. Ponla en Ajustes, Deudas.",
                    style = MaterialTheme.typography.bodySmall,
                    color = DeficitRed,
                )
            }
        }
    }
}

@Composable
private fun Line(label: String, amount: Long) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Text(Money.format(amount), style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun ChargeRow(c: CardCharge, s: ChargeStatus, onClick: () -> Unit) {
    ListItem(
        modifier = Modifier.clickable(onClick = onClick),
        headlineContent = { Text(c.description.ifBlank { "Compra" }) },
        supportingContent = {
            val head = listOfNotNull(
                formatDay(c.date) + " · " + Money.format(c.amount),
                if (c.installments > 1) "${s.paidInstallments} de ${c.installments} cuotas cobradas" else "1 cuota",
                if (c.interestFree) "sin intereses" else null,
            ).joinToString(" · ")
            val tail = if (s.finished) "Pagada" else "Falta ${Money.format(s.pending)}" +
                (s.nextCut?.let { " · próxima cuota el ${it.short()}" } ?: "")
            Text("$head\n$tail")
        },
        trailingContent = {
            s.next?.let { Text(Money.format(it.total), fontWeight = FontWeight.SemiBold) }
                ?: Text("✓", color = MaterialTheme.colorScheme.outline)
        },
    )
    HorizontalDivider()
}

@Composable
private fun NumberField(label: String, value: String, onChange: (String) -> Unit, maxLength: Int, supporting: String? = null) {
    OutlinedTextField(
        value = value,
        onValueChange = { onChange(it.filter(Char::isDigit).take(maxLength)) },
        label = { Text(label) },
        supportingText = if (supporting != null) { { Text(supporting) } } else null,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun DateField(label: String, value: String, onChange: (String) -> Unit) {
    val ok = parseInputDate(value) != null
    OutlinedTextField(
        value = value,
        onValueChange = { onChange(it.filter { ch -> ch.isDigit() || ch == '/' }.take(10)) },
        label = { Text(label) },
        supportingText = { Text(if (ok) "dd/mm/aaaa" else "Escribe la fecha como dd/mm/aaaa") },
        isError = !ok,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun ChargeDialog(
    charge: CardCharge,
    card: Debt,
    today: LocalDate,
    onDismiss: () -> Unit,
    onSave: (CardCharge) -> Unit,
    onDelete: () -> Unit,
) {
    val isNew = charge.id.isEmpty()
    var description by remember { mutableStateOf(charge.description) }
    var amount by remember { mutableStateOf(if (charge.amount > 0) charge.amount.toString() else "") }
    var date by remember { mutableStateOf(LocalDate.parse(charge.date).input()) }
    var installments by remember { mutableStateOf(charge.installments.toString()) }
    var interestFree by remember { mutableStateOf(charge.interestFree) }
    var fromStatement by remember { mutableStateOf(charge.asOf != null) }
    var paid by remember { mutableStateOf(charge.paidInstallments.toString()) }
    var pending by remember { mutableStateOf(charge.pendingBalance?.toString().orEmpty()) }
    // Corte del último extracto: hoy si hoy corta, si no el del mes anterior al próximo corte.
    val lastCut = CardCalculator.cutOnOrAfter(today, card.cutoffDay).let {
        if (it == today) it else CardCalculator.cutIn(YearMonth.from(it).minusMonths(1), card.cutoffDay)
    }
    var asOf by remember { mutableStateOf((charge.asOf?.let(LocalDate::parse) ?: lastCut).input()) }
    var confirmDelete by remember { mutableStateOf(false) }

    val n = installments.toIntOrNull() ?: 0
    val parsedDate = parseInputDate(date)
    val parsedAsOf = parseInputDate(asOf)
    val result: CardCharge? = run {
        val value = amount.toLongOrNull() ?: 0
        if (value <= 0 || n !in 1..120 || parsedDate == null) return@run null
        if (fromStatement) {
            val k = paid.toIntOrNull() ?: 0
            val left = pending.toLongOrNull() ?: 0
            if (parsedAsOf == null || k !in 0 until n || left <= 0 || left > value) return@run null
            charge.copy(
                description = description.trim(), amount = value, date = parsedDate.toString(), installments = n,
                interestFree = interestFree, paidInstallments = k, pendingBalance = left, asOf = parsedAsOf.toString(),
            )
        } else {
            charge.copy(
                description = description.trim(), amount = value, date = parsedDate.toString(), installments = n,
                interestFree = interestFree, paidInstallments = 0, pendingBalance = null, asOf = null,
            )
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (isNew) "Agregar cargo a ${card.name}" else "Editar cargo") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (isNew) {
                    Text(
                        "Para una compra nueva usa \"Quiero gastar\" con esta tarjeta: queda aquí y en tu presupuesto. " +
                            "Aquí cargas lo que ya está en tu extracto o lo que no pasó por Freno.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                if (charge.expenseId != null) {
                    Text("Viene de un gasto que registraste. Si lo cambias aquí, el gasto también cambia.", style = MaterialTheme.typography.bodySmall)
                }
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it.take(40) },
                    label = { Text("Descripción (ej.: Amazon, avance)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                MoneyField("Valor de la compra", amount, { amount = it })
                DateField("Fecha de la compra", date) { date = it }
                NumberField("Número de cuotas", installments, { installments = it }, 3)
                InterestFreeSwitch(interestFree) { interestFree = it }
                if (charge.expenseId == null) {
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("Ya va en cuotas", style = MaterialTheme.typography.bodyLarge)
                            Text("La copio de mi extracto: ya está dentro del saldo", style = MaterialTheme.typography.bodySmall)
                        }
                        Switch(checked = fromStatement, onCheckedChange = { fromStatement = it })
                    }
                }
                if (fromStatement) {
                    NumberField("Cuotas ya cobradas", paid, { paid = it }, 3, "La que dice el extracto, ej.: 5 de 12 → 5")
                    MoneyField("Saldo pendiente según el extracto", pending, { pending = it })
                    DateField("Fecha de corte de ese extracto", asOf) { asOf = it }
                }
                result?.let { r ->
                    CardCalculator.schedule(r, card.rateEM).firstOrNull()?.let { first ->
                        val cut = CardCalculator.firstCut(r, card.cutoffDay)
                        Text(
                            "Siguiente cuota (${first.number} de ${first.of}) ≈ ${Money.format(first.total)} en el corte del ${cut.short()}" +
                                if (first.interest > 0) ", con ${Money.format(first.interest)} de intereses." else ".",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
                if (!isNew) {
                    TextButton(onClick = { confirmDelete = true }) { Text("Quitar del historial", color = DeficitRed) }
                }
            }
        },
        confirmButton = { TextButton(onClick = { result?.let(onSave) }, enabled = result != null) { Text("Guardar") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("¿Quitar este cargo?") },
            text = {
                Text(
                    "Deja de contar en el próximo cargo." +
                        (if (charge.asOf == null) " Se descuentan ${Money.format(charge.amount)} del saldo de la tarjeta." else "") +
                        (if (charge.expenseId != null) " El gasto se conserva en Movimientos." else ""),
                )
            },
            confirmButton = { TextButton(onClick = { confirmDelete = false; onDelete() }) { Text("Quitar", color = DeficitRed) } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancelar") } },
        )
    }
}

@Composable
private fun PayDialog(state: AppUiState, card: Debt, today: LocalDate, onDismiss: () -> Unit, onPay: (Long, String, String?) -> Unit) {
    var amount by remember { mutableStateOf("") }
    var accountId by remember { mutableStateOf(state.ledger.moneyAccounts.firstOrNull()?.id) }
    var date by remember { mutableStateOf(today.input()) }
    val planned = card.monthlyPayment + card.monthlyFees
    val parsed = parseInputDate(date)
    val value = amount.toLongOrNull() ?: 0
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Pago a ${card.name}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Baja el saldo de la tarjeta y cuenta como gasto del mes en Pagos de deudas.", style = MaterialTheme.typography.bodySmall)
                MoneyField("Valor que pagaste", amount, { amount = it })
                if (planned > 0) {
                    FilterChip(
                        selected = value == planned,
                        onClick = { amount = planned.toString() },
                        label = { Text("Cuota planeada ${Money.format(planned)}") },
                    )
                }
                DateField("Fecha del pago", date) { date = it }
                if (state.ledger.ready) {
                    Text("¿De qué cuenta sale?", style = MaterialTheme.typography.labelLarge)
                    AccountChips(state.ledger, accountId) { accountId = it }
                }
                if (value > card.balance) {
                    Text(
                        "Es más que el saldo (${Money.format(card.balance)}). El saldo queda en 0.",
                        style = MaterialTheme.typography.bodySmall,
                        color = DeficitRed,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onPay(value, parsed!!.toString(), accountId) }, enabled = value > 0 && parsed != null) { Text("Registrar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

@Composable
private fun DatesDialog(card: Debt, onDismiss: () -> Unit, onSave: (Debt) -> Unit) {
    var cut by remember { mutableStateOf(card.cutoffDay?.toString().orEmpty()) }
    var pay by remember { mutableStateOf(card.paymentDay?.toString().orEmpty()) }
    val cutDay = cut.toIntOrNull()
    val payDay = pay.toIntOrNull()
    val valid = (cut.isEmpty() || (cutDay ?: 0) in 1..31) && (pay.isEmpty() || (payDay ?: 0) in 1..31)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Fechas de ${card.name}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Están en tu extracto: fecha de corte y fecha límite de pago.", style = MaterialTheme.typography.bodySmall)
                NumberField("Día de corte (1 a 31)", cut, { cut = it }, 2)
                NumberField("Día límite de pago (1 a 31)", pay, { pay = it }, 2)
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(card.copy(cutoffDay = cutDay, paymentDay = payDay)) }, enabled = valid) { Text("Guardar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}
