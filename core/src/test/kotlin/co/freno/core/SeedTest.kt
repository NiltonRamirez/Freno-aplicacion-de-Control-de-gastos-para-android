package co.freno.core

import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Una instalación nueva no trae la plata de nadie. */
class SeedTest {
    @Test fun laInstalacionNuevaArrancaEnBlanco() {
        assertEquals(0, Seed.MONTHLY_INCOME)
        assertTrue(Seed.categories.all { it.monthlyBudget == 0L })
        assertTrue(Seed.goals.all { it.target == 0L && it.saved == 0L && it.monthlyPlan == 0L })
        assertTrue(Seed.cashAccounts.all { it.second == 0L })
        val m = LedgerMigration.fromExisting("2027-01-01", Seed.categories, emptyList(), emptyList(), Seed.cashAccounts)
        assertTrue(m.openings.isEmpty())
        val b = BudgetCalculator.compute(Seed.MONTHLY_INCOME, Seed.categories, emptyList(), Seed.goals, emptyList(), LocalDate.of(2027, 1, 1))
        assertEquals(0, b.freeMonth)
        assertFalse(b.isRescueMode)
    }

    @Test fun elSalarioSePreguntaDesdeQueSeEmpezoAUsarLaApp() {
        val salario = Seed.salary(4_500_000, 1)
        val main = Seed.cashAccounts.first().first
        // Sin saldos iniciales cuenta la fecha de instalación: el salario de antes no se pregunta.
        val instalada = LocalDate.of(2027, 1, 15)
        val start = LedgerSync.trackingStart(instalada, emptyList())
        assertFalse(LedgerSync.isRecurringPending(salario, LocalDate.of(2027, 1, 20), start, emptySet()))
        assertTrue(LedgerSync.isRecurringPending(salario, LocalDate.of(2027, 2, 1), start, emptySet()))
        // Agregar una cuenta después no hace olvidar un salario que ya estaba pendiente.
        val nueva = Ledger.opening("a", main, 10_000, "2027-02-05")
        assertEquals(instalada, LedgerSync.trackingStart(instalada, listOf(nueva)))
        assertEquals(LocalDate.of(2026, 12, 8), LedgerSync.trackingStart(instalada, listOf(nueva.copy(date = "2026-12-08"))))
    }

    @Test fun unaCuentaNuevaConNombreDeBancoQuedaUnidaASusAvisos() {
        assertEquals("nequi", CaptureSources.accountIdFor("Nequi", emptySet()))
        assertEquals("nu", CaptureSources.accountIdFor(" nu ", setOf("nequi")))
        assertEquals(null, CaptureSources.accountIdFor("Nequi", setOf("nequi"))) // ya existe
        assertEquals(null, CaptureSources.accountIdFor("Daviplata", emptySet()))
    }
}
