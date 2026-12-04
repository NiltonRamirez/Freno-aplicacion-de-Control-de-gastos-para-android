package co.freno.core

import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit

/** Una cuota de un cargo dentro de un extracto. */
data class InstallmentLine(
    val charge: CardCharge,
    /** Número de esta cuota (1 = la primera). */
    val number: Int,
    val of: Int,
    val capital: Long,
    val interest: Long,
    /** Capital que falta después de pagar esta cuota. */
    val balanceAfter: Long,
) {
    val total: Long get() = capital + interest
}

/** Lo que se espera en un extracto de la tarjeta. */
data class CardStatement(
    /** Fecha de corte. */
    val cut: LocalDate,
    /** Fecha límite de pago, si la tarjeta tiene día de pago. */
    val due: LocalDate?,
    val lines: List<InstallmentLine>,
    /** Cuota de manejo, seguro y otros cargos fijos. */
    val fees: Long,
) {
    val capital: Long get() = lines.sumOf { it.capital }
    val interest: Long get() = lines.sumOf { it.interest }
    val total: Long get() = capital + interest + fees
}

/** Cómo va un cargo a una fecha. */
data class ChargeStatus(
    /** Cuotas ya cobradas en extractos que cortaron hasta esa fecha. */
    val paidInstallments: Int,
    /** Capital que falta. */
    val pending: Long,
    /** Siguiente cuota que se va a cobrar, o null si ya terminó. */
    val next: InstallmentLine?,
    /** Corte en que se cobra [next]. */
    val nextCut: LocalDate?,
) {
    val finished: Boolean get() = next == null
}

object CardCalculator {
    /** Corte en el mes dado; si el mes no tiene ese día, el último día del mes. */
    fun cutIn(month: YearMonth, cutoffDay: Int?): LocalDate =
        month.atDay(minOf(cutoffDay ?: 31, month.lengthOfMonth()).coerceAtLeast(1))

    /** Primer corte en [date] o después. */
    fun cutOnOrAfter(date: LocalDate, cutoffDay: Int?): LocalDate {
        val thisMonth = cutIn(YearMonth.from(date), cutoffDay)
        return if (thisMonth >= date) thisMonth else cutIn(YearMonth.from(date).plusMonths(1), cutoffDay)
    }

    /** Primer corte estrictamente después de [date]. */
    fun cutAfter(date: LocalDate, cutoffDay: Int?): LocalDate = cutOnOrAfter(date.plusDays(1), cutoffDay)

    /** Fecha límite de pago del extracto que corta en [cut]: el mismo mes si el día es posterior al corte, si no el siguiente. */
    fun dueDate(cut: LocalDate, paymentDay: Int?): LocalDate? {
        paymentDay ?: return null
        val month = if (paymentDay > cut.dayOfMonth) YearMonth.from(cut) else YearMonth.from(cut).plusMonths(1)
        return month.atDay(minOf(paymentDay, month.lengthOfMonth()))
    }

    /** Corte en que se cobra la primera cuota que falta del cargo. */
    fun firstCut(charge: CardCharge, cutoffDay: Int?): LocalDate {
        val asOf = charge.asOf?.let(LocalDate::parse)
        return if (asOf != null) cutAfter(asOf, cutoffDay) else cutOnOrAfter(LocalDate.parse(charge.date), cutoffDay)
    }

    /**
     * Todas las cuotas que faltan del cargo, empezando por [firstCut].
     * Con interés: cuota fija (sistema francés) a [rateEM] sobre el capital que falta, como hace el banco.
     * Sin interés (o en una sola cuota): el capital se reparte en partes iguales y no hay intereses.
     */
    fun schedule(charge: CardCharge, rateEM: Double?): List<InstallmentLine> {
        val n = charge.installments.coerceAtLeast(1)
        val done = if (charge.asOf != null) charge.paidInstallments.coerceIn(0, n) else 0
        var balance = if (charge.asOf != null) charge.pendingBalance ?: charge.amount else charge.amount
        val remaining = n - done
        if (remaining <= 0 || balance <= 0) return emptyList()
        val withInterest = !charge.interestFree && n > 1 && rateEM != null && rateEM > 0
        val lines = ArrayList<InstallmentLine>(remaining)
        for (i in 0 until remaining) {
            val left = remaining - i
            val interest = if (withInterest) Money.round(balance * rateEM!!) else 0L
            val capital = when {
                left == 1 -> balance
                withInterest -> (Money.round(ImpactCalculator.installment(balance, rateEM!!, left)) - interest).coerceIn(0, balance)
                else -> Money.round(balance.toDouble() / left)
            }
            balance -= capital
            lines += InstallmentLine(charge, done + i + 1, n, capital, interest, balance)
        }
        return lines
    }

    private fun monthsBetween(from: LocalDate, to: LocalDate): Long =
        ChronoUnit.MONTHS.between(YearMonth.from(from), YearMonth.from(to))

    /** La cuota del cargo que cae en el extracto que corta en [cut], o null si no le toca ninguna. */
    fun lineAt(charge: CardCharge, debt: Debt, cut: LocalDate): InstallmentLine? {
        val index = monthsBetween(firstCut(charge, debt.cutoffDay), cut)
        if (index < 0) return null
        return schedule(charge, debt.rateEM).getOrNull(index.toInt())
    }

    /** Extracto esperado que corta en [cut]: las cuotas de cada cargo más los cargos fijos. */
    fun statement(debt: Debt, charges: List<CardCharge>, cut: LocalDate): CardStatement = CardStatement(
        cut = cut,
        due = dueDate(cut, debt.paymentDay),
        lines = charges.filter { it.debtId == debt.id }.mapNotNull { lineAt(it, debt, cut) },
        fees = debt.monthlyFees,
    )

    /** Próximo extracto: el que corta hoy o el siguiente corte. */
    fun nextStatement(debt: Debt, charges: List<CardCharge>, today: LocalDate): CardStatement =
        statement(debt, charges, cutOnOrAfter(today, debt.cutoffDay))

    /** Los próximos [count] extractos, empezando por el siguiente corte. */
    fun upcoming(debt: Debt, charges: List<CardCharge>, today: LocalDate, count: Int = 6): List<CardStatement> {
        val first = cutOnOrAfter(today, debt.cutoffDay)
        return (0 until count).map { i -> statement(debt, charges, cutIn(YearMonth.from(first).plusMonths(i.toLong()), debt.cutoffDay)) }
    }

    /** Cómo va el cargo hoy: cuotas cobradas en cortes anteriores a hoy, lo que falta y la siguiente cuota. */
    fun status(charge: CardCharge, debt: Debt, today: LocalDate): ChargeStatus {
        val first = firstCut(charge, debt.cutoffDay)
        val next = cutOnOrAfter(today, debt.cutoffDay)
        val lines = schedule(charge, debt.rateEM)
        val already = monthsBetween(first, next).coerceAtLeast(0).toInt().coerceAtMost(lines.size)
        val alreadyPaidBefore = if (charge.asOf != null) charge.paidInstallments.coerceIn(0, charge.installments) else 0
        val startBalance = if (charge.asOf != null) charge.pendingBalance ?: charge.amount else charge.amount
        val pending = if (lines.isEmpty()) 0 else if (already == 0) startBalance else lines[already - 1].balanceAfter
        val nextLine = lines.getOrNull(already)
        return ChargeStatus(
            paidInstallments = alreadyPaidBefore + already,
            pending = pending,
            next = nextLine,
            nextCut = nextLine?.let { cutIn(YearMonth.from(first).plusMonths(already.toLong()), debt.cutoffDay) },
        )
    }

    /** Capital pendiente de todos los cargos de la tarjeta hoy. */
    fun pendingCapital(debt: Debt, charges: List<CardCharge>, today: LocalDate): Long =
        charges.filter { it.debtId == debt.id }.sumOf { status(it, debt, today).pending }
}
