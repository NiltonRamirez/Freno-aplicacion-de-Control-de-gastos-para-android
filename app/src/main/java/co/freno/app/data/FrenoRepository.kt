package co.freno.app.data

import android.content.SharedPreferences
import androidx.room.withTransaction
import co.freno.app.ui.AppUiState
import co.freno.app.ui.UserSettings
import co.freno.core.BOGOTA
import co.freno.core.Backup
import co.freno.core.BudgetCalculator
import co.freno.core.CardCharge
import co.freno.core.Category
import co.freno.core.Debt
import co.freno.core.DebtPayment
import co.freno.core.Expense
import co.freno.core.ExpenseStatus
import co.freno.core.ExtraIncome
import co.freno.core.Investment
import co.freno.core.InvestmentCalculator
import co.freno.core.InvestmentMovement
import co.freno.core.InvestmentMovementKind
import co.freno.core.JournalEntry
import co.freno.core.LedgerMigration
import co.freno.core.RecurringIncome
import co.freno.core.Account
import co.freno.core.PaymentMethod
import co.freno.core.ReportBuilder
import co.freno.core.Seed
import co.freno.core.todayInBogota
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import java.time.LocalDate
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.UUID

class FrenoRepository(private val db: FrenoDatabase, private val prefs: SharedPreferences) {

    /** Fecha (yyyy-MM-dd) de la última copia exportada. Se guarda fuera de la base de datos. */
    private val lastBackup = MutableStateFlow(prefs.getString(KEY_LAST_BACKUP, null))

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

    /**
     * Cuentas unificadas (v2): la primera vez crea las cuentas y sus saldos iniciales a partir de las
     * deudas, inversiones y categorías actuales, más BBVA, Nequi y Nu con su saldo real. También corre
     * después de importar una copia vieja (formato 4 o anterior), que no trae cuentas.
     */
    suspend fun ensureLedger() {
        if (db.ledgerDao().countAccounts() > 0) return
        db.withTransaction {
            if (db.ledgerDao().countAccounts() > 0) return@withTransaction
            val settings = db.settingsDao().get() ?: return@withTransaction
            val m = LedgerMigration.fromExisting(
                date = todayInBogota().toString(),
                categories = db.categoryDao().getAll().map { it.toDomain() },
                debts = db.debtDao().getAll().map { it.toDomain() },
                investments = db.investmentDao().getAll().map { it.toDomain() },
                cashAccounts = Seed.cashAccounts,
            )
            insertLedger(m.accounts, m.openings, listOf(Seed.salary(settings.monthlyIncome, settings.payday)))
        }
    }

    private suspend fun insertLedger(accounts: List<Account>, entries: List<JournalEntry>, incomes: List<RecurringIncome>) {
        val dao = db.ledgerDao()
        dao.upsertAccounts(accounts.map(AccountEntity::from))
        dao.insertEntries(entries.map(JournalEntryEntity::from))
        dao.insertPostings(entries.flatMap(JournalEntryEntity::postingsOf))
        dao.upsertRecurringIncomes(incomes.map(RecurringIncomeEntity::from))
    }

    private suspend fun readEntries(): List<JournalEntry> {
        val lines = db.ledgerDao().getPostings().groupBy { it.entryId }
        return db.ledgerDao().getEntries().map { it.toDomain(lines[it.id].orEmpty()) }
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
        val investments: List<Investment>,
        val createdOn: LocalDate,
    )

    private data class Extras(
        val config: Config,
        val reports: List<co.freno.core.MonthlyReport>,
        val charges: List<CardCharge>,
        val payments: List<DebtPayment>,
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
            db.investmentDao().observeAll(),
        ) { settings, categories, debts, goals, investments ->
            Config(
                settings,
                categories.map { it.toDomain() },
                debts.map { it.toDomain() },
                goals.map { it.toDomain() },
                investments.map { it.toDomain() },
                runCatching { LocalDate.parse(settings.createdAt.take(10)) }.getOrDefault(today),
            )
        }
        val withReports = combine(
            config,
            db.reportDao().observeAll(),
            db.cardChargeDao().observeAll(),
            db.debtDao().observePayments(),
        ) { c, reports, charges, payments ->
            Extras(
                c,
                reports.mapNotNull { runCatching { it.toDomain() }.getOrNull() },
                charges.map { it.toDomain() },
                payments.map { it.toDomain() },
            )
        }
        combine(
            withReports,
            db.expenseDao().observeMonthAndPaused(monthPrefix),
            db.extraIncomeDao().observeMonth(monthPrefix),
            lastBackup,
            db.investmentDao().observeMovementsMonth(monthPrefix),
        ) { (c, reports, charges, payments), expenseRows, incomeRows, backupDate, movementRows ->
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
                investments = c.investments,
                reports = reports,
                appCreatedOn = c.createdOn,
                investmentMovements = movementRows.map { it.toDomain() },
                cardCharges = charges,
                debtPayments = payments,
                lastBackupDate = backupDate?.let { runCatching { LocalDate.parse(it) }.getOrNull() },
                budget = BudgetCalculator.compute(
                    income = c.settings.monthlyIncome,
                    categories = c.categories,
                    debts = c.debts,
                    goals = c.goals,
                    expenses = monthExpenses,
                    today = today,
                    extraIncomes = incomes,
                    payments = payments,
                ),
            )
        }
    }

    /** Registra un gasto y devuelve su id. [date] = fecha del gasto si no es hoy (por ejemplo, el del aviso del banco). */
    suspend fun addExpense(
        amount: Long,
        categoryId: String,
        method: PaymentMethod,
        note: String?,
        status: ExpenseStatus,
        date: LocalDate? = null,
    ): String {
        val now = ZonedDateTime.now(BOGOTA)
        val expense = Expense(
            id = newId(),
            amount = amount,
            categoryId = categoryId,
            method = method,
            note = note,
            date = (date ?: now.toLocalDate()).toString(),
            status = status,
            pausedUntil = if (status == ExpenseStatus.PAUSADO) now.plusHours(24).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME) else null,
            createdAt = now.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME),
        )
        db.withTransaction {
            db.expenseDao().insert(ExpenseEntity.from(expense))
            syncCardCharge(expense)
        }
        return expense.id
    }

    suspend fun updateExpense(expense: Expense) = db.withTransaction {
        db.expenseDao().update(ExpenseEntity.from(expense))
        syncCardCharge(expense)
    }

    suspend fun deleteExpense(id: String) = db.withTransaction {
        db.expenseDao().delete(id)
        removeCardChargeOf(id)
    }

    suspend fun resolvePaused(expense: Expense, buy: Boolean) {
        val updated = if (buy) {
            expense.copy(status = ExpenseStatus.CONFIRMADO, date = todayInBogota().toString(), pausedUntil = null)
        } else {
            expense.copy(status = ExpenseStatus.DESCARTADO, pausedUntil = null)
        }
        db.withTransaction {
            db.expenseDao().update(ExpenseEntity.from(updated))
            syncCardCharge(updated)
        }
    }

    // ---- Historial de tarjetas ----

    /** Lo que un cargo suma al saldo de su tarjeta: una compra nueva suma su valor; una que ya venía del extracto, nada. */
    private fun balanceEffect(c: CardCharge): Long = if (c.asOf == null) c.amount else 0

    /** Suma [delta] al saldo de la deuda (sin bajar de 0). Llamar dentro de una transacción. */
    private suspend fun adjustDebtBalance(debtId: String, delta: Long) {
        if (delta == 0L) return
        val debt = db.debtDao().get(debtId) ?: return
        db.debtDao().upsert(debt.copy(balance = maxOf(0L, debt.balance + delta)))
    }

    private suspend fun removeCardChargeOf(expenseId: String) {
        val old = db.cardChargeDao().getByExpense(expenseId)?.toDomain() ?: return
        db.cardChargeDao().delete(old.id)
        adjustDebtBalance(old.debtId, -balanceEffect(old))
    }

    /** Deja el historial de la tarjeta igual al gasto: un gasto confirmado con tarjeta es un cargo de esa tarjeta. */
    private suspend fun syncCardCharge(expense: Expense) {
        val old = db.cardChargeDao().getByExpense(expense.id)?.toDomain()
        val method = expense.method as? PaymentMethod.Tarjeta
        if (expense.status != ExpenseStatus.CONFIRMADO || method == null) {
            removeCardChargeOf(expense.id)
            return
        }
        val categoryName = db.categoryDao().getAll().firstOrNull { it.id == expense.categoryId }?.name ?: "Compra"
        val charge = CardCharge(
            id = old?.id ?: newId(),
            debtId = method.debtId,
            description = expense.note ?: categoryName,
            date = expense.date,
            amount = expense.amount,
            installments = method.installments.coerceAtLeast(1),
            interestFree = method.interestFree,
            expenseId = expense.id,
        )
        if (old != null) adjustDebtBalance(old.debtId, -balanceEffect(old))
        db.cardChargeDao().upsert(CardChargeEntity.from(charge))
        adjustDebtBalance(charge.debtId, balanceEffect(charge))
    }

    /**
     * Crea (id vacío) o actualiza un cargo de tarjeta. Una compra nueva sube el saldo de la tarjeta;
     * una que ya venía del extracto no, porque ya está dentro del saldo.
     * Si el cargo salió de un gasto, el gasto se actualiza igual (monto, fecha y cuotas).
     */
    suspend fun saveCardCharge(charge: CardCharge) {
        db.withTransaction {
            val old = charge.id.takeIf { it.isNotEmpty() }?.let { db.cardChargeDao().get(it)?.toDomain() }
            val saved = if (charge.id.isEmpty()) charge.copy(id = newId()) else charge
            if (old != null) adjustDebtBalance(old.debtId, -balanceEffect(old))
            db.cardChargeDao().upsert(CardChargeEntity.from(saved))
            adjustDebtBalance(saved.debtId, balanceEffect(saved))
            saved.expenseId?.let { db.expenseDao().get(it) }?.toDomain()?.let { e ->
                db.expenseDao().update(
                    ExpenseEntity.from(
                        e.copy(
                            amount = saved.amount,
                            date = saved.date,
                            method = PaymentMethod.Tarjeta(saved.debtId, saved.installments, saved.interestFree),
                        ),
                    ),
                )
            }
        }
    }

    /** Borra un cargo del historial (el gasto, si lo hay, se conserva) y lo descuenta del saldo. */
    suspend fun deleteCardCharge(id: String) {
        db.withTransaction {
            val old = db.cardChargeDao().get(id)?.toDomain() ?: return@withTransaction
            db.cardChargeDao().delete(id)
            adjustDebtBalance(old.debtId, -balanceEffect(old))
        }
    }

    /** Pago a una tarjeta o crédito: baja el saldo y cuenta como gasto del mes. */
    suspend fun payDebt(debtId: String, amount: Long, date: String) {
        db.withTransaction {
            db.debtDao().insertPayment(DebtPaymentEntity(newId(), debtId, amount, date, extra = false))
            adjustDebtBalance(debtId, -amount)
        }
    }

    /** Borra un pago registrado y devuelve ese valor al saldo. */
    suspend fun deleteDebtPayment(id: String) {
        db.withTransaction {
            val p = db.debtDao().getPayment(id) ?: return@withTransaction
            db.debtDao().deletePayment(id)
            adjustDebtBalance(p.debtId, p.amount)
        }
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

    /**
     * Cierra el mes anterior: si la app ya se usaba ese mes y no tiene reporte, lo genera y lo guarda.
     * Se llama al abrir la app, así que el 1 de cada mes aparece el reporte del mes que terminó.
     */
    suspend fun closePreviousMonthIfNeeded() {
        db.withTransaction {
            val settings = db.settingsDao().get() ?: return@withTransaction
            val today = todayInBogota()
            val createdOn = runCatching { LocalDate.parse(settings.createdAt.take(10)) }.getOrDefault(today)
            val saved = db.reportDao().getAll().map { it.toDomain() }
            val month = ReportBuilder.monthToClose(today, createdOn, saved.map { it.month }.toSet()) ?: return@withTransaction
            val report = ReportBuilder.build(
                month = month,
                generatedAt = nowIso(),
                partial = false,
                monthlyIncome = settings.monthlyIncome,
                categories = db.categoryDao().getAll().map { it.toDomain() },
                debts = db.debtDao().getAll().map { it.toDomain() },
                goals = db.goalDao().getAll().map { it.toDomain() },
                expenses = db.expenseDao().getAll().map { it.toDomain() },
                extraIncomes = db.extraIncomeDao().getAll().map { it.toDomain() },
                investments = db.investmentDao().getAll().map { it.toDomain() },
                investmentMovements = db.investmentDao().getAllMovements().map { it.toDomain() },
                previous = saved.firstOrNull { it.month < month.toString() },
            )
            db.reportDao().upsert(MonthlyReportEntity.from(report))
        }
    }

    /** Copia completa de la base de datos (PLAN.md, sección 8). */
    suspend fun exportBackup(): Backup = db.withTransaction {
        Backup(
            exportedAt = nowIso(),
            settings = (db.settingsDao().get() ?: error("Sin ajustes")).toBackup(),
            categories = db.categoryDao().getAll().map { it.toDomain() },
            debts = db.debtDao().getAll().map { it.toDomain() },
            debtPayments = db.debtDao().getAllPayments().map { it.toDomain() },
            goals = db.goalDao().getAll().map { it.toDomain() },
            goalContributions = db.goalDao().getAllContributions().map { it.toDomain() },
            expenses = db.expenseDao().getAll().map { it.toDomain() },
            extraIncomes = db.extraIncomeDao().getAll().map { it.toDomain() },
            investments = db.investmentDao().getAll().map { it.toDomain() },
            investmentMovements = db.investmentDao().getAllMovements().map { it.toDomain() },
            monthlyReports = db.reportDao().getAll().map { it.toDomain() },
            cardCharges = db.cardChargeDao().getAll().map { it.toDomain() },
            accounts = db.ledgerDao().getAccounts().map { it.toDomain() },
            journalEntries = readEntries(),
            recurringIncomes = db.ledgerDao().getRecurringIncomes().map { it.toDomain() },
        )
    }

    fun markBackupDone() {
        val today = todayInBogota().toString()
        prefs.edit().putString(KEY_LAST_BACKUP, today).apply()
        lastBackup.value = today
    }

    /** Reemplaza TODOS los datos por los de la copia, en una sola transacción (o todo o nada). */
    suspend fun importBackup(b: Backup) {
        db.withTransaction {
            db.ledgerDao().deleteAllPostings()
            db.ledgerDao().deleteAllEntries()
            db.ledgerDao().deleteAllRecurringIncomes()
            db.ledgerDao().deleteAllAccounts()
            db.cardChargeDao().deleteAll()
            db.expenseDao().deleteAll()
            db.extraIncomeDao().deleteAll()
            db.investmentDao().deleteAllMovements()
            db.investmentDao().deleteAll()
            db.reportDao().deleteAll()
            db.debtDao().deleteAllPayments()
            db.goalDao().deleteAllContributions()
            db.debtDao().deleteAll()
            db.goalDao().deleteAll()
            db.categoryDao().deleteAll()
            db.settingsDao().deleteAll()

            db.settingsDao().upsert(SettingsEntity.from(b.settings))
            db.categoryDao().upsertAll(b.categories.map(CategoryEntity::from))
            db.debtDao().upsertAll(b.debts.map(DebtEntity::from))
            db.debtDao().insertPayments(b.debtPayments.map(DebtPaymentEntity::from))
            db.goalDao().upsertAll(b.goals.map(GoalEntity::from))
            db.goalDao().insertContributions(b.goalContributions.map(GoalContributionEntity::from))
            db.expenseDao().insertAll(b.expenses.map(ExpenseEntity::from))
            db.extraIncomeDao().insertAll(b.extraIncomes.map(ExtraIncomeEntity::from))
            db.investmentDao().upsertAll(b.investments.map(InvestmentEntity::from))
            db.investmentDao().insertMovements(b.investmentMovements.map(InvestmentMovementEntity::from))
            db.reportDao().upsertAll(b.monthlyReports.map(MonthlyReportEntity::from))
            db.cardChargeDao().insertAll(b.cardCharges.map(CardChargeEntity::from))
            insertLedger(b.accounts, b.journalEntries, b.recurringIncomes)
        }
        // Una copia del formato 4 o anterior no trae cuentas: se crean con los datos recién importados.
        ensureLedger()
    }

    /**
     * Crea (id vacío) o actualiza una inversión. Al crearla se anota la apertura como un movimiento
     * desde tu cuenta, que no cuenta como gasto.
     */
    suspend fun saveInvestment(inv: Investment) {
        db.withTransaction {
            if (inv.id.isEmpty()) {
                val created = inv.copy(id = newId())
                db.investmentDao().upsert(InvestmentEntity.from(created))
                if (created.balance > 0) {
                    db.investmentDao().insertMovement(
                        InvestmentMovementEntity.from(
                            InvestmentMovement(
                                newId(), InvestmentMovementKind.APERTURA, null, created.id, created.balance,
                                todayInBogota().toString(),
                            ),
                        ),
                    )
                }
            } else {
                db.investmentDao().upsert(InvestmentEntity.from(inv))
            }
        }
    }

    /** Suma a una cajita su rendimiento diario pendiente (dentro de una transacción abierta). */
    private suspend fun accrueOne(inv: Investment, today: LocalDate): Investment {
        val (updated, amount) = InvestmentCalculator.accrue(inv, today) ?: return inv
        val days = java.time.temporal.ChronoUnit.DAYS.between(LocalDate.parse(inv.lastAccrualDate ?: inv.startDate), today)
        db.investmentDao().upsert(InvestmentEntity.from(updated))
        db.investmentDao().insertMovement(
            InvestmentMovementEntity.from(
                InvestmentMovement(
                    newId(), InvestmentMovementKind.RENDIMIENTO, null, inv.id, amount, today.toString(),
                    if (days > 1) "$days días" else null,
                ),
            ),
        )
        return updated
    }

    /** Suma el rendimiento diario de todas las cajitas. Se llama al abrir la app. */
    suspend fun accrueCajitas() {
        db.withTransaction {
            val today = todayInBogota()
            db.investmentDao().getAll().map { it.toDomain() }.forEach { accrueOne(it, today) }
        }
    }

    /** Mueve saldo entre tu cuenta (id null), cajitas y CDT. Valida igual que la pantalla. */
    suspend fun transfer(fromId: String?, toId: String?, amount: Long, note: String?) {
        db.withTransaction {
            val today = todayInBogota()
            // Primero se suma el rendimiento pendiente, para que el cálculo use el saldo correcto.
            val from = fromId?.let { id -> db.investmentDao().get(id)?.toDomain()?.let { accrueOne(it, today) } }
            val to = toId?.let { id -> db.investmentDao().get(id)?.toDomain()?.let { accrueOne(it, today) } }
            val error = InvestmentCalculator.validateTransfer(from, to, amount, today)
            require(error == null) { error.orEmpty() }
            from?.let { db.investmentDao().upsert(InvestmentEntity.from(it.copy(balance = it.balance - amount))) }
            to?.let { db.investmentDao().upsert(InvestmentEntity.from(it.copy(balance = it.balance + amount))) }
            db.investmentDao().insertMovement(
                InvestmentMovementEntity.from(
                    InvestmentMovement(newId(), InvestmentMovementKind.TRANSFERENCIA, fromId, toId, amount, today.toString(), note),
                ),
            )
        }
    }

    /**
     * Iguala el saldo de una cajita al que muestra el banco. La diferencia queda como ajuste
     * (positiva o negativa) y el rendimiento diario sigue desde hoy.
     */
    suspend fun adjustToBankBalance(investmentId: String, bankBalance: Long) {
        db.withTransaction {
            val today = todayInBogota()
            val inv = db.investmentDao().get(investmentId)?.toDomain()?.let { accrueOne(it, today) } ?: return@withTransaction
            val diff = bankBalance - inv.balance
            db.investmentDao().upsert(
                InvestmentEntity.from(inv.copy(balance = bankBalance, lastAccrualDate = today.toString())),
            )
            if (diff != 0L) {
                db.investmentDao().insertMovement(
                    InvestmentMovementEntity.from(
                        InvestmentMovement(newId(), InvestmentMovementKind.AJUSTE, null, investmentId, diff, today.toString()),
                    ),
                )
            }
        }
    }

    /** Crea (id vacío) o actualiza una deuda. Una deuda nueva arranca con su saldo como saldo inicial. */
    suspend fun saveDebt(debt: Debt) {
        val withId = if (debt.id.isEmpty()) debt.copy(id = newId(), initialBalance = debt.balance) else debt
        db.debtDao().upsert(DebtEntity.from(withId))
    }

    companion object {
        private const val KEY_LAST_BACKUP = "ultima_copia"
    }
}
