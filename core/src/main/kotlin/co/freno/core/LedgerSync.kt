package co.freno.core

import java.time.LocalDate
import java.time.YearMonth

/**
 * Traduce cada registro de Freno (gasto, pago, ingreso, movimiento de inversión…) a su asiento.
 * El asiento lleva el id del registro en [JournalEntry.sourceId] y un id fijo derivado de él, así
 * editar o borrar el registro reemplaza o quita su asiento sin duplicar nada.
 *
 * Devuelve null cuando el registro no mueve plata (un gasto en pausa) o falta alguna cuenta.
 */
object LedgerSync {
    fun entryId(sourceId: String) = "src-$sourceId"

    /** Cuenta de la que sale un gasto: la tarjeta, o la cuenta elegida (por defecto efectivo o la principal). */
    fun sourceAccountId(e: Expense): String = when (val m = e.method) {
        is PaymentMethod.Tarjeta -> SystemAccounts.forDebt(m.debtId)
        PaymentMethod.Efectivo -> e.accountId ?: Seed.EFECTIVO_ID
        PaymentMethod.Debito -> e.accountId ?: Seed.MAIN_ACCOUNT_ID
    }

    fun expense(e: Expense, accounts: Map<String, Account>, categoryName: String?): JournalEntry? {
        if (e.status != ExpenseStatus.CONFIRMADO || e.amount <= 0) return null
        val from = accounts[sourceAccountId(e)] ?: return null
        val to = SystemAccounts.forCategory(e.categoryId).takeIf { it in accounts } ?: SystemAccounts.OTROS
        val description = e.note ?: categoryName ?: "Gasto"
        return Ledger.expense(entryId(e.id), e.date, from, to, e.amount, description, e.id)
    }

    fun debtPayment(p: DebtPayment, accounts: Map<String, Account>): JournalEntry? {
        if (p.amount <= 0) return null
        val from = accounts[p.fromAccountId ?: Seed.MAIN_ACCOUNT_ID] ?: return null
        val debt = accounts[SystemAccounts.forDebt(p.debtId)] ?: return null
        return Ledger.payDebt(entryId(p.id), p.date, from, debt, p.amount, p.id)
    }

    fun extraIncome(i: ExtraIncome, accounts: Map<String, Account>): JournalEntry? {
        if (i.amount <= 0) return null
        val to = accounts[i.toAccountId ?: Seed.MAIN_ACCOUNT_ID] ?: return null
        return Ledger.income(entryId(i.id), i.date, to, SystemAccounts.INGRESO_EXTRA, i.amount, i.note ?: "Ingreso extra", i.id)
    }

    /**
     * Una compra cargada a mano en el historial de una tarjeta. Solo las compras nuevas suben la deuda:
     * las que venían del extracto ya están en el saldo, y las que salieron de un gasto tienen el asiento del gasto.
     */
    fun cardCharge(c: CardCharge, accounts: Map<String, Account>): JournalEntry? {
        if (c.asOf != null || c.expenseId != null || c.amount <= 0) return null
        val card = accounts[SystemAccounts.forDebt(c.debtId)] ?: return null
        return Ledger.expense(entryId(c.id), c.date, card, SystemAccounts.OTROS, c.amount, c.description, c.id)
    }

    /** Movimientos de cajitas y CDT. "Tu cuenta" es [InvestmentMovement.accountId] (por defecto la principal). */
    fun investmentMovement(m: InvestmentMovement, accounts: Map<String, Account>): JournalEntry? {
        if (m.amount == 0L) return null
        fun inv(id: String?) = id?.let { accounts[SystemAccounts.forInvestment(it)] }
        val mine = accounts[m.accountId ?: Seed.MAIN_ACCOUNT_ID]
        val id = entryId(m.id)
        return when (m.kind) {
            InvestmentMovementKind.APERTURA, InvestmentMovementKind.TRANSFERENCIA -> {
                val from = if (m.fromId == null) mine else inv(m.fromId)
                val to = if (m.toId == null) mine else inv(m.toId)
                if (from == null || to == null || from.id == to.id || m.amount < 0) return null
                Ledger.transfer(id, m.date, from, to, m.amount, m.note ?: "Mover a ${to.name}").copy(sourceId = m.id)
            }
            InvestmentMovementKind.RENDIMIENTO -> {
                val to = inv(m.toId) ?: return null
                if (m.amount < 0) return null
                Ledger.income(id, m.date, to, SystemAccounts.RENDIMIENTOS, m.amount, "Rendimiento de ${to.name}", m.id)
            }
            InvestmentMovementKind.AJUSTE -> {
                val target = inv(m.toId) ?: return null
                Ledger.adjustment(id, m.date, target, 0, m.amount)?.copy(sourceId = m.id)
            }
        }
    }

    /** Id del asiento del ingreso fijo de un mes, para no registrarlo dos veces. */
    fun recurringSourceId(r: RecurringIncome, month: YearMonth) = "${r.id}-$month"

    /** Día en que llega el ingreso fijo ese mes (en meses cortos, el último día). */
    fun recurringDate(r: RecurringIncome, month: YearMonth): LocalDate = month.atDay(r.day.coerceIn(1, month.lengthOfMonth()))

    /**
     * El ingreso fijo de este mes está pendiente si ya pasó su día, no se ha registrado, y llega
     * después de que se crearon las cuentas (el de antes ya está en los saldos iniciales).
     */
    fun isRecurringPending(r: RecurringIncome, today: LocalDate, ledgerStart: LocalDate?, registered: Set<String>): Boolean {
        val month = YearMonth.from(today)
        val date = recurringDate(r, month)
        if (today < date) return false
        if (ledgerStart != null && date < ledgerStart) return false
        return recurringSourceId(r, month) !in registered
    }

    fun recurringIncome(r: RecurringIncome, month: YearMonth, amount: Long, accounts: Map<String, Account>): JournalEntry? {
        if (amount <= 0) return null
        val to = accounts[r.toAccountId] ?: return null
        val source = recurringSourceId(r, month)
        return Ledger.income(entryId(source), recurringDate(r, month).toString(), to, r.incomeAccountId, amount, "${r.name} de $month", source)
    }

    /**
     * Cuentas que deben existir según los datos de Freno: las fijas, una por categoría, deuda e
     * inversión, y el efectivo. Devuelve las que faltan o cambiaron de nombre o de estado, para guardarlas.
     */
    fun missingOrChanged(
        existing: Map<String, Account>,
        categories: List<Category>,
        debts: List<Debt>,
        investments: List<Investment>,
    ): List<Account> {
        val wanted = buildList {
            addAll(SystemAccounts.all)
            add(Seed.cashAccounts.first { it.first.id == Seed.EFECTIVO_ID }.first)
            categories.forEach {
                add(Account(SystemAccounts.forCategory(it.id), it.name, AccountType.GASTO, linkedId = it.id, archived = it.archived))
            }
            debts.forEach { d ->
                val kind = if (d.kind == DebtKind.TARJETA) AccountKind.TARJETA else AccountKind.CREDITO
                add(Account(SystemAccounts.forDebt(d.id), d.name, AccountType.PASIVO, kind, linkedId = d.id, archived = d.archived))
            }
            investments.forEach { i ->
                add(
                    Account(
                        SystemAccounts.forInvestment(i.id), i.name, AccountType.ACTIVO, AccountKind.INVERSION, i.institution,
                        linkedId = i.id, archived = i.archived,
                    ),
                )
            }
        }
        return wanted.mapNotNull { w ->
            val old = existing[w.id]
            when {
                old == null -> w
                old.linkedId == null -> null // cuentas fijas y de efectivo: se respetan como estén
                old.name != w.name || old.archived != w.archived -> old.copy(name = w.name, archived = w.archived)
                else -> null
            }
        }
    }

    /**
     * Desde cuándo se preguntan los ingresos fijos: desde que se empezó a usar la app o desde los saldos
     * iniciales, lo que sea primero. Una instalación nueva arranca en cero y no tiene saldos iniciales.
     */
    fun trackingStart(createdOn: LocalDate, entries: Collection<JournalEntry>): LocalDate =
        listOfNotNull(createdOn, ledgerStart(entries)).min()

    /** Primer día del libro: la fecha de los saldos iniciales. */
    fun ledgerStart(entries: Collection<JournalEntry>): LocalDate? =
        entries.filter { it.kind == EntryKind.SALDO_INICIAL }.minOfOrNull { it.date }?.let(LocalDate::parse)
}
