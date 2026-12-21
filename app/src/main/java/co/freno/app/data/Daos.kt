package co.freno.app.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface SettingsDao {
    @Query("SELECT * FROM settings WHERE id = 'main'")
    fun observe(): Flow<SettingsEntity?>

    @Query("SELECT * FROM settings WHERE id = 'main'")
    suspend fun get(): SettingsEntity?

    @Query("SELECT COUNT(*) FROM settings")
    suspend fun count(): Int

    @Upsert
    suspend fun upsert(settings: SettingsEntity)

    @Query("DELETE FROM settings")
    suspend fun deleteAll()
}

@Dao
interface CategoryDao {
    @Query("SELECT * FROM categories ORDER BY kind, name")
    fun observeAll(): Flow<List<CategoryEntity>>

    @Upsert
    suspend fun upsert(item: CategoryEntity)

    @Upsert
    suspend fun upsertAll(items: List<CategoryEntity>)

    @Query("SELECT * FROM categories")
    suspend fun getAll(): List<CategoryEntity>

    @Query("DELETE FROM categories")
    suspend fun deleteAll()
}

@Dao
interface DebtDao {
    @Query("SELECT * FROM debts ORDER BY balance DESC")
    fun observeAll(): Flow<List<DebtEntity>>

    @Upsert
    suspend fun upsert(item: DebtEntity)

    @Upsert
    suspend fun upsertAll(items: List<DebtEntity>)

    @Insert
    suspend fun insertPayment(payment: DebtPaymentEntity)

    @Query("SELECT * FROM debts")
    suspend fun getAll(): List<DebtEntity>

    @Query("SELECT * FROM debt_payments")
    suspend fun getAllPayments(): List<DebtPaymentEntity>

    @Insert
    suspend fun insertPayments(items: List<DebtPaymentEntity>)

    @Query("DELETE FROM debts")
    suspend fun deleteAll()

    @Query("DELETE FROM debt_payments")
    suspend fun deleteAllPayments()

    @Query("SELECT * FROM debts WHERE id = :id")
    suspend fun get(id: String): DebtEntity?

    @Query("SELECT * FROM debt_payments ORDER BY date DESC")
    fun observePayments(): Flow<List<DebtPaymentEntity>>

    @Query("SELECT * FROM debt_payments WHERE id = :id")
    suspend fun getPayment(id: String): DebtPaymentEntity?

    @Query("DELETE FROM debt_payments WHERE id = :id")
    suspend fun deletePayment(id: String)
}

@Dao
interface CardChargeDao {
    @Query("SELECT * FROM card_charges ORDER BY date DESC")
    fun observeAll(): Flow<List<CardChargeEntity>>

    @Query("SELECT * FROM card_charges WHERE id = :id")
    suspend fun get(id: String): CardChargeEntity?

    @Query("SELECT * FROM card_charges WHERE expenseId = :expenseId")
    suspend fun getByExpense(expenseId: String): CardChargeEntity?

    @Upsert
    suspend fun upsert(item: CardChargeEntity)

    @Query("DELETE FROM card_charges WHERE id = :id")
    suspend fun delete(id: String)

    @Query("SELECT * FROM card_charges")
    suspend fun getAll(): List<CardChargeEntity>

    @Insert
    suspend fun insertAll(items: List<CardChargeEntity>)

    @Query("DELETE FROM card_charges")
    suspend fun deleteAll()
}

@Dao
interface GoalDao {
    @Query("SELECT * FROM goals")
    fun observeAll(): Flow<List<GoalEntity>>

    @Upsert
    suspend fun upsertAll(items: List<GoalEntity>)

    @Insert
    suspend fun insertContribution(contribution: GoalContributionEntity)

    @Query("SELECT * FROM goals")
    suspend fun getAll(): List<GoalEntity>

    @Query("SELECT * FROM goal_contributions")
    suspend fun getAllContributions(): List<GoalContributionEntity>

    @Insert
    suspend fun insertContributions(items: List<GoalContributionEntity>)

    @Query("DELETE FROM goals")
    suspend fun deleteAll()

    @Query("DELETE FROM goal_contributions")
    suspend fun deleteAllContributions()
}

@Dao
interface ExpenseDao {
    /** Gastos del mes ([monthPrefix] = "yyyy-MM") más todos los que siguen en pausa. */
    @Query("SELECT * FROM expenses WHERE date LIKE :monthPrefix || '%' OR status = 'pausado' ORDER BY date DESC, createdAt DESC")
    fun observeMonthAndPaused(monthPrefix: String): Flow<List<ExpenseEntity>>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(expense: ExpenseEntity)

    @Update
    suspend fun update(expense: ExpenseEntity)

    @Query("DELETE FROM expenses WHERE id = :id")
    suspend fun delete(id: String)

    @Query("SELECT * FROM expenses WHERE id = :id")
    suspend fun get(id: String): ExpenseEntity?

    @Query("SELECT * FROM expenses")
    suspend fun getAll(): List<ExpenseEntity>

    @Insert
    suspend fun insertAll(items: List<ExpenseEntity>)

    @Query("DELETE FROM expenses")
    suspend fun deleteAll()

    @Query("SELECT remoteId FROM expenses WHERE remoteId IS NOT NULL")
    suspend fun getRemoteIds(): List<String>
}

@Dao
interface ExtraIncomeDao {
    @Query("SELECT * FROM extra_incomes WHERE date LIKE :monthPrefix || '%' ORDER BY date DESC")
    fun observeMonth(monthPrefix: String): Flow<List<ExtraIncomeEntity>>

    @Insert
    suspend fun insert(income: ExtraIncomeEntity)

    @Query("DELETE FROM extra_incomes WHERE id = :id")
    suspend fun delete(id: String)

    @Query("SELECT * FROM extra_incomes")
    suspend fun getAll(): List<ExtraIncomeEntity>

    @Insert
    suspend fun insertAll(items: List<ExtraIncomeEntity>)

    @Query("DELETE FROM extra_incomes")
    suspend fun deleteAll()
}

@Dao
interface InvestmentDao {
    @Query("SELECT * FROM investments ORDER BY type, name")
    fun observeAll(): Flow<List<InvestmentEntity>>

    @Query("SELECT * FROM investments WHERE id = :id")
    suspend fun get(id: String): InvestmentEntity?

    @Upsert
    suspend fun upsert(item: InvestmentEntity)

    @Query("SELECT * FROM investment_movements WHERE date LIKE :monthPrefix || '%' ORDER BY date DESC")
    fun observeMovementsMonth(monthPrefix: String): Flow<List<InvestmentMovementEntity>>

    @Insert
    suspend fun insertMovement(item: InvestmentMovementEntity)

    @Query("SELECT * FROM investments")
    suspend fun getAll(): List<InvestmentEntity>

    @Query("SELECT * FROM investment_movements")
    suspend fun getAllMovements(): List<InvestmentMovementEntity>

    @Upsert
    suspend fun upsertAll(items: List<InvestmentEntity>)

    @Insert
    suspend fun insertMovements(items: List<InvestmentMovementEntity>)

    @Query("DELETE FROM investments")
    suspend fun deleteAll()

    @Query("DELETE FROM investment_movements")
    suspend fun deleteAllMovements()
}

@Dao
interface ReportDao {
    @Query("SELECT * FROM monthly_reports ORDER BY month DESC")
    fun observeAll(): Flow<List<MonthlyReportEntity>>

    @Query("SELECT * FROM monthly_reports ORDER BY month DESC")
    suspend fun getAll(): List<MonthlyReportEntity>

    @Upsert
    suspend fun upsert(item: MonthlyReportEntity)

    @Upsert
    suspend fun upsertAll(items: List<MonthlyReportEntity>)

    @Query("DELETE FROM monthly_reports")
    suspend fun deleteAll()
}

/** v9: cuentas, asientos con sus líneas e ingresos fijos. */
@Dao
interface LedgerDao {
    @Query("SELECT * FROM accounts ORDER BY type, name")
    fun observeAccounts(): Flow<List<AccountEntity>>

    @Query("SELECT * FROM accounts")
    suspend fun getAccounts(): List<AccountEntity>

    @Query("SELECT COUNT(*) FROM accounts")
    suspend fun countAccounts(): Int

    @Upsert
    suspend fun upsertAccounts(items: List<AccountEntity>)

    @Query("SELECT * FROM journal_entries ORDER BY date DESC, id")
    fun observeEntries(): Flow<List<JournalEntryEntity>>

    @Query("SELECT * FROM postings")
    fun observePostings(): Flow<List<PostingEntity>>

    @Query("SELECT * FROM journal_entries")
    suspend fun getEntries(): List<JournalEntryEntity>

    @Query("SELECT * FROM postings")
    suspend fun getPostings(): List<PostingEntity>

    @Insert
    suspend fun insertEntries(items: List<JournalEntryEntity>)

    @Insert
    suspend fun insertPostings(items: List<PostingEntity>)

    @Query("SELECT * FROM recurring_incomes")
    suspend fun getRecurringIncomes(): List<RecurringIncomeEntity>

    @Query("SELECT * FROM recurring_incomes")
    fun observeRecurringIncomes(): Flow<List<RecurringIncomeEntity>>

    @Query("SELECT * FROM journal_entries WHERE sourceId = :sourceId")
    suspend fun getEntriesBySource(sourceId: String): List<JournalEntryEntity>

    @Query("DELETE FROM postings WHERE entryId IN (SELECT id FROM journal_entries WHERE sourceId = :sourceId)")
    suspend fun deletePostingsBySource(sourceId: String)

    @Query("DELETE FROM journal_entries WHERE sourceId = :sourceId")
    suspend fun deleteEntriesBySource(sourceId: String)

    @Upsert
    suspend fun upsertRecurringIncomes(items: List<RecurringIncomeEntity>)

    @Query("DELETE FROM postings")
    suspend fun deleteAllPostings()

    @Query("DELETE FROM journal_entries")
    suspend fun deleteAllEntries()

    @Query("DELETE FROM recurring_incomes")
    suspend fun deleteAllRecurringIncomes()

    @Query("DELETE FROM accounts")
    suspend fun deleteAllAccounts()
}

@Dao
interface PersonDao {
    @Query("SELECT * FROM persons ORDER BY name")
    fun observePersons(): Flow<List<PersonEntity>>

    @Query("SELECT * FROM persons")
    suspend fun getPersons(): List<PersonEntity>

    @Upsert
    suspend fun upsertPerson(item: PersonEntity)

    @Upsert
    suspend fun upsertPersons(items: List<PersonEntity>)

    @Query("DELETE FROM persons")
    suspend fun deleteAllPersons()

    @Query("SELECT * FROM satellites ORDER BY pairedAt")
    fun observeSatellites(): Flow<List<SatelliteEntity>>

    @Query("SELECT * FROM satellites")
    suspend fun getSatellites(): List<SatelliteEntity>

    @Query("SELECT * FROM satellites WHERE id = :id")
    suspend fun getSatellite(id: String): SatelliteEntity?

    @Upsert
    suspend fun upsertSatellite(item: SatelliteEntity)

    @Upsert
    suspend fun upsertSatellites(items: List<SatelliteEntity>)

    @Query("DELETE FROM satellites WHERE id = :id")
    suspend fun deleteSatellite(id: String)

    @Query("DELETE FROM satellites")
    suspend fun deleteAllSatellites()

    @Query("UPDATE satellites SET lastSyncAt = :at, lastHost = :host, lastPort = :port WHERE id = :id")
    suspend fun markSynced(id: String, at: String, host: String?, port: Int?)
}
