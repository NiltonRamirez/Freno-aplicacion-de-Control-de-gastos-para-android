package co.freno.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import co.freno.app.ui.theme.DeficitRed
import co.freno.app.ui.theme.LifeGreen
import co.freno.app.ui.theme.LifeGrey
import co.freno.app.ui.theme.LifeYellow
import co.freno.app.ui.LedgerUi
import co.freno.core.AccountKind
import co.freno.core.BudgetCalculator
import co.freno.core.Category
import co.freno.core.LifeLevel
import co.freno.core.Money
import co.freno.core.MonthBudget
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

private val dayFormat = DateTimeFormatter.ofPattern("d MMM", Locale.forLanguageTag("es-CO"))
private val monthFormat = DateTimeFormatter.ofPattern("MMMM", Locale.forLanguageTag("es-CO"))

fun formatDay(isoDate: String): String = LocalDate.parse(isoDate).format(dayFormat)
fun formatMonth(date: LocalDate): String = date.format(monthFormat)

/** Deja solo dígitos (máx. 11) para montos en pesos. */
fun digitsOnly(text: String): String = text.filter { it.isDigit() }.take(11).trimStart('0')

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold,
        modifier = modifier.padding(top = 8.dp),
    )
}

/** Campo de pesos enteros. [value] son solo dígitos. */
@Composable
fun MoneyField(label: String, value: String, onValueChange: (String) -> Unit, modifier: Modifier = Modifier) {
    OutlinedTextField(
        value = value,
        onValueChange = { onValueChange(digitsOnly(it)) },
        label = { Text(label) },
        prefix = { Text("$ ") },
        supportingText = { Text(Money.format(value.toLongOrNull() ?: 0)) },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        singleLine = true,
        modifier = modifier.fillMaxWidth(),
    )
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
fun CategoryChips(categories: List<Category>, selectedId: String?, onSelect: (String) -> Unit) {
    // Cuadrícula que se ajusta en varias filas: sin deslizamiento lateral.
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        categories.forEach { c ->
            FilterChip(
                selected = c.id == selectedId,
                onClick = { onSelect(c.id) },
                label = { Text("${c.icon} ${c.name}") },
                modifier = Modifier.height(44.dp),
            )
        }
    }
}

/**
 * Elegir una de tus cuentas (bancos, billeteras, efectivo…) con su saldo. Si todavía no hay cuentas,
 * no muestra nada y la app usa la cuenta por defecto.
 */
@Composable
@OptIn(ExperimentalLayoutApi::class)
fun AccountChips(ledger: LedgerUi, selectedId: String?, onSelect: (String) -> Unit) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        ledger.moneyAccounts.forEach { a ->
            FilterChip(
                selected = a.id == selectedId,
                onClick = { onSelect(a.id) },
                label = { Text("${accountIcon(a.kind)} ${a.name} · ${Money.format(ledger.balance(a.id))}") },
                modifier = Modifier.height(44.dp),
            )
        }
    }
}

fun accountIcon(kind: AccountKind): String = when (kind) {
    AccountKind.EFECTIVO -> "💵"
    AccountKind.BILLETERA -> "📱"
    AccountKind.INVERSION -> "🐷"
    AccountKind.TARJETA, AccountKind.CREDITO -> "💳"
    else -> "🏦"
}

/** Teclado numérico grande para escribir el monto sin abrir el teclado del sistema. */
@Composable
fun AmountKeypad(value: String, onValueChange: (String) -> Unit) {
    val rows = listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9"), listOf("000", "0", "⌫"))
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        rows.forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                row.forEach { key ->
                    FilledTonalButton(
                        onClick = {
                            val next = if (key == "⌫") value.dropLast(1) else value + key
                            onValueChange(digitsOnly(next))
                        },
                        modifier = Modifier.weight(1f).height(56.dp),
                    ) {
                        Text(key, style = MaterialTheme.typography.titleLarge)
                    }
                }
            }
        }
    }
}

/** Barra de vida del día (PLAN.md, sección 5.2). */
@Composable
fun LifeBar(budget: MonthBudget, modifier: Modifier = Modifier) {
    val level = BudgetCalculator.lifeLevel(budget)
    val color = when (level) {
        LifeLevel.VERDE -> LifeGreen
        LifeLevel.AMARILLO -> LifeYellow
        LifeLevel.ROJO -> DeficitRed
        LifeLevel.EN_ROJO -> LifeGrey
    }
    val progress = if (budget.dailyBudget <= 0 || budget.lifeToday <= 0) 0f
    else (budget.lifeToday.toFloat() / budget.dailyBudget).coerceIn(0f, 1f)
    LinearProgressIndicator(
        progress = { progress },
        modifier = modifier.fillMaxWidth().height(14.dp),
        color = color,
    )
}
