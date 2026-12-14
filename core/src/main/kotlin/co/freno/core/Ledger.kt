package co.freno.core

import kotlinx.serialization.Serializable

// Cuentas unificadas con partida doble (versión 2, fase 1).
//
// Cada movimiento de plata es un asiento con dos o más líneas que siempre suman cero.
// Una línea positiva es un "entra a" (débito) y una negativa un "sale de" (crédito).
// El saldo de una cuenta no se guarda: se calcula sumando sus líneas, así siempre cuadra.
// En pantalla se usa lenguaje simple ("sale de BBVA, entra a Comida"), no jerga contable.

enum class AccountType {
    /** Lo que tienes: bancos, billeteras, efectivo, cajitas, CDT. */
    ACTIVO,

    /** Lo que debes: tarjetas y créditos. */
    PASIVO,

    /** De dónde llega la plata: salario, ingresos extra, rendimientos. */
    INGRESO,

    /** En qué se va la plata: las categorías, el 4x1000, intereses y cuotas de manejo. */
    GASTO,

    /** Saldo inicial: la contrapartida de los saldos con los que arranca cada cuenta. */
    PATRIMONIO,
}

enum class AccountKind { BANCO, BILLETERA, EFECTIVO, INVERSION, TARJETA, CREDITO, OTRA }

@Serializable
data class Account(
    val id: String,
    val name: String,
    val type: AccountType,
    val kind: AccountKind = AccountKind.OTRA,
    val institution: String? = null,
    /** La cuenta cobra el 4x1000 en cada salida de plata. */
    val chargesGmf: Boolean = false,
    /** Deuda, inversión o categoría de Freno que representa esta cuenta, si aplica. */
    val linkedId: String? = null,
    val archived: Boolean = false,
)

/** Una línea del asiento. [amount] positivo = entra a la cuenta (débito); negativo = sale (crédito). */
@Serializable
data class Posting(val accountId: String, val amount: Long)

enum class EntryKind { SALDO_INICIAL, GASTO, INGRESO, TRANSFERENCIA, PAGO_DEUDA, CARGO_FINANCIERO, AJUSTE }

@Serializable
data class JournalEntry(
    val id: String,
    /** Fecha del movimiento (ISO yyyy-MM-dd, hora de Bogotá). */
    val date: String,
    val description: String,
    val kind: EntryKind,
    val postings: List<Posting>,
    /** Registro de Freno que originó el asiento (gasto, pago, ingreso extra…), si aplica. */
    val sourceId: String? = null,
)

/** Cuentas fijas que la app crea siempre. */
object SystemAccounts {
    const val SALDO_INICIAL = "sys-saldo-inicial"
    const val SALARIO = "sys-ingreso-salario"
    const val INGRESO_EXTRA = "sys-ingreso-extra"
    const val RENDIMIENTOS = "sys-ingreso-rendimientos"
    const val GMF = "sys-gasto-4x1000"
    const val FINANCIERO = "sys-gasto-financiero"
    const val AJUSTE = "sys-ajuste"
    const val OTROS = "sys-gasto-otros"

    val all = listOf(
        Account(SALDO_INICIAL, "Saldo inicial", AccountType.PATRIMONIO),
        Account(SALARIO, "Salario", AccountType.INGRESO),
        Account(INGRESO_EXTRA, "Ingresos extra", AccountType.INGRESO),
        Account(RENDIMIENTOS, "Rendimientos", AccountType.INGRESO),
        Account(GMF, "4x1000", AccountType.GASTO),
        Account(FINANCIERO, "Intereses y cuotas de manejo", AccountType.GASTO),
        // Diferencias al conciliar con el saldo real del banco. Neto: positivo = sobró plata.
        Account(AJUSTE, "Ajustes de saldo", AccountType.INGRESO),
        // Compras cargadas a mano en el historial de una tarjeta, sin categoría.
        Account(OTROS, "Otros gastos", AccountType.GASTO),
    )

    /** Id de la cuenta de gasto de una categoría. */
    fun forCategory(categoryId: String) = "gasto-$categoryId"
    fun forDebt(debtId: String) = "deuda-$debtId"
    fun forInvestment(investmentId: String) = "inv-$investmentId"
}

class LedgerException(message: String) : IllegalArgumentException(message)

object Ledger {
    /** Gravamen a los movimientos financieros: 4 por cada 1.000. */
    fun gmf(amount: Long): Long = Money.round(amount * 4.0 / 1000.0)

    /** Lanza [LedgerException] si el asiento no cuadra o usa cuentas que no existen. */
    fun validate(entry: JournalEntry, accounts: Map<String, Account>) {
        if (entry.postings.size < 2) throw LedgerException("Un movimiento necesita al menos dos cuentas")
        if (entry.postings.any { it.amount == 0L }) throw LedgerException("Hay una línea en cero")
        val total = entry.postings.sumOf { it.amount }
        if (total != 0L) throw LedgerException("El movimiento no cuadra: sobran ${Money.format(total)}")
        entry.postings.forEach { p ->
            val acc = accounts[p.accountId] ?: throw LedgerException("No existe la cuenta ${p.accountId}")
            if (acc.archived) throw LedgerException("La cuenta ${acc.name} está archivada")
        }
    }

    /**
     * Saldo de cada cuenta con su signo natural: lo que tienes en un activo, lo que debes en un pasivo,
     * lo que llegó en un ingreso y lo que se gastó en un gasto. Con [from]/[to] (inclusivos) suma solo
     * los movimientos de ese rango; sirve para los gastos e ingresos de un mes.
     */
    fun balances(
        accounts: Collection<Account>,
        entries: Collection<JournalEntry>,
        from: String? = null,
        to: String? = null,
    ): Map<String, Long> {
        val raw = HashMap<String, Long>()
        entries.asSequence()
            .filter { (from == null || it.date >= from) && (to == null || it.date <= to) }
            .flatMap { it.postings.asSequence() }
            .forEach { raw[it.accountId] = (raw[it.accountId] ?: 0L) + it.amount }
        return accounts.associate { a ->
            val sum = raw[a.id] ?: 0L
            a.id to if (a.type == AccountType.ACTIVO || a.type == AccountType.GASTO) sum else -sum
        }
    }

    /** Patrimonio neto: lo que tienes menos lo que debes. */
    fun netWorth(accounts: Collection<Account>, balances: Map<String, Long>): Long =
        accounts.sumOf { a ->
            when (a.type) {
                AccountType.ACTIVO -> balances[a.id] ?: 0L
                AccountType.PASIVO -> -(balances[a.id] ?: 0L)
                else -> 0L
            }
        }

    /**
     * Comprueba que el libro entero cuadra: la suma de todas las líneas es cero y lo que tienes menos
     * lo que debes es igual al saldo inicial más ingresos menos gastos.
     */
    fun isBalanced(accounts: Collection<Account>, entries: Collection<JournalEntry>): Boolean {
        if (entries.sumOf { e -> e.postings.sumOf { it.amount } } != 0L) return false
        val b = balances(accounts, entries)
        fun total(t: AccountType) = accounts.filter { it.type == t }.sumOf { b[it.id] ?: 0L }
        return netWorth(accounts, b) ==
            total(AccountType.PATRIMONIO) + total(AccountType.INGRESO) - total(AccountType.GASTO)
    }

    // --- Constructores de asientos -------------------------------------------------------------

    /** Saldo con el que arranca una cuenta. En un pasivo, [balance] es lo que se debe. */
    fun opening(id: String, account: Account, balance: Long, date: String): JournalEntry {
        val signed = if (account.type == AccountType.PASIVO) -balance else balance
        return JournalEntry(
            id, date, "Saldo inicial de ${account.name}", EntryKind.SALDO_INICIAL,
            listOf(Posting(account.id, signed), Posting(SystemAccounts.SALDO_INICIAL, -signed)),
        )
    }

    /**
     * Un gasto pagado desde [from]: un banco o efectivo (baja su saldo) o una tarjeta (sube la deuda).
     * Si la cuenta cobra 4x1000, se agrega la línea del impuesto.
     */
    fun expense(
        id: String, date: String, from: Account, expenseAccountId: String, amount: Long,
        description: String, sourceId: String? = null,
    ): JournalEntry {
        requirePositive(amount)
        val lines = mutableListOf(Posting(expenseAccountId, amount), Posting(from.id, -amount))
        addGmf(lines, from, amount)
        return JournalEntry(id, date, description, EntryKind.GASTO, lines, sourceId)
    }

    /** Plata que llega a [to] desde una cuenta de ingreso (salario, extra, rendimientos). */
    fun income(
        id: String, date: String, to: Account, incomeAccountId: String, amount: Long,
        description: String, sourceId: String? = null,
    ): JournalEntry {
        requirePositive(amount)
        return JournalEntry(
            id, date, description, EntryKind.INGRESO,
            listOf(Posting(to.id, amount), Posting(incomeAccountId, -amount)), sourceId,
        )
    }

    /** Mover plata entre tus cuentas (por ejemplo, de BBVA a Nequi o a una cajita). */
    fun transfer(id: String, date: String, from: Account, to: Account, amount: Long, description: String): JournalEntry {
        requirePositive(amount)
        if (from.id == to.id) throw LedgerException("La cuenta de origen y la de destino son la misma")
        val lines = mutableListOf(Posting(to.id, amount), Posting(from.id, -amount))
        addGmf(lines, from, amount)
        return JournalEntry(id, date, description, EntryKind.TRANSFERENCIA, lines)
    }

    /** Pagar una tarjeta o un crédito desde una cuenta: baja la deuda y baja el saldo de la cuenta. */
    fun payDebt(
        id: String, date: String, from: Account, debt: Account, amount: Long, sourceId: String? = null,
    ): JournalEntry {
        requirePositive(amount)
        if (debt.type != AccountType.PASIVO) throw LedgerException("${debt.name} no es una deuda")
        val lines = mutableListOf(Posting(debt.id, amount), Posting(from.id, -amount))
        addGmf(lines, from, amount)
        return JournalEntry(id, date, "Pago a ${debt.name}", EntryKind.PAGO_DEUDA, lines, sourceId)
    }

    /** Intereses o cuota de manejo copiados del extracto: suben la deuda y son gasto financiero. */
    fun financialCharge(id: String, date: String, debt: Account, amount: Long, description: String): JournalEntry {
        requirePositive(amount)
        return JournalEntry(
            id, date, description, EntryKind.CARGO_FINANCIERO,
            listOf(Posting(SystemAccounts.FINANCIERO, amount), Posting(debt.id, -amount)),
        )
    }

    /**
     * Conciliar: el banco dice [realBalance] y Freno tiene [currentBalance]. Devuelve el asiento que
     * corrige la diferencia, o null si ya cuadran. En un pasivo, los saldos son lo que se debe.
     */
    fun adjustment(id: String, date: String, account: Account, currentBalance: Long, realBalance: Long): JournalEntry? {
        val diff = realBalance - currentBalance
        if (diff == 0L) return null
        val signed = if (account.type == AccountType.PASIVO) -diff else diff
        return JournalEntry(
            id, date, "Ajuste de saldo de ${account.name}", EntryKind.AJUSTE,
            listOf(Posting(account.id, signed), Posting(SystemAccounts.AJUSTE, -signed)),
        )
    }

    private fun addGmf(lines: MutableList<Posting>, from: Account, amount: Long) {
        if (!from.chargesGmf || from.type != AccountType.ACTIVO) return
        val tax = gmf(amount)
        if (tax > 0) {
            lines += Posting(SystemAccounts.GMF, tax)
            lines += Posting(from.id, -tax)
        }
    }

    private fun requirePositive(amount: Long) {
        if (amount <= 0) throw LedgerException("El valor debe ser mayor que cero")
    }
}

/** Un ingreso fijo (el salario) con un valor base que se puede cambiar antes de aplicarlo cada mes. */
@Serializable
data class RecurringIncome(
    val id: String,
    val name: String,
    /** Valor estimado. Al aplicarlo el usuario confirma o corrige el valor real del mes. */
    val baseAmount: Long,
    val toAccountId: String,
    /** Día del mes en que llega (1–31; en meses más cortos, el último día). */
    val day: Int,
    val incomeAccountId: String = SystemAccounts.SALARIO,
)

/**
 * Arma las cuentas y los saldos iniciales a partir de lo que Freno ya tiene: tarjetas y créditos
 * pasan a ser pasivos, las inversiones activos y cada categoría una cuenta de gasto. Los bancos,
 * billeteras y efectivo los da el usuario con su saldo real a la [date] de corte.
 */
object LedgerMigration {
    data class Result(val accounts: List<Account>, val openings: List<JournalEntry>)

    fun fromExisting(
        date: String,
        categories: List<Category>,
        debts: List<Debt>,
        investments: List<Investment>,
        cashAccounts: List<Pair<Account, Long>>,
    ): Result {
        val accounts = mutableListOf<Account>()
        val openings = mutableListOf<JournalEntry>()
        accounts += SystemAccounts.all
        categories.forEach {
            accounts += Account(SystemAccounts.forCategory(it.id), it.name, AccountType.GASTO, linkedId = it.id, archived = it.archived)
        }
        fun open(account: Account, balance: Long) {
            accounts += account
            if (balance != 0L) openings += Ledger.opening("apertura-${account.id}", account, balance, date)
        }
        cashAccounts.forEach { (acc, balance) -> open(acc, balance) }
        debts.filter { !it.archived }.forEach { d ->
            val kind = if (d.kind == DebtKind.TARJETA) AccountKind.TARJETA else AccountKind.CREDITO
            open(Account(SystemAccounts.forDebt(d.id), d.name, AccountType.PASIVO, kind, linkedId = d.id), d.balance)
        }
        investments.filter { !it.archived }.forEach { i ->
            open(Account(SystemAccounts.forInvestment(i.id), i.name, AccountType.ACTIVO, AccountKind.INVERSION, i.institution, linkedId = i.id), i.balance)
        }
        return Result(accounts, openings)
    }
}
