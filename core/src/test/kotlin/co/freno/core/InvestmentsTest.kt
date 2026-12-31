package co.freno.core

import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class InvestmentsTest {
    private val today = LocalDate.of(2026, 12, 2)
    private val cajita = Investment("c1", "Cajita Nu", "Nu", InvestmentType.CAJITA, 1_000_000, 0.10, "2026-12-01")
    private val cdt = Investment(
        "d1", "CDT Bancolombia", "Bancolombia", InvestmentType.CDT, 5_000_000, 0.11,
        startDate = "2026-12-01", maturityDate = "2027-06-01",
    )

    @Test fun rendimientoDiarioYMensualDeUnaCajita() {
        // (1,10)^(1/365) − 1 = 0,000261158 → 261 al día; (1,10)^(1/12) − 1 = 0,007974 → 7.974 al mes
        assertEquals(261L, InvestmentCalculator.dailyYield(cajita))
        assertEquals(7_974L, InvestmentCalculator.monthlyYield(cajita))
        assertNull(InvestmentCalculator.monthlyYield(cajita.copy(rateEA = null)))
    }

    @Test fun cajitaSumaElRendimientoDiarioCompuesto() {
        // Un día: 1.000.000 · (1,10^(1/365) − 1) = 261
        val (unDia, monto1) = InvestmentCalculator.accrue(cajita, LocalDate.of(2026, 12, 2))!!
        assertEquals(261L, monto1)
        assertEquals(1_000_261L, unDia.balance)
        assertEquals("2026-12-02", unDia.lastAccrualDate)
        // El mismo día otra vez no suma nada.
        assertNull(InvestmentCalculator.accrue(unDia, LocalDate.of(2026, 12, 2)))
        // Tres días sin abrir la app: 1.000.261 · (1,10^(3/365) − 1) = 784
        val (_, monto3) = InvestmentCalculator.accrue(unDia, LocalDate.of(2026, 12, 5))!!
        assertEquals(784L, monto3)
        // Un año completo da exactamente la tasa EA.
        val (_, anual) = InvestmentCalculator.accrue(cajita, LocalDate.of(2027, 12, 1))!!
        assertEquals(100_000L, anual)
    }

    @Test fun noSumaACdtNiSinTasaNiSaldosMinimos() {
        assertNull(InvestmentCalculator.accrue(cdt, LocalDate.of(2027, 1, 1)))
        assertNull(InvestmentCalculator.accrue(cajita.copy(rateEA = null), LocalDate.of(2027, 1, 1)))
        assertNull(InvestmentCalculator.accrue(cajita.copy(archived = true), LocalDate.of(2027, 1, 1)))
        // 1.000 al 10 % rinde 0,26 al día: redondea a 0 y la fecha no se mueve, así se acumula.
        val poquito = cajita.copy(balance = 1_000)
        assertNull(InvestmentCalculator.accrue(poquito, LocalDate.of(2026, 12, 2)))
        assertEquals(2L, InvestmentCalculator.accrue(poquito, LocalDate.of(2026, 12, 8))!!.second) // 7 días: 1,83
    }

    @Test fun cdtAlVencerConRetencionDel4() {
        val p = assertNotNull(InvestmentCalculator.cdtProjection(cdt))
        assertEquals(182, p.days)
        // 5.000.000 · (1,11^(182/365) − 1) = 267.074
        assertEquals(267_074L, p.grossInterest)
        assertEquals(10_683L, p.withholding) // 4 % de los intereses
        assertEquals(5_000_000L + 267_074 - 10_683, p.netAtMaturity)
        assertNull(InvestmentCalculator.cdtProjection(cajita))
        assertNull(InvestmentCalculator.cdtProjection(cdt.copy(rateEA = null)))
    }

    @Test fun cdtBloqueadoHastaVencer() {
        assertTrue(InvestmentCalculator.isLocked(cdt, today))
        assertTrue(!InvestmentCalculator.isLocked(cdt, LocalDate.of(2027, 6, 1)))
        assertTrue(!InvestmentCalculator.isLocked(cajita, today))
    }

    @Test fun avisoDeVencimientoEnLos7Dias() {
        assertTrue(InvestmentCalculator.maturingSoon(listOf(cdt), today).isEmpty())
        assertEquals(listOf(cdt), InvestmentCalculator.maturingSoon(listOf(cdt), LocalDate.of(2027, 5, 25)))
        assertEquals(listOf(cdt), InvestmentCalculator.maturingSoon(listOf(cdt), LocalDate.of(2027, 6, 1)))
        assertTrue(InvestmentCalculator.maturingSoon(listOf(cdt), LocalDate.of(2027, 6, 2)).isEmpty())
        assertTrue(InvestmentCalculator.maturingSoon(listOf(cdt.copy(archived = true)), LocalDate.of(2027, 5, 30)).isEmpty())
    }

    @Test fun resumenDisponibleBloqueadoYPatrimonio() {
        val s = InvestmentCalculator.summary(listOf(cajita, cdt), Sample.debts, today)
        assertEquals(6_000_000, s.total)
        assertEquals(1_000_000, s.available)
        assertEquals(5_000_000, s.locked)
        assertEquals(22_000_000, s.debtTotal)
        assertEquals(6_000_000 - 22_000_000, s.netWorth)
        val later = InvestmentCalculator.summary(listOf(cajita, cdt), emptyList(), LocalDate.of(2027, 6, 1))
        assertEquals(6_000_000, later.available)
    }

    @Test fun validarMovimientos() {
        val v = InvestmentCalculator::validateTransfer
        assertNull(v(null, cajita, 200_000, today)) // cuenta → cajita
        assertNull(v(cajita, null, 200_000, today)) // cajita → cuenta
        assertNotNull(v(null, null, 1, today))
        assertNotNull(v(cajita, cajita, 1, today))
        assertNotNull(v(cajita, null, 0, today))
        assertTrue(v(cajita, null, 2_000_000, today)!!.contains("solo tienes"))
        assertTrue(v(cdt, null, 1, today)!!.contains("bloqueado"))
        assertNull(v(cdt, cajita, 5_000_000, LocalDate.of(2027, 6, 1))) // CDT vencido → cajita
        assertTrue(v(cajita, cdt, 1, today)!!.contains("CDT nuevo"))
    }
}
