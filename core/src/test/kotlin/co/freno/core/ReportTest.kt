package co.freno.core

import java.time.LocalDate
import java.time.YearMonth
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ReportTest {
    private val dic = YearMonth.of(2026, 12)

    private fun gasto(id: String, amount: Long, cat: String, date: String, status: ExpenseStatus = ExpenseStatus.CONFIRMADO, method: PaymentMethod = PaymentMethod.Efectivo) =
        Expense(id, amount, cat, method, null, date, status, null, date)

    private val expenses = listOf(
        gasto("1", 50_000, "gustos", "2026-12-03"),
        gasto("2", 120_000, "gustos", "2026-12-10", method = PaymentMethod.Tarjeta("tarjeta-b", 1)),
        gasto("3", 30_000, "transporte", "2026-12-11"),
        gasto("4", 200_000, "comida", "2026-12-12"), // categoría fija: no suma al gasto variable
        gasto("5", 80_000, "gustos", "2026-12-13", ExpenseStatus.DESCARTADO),
        gasto("6", 90_000, "gustos", "2026-12-14", ExpenseStatus.PAUSADO),
        gasto("7", 999_000, "gustos", "2026-11-30"), // otro mes
    )
    private val cajita = Investment("c1", "Cajita", null, InvestmentType.CAJITA, 1_000_000, 0.10, "2026-12-01")
    private val movements = listOf(
        InvestmentMovement("m1", InvestmentMovementKind.APERTURA, null, "c1", 1_000_000, "2026-12-01"),
        InvestmentMovement("m2", InvestmentMovementKind.RENDIMIENTO, null, "c1", 7_900, "2026-12-31"),
    )

    private fun build(debts: List<Debt> = Sample.debts, previous: MonthlyReport? = null) = ReportBuilder.build(
        dic, "2027-01-01T08:00:00-05:00", false, Sample.MONTHLY_INCOME, Sample.categories, debts, Sample.goals,
        expenses, listOf(ExtraIncome("i1", 1_000_000, "2026-12-20", "Prima")), listOf(cajita), movements, previous,
    )

    @Test fun sumasDelMes() {
        val r = build()
        assertEquals("2026-12", r.month)
        assertEquals(1_000_000, r.extraIncome)
        assertEquals(485_000, r.freeMonth) // −515.000 + 1.000.000
        assertEquals(200_000, r.variableSpent) // 50.000 + 120.000 + 30.000
        assertEquals(285_000, r.leftover)
        assertEquals(400_000, r.totalSpent) // incluye Comida
        assertEquals(120_000, r.cardSpent)
        assertEquals(80_000, r.avoidedAmount)
        assertEquals(1, r.avoidedCount)
        assertEquals(listOf("comida", "gustos", "transporte"), r.spendingByCategory.map { it.categoryId })
        assertEquals(170_000, r.spendingByCategory[1].amount)
    }

    @Test fun deudasInteresesYPatrimonio() {
        val r = build()
        assertEquals(22_000_000, r.debtTotal)
        assertNull(r.interestPaid) // ninguna tasa cargada
        assertEquals(3, r.debtsWithoutRate)
        assertEquals(7_900, r.interestEarned)
        assertEquals(1_000_000 - 22_000_000, r.netWorth)
        assertNull(r.netWorthChange)

        val withRate = Sample.debts.map { if (it.id == "tarjeta-b") it.copy(rateEM = 0.02) else it }
        assertEquals(80_000, build(withRate).interestPaid) // 4.000.000 · 2 %
    }

    @Test fun comparaConElMesAnterior() {
        val previous = build().copy(month = "2026-11", debtTotal = 23_000_000, netWorth = -21_500_000)
        val r = build(previous = previous)
        assertEquals(22_000_000 - 23_000_000, r.debtChange)
        assertEquals((1_000_000 - 22_000_000) - (-21_500_000), r.netWorthChange)
        assertTrue(ReportBuilder.highlights(r).any { "patrimonio neto" in it })
    }

    @Test fun queMesCerrar() {
        val creado = LocalDate.of(2026, 12, 2)
        assertNull(ReportBuilder.monthToClose(LocalDate.of(2026, 12, 20), creado, emptySet()))
        assertEquals(dic, ReportBuilder.monthToClose(LocalDate.of(2027, 1, 1), creado, emptySet()))
        assertNull(ReportBuilder.monthToClose(LocalDate.of(2027, 1, 5), creado, setOf("2026-12")))
    }

    @Test fun textosDelReporte() {
        val r = build()
        assertEquals("Diciembre de 2026", ReportBuilder.monthName(r.month))
        val h = ReportBuilder.highlights(r)
        assertEquals("Te sobraron $ 285.000 del libre del mes.", h[0])
        assertEquals("Tu mayor gasto fue 🍲 Comida: $ 200.000.", h[1])
        assertEquals("El freno te evitó $ 80.000 en 1 compra.", h[2])
        val titles = ReportBuilder.sections(r).map { it.title }
        assertEquals(listOf("Ingresos", "Compromisos del mes", "Gastos registrados", "El freno", "Deudas", "Inversiones", "Patrimonio neto"), titles)
    }

    @Test fun elReporteViajaEnLaCopia() {
        val b = Backup(
            exportedAt = "2027-01-01",
            settings = BackupSettings(Sample.MONTHLY_INCOME, 1, 192, createdAt = "2026-12-01"),
            monthlyReports = listOf(build()),
        )
        assertEquals(b, BackupCodec.decode(BackupCodec.encode(b)))
    }
}
