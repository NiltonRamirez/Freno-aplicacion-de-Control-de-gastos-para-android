package co.freno.app.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import co.freno.app.FrenoApp
import co.freno.app.data.FrenoRepository
import co.freno.core.Category
import co.freno.core.Debt
import co.freno.core.Expense
import co.freno.core.ExpenseStatus
import co.freno.core.PaymentMethod
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class FrenoViewModel(private val repo: FrenoRepository) : ViewModel(), FrenoActions {

    val state: StateFlow<AppUiState?> = repo.observeState()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    init {
        viewModelScope.launch { repo.seedIfEmpty() }
    }

    private fun io(block: suspend () -> Unit) {
        viewModelScope.launch { block() }
    }

    override fun registerExpense(amount: Long, categoryId: String, method: PaymentMethod, note: String?, status: ExpenseStatus) =
        io { repo.addExpense(amount, categoryId, method, note, status) }

    override fun updateExpense(expense: Expense) = io { repo.updateExpense(expense) }
    override fun deleteExpense(id: String) = io { repo.deleteExpense(id) }
    override fun resolvePaused(expense: Expense, buy: Boolean) = io { repo.resolvePaused(expense, buy) }
    override fun addExtraIncome(amount: Long, note: String?) = io { repo.addExtraIncome(amount, note) }
    override fun deleteExtraIncome(id: String) = io { repo.deleteExtraIncome(id) }
    override fun updateSettings(settings: UserSettings) = io { repo.updateSettings(settings) }
    override fun saveCategory(category: Category) = io { repo.saveCategory(category) }
    override fun saveDebt(debt: Debt) = io { repo.saveDebt(debt) }

    companion object {
        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer { FrenoViewModel((this[APPLICATION_KEY] as FrenoApp).repository) }
        }
    }
}
