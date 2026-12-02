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
}

@Dao
interface CategoryDao {
    @Query("SELECT * FROM categories ORDER BY kind, name")
    fun observeAll(): Flow<List<CategoryEntity>>

    @Upsert
    suspend fun upsert(item: CategoryEntity)

    @Upsert
    suspend fun upsertAll(items: List<CategoryEntity>)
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
}

@Dao
interface GoalDao {
    @Query("SELECT * FROM goals")
    fun observeAll(): Flow<List<GoalEntity>>

    @Upsert
    suspend fun upsertAll(items: List<GoalEntity>)

    @Insert
    suspend fun insertContribution(contribution: GoalContributionEntity)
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
}

@Dao
interface ExtraIncomeDao {
    @Query("SELECT * FROM extra_incomes WHERE date LIKE :monthPrefix || '%' ORDER BY date DESC")
    fun observeMonth(monthPrefix: String): Flow<List<ExtraIncomeEntity>>

    @Insert
    suspend fun insert(income: ExtraIncomeEntity)

    @Query("DELETE FROM extra_incomes WHERE id = :id")
    suspend fun delete(id: String)
}
