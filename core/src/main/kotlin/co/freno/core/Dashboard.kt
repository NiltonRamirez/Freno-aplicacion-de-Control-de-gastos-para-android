package co.freno.core

import java.time.LocalDate
import java.time.YearMonth

// Datos del dashboard de cuentas (versión 2, fase 4). Todo sale de los asientos: nada se guarda aparte.

/** Una barra: una cuenta con su saldo (en una deuda, lo que se debe). */
data class AccountBar(val accountId: String, val name: String, val kind: AccountKind, val amount: Long)

/** Foto de un mes: lo que tenías, lo que debías y lo que entró y salió en el mes. */
data class MonthPoint(
    val month: YearMonth,
    val assets: Long,
    val liabilities: Long,
    val income: Long,
    val expenses: Long,
) {
    val netWorth: Long get() = assets - liabilities
}

/** Una porción de la dona de gastos. */
data class CategorySlice(val accountId: String, val name: String, val amount: Long, val share: Double)

data class Dashboard(
    val netWorth: Long,
    val assets: Long,
    val liabilities: Long,
    /** Bancos, billeteras, efectivo e inversiones, de mayor a menor saldo. */
    val assetBars: List<AccountBar>,
    /** Tarjetas y créditos, de mayor a menor deuda. */
    val debtBars: List<AccountBar>,
    /** Desde el mes en que se crearon las cuentas hasta el mes actual (máximo [Dashboards.MAX_MONTHS]). */
    val months: List<MonthPoint>,
    /** Gastos del mes actual por categoría, de mayor a menor. */
    val spending: List<CategorySlice>,
    /** Cambio del patrimonio neto contra el cierre del mes anterior; null en el primer mes. */
    val netWorthChange: Long?,
)

object Dashboards {
    const val MAX_MONTHS = 12

    /** Cuántas porciones se muestran; el resto se junta en "Otros". */
    const val MAX_SLICES = 6

    fun build(accounts: List<Account>, entries: List<JournalEntry>, today: LocalDate): Dashboard {
        val balances = Ledger.balances(accounts, entries)
        fun bars(type: AccountType) = accounts
            .filter { it.type == type && !it.archived }
            .map { AccountBar(it.id, it.name, it.kind, balances[it.id] ?: 0L) }
            .filter { it.amount != 0L }
            .sortedByDescending { it.amount }
        val assetBars = bars(AccountType.ACTIVO)
        val debtBars = bars(AccountType.PASIVO)
        val assets = accounts.filter { it.type == AccountType.ACTIVO }.sumOf { balances[it.id] ?: 0L }
        val liabilities = accounts.filter { it.type == AccountType.PASIVO }.sumOf { balances[it.id] ?: 0L }

        val current = YearMonth.from(today)
        val start = LedgerSync.ledgerStart(entries)?.let(YearMonth::from) ?: current
        val first = maxOf(start, current.minusMonths((MAX_MONTHS - 1).toLong()))
        val months = generateSequence(first) { it.plusMonths(1) }.takeWhile { it <= current }
            .map { month(accounts, entries, it) }.toList()

        return Dashboard(
            netWorth = assets - liabilities,
            assets = assets,
            liabilities = liabilities,
            assetBars = assetBars,
            debtBars = debtBars,
            months = months,
            spending = spending(accounts, entries, current),
            netWorthChange = if (start < current) (assets - liabilities) - month(accounts, entries, current.minusMonths(1)).netWorth else null,
        )
    }

    /** Saldos al cierre de [month] (o a hoy, si es el mes actual) y lo que entró y salió en él. */
    fun month(accounts: List<Account>, entries: List<JournalEntry>, month: YearMonth): MonthPoint {
        val end = month.atEndOfMonth().toString()
        val closing = Ledger.balances(accounts, entries, to = end)
        val flows = Ledger.balances(accounts, entries.filter { it.kind != EntryKind.SALDO_INICIAL }, from = month.atDay(1).toString(), to = end)
        fun sum(map: Map<String, Long>, type: AccountType, filter: (Account) -> Boolean = { true }) =
            accounts.filter { it.type == type && filter(it) }.sumOf { map[it.id] ?: 0L }
        return MonthPoint(
            month = month,
            assets = sum(closing, AccountType.ACTIVO),
            liabilities = sum(closing, AccountType.PASIVO),
            // Los ajustes de saldo no son ingresos reales.
            income = sum(flows, AccountType.INGRESO) { it.id != SystemAccounts.AJUSTE },
            expenses = sum(flows, AccountType.GASTO),
        )
    }

    /** Gastos de [month] por cuenta de gasto (categorías, 4x1000, intereses…). */
    fun spending(accounts: List<Account>, entries: List<JournalEntry>, month: YearMonth): List<CategorySlice> {
        val flows = Ledger.balances(accounts, entries, from = month.atDay(1).toString(), to = month.atEndOfMonth().toString())
        val items = accounts.filter { it.type == AccountType.GASTO }
            .map { it to (flows[it.id] ?: 0L) }
            .filter { it.second > 0 }
            .sortedByDescending { it.second }
        val total = items.sumOf { it.second }
        if (total == 0L) return emptyList()
        val shown = if (items.size > MAX_SLICES) items.take(MAX_SLICES - 1) else items
        val rest = items.drop(shown.size).sumOf { it.second }
        return shown.map { (a, v) -> CategorySlice(a.id, a.name, v, v.toDouble() / total) } +
            listOfNotNull(rest.takeIf { it > 0 }?.let { CategorySlice("otros", "Otros", it, it.toDouble() / total) })
    }
}
