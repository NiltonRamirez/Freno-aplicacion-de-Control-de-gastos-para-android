package co.freno.app.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Base de datos local. Cada cambio de esquema sube [version] y agrega su migración
 * (no se usa fallbackToDestructiveMigration: borraría los datos del usuario).
 */
@Database(
    entities = [
        SettingsEntity::class,
        CategoryEntity::class,
        DebtEntity::class,
        DebtPaymentEntity::class,
        GoalEntity::class,
        GoalContributionEntity::class,
        ExpenseEntity::class,
        ExtraIncomeEntity::class,
    ],
    version = 3,
    exportSchema = true,
)
abstract class FrenoDatabase : RoomDatabase() {
    abstract fun settingsDao(): SettingsDao
    abstract fun categoryDao(): CategoryDao
    abstract fun debtDao(): DebtDao
    abstract fun goalDao(): GoalDao
    abstract fun expenseDao(): ExpenseDao
    abstract fun extraIncomeDao(): ExtraIncomeDao

    companion object {
        /** v2: tabla de ingresos extra. */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `extra_incomes` (`id` TEXT NOT NULL, `amount` INTEGER NOT NULL, " +
                        "`date` TEXT NOT NULL, `note` TEXT, PRIMARY KEY(`id`))",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_extra_incomes_date` ON `extra_incomes` (`date`)")
            }
        }

        /** v3: las deudas se pueden eliminar (archivar) sin perder el historial. */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `debts` ADD COLUMN `archived` INTEGER NOT NULL DEFAULT 0")
            }
        }

        fun build(context: Context): FrenoDatabase =
            Room.databaseBuilder(context, FrenoDatabase::class.java, "freno.db")
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
                .build()
    }
}
