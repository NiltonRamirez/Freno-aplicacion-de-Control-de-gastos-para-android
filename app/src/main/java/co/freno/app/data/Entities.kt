package co.freno.app.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import co.freno.core.Account
import co.freno.core.AccountKind
import co.freno.core.AccountType
import co.freno.core.BackupSettings
import co.freno.core.CardCharge
import co.freno.core.Category
import co.freno.core.CategoryKind
import co.freno.core.Debt
import co.freno.core.DebtKind
import co.freno.core.DebtPayment
import co.freno.core.Expense
import co.freno.core.ExpenseStatus
import co.freno.core.EntryKind
import co.freno.core.ExtraIncome
import co.freno.core.Goal
import co.freno.core.GoalContribution
import co.freno.core.Investment
import co.freno.core.InvestmentMovement
import co.freno.core.InvestmentMovementKind
import co.freno.core.InvestmentType
import co.freno.core.JournalEntry
import co.freno.core.MonthlyReport
import co.freno.core.ReportBuilder
import co.freno.core.PaymentMethod
import co.freno.core.Person
import co.freno.core.Satellite
import co.freno.core.Posting
import co.freno.core.RecurringIncome

// Tablas de Room (PLAN.md, sección 4). Montos en pesos enteros; fechas ISO en hora de Bogotá.

@Entity(tableName = "settings")
data class SettingsEntity(
    @PrimaryKey val id: String = "main",
    val monthlyIncome: Long,
    val payday: Int,
    val hoursWorkedPerMonth: Int,
    val savingsProductName: String? = null,
    val savingsProductRateEA: Double? = null,
    val savingsProductMinAmount: Long? = null,
    val savingsProductTermMonths: Int? = null,
    val onboardingDone: Boolean = false,
    val createdAt: String,
) {
    fun toBackup() = BackupSettings(
        monthlyIncome, payday, hoursWorkedPerMonth, savingsProductName, savingsProductRateEA,
        savingsProductMinAmount, savingsProductTermMonths, onboardingDone, createdAt,
    )

    companion object {
        fun from(s: BackupSettings) = SettingsEntity(
            id = "main",
            monthlyIncome = s.monthlyIncome,
            payday = s.payday,
            hoursWorkedPerMonth = s.hoursWorkedPerMonth,
            savingsProductName = s.savingsProductName,
            savingsProductRateEA = s.savingsProductRateEA,
            savingsProductMinAmount = s.savingsProductMinAmount,
            savingsProductTermMonths = s.savingsProductTermMonths,
            onboardingDone = s.onboardingDone,
            createdAt = s.createdAt,
        )
    }
}

@Entity(tableName = "categories")
data class CategoryEntity(
    @PrimaryKey val id: String,
    val name: String,
    val icon: String,
    val kind: String, // "fijo" | "variable"
    val monthlyBudget: Long,
    val archived: Boolean,
) {
    fun toDomain() = Category(id, name, icon, if (kind == "fijo") CategoryKind.FIJO else CategoryKind.VARIABLE, monthlyBudget, archived)

    companion object {
        fun from(c: Category) = CategoryEntity(
            c.id, c.name, c.icon, if (c.kind == CategoryKind.FIJO) "fijo" else "variable", c.monthlyBudget, c.archived,
        )
    }
}

@Entity(tableName = "debts")
data class DebtEntity(
    @PrimaryKey val id: String,
    val name: String,
    val kind: String, // "tarjeta" | "credito"
    val balance: Long,
    val initialBalance: Long,
    val monthlyPayment: Long,
    val monthlyFees: Long,
    val rateEM: Double?,
    val endDate: String?,
    val isMom: Boolean,
    /** v3: deuda eliminada por el usuario (se conserva para el historial de gastos). */
    @ColumnInfo(defaultValue = "0") val archived: Boolean = false,
    /** v8: día de corte y día de pago de la tarjeta. */
    val cutoffDay: Int? = null,
    val paymentDay: Int? = null,
) {
    fun toDomain() = Debt(
        id, name, if (kind == "tarjeta") DebtKind.TARJETA else DebtKind.CREDITO,
        balance, initialBalance, monthlyPayment, monthlyFees, rateEM, endDate, isMom, archived, cutoffDay, paymentDay,
    )

    companion object {
        fun from(d: Debt) = DebtEntity(
            d.id, d.name, if (d.kind == DebtKind.TARJETA) "tarjeta" else "credito",
            d.balance, d.initialBalance, d.monthlyPayment, d.monthlyFees, d.rateEM, d.endDate, d.isMom, d.archived,
            d.cutoffDay, d.paymentDay,
        )
    }
}

/** v8: historial de cargos de cada tarjeta. */
@Entity(tableName = "card_charges", indices = [Index("debtId"), Index("expenseId")])
data class CardChargeEntity(
    @PrimaryKey val id: String,
    val debtId: String,
    val description: String,
    val date: String,
    val amount: Long,
    val installments: Int,
    val interestFree: Boolean,
    val paidInstallments: Int,
    val pendingBalance: Long?,
    val asOf: String?,
    val expenseId: String?,
) {
    fun toDomain() = CardCharge(
        id, debtId, description, date, amount, installments, interestFree, paidInstallments, pendingBalance, asOf, expenseId,
    )

    companion object {
        fun from(c: CardCharge) = CardChargeEntity(
            c.id, c.debtId, c.description, c.date, c.amount, c.installments, c.interestFree,
            c.paidInstallments, c.pendingBalance, c.asOf, c.expenseId,
        )
    }
}

@Entity(tableName = "debt_payments", indices = [Index("debtId")])
data class DebtPaymentEntity(
    @PrimaryKey val id: String,
    val debtId: String,
    val amount: Long,
    val date: String,
    val extra: Boolean,
    /** v10: cuenta de la que salió el pago. */
    val fromAccountId: String? = null,
) {
    fun toDomain() = DebtPayment(id, debtId, amount, date, extra, fromAccountId)

    companion object {
        fun from(p: DebtPayment) = DebtPaymentEntity(p.id, p.debtId, p.amount, p.date, p.extra, p.fromAccountId)
    }
}

@Entity(tableName = "goals")
data class GoalEntity(
    @PrimaryKey val id: String, // "emergencia" | "producto"
    val name: String,
    val target: Long,
    val saved: Long,
    val monthlyPlan: Long,
) {
    fun toDomain() = Goal(id, name, target, saved, monthlyPlan)

    companion object {
        fun from(g: Goal) = GoalEntity(g.id, g.name, g.target, g.saved, g.monthlyPlan)
    }
}

@Entity(tableName = "goal_contributions", indices = [Index("goalId")])
data class GoalContributionEntity(
    @PrimaryKey val id: String,
    val goalId: String,
    val amount: Long,
    val date: String,
) {
    fun toDomain() = GoalContribution(id, goalId, amount, date)

    companion object {
        fun from(c: GoalContribution) = GoalContributionEntity(c.id, c.goalId, c.amount, c.date)
    }
}

@Entity(tableName = "expenses", indices = [Index("date"), Index("status"), Index(value = ["remoteId"], unique = true)])
data class ExpenseEntity(
    @PrimaryKey val id: String,
    val amount: Long,
    val categoryId: String,
    val methodType: String, // "efectivo" | "debito" | "tarjeta"
    val methodDebtId: String?,
    val methodInstallments: Int?,
    val note: String?,
    val date: String,
    val status: String, // "confirmado" | "pausado" | "descartado"
    val pausedUntil: String?,
    val createdAt: String,
    /** v7: compra con tarjeta sin intereses. */
    @ColumnInfo(defaultValue = "0") val methodInterestFree: Boolean = false,
    /** v10: cuenta de la que salió (efectivo o débito). */
    val accountId: String? = null,
    /** v12: persona a cargo (null = de Nilton), comentario y id del gasto en Freno Satélite. */
    val personId: String? = null,
    val comment: String? = null,
    val remoteId: String? = null,
) {
    fun toDomain() = Expense(
        id = id,
        amount = amount,
        categoryId = categoryId,
        method = when (methodType) {
            "tarjeta" -> PaymentMethod.Tarjeta(methodDebtId.orEmpty(), methodInstallments ?: 1, methodInterestFree)
            "debito" -> PaymentMethod.Debito
            else -> PaymentMethod.Efectivo
        },
        note = note,
        date = date,
        status = ExpenseStatus.valueOf(status.uppercase()),
        pausedUntil = pausedUntil,
        createdAt = createdAt,
        accountId = accountId,
        personId = personId,
        comment = comment,
        remoteId = remoteId,
    )

    companion object {
        fun from(e: Expense): ExpenseEntity {
            val m = e.method
            return ExpenseEntity(
                id = e.id,
                amount = e.amount,
                categoryId = e.categoryId,
                methodType = when (m) {
                    is PaymentMethod.Tarjeta -> "tarjeta"
                    PaymentMethod.Debito -> "debito"
                    PaymentMethod.Efectivo -> "efectivo"
                },
                methodDebtId = (m as? PaymentMethod.Tarjeta)?.debtId,
                methodInstallments = (m as? PaymentMethod.Tarjeta)?.installments,
                note = e.note,
                date = e.date,
                status = e.status.name.lowercase(),
                pausedUntil = e.pausedUntil,
                createdAt = e.createdAt,
                methodInterestFree = (m as? PaymentMethod.Tarjeta)?.interestFree ?: false,
                accountId = e.accountId,
                personId = e.personId,
                comment = e.comment,
                remoteId = e.remoteId,
            )
        }
    }
}

@Entity(tableName = "extra_incomes", indices = [Index("date")])
data class ExtraIncomeEntity(
    @PrimaryKey val id: String,
    val amount: Long,
    val date: String,
    val note: String?,
    /** v10: cuenta a la que llegó. */
    val toAccountId: String? = null,
) {
    fun toDomain() = ExtraIncome(id, amount, date, note, toAccountId)

    companion object {
        fun from(i: ExtraIncome) = ExtraIncomeEntity(i.id, i.amount, i.date, i.note, i.toAccountId)
    }
}

@Entity(tableName = "investments")
data class InvestmentEntity(
    @PrimaryKey val id: String,
    val name: String,
    val institution: String?,
    val type: String, // "cajita" | "cdt"
    val balance: Long,
    val rateEA: Double?,
    val startDate: String,
    val maturityDate: String?,
    val archived: Boolean,
    /** v5: último día hasta el que se sumó el rendimiento diario de una cajita. */
    val lastAccrualDate: String? = null,
) {
    fun toDomain() = Investment(
        id, name, institution, if (type == "cdt") InvestmentType.CDT else InvestmentType.CAJITA,
        balance, rateEA, startDate, maturityDate, archived, lastAccrualDate,
    )

    companion object {
        fun from(i: Investment) = InvestmentEntity(
            i.id, i.name, i.institution, if (i.type == InvestmentType.CDT) "cdt" else "cajita",
            i.balance, i.rateEA, i.startDate, i.maturityDate, i.archived, i.lastAccrualDate,
        )
    }
}

@Entity(tableName = "investment_movements", indices = [Index("date")])
data class InvestmentMovementEntity(
    @PrimaryKey val id: String,
    val kind: String, // "apertura" | "transferencia" | "rendimiento"
    val fromId: String?,
    val toId: String?,
    val amount: Long,
    val date: String,
    val note: String?,
    /** v10: cuál de tus cuentas es "tu cuenta" en este movimiento. */
    val accountId: String? = null,
) {
    fun toDomain() = InvestmentMovement(id, InvestmentMovementKind.valueOf(kind.uppercase()), fromId, toId, amount, date, note, accountId)

    companion object {
        fun from(m: InvestmentMovement) =
            InvestmentMovementEntity(m.id, m.kind.name.lowercase(), m.fromId, m.toId, m.amount, m.date, m.note, m.accountId)
    }
}

/** Reporte mensual guardado como JSON (foto del mes al momento de cerrarlo). */
@Entity(tableName = "monthly_reports")
data class MonthlyReportEntity(
    @PrimaryKey val month: String,
    val generatedAt: String,
    val json: String,
) {
    fun toDomain(): MonthlyReport = ReportBuilder.decode(json)

    companion object {
        fun from(r: MonthlyReport) = MonthlyReportEntity(r.month, r.generatedAt, ReportBuilder.encode(r))
    }
}

// --- v9: cuentas unificadas con partida doble (core/Ledger.kt) ---------------------------------

@Entity(tableName = "accounts")
data class AccountEntity(
    @PrimaryKey val id: String,
    val name: String,
    val type: String, // "activo" | "pasivo" | "ingreso" | "gasto" | "patrimonio"
    val kind: String, // "banco" | "billetera" | "efectivo" | "inversion" | "tarjeta" | "credito" | "otra"
    val institution: String?,
    val chargesGmf: Boolean,
    val linkedId: String?,
    val archived: Boolean,
) {
    fun toDomain() = Account(
        id, name, AccountType.valueOf(type.uppercase()), AccountKind.valueOf(kind.uppercase()),
        institution, chargesGmf, linkedId, archived,
    )

    companion object {
        fun from(a: Account) = AccountEntity(
            a.id, a.name, a.type.name.lowercase(), a.kind.name.lowercase(), a.institution, a.chargesGmf, a.linkedId, a.archived,
        )
    }
}

/** Encabezado de un asiento. Sus líneas van en [PostingEntity]. */
@Entity(tableName = "journal_entries", indices = [Index("date"), Index("sourceId")])
data class JournalEntryEntity(
    @PrimaryKey val id: String,
    val date: String,
    val description: String,
    val kind: String, // EntryKind en minúsculas
    val sourceId: String?,
) {
    fun toDomain(postings: List<PostingEntity>) = JournalEntry(
        id, date, description, EntryKind.valueOf(kind.uppercase()),
        postings.sortedBy { it.lineNo }.map { Posting(it.accountId, it.amount) }, sourceId,
    )

    companion object {
        fun from(e: JournalEntry) = JournalEntryEntity(e.id, e.date, e.description, e.kind.name.lowercase(), e.sourceId)
        fun postingsOf(e: JournalEntry) = e.postings.mapIndexed { i, p -> PostingEntity(e.id, i, p.accountId, p.amount) }
    }
}

/** Una línea de un asiento: positiva entra a la cuenta, negativa sale. */
@Entity(tableName = "postings", primaryKeys = ["entryId", "lineNo"], indices = [Index("accountId")])
data class PostingEntity(
    val entryId: String,
    val lineNo: Int,
    val accountId: String,
    val amount: Long,
)

@Entity(tableName = "recurring_incomes")
data class RecurringIncomeEntity(
    @PrimaryKey val id: String,
    val name: String,
    val baseAmount: Long,
    val toAccountId: String,
    val day: Int,
    val incomeAccountId: String,
) {
    fun toDomain() = RecurringIncome(id, name, baseAmount, toAccountId, day, incomeAccountId)

    companion object {
        fun from(r: RecurringIncome) = RecurringIncomeEntity(r.id, r.name, r.baseAmount, r.toAccountId, r.day, r.incomeAccountId)
    }
}

// --- v12: personas a cargo y Freno Satélite (core/Satellite.kt) ---------------------------------

@Entity(tableName = "persons")
data class PersonEntity(
    @PrimaryKey val id: String,
    val name: String,
    val categoryId: String,
    val debtId: String?,
    val cardLast4: String?,
    val archived: Boolean,
) {
    fun toDomain() = Person(id, name, categoryId, debtId, cardLast4, archived)

    companion object {
        fun from(p: Person) = PersonEntity(p.id, p.name, p.categoryId, p.debtId, p.cardLast4, p.archived)
    }
}

/** Un celular con Freno Satélite emparejado. [lastHost] y [lastPort]: dónde se encontró la última vez. */
@Entity(tableName = "satellites")
data class SatelliteEntity(
    @PrimaryKey val id: String,
    val personId: String,
    val key: String,
    val pairedAt: String,
    val lastSyncAt: String?,
    val lastHost: String?,
    val lastPort: Int?,
) {
    fun toDomain() = Satellite(id, personId, key, pairedAt, lastSyncAt)

    companion object {
        fun from(s: Satellite) = SatelliteEntity(s.id, s.personId, s.key, s.pairedAt, s.lastSyncAt, null, null)
    }
}
