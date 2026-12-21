package co.freno.app.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.AccountBox
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import co.freno.app.ui.capture.DraftsScreen
import co.freno.app.ui.cards.CardsScreen
import co.freno.app.ui.dashboard.DashboardScreen
import co.freno.app.ui.home.HomeScreen
import co.freno.app.ui.investments.InvestmentsScreen
import co.freno.app.ui.reports.ReportsScreen
import co.freno.app.ui.movements.MovementsScreen
import co.freno.app.ui.persons.PersonsScreen
import co.freno.app.ui.settings.SettingsScreen
import co.freno.app.ui.spend.SpendSheet
import co.freno.app.ui.theme.DeficitRed
import co.freno.core.BOGOTA
import co.freno.core.ExpenseStatus
import co.freno.core.Money
import co.freno.core.MonthlyReport
import kotlinx.coroutines.launch
import java.time.ZonedDateTime

private enum class Tab(val label: String, val icon: ImageVector) {
    INICIO("Inicio", Icons.Filled.Home),
    CUENTAS("Cuentas", Icons.Filled.AccountBox),
    MOVIMIENTOS("Movimientos", Icons.AutoMirrored.Filled.List),
    TARJETAS("Tarjetas", Icons.Filled.ShoppingCart),
    INVERSIONES("Inversiones", Icons.Filled.Star),
    AJUSTES("Ajustes", Icons.Filled.Settings),
}

@Composable
fun FrenoRoot(
    state: AppUiState?,
    actions: FrenoActions,
    backup: BackupUiState,
    backupActions: BackupActions,
    onShareReport: (MonthlyReport) -> Unit,
    /** Borrador que pidió abrir la notificación de Freno (Editar), o null. */
    draftToOpen: String? = null,
    onDraftOpened: () -> Unit = {},
) {
    var tab by rememberSaveable { mutableStateOf(Tab.INICIO) }
    // Bandeja "Por revisar" encima de las pestañas; el valor es el borrador a editar ("" = solo la lista).
    var draftsOpen by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(draftToOpen) {
        val id = draftToOpen ?: return@LaunchedEffect
        draftsOpen = id
        onDraftOpened()
    }
    PlatformBackHandler(enabled = draftsOpen != null) { draftsOpen = null }
    var showSpend by rememberSaveable { mutableStateOf(false) }
    // Reportes se abren encima de las pestañas; el valor es el mes a mostrar ("" = lista).
    var reportsMonth by rememberSaveable { mutableStateOf<String?>(null) }
    PlatformBackHandler(enabled = reportsMonth != null) { reportsMonth = null }
    // Personas a cargo y Freno Satélite, encima de las pestañas.
    var personsOpen by rememberSaveable { mutableStateOf(false) }
    PlatformBackHandler(enabled = personsOpen) { personsOpen = false }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    fun say(text: String) {
        scope.launch { snackbar.showSnackbar(text) }
    }
    LaunchedEffect(backup.notice) {
        val notice = backup.notice ?: return@LaunchedEffect
        backupActions.noticeShown()
        snackbar.showSnackbar(notice)
    }
    backup.pendingImportSummary?.let { summary ->
        AlertDialog(
            onDismissRequest = backupActions::cancelImport,
            title = { Text("¿Reemplazar todos tus datos?") },
            text = {
                Text(
                    "La copia del ${backup.pendingImportDate.orEmpty()} tiene $summary.\n\n" +
                        "Todo lo que tienes ahora en Freno se reemplaza por la copia. Esto no se puede deshacer.",
                )
            },
            confirmButton = {
                TextButton(onClick = backupActions::confirmImport) { Text("Reemplazar", color = DeficitRed) }
            },
            dismissButton = { TextButton(onClick = backupActions::cancelImport) { Text("Cancelar") } },
        )
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        floatingActionButton = {
            if (state != null && reportsMonth == null && draftsOpen == null && !personsOpen && (tab == Tab.INICIO || tab == Tab.MOVIMIENTOS)) {
                ExtendedFloatingActionButton(onClick = { showSpend = true }, modifier = Modifier.height(64.dp)) {
                    Text("Quiero gastar", style = MaterialTheme.typography.titleMedium)
                }
            }
        },
        bottomBar = {
            NavigationBar {
                Tab.entries.forEach { t ->
                    NavigationBarItem(
                        selected = tab == t,
                        onClick = { tab = t; reportsMonth = null; draftsOpen = null; personsOpen = false },
                        icon = { Icon(t.icon, contentDescription = null) },
                        label = { Text(t.label) },
                    )
                }
            }
        },
    ) { padding ->
        if (state == null) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            return@Scaffold
        }
        val modifier = Modifier.padding(padding)
        draftsOpen?.let { editId ->
            DraftsScreen(
                state = state,
                initialEditId = editId.ifEmpty { null },
                onApprove = { id, edited ->
                    actions.approveDraft(id, edited)
                    val d = edited ?: state.capture.pending.firstOrNull { it.id == id }
                    val what = if (d?.kind == co.freno.core.CaptureKind.INGRESO) "Ingreso" else "Gasto"
                    say(d?.let { "$what de ${Money.format(it.amount)} registrado" } ?: "$what registrado")
                },
                onReject = { actions.rejectDraft(it); say("Descartado: no se registró") },
                onClose = { draftsOpen = null },
                modifier = modifier,
            )
            return@Scaffold
        }
        if (personsOpen) {
            PersonsScreen(state = state, onClose = { personsOpen = false }, onSay = ::say, modifier = modifier)
            return@Scaffold
        }
        reportsMonth?.let { month ->
            ReportsScreen(
                state = state,
                onClose = { reportsMonth = null },
                onShare = onShareReport,
                modifier = modifier,
                initialMonth = month.ifEmpty { null },
            )
            return@Scaffold
        }
        when (tab) {
            Tab.INICIO -> {
                val now = ZonedDateTime.now(BOGOTA)
                val ready = state.pausedExpenses.count { e ->
                    e.pausedUntil?.let { runCatching { !ZonedDateTime.parse(it).isAfter(now) }.getOrDefault(true) } ?: true
                }
                HomeScreen(
                    state,
                    ready,
                    onOpenMovements = { tab = Tab.MOVIMIENTOS },
                    onOpenSettings = { tab = Tab.AJUSTES },
                    onOpenInvestments = { tab = Tab.INVERSIONES },
                    onOpenReports = { month -> reportsMonth = month },
                    onOpenCards = { tab = Tab.TARJETAS },
                    onOpenDrafts = { draftsOpen = "" },
                    onRegisterIncome = { id, amount ->
                        actions.registerRecurringIncome(id, amount)
                        say("Salario de ${Money.format(amount)} registrado")
                    },
                    onAddAccount = { name, kind, balance, gmf -> actions.addAccount(name, kind, balance, gmf); say("$name agregada") },
                    onMoveMoney = { from, to, amount, note ->
                        actions.transferBetweenAccounts(from, to, amount, note)
                        say("Movidos ${Money.format(amount)}: ${state.ledger.name(from)} → ${state.ledger.name(to)}")
                    },
                    modifier = modifier,
                )
            }
            Tab.TARJETAS -> CardsScreen(
                state = state,
                onSaveCharge = { actions.saveCardCharge(it); say("Cargo guardado") },
                onDeleteCharge = { actions.deleteCardCharge(it); say("Cargo quitado del historial") },
                onPay = { debtId, amount, date, fromAccountId ->
                    actions.payDebt(debtId, amount, date, fromAccountId)
                    say("Pago de ${Money.format(amount)} registrado")
                },
                onDeletePayment = { actions.deleteDebtPayment(it); say("Pago borrado") },
                onSaveCard = { actions.saveDebt(it); say("Fechas de ${it.name} guardadas") },
                modifier = modifier,
            )
            Tab.MOVIMIENTOS -> MovementsScreen(
                state = state,
                onAddIncome = { amount, note, toAccountId ->
                    actions.addExtraIncome(amount, note, toAccountId)
                    say("Ingreso de ${Money.format(amount)} anotado")
                },
                onDeleteIncome = { actions.deleteExtraIncome(it); say("Ingreso borrado") },
                onUpdateExpense = { actions.updateExpense(it); say("Gasto actualizado") },
                onDeleteExpense = { actions.deleteExpense(it); say("Gasto eliminado") },
                onResolvePaused = { e, buy ->
                    actions.resolvePaused(e, buy)
                    say(if (buy) "Compra registrada" else "Bien hecho: no gastaste ${Money.format(e.amount)}")
                },
                modifier = modifier,
            )
            Tab.CUENTAS -> DashboardScreen(
                state,
                onReconcile = { id, balance ->
                    actions.reconcileAccount(id, balance)
                    say("${state.ledger.name(id)} quedó en ${Money.format(balance)}")
                },
                modifier = modifier,
            )
            Tab.INVERSIONES -> InvestmentsScreen(
                state = state,
                onSave = { actions.saveInvestment(it); say(if (it.archived) "${it.name} eliminada" else "${it.name} guardada") },
                onTransfer = { from, to, amount, note, accountId ->
                    actions.transfer(from, to, amount, note, accountId)
                    say("Movidos ${Money.format(amount)}: ${state.investmentName(from)} → ${state.investmentName(to)}")
                },
                onAdjust = { id, balance -> actions.adjustInvestmentBalance(id, balance); say("Saldo ajustado a ${Money.format(balance)}") },
                modifier = modifier,
            )
            Tab.AJUSTES -> SettingsScreen(
                state = state,
                onSaveSettings = { actions.updateSettings(it); say("Ingreso guardado") },
                onSaveCategory = { actions.saveCategory(it); say("${it.name} guardado") },
                onSaveDebt = { actions.saveDebt(it); say(if (it.archived) "${it.name} eliminada" else "${it.name} guardada") },
                onExport = backupActions::requestExport,
                onImport = backupActions::requestImport,
                onSaveCaptureSource = { actions.saveCaptureSource(it); say("Guardado") },
                onLinkCard = { last4, debtId ->
                    actions.linkCard(last4, debtId)
                    say(if (debtId == null) "Asociación quitada" else "Tarjeta *$last4 asociada")
                },
                onOpenPersons = { personsOpen = true },
                modifier = modifier,
            )
        }

        if (showSpend) {
            SpendSheet(
                state = state,
                onDismiss = { showSpend = false },
                onDecide = { amount, categoryId, method, note, status, accountId ->
                    actions.registerExpense(amount, categoryId, method, note, status, accountId)
                    showSpend = false
                    say(
                        when (status) {
                            ExpenseStatus.CONFIRMADO -> "Gasto de ${Money.format(amount)} registrado"
                            ExpenseStatus.PAUSADO -> "En pausa 24 h. Lo encuentras en Movimientos."
                            ExpenseStatus.DESCARTADO -> "Bien hecho: no gastaste ${Money.format(amount)}"
                        },
                    )
                },
            )
        }
    }
}
