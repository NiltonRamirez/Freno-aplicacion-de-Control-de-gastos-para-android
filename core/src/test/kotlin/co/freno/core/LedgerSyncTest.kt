package co.freno.core

import java.time.LocalDate
import java.time.YearMonth
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LedgerSyncTest {
    private val cajita = Investment("c1", "Cajita Nu", "Nu", InvestmentType.CAJITA, 14_831, 0.09, "2026-12-01")
    private val m = LedgerMigration.fromExisting("2026-12-08", Seed.categories, Seed.debts, listOf(cajita), Seed.cashAccounts)
    private val accounts = (m.accounts + SystemAccounts.all).associateBy { it.id }
    private val all = accounts.values

    private fun saldos(vararg e: JournalEntry?) = Ledger.balances(all, m.openings + e.filterNotNull())

    private fun gasto(method: PaymentMethod, accountId: String? = null, status: ExpenseStatus = ExpenseStatus.CONFIRMADO) =
        Expense("e1", 50_000, "comida", method, null, "2026-12-09", status, null, "2026-12-09T12:00:00-05:00", accountId)

    @Test fun gastosSalenDeLaCuentaElegida() {
        assertEquals(174_729L, saldos(LedgerSync.expense(gasto(PaymentMethod.Debito), accounts, "Comida"))[Seed.BBVA_ID])
        assertEquals(114_134L, saldos(LedgerSync.expense(gasto(PaymentMethod.Debito, "nequi"), accounts, "Comida"))["nequi"])
        assertEquals(-50_000L, saldos(LedgerSync.expense(gasto(PaymentMethod.Efectivo), accounts, "Comida"))[Seed.EFECTIVO_ID])
        val conTarjeta = LedgerSync.expense(gasto(PaymentMethod.Tarjeta("visa-oro", 3)), accounts, "Comida")!!
        assertEquals(5_594_720L, saldos(conTarjeta)[SystemAccounts.forDebt("visa-oro")])
        assertEquals("src-e1", conTarjeta.id)
        assertEquals("e1", conTarjeta.sourceId)
        // Con Nu se cobra el 4x1000.
        assertEquals(-50_200L, saldos(LedgerSync.expense(gasto(PaymentMethod.Debito, "nu"), accounts, null))["nu"])
        // Un gasto en pausa o descartado no mueve plata.
        assertNull(LedgerSync.expense(gasto(PaymentMethod.Debito, status = ExpenseStatus.PAUSADO), accounts, null))
        assertNull(LedgerSync.expense(gasto(PaymentMethod.Debito, status = ExpenseStatus.DESCARTADO), accounts, null))
    }

    @Test fun pagosIngresosYCargosManuales() {
        val pago = LedgerSync.debtPayment(DebtPayment("p1", "moto", 1_010_000, "2026-12-09", false, "nequi"), accounts)!!
        val prima = LedgerSync.extraIncome(ExtraIncome("i1", 1_000_000, "2026-12-09", "Prima", "nequi"), accounts)!!
        val manual = CardCharge("c1", "visa-oro", "Netflix", "2026-12-09", 40_000, 1)
        val b = saldos(pago, prima, LedgerSync.cardCharge(manual, accounts))
        assertEquals(154_134L, b["nequi"]) // 164.134 + 1.000.000 − 1.010.000
        assertEquals(12_120_000L - 1_010_000, b[SystemAccounts.forDebt("moto")])
        assertEquals(5_584_720L, b[SystemAccounts.forDebt("visa-oro")])
        assertEquals(40_000L, b[SystemAccounts.OTROS])
        // Cargos del extracto o que salieron de un gasto no generan otro asiento.
        assertNull(LedgerSync.cardCharge(manual.copy(asOf = "2026-12-01"), accounts))
        assertNull(LedgerSync.cardCharge(manual.copy(expenseId = "e1"), accounts))
    }

    @Test fun movimientosDeInversion() {
        val mover = InvestmentMovement("m1", InvestmentMovementKind.TRANSFERENCIA, null, "c1", 100_000, "2026-12-09", accountId = "nequi")
        val rinde = InvestmentMovement("m2", InvestmentMovementKind.RENDIMIENTO, null, "c1", 30, "2026-12-09")
        val ajuste = InvestmentMovement("m3", InvestmentMovementKind.AJUSTE, null, "c1", -5, "2026-12-09")
        val sacar = InvestmentMovement("m4", InvestmentMovementKind.TRANSFERENCIA, "c1", null, 50_000, "2026-12-10")
        val b = saldos(*listOf(mover, rinde, ajuste, sacar).map { LedgerSync.investmentMovement(it, accounts) }.toTypedArray())
        assertEquals(14_831L + 100_000 + 30 - 5 - 50_000, b[SystemAccounts.forInvestment("c1")])
        assertEquals(64_134L, b["nequi"])
        assertEquals(274_729L, b[Seed.BBVA_ID])
        assertEquals(30L, b[SystemAccounts.RENDIMIENTOS])
    }

    @Test fun salarioPendienteSoloDespuesDeCrearLasCuentas() {
        val salario = Seed.salary(8_100_000, 1)
        val start = LocalDate.of(2026, 12, 8)
        // El de diciembre ya está en el saldo inicial de BBVA.
        assertFalse(LedgerSync.isRecurringPending(salario, LocalDate.of(2026, 12, 20), start, emptySet()))
        assertTrue(LedgerSync.isRecurringPending(salario, LocalDate.of(2027, 1, 1), start, emptySet()))
        val enero = LedgerSync.recurringIncome(salario, YearMonth.of(2027, 1), 8_250_000, accounts)!!
        assertEquals("2027-01-01", enero.date)
        assertFalse(LedgerSync.isRecurringPending(salario, LocalDate.of(2027, 1, 5), start, setOf(enero.sourceId!!)))
        assertEquals(8_474_729L, saldos(enero)[Seed.BBVA_ID])
        // Día 31 en febrero: llega el último día del mes.
        assertEquals(LocalDate.of(2027, 2, 28), LedgerSync.recurringDate(salario.copy(day = 31), YearMonth.of(2027, 2)))
        assertEquals(start, LedgerSync.ledgerStart(m.openings))
    }

    @Test fun creaLasCuentasQueFaltan() {
        val sinEfectivo = accounts.filterKeys { it != Seed.EFECTIVO_ID && it != SystemAccounts.OTROS }
        val nueva = Category("mascotas", "Mascotas", "🐶", CategoryKind.VARIABLE, 0)
        val renombrada = Seed.debts.map { if (it.id == "moto") it.copy(name = "Crédito moto") else it }
        val cambios = LedgerSync.missingOrChanged(sinEfectivo, Seed.categories + nueva, renombrada, listOf(cajita))
        assertEquals(
            setOf(SystemAccounts.OTROS, Seed.EFECTIVO_ID, "gasto-mascotas", "deuda-moto"),
            cambios.map { it.id }.toSet(),
        )
        assertEquals("Crédito moto", cambios.first { it.id == "deuda-moto" }.name)
        assertTrue(LedgerSync.missingOrChanged(accounts, Seed.categories, Seed.debts, listOf(cajita)).isEmpty())
    }
}
