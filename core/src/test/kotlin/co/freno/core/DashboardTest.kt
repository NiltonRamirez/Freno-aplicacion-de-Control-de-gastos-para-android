package co.freno.core

import java.time.LocalDate
import java.time.YearMonth
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DashboardTest {
    private val cajita = Investment("c1", "Cajita Nu", "Nu", InvestmentType.CAJITA, 20_000, 0.09, "2026-12-01")
    private val m = LedgerMigration.fromExisting("2026-12-08", Sample.categories, Sample.debts, listOf(cajita), Sample.cashAccounts)
    private val acc = m.accounts.associateBy { it.id }
    private val bbva = acc.getValue(Seed.MAIN_ACCOUNT_ID)
    private val visa = acc.getValue(SystemAccounts.forDebt("tarjeta-b"))

    private val movimientos = listOf(
        Ledger.expense("e1", "2026-12-10", bbva, SystemAccounts.forCategory("comida"), 100_000, "Mercado"),
        Ledger.expense("e2", "2026-12-11", visa, SystemAccounts.forCategory("gustos"), 50_000, "Regalo"),
        Ledger.income("s1", "2027-01-01", bbva, SystemAccounts.SALARIO, 4_500_000, "Salario"),
        Ledger.payDebt("p1", "2027-01-02", bbva, visa, 400_000),
        Ledger.expense("e3", "2027-01-03", bbva, SystemAccounts.forCategory("comida"), 200_000, "Mercado"),
    )
    private val entries = m.openings + movimientos

    @Test fun primerMesSinComparacion() {
        val d = Dashboards.build(m.accounts, entries.filter { it.date < "2027-01-01" }, LocalDate.of(2026, 12, 20))
        assertEquals(1, d.months.size)
        assertNull(d.netWorthChange)
        // Banco 200.000, Nequi 150.000, cajita 20.000; la tarjeta debe 4.050.000.
        assertEquals(200_000L + 150_000 + 20_000, d.assets)
        assertEquals(d.assets - d.liabilities, d.netWorth)
        assertEquals(listOf(Seed.MAIN_ACCOUNT_ID, "nequi", SystemAccounts.forInvestment("c1")), d.assetBars.map { it.accountId })
        assertTrue(d.assetBars.none { it.amount == 0L }) // Nu y efectivo en 0 no se dibujan
        assertEquals(SystemAccounts.forDebt("tarjeta-a"), d.debtBars.first().accountId)
        // Diciembre: los saldos iniciales no cuentan como ingresos ni gastos.
        assertEquals(0L, d.months.single().income)
        assertEquals(150_000L, d.months.single().expenses)
    }

    @Test fun evolucionYGastosDelMes() {
        val d = Dashboards.build(m.accounts, entries, LocalDate.of(2027, 1, 15))
        assertEquals(listOf(YearMonth.of(2026, 12), YearMonth.of(2027, 1)), d.months.map { it.month })
        val enero = d.months.last()
        assertEquals(4_500_000L, enero.income)
        assertEquals(200_000L, enero.expenses)
        // El pago a la tarjeta no cambia el patrimonio: solo el salario menos el mercado.
        assertEquals(4_500_000L - 200_000, d.netWorthChange)
        assertEquals(d.netWorth, enero.netWorth)
        val slice = d.spending.single()
        assertEquals("Comida", slice.name)
        assertEquals(1.0, slice.share)
    }

    @Test fun juntaLasCategoriasPequenasEnOtros() {
        val cats = (1..8).map { Category("c$it", "Cat $it", "•", CategoryKind.VARIABLE, 0) }
        val mm = LedgerMigration.fromExisting("2027-01-01", cats, emptyList(), emptyList(), Sample.cashAccounts)
        val b = mm.accounts.first { it.id == Seed.MAIN_ACCOUNT_ID }
        val gastos = cats.mapIndexed { i, c ->
            Ledger.expense("g$i", "2027-01-05", b, SystemAccounts.forCategory(c.id), (i + 1) * 1_000L, c.name)
        }
        val s = Dashboards.spending(mm.accounts, mm.openings + gastos, YearMonth.of(2027, 1))
        assertEquals(Dashboards.MAX_SLICES, s.size)
        assertEquals("Otros", s.last().name)
        assertEquals(1_000L + 2_000 + 3_000, s.last().amount)
        assertEquals(1.0, s.sumOf { it.share }, 1e-9)
    }
}
