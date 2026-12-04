package co.freno.core

import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZonedDateTime

/** Zona horaria del usuario (PLAN.md, sección 1). */
val BOGOTA: ZoneId = ZoneId.of("America/Bogota")

fun todayInBogota(now: ZonedDateTime = ZonedDateTime.now(BOGOTA)): LocalDate =
    now.withZoneSameInstant(BOGOTA).toLocalDate()

/** Resultado del presupuesto del mes (PLAN.md, secciones 5.1 y 5.2). */
data class MonthBudget(
    /** Ingreso mensual fijo (sueldo). */
    val income: Long,
    /** Ingresos adicionales registrados este mes. */
    val extraIncome: Long = 0,
    val fixedCommitments: Long,
    /** Por cada deuda, lo que pagaste este mes o su cuota planeada si pagaste menos. */
    val debtPayments: Long,
    val plannedSavings: Long,
    /** ingreso + extras − fijos − deudas − ahorro. Negativo = déficit (modo rescate). */
    val freeMonth: Long,
    /** Gasto variable confirmado en todo el mes (incluye hoy). */
    val variableSpent: Long,
    /** Gasto variable confirmado hoy. */
    val spentToday: Long = 0,
    val remainingMonth: Long,
    val daysRemaining: Int,
    /** Presupuesto del día, calculado con lo que quedaba al empezar el día. */
    val dailyBudget: Long,
    /** Pagos a tarjetas y créditos registrados este mes. */
    val debtPaid: Long = 0,
) {
    val isRescueMode: Boolean get() = freeMonth < 0
    val deficit: Long get() = if (freeMonth < 0) -freeMonth else 0

    /** Barra de vida del día: presupuesto diario menos lo gastado hoy. Puede ser negativa. */
    val lifeToday: Long get() = dailyBudget - spentToday
}

/** Color de la barra de vida (PLAN.md, sección 5.2). */
enum class LifeLevel { VERDE, AMARILLO, ROJO, EN_ROJO }

object BudgetCalculator {

    /** Días desde [today] hasta el último día del mes, incluido hoy. */
    fun daysRemaining(today: LocalDate): Int =
        YearMonth.from(today).lengthOfMonth() - today.dayOfMonth + 1

    fun inMonth(isoDate: String, month: YearMonth): Boolean =
        YearMonth.from(LocalDate.parse(isoDate)) == month

    /** Gasto confirmado del mes en una categoría (sirve para las categorías fijas como Comida). */
    fun spentInCategory(expenses: List<Expense>, categoryId: String, today: LocalDate): Long {
        val month = YearMonth.from(today)
        return expenses
            .filter { it.status == ExpenseStatus.CONFIRMADO && it.categoryId == categoryId && inMonth(it.date, month) }
            .sumOf { it.amount }
    }

    fun compute(
        income: Long,
        categories: List<Category>,
        debts: List<Debt>,
        goals: List<Goal>,
        expenses: List<Expense>,
        today: LocalDate,
        extraIncomes: List<ExtraIncome> = emptyList(),
        payments: List<DebtPayment> = emptyList(),
    ): MonthBudget {
        val month = YearMonth.from(today)
        val active = categories.filterNot { it.archived }
        val fixed = active.filter { it.kind == CategoryKind.FIJO }.sumOf { it.monthlyBudget }
        // Un pago a una deuda es un gasto del mes: cuenta lo pagado, o la cuota planeada mientras no se pague.
        val monthPayments = payments.filter { inMonth(it.date, month) }
        val paidByDebt = monthPayments.groupBy { it.debtId }.mapValues { (_, p) -> p.sumOf { it.amount } }
        val debtPayments = debts.filterNot { it.archived }.sumOf { maxOf(it.monthlyPayment + it.monthlyFees, paidByDebt[it.id] ?: 0) } +
            // Pagos a deudas ya eliminadas (por ejemplo, el pago con que se saldó).
            debts.filter { it.archived }.sumOf { paidByDebt[it.id] ?: 0 }
        val savings = goals.sumOf { it.monthlyPlan }
        val extra = extraIncomes.filter { inMonth(it.date, month) }.sumOf { it.amount }
        val free = income + extra - fixed - debtPayments - savings

        val variableIds = categories.filter { it.kind == CategoryKind.VARIABLE }.map { it.id }.toSet()
        val variableThisMonth = expenses
            .filter { it.status == ExpenseStatus.CONFIRMADO }
            .filter { it.categoryId in variableIds }
            .filter { inMonth(it.date, month) }
        val todayIso = today.toString()
        val spentToday = variableThisMonth.filter { it.date == todayIso }.sumOf { it.amount }
        val spent = variableThisMonth.sumOf { it.amount }

        val days = daysRemaining(today)
        // Presupuesto diario dinámico: lo que quedaba al empezar el día, repartido en los días que faltan.
        val remainingAtStartOfDay = free - (spent - spentToday)
        val daily = maxOf(0L, Math.floorDiv(remainingAtStartOfDay, days.toLong()))

        return MonthBudget(
            income = income,
            extraIncome = extra,
            fixedCommitments = fixed,
            debtPayments = debtPayments,
            plannedSavings = savings,
            freeMonth = free,
            variableSpent = spent,
            spentToday = spentToday,
            remainingMonth = free - spent,
            daysRemaining = days,
            dailyBudget = daily,
            debtPaid = monthPayments.sumOf { it.amount },
        )
    }

    fun lifeLevel(budget: MonthBudget): LifeLevel {
        val life = budget.lifeToday
        if (life < 0) return LifeLevel.EN_ROJO
        if (budget.dailyBudget <= 0) return LifeLevel.ROJO
        val ratio = life.toDouble() / budget.dailyBudget
        return when {
            ratio > 0.5 -> LifeLevel.VERDE
            ratio >= 0.2 -> LifeLevel.AMARILLO
            else -> LifeLevel.ROJO
        }
    }
}
