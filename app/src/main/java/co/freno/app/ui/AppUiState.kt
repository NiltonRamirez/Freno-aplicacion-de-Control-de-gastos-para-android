package co.freno.app.ui

import co.freno.core.Category
import co.freno.core.Debt
import co.freno.core.DebtKind
import co.freno.core.Expense
import co.freno.core.ExpenseStatus
import co.freno.core.ExtraIncome
import co.freno.core.Goal
import co.freno.core.ImpactContext
import co.freno.core.MonthBudget
import co.freno.core.PaymentMethod
import java.time.LocalDate

data class UserSettings(
    val monthlyIncome: Long,
    val hoursWorkedPerMonth: Int,
)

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
    val budget: MonthBudget,
) {
    val activeCategories: List<Category> get() = categories.filterNot { it.archived }
    /** Deudas vigentes (sin las eliminadas). */
    val activeDebts: List<Debt> get() = debts.filterNot { it.archived }
    val cards: List<Debt> get() = activeDebts.filter { it.kind == DebtKind.TARJETA }

    /** Gastos que dijiste "No lo compro" o "Ya no" este mes. */
    val avoidedThisMonth: Long
        get() = monthExpenses.filter { it.status == ExpenseStatus.DESCARTADO }.sumOf { it.amount }

    fun category(id: String): Category? = categories.firstOrNull { it.id == id }

    fun methodLabel(method: PaymentMethod): String = when (method) {
        PaymentMethod.Efectivo -> "Efectivo"
        PaymentMethod.Debito -> "Débito"
        is PaymentMethod.Tarjeta -> {
            val name = debts.firstOrNull { it.id == method.debtId }?.name ?: "Tarjeta"
            if (method.installments > 1) "$name · ${method.installments} cuotas" else name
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
    fun registerExpense(amount: Long, categoryId: String, method: PaymentMethod, note: String?, status: ExpenseStatus)
    fun updateExpense(expense: Expense)
    fun deleteExpense(id: String)
    /** Decide un gasto en pausa: [buy] = true lo confirma con fecha de hoy, false lo descarta. */
    fun resolvePaused(expense: Expense, buy: Boolean)
    fun addExtraIncome(amount: Long, note: String?)
    fun deleteExtraIncome(id: String)
    fun updateSettings(settings: UserSettings)
    /** Crea (id vacío) o actualiza una categoría. */
    fun saveCategory(category: Category)
    /** Crea (id vacío) o actualiza una deuda. Eliminar = guardarla con archived = true. */
    fun saveDebt(debt: Debt)
}
