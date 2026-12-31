package co.freno.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class BackupTest {
    private val settings = BackupSettings(Sample.MONTHLY_INCOME, 1, 192, createdAt = "2026-12-01T08:00:00-05:00")

    private fun sample() = Backup(
        exportedAt = "2026-12-02T10:00:00-05:00",
        settings = settings,
        categories = Sample.categories,
        debts = Sample.debts.map { if (it.id == "tarjeta-b") it.copy(rateEM = 0.0215, archived = true) else it },
        debtPayments = listOf(DebtPayment("p1", "credito", 800_000, "2026-12-01", extra = false)),
        goals = Sample.goals,
        goalContributions = listOf(GoalContribution("g1", "emergencia", 50_000, "2026-12-01")),
        expenses = listOf(
            Expense("e1", 12_000, "gustos", PaymentMethod.Efectivo, "café", "2026-12-01", ExpenseStatus.CONFIRMADO, null, "2026-12-01T09:00:00-05:00"),
            Expense("e2", 80_000, "gustos", PaymentMethod.Tarjeta("tarjeta-a", 6), null, "2026-12-02", ExpenseStatus.PAUSADO, "2026-12-03T10:00:00-05:00", "2026-12-02T10:00:00-05:00"),
            Expense("e3", 30_000, "hormiga", PaymentMethod.Debito, null, "2026-12-02", ExpenseStatus.DESCARTADO, null, "2026-12-02T11:00:00-05:00"),
        ),
        extraIncomes = listOf(ExtraIncome("i1", 1_000_000, "2026-12-15", "Prima")),
    )

    @Test fun incluyeInversionesYLeeCopiasDelFormato1() {
        val inv = Investment("c1", "Cajita Nu", "Nu", InvestmentType.CAJITA, 500_000, 0.0925, "2026-12-01")
        val mov = InvestmentMovement("m1", InvestmentMovementKind.APERTURA, null, "c1", 500_000, "2026-12-01")
        val b = sample().copy(investments = listOf(inv), investmentMovements = listOf(mov))
        assertEquals(b, BackupCodec.decode(BackupCodec.encode(b)))
        assertEquals("3 gastos, 3 deudas, 5 categorías, 1 ingreso extra, 1 inversión", BackupCodec.summary(b))
        // Una copia del formato 1 (sin inversiones) se sigue pudiendo importar.
        val v1 = BackupCodec.encode(sample().copy(formatVersion = 1))
        assertTrue(BackupCodec.decode(v1).investments.isEmpty())
    }

    @Test fun idaYVueltaSinPerderDatos() {
        val original = sample()
        val text = BackupCodec.encode(original)
        assertEquals(original, BackupCodec.decode(text))
        assertTrue("\"type\": \"tarjeta\"" in text)
    }

    @Test fun copiasViejasLeenTarjetaConIntereses() {
        // Simula una copia hecha antes de existir el campo "interestFree".
        val text = BackupCodec.encode(sample()).replace(Regex(",\\s*\"interestFree\": false"), "")
        assertTrue("interestFree" !in text)
        val e2 = BackupCodec.decode(text).expenses.first { it.id == "e2" }.method as PaymentMethod.Tarjeta
        assertEquals(false, e2.interestFree)
        val conPromo = sample().let { b ->
            b.copy(expenses = b.expenses.map { if (it.id == "e2") it.copy(method = PaymentMethod.Tarjeta("tarjeta-a", 6, true)) else it })
        }
        assertEquals(conPromo, BackupCodec.decode(BackupCodec.encode(conPromo)))
    }

    @Test fun resumenParaConfirmar() {
        assertEquals("3 gastos, 3 deudas, 5 categorías, 1 ingreso extra", BackupCodec.summary(sample()))
    }

    @Test fun rechazaArchivosQueNoSonCopias() {
        assertFailsWith<InvalidBackupException> { BackupCodec.decode("hola") }
        assertFailsWith<InvalidBackupException> { BackupCodec.decode("{\"a\": 1}") }
        val otherApp = BackupCodec.encode(sample().copy(app = "otra"))
        assertFailsWith<InvalidBackupException> { BackupCodec.decode(otherApp) }
    }

    @Test fun rechazaVersionMasNueva() {
        val newer = BackupCodec.encode(sample().copy(formatVersion = Backup.CURRENT_FORMAT + 1))
        val e = assertFailsWith<InvalidBackupException> { BackupCodec.decode(newer) }
        assertTrue("más nueva" in e.message!!)
    }

    @Test fun rechazaIdsRepetidos() {
        val b = sample()
        val dup = BackupCodec.encode(b.copy(expenses = b.expenses + b.expenses.first()))
        assertFailsWith<InvalidBackupException> { BackupCodec.decode(dup) }
    }

    @Test fun ignoraCamposDesconocidosYTablasFaltantes() {
        val text = """
            {"app":"freno","formatVersion":1,"exportedAt":"2026-12-02","campoNuevo":true,
             "settings":{"monthlyIncome":4500000,"payday":1,"hoursWorkedPerMonth":192,"createdAt":"2026-12-01"}}
        """.trimIndent()
        val b = BackupCodec.decode(text)
        assertTrue(b.expenses.isEmpty())
        assertEquals(4_500_000, b.settings.monthlyIncome)
    }

    private fun withLedger(): Backup {
        val m = LedgerMigration.fromExisting("2026-12-08", Sample.categories, Sample.debts, emptyList(), Sample.cashAccounts)
        val bbva = m.accounts.first { it.id == Seed.MAIN_ACCOUNT_ID }
        val gasto = Ledger.expense("j1", "2026-12-08", bbva, SystemAccounts.forCategory("comida"), 20_000, "Almuerzo", "e1")
        return sample().copy(
            accounts = m.accounts,
            journalEntries = m.openings + gasto,
            recurringIncomes = listOf(Seed.salary(4_500_000, 1)),
        )
    }

    @Test fun formato5GuardaCuentasYMovimientos() {
        val b = withLedger()
        assertEquals(5, b.formatVersion)
        assertEquals(b, BackupCodec.decode(BackupCodec.encode(b)))
        assertTrue(BackupCodec.summary(b).endsWith("4 cuentas"))
        // Una copia del formato 4 no trae cuentas: la app las crea al importarla.
        val v4 = BackupCodec.decode(BackupCodec.encode(sample().copy(formatVersion = 4)))
        assertTrue(v4.accounts.isEmpty() && v4.journalEntries.isEmpty())
    }

    @Test fun rechazaMovimientosDeCuentasInvalidos() {
        val b = withLedger()
        val descuadrado = b.journalEntries.last().let { e ->
            e.copy(postings = e.postings.mapIndexed { i, p -> if (i == 0) p.copy(amount = p.amount + 1) else p })
        }
        val malo = b.copy(journalEntries = b.journalEntries.dropLast(1) + descuadrado)
        assertFailsWith<InvalidBackupException> { BackupCodec.decode(BackupCodec.encode(malo)) }
        val sinCuenta = b.copy(accounts = b.accounts.filter { it.id != Seed.MAIN_ACCOUNT_ID })
        assertFailsWith<InvalidBackupException> { BackupCodec.decode(BackupCodec.encode(sinCuenta)) }
    }
}
