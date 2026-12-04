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
        income: Long = Seed.MONTHLY_INCOME,
        debts: List<Debt> = Seed.debts,
        goals: List<Goal> = Seed.goals,
        expenses: List<Expense> = emptyList(),
    ): ImpactContext {
        val budget = BudgetCalculator.compute(income, Seed.categories, debts, goals, expenses, today)
        return ImpactContext(budget, Seed.HOURS_WORKED_PER_MONTH, Seed.categories, debts, goals, expenses, today)
    }

    @Test fun criterioFase1Gasto50milConLaSemilla() {
        val impact = ImpactCalculator.compute(50_000, "gustos", PaymentMethod.Efectivo, ctx())
        assertEquals(listOf("vida", "horas", "comida"), impact.metrics.map { it.id })
        assertEquals("Quedas $ 50.000 en rojo hoy", impact.metrics[0].text)
        assertTrue(impact.metrics[0].danger)
        // 50.000 / (8.100.000 / 192) = 1,185 horas
        assertEquals("Esto son 1,2 horas de tu trabajo", impact.metrics[1].text)
        // 50.000 / (600.000 / 30) = 2,5 días
        assertEquals("Equivale a 2,5 días de mercado", impact.metrics[2].text)
        assertEquals("Estás en modo rescate: este gasto aumenta tu déficit del mes a $ 725.968", impact.rescueWarning)
    }

    @Test fun conPresupuestoLibreMuestraLoQueQueda() {
        val impact = ImpactCalculator.compute(2_000, "gustos", PaymentMethod.Efectivo, ctx(income = 9_000_000))
        assertEquals("Te quedarían $ 5.467 hoy", impact.metrics[0].text) // 7.467 − 2.000
        assertNull(impact.rescueWarning)
    }

    @Test fun montoMayorQueLoRestanteDelMesAdvierte() {
        val impact = ImpactCalculator.compute(300_000, "gustos", PaymentMethod.Efectivo, ctx(income = 9_000_000))
        assertEquals("Este gasto deja el mes $ 75.968 en rojo", impact.rescueWarning)
    }

    @Test fun tarjetaSinTasaPideLaTasa() {
        val impact = ImpactCalculator.compute(150_000, "gustos", PaymentMethod.Tarjeta("visa-oro", 6), ctx())
        assertEquals("tarjeta", impact.metrics[1].id)
        assertEquals("Agrega la tasa de tu extracto para ver el costo real", impact.metrics[1].text)
    }

    @Test fun tarjetaConTasaMuestraCostoReal() {
        val debts = Seed.debts.map { if (it.id == "visa-oro") it.copy(rateEM = 0.02) else it }
        val impact = ImpactCalculator.compute(150_000, "gustos", PaymentMethod.Tarjeta("visa-oro", 6), ctx(debts = debts))
        // cuota = 150000·0,02 / (1 − 1,02^−6) = 26.778,87 → total 160.673
        assertEquals("Con intereses pagarías $ 160.673 en total (+$ 10.673)", impact.metrics[1].text)
    }

    @Test fun tarjetaSinInteresesNoSumaIntereses() {
        val debts = Seed.debts.map { if (it.id == "visa-oro") it.copy(rateEM = 0.02) else it }
        val seis = ImpactCalculator.compute(150_000, "gustos", PaymentMethod.Tarjeta("visa-oro", 6, interestFree = true), ctx(debts = debts))
        assertEquals("Sin intereses: 6 cuotas de $ 25.000", seis.metrics[1].text)
        assertTrue(!seis.metrics[1].danger)
        // Sin tasa registrada tampoco pide la tasa: no hace falta.
        val una = ImpactCalculator.compute(100_000, "gustos", PaymentMethod.Tarjeta("mc-estandar", 1, interestFree = true), ctx())
        assertEquals("Sin intereses: pagas solo $ 100.000", una.metrics[1].text)
        // Cuotas que no dan exacto se redondean hacia arriba.
        val tres = ImpactCalculator.compute(100_000, "gustos", PaymentMethod.Tarjeta("mc-estandar", 3, interestFree = true), ctx())
        assertEquals("Sin intereses: 3 cuotas de $ 33.334", tres.metrics[1].text)
    }

    @Test fun cuotaFrancesa() {
        assertEquals(26_778.87, ImpactCalculator.installment(150_000, 0.02, 6), 0.01)
        assertEquals(25_000.0, ImpactCalculator.installment(150_000, 0.0, 6), 0.0001)
    }

    @Test fun conAporteAMetaMuestraRetraso() {
        val goals = Seed.goals.map { if (it.id == "emergencia") it.copy(monthlyPlan = 300_000) else it }
        val impact = ImpactCalculator.compute(40_000, "gustos", PaymentMethod.Efectivo, ctx(income = 9_500_000, goals = goals))
        assertEquals("meta", impact.metrics[1].id)
        assertEquals("Retrasa tu fondo de emergencia 4 días", impact.metrics[1].text) // 40000/(300000/30)
    }

    @Test fun categoriaFijaMuestraLoQueQuedaDeEsaCategoria() {
        val expenses = listOf(Expense("e1", 100_000, "comida", PaymentMethod.Debito, date = "2026-12-01", status = ExpenseStatus.CONFIRMADO, createdAt = "2026-12-01"))
        val impact = ImpactCalculator.compute(50_000, "comida", PaymentMethod.Efectivo, ctx(expenses = expenses))
        assertEquals("Te quedarían $ 450.000 de Comida este mes", impact.metrics[0].text)
        assertNull(impact.rescueWarning)
    }

    @Test fun montoCeroNoMuestraNada() {
        val impact = ImpactCalculator.compute(0, "gustos", PaymentMethod.Efectivo, ctx())
        assertTrue(impact.metrics.isEmpty())
        assertNotNull(impact)
    }
}
