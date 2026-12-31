package co.freno.app.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert
import co.freno.core.CaptureKind
import co.freno.core.CaptureSourceConfig
import co.freno.core.DraftStatus
import co.freno.core.ExpenseDraft
import co.freno.core.PaymentMethod
import kotlinx.coroutines.flow.Flow

// v10: gastos leídos de los avisos de bancos y billeteras. No entran en la copia de seguridad:
// son borradores de paso y textos de avisos que solo deben vivir en el teléfono.

private fun methodType(m: PaymentMethod) = when (m) {
    is PaymentMethod.Tarjeta -> "tarjeta"
    PaymentMethod.Debito -> "debito"
    PaymentMethod.Efectivo -> "efectivo"
}

private fun methodOf(type: String?, debtId: String?, installments: Int?): PaymentMethod? = when (type) {
    "tarjeta" -> PaymentMethod.Tarjeta(debtId.orEmpty(), installments ?: 1)
    "debito" -> PaymentMethod.Debito
    "efectivo" -> PaymentMethod.Efectivo
    else -> null
}

@Entity(tableName = "expense_drafts", indices = [Index("status"), Index("postedAtMillis")])
data class ExpenseDraftEntity(
    @PrimaryKey val id: String,
    val sourceId: String,
    val amount: Long,
    val merchant: String?,
    val cardLast4: String?,
    val kind: String, // "compra" | "transferencia"
    val methodType: String,
    val methodDebtId: String?,
    val methodInstallments: Int?,
    val categoryId: String?,
    val date: String,
    val postedAtMillis: Long,
    val rawText: String,
    val status: String, // "pendiente" | "aprobado" | "rechazado"
    val expenseId: String?,
) {
    fun toDomain() = ExpenseDraft(
        id = id,
        sourceId = sourceId,
        amount = amount,
        merchant = merchant,
        cardLast4 = cardLast4,
        kind = CaptureKind.valueOf(kind.uppercase()),
        method = methodOf(methodType, methodDebtId, methodInstallments) ?: PaymentMethod.Debito,
        categoryId = categoryId,
        date = date,
        postedAtMillis = postedAtMillis,
        rawText = rawText,
        status = DraftStatus.valueOf(status.uppercase()),
        expenseId = expenseId,
    )

    companion object {
        fun from(d: ExpenseDraft) = ExpenseDraftEntity(
            id = d.id,
            sourceId = d.sourceId,
            amount = d.amount,
            merchant = d.merchant,
            cardLast4 = d.cardLast4,
            kind = d.kind.name.lowercase(),
            methodType = methodType(d.method),
            methodDebtId = (d.method as? PaymentMethod.Tarjeta)?.debtId,
            methodInstallments = (d.method as? PaymentMethod.Tarjeta)?.installments,
            categoryId = d.categoryId,
            date = d.date,
            postedAtMillis = d.postedAtMillis,
            rawText = d.rawText,
            status = d.status.name.lowercase(),
            expenseId = d.expenseId,
        )
    }
}

/** Fuente (banco o billetera) activa o no, y con qué se pagan sus compras por defecto. */
@Entity(tableName = "capture_sources")
data class CaptureSourceEntity(
    @PrimaryKey val sourceId: String,
    val enabled: Boolean,
    val methodType: String?,
    val methodDebtId: String?,
) {
    fun toDomain() = CaptureSourceConfig(sourceId, enabled, methodOf(methodType, methodDebtId, 1))

    companion object {
        fun from(c: CaptureSourceConfig) = CaptureSourceEntity(
            c.sourceId, c.enabled, c.defaultMethod?.let(::methodType), (c.defaultMethod as? PaymentMethod.Tarjeta)?.debtId,
        )
    }
}

/** Últimos 4 dígitos de una tarjeta → tarjeta de Freno. */
@Entity(tableName = "card_links")
data class CardLinkEntity(
    @PrimaryKey val last4: String,
    val debtId: String,
)

/** Comercio (llave normalizada) → categoría que el usuario eligió la última vez. */
@Entity(tableName = "merchant_categories")
data class MerchantCategoryEntity(
    @PrimaryKey val merchantKey: String,
    val categoryId: String,
)

@Dao
interface CaptureDao {
    @Query("SELECT * FROM expense_drafts WHERE status = 'pendiente' ORDER BY postedAtMillis DESC")
    fun observePending(): Flow<List<ExpenseDraftEntity>>

    @Query("SELECT * FROM expense_drafts WHERE postedAtMillis >= :since")
    suspend fun getSince(since: Long): List<ExpenseDraftEntity>

    @Query("SELECT * FROM expense_drafts WHERE id = :id")
    suspend fun getDraft(id: String): ExpenseDraftEntity?

    @Upsert
    suspend fun upsertDraft(item: ExpenseDraftEntity)

    /** Borra borradores ya decididos y viejos; los pendientes se quedan hasta que el usuario decida. */
    @Query("DELETE FROM expense_drafts WHERE status != 'pendiente' AND postedAtMillis < :before")
    suspend fun deleteDecidedBefore(before: Long)

    @Query("SELECT * FROM capture_sources")
    fun observeSources(): Flow<List<CaptureSourceEntity>>

    @Query("SELECT * FROM capture_sources WHERE sourceId = :id")
    suspend fun getSource(id: String): CaptureSourceEntity?

    @Upsert
    suspend fun upsertSource(item: CaptureSourceEntity)

    @Query("SELECT * FROM card_links ORDER BY last4")
    fun observeCardLinks(): Flow<List<CardLinkEntity>>

    @Query("SELECT * FROM card_links")
    suspend fun getCardLinks(): List<CardLinkEntity>

    @Upsert
    suspend fun upsertCardLink(item: CardLinkEntity)

    @Query("DELETE FROM card_links WHERE last4 = :last4")
    suspend fun deleteCardLink(last4: String)

    @Query("SELECT * FROM merchant_categories")
    suspend fun getMerchantCategories(): List<MerchantCategoryEntity>

    @Upsert
    suspend fun upsertMerchantCategory(item: MerchantCategoryEntity)
}
