package co.freno.app.satellite

import android.content.Context
import android.content.SharedPreferences
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Upsert
import co.freno.core.BOGOTA
import co.freno.core.PairingInfo
import co.freno.core.SatelliteExpense
import co.freno.core.SatellitePerson
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

// Datos de Freno Satélite (el celular de la persona a cargo). Base de datos propia y pequeña:
// no comparte nada con la base de datos del Freno principal.

/** Un gasto guardado en el satélite. [sentAt] = cuándo el Freno de Nilton confirmó que lo recibió. */
@Entity(tableName = "sat_expenses", indices = [Index("date"), Index("sentAt")])
data class SatExpenseEntity(
    @PrimaryKey val id: String,
    val personId: String,
    val amount: Long,
    val merchant: String?,
    val note: String?,
    val date: String,
    val method: String,
    val cardLast4: String?,
    val origin: String,
    val createdAt: String,
    val postedAtMillis: Long,
    val sentAt: String?,
) {
    fun toDomain() = SatelliteExpense(id, personId, amount, merchant, note, date, method, cardLast4, origin, createdAt)
}

@Dao
interface SatExpenseDao {
    @Query("SELECT * FROM sat_expenses WHERE date >= :fromDate ORDER BY date DESC, createdAt DESC")
    fun observeSince(fromDate: String): Flow<List<SatExpenseEntity>>

    @Query("SELECT * FROM sat_expenses WHERE sentAt IS NULL ORDER BY createdAt")
    suspend fun getPending(): List<SatExpenseEntity>

    @Query("SELECT * FROM sat_expenses WHERE postedAtMillis >= :since")
    suspend fun getSince(since: Long): List<SatExpenseEntity>

    @Query("SELECT COUNT(*) FROM sat_expenses WHERE sentAt IS NULL")
    fun observePendingCount(): Flow<Int>

    @Upsert
    suspend fun upsert(item: SatExpenseEntity)

    @Query("UPDATE sat_expenses SET sentAt = :at WHERE id IN (:ids) AND sentAt IS NULL")
    suspend fun markSent(ids: List<String>, at: String)

    /** Solo se puede borrar lo que aún no le llegó a Nilton (lo demás ya está en su Freno). */
    @Query("DELETE FROM sat_expenses WHERE id = :id AND sentAt IS NULL")
    suspend fun deletePending(id: String)

    /** Se guardan 6 meses de lo ya enviado. */
    @Query("DELETE FROM sat_expenses WHERE sentAt IS NOT NULL AND date < :beforeDate")
    suspend fun deleteSentBefore(beforeDate: String)
}

@Database(entities = [SatExpenseEntity::class], version = 1, exportSchema = true)
abstract class SatelliteDatabase : RoomDatabase() {
    abstract fun expenses(): SatExpenseDao

    companion object {
        fun build(context: Context): SatelliteDatabase =
            Room.databaseBuilder(context, SatelliteDatabase::class.java, "freno-satelite.db").build()
    }
}

/** Emparejamiento y estado del satélite. */
data class SatelliteConfig(
    val satelliteId: String,
    val key: String,
    /** Dueña del celular: sus compras leídas de avisos son de ella. */
    val personId: String,
    val ownerName: String,
    val persons: List<SatellitePerson>,
    val lastSyncAt: String?,
) {
    val personName: String get() = persons.firstOrNull { it.id == personId }?.name ?: "Persona"
}

class SatelliteStore(context: Context) {
    private val db = SatelliteDatabase.build(context)
    private val prefs: SharedPreferences = context.getSharedPreferences("freno-satelite", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }
    private val personsSerializer = ListSerializer(SatellitePerson.serializer())

    val expenses: SatExpenseDao get() = db.expenses()

    private val _config = MutableStateFlow(readConfig())
    val config: StateFlow<SatelliteConfig?> = _config

    fun nowIso(): String = ZonedDateTime.now(BOGOTA).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)

    private fun readConfig(): SatelliteConfig? {
        val id = prefs.getString(K_ID, null) ?: return null
        val key = prefs.getString(K_KEY, null) ?: return null
        val persons = runCatching { json.decodeFromString(personsSerializer, prefs.getString(K_PERSONS, "[]")!!) }.getOrDefault(emptyList())
        return SatelliteConfig(
            id, key, prefs.getString(K_PERSON, "")!!, prefs.getString(K_OWNER, "Nilton")!!, persons, prefs.getString(K_SYNC, null),
        )
    }

    fun pair(info: PairingInfo) {
        prefs.edit()
            .putString(K_ID, info.satelliteId)
            .putString(K_KEY, info.key)
            .putString(K_PERSON, info.personId)
            .putString(K_OWNER, info.ownerName)
            .putString(K_PERSONS, json.encodeToString(personsSerializer, info.persons))
            .remove(K_SYNC)
            .apply()
        _config.value = readConfig()
    }

    /** Después de cada envío: hora y la lista actual de personas a cargo que manda el Freno de Nilton. */
    fun synced(persons: List<SatellitePerson>, ownerName: String) {
        val e = prefs.edit().putString(K_SYNC, nowIso()).putString(K_OWNER, ownerName)
        if (persons.isNotEmpty()) e.putString(K_PERSONS, json.encodeToString(personsSerializer, persons))
        e.apply()
        _config.value = readConfig()
    }

    private companion object {
        const val K_ID = "satelliteId"
        const val K_KEY = "key"
        const val K_PERSON = "personId"
        const val K_OWNER = "ownerName"
        const val K_PERSONS = "persons"
        const val K_SYNC = "lastSyncAt"
    }
}
