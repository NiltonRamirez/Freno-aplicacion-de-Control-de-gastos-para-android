package co.freno.app.ui.accounts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import co.freno.app.ui.AppUiState
import co.freno.app.ui.components.AccountChips
import co.freno.app.ui.components.MoneyField
import co.freno.app.ui.components.accountIcon
import co.freno.app.ui.components.formatMonth
import co.freno.app.ui.theme.DeficitRed
import co.freno.core.AccountKind
import co.freno.core.Ledger
import co.freno.core.Money
import co.freno.core.RecurringIncome

/** Aviso en Inicio cuando ya pasó el día del salario y no se ha registrado. */
@Composable
fun SalaryBanner(state: AppUiState, income: RecurringIncome, onRegister: (id: String, amount: Long) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                "¿Ya llegó tu ${income.name.lowercase()} de ${formatMonth(state.today)}?",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                "Llega a ${state.ledger.name(income.toAccountId)} el día ${income.day}. " +
                    "Confirma el valor real antes de registrarlo.",
                style = MaterialTheme.typography.bodyMedium,
            )
            OutlinedButton(onClick = { open = true }) { Text("Registrar ${Money.format(income.baseAmount)}") }
        }
    }
    if (open) {
        var amount by remember { mutableStateOf(income.baseAmount.toString()) }
        val value = amount.toLongOrNull() ?: 0
        AlertDialog(
            onDismissRequest = { open = false },
            title = { Text(income.name) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("El valor base es ${Money.format(income.baseAmount)}. Si este mes llegó otro valor, cámbialo.")
                    MoneyField("Valor que llegó", amount, { amount = it })
                }
            },
            confirmButton = {
                TextButton(onClick = { open = false; onRegister(income.id, value) }, enabled = value > 0) { Text("Registrar") }
            },
            dismissButton = { TextButton(onClick = { open = false }) { Text("Todavía no") } },
        )
    }
}

/** Tus cuentas con su saldo, lo que tienes en total y tu patrimonio neto. */
@Composable
fun AccountsCard(
    state: AppUiState,
    onAddAccount: (name: String, kind: AccountKind, openingBalance: Long, chargesGmf: Boolean) -> Unit,
    onMoveMoney: (fromId: String, toId: String, amount: Long, note: String?) -> Unit,
) {
    val ledger = state.ledger
    if (!ledger.ready) return
    var adding by remember { mutableStateOf(false) }
    var moving by remember { mutableStateOf(false) }
    val accounts = ledger.moneyAccounts
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Tus cuentas", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            accounts.forEach { a ->
                val balance = ledger.balance(a.id)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "${accountIcon(a.kind)} ${a.name}" + if (a.chargesGmf) " · 4x1000" else "",
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        Money.format(balance),
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = if (balance < 0) DeficitRed else MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
            Row(Modifier.fillMaxWidth()) {
                Text("Disponible", style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
                Text(Money.format(accounts.sumOf { ledger.balance(it.id) }), style = MaterialTheme.typography.labelLarge)
            }
            Row(Modifier.fillMaxWidth()) {
                Text("Patrimonio neto (tienes − debes)", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                Text(
                    Money.format(ledger.netWorth),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (ledger.netWorth < 0) DeficitRed else MaterialTheme.colorScheme.onSurface,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { moving = true }, enabled = accounts.size >= 2) { Text("Mover plata") }
                TextButton(onClick = { adding = true }) { Text("Agregar cuenta") }
            }
        }
    }
    if (adding) AddAccountDialog(onDismiss = { adding = false }) { name, kind, balance, gmf ->
        adding = false
        onAddAccount(name, kind, balance, gmf)
    }
    if (moving) MoveMoneyDialog(state, onDismiss = { moving = false }) { from, to, amount, note ->
        moving = false
        onMoveMoney(from, to, amount, note)
    }
}

@Composable
private fun AddAccountDialog(onDismiss: () -> Unit, onSave: (String, AccountKind, Long, Boolean) -> Unit) {
    var name by remember { mutableStateOf("") }
    var kind by remember { mutableStateOf(AccountKind.BANCO) }
    var balance by remember { mutableStateOf("") }
    var gmf by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Agregar cuenta") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(30) },
                    label = { Text("Nombre (ej.: Daviplata)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(AccountKind.BANCO to "Banco", AccountKind.BILLETERA to "Billetera", AccountKind.EFECTIVO to "Efectivo")
                        .forEach { (k, label) ->
                            FilterChip(selected = kind == k, onClick = { kind = k }, label = { Text(label) })
                        }
                }
                MoneyField("Saldo de hoy", balance, { balance = it })
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Cobra 4x1000", modifier = Modifier.weight(1f))
                    Switch(checked = gmf, onCheckedChange = { gmf = it })
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onSave(name.trim(), kind, balance.toLongOrNull() ?: 0, gmf) },
                enabled = name.isNotBlank(),
            ) { Text("Guardar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

@Composable
private fun MoveMoneyDialog(state: AppUiState, onDismiss: () -> Unit, onConfirm: (String, String, Long, String?) -> Unit) {
    val ledger = state.ledger
    val accounts = ledger.moneyAccounts
    var from by remember { mutableStateOf(accounts.firstOrNull()?.id) }
    var to by remember { mutableStateOf(accounts.getOrNull(1)?.id) }
    var amount by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    val value = amount.toLongOrNull() ?: 0
    val source = accounts.firstOrNull { it.id == from }
    val tax = if (source?.chargesGmf == true) Ledger.gmf(value) else 0L
    val valid = from != null && to != null && from != to && value > 0
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Mover plata") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Sale de", style = MaterialTheme.typography.labelLarge)
                AccountChips(ledger, from) { from = it }
                Text("Llega a", style = MaterialTheme.typography.labelLarge)
                AccountChips(ledger, to) { to = it }
                MoneyField("Monto", amount, { amount = it })
                if (tax > 0) Text("${source?.name} cobra 4x1000: ${Money.format(tax)} más.", style = MaterialTheme.typography.bodySmall)
                if (from != null && from == to) Text("Elige dos cuentas distintas.", color = DeficitRed)
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it.take(60) },
                    label = { Text("Nota (opcional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text("No cuenta como gasto ni como ingreso.", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(from!!, to!!, value, note.trim().ifEmpty { null }) },
                enabled = valid,
            ) { Text("Mover") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}
