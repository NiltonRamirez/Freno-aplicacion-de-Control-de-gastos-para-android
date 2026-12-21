package co.freno.app.ui

import co.freno.app.capture.CaptureUiState
import co.freno.core.Account
import co.freno.core.AccountKind
import co.freno.core.AccountType
import co.freno.core.CardCalculator
import co.freno.core.Dashboard
import co.freno.core.JournalEntry
import co.freno.core.Ledger
import co.freno.core.RecurringIncome
import co.freno.core.Seed
import co.freno.core.CardCharge
import co.freno.core.CardStatement
import co.freno.core.Category
import co.freno.core.DebtPayment
import co.freno.core.Debt
import co.freno.core.DebtKind
import co.freno.core.CaptureSourceConfig
import co.freno.core.Expense
import co.freno.core.ExpenseDraft
import co.freno.core.ExpenseStatus
import co.freno.core.ExtraIncome
import co.freno.core.Goal
import co.freno.core.ImpactContext
import co.freno.core.Investment
import co.freno.core.InvestmentCalculator
import co.freno.core.InvestmentMovement
import co.freno.core.InvestmentSummary
import co.freno.core.MonthBudget
import co.freno.core.MonthlyReport
import co.freno.core.ReportBuilder
import co.freno.core.PaymentMethod
import java.time.LocalDate
import java.time.YearMonth

data class UserSettings(
    val monthlyIncome: Long,
    val hoursWorkedPerMonth: Int,
)

/** Cuentas unificadas: saldos calculados de todos los movimientos. */
data class LedgerUi(
    val accounts: List<Account> = emptyList(),
    /** Saldo de cada cuenta con su signo natural (en una deuda, lo que se debe). */
    val balances: Map<String, Long> = emptyMap(),
    /** Ingresos fijos (el salario) que ya debieron llegar este mes y no se han registrado. */
    val pendingIncomes: List<RecurringIncome> = emptyList(),
    /** Últimos movimientos, del más reciente al más viejo. */
    val recentEntries: List<JournalEntry> = emptyList(),
    /** Datos de la pestaña Cuentas (gráficos). Null hasta que existan las cuentas. */
    val dashboard: Dashboard? = null,
) {
    /** Bancos, billeteras y efectivo: de donde se paga y a donde llega la plata. */
    val moneyAccounts: List<Account>
        get() = accounts.filter { it.type == AccountType.ACTIVO && it.kind != AccountKind.INVERSION && !it.archived }
            .sortedWith(compareBy({ it.id != Seed.BBVA_ID }, { it.kind == AccountKind.EFECTIVO }, { it.name }))

    val ready: Boolean get() = accounts.isNotEmpty()

    fun balance(id: String): Long = balances[id] ?: 0L

    fun name(id: String?): String = accounts.firstOrNull { it.id == id }?.name ?: "BBVA Nómina"

    /** Cuentas que se pueden cuadrar con el banco: tuyas, inversiones y deudas vigentes. */
    val reconcilable: List<Account>
        get() = moneyAccounts + accounts.filter {
            !it.archived && (it.kind == AccountKind.INVERSION || it.type == AccountType.PASIVO)
        }.sortedBy { it.type }

    /** Lo que tienes menos lo que debes. */
    val netWorth: Long get() = Ledger.netWorth(accounts, balances)
}

/** Todo lo que la interfaz necesita, ya calculado. */
data class AppUiState(
    val today: LocalDate,
    val settings: UserSettings,
    /** Incluye las archivadas. */
    val categories: List<Category>,
    val debts: List<Debt>,
    val goals: List<Goal>,
    /** Gastos de este mes, en cualquier estado. */
    val monthExpenses: List<Expense>,
    /** Gastos en pausa de 24 h (de cualquier mes). */
    val pausedExpenses: List<Expense>,
    /** Ingresos extra de este mes. */
    val extraIncomes: List<ExtraIncome>,
    val investments: List<Investment> = emptyList(),
    /** Movimientos de inversión de este mes. */
    val investmentMovements: List<InvestmentMovement> = emptyList(),
    /** Reportes mensuales guardados, del más reciente al más viejo. */
    val reports: List<MonthlyReport> = emptyList(),
    val appCreatedOn: LocalDate = today,
    /** Última copia de seguridad exportada, o null si nunca se ha hecho. */
    val lastBackupDate: LocalDate? = null,
    /** Historial de cargos de todas las tarjetas. */
    val cardCharges: List<CardCharge> = emptyList(),
    /** Todos los pagos a tarjetas y créditos, del más reciente al más viejo. */
    val debtPayments: List<DebtPayment> = emptyList(),
    val ledger: LedgerUi = LedgerUi(),
    val budget: MonthBudget,
    /** Gastos leídos de los avisos del banco y su configuración. */
    val capture: CaptureUiState = CaptureUiState(),
    /** Personas a cargo (sus gastos llegan de Freno Satélite). */
    val persons: List<co.freno.core.Person> = emptyList(),
) {
    fun chargesOf(debtId: String): List<CardCharge> = cardCharges.filter { it.debtId == debtId }
    fun paymentsOf(debtId: String): List<DebtPayment> = debtPayments.filter { it.debtId == debtId }

    /** Próximo cargo estimado de la tarjeta. */
    fun nextStatement(card: Debt): CardStatement = CardCalculator.nextStatement(card, cardCharges, today)

    /** true si nunca se exportó una copia o pasaron más de 14 días (PLAN.md, sección 8). */
    val backupOverdue: Boolean
        get() = lastBackupDate == null || java.time.temporal.ChronoUnit.DAYS.between(lastBackupDate, today) > 14

    val activeCategories: List<Category> get() = categories.filterNot { it.archived }
    /** Deudas vigentes (sin las eliminadas). */
    val activeDebts: List<Debt> get() = debts.filterNot { it.archived }
    val cards: List<Debt> get() = activeDebts.filter { it.kind == DebtKind.TARJETA }

    /** Gastos que dijiste "No lo compro" o "Ya no" este mes. */
    val avoidedThisMonth: Long
        get() = monthExpenses.filter { it.status == ExpenseStatus.DESCARTADO }.sumOf { it.amount }

    val activeInvestments: List<Investment> get() = investments.filterNot { it.archived }
    val investmentSummary: InvestmentSummary get() = InvestmentCalculator.summary(investments, debts, today)
    val maturingSoon: List<Investment> get() = InvestmentCalculator.maturingSoon(investments, today)

    /** Reporte parcial del mes en curso, calculado al vuelo (no se guarda). */
    fun currentMonthReport(): MonthlyReport = ReportBuilder.build(
        month = YearMonth.from(today),
        generatedAt = today.toString(),
        partial = true,
        monthlyIncome = settings.monthlyIncome,
        categories = categories,
        debts = debts,
        goals = goals,
        expenses = monthExpenses,
        extraIncomes = extraIncomes,
        investments = investments,
        investmentMovements = investmentMovements,
        previous = reports.firstOrNull { it.month < YearMonth.from(today).toString() },
    )

    fun investmentName(id: String?): String =
        if (id == null) "Tu cuenta" else investments.firstOrNull { it.id == id }?.name ?: "Inversión"

    fun category(id: String): Category? = categories.firstOrNull { it.id == id }

    /** Con [accountId] dice la cuenta exacta ("Nequi") en vez de "Débito". */
    fun methodLabel(method: PaymentMethod, accountId: String? = null): String = when (method) {
        PaymentMethod.Efectivo -> accountId?.let { ledger.accounts.firstOrNull { a -> a.id == it }?.name } ?: "Efectivo"
        PaymentMethod.Debito -> accountId?.let { ledger.accounts.firstOrNull { a -> a.id == it }?.name } ?: "Débito"
        is PaymentMethod.Tarjeta -> {
            val name = debts.firstOrNull { it.id == method.debtId }?.name ?: "Tarjeta"
            listOfNotNull(
                name,
                if (method.installments > 1) "${method.installments} cuotas" else null,
                if (method.interestFree) "sin intereses" else null,
            ).joinToString(" · ")
        }
    }

    fun impactContext() = ImpactContext(
        budget = budget,
        hoursWorkedPerMonth = settings.hoursWorkedPerMonth,
        categories = categories,
        debts = debts,
        goals = goals,
        monthExpenses = monthExpenses,
        today = today,
    )
}

/** Acciones que la interfaz le pide a la capa de datos. */
interface FrenoActions {
    /** [accountId]: cuenta de la que sale con efectivo o débito (con tarjeta se ignora). */
    fun registerExpense(
        amount: Long,
        categoryId: String,
        method: PaymentMethod,
        note: String?,
        status: ExpenseStatus,
        accountId: String?,
    )
    fun updateExpense(expense: Expense)
    fun deleteExpense(id: String)
    /** Decide un gasto en pausa: [buy] = true lo confirma con fecha de hoy, false lo descarta. */
    fun resolvePaused(expense: Expense, buy: Boolean)
    fun addExtraIncome(amount: Long, note: String?, toAccountId: String?)
    fun deleteExtraIncome(id: String)
    fun updateSettings(settings: UserSettings)
    /** Crea (id vacío) o actualiza una categoría. */
    fun saveCategory(category: Category)
    /** Crea (id vacío) o actualiza una deuda. Eliminar = guardarla con archived = true. */
    fun saveDebt(debt: Debt)
    /** Crea (id vacío) o actualiza una inversión. Eliminar = guardarla con archived = true. */
    fun saveInvestment(investment: Investment)
    /** Mueve saldo; un id null es "tu cuenta". */
    fun transfer(fromId: String?, toId: String?, amount: Long, note: String?, accountId: String?)
    /** Iguala el saldo de una cajita al que muestra el banco. */
    fun adjustInvestmentBalance(investmentId: String, bankBalance: Long)
    /** Crea (id vacío) o actualiza un cargo del historial de una tarjeta. */
    fun saveCardCharge(charge: CardCharge)
    fun deleteCardCharge(id: String)
    /** Pago a una tarjeta o crédito: baja el saldo y cuenta como gasto del mes. */
    fun payDebt(debtId: String, amount: Long, date: String, fromAccountId: String?)
    fun deleteDebtPayment(id: String)
    /** Aprueba un borrador leído de un aviso (con los cambios de [edited], si los hay) y lo registra. */
    fun approveDraft(id: String, edited: ExpenseDraft? = null)
    fun rejectDraft(id: String)
    fun saveCaptureSource(config: CaptureSourceConfig)
    /** Asocia los 4 últimos dígitos a una tarjeta; [debtId] null quita la asociación. */
    fun linkCard(last4: String, debtId: String?)
    /** Llegó el salario (u otro ingreso fijo) con el valor real del mes. */
    fun registerRecurringIncome(id: String, amount: Long)
    fun addAccount(name: String, kind: AccountKind, openingBalance: Long, chargesGmf: Boolean)
    fun transferBetweenAccounts(fromId: String, toId: String, amount: Long, note: String?)
    /** Cuadra una cuenta con el saldo real del banco o del extracto. */
    fun reconcileAccount(accountId: String, realBalance: Long)
}

/** Estado de la copia de seguridad que muestra la interfaz. */
data class BackupUiState(
    /** Resumen de la copia leída, esperando que el usuario confirme el reemplazo. */
    val pendingImportSummary: String? = null,
    val pendingImportDate: String? = null,
    /** Mensaje corto para mostrar una vez (éxito o error). */
    val notice: String? = null,
)

interface BackupActions {
    /** Abre el selector para guardar el archivo (por ejemplo en Drive). */
    fun requestExport()
    /** Abre el selector para elegir un archivo de copia. */
    fun requestImport()
    fun confirmImport()
    fun cancelImport()
    fun noticeShown()
}
