package co.freno.core

import java.util.Locale
import kotlin.math.pow

/** Una línea del panel del freno, ya en lenguaje humano. */
data class ImpactMetric(
    val id: String,
    val text: String,
    /** true si la métrica muestra sobregasto o déficit (se pinta en rojo). */
    val danger: Boolean = false,
)

data class Impact(
    /** Como máximo 3 métricas, en orden de importancia (PLAN.md, sección 5.4). */
    val metrics: List<ImpactMetric>,
    /** Advertencia fuerte del modo rescate, si aplica. */
    val rescueWarning: String? = null,
)

/** Datos que el freno necesita además del monto. */
data class ImpactContext(
    val budget: MonthBudget,
    val hoursWorkedPerMonth: Int,
    val categories: List<Category>,
    val debts: List<Debt>,
    val goals: List<Goal>,
    /** Gastos del mes (para saber cuánto queda en una categoría fija). */
    val monthExpenses: List<Expense>,
    val today: java.time.LocalDate,
)

object ImpactCalculator {
    private val locale: Locale = Locale.forLanguageTag("es-CO")
    const val FOOD_CATEGORY_ID = "comida"

    /** Cuota fija (sistema francés): P·i / (1 − (1+i)^−n). Con i = 0 es P/n. */
    fun installment(principal: Long, rateEM: Double, n: Int): Double {
        require(n >= 1) { "n debe ser al menos 1" }
        if (rateEM == 0.0) return principal.toDouble() / n
        return principal * rateEM / (1 - (1 + rateEM).pow(-n))
    }

    /** "2,4" para valores pequeños y "12" para grandes. */
    fun formatQuantity(value: Double): String =
        if (value < 10) String.format(locale, "%.1f", value).replace(",0", "") else Math.round(value).toString()

    /** Meta "activa" para el freno: la primera con aporte mensual planeado. */
    fun activeGoal(goals: List<Goal>): Goal? = goals.firstOrNull { it.monthlyPlan > 0 }

    fun compute(amount: Long, categoryId: String, method: PaymentMethod, ctx: ImpactContext): Impact {
        if (amount <= 0) return Impact(emptyList())
        val b = ctx.budget
        val category = ctx.categories.firstOrNull { it.id == categoryId }
        val isFixed = category?.kind == CategoryKind.FIJO
        val candidates = mutableListOf<ImpactMetric>()

        // 1. Vida del día (gasto variable) o lo que queda de la categoría fija.
        if (category != null && isFixed && category.monthlyBudget <= 0) {
            candidates += ImpactMetric("categoria", "${category.name} no tiene presupuesto. Ponlo en Ajustes")
        } else if (category != null && isFixed) {
            val left = category.monthlyBudget - BudgetCalculator.spentInCategory(ctx.monthExpenses, category.id, ctx.today) - amount
            candidates += if (left >= 0) {
                ImpactMetric("categoria", "Te quedarían ${Money.format(left)} de ${category.name} este mes")
            } else {
                ImpactMetric("categoria", "Te pasas ${Money.format(-left)} del presupuesto de ${category.name}", danger = true)
            }
        } else {
            val life = b.lifeToday - amount
            candidates += if (life >= 0) {
                ImpactMetric("vida", "Te quedarían ${Money.format(life)} hoy")
            } else {
                ImpactMetric("vida", "Quedas ${Money.format(-life)} en rojo hoy", danger = true)
            }
        }

        // 2. Costo real con tarjeta.
        if (method is PaymentMethod.Tarjeta) {
            val debt = ctx.debts.firstOrNull { it.id == method.debtId }
            val rate = debt?.rateEM
            candidates += if (method.interestFree) {
                val n = method.installments
                ImpactMetric(
                    "tarjeta",
                    if (n > 1) "Sin intereses: $n cuotas de ${Money.format((amount + n - 1) / n)}"
                    else "Sin intereses: pagas solo ${Money.format(amount)}",
                )
            } else if (rate == null) {
                ImpactMetric("tarjeta", "Agrega la tasa de tu extracto para ver el costo real")
            } else {
                val total = Money.round(installment(amount, rate, method.installments) * method.installments)
                val extra = total - amount
                ImpactMetric(
                    "tarjeta",
                    "Con intereses pagarías ${Money.format(total)} en total (+${Money.format(extra)})",
                    danger = extra > 0,
                )
            }
        }

        // 3. Retraso de meta, o aumento del déficit si no hay aporte (modo rescate).
        val goal = activeGoal(ctx.goals)
        if (goal != null) {
            val days = amount / (goal.monthlyPlan / 30.0)
            candidates += ImpactMetric("meta", "Retrasa tu ${goal.name.lowercase(locale)} ${formatQuantity(days)} días")
        }

        // 4. Horas de trabajo.
        val income = b.income
        if (income > 0 && ctx.hoursWorkedPerMonth > 0) {
            val hours = amount / (income.toDouble() / ctx.hoursWorkedPerMonth)
            candidates += ImpactMetric("horas", "Esto son ${formatQuantity(hours)} horas de tu trabajo")
        }

        // 5. Días de comida.
        val food = ctx.categories.firstOrNull { it.id == FOOD_CATEGORY_ID }?.monthlyBudget ?: 0
        if (food > 0) {
            val days = amount / (food / 30.0)
            candidates += ImpactMetric("comida", "Equivale a ${formatQuantity(days)} días de mercado")
        }

        val warning = if (b.isRescueMode && !isFixed) {
            "Estás en modo rescate: este gasto aumenta tu déficit del mes a ${Money.format(b.deficit + b.variableSpent + amount)}"
        } else if (!isFixed && b.remainingMonth - amount < 0) {
            "Este gasto deja el mes ${Money.format(-(b.remainingMonth - amount))} en rojo"
        } else {
            null
        }

        return Impact(candidates.take(3), warning)
    }
}
