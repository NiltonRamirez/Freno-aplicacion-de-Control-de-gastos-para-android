package co.freno.core

import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CardsTest {
    private val visa = Debt(
        "visa", "Visa", DebtKind.TARJETA, 5_000_000, 5_000_000, 500_000, 5_000,
        rateEM = 0.02, cutoffDay = 13, paymentDay = 2,
    )

    private fun compra(amount: Long, n: Int, date: String, interestFree: Boolean = false, id: String = "c-$amount") =
        CardCharge(id, "visa", "Compra", date, amount, n, interestFree)

    @Test fun fechasDeCorteYPago() {
        assertEquals(LocalDate.of(2026, 12, 13), CardCalculator.cutOnOrAfter(LocalDate.of(2026, 12, 4), 13))
        assertEquals(LocalDate.of(2026, 12, 13), CardCalculator.cutOnOrAfter(LocalDate.of(2026, 12, 13), 13))
        assertEquals(LocalDate.of(2027, 1, 13), CardCalculator.cutAfter(LocalDate.of(2026, 12, 13), 13))
        // Febrero no tiene día 30: corta el último día.
        assertEquals(LocalDate.of(2027, 2, 28), CardCalculator.cutOnOrAfter(LocalDate.of(2027, 2, 1), 30))
        // Sin día de corte: fin de mes.
        assertEquals(LocalDate.of(2026, 12, 31), CardCalculator.cutOnOrAfter(LocalDate.of(2026, 12, 4), null))
        // Corte 13, pago 2: se paga el mes siguiente. Corte 30, pago 15: también.
        assertEquals(LocalDate.of(2027, 1, 2), CardCalculator.dueDate(LocalDate.of(2026, 12, 13), 2))
        assertEquals(LocalDate.of(2027, 1, 15), CardCalculator.dueDate(LocalDate.of(2026, 12, 30), 15))
        // Corte 5, pago 25: el mismo mes.
        assertEquals(LocalDate.of(2026, 12, 25), CardCalculator.dueDate(LocalDate.of(2026, 12, 5), 25))
    }

    @Test fun sinInteresSeRepartePorIgual() {
        val lines = CardCalculator.schedule(compra(200_000, 12, "2026-12-06", interestFree = true), visa.rateEM)
        assertEquals(12, lines.size)
        assertTrue(lines.all { it.interest == 0L })
        assertEquals(200_000, lines.sumOf { it.capital })
        assertEquals(16_667, lines.first().capital)
        assertEquals(0, lines.last().balanceAfter)
    }

    @Test fun conInteresCuotaFijaSobreLoQueFalta() {
        val lines = CardCalculator.schedule(compra(1_200_000, 12, "2026-12-05"), 0.02)
        // Primera cuota: interés del 2 % sobre 1.200.000 y cuota fija de 113.472.
        assertEquals(24_000, lines[0].interest)
        assertEquals(113_472, lines[0].total)
        assertEquals(1_200_000, lines.sumOf { it.capital })
        // El interés baja porque se calcula sobre lo que falta.
        assertTrue(lines[5].interest < lines[0].interest)
        lines.dropLast(1).forEach { assertTrue(kotlin.math.abs(it.total - 113_472) <= 1) }
    }

    @Test fun unaSolaCuotaNoTieneInteres() {
        val line = CardCalculator.schedule(compra(150_000, 1, "2026-12-05"), 0.02).single()
        assertEquals(150_000, line.total)
        assertEquals(0, line.interest)
    }

    @Test fun compraNuevaCaeEnElCorteQueLeToca() {
        val antes = compra(100_000, 1, "2026-12-10", id = "a")
        val despues = compra(200_000, 1, "2026-12-14", id = "b")
        val dic = CardCalculator.nextStatement(visa, listOf(antes, despues), LocalDate.of(2026, 12, 4))
        assertEquals(LocalDate.of(2026, 12, 13), dic.cut)
        assertEquals(LocalDate.of(2027, 1, 2), dic.due)
        assertEquals(100_000 + 5_000, dic.total)
        val ene = CardCalculator.upcoming(visa, listOf(antes, despues), LocalDate.of(2026, 12, 4), 2)[1]
        assertEquals(200_000 + 5_000, ene.total)
    }

    @Test fun compraDelExtractoSigueDondeIba() {
        // Tienda en línea al 0 %, cuota 11 de 12, faltan 20.000.
        val mp = CardCharge(
            "mp", "visa", "TIENDA EN LINEA", "2025-12-06", 240_000, 12, interestFree = true,
            paidInstallments = 11, pendingBalance = 20_000, asOf = "2026-11-13",
        )
        // Avance 3.000.000 a 36 cuotas, cuota 15 cobrada, faltan 2.000.000.
        val avance = CardCharge(
            "av", "visa", "AVANCE", "2025-09-01", 3_000_000, 36,
            paidInstallments = 15, pendingBalance = 2_000_000, asOf = "2026-11-13",
        )
        val today = LocalDate.of(2026, 12, 4)
        val next = CardCalculator.nextStatement(visa, listOf(mp, avance), today)
        val mpLine = next.lines.first { it.charge.id == "mp" }
        assertEquals(12, mpLine.number)
        assertEquals(20_000, mpLine.total)
        val avLine = next.lines.first { it.charge.id == "av" }
        assertEquals(16, avLine.number)
        assertEquals(Money.round(2_000_000 * 0.02), avLine.interest)
        assertEquals(Money.round(ImpactCalculator.installment(2_000_000, 0.02, 21)), avLine.total)
        // En enero la de la tienda ya terminó.
        val jan = CardCalculator.statement(visa, listOf(mp, avance), LocalDate.of(2027, 1, 13))
        assertNull(jan.lines.firstOrNull { it.charge.id == "mp" })
        // Hoy (antes del corte) aún faltan 20.000; después del corte de diciembre ya terminó.
        assertEquals(20_000, CardCalculator.status(mp, visa, today).pending)
        val after = CardCalculator.status(mp, visa, LocalDate.of(2026, 12, 20))
        assertTrue(after.finished)
        assertEquals(12, after.paidInstallments)
        assertEquals(0, after.pending)
    }

    @Test fun estadoDeUnaCompraNueva() {
        val c = compra(1_200_000, 12, "2026-12-05")
        val s0 = CardCalculator.status(c, visa, LocalDate.of(2026, 12, 6))
        assertEquals(0, s0.paidInstallments)
        assertEquals(1_200_000, s0.pending)
        assertEquals(LocalDate.of(2026, 12, 13), s0.nextCut)
        val s2 = CardCalculator.status(c, visa, LocalDate.of(2027, 1, 20))
        assertEquals(2, s2.paidInstallments)
        assertEquals(3, s2.next!!.number)
        assertEquals(LocalDate.of(2027, 2, 13), s2.nextCut)
    }

    @Test fun pagoDeTarjetaCuentaComoGastoDelMes() {
        val today = LocalDate.of(2026, 12, 20)
        val base = BudgetCalculator.compute(Sample.MONTHLY_INCOME, Sample.categories, Sample.debts, Sample.goals, emptyList(), today)
        // Pagar menos que la cuota planeada no cambia el presupuesto: ya estaba reservada.
        val small = BudgetCalculator.compute(
            Sample.MONTHLY_INCOME, Sample.categories, Sample.debts, Sample.goals, emptyList(), today,
            payments = listOf(DebtPayment("p", "tarjeta-b", 100_000, "2026-12-02", extra = false)),
        )
        assertEquals(base.debtPayments, small.debtPayments)
        assertEquals(100_000, small.debtPaid)
        // Pagar más que lo planeado sale del libre del mes.
        val big = BudgetCalculator.compute(
            Sample.MONTHLY_INCOME, Sample.categories, Sample.debts, Sample.goals, emptyList(), today,
            payments = listOf(DebtPayment("p", "tarjeta-b", 1_000_000, "2026-12-02", extra = false)),
        )
        assertEquals(base.debtPayments + 1_000_000 - (400_000 + 5_000), big.debtPayments)
        // Un pago de otro mes no cuenta.
        val old = BudgetCalculator.compute(
            Sample.MONTHLY_INCOME, Sample.categories, Sample.debts, Sample.goals, emptyList(), today,
            payments = listOf(DebtPayment("p", "tarjeta-b", 1_000_000, "2026-11-02", extra = false)),
        )
        assertEquals(base.debtPayments, old.debtPayments)
    }

    @Test fun copiaConHistorialDeTarjetas() {
        val b = Backup(
            exportedAt = "2026-12-04T10:00:00-05:00",
            settings = BackupSettings(Sample.MONTHLY_INCOME, 1, 192, createdAt = "2026-12-01T08:00:00-05:00"),
            debts = listOf(visa),
            cardCharges = listOf(compra(100_000, 3, "2026-12-01")),
            debtPayments = listOf(DebtPayment("p", "visa", 50_000, "2026-12-02", extra = false)),
        )
        assertEquals(b, BackupCodec.decode(BackupCodec.encode(b)))
        assertTrue(BackupCodec.summary(b).contains("1 cargo de tarjeta"))
        val huerfano = b.copy(cardCharges = listOf(compra(1, 1, "2026-12-01").copy(debtId = "otra")))
        assertFailsWith<InvalidBackupException> { BackupCodec.decode(BackupCodec.encode(huerfano)) }
    }
}
