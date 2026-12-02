package co.freno.app.data

import androidx.room.withTransaction
import co.freno.app.ui.AppUiState
import co.freno.app.ui.UserSettings
import co.freno.core.BOGOTA
import co.freno.core.BudgetCalculator
import co.freno.core.Category
import co.freno.core.Debt
import co.freno.core.Expense
import co.freno.core.ExpenseStatus
import co.freno.core.ExtraIncome
import co.freno.core.PaymentMethod
import co.freno.core.Seed
import co.freno.core.todayInBogota
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import java.time.LocalDate
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.UUID

class FrenoRepository(private val db: FrenoDatabase) {

    private fun nowIso(): String = ZonedDateTime.now(BOGOTA).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)
    private fun newId(): String = UUID.randomUUID().toString()

    /** Precarga los datos de PLAN.md (sección 1) solo la primera vez que se abre la app. */
    suspend fun seedIfEmpty() {
        if (db.settingsDao().count() > 0) return
        db.withTransaction {
            db.settingsDao().upsert(
                SettingsEntity(
                    monthlyIncome = Seed.MONTHLY_INCOME,
                    payday = Seed.PAYDAY,
                    hoursWorkedPerMonth = Seed.HOURS_WORKED_PER_MONTH,
                    createdAt = nowIso(),
                ),
            )
            db.categoryDao().upsertAll(Seed.categories.map(CategoryEntity::from))
            db.debtDao().upsertAll(Seed.debts.map(DebtEntity::from))
            db.goalDao().upsertAll(Seed.goals.map(GoalEntity::from))
        }
    }

    /** Fecha de hoy en Bogotá; cambia sola a medianoche aunque la app siga abierta. */
    private fun todayTicker(): Flow<LocalDate> = flow {
        while (true) {
            emit(todayInBogota())
            delay(60_000)
        }
    }.distinctUntilChanged()

    private data class Config(
        val settings: SettingsEntity,
        val categories: List<Category>,
        val debts: List<Debt>,
        val goals: List<co.freno.core.Goal>,
    )

    /** Estado completo de la interfaz, recalculado cada vez que cambia algún dato. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun observeState(): Flow<AppUiState> = todayTicker().flatMapLatest { today ->
        val monthPrefix = today.toString().substring(0, 7)
        val config = combine(
            db.settingsDao().observe().filterNotNull(),
            db.categoryDao().observeAll(),
            db.debtDao().observeAll(),
            db.goalDao().observeAll(),
        ) { settings, categories, debts, goals ->
            Config(settings, categories.map { it.toDomain() }, debts.map { it.toDomain() }, goals.map { it.toDomain() })
        }
        combine(
            config,
            db.expenseDao().observeMonthAndPaused(monthPrefix),
            db.extraIncomeDao().observeMonth(monthPrefix),
        ) { c, expenseRows, incomeRows ->
            val all = expenseRows.map { it.toDomain() }
            val monthExpenses = all.filter { it.date.startsWith(monthPrefix) }
            val incomes = incomeRows.map { it.toDomain() }
            AppUiState(
                today = today,
                settings = UserSettings(c.settings.monthlyIncome, c.settings.hoursWorkedPerMonth),
                categories = c.categories,
                debts = c.debts,
                goals = c.goals,
                monthExpenses = monthExpenses,
                pausedExpenses = all.filter { it.status == ExpenseStatus.PAUSADO }.sortedBy { it.pausedUntil },
                extraIncomes = incomes,
                budget = BudgetCalculator.compute(
                    income = c.settings.monthlyIncome,
                    categories = c.categories,
                    debts = c.debts,
                    goals = c.goals,
                    expenses = monthExpenses,
                    today = today,
                    extraIncomes = incomes,
                ),
            )
        }
    }

    suspend fun addExpense(amount: Long, categoryId: String, method: PaymentMethod, note: String?, status: ExpenseStatus) {
        val now = ZonedDateTime.now(BOGOTA)
        val expense = Expense(
            id = newId(),
            amount = amount,
            categoryId = categoryId,
            method = method,
            note = note,
            date = now.toLocalDate().toString(),
            status = status,
            pausedUntil = if (status == ExpenseStatus.PAUSADO) now.plusHours(24).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME) else null,
            createdAt = now.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME),
        )
        db.expenseDao().insert(ExpenseEntity.from(expense))
    }

    suspend fun updateExpense(expense: Expense) = db.expenseDao().update(ExpenseEntity.from(expense))

    suspend fun deleteExpense(id: String) = db.expenseDao().delete(id)

    suspend fun resolvePaused(expense: Expense, buy: Boolean) {
        val updated = if (buy) {
            expense.copy(status = ExpenseStatus.CONFIRMADO, date = todayInBogota().toString(), pausedUntil = null)
        } else {
            expense.copy(status = ExpenseStatus.DESCARTADO, pausedUntil = null)
        }
        db.expenseDao().update(ExpenseEntity.from(updated))
    }

    suspend fun addExtraIncome(amount: Long, note: String?) {
        db.extraIncomeDao().insert(
            ExtraIncomeEntity.from(ExtraIncome(newId(), amount, todayInBogota().toString(), note)),
        )
    }

    suspend fun deleteExtraIncome(id: String) = db.extraIncomeDao().delete(id)

    suspend fun updateSettings(settings: UserSettings) {
        val current = db.settingsDao().get() ?: return
        db.settingsDao().upsert(
            current.copy(monthlyIncome = settings.monthlyIncome, hoursWorkedPerMonth = settings.hoursWorkedPerMonth),
        )
    }

    suspend fun saveCategory(category: Category) {
        val withId = if (category.id.isEmpty()) category.copy(id = newId()) else category
        db.categoryDao().upsert(CategoryEntity.from(withId))
    }

    /** Crea (id vacío) o actualiza una deuda. Una deuda nueva arranca con su saldo como saldo inicial. */
    suspend fun saveDebt(debt: Debt) {
        val withId = if (debt.id.isEmpty()) debt.copy(id = newId(), initialBalance = debt.balance) else debt
        db.debtDao().upsert(DebtEntity.from(withId))
    }

}
