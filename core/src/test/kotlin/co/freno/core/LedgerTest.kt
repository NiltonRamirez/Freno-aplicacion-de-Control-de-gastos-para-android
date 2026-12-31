package co.freno.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LedgerTest {
    private val corte = "2026-12-08"
    private val bbva = Account("bbva", "BBVA Nómina", AccountType.ACTIVO, AccountKind.BANCO, "BBVA")
    private val nequi = Account("nequi", "Nequi", AccountType.ACTIVO, AccountKind.BILLETERA, "Nequi")
    private val nu = Account("nu", "Nu", AccountType.ACTIVO, AccountKind.BANCO, "Nu", chargesGmf = true)

    private val migracion = LedgerMigration.fromExisting(
        date = corte,
        categories = Sample.categories,
        debts = listOf(
            Debt("tarjeta-a", "Tarjeta A", DebtKind.TARJETA, 10_000_000, 10_000_000, 1_500_000, 30_000),
            Debt("credito", "Crédito", DebtKind.CREDITO, 5_000_000, 6_000_000, 800_000, 0),
            Debt("vieja", "Saldada", DebtKind.TARJETA, 0, 1_000, 0, 0, archived = true),
        ),
        investments = listOf(Investment("c1", "Cajita Nu", "Nu", InvestmentType.CAJITA, 20_000, 0.09, "2026-12-01")),
        cashAccounts = listOf(bbva to 300_000L, nequi to 150_000L, nu to 0L),
    )
    private val accounts = migracion.accounts
    private val byId = accounts.associateBy { it.id }
    private val tarjeta = byId.getValue("deuda-tarjeta-a")
    private val comida = SystemAccounts.forCategory("comida")

    private fun saldos(entries: List<JournalEntry>) = Ledger.balances(accounts, migracion.openings + entries)

    @Test fun losSaldosInicialesQuedanComoEstanHoy() {
        val b = saldos(emptyList())
        assertEquals(300_000L, b["bbva"])
        assertEquals(150_000L, b["nequi"])
        assertEquals(0L, b["nu"])
        assertEquals(10_000_000L, b["deuda-tarjeta-a"]) // pasivo: lo que se debe, en positivo
        assertEquals(5_000_000L, b["deuda-credito"])
        assertEquals(20_000L, b["inv-c1"])
        // Una cuenta en cero no necesita asiento; una deuda archivada no se migra.
        assertTrue(migracion.openings.none { e -> e.postings.any { it.accountId == "nu" } })
        assertNull(byId["deuda-vieja"])
        // 300.000 + 150.000 + 20.000 − 10.000.000 − 5.000.000
        assertEquals(-14_530_000L, Ledger.netWorth(accounts, b))
        assertTrue(Ledger.isBalanced(accounts, migracion.openings))
    }

    @Test fun cadaGastoSaleDeUnaCuenta() {
        val conDebito = Ledger.expense("e1", corte, nequi, comida, 20_000, "Almuerzo")
        val conTarjeta = Ledger.expense("e2", corte, tarjeta, comida, 100_000, "Mercado")
        val b = saldos(listOf(conDebito, conTarjeta))
        assertEquals(130_000L, b["nequi"]) // baja lo que tienes
        assertEquals(10_100_000L, b["deuda-tarjeta-a"]) // sube lo que debes
        assertEquals(120_000L, b[comida])
        assertTrue(Ledger.isBalanced(accounts, migracion.openings + conDebito + conTarjeta))
    }

    @Test fun elSalarioLlegaConElValorRealDelMes() {
        val base = RecurringIncome("salario", "Salario", 4_500_000, toAccountId = "bbva", day = 30)
        // El valor base se puede corregir antes de aplicarlo: este mes llegaron 4.650.000.
        val e = Ledger.income("s1", "2026-12-30", bbva, base.incomeAccountId, 4_650_000, "Salario de diciembre")
        val b = saldos(listOf(e))
        assertEquals(4_950_000L, b["bbva"])
        assertEquals(4_650_000L, b[SystemAccounts.SALARIO])
    }

    @Test fun pagarLaTarjetaBajaLaDeudaYElBanco() {
        val pago = Ledger.payDebt("p1", corte, bbva, tarjeta, 200_000)
        val b = saldos(listOf(pago))
        assertEquals(100_000L, b["bbva"])
        assertEquals(9_800_000L, b["deuda-tarjeta-a"])
        // El patrimonio no cambia al pagar una deuda: solo se mueve la plata.
        assertEquals(Ledger.netWorth(accounts, saldos(emptyList())), Ledger.netWorth(accounts, b))
        assertFailsWith<LedgerException> { Ledger.payDebt("p2", corte, bbva, nequi, 1_000) }
    }

    @Test fun nuCobraElCuatroPorMilYLasDemasNo() {
        val recarga = Ledger.transfer("t1", corte, bbva, nu, 100_000, "Pasar a Nu")
        assertEquals(2, recarga.postings.size) // BBVA está exenta
        val salida = Ledger.transfer("t2", corte, nu, nequi, 50_000, "Nu a Nequi")
        assertEquals(4, salida.postings.size)
        val b = saldos(listOf(recarga, salida))
        assertEquals(49_800L, b["nu"]) // 100.000 − 50.000 − 200 de 4x1000
        assertEquals(200_000L, b["nequi"])
        assertEquals(200L, b[SystemAccounts.GMF])
        // Las transferencias entre tus cuentas solo restan el impuesto al patrimonio.
        assertEquals(Ledger.netWorth(accounts, saldos(emptyList())) - 200, Ledger.netWorth(accounts, b))
        assertEquals(200L, Ledger.gmf(50_000))
        assertEquals(1L, Ledger.gmf(300)) // 1,2 se redondea a 1
    }

    @Test fun cargosDelExtractoYConciliacion() {
        val cuota = Ledger.financialCharge("f1", corte, tarjeta, 30_000, "Cuota de manejo")
        var b = saldos(listOf(cuota))
        assertEquals(10_030_000L, b["deuda-tarjeta-a"])
        assertEquals(30_000L, b[SystemAccounts.FINANCIERO])

        // El banco dice 305.000 pero Freno tiene 300.000: se ajustan 5.000.
        val ajuste = Ledger.adjustment("a1", corte, bbva, b.getValue("bbva"), 305_000)!!
        // El extracto dice que se deben 10.020.000: la deuda baja 10.000.
        val ajusteDeuda = Ledger.adjustment("a2", corte, tarjeta, b.getValue("deuda-tarjeta-a"), 10_020_000)!!
        b = saldos(listOf(cuota, ajuste, ajusteDeuda))
        assertEquals(305_000L, b["bbva"])
        assertEquals(10_020_000L, b["deuda-tarjeta-a"])
        assertEquals(15_000L, b[SystemAccounts.AJUSTE])
        assertNull(Ledger.adjustment("a3", corte, bbva, 305_000, 305_000))
        assertTrue(Ledger.isBalanced(accounts, migracion.openings + cuota + ajuste + ajusteDeuda))
    }

    @Test fun losGastosDeUnMesSeFiltranPorFecha() {
        val nov = Ledger.expense("e1", "2026-11-30", nequi, comida, 10_000, "Noviembre")
        val dic = Ledger.expense("e2", "2026-12-01", nequi, comida, 30_000, "Diciembre")
        val mes = Ledger.balances(accounts, listOf(nov, dic), from = "2026-12-01", to = "2026-12-31")
        assertEquals(30_000L, mes[comida])
    }

    @Test fun rechazaMovimientosQueNoCuadran() {
        val bad = JournalEntry("x", corte, "Malo", EntryKind.GASTO, listOf(Posting("bbva", -10), Posting(comida, 9)))
        assertFailsWith<LedgerException> { Ledger.validate(bad, byId) }
        val unaLinea = bad.copy(postings = listOf(Posting("bbva", 0)))
        assertFailsWith<LedgerException> { Ledger.validate(unaLinea, byId) }
        val noExiste = bad.copy(postings = listOf(Posting("bbva", -10), Posting("fantasma", 10)))
        assertFailsWith<LedgerException> { Ledger.validate(noExiste, byId) }
        assertFailsWith<LedgerException> { Ledger.transfer("t", corte, bbva, bbva, 10, "Misma") }
        assertFailsWith<LedgerException> { Ledger.expense("e", corte, bbva, comida, 0, "Cero") }
        Ledger.validate(Ledger.expense("ok", corte, nu, comida, 10_000, "Con 4x1000"), byId)
    }
}
