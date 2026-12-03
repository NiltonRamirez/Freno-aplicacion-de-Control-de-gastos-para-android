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
)

/** Ingreso adicional (prima, trabajo extra, venta…) que suma al libre del mes en que llega. */
@Serializable
data class ExtraIncome(
    val id: String,
    val amount: Long,
    /** Fecha en que llegó (ISO yyyy-MM-dd, hora de Bogotá). */
    val date: String,
    val note: String? = null,
)

@Serializable
data class DebtPayment(
    val id: String,
    val debtId: String,
    val amount: Long,
    val date: String,
    val extra: Boolean,
)

@Serializable
data class GoalContribution(
    val id: String,
    val goalId: String,
    val amount: Long,
    val date: String,
)
