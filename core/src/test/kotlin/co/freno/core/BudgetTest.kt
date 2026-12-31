package co.freno.core

import java.time.LocalDate
import java.time.ZoneOffset
import java.time.ZonedDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BudgetTest {
    private fun seedBudget(today: LocalDate, expenses: List<Expense> = emptyList(), income: Long = Sample.MONTHLY_INCOME) =
        BudgetCalculator.compute(income, Sample.categories, Sample.debts, Sample.goals, expenses, today)

    private fun gasto(amount: Long, date: String, category: String = "gustos", status: ExpenseStatus = ExpenseStatus.CONFIRMADO) =
        Expense("e-$amount-$date", amount, category, PaymentMethod.Efectivo, date = date, status = status, createdAt = date)

    @Test fun losDatosDeEjemploDanDeficit() {
        val b = seedBudget(LocalDate.of(2026, 12, 2))
        assertEquals(1_650_000, b.fixedCommitments)
        assertEquals(3_365_000, b.debtPayments)
        assertEquals(-515_000, b.freeMonth)
        assertTrue(b.isRescueMode)
        assertEquals(515_000, b.deficit)
        assertEquals(0, b.dailyBudget)
    }

    @Test fun deudaEliminadaNoCuentaEnElPresupuesto() {
        val debts = Sample.debts.map { if (it.id == "tarjeta-b") it.copy(balance = 0, archived = true) else it }
        val b = BudgetCalculator.compute(Sample.MONTHLY_INCOME, Sample.categories, debts, Sample.goals, emptyList(), LocalDate.of(2026, 12, 2))
        assertEquals(3_365_000 - 400_000 - 5_000, b.debtPayments)
        assertEquals(-515_000 + 405_000, b.freeMonth)
    }

    @Test fun diasRestantesIncluyeHoy() {
        assertEquals(31, BudgetCalculator.daysRemaining(LocalDate.of(2026, 12, 1)))
        assertEquals(16, BudgetCalculator.daysRemaining(LocalDate.of(2026, 12, 16)))
        assertEquals(1, BudgetCalculator.daysRemaining(LocalDate.of(2026, 12, 31)))
        assertEquals(28, BudgetCalculator.daysRemaining(LocalDate.of(2027, 2, 1)))
    }

    @Test fun presupuestoDiarioPrimerDiaMitadYUltimo() {
        // Con 5.239.000 de ingreso el libre del mes es 224.000.
        val income = 5_239_000L
        assertEquals(224_000, seedBudget(LocalDate.of(2026, 12, 1), income = income).freeMonth)
        assertEquals(7_225, seedBudget(LocalDate.of(2026, 12, 1), income = income).dailyBudget) // 224000/31
        assertEquals(14_000, seedBudget(LocalDate.of(2026, 12, 16), income = income).dailyBudget) // 224000/16
        assertEquals(224_000, seedBudget(LocalDate.of(2026, 12, 31), income = income).dailyBudget)
    }

    @Test fun soloCuentanGastosVariablesConfirmadosDelMes() {
        val income = 5_239_000L
        val expenses = listOf(
            gasto(20_000, "2026-12-01"),
            gasto(50_000, "2026-12-02", status = ExpenseStatus.PAUSADO),
            gasto(30_000, "2026-12-02", status = ExpenseStatus.DESCARTADO),
            gasto(99_000, "2026-11-30"),
            gasto(10_000, "2026-12-02", category = "comida"), // fija: ya está en compromisos
        )
        val b = seedBudget(LocalDate.of(2026, 12, 2), expenses, income)
        assertEquals(20_000, b.variableSpent)
        assertEquals(204_000, b.remainingMonth)
        assertEquals(6_800, b.dailyBudget) // 204000/30
    }

    @Test fun cambioDeMesALaMedianocheDeBogota() {
        // 1 de enero 04:59 UTC = 31 de diciembre 23:59 en Bogotá (UTC−5).
        val antes = ZonedDateTime.of(2027, 1, 1, 4, 59, 0, 0, ZoneOffset.UTC)
        val despues = ZonedDateTime.of(2027, 1, 1, 5, 0, 0, 0, ZoneOffset.UTC)
        assertEquals(LocalDate.of(2026, 12, 31), todayInBogota(antes))
        assertEquals(LocalDate.of(2027, 1, 1), todayInBogota(despues))
    }

    @Test fun excesoDeGastoNoDaPresupuestoNegativo() {
        val b = seedBudget(LocalDate.of(2026, 12, 2), listOf(gasto(500_000, "2026-12-02")), 5_239_000)
        assertTrue(b.remainingMonth < 0)
        assertEquals(7_466, b.dailyBudget) // 224000/30: el gasto de hoy no cambia el presupuesto de hoy
        assertEquals(7_466 - 500_000, b.lifeToday)
        assertEquals(LifeLevel.EN_ROJO, BudgetCalculator.lifeLevel(b))
    }

    @Test fun elGastoDeHoyBajaLaVidaPeroNoElPresupuestoDiario() {
        val b = seedBudget(LocalDate.of(2026, 12, 2), listOf(gasto(5_000, "2026-12-02")), 5_239_000)
        assertEquals(7_466, b.dailyBudget)
        assertEquals(5_000, b.spentToday)
        assertEquals(2_466, b.lifeToday)
        assertEquals(LifeLevel.AMARILLO, BudgetCalculator.lifeLevel(b))
    }

    @Test fun ingresoExtraDelMesSumaAlLibre() {
        val extras = listOf(
            ExtraIncome("i1", 1_000_000, "2026-12-15", "Prima"),
            ExtraIncome("i2", 300_000, "2026-11-20"), // otro mes: no cuenta
        )
        val b = BudgetCalculator.compute(Sample.MONTHLY_INCOME, Sample.categories, Sample.debts, Sample.goals, emptyList(), LocalDate.of(2026, 12, 16), extras)
        assertEquals(1_000_000, b.extraIncome)
        assertEquals(485_000, b.freeMonth)
        assertTrue(!b.isRescueMode)
        assertEquals(30_312, b.dailyBudget) // 485000/16
    }
}
