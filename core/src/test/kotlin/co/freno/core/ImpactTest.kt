package co.freno.core

import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ImpactTest {
    private val today = LocalDate.of(2026, 12, 2)

    private fun ctx(
        income: Long = Sample.MONTHLY_INCOME,
        debts: List<Debt> = Sample.debts,
        goals: List<Goal> = Sample.goals,
        expenses: List<Expense> = emptyList(),
    ): ImpactContext {
        val budget = BudgetCalculator.compute(income, Sample.categories, debts, goals, expenses, today)
        return ImpactContext(budget, Sample.HOURS_WORKED_PER_MONTH, Sample.categories, debts, goals, expenses, today)
    }

    @Test fun criterioFase1Gasto50milConLaSemilla() {
        val impact = ImpactCalculator.compute(50_000, "gustos", PaymentMethod.Efectivo, ctx())
        assertEquals(listOf("vida", "horas", "comida"), impact.metrics.map { it.id })
        assertEquals("Quedas $ 50.000 en rojo hoy", impact.metrics[0].text)
        assertTrue(impact.metrics[0].danger)
        // 50.000 / (4.500.000 / 192) = 2,133 horas
        assertEquals("Esto son 2,1 horas de tu trabajo", impact.metrics[1].text)
        // 50.000 / (750.000 / 30) = 2 días
        assertEquals("Equivale a 2 días de mercado", impact.metrics[2].text)
        assertEquals("Estás en modo rescate: este gasto aumenta tu déficit del mes a $ 565.000", impact.rescueWarning)
    }

    @Test fun conPresupuestoLibreMuestraLoQueQueda() {
        val impact = ImpactCalculator.compute(2_000, "gustos", PaymentMethod.Efectivo, ctx(income = 5_239_000))
        assertEquals("Te quedarían $ 5.466 hoy", impact.metrics[0].text) // 7.466 − 2.000
        assertNull(impact.rescueWarning)
    }

    @Test fun montoMayorQueLoRestanteDelMesAdvierte() {
        val impact = ImpactCalculator.compute(300_000, "gustos", PaymentMethod.Efectivo, ctx(income = 5_239_000))
        assertEquals("Este gasto deja el mes $ 76.000 en rojo", impact.rescueWarning)
    }

    @Test fun tarjetaSinTasaPideLaTasa() {
        val impact = ImpactCalculator.compute(150_000, "gustos", PaymentMethod.Tarjeta("tarjeta-b", 6), ctx())
        assertEquals("tarjeta", impact.metrics[1].id)
        assertEquals("Agrega la tasa de tu extracto para ver el costo real", impact.metrics[1].text)
    }

    @Test fun tarjetaConTasaMuestraCostoReal() {
        val debts = Sample.debts.map { if (it.id == "tarjeta-b") it.copy(rateEM = 0.02) else it }
        val impact = ImpactCalculator.compute(150_000, "gustos", PaymentMethod.Tarjeta("tarjeta-b", 6), ctx(debts = debts))
        // cuota = 150000·0,02 / (1 − 1,02^−6) = 26.778,87 → total 160.673
        assertEquals("Con intereses pagarías $ 160.673 en total (+$ 10.673)", impact.metrics[1].text)
    }

    @Test fun tarjetaSinInteresesNoSumaIntereses() {
        val debts = Sample.debts.map { if (it.id == "tarjeta-b") it.copy(rateEM = 0.02) else it }
        val seis = ImpactCalculator.compute(150_000, "gustos", PaymentMethod.Tarjeta("tarjeta-b", 6, interestFree = true), ctx(debts = debts))
        assertEquals("Sin intereses: 6 cuotas de $ 25.000", seis.metrics[1].text)
        assertTrue(!seis.metrics[1].danger)
        // Sin tasa registrada tampoco pide la tasa: no hace falta.
        val una = ImpactCalculator.compute(100_000, "gustos", PaymentMethod.Tarjeta("tarjeta-a", 1, interestFree = true), ctx())
        assertEquals("Sin intereses: pagas solo $ 100.000", una.metrics[1].text)
        // Cuotas que no dan exacto se redondean hacia arriba.
        val tres = ImpactCalculator.compute(100_000, "gustos", PaymentMethod.Tarjeta("tarjeta-a", 3, interestFree = true), ctx())
        assertEquals("Sin intereses: 3 cuotas de $ 33.334", tres.metrics[1].text)
    }

    @Test fun cuotaFrancesa() {
        assertEquals(26_778.87, ImpactCalculator.installment(150_000, 0.02, 6), 0.01)
        assertEquals(25_000.0, ImpactCalculator.installment(150_000, 0.0, 6), 0.0001)
    }

    @Test fun conAporteAMetaMuestraRetraso() {
        val goals = Sample.goals.map { if (it.id == "emergencia") it.copy(monthlyPlan = 300_000) else it }
        val impact = ImpactCalculator.compute(40_000, "gustos", PaymentMethod.Efectivo, ctx(income = 5_700_000, goals = goals))
        assertEquals("meta", impact.metrics[1].id)
        assertEquals("Retrasa tu fondo de emergencia 4 días", impact.metrics[1].text) // 40000/(300000/30)
    }

    @Test fun categoriaFijaMuestraLoQueQuedaDeEsaCategoria() {
        val expenses = listOf(Expense("e1", 100_000, "comida", PaymentMethod.Debito, date = "2026-12-01", status = ExpenseStatus.CONFIRMADO, createdAt = "2026-12-01"))
        val impact = ImpactCalculator.compute(50_000, "comida", PaymentMethod.Efectivo, ctx(expenses = expenses))
        assertEquals("Te quedarían $ 600.000 de Comida este mes", impact.metrics[0].text)
        assertNull(impact.rescueWarning)
    }

    @Test fun categoriaFijaSinPresupuestoPideConfigurarla() {
        val base = ctx()
        val ctx = base.copy(categories = Seed.categories)
        val impact = ImpactCalculator.compute(50_000, "comida", PaymentMethod.Efectivo, ctx)
        assertEquals("Comida no tiene presupuesto. Ponlo en Ajustes", impact.metrics[0].text)
        assertTrue(!impact.metrics[0].danger)
    }

    @Test fun montoCeroNoMuestraNada() {
        val impact = ImpactCalculator.compute(0, "gustos", PaymentMethod.Efectivo, ctx())
        assertTrue(impact.metrics.isEmpty())
        assertNotNull(impact)
    }
}
