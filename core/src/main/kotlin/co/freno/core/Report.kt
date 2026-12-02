package co.freno.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

@Serializable
data class CategoryTotal(val categoryId: String, val name: String, val icon: String, val amount: Long)

/**
 * Reporte de un mes de la vida financiera. Se guarda como foto del momento en que se generó,
 * así que no cambia si después editas tus datos.
 */
@Serializable
data class MonthlyReport(
    /** yyyy-MM */
    val month: String,
    val generatedAt: String,
    /** true si es el mes en curso (vista parcial, no se guarda). */
    val partial: Boolean = false,
    val income: Long,
    val extraIncome: Long,
    val fixedCommitments: Long,
    val debtPayments: Long,
    val plannedSavings: Long,
    /** Libre del mes: ingresos − fijos − deudas − ahorro. */
    val freeMonth: Long,
    val variableSpent: Long,
    /** Lo que quedó del libre después del gasto variable. Negativo = faltó. */
    val leftover: Long,
    val spendingByCategory: List<CategoryTotal>,
    val totalSpent: Long,
    val cardSpent: Long,
    val avoidedAmount: Long,
    val avoidedCount: Int,
    val debtTotal: Long,
    /** Cambio del saldo de deudas frente al reporte anterior (negativo = bajó). */
    val debtChange: Long? = null,
    /** Intereses de las deudas con tasa (aprox.). Null si ninguna deuda tiene tasa. */
    val interestPaid: Long? = null,
    val debtsWithoutRate: Int = 0,
    val investmentsTotal: Long,
    /** Rendimientos y ajustes de cajitas en el mes + lo que causan los CDT (aprox.). */
    val interestEarned: Long,
    val netWorth: Long,
    val netWorthChange: Long? = null,
)

data class ReportSection(val title: String, val rows: List<Pair<String, String>>)

object ReportBuilder {
    private val locale: Locale = Locale.forLanguageTag("es-CO")
    private val monthTitle = DateTimeFormatter.ofPattern("MMMM 'de' yyyy", locale)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun encode(r: MonthlyReport): String = json.encodeToString(MonthlyReport.serializer(), r)
    fun decode(text: String): MonthlyReport = json.decodeFromString(MonthlyReport.serializer(), text)

    fun monthName(month: String): String =
        YearMonth.parse(month).format(monthTitle).replaceFirstChar { it.titlecase(locale) }

    fun build(
        month: YearMonth,
        generatedAt: String,
        partial: Boolean,
        monthlyIncome: Long,
        categories: List<Category>,
        debts: List<Debt>,
        goals: List<Goal>,
        expenses: List<Expense>,
        extraIncomes: List<ExtraIncome>,
        investments: List<Investment>,
        investmentMovements: List<InvestmentMovement>,
        previous: MonthlyReport?,
    ): MonthlyReport {
        val inMonth: (String) -> Boolean = { BudgetCalculator.inMonth(it, month) }
        val monthExpenses = expenses.filter { inMonth(it.date) }
        // Cálculo del mes con el último día como "hoy", para contar todo el mes.
        val budget = BudgetCalculator.compute(
            monthlyIncome, categories, debts, goals, monthExpenses, month.atEndOfMonth(),
            extraIncomes.filter { inMonth(it.date) },
        )
        val confirmed = monthExpenses.filter { it.status == ExpenseStatus.CONFIRMADO }
        val avoided = monthExpenses.filter { it.status == ExpenseStatus.DESCARTADO }
        val byCategory = confirmed.groupBy { it.categoryId }.map { (id, list) ->
            val c = categories.firstOrNull { it.id == id }
            CategoryTotal(id, c?.name ?: "Sin categoría", c?.icon ?: "🧾", list.sumOf { it.amount })
        }.sortedByDescending { it.amount }

        val activeDebts = debts.filterNot { it.archived }
        val debtTotal = activeDebts.sumOf { it.balance }
        val withRate = activeDebts.filter { it.rateEM != null }
        val interestPaid = if (withRate.isEmpty()) null else withRate.sumOf { Money.round(it.balance * it.rateEM!!) }

        val activeInv = investments.filterNot { it.archived }
        val investmentsTotal = activeInv.sumOf { it.balance }
        val yields = investmentMovements
            .filter { (it.kind == InvestmentMovementKind.RENDIMIENTO || it.kind == InvestmentMovementKind.AJUSTE) && inMonth(it.date) }
            .sumOf { it.amount }
        val cdtAccrual = activeInv
            .filter { it.type == InvestmentType.CDT && LocalDate.parse(it.startDate) <= month.atEndOfMonth() }
            .sumOf { InvestmentCalculator.monthlyYield(it) ?: 0 }
        val netWorth = investmentsTotal - debtTotal

        return MonthlyReport(
            month = month.toString(),
            generatedAt = generatedAt,
            partial = partial,
            income = budget.income,
            extraIncome = budget.extraIncome,
            fixedCommitments = budget.fixedCommitments,
            debtPayments = budget.debtPayments,
            plannedSavings = budget.plannedSavings,
            freeMonth = budget.freeMonth,
            variableSpent = budget.variableSpent,
            leftover = budget.remainingMonth,
            spendingByCategory = byCategory,
            totalSpent = confirmed.sumOf { it.amount },
            cardSpent = confirmed.filter { it.method is PaymentMethod.Tarjeta }.sumOf { it.amount },
            avoidedAmount = avoided.sumOf { it.amount },
            avoidedCount = avoided.size,
            debtTotal = debtTotal,
            debtChange = previous?.let { debtTotal - it.debtTotal },
            interestPaid = interestPaid,
            debtsWithoutRate = activeDebts.count { it.kind == DebtKind.TARJETA && it.rateEM == null },
            investmentsTotal = investmentsTotal,
            interestEarned = yields + cdtAccrual,
            netWorth = netWorth,
            netWorthChange = previous?.let { netWorth - it.netWorth },
        )
    }

    /**
     * Mes que falta por cerrar: el anterior a [today], si la app ya se usaba en ese mes y aún no
     * tiene reporte. Solo uno, para no inventar meses sin datos.
     */
    fun monthToClose(today: LocalDate, appCreatedOn: LocalDate, existing: Set<String>): YearMonth? {
        val previous = YearMonth.from(today).minusMonths(1)
        if (YearMonth.from(appCreatedOn).isAfter(previous)) return null
        return previous.takeUnless { it.toString() in existing }
    }

    private fun signed(amount: Long): String = if (amount > 0) "+" + Money.format(amount) else Money.format(amount)

    /** Frases cortas para el inicio del reporte. */
    fun highlights(r: MonthlyReport): List<String> = buildList {
        add(
            if (r.leftover >= 0) "Te sobraron ${Money.format(r.leftover)} del libre del mes."
            else "Te faltaron ${Money.format(-r.leftover)}: gastaste más de lo que entró.",
        )
        r.spendingByCategory.firstOrNull()?.let {
            add("Tu mayor gasto fue ${it.icon} ${it.name}: ${Money.format(it.amount)}.")
        }
        if (r.avoidedCount > 0) {
            add("El freno te evitó ${Money.format(r.avoidedAmount)} en ${r.avoidedCount} ${if (r.avoidedCount == 1) "compra" else "compras"}.")
        }
        if (r.interestPaid != null) {
            add("Pagaste aprox. ${Money.format(r.interestPaid)} en intereses y ganaste ${Money.format(r.interestEarned)}.")
        }
        r.netWorthChange?.let {
            add(if (it >= 0) "Tu patrimonio neto mejoró ${Money.format(it)}." else "Tu patrimonio neto bajó ${Money.format(-it)}.")
        }
    }

    /** Secciones del reporte, para la pantalla y el PDF. */
    fun sections(r: MonthlyReport): List<ReportSection> = buildList {
        add(
            ReportSection(
                "Ingresos",
                listOf(
                    "Sueldo" to Money.format(r.income),
                    "Ingresos extra" to Money.format(r.extraIncome),
                    "Total" to Money.format(r.income + r.extraIncome),
                ),
            ),
        )
        add(
            ReportSection(
                "Compromisos del mes",
                listOf(
                    "Gastos fijos" to Money.format(r.fixedCommitments),
                    "Pagos de deudas" to Money.format(r.debtPayments),
                    "Ahorro planeado" to Money.format(r.plannedSavings),
                    "Libre del mes" to Money.format(r.freeMonth),
                ),
            ),
        )
        add(
            ReportSection(
                "Gastos registrados",
                r.spendingByCategory.map { "${it.icon} ${it.name}" to Money.format(it.amount) } +
                    listOf(
                        "Total registrado" to Money.format(r.totalSpent),
                        "Pagado con tarjeta" to Money.format(r.cardSpent),
                        (if (r.leftover >= 0) "Te sobró" else "Te faltó") to Money.format(kotlin.math.abs(r.leftover)),
                    ),
            ),
        )
        add(
            ReportSection(
                "El freno",
                listOf(
                    "Compras que no hiciste" to r.avoidedCount.toString(),
                    "Dinero que no gastaste" to Money.format(r.avoidedAmount),
                ),
            ),
        )
        add(
            ReportSection(
                "Deudas",
                listOfNotNull(
                    "Saldo total" to Money.format(r.debtTotal),
                    r.debtChange?.let { "Cambio frente al mes anterior" to signed(it) },
                    "Intereses pagados (aprox.)" to (r.interestPaid?.let { Money.format(it) } ?: "Agrega las tasas"),
                    if (r.debtsWithoutRate > 0) "Tarjetas sin tasa" to r.debtsWithoutRate.toString() else null,
                ),
            ),
        )
        add(
            ReportSection(
                "Inversiones",
                listOf(
                    "Total invertido" to Money.format(r.investmentsTotal),
                    "Intereses ganados (aprox.)" to Money.format(r.interestEarned),
                ),
            ),
        )
        add(
            ReportSection(
                "Patrimonio neto",
                listOfNotNull(
                    "Inversiones − deudas" to Money.format(r.netWorth),
                    r.netWorthChange?.let { "Cambio frente al mes anterior" to signed(it) },
                ),
            ),
        )
    }
}
