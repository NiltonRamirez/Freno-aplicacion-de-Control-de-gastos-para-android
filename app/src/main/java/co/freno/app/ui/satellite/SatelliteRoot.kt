package co.freno.app.ui.satellite

import android.Manifest
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import co.freno.app.FrenoApp
import co.freno.app.satellite.SatExpenseEntity
import co.freno.app.satellite.SatelliteServerService
import co.freno.app.ui.capture.canPostNotifications
import co.freno.app.ui.capture.hasListenerAccess
import co.freno.app.ui.components.MoneyField
import co.freno.app.ui.components.formatDay
import co.freno.app.ui.persons.formatWhen
import co.freno.app.ui.theme.DeficitRed
import co.freno.core.BOGOTA
import co.freno.core.Money
import co.freno.core.PairingCode
import co.freno.core.SatelliteBatch
import co.freno.core.SatelliteException
import co.freno.core.SatelliteExpense
import co.freno.core.SatelliteFile
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate

/** Pantalla única de Freno Satélite: emparejar, permisos, gastos del mes y anotar uno a mano. */
@Composable
fun SatelliteRoot() {
    val context = LocalContext.current
    val app = context.applicationContext as FrenoApp
    val store = app.satelliteStore
    val config by store.config.collectAsState()
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    fun say(text: String) {
        scope.launch { snackbar.showSnackbar(text) }
    }
    var adding by remember { mutableStateOf(false) }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        floatingActionButton = {
            if (config != null) {
                ExtendedFloatingActionButton(onClick = { adding = true }, modifier = Modifier.height(64.dp)) {
                    Text("Anotar gasto", style = MaterialTheme.typography.titleMedium)
                }
            }
        },
    ) { padding ->
        val cfg = config
        if (cfg == null) {
            PairingScreen(Modifier.padding(padding), onPaired = { name ->
                SatelliteServerService.restart(context)
                say("Listo: tus gastos le llegan a $name")
            })
            return@Scaffold
        }

        // Se vuelve a mirar cada vez que regresas a la app (por ejemplo, desde los ajustes de Android).
        var refresh by remember { mutableIntStateOf(0) }
        LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { refresh++ }
        val listening = remember(refresh) { hasListenerAccess(context) }
        var canNotify by remember(refresh) { mutableStateOf(canPostNotifications(context)) }
        val askNotify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { canNotify = it }
        LaunchedEffect(Unit) { SatelliteServerService.startIfPaired(context) }

        val monthStart = remember { LocalDate.now(BOGOTA).withDayOfMonth(1).toString() }
        val expenses by store.expenses.observeSince(monthStart).collectAsState(initial = emptyList())
        val pendingCount by store.expenses.observePendingCount().collectAsState(initial = 0)
        val names = cfg.persons.associate { it.id to it.name }
        var deleting by remember { mutableStateOf<SatExpenseEntity?>(null) }

        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item { Text("Freno Satélite", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold) }
            item {
                Text(
                    "Celular de ${cfg.personName}. Las compras se registran solas y le llegan a ${cfg.ownerName} cuando están en el wifi de la casa.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Este mes: ${Money.format(expenses.sumOf { it.amount })}", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                        Text(
                            when {
                                pendingCount == 0 && cfg.lastSyncAt != null -> "✅ Todo le llegó a ${cfg.ownerName} (${formatWhen(cfg.lastSyncAt)})"
                                pendingCount == 0 -> "Aún no hay gastos por enviar."
                                else -> "⏳ $pendingCount por enviar a ${cfg.ownerName}" + (cfg.lastSyncAt?.let { ". Última vez: ${formatWhen(it)}" } ?: "")
                            },
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        if (pendingCount > 0) {
                            OutlinedButton(onClick = {
                                scope.launch {
                                    val ok = runCatching { shareFile(context, app) }.isSuccess
                                    if (!ok) say("No se pudo armar el archivo.")
                                }
                            }) { Text("No estamos en la casa: enviar por WhatsApp") }
                        }
                    }
                }
            }
            if (!listening) {
                item {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Freno Satélite aún no puede leer los avisos de Nu.", color = DeficitRed)
                            FilledTonalButton(
                                onClick = { context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) },
                                modifier = Modifier.fillMaxWidth().height(48.dp),
                            ) { Text("Dar acceso a notificaciones") }
                            Text(
                                "Busca Freno Satélite en la lista y actívalo. Si Android no te deja, ve a Ajustes > Aplicaciones > " +
                                    "Freno Satélite > ⋮ > Permitir ajustes restringidos, y vuelve a intentarlo.",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
            }
            if (!canNotify && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                item {
                    FilledTonalButton(
                        onClick = { askNotify.launch(Manifest.permission.POST_NOTIFICATIONS) },
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                    ) { Text("Permitir avisos de Freno Satélite") }
                }
            }
            item { Text("Gastos del mes", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold) }
            if (expenses.isEmpty()) item { Text("Aún no hay gastos este mes.") }
            items(expenses, key = { it.id }) { e ->
                ListItem(
                    headlineContent = { Text(e.merchant ?: if (e.origin == SatelliteExpense.ORIGIN_MANUAL) "Gasto anotado" else "Compra") },
                    supportingContent = {
                        Text(
                            listOfNotNull(
                                formatDay(e.date),
                                names[e.personId]?.takeIf { e.personId != cfg.personId },
                                if (e.method == SatelliteExpense.METHOD_CARD) "Tarjeta" else "Efectivo u otro",
                                if (e.sentAt != null) "✅ Enviado" else "⏳ Por enviar",
                            ).joinToString(" · "),
                        )
                    },
                    trailingContent = {
                        Column {
                            Text(Money.format(e.amount), fontWeight = FontWeight.SemiBold)
                            if (e.sentAt == null) TextButton(onClick = { deleting = e }) { Text("Borrar", color = DeficitRed) }
                        }
                    },
                )
                HorizontalDivider()
            }
            item {
                TextButton(onClick = {
                    context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.fromParts("package", context.packageName, null)))
                }) { Text("Si el celular cierra Freno Satélite: quitar la optimización de batería") }
            }
        }

        if (adding) {
            ManualDialog(
                persons = cfg.persons.ifEmpty { listOf(co.freno.core.SatellitePerson(cfg.personId, cfg.personName)) },
                defaultPersonId = cfg.personId,
                onDismiss = { adding = false },
                onSave = { amount, description, personId, withCard ->
                    adding = false
                    scope.launch {
                        app.satelliteCapture.addManual(amount, description, personId, withCard, LocalDate.now(BOGOTA).toString())
                        say("Anotado: ${Money.format(amount)}")
                    }
                },
            )
        }
        deleting?.let { e ->
            AlertDialog(
                onDismissRequest = { deleting = null },
                title = { Text("¿Borrar este gasto?") },
                text = { Text("${Money.format(e.amount)} aún no le ha llegado a ${cfg.ownerName}. Se borra de este celular.") },
                confirmButton = {
                    TextButton(onClick = { deleting = null; scope.launch { store.expenses.deletePending(e.id) } }) { Text("Borrar", color = DeficitRed) }
                },
                dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancelar") } },
            )
        }
    }
}

@Composable
private fun PairingScreen(modifier: Modifier, onPaired: (ownerName: String) -> Unit) {
    val context = LocalContext.current
    val app = context.applicationContext as FrenoApp
    var code by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    fun pair(text: String) {
        try {
            val info = PairingCode.decode(text)
            app.satelliteStore.pair(info)
            error = null
            onPaired(info.ownerName)
        } catch (e: SatelliteException) {
            error = e.message
        }
    }
    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Freno Satélite", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Text(
            "Este celular registra los gastos y se los pasa al Freno principal por el wifi de la casa. " +
                "Para empezar, en el Freno principal ve a Ajustes > Personas a cargo > Emparejar su celular.",
            style = MaterialTheme.typography.bodyLarge,
        )
        Button(
            onClick = {
                val options = GmsBarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build()
                GmsBarcodeScanning.getClient(context, options).startScan()
                    .addOnSuccessListener { barcode -> barcode.rawValue?.let(::pair) }
                    .addOnFailureListener { error = "No se pudo abrir la cámara. Pega el código abajo." }
            },
            modifier = Modifier.fillMaxWidth().height(56.dp),
        ) { Text("Escanear código", style = MaterialTheme.typography.titleMedium) }
        Text("¿No se puede escanear? Pega aquí el código que te mandaron:", style = MaterialTheme.typography.bodyMedium)
        OutlinedTextField(
            value = code,
            onValueChange = { code = it.trim() },
            label = { Text("Código (empieza por FRENOSAT1:)") },
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedButton(onClick = { pair(code) }, enabled = code.isNotEmpty(), modifier = Modifier.fillMaxWidth()) { Text("Emparejar") }
        error?.let { Text(it, color = DeficitRed) }
    }
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun ManualDialog(
    persons: List<co.freno.core.SatellitePerson>,
    defaultPersonId: String,
    onDismiss: () -> Unit,
    onSave: (amount: Long, description: String?, personId: String, withCard: Boolean) -> Unit,
) {
    var amount by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var personId by remember { mutableStateOf(defaultPersonId) }
    var withCard by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Anotar gasto") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                MoneyField("Valor", amount, { amount = it })
                OutlinedTextField(
                    value = description, onValueChange = { description = it.take(60) },
                    label = { Text("¿En qué?") }, placeholder = { Text("Droguería, mercado…") },
                    singleLine = true, modifier = Modifier.fillMaxWidth(),
                )
                if (persons.size > 1) {
                    Text("¿De quién es el gasto?", style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        persons.forEach { p -> FilterChip(selected = personId == p.id, onClick = { personId = p.id }, label = { Text(p.name) }) }
                    }
                }
                Text("¿Cómo se pagó?", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = !withCard, onClick = { withCard = false }, label = { Text("Efectivo u otro") })
                    FilterChip(selected = withCard, onClick = { withCard = true }, label = { Text("Tarjeta") })
                }
                Text("Las compras con la tarjeta se registran solas; anota aquí solo lo que no llegó por aviso.", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onSave(amount.toLongOrNull() ?: 0, description, personId, withCard) },
                enabled = (amount.toLongOrNull() ?: 0) > 0,
            ) { Text("Guardar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

/** Arma el archivo cifrado con los gastos por enviar y abre "Compartir" (WhatsApp, correo…). */
private suspend fun shareFile(context: android.content.Context, app: FrenoApp) {
    val store = app.satelliteStore
    val cfg = store.config.value ?: return
    val pending = store.expenses.getPending().map { it.toDomain() }
    val today = LocalDate.now(BOGOTA).toString()
    val file = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "satelite").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        File(dir, SatelliteFile.fileName(cfg.personName, today)).apply {
            writeText(SatelliteFile.encode(SatelliteBatch(cfg.satelliteId, pending, store.nowIso()), cfg.key))
        }
    }
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
    val send = Intent(Intent.ACTION_SEND)
        .setType("application/octet-stream")
        .putExtra(Intent.EXTRA_STREAM, uri)
        .putExtra(Intent.EXTRA_TEXT, "Gastos de ${cfg.personName} para Freno. Ábrelo en Freno > Ajustes > Personas a cargo > Abrir archivo.")
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    context.startActivity(Intent.createChooser(send, "Enviar gastos a ${cfg.ownerName}").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}
