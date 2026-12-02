package co.freno.app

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
import co.freno.app.ui.BackupActions
import co.freno.app.ui.FrenoRoot
import co.freno.app.ui.FrenoViewModel
import co.freno.app.ui.reports.ReportPdf
import co.freno.app.ui.theme.FrenoTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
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
                FrenoRoot(state, vm, backup, backupActions, onShareReport = { report ->
                    runCatching { ReportPdf.share(context, report) }
                })
            }
        }
    }
}
