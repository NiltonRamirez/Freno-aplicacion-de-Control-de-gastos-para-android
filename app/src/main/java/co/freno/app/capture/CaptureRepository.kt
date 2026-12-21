package co.freno.app.capture

import androidx.room.withTransaction
import co.freno.app.data.CaptureSourceEntity
import co.freno.app.data.CardLinkEntity
import co.freno.app.data.ExpenseDraftEntity
import co.freno.app.data.FrenoDatabase
import co.freno.app.data.FrenoRepository
import co.freno.app.data.MerchantCategoryEntity
import co.freno.core.BOGOTA
import co.freno.core.CaptureKind
import co.freno.core.CaptureRules
import co.freno.core.CaptureSourceConfig
import co.freno.core.CaptureSources
import co.freno.core.DebtKind
import co.freno.core.DraftStatus
import co.freno.core.ExpenseDraft
import co.freno.core.ExpenseStatus
import co.freno.core.IncomingNotification
import co.freno.core.PaymentMethod
import co.freno.core.SatelliteImport
import co.freno.core.Seed
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** Lo que la interfaz muestra de la captura desde avisos. */
data class CaptureUiState(
    /** Borradores esperando decisión, del más nuevo al más viejo. */
    val pending: List<ExpenseDraft> = emptyList(),
    /** Configuración de cada fuente de [CaptureSources.all], en ese orden. */
    val sources: List<CaptureSourceConfig> = emptyList(),
    /** Últimos 4 dígitos → id de la tarjeta. */
    val cardLinks: Map<String, String> = emptyMap(),
)

/**
 * Convierte avisos de bancos en borradores y los borradores aprobados en gastos.
 * Nada se registra sin que Nilton lo apruebe.
 */
class CaptureRepository(
    private val db: FrenoDatabase,
    private val repo: FrenoRepository,
    private val notifier: DraftNotifier,
) {
    private val dao get() = db.captureDao()

    /** Evita que dos avisos casi simultáneos (la app y el SMS) creen dos borradores. */
    private val lock = Mutex()

    private fun defaultConfig(sourceId: String) = CaptureSourceConfig(sourceId, sourceId in CaptureSources.enabledByDefault)

    fun observe(): Flow<CaptureUiState> = combine(
        dao.observePending(),
        dao.observeSources(),
        dao.observeCardLinks(),
    ) { pending, sources, links ->
        val saved = sources.associateBy { it.sourceId }
        CaptureUiState(
            pending = pending.map { it.toDomain() },
            sources = CaptureSources.all.map { s -> saved[s.id]?.toDomain() ?: defaultConfig(s.id) },
            cardLinks = links.associate { it.last4 to it.debtId },
        )
    }

    /** Lee un aviso. Si es un gasto de una fuente activa y no está repetido, guarda el borrador y lo devuelve. */
    suspend fun onNotification(n: IncomingNotification): ExpenseDraft? {
        val draft = createDraft(n) ?: return null
        val sourceName = CaptureSources.byId(draft.sourceId)?.name ?: "Aviso"
        if (draft.kind == CaptureKind.INGRESO) {
            val salary = CaptureRules.parseRecurringMarker(draft.categoryId)?.let { (id, month) ->
                val name = db.ledgerDao().getRecurringIncomes().firstOrNull { it.id == id }?.name ?: "Ingreso fijo"
                "$name de ${month.month.getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.forLanguageTag("es-CO"))}"
            }
            notifier.show(draft, sourceName, methodLabel = "Llegó a $sourceName", categoryLabel = salary ?: "Ingreso extra")
            return draft
        }
        val debts = db.debtDao().getAll().associate { it.id to it.name }
        val category = draft.categoryId?.let { id -> db.categoryDao().getAll().firstOrNull { it.id == id } }
        val method = when (val m = draft.method) {
            PaymentMethod.Efectivo -> "Efectivo"
            PaymentMethod.Debito -> "Débito"
            is PaymentMethod.Tarjeta -> debts[m.debtId] ?: "Tarjeta"
        }
        notifier.show(
            draft,
            sourceName = sourceName,
            methodLabel = method,
            categoryLabel = category?.let { "${it.icon} ${it.name}" },
        )
        return draft
    }

    private suspend fun createDraft(n: IncomingNotification): ExpenseDraft? {
        lock.withLock { return createDraftLocked(n) }
    }

    private suspend fun createDraftLocked(n: IncomingNotification): ExpenseDraft? {
        val source = CaptureSources.identify(n) ?: return null
        val config = dao.getSource(source.id)?.toDomain() ?: defaultConfig(source.id)
        if (!config.enabled) return null
        val parsed = source.parse(n.text) ?: return null
        // La plata que llega solo importa de tus bancos y billeteras (no de "Otras apps").
        if (parsed.kind == CaptureKind.INGRESO && source.id in setOf(CaptureSources.OTRAS_APPS, CaptureSources.SMS_OTROS)) return null
        // Compra con la tarjeta de una persona a cargo (por ejemplo, la amparada de la mamá): llega por su
        // Freno Satélite, así que aquí no se pide aprobarla.
        val persons = db.personDao().getPersons().map { it.toDomain() }
        if (parsed.kind == CaptureKind.COMPRA && SatelliteImport.belongsToPerson(parsed.cardLast4, persons) != null) return null

        val recent = dao.getSince(n.postedAtMillis - CaptureRules.DUPLICATE_WINDOW_MILLIS).map { it.toDomain() }
        if (CaptureRules.isDuplicate(parsed, n.postedAtMillis, recent)) return null
        val partner = CaptureRules.ownTransferPartner(parsed.kind, parsed.amount, source.id, n.postedAtMillis, recent)

        val categories = db.categoryDao().getAll().filterNot { it.archived }.map { it.id }.toSet()
        val cards = db.debtDao().getAll().map { it.toDomain() }.filter { !it.archived && it.kind == DebtKind.TARJETA }.map { it.id }.toSet()
        val links = dao.getCardLinks().associate { it.last4 to it.debtId }
        val learned = dao.getMerchantCategories().associate { it.merchantKey to it.categoryId }

        val draft = ExpenseDraft(
            id = UUID.randomUUID().toString(),
            sourceId = source.id,
            amount = parsed.amount,
            merchant = parsed.merchant,
            cardLast4 = parsed.cardLast4,
            kind = parsed.kind,
            method = CaptureRules.method(parsed.cardLast4, config.defaultMethod, links, cards),
            categoryId = if (parsed.kind == CaptureKind.INGRESO) salaryMarker(source.id, n.postedAtMillis, parsed.amount)
            else CaptureRules.suggestCategory(parsed.merchant, learned, categories),
            date = Instant.ofEpochMilli(n.postedAtMillis).atZone(BOGOTA).toLocalDate().toString(),
            postedAtMillis = n.postedAtMillis,
            rawText = n.text.take(500),
        )
        dao.deleteDecidedBefore(n.postedAtMillis - KEEP_DECIDED_MILLIS)
        // Un envío y una llegada del mismo valor en dos cuentas tuyas: es un traspaso, ni gasto ni ingreso.
        // Las dos mitades quedan como traspaso y la que estaba esperando aprobación deja de pedirla.
        if (partner != null) {
            dao.upsertDraft(ExpenseDraftEntity.from(draft.copy(status = DraftStatus.TRASPASO)))
            if (partner.status == DraftStatus.PENDIENTE || partner.status == DraftStatus.INGRESO) {
                dao.upsertDraft(ExpenseDraftEntity.from(partner.copy(status = DraftStatus.TRASPASO)))
                notifier.cancel(partner.id)
            }
            return null
        }
        dao.upsertDraft(ExpenseDraftEntity.from(draft))
        return draft
    }

    /** Si la llegada es el salario del mes, la marca para confirmarlo como salario y no como ingreso extra. */
    private suspend fun salaryMarker(sourceId: String, postedAtMillis: Long, amount: Long): String? {
        val accountId = CaptureSources.accountBySource[sourceId] ?: return null
        val recurring = db.ledgerDao().getRecurringIncomes().map { it.toDomain() }
        if (recurring.isEmpty()) return null
        val registered = db.ledgerDao().getEntries().mapNotNull { it.sourceId }.toSet()
        val date = Instant.ofEpochMilli(postedAtMillis).atZone(BOGOTA).toLocalDate()
        return CaptureRules.salaryFor(date, accountId, amount, recurring, registered)?.let { (r, month) -> CaptureRules.recurringMarker(r, month) }
    }

    suspend fun get(id: String): ExpenseDraft? = dao.getDraft(id)?.toDomain()

    /**
     * Aprueba el borrador (con los cambios de [edited], si los hay) y lo registra como gasto
     * confirmado en la fecha del aviso. Recuerda la categoría del comercio y la tarjeta de esos 4
     * dígitos para la próxima vez. Devuelve false si ya estaba decidido o no tiene categoría.
     */
    suspend fun approve(id: String, edited: ExpenseDraft? = null): Boolean {
        val ok = lock.withLock {
            val current = dao.getDraft(id)?.toDomain() ?: return@withLock false
            if (current.status != DraftStatus.PENDIENTE) return@withLock false
            val d = edited?.copy(id = current.id, status = current.status) ?: current
            if (d.kind == CaptureKind.INGRESO) {
                approveIncome(d)
                return@withLock true
            }
            val categoryId = d.categoryId ?: return@withLock false
            val sourceName = CaptureSources.byId(d.sourceId)?.name ?: "Aviso"
            val accounts = db.ledgerDao().getAccounts().filterNot { it.archived }.map { it.id }.toSet()
            val accountId = when (d.method) {
                is PaymentMethod.Tarjeta -> null
                PaymentMethod.Efectivo -> Seed.EFECTIVO_ID
                PaymentMethod.Debito -> CaptureSources.accountBySource[d.sourceId]
            }?.takeIf { it in accounts }
            db.withTransaction {
                val expenseId = repo.addExpense(
                    amount = d.amount,
                    categoryId = categoryId,
                    method = d.method,
                    note = d.note(sourceName),
                    status = ExpenseStatus.CONFIRMADO,
                    accountId = accountId,
                    date = runCatching { LocalDate.parse(d.date) }.getOrNull(),
                )
                dao.upsertDraft(ExpenseDraftEntity.from(d.copy(status = DraftStatus.APROBADO, expenseId = expenseId)))
                d.merchant?.let { m ->
                    val key = CaptureRules.merchantKey(m)
                    if (key.isNotEmpty()) dao.upsertMerchantCategory(MerchantCategoryEntity(key, categoryId))
                }
                val card = d.method as? PaymentMethod.Tarjeta
                if (card != null && d.cardLast4 != null) dao.upsertCardLink(CardLinkEntity(d.cardLast4!!, card.debtId))
            }
            true
        }
        if (ok) notifier.cancel(id)
        return ok
    }

    /** Llegada de plata aprobada: el salario del mes con su valor real, o un ingreso extra en la cuenta del aviso. */
    private suspend fun approveIncome(d: ExpenseDraft) {
        val accounts = db.ledgerDao().getAccounts().filterNot { it.archived }.map { it.id }.toSet()
        val accountId = CaptureSources.accountBySource[d.sourceId]?.takeIf { it in accounts }
        val sourceName = CaptureSources.byId(d.sourceId)?.name ?: "Aviso"
        db.withTransaction {
            val salary = CaptureRules.parseRecurringMarker(d.categoryId)
            if (salary != null) {
                repo.registerRecurringIncome(salary.first, d.amount, salary.second)
            } else {
                repo.addExtraIncome(
                    d.amount,
                    note = listOfNotNull(d.userNote?.trim()?.ifEmpty { null }, d.merchant, "Llegó a $sourceName").joinToString(" · "),
                    toAccountId = accountId,
                    date = runCatching { LocalDate.parse(d.date) }.getOrNull(),
                )
            }
            dao.upsertDraft(ExpenseDraftEntity.from(d.copy(status = DraftStatus.APROBADO)))
        }
    }

    suspend fun reject(id: String) {
        lock.withLock {
            val d = dao.getDraft(id)?.toDomain() ?: return@withLock
            if (d.status == DraftStatus.PENDIENTE) dao.upsertDraft(ExpenseDraftEntity.from(d.copy(status = DraftStatus.RECHAZADO)))
        }
        notifier.cancel(id)
    }

    suspend fun saveSource(config: CaptureSourceConfig) = dao.upsertSource(CaptureSourceEntity.from(config))

    /** Asocia (o con [debtId] null, suelta) los 4 últimos dígitos de una tarjeta. */
    suspend fun linkCard(last4: String, debtId: String?) {
        if (debtId == null) dao.deleteCardLink(last4) else dao.upsertCardLink(CardLinkEntity(last4, debtId))
    }

    private companion object {
        /** Los borradores ya decididos se guardan 30 días (sirven para detectar repetidos y revisar). */
        const val KEEP_DECIDED_MILLIS = 30L * 24 * 60 * 60 * 1000
    }
}
