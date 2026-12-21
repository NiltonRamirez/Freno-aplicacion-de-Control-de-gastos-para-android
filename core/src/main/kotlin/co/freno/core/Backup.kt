package co.freno.core

import kotlinx.serialization.SerializationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Ajustes tal como se guardan en la copia (PLAN.md, sección 4: Settings). */
@Serializable
data class BackupSettings(
    val monthlyIncome: Long,
    val payday: Int,
    val hoursWorkedPerMonth: Int,
    val savingsProductName: String? = null,
    val savingsProductRateEA: Double? = null,
    val savingsProductMinAmount: Long? = null,
    val savingsProductTermMonths: Int? = null,
    val onboardingDone: Boolean = false,
    val createdAt: String,
)

/**
 * Archivo de copia de seguridad (PLAN.md, sección 8). Todas las tablas, más la versión del formato.
 * Las listas tienen valor por defecto para que una copia vieja se pueda importar en una versión nueva.
 */
@Serializable
data class Backup(
    val app: String = APP_ID,
    val formatVersion: Int = CURRENT_FORMAT,
    val exportedAt: String,
    val settings: BackupSettings,
    val categories: List<Category> = emptyList(),
    val debts: List<Debt> = emptyList(),
    val debtPayments: List<DebtPayment> = emptyList(),
    val goals: List<Goal> = emptyList(),
    val goalContributions: List<GoalContribution> = emptyList(),
    val expenses: List<Expense> = emptyList(),
    val extraIncomes: List<ExtraIncome> = emptyList(),
    /** Desde el formato 2. */
    val investments: List<Investment> = emptyList(),
    val investmentMovements: List<InvestmentMovement> = emptyList(),
    /** Desde el formato 3. */
    val monthlyReports: List<MonthlyReport> = emptyList(),
    /** Desde el formato 4: historial de cargos de cada tarjeta. */
    val cardCharges: List<CardCharge> = emptyList(),
    /** Desde el formato 5: cuentas unificadas con partida doble. Vacías en copias viejas. */
    val accounts: List<Account> = emptyList(),
    val journalEntries: List<JournalEntry> = emptyList(),
    val recurringIncomes: List<RecurringIncome> = emptyList(),
    /** Desde el formato 6: personas a cargo y celulares con Freno Satélite emparejados (con su clave). */
    val persons: List<Person> = emptyList(),
    val satellites: List<Satellite> = emptyList(),
) {
    companion object {
        const val APP_ID = "freno"
        /** 1: v1.3 · 2: v1.4 (inversiones) · 3: v1.5 (reportes mensuales) · 4: v1.7 (historial de tarjetas) ·
         *  5: v2 (cuentas y movimientos de partida doble) · 6: personas a cargo y Freno Satélite. */
        const val CURRENT_FORMAT = 6
    }
}

class InvalidBackupException(message: String) : Exception(message)

object BackupCodec {
    private val json = Json {
        prettyPrint = true
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    fun encode(backup: Backup): String = json.encodeToString(Backup.serializer(), backup)

    /** Lee y valida una copia. Lanza [InvalidBackupException] con un mensaje para el usuario. */
    fun decode(text: String): Backup {
        val backup = try {
            json.decodeFromString(Backup.serializer(), text)
        } catch (e: SerializationException) {
            throw InvalidBackupException("El archivo no es una copia de Freno válida.")
        } catch (e: IllegalArgumentException) {
            throw InvalidBackupException("El archivo no es una copia de Freno válida.")
        }
        validate(backup)
        return backup
    }

    private fun validate(b: Backup) {
        fun fail(msg: String): Nothing = throw InvalidBackupException(msg)
        if (b.app != Backup.APP_ID) fail("El archivo no es una copia de Freno.")
        if (b.formatVersion < 1) fail("La copia tiene una versión desconocida.")
        if (b.formatVersion > Backup.CURRENT_FORMAT) {
            fail("La copia es de una versión más nueva de Freno. Actualiza la app antes de importarla.")
        }
        if (b.settings.monthlyIncome < 0) fail("La copia tiene un ingreso negativo.")
        fun <T> unique(items: List<T>, what: String, id: (T) -> String) {
            if (items.map(id).toSet().size != items.size) fail("La copia tiene $what repetidos.")
        }
        unique(b.categories, "categorías") { it.id }
        unique(b.debts, "deudas") { it.id }
        unique(b.goals, "metas") { it.id }
        unique(b.expenses, "gastos") { it.id }
        unique(b.extraIncomes, "ingresos") { it.id }
        unique(b.investments, "inversiones") { it.id }
        unique(b.investmentMovements, "movimientos de inversión") { it.id }
        unique(b.monthlyReports, "reportes") { it.month }
        unique(b.cardCharges, "cargos de tarjeta") { it.id }
        unique(b.debtPayments, "pagos de deudas") { it.id }
        val debtIds = b.debts.map { it.id }.toSet()
        if (b.cardCharges.any { it.debtId !in debtIds } || b.debtPayments.any { it.debtId !in debtIds }) {
            fail("La copia tiene cargos o pagos de una tarjeta que no existe.")
        }
        if (b.cardCharges.any { it.amount < 0 || it.installments < 1 || (it.pendingBalance ?: 0) < 0 }) {
            fail("La copia tiene cargos de tarjeta inválidos.")
        }
        unique(b.accounts, "cuentas") { it.id }
        unique(b.journalEntries, "movimientos de cuentas") { it.id }
        unique(b.recurringIncomes, "ingresos fijos") { it.id }
        unique(b.persons, "personas a cargo") { it.id }
        unique(b.satellites, "satélites") { it.id }
        val categoryIds = b.categories.map { it.id }.toSet()
        if (b.persons.any { it.categoryId !in categoryIds }) fail("La copia tiene personas a cargo sin su categoría.")
        val personIds = b.persons.map { it.id }.toSet()
        if (b.satellites.any { it.personId !in personIds }) fail("La copia tiene satélites de una persona que no existe.")
        if (b.expenses.any { it.personId != null && it.personId !in personIds }) fail("La copia tiene gastos de una persona que no existe.")
        val accounts = b.accounts.associateBy { it.id }
        b.journalEntries.forEach { e ->
            if (e.postings.size < 2 || e.postings.sumOf { it.amount } != 0L) {
                fail("La copia tiene movimientos de cuentas que no cuadran.")
            }
            if (e.postings.any { it.accountId !in accounts }) fail("La copia tiene movimientos de una cuenta que no existe.")
        }
        if (b.recurringIncomes.any { it.toAccountId !in accounts || it.incomeAccountId !in accounts || it.baseAmount < 0 }) {
            fail("La copia tiene ingresos fijos inválidos.")
        }
        if (b.investments.any { it.balance < 0 }) fail("La copia tiene inversiones con saldo negativo.")
        if (b.expenses.any { it.amount < 0 } || b.extraIncomes.any { it.amount < 0 }) {
            fail("La copia tiene montos negativos.")
        }
    }

    /** Resumen para confirmar antes de importar, ej.: "312 gastos, 4 deudas, 7 categorías". */
    fun summary(b: Backup): String {
        fun part(n: Int, one: String, many: String) = if (n == 1) "1 $one" else "$n $many"
        return listOf(
            part(b.expenses.size, "gasto", "gastos"),
            part(b.debts.count { !it.archived }, "deuda", "deudas"),
            part(b.categories.count { !it.archived }, "categoría", "categorías"),
            part(b.extraIncomes.size, "ingreso extra", "ingresos extra"),
        ).plus(
            b.cardCharges.size.takeIf { it > 0 }?.let { part(it, "cargo de tarjeta", "cargos de tarjeta") },
        ).plus(
            b.investments.count { !it.archived }.takeIf { it > 0 }?.let { part(it, "inversión", "inversiones") },
        ).plus(
            b.accounts.count { !it.archived && it.type == AccountType.ACTIVO && it.kind != AccountKind.INVERSION }
                .takeIf { it > 0 }?.let { part(it, "cuenta", "cuentas") },
        ).filterNotNull().joinToString(", ")
    }
}
