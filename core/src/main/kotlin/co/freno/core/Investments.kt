package co.freno.core

import kotlinx.serialization.Serializable
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.pow

@Serializable
enum class InvestmentType { CAJITA, CDT }

/**
 * Una inversión: cajita (disponible siempre) o CDT (bloqueado hasta su vencimiento).
 * [balance] es el saldo actual en pesos; cambia con los movimientos y los rendimientos anotados.
 */
@Serializable
data class Investment(
    val id: String,
    val name: String,
    val institution: String? = null,
    val type: InvestmentType,
    val balance: Long,
    /** Tasa efectiva anual, ej. 0.105 = 10,5 % EA. Null si no se sabe. */
    val rateEA: Double? = null,
    /** Fecha de apertura (ISO yyyy-MM-dd). */
    val startDate: String,
    /** Solo CDT: fecha en que el dinero vuelve a estar disponible. */
    val maturityDate: String? = null,
    val archived: Boolean = false,
    /** Solo cajitas: último día hasta el que ya se sumó el rendimiento. Null = desde la apertura. */
    val lastAccrualDate: String? = null,
)

@Serializable
enum class InvestmentMovementKind {
    APERTURA,
    TRANSFERENCIA,
    /** Rendimiento diario que la app suma sola a una cajita. */
    RENDIMIENTO,
    /** Corrección para igualar el saldo que muestra el banco (puede ser negativa). */
    AJUSTE,
}

/**
 * Movimiento de saldo. [fromId] o [toId] en null significa "tu cuenta".
 * No cuenta como gasto ni como ingreso del presupuesto.
 */
@Serializable
data class InvestmentMovement(
    val id: String,
    val kind: InvestmentMovementKind,
    val fromId: String? = null,
    val toId: String? = null,
    val amount: Long,
    val date: String,
    val note: String? = null,
    /** v2: cuál de tus cuentas es "tu cuenta" en este movimiento. Null = la cuenta principal. */
    val accountId: String? = null,
)

data class CdtProjection(
    val days: Long,
    val grossInterest: Long,
    /** Retención en la fuente sobre los intereses. */
    val withholding: Long,
    /** Lo que recibes al vencer: capital + intereses − retención. */
    val netAtMaturity: Long,
)

data class InvestmentSummary(
    val total: Long,
    /** Cajitas y CDT ya vencidos. */
    val available: Long,
    /** CDT que todavía no vencen. */
    val locked: Long,
    /** Rendimiento aproximado de un mes con las tasas actuales. */
    val monthlyYield: Long,
    val debtTotal: Long,
    /** Inversiones − saldo de deudas vigentes. */
    val netWorth: Long,
)

object InvestmentCalculator {
    /** Retención en la fuente sobre rendimientos financieros de CDT en Colombia. */
    const val CDT_WITHHOLDING = 0.04
    const val MATURITY_WARNING_DAYS = 7L

    fun dailyRate(ea: Double): Double = (1 + ea).pow(1.0 / 365) - 1
    fun monthlyRate(ea: Double): Double = (1 + ea).pow(1.0 / 12) - 1

    fun dailyYield(inv: Investment): Long? = inv.rateEA?.let { Money.round(inv.balance * dailyRate(it)) }
    fun monthlyYield(inv: Investment): Long? = inv.rateEA?.let { Money.round(inv.balance * monthlyRate(it)) }

    /**
     * Rendimiento diario compuesto de una cajita desde su último cálculo hasta [today]:
     * saldo · ((1 + EA)^(días/365) − 1). Devuelve la cajita actualizada y lo que sumó, o null si no
     * hay nada que sumar. Si el monto redondea a 0 no mueve la fecha, para que los días se acumulen.
     */
    fun accrue(inv: Investment, today: LocalDate): Pair<Investment, Long>? {
        if (inv.type != InvestmentType.CAJITA || inv.archived || inv.balance <= 0) return null
        val ea = inv.rateEA ?: return null
        val from = LocalDate.parse(inv.lastAccrualDate ?: inv.startDate)
        val days = ChronoUnit.DAYS.between(from, today)
        if (days <= 0) return null
        val amount = Money.round(inv.balance * ((1 + ea).pow(days / 365.0) - 1))
        if (amount <= 0) return null
        return inv.copy(balance = inv.balance + amount, lastAccrualDate = today.toString()) to amount
    }

    fun cdtProjection(inv: Investment): CdtProjection? {
        if (inv.type != InvestmentType.CDT) return null
        val ea = inv.rateEA ?: return null
        val maturity = inv.maturityDate ?: return null
        val days = ChronoUnit.DAYS.between(LocalDate.parse(inv.startDate), LocalDate.parse(maturity))
        if (days <= 0) return null
        val interest = Money.round(inv.balance * ((1 + ea).pow(days / 365.0) - 1))
        val withholding = Money.round(interest * CDT_WITHHOLDING)
        return CdtProjection(days, interest, withholding, inv.balance + interest - withholding)
    }

    fun isLocked(inv: Investment, today: LocalDate): Boolean =
        inv.type == InvestmentType.CDT && inv.maturityDate != null && today.isBefore(LocalDate.parse(inv.maturityDate))

    fun daysToMaturity(inv: Investment, today: LocalDate): Long? =
        inv.maturityDate?.let { ChronoUnit.DAYS.between(today, LocalDate.parse(it)) }

    /** CDT que vencen en los próximos [MATURITY_WARNING_DAYS] días (incluido hoy). */
    fun maturingSoon(investments: List<Investment>, today: LocalDate): List<Investment> =
        investments.filter { inv ->
            !inv.archived && inv.type == InvestmentType.CDT &&
                daysToMaturity(inv, today)?.let { it in 0..MATURITY_WARNING_DAYS } == true
        }.sortedBy { it.maturityDate }

    fun summary(investments: List<Investment>, debts: List<Debt>, today: LocalDate): InvestmentSummary {
        val active = investments.filterNot { it.archived }
        val locked = active.filter { isLocked(it, today) }.sumOf { it.balance }
        val total = active.sumOf { it.balance }
        val debtTotal = debts.filterNot { it.archived }.sumOf { it.balance }
        return InvestmentSummary(
            total = total,
            available = total - locked,
            locked = locked,
            monthlyYield = active.sumOf { monthlyYield(it) ?: 0 },
            debtTotal = debtTotal,
            netWorth = total - debtTotal,
        )
    }

    /** Valida un movimiento de saldo. Devuelve el mensaje de error o null si se puede hacer. */
    fun validateTransfer(from: Investment?, to: Investment?, amount: Long, today: LocalDate): String? = when {
        amount <= 0 -> "Escribe el monto a mover."
        from == null && to == null -> "Elige una cajita o un CDT como origen o destino."
        from != null && to != null && from.id == to.id -> "El origen y el destino son iguales."
        from != null && amount > from.balance -> "En ${from.name} solo tienes ${Money.format(from.balance)}."
        from != null && isLocked(from, today) ->
            "${from.name} está bloqueado hasta el ${from.maturityDate}. Un CDT no se puede retirar antes de vencer."
        to != null && to.type == InvestmentType.CDT ->
            "A un CDT no se le agrega dinero después de abrirlo. Abre un CDT nuevo."
        else -> null
    }
}
