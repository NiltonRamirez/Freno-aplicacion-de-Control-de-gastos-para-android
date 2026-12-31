package co.freno.app.data

import android.content.SharedPreferences
import androidx.room.withTransaction
import co.freno.app.ui.AppUiState
import co.freno.app.ui.UserSettings
import co.freno.core.BOGOTA
import co.freno.core.Backup
import co.freno.core.BudgetCalculator
import co.freno.core.CaptureSources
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
import co.freno.core.Ledger
import co.freno.core.LedgerMigration
import co.freno.core.LedgerSync
import co.freno.core.Dashboards
import co.freno.core.AccountKind
import co.freno.core.AccountType
import co.freno.app.ui.LedgerUi
import java.time.YearMonth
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

    /** Crea los ajustes y categorías en blanco ([Seed]) solo la primera vez que se abre la app. */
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
            db.goalDao().upsertAll(Seed.goals.map(GoalEntity::from))
        }
    }

    /**
     * Cuentas unificadas (v2): la primera vez crea las cuentas y sus saldos iniciales a partir de las
     * deudas, inversiones y categorías actuales, más la cuenta principal y el efectivo en cero. También corre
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
            // Sin ingreso configurado no hay salario que esperar: se crea al ponerlo en Ajustes.
            val salary = if (settings.monthlyIncome > 0) listOf(Seed.salary(settings.monthlyIncome, settings.payday)) else emptyList()
            insertLedger(m.accounts, m.openings, salary)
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

    // ---- Cuentas unificadas: cada registro escribe su asiento (fase 3) ----

    private suspend fun accountMap(): Map<String, Account> = db.ledgerDao().getAccounts().associate { it.id to it.toDomain() }

    private suspend fun ledgerReady(): Boolean = db.ledgerDao().countAccounts() > 0

    private suspend fun hasEntry(sourceId: String): Boolean = db.ledgerDao().getEntriesBySource(sourceId).isNotEmpty()

    /** Reemplaza el asiento de un registro, o lo quita si [entry] es null. Llamar dentro de una transacción. */
    private suspend fun replaceEntry(sourceId: String, entry: JournalEntry?) {
        if (!ledgerReady()) return
        val dao = db.ledgerDao()
        dao.deletePostingsBySource(sourceId)
        dao.deleteEntriesBySource(sourceId)
        if (entry != null) {
            require(entry.postings.sumOf { it.amount } == 0L) { "El movimiento no cuadra" }
            dao.insertEntries(listOf(JournalEntryEntity.from(entry)))
            dao.insertPostings(JournalEntryEntity.postingsOf(entry))
        }
    }

    /**
     * Crea las cuentas que falten (categorías, tarjetas o inversiones nuevas, el efectivo) y actualiza
     * nombres. Con [openNew], una deuda o inversión nueva arranca con su saldo actual como saldo inicial.
     */
    private suspend fun syncAccounts(openNew: Boolean = true) {
        if (!ledgerReady()) return
        val existing = accountMap()
        val debts = db.debtDao().getAll().map { it.toDomain() }
        val investments = db.investmentDao().getAll().map { it.toDomain() }
        val changes = LedgerSync.missingOrChanged(existing, db.categoryDao().getAll().map { it.toDomain() }, debts, investments)
        if (changes.isEmpty()) return
        db.ledgerDao().upsertAccounts(changes.map(AccountEntity::from))
        if (!openNew) return
        val today = todayInBogota().toString()
        changes.filter { it.id !in existing }.forEach { acc ->
            val balance = debts.firstOrNull { it.id == acc.linkedId && acc.type == AccountType.PASIVO }?.balance
                ?: investments.firstOrNull { it.id == acc.linkedId && acc.kind == AccountKind.INVERSION }?.balance
                ?: 0L
            if (balance != 0L) {
                val opening = Ledger.opening("apertura-${acc.id}", acc, balance, today).copy(sourceId = "apertura-${acc.id}")
                replaceEntry(opening.sourceId!!, opening)
            }
        }
    }

    /** Se llama al abrir la app, después de [ensureLedger]. */
    suspend fun syncLedgerAccounts() = db.withTransaction { syncAccounts() }

    private suspend fun categoryName(id: String): String? = db.categoryDao().getAll().firstOrNull { it.id == id }?.name

    /**
     * Escribe el asiento de un gasto. Un gasto que ya estaba confirmado antes de existir las cuentas
     * no tiene asiento (ya está en los saldos iniciales): editarlo no le crea uno.
     */
    private suspend fun syncExpenseEntry(expense: Expense, wasConfirmedWithoutEntry: Boolean) {
        if (wasConfirmedWithoutEntry) return
        replaceEntry(expense.id, LedgerSync.expense(expense, accountMap(), categoryName(expense.categoryId)))
    }

    private suspend fun isLegacyExpense(id: String): Boolean {
        val old = db.expenseDao().get(id) ?: return false
        return old.status == "confirmado" && !hasEntry(id)
    }

    /** Llega el ingreso fijo del mes (el salario) con el valor real, que puede ser distinto a la base. */
    suspend fun registerRecurringIncome(id: String, amount: Long, forMonth: YearMonth? = null) {
        db.withTransaction {
            val r = db.ledgerDao().getRecurringIncomes().firstOrNull { it.id == id }?.toDomain() ?: return@withTransaction
            val month = forMonth ?: YearMonth.from(todayInBogota())
            replaceEntry(LedgerSync.recurringSourceId(r, month), LedgerSync.recurringIncome(r, month, amount, accountMap()))
        }
    }

    /** Agrega un banco, billetera o efectivo con su saldo real de hoy. */
    suspend fun addAccount(name: String, kind: AccountKind, openingBalance: Long, chargesGmf: Boolean) {
        db.withTransaction {
            val id = CaptureSources.accountIdFor(name, accountMap().keys) ?: newId()
            val acc = Account(id, name, AccountType.ACTIVO, kind, chargesGmf = chargesGmf)
            db.ledgerDao().upsertAccounts(listOf(AccountEntity.from(acc)))
            if (openingBalance != 0L) {
                val opening = Ledger.opening("apertura-${acc.id}", acc, openingBalance, todayInBogota().toString())
                replaceEntry(opening.id, opening.copy(sourceId = opening.id))
            }
        }
    }

    /** Mueve plata entre tus cuentas (por ejemplo de BBVA a Nequi). Cobra el 4x1000 si la de origen lo cobra. */
    suspend fun transferBetweenAccounts(fromId: String, toId: String, amount: Long, note: String?) {
        db.withTransaction {
            val accounts = accountMap()
            val from = accounts[fromId] ?: return@withTransaction
            val to = accounts[toId] ?: return@withTransaction
            val id = newId()
            val entry = Ledger.transfer(id, todayInBogota().toString(), from, to, amount, note ?: "${from.name} → ${to.name}")
            replaceEntry(id, entry.copy(sourceId = id))
        }
    }

    /** Día en que se empezó a usar la app. */
    private fun createdOn(settings: SettingsEntity, today: LocalDate): LocalDate =
        runCatching { LocalDate.parse(settings.createdAt.take(10)) }.getOrDefault(today)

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
        val ledger: LedgerUi,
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
                createdOn(settings, today),
            )
        }
        val ledger = combine(
            db.ledgerDao().observeAccounts(),
            db.ledgerDao().observeEntries(),
            db.ledgerDao().observePostings(),
            db.ledgerDao().observeRecurringIncomes(),
            db.settingsDao().observe().filterNotNull(),
        ) { accountRows, entryRows, postingRows, incomeRows, settings ->
            val lines = postingRows.groupBy { it.entryId }
            val entries = entryRows.map { it.toDomain(lines[it.id].orEmpty()) }
            val accounts = accountRows.map { it.toDomain() }
            val start = LedgerSync.trackingStart(createdOn(settings, today), entries)
            val registered = entries.mapNotNull { it.sourceId }.toSet()
            LedgerUi(
                accounts = accounts,
                balances = Ledger.balances(accounts, entries),
                pendingIncomes = if (accounts.isEmpty()) emptyList() else incomeRows.map { it.toDomain() }
                    .filter { LedgerSync.isRecurringPending(it, today, start, registered) },
                recentEntries = entries.take(30),
                dashboard = if (accounts.isEmpty()) null else Dashboards.build(accounts, entries, today),
            )
        }
        val withReports = combine(
            config,
            db.reportDao().observeAll(),
            db.cardChargeDao().observeAll(),
            db.debtDao().observePayments(),
            ledger,
        ) { c, reports, charges, payments, ledgerUi ->
            Extras(
                c,
                reports.mapNotNull { runCatching { it.toDomain() }.getOrNull() },
                charges.map { it.toDomain() },
                payments.map { it.toDomain() },
                ledgerUi,
            )
        }
        combine(
            withReports,
            db.expenseDao().observeMonthAndPaused(monthPrefix),
            db.extraIncomeDao().observeMonth(monthPrefix),
            lastBackup,
            db.investmentDao().observeMovementsMonth(monthPrefix),
        ) { (c, reports, charges, payments, ledgerUi), expenseRows, incomeRows, backupDate, movementRows ->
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
                ledger = ledgerUi,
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

    /**
     * Registra un gasto y devuelve su id. [date] = fecha del gasto si no es hoy (por ejemplo, la del aviso
     * del banco).
     */
    suspend fun addExpense(
        amount: Long,
        categoryId: String,
        method: PaymentMethod,
        note: String?,
        status: ExpenseStatus,
        accountId: String? = null,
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
            accountId = if (method is PaymentMethod.Tarjeta) null else accountId,
        )
        db.withTransaction {
            db.expenseDao().insert(ExpenseEntity.from(expense))
            syncCardCharge(expense)
            syncExpenseEntry(expense, wasConfirmedWithoutEntry = false)
        }
        return expense.id
    }

    suspend fun updateExpense(expense: Expense) = db.withTransaction {
        val legacy = isLegacyExpense(expense.id)
        db.expenseDao().update(ExpenseEntity.from(expense))
        syncCardCharge(expense)
        syncExpenseEntry(expense, legacy)
    }

    suspend fun deleteExpense(id: String) = db.withTransaction {
        db.expenseDao().delete(id)
        removeCardChargeOf(id)
        replaceEntry(id, null)
    }

    suspend fun resolvePaused(expense: Expense, buy: Boolean) {
        val updated = if (buy) {
            expense.copy(status = ExpenseStatus.CONFIRMADO, date = todayInBogota().toString(), pausedUntil = null)
        } else {
            expense.copy(status = ExpenseStatus.DESCARTADO, pausedUntil = null)
        }
        db.withTransaction {
            val legacy = isLegacyExpense(updated.id)
            db.expenseDao().update(ExpenseEntity.from(updated))
            syncCardCharge(updated)
            syncExpenseEntry(updated, legacy)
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
            // Un cargo nuevo cargado a mano tiene asiento; uno viejo solo si ya lo tenía.
            if (old == null || hasEntry(saved.id)) replaceEntry(saved.id, LedgerSync.cardCharge(saved, accountMap()))
            saved.expenseId?.let { db.expenseDao().get(it) }?.toDomain()?.let { e ->
                val updated = e.copy(
                    amount = saved.amount,
                    date = saved.date,
                    method = PaymentMethod.Tarjeta(saved.debtId, saved.installments, saved.interestFree),
                )
                db.expenseDao().update(ExpenseEntity.from(updated))
                if (hasEntry(e.id)) syncExpenseEntry(updated, wasConfirmedWithoutEntry = false)
            }
        }
    }

    /** Borra un cargo del historial (el gasto, si lo hay, se conserva) y lo descuenta del saldo. */
    suspend fun deleteCardCharge(id: String) {
        db.withTransaction {
            val old = db.cardChargeDao().get(id)?.toDomain() ?: return@withTransaction
            db.cardChargeDao().delete(id)
            adjustDebtBalance(old.debtId, -balanceEffect(old))
            replaceEntry(id, null)
        }
    }

    /** Pago a una tarjeta o crédito: baja el saldo y cuenta como gasto del mes. */
    suspend fun payDebt(debtId: String, amount: Long, date: String, fromAccountId: String? = null) {
        db.withTransaction {
            val payment = DebtPayment(newId(), debtId, amount, date, extra = false, fromAccountId = fromAccountId)
            db.debtDao().insertPayment(DebtPaymentEntity.from(payment))
            adjustDebtBalance(debtId, -amount)
            replaceEntry(payment.id, LedgerSync.debtPayment(payment, accountMap()))
        }
    }

    /** Borra un pago registrado y devuelve ese valor al saldo. */
    suspend fun deleteDebtPayment(id: String) {
        db.withTransaction {
            val p = db.debtDao().getPayment(id) ?: return@withTransaction
            db.debtDao().deletePayment(id)
            adjustDebtBalance(p.debtId, p.amount)
            replaceEntry(id, null)
        }
    }

    suspend fun addExtraIncome(amount: Long, note: String?, toAccountId: String? = null, date: LocalDate? = null) {
        db.withTransaction {
            val income = ExtraIncome(newId(), amount, (date ?: todayInBogota()).toString(), note, toAccountId)
            db.extraIncomeDao().insert(ExtraIncomeEntity.from(income))
            replaceEntry(income.id, LedgerSync.extraIncome(income, accountMap()))
        }
    }

    suspend fun deleteExtraIncome(id: String) = db.withTransaction {
        db.extraIncomeDao().delete(id)
        replaceEntry(id, null)
    }

    /** Guarda el ingreso y las horas. Si cambia el ingreso, el valor base del salario cambia igual. */
    suspend fun updateSettings(settings: UserSettings) {
        db.withTransaction {
            val current = db.settingsDao().get() ?: return@withTransaction
            db.settingsDao().upsert(
                current.copy(monthlyIncome = settings.monthlyIncome, hoursWorkedPerMonth = settings.hoursWorkedPerMonth),
            )
            if (ledgerReady() && settings.monthlyIncome > 0 && settings.monthlyIncome != current.monthlyIncome) {
                val base = Seed.salary(settings.monthlyIncome, current.payday)
                val salary = db.ledgerDao().getRecurringIncomes().firstOrNull { it.id == base.id }?.toDomain()
                    ?.copy(baseAmount = settings.monthlyIncome) ?: base
                db.ledgerDao().upsertRecurringIncomes(listOf(RecurringIncomeEntity.from(salary)))
            }
        }
    }

    suspend fun saveCategory(category: Category) {
        val withId = if (category.id.isEmpty()) category.copy(id = newId()) else category
        db.withTransaction {
            db.categoryDao().upsert(CategoryEntity.from(withId))
            syncAccounts()
        }
    }

    /**
     * Cierra el mes anterior: si la app ya se usaba ese mes y no tiene reporte, lo genera y lo guarda.
     * Se llama al abrir la app, así que el 1 de cada mes aparece el reporte del mes que terminó.
     */
    suspend fun closePreviousMonthIfNeeded() {
        db.withTransaction {
            val settings = db.settingsDao().get() ?: return@withTransaction
            val today = todayInBogota()
            val createdOn = createdOn(settings, today)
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
    suspend fun saveInvestment(inv: Investment, fromAccountId: String? = null) {
        db.withTransaction {
            if (inv.id.isEmpty()) {
                val created = inv.copy(id = newId())
                db.investmentDao().upsert(InvestmentEntity.from(created))
                // La cuenta de la inversión arranca en 0: la apertura es plata que sale de tu cuenta.
                syncAccounts(openNew = false)
                if (created.balance > 0) {
                    val movement = InvestmentMovement(
                        newId(), InvestmentMovementKind.APERTURA, null, created.id, created.balance,
                        todayInBogota().toString(), accountId = fromAccountId,
                    )
                    db.investmentDao().insertMovement(InvestmentMovementEntity.from(movement))
                    replaceEntry(movement.id, LedgerSync.investmentMovement(movement, accountMap()))
                }
            } else {
                val old = db.investmentDao().get(inv.id)?.toDomain()
                db.investmentDao().upsert(InvestmentEntity.from(inv))
                syncAccounts()
                if (old != null && old.balance != inv.balance) {
                    accountMap()[co.freno.core.SystemAccounts.forInvestment(inv.id)]?.let { acc ->
                        val id = newId()
                        Ledger.adjustment(id, todayInBogota().toString(), acc, old.balance, inv.balance)
                            ?.let { replaceEntry(id, it.copy(sourceId = id)) }
                    }
                }
            }
        }
    }

    /** Suma a una cajita su rendimiento diario pendiente (dentro de una transacción abierta). */
    private suspend fun accrueOne(inv: Investment, today: LocalDate): Investment {
        val (updated, amount) = InvestmentCalculator.accrue(inv, today) ?: return inv
        val days = java.time.temporal.ChronoUnit.DAYS.between(LocalDate.parse(inv.lastAccrualDate ?: inv.startDate), today)
        db.investmentDao().upsert(InvestmentEntity.from(updated))
        val movement = InvestmentMovement(
            newId(), InvestmentMovementKind.RENDIMIENTO, null, inv.id, amount, today.toString(),
            if (days > 1) "$days días" else null,
        )
        db.investmentDao().insertMovement(InvestmentMovementEntity.from(movement))
        replaceEntry(movement.id, LedgerSync.investmentMovement(movement, accountMap()))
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
    suspend fun transfer(fromId: String?, toId: String?, amount: Long, note: String?, accountId: String? = null) {
        db.withTransaction {
            val today = todayInBogota()
            // Primero se suma el rendimiento pendiente, para que el cálculo use el saldo correcto.
            val from = fromId?.let { id -> db.investmentDao().get(id)?.toDomain()?.let { accrueOne(it, today) } }
            val to = toId?.let { id -> db.investmentDao().get(id)?.toDomain()?.let { accrueOne(it, today) } }
            val error = InvestmentCalculator.validateTransfer(from, to, amount, today)
            require(error == null) { error.orEmpty() }
            from?.let { db.investmentDao().upsert(InvestmentEntity.from(it.copy(balance = it.balance - amount))) }
            to?.let { db.investmentDao().upsert(InvestmentEntity.from(it.copy(balance = it.balance + amount))) }
            val movement = InvestmentMovement(
                newId(), InvestmentMovementKind.TRANSFERENCIA, fromId, toId, amount, today.toString(), note, accountId,
            )
            db.investmentDao().insertMovement(InvestmentMovementEntity.from(movement))
            replaceEntry(movement.id, LedgerSync.investmentMovement(movement, accountMap()))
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
                val movement = InvestmentMovement(newId(), InvestmentMovementKind.AJUSTE, null, investmentId, diff, today.toString())
                db.investmentDao().insertMovement(InvestmentMovementEntity.from(movement))
                replaceEntry(movement.id, LedgerSync.investmentMovement(movement, accountMap()))
            }
        }
    }

    /** Crea (id vacío) o actualiza una deuda. Una deuda nueva arranca con su saldo como saldo inicial. */
    suspend fun saveDebt(debt: Debt) {
        val withId = if (debt.id.isEmpty()) debt.copy(id = newId(), initialBalance = debt.balance) else debt
        db.withTransaction {
            val old = db.debtDao().get(withId.id)?.toDomain()
            db.debtDao().upsert(DebtEntity.from(withId))
            // Una deuda nueva arranca con su saldo; si se corrige el saldo a mano, queda como ajuste.
            syncAccounts()
            if (old != null && old.balance != withId.balance) {
                accountMap()[co.freno.core.SystemAccounts.forDebt(withId.id)]?.let { acc ->
                    val id = newId()
                    Ledger.adjustment(id, todayInBogota().toString(), acc, old.balance, withId.balance)
                        ?.let { replaceEntry(id, it.copy(sourceId = id)) }
                }
            }
        }
    }

    /**
     * Cuadra una cuenta con el saldo real que dice el banco o el extracto (en una deuda, lo que se debe).
     * La diferencia queda como "Ajuste de saldo", así el historial no se toca y el libro sigue cuadrando.
     * En una tarjeta, crédito o cajita también se actualiza el saldo que usan sus pantallas.
     */
    suspend fun reconcileAccount(accountId: String, realBalance: Long) {
        db.withTransaction {
            val acc = accountMap()[accountId] ?: return@withTransaction
            val linked = acc.linkedId
            when {
                linked != null && acc.type == AccountType.PASIVO ->
                    db.debtDao().get(linked)?.let { db.debtDao().upsert(it.copy(balance = realBalance)) }
                linked != null && acc.kind == AccountKind.INVERSION -> {
                    // El ajuste de la cajita ya escribe su asiento; lo que falte se corrige abajo.
                    db.investmentDao().get(linked)?.let {
                        val today = todayInBogota()
                        val inv = accrueOne(it.toDomain(), today)
                        db.investmentDao().upsert(InvestmentEntity.from(inv.copy(balance = realBalance, lastAccrualDate = today.toString())))
                    }
                }
            }
            val accounts = accountMap()
            val current = Ledger.balances(accounts.values, readEntries())[accountId] ?: 0L
            val id = newId()
            Ledger.adjustment(id, todayInBogota().toString(), acc, current, realBalance)
                ?.let { replaceEntry(id, it.copy(sourceId = id)) }
        }
    }

    companion object {
        private const val KEY_LAST_BACKUP = "ultima_copia"
    }
}
