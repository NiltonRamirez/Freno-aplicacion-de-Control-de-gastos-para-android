package co.freno.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

// Modelo de dominio de Freno (PLAN.md, sección 4).
// Todos los montos son pesos colombianos enteros (Long). Nunca se usan decimales para dinero.

enum class CategoryKind { FIJO, VARIABLE }

@Serializable
data class Category(
    val id: String,
    val name: String,
    val icon: String,
    val kind: CategoryKind,
    val monthlyBudget: Long,
    val archived: Boolean = false,
)

enum class DebtKind { TARJETA, CREDITO }

@Serializable
data class Debt(
    val id: String,
    val name: String,
    val kind: DebtKind,
    val balance: Long,
    val initialBalance: Long,
    val monthlyPayment: Long,
    val monthlyFees: Long,
    /** Tasa efectiva mensual. Null hasta que el usuario la copie de su extracto. */
    val rateEM: Double? = null,
    /** Fecha final (ISO yyyy-MM-dd) para créditos a plazo fijo. */
    val endDate: String? = null,
    val isMom: Boolean = false,
    /** true cuando el usuario la eliminó (por ejemplo, al saldarla). Se conserva para el historial. */
    val archived: Boolean = false,
    /** Tarjetas: día del mes en que corta el extracto (1–31). Null = fin de mes. */
    val cutoffDay: Int? = null,
    /** Tarjetas: día del mes en que vence el pago de ese extracto (1–31). */
    val paymentDay: Int? = null,
)

/**
 * Un cargo en el historial de una tarjeta: una compra, un avance o una suscripción.
 * Con interés se cobra la cuota fija a la tasa mensual de la tarjeta sobre lo que falta;
 * sin interés se reparte el valor en partes iguales.
 */
@Serializable
data class CardCharge(
    val id: String,
    val debtId: String,
    val description: String,
    /** Fecha de la compra (ISO yyyy-MM-dd). */
    val date: String,
    /** Valor original de la compra. */
    val amount: Long,
    /** Número total de cuotas (1 = una sola cuota). */
    val installments: Int,
    val interestFree: Boolean = false,
    /** Compras que ya venían del extracto: cuotas ya cobradas en el corte [asOf]. */
    val paidInstallments: Int = 0,
    /** Compras que ya venían del extracto: capital pendiente después del corte [asOf]. Null = [amount]. */
    val pendingBalance: Long? = null,
    /** Fecha de corte del extracto del que se copiaron los datos. Null = compra nueva. */
    val asOf: String? = null,
    /** Gasto de Freno que creó este cargo (al gastar con tarjeta). Null si se cargó a mano. */
    val expenseId: String? = null,
)

@Serializable
data class Goal(
    val id: String,
    val name: String,
    val target: Long,
    val saved: Long,
    val monthlyPlan: Long,
)

@Serializable
sealed interface PaymentMethod {
    @Serializable @SerialName("efectivo")
    data object Efectivo : PaymentMethod

    @Serializable @SerialName("debito")
    data object Debito : PaymentMethod

    @Serializable @SerialName("tarjeta")
    data class Tarjeta(
        val debtId: String,
        val installments: Int,
        /** Compra sin intereses (promoción o cuotas sin interés): solo se paga el valor de la compra. */
        val interestFree: Boolean = false,
    ) : PaymentMethod
}

enum class ExpenseStatus { CONFIRMADO, PAUSADO, DESCARTADO }

@Serializable
data class Expense(
    val id: String,
    val amount: Long,
    val categoryId: String,
    val method: PaymentMethod,
    val note: String? = null,
    /** Fecha del gasto (ISO yyyy-MM-dd, hora de Bogotá). */
    val date: String,
    val status: ExpenseStatus,
    val pausedUntil: String? = null,
    val createdAt: String,
    /** v2: cuenta de la que salió (efectivo o débito). Con tarjeta sale de la tarjeta. Null = la de siempre. */
    val accountId: String? = null,
    /** v6: persona a cargo a la que corresponde el gasto (null = de Nilton). */
    val personId: String? = null,
    /** v6: comentario de Nilton sobre el gasto (por ejemplo, en los gastos de su mamá). */
    val comment: String? = null,
    /** v6: "satelliteId:id" si llegó de Freno Satélite; evita registrarlo dos veces. */
    val remoteId: String? = null,
)

/** Ingreso adicional (prima, trabajo extra, venta…) que suma al libre del mes en que llega. */
@Serializable
data class ExtraIncome(
    val id: String,
    val amount: Long,
    /** Fecha en que llegó (ISO yyyy-MM-dd, hora de Bogotá). */
    val date: String,
    val note: String? = null,
    /** v2: cuenta a la que llegó. Null = BBVA Nómina. */
    val toAccountId: String? = null,
)

@Serializable
data class DebtPayment(
    val id: String,
    val debtId: String,
    val amount: Long,
    val date: String,
    val extra: Boolean,
    /** v2: cuenta de la que salió el pago. Null = BBVA Nómina. */
    val fromAccountId: String? = null,
)

@Serializable
data class GoalContribution(
    val id: String,
    val goalId: String,
    val amount: Long,
    val date: String,
)
