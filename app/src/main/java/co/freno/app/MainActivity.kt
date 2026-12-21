package co.freno.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import co.freno.app.capture.DraftNotifier
import co.freno.app.ui.BackupActions
import co.freno.app.ui.FrenoRoot
import co.freno.app.ui.FrenoViewModel
import co.freno.app.ui.reports.ReportPdf
import co.freno.app.ui.satellite.SatelliteRoot
import co.freno.app.ui.theme.FrenoTheme
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow

class MainActivity : ComponentActivity() {
    /** Borrador que pidió abrir la notificación "¿Registro este gasto?" (Editar o tocar el aviso). */
    private val draftToOpen = MutableStateFlow<String?>(null)

    private fun readDraft(intent: Intent?) {
        if (intent?.action == DraftNotifier.ACTION_OPEN_DRAFT) {
            draftToOpen.value = intent.getStringExtra(DraftNotifier.EXTRA_DRAFT_ID)
        }
    }

    override fun onStart() {
        super.onStart()
        // Freno principal: al abrirlo en la casa trae solo los gastos de los satélites emparejados.
        if (!BuildConfig.SATELLITE) {
            val app = application as FrenoApp
            app.scope.launch { runCatching { app.satelliteClient.syncAll() } }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        readDraft(intent)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) readDraft(intent)
        enableEdgeToEdge()
        if (BuildConfig.SATELLITE) {
            // Freno Satélite: una sola pantalla y su propia base de datos.
            setContent { FrenoTheme { SatelliteRoot() } }
            return
        }
        setContent {
            FrenoTheme {
                val vm: FrenoViewModel = viewModel(factory = FrenoViewModel.Factory)
                val state by vm.state.collectAsStateWithLifecycle()
                val backup by vm.backup.collectAsStateWithLifecycle()

                // Selectores del sistema: permiten guardar o abrir la copia en el teléfono o en Drive.
                val exportLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.CreateDocument("application/json"),
                ) { uri -> if (uri != null) vm.exportTo(uri) }
                val importLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.OpenDocument(),
                ) { uri -> if (uri != null) vm.readImport(uri) }

                val backupActions = remember(vm, exportLauncher, importLauncher) {
                    object : BackupActions {
                        override fun requestExport() = exportLauncher.launch(vm.suggestedBackupName())
                        override fun requestImport() = importLauncher.launch(arrayOf("application/json", "text/plain", "application/octet-stream"))
                        override fun confirmImport() = vm.confirmImport()
                        override fun cancelImport() = vm.cancelImport()
                        override fun noticeShown() = vm.noticeShown()
                    }
                }
                val context = LocalContext.current
                val openDraft by draftToOpen.collectAsStateWithLifecycle()
                FrenoRoot(
                    state, vm, backup, backupActions,
                    onShareReport = { report -> runCatching { ReportPdf.share(context, report) } },
                    draftToOpen = openDraft,
                    onDraftOpened = { draftToOpen.value = null },
                )
            }
        }
    }
}
