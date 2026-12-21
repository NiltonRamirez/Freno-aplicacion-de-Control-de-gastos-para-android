package co.freno.app.satellite

import androidx.room.withTransaction
import co.freno.app.data.FrenoDatabase
import co.freno.app.data.FrenoRepository
import co.freno.app.data.PersonEntity
import co.freno.app.data.SatelliteEntity
import co.freno.core.BOGOTA
import co.freno.core.Category
import co.freno.core.CategoryKind
import co.freno.core.DebtKind
import co.freno.core.PairingCode
import co.freno.core.PairingInfo
import co.freno.core.Person
import co.freno.core.Satellite
import co.freno.core.SatelliteBatch
import co.freno.core.SatelliteCrypto
import co.freno.core.SatelliteImport
import co.freno.core.SatellitePerson
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.UUID

/** Resultado de guardar un lote: los ids que ya están guardados (para el recibo) y lo nuevo. */
data class StoredBatch(val receivedIds: List<String>, val newCount: Int, val newAmount: Long, val personNames: List<String>)

/**
 * Personas a cargo y celulares con Freno Satélite (lado del Freno de Nilton). Sus gastos entran como
 * gastos confirmados de Nilton, en la categoría de la persona, y bajan su presupuesto.
 */
class PersonsRepository(private val db: FrenoDatabase, private val repo: FrenoRepository) {
    private val dao get() = db.personDao()
    private val lock = Mutex()

    private fun nowIso(): String = ZonedDateTime.now(BOGOTA).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)

    fun observePersons(): Flow<List<Person>> = dao.observePersons().map { list -> list.map { it.toDomain() } }

    /** Satélites con dónde se vieron la última vez. */
    fun observeSatellites(): Flow<List<SatelliteEntity>> = dao.observeSatellites()

    suspend fun satellites(): List<SatelliteEntity> = dao.getSatellites()

    /**
     * Crea una persona a cargo con su categoría "Gastos de <nombre>". [monthlyBudget] es su tope del
     * mes: como cualquier categoría, cuenta dentro del presupuesto de Nilton.
     */
    suspend fun addPerson(name: String, monthlyBudget: Long, debtId: String?, cardLast4: String?): Person {
        val clean = name.trim().ifEmpty { "Persona" }
        val category = Category(UUID.randomUUID().toString(), "Gastos de ${clean.lowercase()}", "👤", CategoryKind.VARIABLE, monthlyBudget.coerceAtLeast(0))
        repo.saveCategory(category)
        val person = Person(UUID.randomUUID().toString(), clean, category.id, debtId, cardLast4?.takeIf { it.length == 4 })
        dao.upsertPerson(PersonEntity.from(person))
        return person
    }

    /** Guarda nombre, tarjeta y 4 dígitos, y el tope del mes en su categoría. */
    suspend fun updatePerson(person: Person, monthlyBudget: Long?) {
        db.withTransaction {
            dao.upsertPerson(PersonEntity.from(person.copy(cardLast4 = person.cardLast4?.takeIf { it.length == 4 })))
        }
        val category = db.categoryDao().getAll().firstOrNull { it.id == person.categoryId }?.toDomain()
        if (category != null) {
            repo.saveCategory(
                category.copy(
                    name = "Gastos de ${person.name.trim().lowercase()}",
                    monthlyBudget = monthlyBudget?.coerceAtLeast(0) ?: category.monthlyBudget,
                    archived = person.archived,
                ),
            )
        }
    }

    /** Crea un satélite nuevo para [personId] y devuelve su código de emparejamiento (el QR). */
    suspend fun newPairing(personId: String, ownerName: String): String {
        val sat = Satellite(UUID.randomUUID().toString(), personId, SatelliteCrypto.newKey(), nowIso())
        dao.upsertSatellite(SatelliteEntity.from(sat))
        return PairingCode.encode(PairingInfo(sat.id, sat.key, personId, satellitePersons(), ownerName))
    }

    /** Código del satélite ya creado (para volver a mostrar el QR). */
    suspend fun pairingCode(satelliteId: String, ownerName: String): String? {
        val sat = dao.getSatellite(satelliteId) ?: return null
        return PairingCode.encode(PairingInfo(sat.id, sat.key, sat.personId, satellitePersons(), ownerName))
    }

    suspend fun removeSatellite(id: String) = dao.deleteSatellite(id)

    suspend fun satellitePersons(): List<SatellitePerson> =
        dao.getPersons().filterNot { it.archived }.map { SatellitePerson(it.id, it.name) }

    suspend fun keyFor(satelliteId: String): String? = dao.getSatellite(satelliteId)?.key

    suspend fun markSynced(satelliteId: String, host: String?, port: Int?) = dao.markSynced(satelliteId, nowIso(), host, port)

    /**
     * Guarda los gastos de un lote que aún no estaban (por su id remoto) y devuelve todos los ids del
     * lote que quedaron guardados, nuevos o de antes. Si la categoría de la persona ya no existe (por
     * ejemplo, tras importar una copia vieja), se vuelve a crear.
     */
    suspend fun storeBatch(batch: SatelliteBatch): StoredBatch = lock.withLock {
        val sat = dao.getSatellite(batch.satelliteId)?.toDomain() ?: return@withLock StoredBatch(emptyList(), 0, 0, emptyList())
        val persons = dao.getPersons().map { it.toDomain() }.associateBy { it.id }.toMutableMap()
        val categories = db.categoryDao().getAll().map { it.id }.toSet()
        for (p in persons.values.toList()) {
            if (p.categoryId !in categories) {
                val category = Category(p.categoryId, "Gastos de ${p.name.lowercase()}", "👤", CategoryKind.VARIABLE, 0)
                repo.saveCategory(category)
            }
        }
        val cards = db.debtDao().getAll().map { it.toDomain() }.filter { !it.archived && it.kind == DebtKind.TARJETA }.map { it.id }.toSet()
        val existing = db.expenseDao().getRemoteIds().toMutableSet()
        val received = mutableListOf<String>()
        var newCount = 0
        var newAmount = 0L
        val names = linkedSetOf<String>()
        for (e in batch.expenses) {
            val remote = SatelliteImport.remoteId(sat.id, e.id)
            if (remote in existing) {
                received += e.id
                continue
            }
            val expense = SatelliteImport.toExpense(e, sat, persons, cards, UUID.randomUUID().toString(), nowIso())
            if (expense == null) {
                // Valor inválido: se da por recibido para que el satélite no lo mande para siempre.
                received += e.id
                continue
            }
            repo.insertExpense(expense)
            existing += remote
            received += e.id
            newCount++
            newAmount += expense.amount
            persons[expense.personId]?.name?.let(names::add)
        }
        StoredBatch(received, newCount, newAmount, names.toList())
    }
}
