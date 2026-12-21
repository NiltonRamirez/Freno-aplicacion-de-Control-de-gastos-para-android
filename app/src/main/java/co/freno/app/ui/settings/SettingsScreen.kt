package co.freno.app.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import co.freno.app.ui.AppUiState
import co.freno.app.ui.UserSettings
import co.freno.app.ui.capture.CaptureSettingsCard
import co.freno.core.CaptureSourceConfig
import co.freno.app.ui.components.MoneyField
import co.freno.app.ui.components.SectionTitle
import co.freno.app.ui.components.formatDay
import co.freno.app.ui.theme.DeficitRed
import co.freno.core.Category
import co.freno.core.CategoryKind
import co.freno.core.Debt
import co.freno.core.DebtKind
import co.freno.core.Money
import java.util.Locale

/** Ajustes: ingreso, gastos fijos / categorías y deudas (PLAN.md, sección 7.8). */
@Composable
fun SettingsScreen(
    state: AppUiState,
    onSaveSettings: (UserSettings) -> Unit,
    onSaveCategory: (Category) -> Unit,
    onSaveDebt: (Debt) -> Unit,
    onExport: () -> Unit,
    onImport: () -> Unit,
    onSaveCaptureSource: (CaptureSourceConfig) -> Unit,
    onLinkCard: (last4: String, debtId: String?) -> Unit,
    onOpenPersons: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    var editingCategory by remember { mutableStateOf<Category?>(null) }
    var editingDebt by remember { mutableStateOf<Debt?>(null) }

    LazyColumn(
        modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item { Text("Ajustes", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold) }
        item { Text("Cada cambio recalcula tu presupuesto al instante.", style = MaterialTheme.typography.bodyMedium) }

        item { SectionTitle("Copia de seguridad") }
        item { BackupCard(state.lastBackupDate, onExport, onImport) }

        item { SectionTitle("Personas a cargo") }
        item {
            androidx.compose.material3.Card(Modifier.fillMaxWidth()) {
                androidx.compose.foundation.layout.Column(Modifier.padding(16.dp), verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
                    val names = state.persons.filterNot { it.archived }.joinToString(", ") { it.name }
                    Text(
                        if (names.isEmpty()) "Instala Freno Satélite en el celular de tu mamá (o de otra persona a tu cargo) y sus gastos llegan solos a tu Freno."
                        else "Gastos que llegan de Freno Satélite: $names.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    androidx.compose.material3.FilledTonalButton(onClick = onOpenPersons, modifier = Modifier.fillMaxWidth()) {
                        Text(if (names.isEmpty()) "Configurar Freno Satélite" else "Ver personas a cargo")
                    }
                }
            }
        }

        item { SectionTitle("Gastos desde avisos del banco") }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                CaptureSettingsCard(state, onSaveCaptureSource, onLinkCard)
            }
        }

        item { SectionTitle("Ingreso") }
        item { IncomeCard(state.settings, onSaveSettings) }

        item { SectionTitle("Gastos fijos y categorías") }
        item {
            Text(
                "Los fijos se descuentan cada mes. Los variables se gastan del presupuesto diario.",
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        items(state.activeCategories, key = { "c-" + it.id }) { c ->
            ListItem(
                modifier = Modifier.clickable { editingCategory = c },
                headlineContent = { Text("${c.icon} ${c.name}") },
                supportingContent = {
                    Text(if (c.kind == CategoryKind.FIJO) "Fijo · ${Money.format(c.monthlyBudget)} al mes" else "Variable")
                },
                trailingContent = { Text("Editar") },
            )
            HorizontalDivider()
        }
        item {
            FilledTonalButton(
                onClick = { editingCategory = Category("", "", "🧾", CategoryKind.FIJO, 0) },
                modifier = Modifier.fillMaxWidth().height(48.dp),
            ) {
                Icon(Icons.Filled.Add, contentDescription = null)
                Text("  Agregar gasto o categoría")
            }
        }

        item { SectionTitle("Deudas") }
        if (state.activeDebts.isEmpty()) {
            item { Text("No tienes deudas registradas.", style = MaterialTheme.typography.bodyMedium) }
        }
        items(state.activeDebts, key = { "d-" + it.id }) { d ->
            ListItem(
                modifier = Modifier.clickable { editingDebt = d },
                headlineContent = { Text(d.name) },
                supportingContent = {
                    val rate = d.rateEM?.let { formatPercent(it) + " mensual" }
                        ?: if (d.kind == DebtKind.TARJETA) "Tasa: agrega la de tu extracto" else null
                    Text(
                        listOfNotNull(
                            "Saldo ${Money.format(d.balance)}",
                            "Pago ${Money.format(d.monthlyPayment)}" +
                                if (d.monthlyFees > 0) " + cargos ${Money.format(d.monthlyFees)}" else "",
                            rate,
                        ).joinToString("\n"),
                    )
                },
                trailingContent = { Text("Editar") },
            )
            HorizontalDivider()
        }
        item {
            FilledTonalButton(
                onClick = { editingDebt = Debt("", "", DebtKind.TARJETA, 0, 0, 0, 0) },
                modifier = Modifier.fillMaxWidth().height(48.dp),
            ) {
                Icon(Icons.Filled.Add, contentDescription = null)
                Text("  Agregar tarjeta o crédito")
            }
        }
    }

    editingCategory?.let { c ->
        CategoryDialog(c, onDismiss = { editingCategory = null }, onSave = { editingCategory = null; onSaveCategory(it) })
    }
    editingDebt?.let { d ->
        DebtDialog(d, onDismiss = { editingDebt = null }, onSave = { editingDebt = null; onSaveDebt(it) })
    }
}

private val locale = Locale.forLanguageTag("es-CO")

@Composable
private fun BackupCard(lastBackup: java.time.LocalDate?, onExport: () -> Unit, onImport: () -> Unit) {
    var confirmImport by remember { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                "Tus datos solo viven en este teléfono. Guarda la copia en Drive o en tu correo para no perderlos.",
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                if (lastBackup == null) "Última copia: nunca" else "Última copia: ${formatDay(lastBackup.toString())}",
                style = MaterialTheme.typography.labelLarge,
            )
            Button(onClick = onExport, modifier = Modifier.fillMaxWidth().height(48.dp)) { Text("Exportar copia") }
            OutlinedButton(onClick = { confirmImport = true }, modifier = Modifier.fillMaxWidth().height(48.dp)) {
                Text("Importar copia")
            }
        }
    }
    if (confirmImport) {
        AlertDialog(
            onDismissRequest = { confirmImport = false },
            title = { Text("Importar copia") },
            text = { Text("Vas a elegir un archivo de copia. Antes de reemplazar nada te mostraré lo que contiene para que confirmes.") },
            confirmButton = { TextButton(onClick = { confirmImport = false; onImport() }) { Text("Elegir archivo") } },
            dismissButton = { TextButton(onClick = { confirmImport = false }) { Text("Cancelar") } },
        )
    }
}

/** 0.0215 → "2,15 %". */
fun formatPercent(rate: Double): String =
    String.format(locale, "%.2f", rate * 100).trimEnd('0').trimEnd(',') + " %"

/** "2,15" → 0.0215. Vacío o inválido → null. */
fun parsePercent(text: String): Double? =
    text.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it >= 0 }?.let { it / 100 }

@Composable
private fun IncomeCard(settings: UserSettings, onSave: (UserSettings) -> Unit) {
    var income by remember(settings) { mutableStateOf(settings.monthlyIncome.toString()) }
    var hours by remember(settings) { mutableStateOf(settings.hoursWorkedPerMonth.toString()) }
    val newSettings = UserSettings(income.toLongOrNull() ?: 0, hours.toIntOrNull() ?: 0)
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            MoneyField("Ingreso neto mensual", income, { income = it })
            OutlinedTextField(
                value = hours,
                onValueChange = { hours = it.filter(Char::isDigit).take(3) },
                label = { Text("Horas trabajadas al mes") },
                supportingText = { Text("Para calcular \"esto cuesta X horas de tu trabajo\"") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Button(
                onClick = { onSave(newSettings) },
                enabled = newSettings != settings && newSettings.monthlyIncome > 0 && newSettings.hoursWorkedPerMonth > 0,
                modifier = Modifier.fillMaxWidth().height(48.dp),
            ) { Text("Guardar ingreso") }
        }
    }
}

@Composable
private fun CategoryDialog(category: Category, onDismiss: () -> Unit, onSave: (Category) -> Unit) {
    val isNew = category.id.isEmpty()
    var name by remember { mutableStateOf(category.name) }
    var icon by remember { mutableStateOf(category.icon) }
    var kind by remember { mutableStateOf(category.kind) }
    var budget by remember { mutableStateOf(if (category.monthlyBudget > 0) category.monthlyBudget.toString() else "") }
    var confirmArchive by remember { mutableStateOf(false) }

    fun current(archived: Boolean = category.archived) = category.copy(
        name = name.trim(),
        icon = icon.trim().ifEmpty { "🧾" },
        kind = kind,
        monthlyBudget = if (kind == CategoryKind.FIJO) budget.toLongOrNull() ?: 0 else 0,
        archived = archived,
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (isNew) "Nuevo gasto o categoría" else "Editar ${category.name}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(30) },
                    label = { Text("Nombre (ej.: Internet, Servicios)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = icon,
                    onValueChange = { icon = it.take(4) },
                    label = { Text("Emoji") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = kind == CategoryKind.FIJO, onClick = { kind = CategoryKind.FIJO }, label = { Text("Fijo mensual") })
                    FilterChip(selected = kind == CategoryKind.VARIABLE, onClick = { kind = CategoryKind.VARIABLE }, label = { Text("Variable") })
                }
                if (kind == CategoryKind.FIJO) MoneyField("Monto al mes", budget, { budget = it })
                if (!isNew) {
                    TextButton(onClick = { confirmArchive = true }) { Text("Quitar de mis gastos", color = DeficitRed) }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(current()) }, enabled = name.isNotBlank()) { Text("Guardar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )

    if (confirmArchive) {
        AlertDialog(
            onDismissRequest = { confirmArchive = false },
            title = { Text("¿Quitar ${category.name}?") },
            text = { Text("Deja de contar en el presupuesto. Los gastos ya registrados se conservan.") },
            confirmButton = {
                TextButton(onClick = { confirmArchive = false; onSave(current(archived = true)) }) { Text("Quitar", color = DeficitRed) }
            },
            dismissButton = { TextButton(onClick = { confirmArchive = false }) { Text("Cancelar") } },
        )
    }
}

@Composable
private fun DebtDialog(debt: Debt, onDismiss: () -> Unit, onSave: (Debt) -> Unit) {
    val isNew = debt.id.isEmpty()
    var name by remember { mutableStateOf(debt.name) }
    var kind by remember { mutableStateOf(debt.kind) }
    var balance by remember { mutableStateOf(if (debt.balance > 0) debt.balance.toString() else "") }
    var payment by remember { mutableStateOf(if (debt.monthlyPayment > 0) debt.monthlyPayment.toString() else "") }
    var fees by remember { mutableStateOf(if (debt.monthlyFees > 0) debt.monthlyFees.toString() else "") }
    var rate by remember { mutableStateOf(debt.rateEM?.let { formatPercent(it).removeSuffix(" %") }.orEmpty()) }
    var cutoff by remember { mutableStateOf(debt.cutoffDay?.toString().orEmpty()) }
    var payDay by remember { mutableStateOf(debt.paymentDay?.toString().orEmpty()) }
    var confirmDelete by remember { mutableStateOf(false) }

    fun current(archived: Boolean = debt.archived) = debt.copy(
        name = name.trim(),
        kind = kind,
        balance = balance.toLongOrNull() ?: 0,
        monthlyPayment = payment.toLongOrNull() ?: 0,
        monthlyFees = fees.toLongOrNull() ?: 0,
        rateEM = if (kind == DebtKind.TARJETA) parsePercent(rate) else debt.rateEM,
        cutoffDay = cutoff.toIntOrNull()?.takeIf { it in 1..31 },
        paymentDay = payDay.toIntOrNull()?.takeIf { it in 1..31 },
        archived = archived,
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (isNew) "Nueva tarjeta o crédito" else "Editar ${debt.name}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (isNew) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it.take(30) },
                        label = { Text("Nombre (ej.: Visa Banco X)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = kind == DebtKind.TARJETA, onClick = { kind = DebtKind.TARJETA }, label = { Text("Tarjeta") })
                        FilterChip(selected = kind == DebtKind.CREDITO, onClick = { kind = DebtKind.CREDITO }, label = { Text("Crédito") })
                    }
                }
                MoneyField("Saldo actual", balance, { balance = it })
                MoneyField("Pago mensual", payment, { payment = it })
                MoneyField("Cargos fijos (cuota de manejo, seguro)", fees, { fees = it })
                if (kind == DebtKind.TARJETA) {
                    OutlinedTextField(
                        value = rate,
                        onValueChange = { rate = it.filter { ch -> ch.isDigit() || ch == ',' || ch == '.' }.take(6) },
                        label = { Text("Tasa mensual (%)") },
                        supportingText = { Text("Cópiala de tu extracto, ej.: 2,15. Déjala vacía si no la sabes.") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = cutoff,
                            onValueChange = { cutoff = it.filter(Char::isDigit).take(2) },
                            label = { Text("Día de corte") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedTextField(
                            value = payDay,
                            onValueChange = { payDay = it.filter(Char::isDigit).take(2) },
                            label = { Text("Día de pago") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                if (!isNew) {
                    TextButton(onClick = { confirmDelete = true }) {
                        Text(if (debt.kind == DebtKind.TARJETA) "Eliminar tarjeta" else "Eliminar crédito", color = DeficitRed)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(current()) }, enabled = name.isNotBlank()) { Text("Guardar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )

    if (confirmDelete) {
        val pending = balance.toLongOrNull() ?: 0
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("¿Eliminar ${debt.name}?") },
            text = {
                Text(
                    (if (pending > 0) "Todavía tiene un saldo de ${Money.format(pending)}. " else "¡Felicitaciones por saldarla! ") +
                        "Deja de contar en tu presupuesto y ya no aparece para pagar. " +
                        "Los gastos que hiciste con ella se conservan en tu historial.",
                )
            },
            confirmButton = {
                TextButton(onClick = { confirmDelete = false; onSave(current(archived = true)) }) {
                    Text("Eliminar", color = DeficitRed)
                }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancelar") } },
        )
    }
}
