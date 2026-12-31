package co.freno.app.ui.home

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import co.freno.app.ui.AppUiState
import co.freno.app.ui.accounts.AccountsCard
import co.freno.app.ui.accounts.SalaryBanner
import co.freno.core.AccountKind
import co.freno.app.ui.components.LifeBar
import co.freno.app.ui.components.formatDay
import co.freno.app.ui.theme.DeficitRed
import co.freno.core.BudgetCalculator
import co.freno.core.InvestmentCalculator
import co.freno.core.ReportBuilder
import co.freno.core.LifeLevel
import co.freno.core.Money
import co.freno.core.MonthBudget

@Composable
fun HomeScreen(
    state: AppUiState,
    pausedReady: Int,
    onOpenMovements: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenInvestments: () -> Unit,
    /** Abre los reportes: "" = lista, "yyyy-MM" = ese reporte. */
    onOpenReports: (String) -> Unit,
    onOpenCards: () -> Unit,
    onOpenDrafts: () -> Unit,
    onRegisterIncome: (id: String, amount: Long) -> Unit,
    onAddAccount: (name: String, kind: AccountKind, openingBalance: Long, chargesGmf: Boolean) -> Unit,
    onMoveMoney: (fromId: String, toId: String, amount: Long, note: String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val budget = state.budget
    Column(
        modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("Freno", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        if (state.settings.monthlyIncome <= 0) SetupCard(onOpenSettings)
        state.ledger.pendingIncomes.forEach { SalaryBanner(state, it, onRegisterIncome) }
        if (budget.isRescueMode) RescueBanner(budget)
        val drafts = state.capture.pending.size
        if (drafts > 0) {
            Card(Modifier.fillMaxWidth().clickable(onClick = onOpenDrafts)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        if (drafts == 1) "1 movimiento del banco por revisar" else "$drafts movimientos del banco por revisar",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        "Gastos o ingresos leídos de tus avisos. Toca para aprobarlos, corregirlos o rechazarlos.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        }
        if (pausedReady > 0) {
            Card(Modifier.fillMaxWidth().clickable(onClick = onOpenMovements)) {
                Text(
                    if (pausedReady == 1) "1 compra en pausa espera tu decisión. Toca para decidir."
                    else "$pausedReady compras en pausa esperan tu decisión. Toca para decidir.",
                    modifier = Modifier.padding(16.dp),
                    style = MaterialTheme.typography.bodyLarge,
                )
            }
        }
        state.maturingSoon.forEach { cdt ->
            val days = InvestmentCalculator.daysToMaturity(cdt, state.today) ?: 0
            val net = InvestmentCalculator.cdtProjection(cdt)?.netAtMaturity
            Card(Modifier.fillMaxWidth().clickable(onClick = onOpenInvestments)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        if (days == 0L) "Tu ${cdt.name} vence hoy" else "Tu ${cdt.name} vence en $days días",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        "Disponible el ${formatDay(cdt.maturityDate!!)}" +
                            (net?.let { ". Recibirás aprox. ${Money.format(it)}." } ?: ".") +
                            " Decide si lo renuevas o a dónde lo mueves.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        }
        if (state.backupOverdue && state.settings.monthlyIncome > 0) {
            Card(Modifier.fillMaxWidth().clickable(onClick = onOpenSettings)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Haz una copia de seguridad", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        if (state.lastBackupDate == null) "Aún no tienes copia. Si borras la app o pierdes el teléfono, se pierde todo. Toca para ir a Ajustes."
                        else "Tu última copia tiene más de 14 días. Toca para ir a Ajustes.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        }
        DailyLifeCard(budget)
        AccountsCard(state, onAddAccount, onMoveMoney)
        MonthCard(budget)
        CardsCard(state, onOpenCards)
        ReportsCard(state, onOpenReports)
        if (state.avoidedThisMonth > 0) {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Text("Dinero que no gastaste este mes", style = MaterialTheme.typography.labelLarge)
                    Text(Money.format(state.avoidedThisMonth), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                }
            }
        }
        // Espacio para que el botón flotante no tape la última tarjeta.
        Spacer(Modifier.height(72.dp))
    }
}

/** Instalación nueva: todo está en cero hasta que la persona ponga sus datos o importe su copia. */
@Composable
private fun SetupCard(onOpenSettings: () -> Unit) {
    Card(
        Modifier.fillMaxWidth().clickable(onClick = onOpenSettings),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Empieza por tus datos", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(
                "Toca para poner en Ajustes tu ingreso, tus gastos fijos y tus deudas. Si ya usabas Freno, ahí mismo importas tu copia.",
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

@Composable
private fun ReportsCard(state: AppUiState, onOpenReports: (String) -> Unit) {
    val latest = state.reports.firstOrNull()
    // Reporte "nuevo": el del mes anterior, durante los primeros 7 días del mes.
    val isFresh = latest != null && latest.month == state.today.minusMonths(1).toString().take(7) && state.today.dayOfMonth <= 7
    Card(Modifier.fillMaxWidth().clickable { onOpenReports(if (isFresh) latest!!.month else "") }) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                if (isFresh) "Tu reporte de ${ReportBuilder.monthName(latest!!.month).substringBefore(" de")} está listo"
                else "Reportes mensuales",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                if (isFresh) ReportBuilder.highlights(latest!!).first()
                else "Mira cómo va este mes y los reportes de meses anteriores.",
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

@Composable
private fun CardsCard(state: AppUiState, onOpenCards: () -> Unit) {
    if (state.cards.isEmpty()) return
    val next = state.cards.map { it to state.nextStatement(it) }.minByOrNull { it.second.cut } ?: return
    Card(Modifier.fillMaxWidth().clickable(onClick = onOpenCards)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Próximos cargos de tus tarjetas", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(
                "Total estimado ${Money.format(state.cards.sumOf { state.nextStatement(it).total })}. " +
                    "El primero: ${next.first.name}, ${Money.format(next.second.total)} el corte del ${formatDay(next.second.cut.toString())}.",
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

@Composable
private fun RescueBanner(budget: MonthBudget) {
    Card(colors = CardDefaults.cardColors(containerColor = DeficitRed, contentColor = Color.White)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Modo rescate", style = MaterialTheme.typography.labelLarge)
            Text(
                "Tus compromisos superan tu ingreso en ${Money.format(budget.deficit)}",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Text("Todo gasto variable pasa por el freno.", style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun DailyLifeCard(budget: MonthBudget) {
    val level = BudgetCalculator.lifeLevel(budget)
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Vida de hoy", style = MaterialTheme.typography.labelLarge)
            if (level == LifeLevel.EN_ROJO) {
                Text("En rojo", style = MaterialTheme.typography.labelLarge, color = DeficitRed)
                Text(
                    "-" + Money.format(-budget.lifeToday),
                    style = MaterialTheme.typography.displayMedium,
                    fontWeight = FontWeight.Bold,
                    color = DeficitRed,
                )
            } else {
                Text(Money.format(budget.lifeToday), style = MaterialTheme.typography.displayMedium, fontWeight = FontWeight.Bold)
            }
            LifeBar(budget)
            Text(
                "Presupuesto de hoy ${Money.format(budget.dailyBudget)} · gastado ${Money.format(budget.spentToday)}",
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

@Composable
private fun MonthCard(budget: MonthBudget) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Este mes", style = MaterialTheme.typography.labelLarge)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Restante")
                Text(
                    Money.format(budget.remainingMonth),
                    fontWeight = FontWeight.SemiBold,
                    color = if (budget.remainingMonth < 0) DeficitRed else Color.Unspecified,
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Días que faltan")
                Text("${budget.daysRemaining}", fontWeight = FontWeight.SemiBold)
            }
            Line("Ingreso", budget.income)
            if (budget.extraIncome > 0) Line("Ingresos extra", budget.extraIncome)
            Line("Gastos fijos", -budget.fixedCommitments)
            Line("Pagos de deudas", -budget.debtPayments)
            if (budget.debtPaid > 0) {
                Text("Ya pagaste ${Money.format(budget.debtPaid)} este mes", style = MaterialTheme.typography.bodySmall)
            }
            Line("Ahorro planeado", -budget.plannedSavings)
            Line("Gastado (variable)", -budget.variableSpent)
        }
    }
}

@Composable
private fun Line(label: String, amount: Long) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        Text(Money.format(amount), style = MaterialTheme.typography.bodyMedium)
    }
}
