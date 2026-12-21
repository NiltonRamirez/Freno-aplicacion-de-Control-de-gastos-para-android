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
        InvestmentEntity::class,
        InvestmentMovementEntity::class,
        MonthlyReportEntity::class,
        CardChargeEntity::class,
        AccountEntity::class,
        JournalEntryEntity::class,
        PostingEntity::class,
        RecurringIncomeEntity::class,
        ExpenseDraftEntity::class,
        CaptureSourceEntity::class,
        CardLinkEntity::class,
        MerchantCategoryEntity::class,
        PersonEntity::class,
        SatelliteEntity::class,
    ],
    version = 12,
    exportSchema = true,
)
abstract class FrenoDatabase : RoomDatabase() {
    abstract fun settingsDao(): SettingsDao
    abstract fun categoryDao(): CategoryDao
    abstract fun debtDao(): DebtDao
    abstract fun goalDao(): GoalDao
    abstract fun expenseDao(): ExpenseDao
    abstract fun extraIncomeDao(): ExtraIncomeDao
    abstract fun investmentDao(): InvestmentDao
    abstract fun reportDao(): ReportDao
    abstract fun cardChargeDao(): CardChargeDao
    abstract fun ledgerDao(): LedgerDao
    abstract fun captureDao(): CaptureDao
    abstract fun personDao(): PersonDao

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

        /** v4: inversiones (cajitas y CDT) y sus movimientos de saldo. Solo crea tablas nuevas. */
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `investments` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, " +
                        "`institution` TEXT, `type` TEXT NOT NULL, `balance` INTEGER NOT NULL, `rateEA` REAL, " +
                        "`startDate` TEXT NOT NULL, `maturityDate` TEXT, `archived` INTEGER NOT NULL, PRIMARY KEY(`id`))",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `investment_movements` (`id` TEXT NOT NULL, `kind` TEXT NOT NULL, " +
                        "`fromId` TEXT, `toId` TEXT, `amount` INTEGER NOT NULL, `date` TEXT NOT NULL, `note` TEXT, " +
                        "PRIMARY KEY(`id`))",
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_investment_movements_date` ON `investment_movements` (`date`)",
                )
            }
        }

        /** v5: fecha del último rendimiento diario sumado a cada cajita. Solo agrega una columna. */
        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `investments` ADD COLUMN `lastAccrualDate` TEXT")
            }
        }

        /** v6: reportes mensuales guardados. Solo crea una tabla nueva. */
        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `monthly_reports` (`month` TEXT NOT NULL, `generatedAt` TEXT NOT NULL, " +
                        "`json` TEXT NOT NULL, PRIMARY KEY(`month`))",
                )
                // Una versión de prueba anterior de esta rama ya estaba en v5 con los reportes pero sin
                // esta columna. Si falta, se agrega aquí para que esa instalación tampoco pierda datos.
                val hasColumn = db.query("PRAGMA table_info(`investments`)").use { c ->
                    val nameIndex = c.getColumnIndex("name")
                    generateSequence { if (c.moveToNext()) c.getString(nameIndex) else null }.any { it == "lastAccrualDate" }
                }
                if (!hasColumn) db.execSQL("ALTER TABLE `investments` ADD COLUMN `lastAccrualDate` TEXT")
            }
        }

        /** v7: marca de compra con tarjeta sin intereses. Solo agrega una columna (0 = con intereses). */
        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `expenses` ADD COLUMN `methodInterestFree` INTEGER NOT NULL DEFAULT 0")
            }
        }

        /** v8: historial de cargos por tarjeta, y día de corte y de pago de cada tarjeta. Solo agrega. */
        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `debts` ADD COLUMN `cutoffDay` INTEGER")
                db.execSQL("ALTER TABLE `debts` ADD COLUMN `paymentDay` INTEGER")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `card_charges` (`id` TEXT NOT NULL, `debtId` TEXT NOT NULL, " +
                        "`description` TEXT NOT NULL, `date` TEXT NOT NULL, `amount` INTEGER NOT NULL, " +
                        "`installments` INTEGER NOT NULL, `interestFree` INTEGER NOT NULL, " +
                        "`paidInstallments` INTEGER NOT NULL, `pendingBalance` INTEGER, `asOf` TEXT, `expenseId` TEXT, " +
                        "PRIMARY KEY(`id`))",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_card_charges_debtId` ON `card_charges` (`debtId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_card_charges_expenseId` ON `card_charges` (`expenseId`)")
            }
        }

        /**
         * v9: cuentas unificadas con partida doble. Solo crea tablas nuevas y vacías; las cuentas y
         * los saldos iniciales los crea el repositorio al abrir la app (FrenoRepository.ensureLedger).
         */
        val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `accounts` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, " +
                        "`type` TEXT NOT NULL, `kind` TEXT NOT NULL, `institution` TEXT, " +
                        "`chargesGmf` INTEGER NOT NULL, `linkedId` TEXT, `archived` INTEGER NOT NULL, PRIMARY KEY(`id`))",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `journal_entries` (`id` TEXT NOT NULL, `date` TEXT NOT NULL, " +
                        "`description` TEXT NOT NULL, `kind` TEXT NOT NULL, `sourceId` TEXT, PRIMARY KEY(`id`))",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_journal_entries_date` ON `journal_entries` (`date`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_journal_entries_sourceId` ON `journal_entries` (`sourceId`)")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `postings` (`entryId` TEXT NOT NULL, `lineNo` INTEGER NOT NULL, " +
                        "`accountId` TEXT NOT NULL, `amount` INTEGER NOT NULL, PRIMARY KEY(`entryId`, `lineNo`))",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_postings_accountId` ON `postings` (`accountId`)")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `recurring_incomes` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, " +
                        "`baseAmount` INTEGER NOT NULL, `toAccountId` TEXT NOT NULL, `day` INTEGER NOT NULL, " +
                        "`incomeAccountId` TEXT NOT NULL, PRIMARY KEY(`id`))",
                )
            }
        }

        /** v10: cada gasto, pago, ingreso y movimiento de inversión guarda su cuenta. Solo agrega columnas. */
        val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `expenses` ADD COLUMN `accountId` TEXT")
                db.execSQL("ALTER TABLE `debt_payments` ADD COLUMN `fromAccountId` TEXT")
                db.execSQL("ALTER TABLE `extra_incomes` ADD COLUMN `toAccountId` TEXT")
                db.execSQL("ALTER TABLE `investment_movements` ADD COLUMN `accountId` TEXT")
            }
        }

        /** v11: borradores de gastos leídos de los avisos del banco y su configuración. Solo crea tablas nuevas. */
        val MIGRATION_10_11 = object : Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `expense_drafts` (`id` TEXT NOT NULL, `sourceId` TEXT NOT NULL, " +
                        "`amount` INTEGER NOT NULL, `merchant` TEXT, `cardLast4` TEXT, `kind` TEXT NOT NULL, " +
                        "`methodType` TEXT NOT NULL, `methodDebtId` TEXT, `methodInstallments` INTEGER, `categoryId` TEXT, " +
                        "`date` TEXT NOT NULL, `postedAtMillis` INTEGER NOT NULL, `rawText` TEXT NOT NULL, " +
                        "`status` TEXT NOT NULL, `expenseId` TEXT, PRIMARY KEY(`id`))",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_expense_drafts_status` ON `expense_drafts` (`status`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_expense_drafts_postedAtMillis` ON `expense_drafts` (`postedAtMillis`)")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `capture_sources` (`sourceId` TEXT NOT NULL, `enabled` INTEGER NOT NULL, " +
                        "`methodType` TEXT, `methodDebtId` TEXT, PRIMARY KEY(`sourceId`))",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `card_links` (`last4` TEXT NOT NULL, `debtId` TEXT NOT NULL, PRIMARY KEY(`last4`))",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `merchant_categories` (`merchantKey` TEXT NOT NULL, `categoryId` TEXT NOT NULL, " +
                        "PRIMARY KEY(`merchantKey`))",
                )
            }
        }

        /** v12: personas a cargo y Freno Satélite. Agrega tablas nuevas y columnas a los gastos. */
        val MIGRATION_11_12 = object : Migration(11, 12) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `expenses` ADD COLUMN `personId` TEXT")
                db.execSQL("ALTER TABLE `expenses` ADD COLUMN `comment` TEXT")
                db.execSQL("ALTER TABLE `expenses` ADD COLUMN `remoteId` TEXT")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_expenses_remoteId` ON `expenses` (`remoteId`)")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `persons` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `categoryId` TEXT NOT NULL, " +
                        "`debtId` TEXT, `cardLast4` TEXT, `archived` INTEGER NOT NULL, PRIMARY KEY(`id`))",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `satellites` (`id` TEXT NOT NULL, `personId` TEXT NOT NULL, `key` TEXT NOT NULL, " +
                        "`pairedAt` TEXT NOT NULL, `lastSyncAt` TEXT, `lastHost` TEXT, `lastPort` INTEGER, PRIMARY KEY(`id`))",
                )
            }
        }

        fun build(context: Context): FrenoDatabase =
            Room.databaseBuilder(context, FrenoDatabase::class.java, "freno.db")
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11, MIGRATION_11_12)
                .build()
    }
}
