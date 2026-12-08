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
        categories = Seed.categories,
        debts = listOf(
            Debt("mc-estandar", "MC Estándar", DebtKind.TARJETA, 18_300_170, 18_300_171, 4_538_985, 37_030),
            Debt("moto", "Moto", DebtKind.CREDITO, 5_401_463, 12_120_000, 1_010_000, 0),
            Debt("vieja", "Saldada", DebtKind.TARJETA, 0, 1_000, 0, 0, archived = true),
        ),
        investments = listOf(Investment("c1", "Cajita Nu", "Nu", InvestmentType.CAJITA, 14_808, 0.09, "2026-12-01")),
        cashAccounts = listOf(bbva to 224_729L, nequi to 164_134L, nu to 0L),
    )
    private val accounts = migracion.accounts
    private val byId = accounts.associateBy { it.id }
    private val tarjeta = byId.getValue("deuda-mc-estandar")
    private val comida = SystemAccounts.forCategory("comida")

    private fun saldos(entries: List<JournalEntry>) = Ledger.balances(accounts, migracion.openings + entries)

    @Test fun losSaldosInicialesQuedanComoEstanHoy() {
        val b = saldos(emptyList())
        assertEquals(224_729L, b["bbva"])
        assertEquals(164_134L, b["nequi"])
        assertEquals(0L, b["nu"])
        assertEquals(18_300_170L, b["deuda-mc-estandar"]) // pasivo: lo que se debe, en positivo
        assertEquals(5_401_463L, b["deuda-moto"])
        assertEquals(14_808L, b["inv-c1"])
        // Una cuenta en cero no necesita asiento; una deuda archivada no se migra.
        assertTrue(migracion.openings.none { e -> e.postings.any { it.accountId == "nu" } })
        assertNull(byId["deuda-vieja"])
        // 224.729 + 164.134 + 14.808 − 18.300.170 − 5.401.463
        assertEquals(-23_297_962L, Ledger.netWorth(accounts, b))
        assertTrue(Ledger.isBalanced(accounts, migracion.openings))
    }

    @Test fun cadaGastoSaleDeUnaCuenta() {
        val conDebito = Ledger.expense("e1", corte, nequi, comida, 20_000, "Almuerzo")
        val conTarjeta = Ledger.expense("e2", corte, tarjeta, comida, 100_000, "Mercado")
        val b = saldos(listOf(conDebito, conTarjeta))
        assertEquals(144_134L, b["nequi"]) // baja lo que tienes
        assertEquals(18_400_170L, b["deuda-mc-estandar"]) // sube lo que debes
        assertEquals(120_000L, b[comida])
        assertTrue(Ledger.isBalanced(accounts, migracion.openings + conDebito + conTarjeta))
    }

    @Test fun elSalarioLlegaConElValorRealDelMes() {
        val base = RecurringIncome("salario", "Salario", 8_100_000, toAccountId = "bbva", day = 30)
        // El valor base se puede corregir antes de aplicarlo: este mes llegaron 8.250.000.
        val e = Ledger.income("s1", "2026-12-30", bbva, base.incomeAccountId, 8_250_000, "Salario de diciembre")
        val b = saldos(listOf(e))
        assertEquals(8_474_729L, b["bbva"])
        assertEquals(8_250_000L, b[SystemAccounts.SALARIO])
    }

    @Test fun pagarLaTarjetaBajaLaDeudaYElBanco() {
        val pago = Ledger.payDebt("p1", corte, bbva, tarjeta, 200_000)
        val b = saldos(listOf(pago))
        assertEquals(24_729L, b["bbva"])
        assertEquals(18_100_170L, b["deuda-mc-estandar"])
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
        assertEquals(214_134L, b["nequi"])
        assertEquals(200L, b[SystemAccounts.GMF])
        // Las transferencias entre tus cuentas solo restan el impuesto al patrimonio.
        assertEquals(Ledger.netWorth(accounts, saldos(emptyList())) - 200, Ledger.netWorth(accounts, b))
        assertEquals(200L, Ledger.gmf(50_000))
        assertEquals(1L, Ledger.gmf(300)) // 1,2 se redondea a 1
    }

    @Test fun cargosDelExtractoYConciliacion() {
        val cuota = Ledger.financialCharge("f1", corte, tarjeta, 37_030, "Cuota de manejo")
        var b = saldos(listOf(cuota))
        assertEquals(18_337_200L, b["deuda-mc-estandar"])
        assertEquals(37_030L, b[SystemAccounts.FINANCIERO])

        // El banco dice 230.000 pero Freno tiene 224.729: se ajustan 5.271.
        val ajuste = Ledger.adjustment("a1", corte, bbva, b.getValue("bbva"), 230_000)!!
        // El extracto dice que se deben 18.330.000: la deuda baja 7.200.
        val ajusteDeuda = Ledger.adjustment("a2", corte, tarjeta, b.getValue("deuda-mc-estandar"), 18_330_000)!!
        b = saldos(listOf(cuota, ajuste, ajusteDeuda))
        assertEquals(230_000L, b["bbva"])
        assertEquals(18_330_000L, b["deuda-mc-estandar"])
        assertEquals(12_471L, b[SystemAccounts.AJUSTE])
        assertNull(Ledger.adjustment("a3", corte, bbva, 230_000, 230_000))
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
