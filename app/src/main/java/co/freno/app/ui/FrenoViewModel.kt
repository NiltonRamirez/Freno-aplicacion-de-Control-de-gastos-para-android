package co.freno.app.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import co.freno.app.FrenoApp
import co.freno.app.capture.CaptureRepository
import co.freno.app.data.FrenoRepository
import co.freno.core.CaptureSourceConfig
import co.freno.core.ExpenseDraft
import kotlinx.coroutines.flow.combine
import co.freno.core.Backup
import co.freno.core.BackupCodec
import co.freno.core.CardCharge
import co.freno.core.Category
import co.freno.core.InvalidBackupException
import co.freno.core.Investment
import co.freno.core.todayInBogota
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import co.freno.core.Debt
import co.freno.core.Expense
import co.freno.core.ExpenseStatus
import co.freno.core.AccountKind
import co.freno.core.PaymentMethod
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class FrenoViewModel(
    private val app: Application,
    private val repo: FrenoRepository,
    private val capture: CaptureRepository,
) : ViewModel(), FrenoActions {

    private val _backup = MutableStateFlow(BackupUiState())
    val backup: StateFlow<BackupUiState> = _backup
    private var pendingImport: Backup? = null

    /** Nombre sugerido: freno-backup-AAAA-MM-DD.json (PLAN.md, sección 8). */
    fun suggestedBackupName(): String = "freno-backup-${todayInBogota()}.json"

    fun exportTo(uri: Uri) = io {
        val result = runCatching {
            val text = BackupCodec.encode(repo.exportBackup())
            withContext(Dispatchers.IO) {
                app.contentResolver.openOutputStream(uri)?.use { it.write(text.toByteArray(Charsets.UTF_8)) }
                    ?: error("No se pudo abrir el archivo")
            }
        }
        if (result.isSuccess) repo.markBackupDone()
        _backup.update {
            it.copy(notice = if (result.isSuccess) "Copia guardada" else "No se pudo guardar la copia. Intenta de nuevo.")
        }
    }

    fun readImport(uri: Uri) = io {
        try {
            val text = withContext(Dispatchers.IO) {
                app.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }
                    ?: error("No se pudo abrir el archivo")
            }
            val b = BackupCodec.decode(text)
            pendingImport = b
            _backup.update {
                it.copy(pendingImportSummary = BackupCodec.summary(b), pendingImportDate = b.exportedAt.take(10))
            }
        } catch (e: InvalidBackupException) {
            _backup.update { it.copy(notice = e.message) }
        } catch (e: Exception) {
            _backup.update { it.copy(notice = "No se pudo leer el archivo.") }
        }
    }

    fun confirmImport() = io {
        val b = pendingImport ?: return@io
        pendingImport = null
        _backup.update { it.copy(pendingImportSummary = null, pendingImportDate = null) }
        val result = runCatching { repo.importBackup(b) }
        _backup.update {
            it.copy(notice = if (result.isSuccess) "Copia importada" else "No se pudo importar. Tus datos no cambiaron.")
        }
    }

    fun cancelImport() {
        pendingImport = null
        _backup.update { it.copy(pendingImportSummary = null, pendingImportDate = null) }
    }

    fun noticeShown() = _backup.update { it.copy(notice = null) }

    val state: StateFlow<AppUiState?> = combine(repo.observeState(), capture.observe(), (app as FrenoApp).persons.observePersons()) { s, c, p ->
        s.copy(capture = c, persons = p)
    }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    init {
        viewModelScope.launch {
            repo.seedIfEmpty()
            runCatching { repo.ensureLedger() }
            runCatching { repo.syncLedgerAccounts() }
            runCatching { repo.accrueCajitas() }
            runCatching { repo.closePreviousMonthIfNeeded() }
        }
    }

    private fun io(block: suspend () -> Unit) {
        viewModelScope.launch { block() }
    }

    override fun registerExpense(
        amount: Long,
        categoryId: String,
        method: PaymentMethod,
        note: String?,
        status: ExpenseStatus,
        accountId: String?,
    ) = io { repo.addExpense(amount, categoryId, method, note, status, accountId) }

    override fun updateExpense(expense: Expense) = io { repo.updateExpense(expense) }
    override fun deleteExpense(id: String) = io { repo.deleteExpense(id) }
    override fun resolvePaused(expense: Expense, buy: Boolean) = io { repo.resolvePaused(expense, buy) }
    override fun addExtraIncome(amount: Long, note: String?, toAccountId: String?) =
        io { repo.addExtraIncome(amount, note, toAccountId) }
    override fun deleteExtraIncome(id: String) = io { repo.deleteExtraIncome(id) }
    override fun updateSettings(settings: UserSettings) = io { repo.updateSettings(settings) }
    override fun saveCategory(category: Category) = io { repo.saveCategory(category) }
    override fun saveDebt(debt: Debt) = io { repo.saveDebt(debt) }
    override fun saveInvestment(investment: Investment) = io { repo.saveInvestment(investment) }
    override fun transfer(fromId: String?, toId: String?, amount: Long, note: String?, accountId: String?) = io {
        val result = runCatching { repo.transfer(fromId, toId, amount, note, accountId) }
        result.exceptionOrNull()?.let { e -> _backup.update { it.copy(notice = e.message ?: "No se pudo mover el saldo.") } }
    }
    override fun adjustInvestmentBalance(investmentId: String, bankBalance: Long) = io { repo.adjustToBankBalance(investmentId, bankBalance) }
    override fun saveCardCharge(charge: CardCharge) = io { repo.saveCardCharge(charge) }
    override fun deleteCardCharge(id: String) = io { repo.deleteCardCharge(id) }
    override fun payDebt(debtId: String, amount: Long, date: String, fromAccountId: String?) =
        io { repo.payDebt(debtId, amount, date, fromAccountId) }
    override fun reconcileAccount(accountId: String, realBalance: Long) = io { repo.reconcileAccount(accountId, realBalance) }
    override fun registerRecurringIncome(id: String, amount: Long) = io { repo.registerRecurringIncome(id, amount) }
    override fun addAccount(name: String, kind: AccountKind, openingBalance: Long, chargesGmf: Boolean) =
        io { repo.addAccount(name, kind, openingBalance, chargesGmf) }
    override fun transferBetweenAccounts(fromId: String, toId: String, amount: Long, note: String?) = io {
        val result = runCatching { repo.transferBetweenAccounts(fromId, toId, amount, note) }
        result.exceptionOrNull()?.let { e -> _backup.update { it.copy(notice = e.message ?: "No se pudo mover la plata.") } }
    }
    override fun deleteDebtPayment(id: String) = io { repo.deleteDebtPayment(id) }

    override fun approveDraft(id: String, edited: ExpenseDraft?) = io {
        val ok = capture.approve(id, edited)
        if (!ok) _backup.update { it.copy(notice = "Elige una categoría para aprobarlo.") }
    }
    override fun rejectDraft(id: String) = io { capture.reject(id) }
    override fun saveCaptureSource(config: CaptureSourceConfig) = io { capture.saveSource(config) }
    override fun linkCard(last4: String, debtId: String?) = io { capture.linkCard(last4, debtId) }

    companion object {
        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = this[APPLICATION_KEY] as FrenoApp
                FrenoViewModel(app, app.repository, app.capture)
            }
        }
    }
}
