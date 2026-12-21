package co.freno.app.ui.persons

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import co.freno.app.FrenoApp
import co.freno.app.satellite.SatelliteSyncWorker
import co.freno.app.ui.AppUiState
import co.freno.app.ui.components.MoneyField
import co.freno.app.ui.components.SectionTitle
import co.freno.app.ui.theme.DeficitRed
import co.freno.core.Money
import co.freno.core.Person
import co.freno.core.SatelliteException
import co.freno.core.SatelliteFile
import co.freno.core.SatelliteImport
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Personas a cargo (Freno principal): quiénes son, cuánto llevan este mes, sus celulares con Freno
 * Satélite (emparejar con QR) y traer sus gastos por el wifi o desde un archivo.
 */
@Composable
@OptIn(ExperimentalLayoutApi::class)
fun PersonsScreen(state: AppUiState, onClose: () -> Unit, onSay: (String) -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val app = context.applicationContext as FrenoApp
    val scope = rememberCoroutineScope()
    val satellites by app.persons.observeSatellites().collectAsState(initial = emptyList())
    var editing by remember { mutableStateOf<Person?>(null) }
    var adding by remember { mutableStateOf(false) }
    var pairingCode by remember { mutableStateOf<Pair<String, String>?>(null) } // nombre, código
    var syncing by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf<String?>(null) }

    val openFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val message = try {
                val text = withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) } ?: error("sin archivo")
                }
                val keys = app.persons.satellites().associate { it.id to it.key }
                val batch = SatelliteFile.decode(text) { keys[it] }
                val stored = app.persons.storeBatch(batch)
                if (stored.newCount > 0) "Entraron ${stored.newCount} gastos por ${Money.format(stored.newAmount)}."
                else "Ese archivo no trae gastos nuevos."
            } catch (e: SatelliteException) {
                e.message ?: "No se pudo leer el archivo."
            } catch (e: Exception) {
                "No se pudo leer el archivo."
            }
            onSay(message)
        }
    }

    val active = state.persons.filterNot { it.archived }
    val monthPrefix = state.today.toString().substring(0, 7)

    LazyColumn(
        modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 48.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { TextButton(onClick = onClose) { Text("← Volver") } }
        item { Text("Personas a cargo", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold) }
        item {
            Text(
                "Freno Satélite va en el celular de tu mamá (u otra persona a tu cargo). Registra solas sus compras " +
                    "de Nu, sin pedirle nada, y cuando los dos están en el wifi de la casa los gastos pasan a tu Freno. " +
                    "Entran como gastos tuyos en su categoría y bajan tu presupuesto. Aquí les pones comentarios.",
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        if (active.isNotEmpty()) {
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            syncing = true
                            scope.launch {
                                val r = app.satelliteClient.syncAll()
                                syncing = false
                                onSay(r.message())
                            }
                        },
                        enabled = !syncing && satellites.isNotEmpty(),
                        modifier = Modifier.weight(1f).height(48.dp),
                    ) { Text(if (syncing) "Buscando…" else "Traer gastos ahora") }
                    OutlinedButton(
                        onClick = { openFile.launch(arrayOf("*/*")) },
                        enabled = satellites.isNotEmpty(),
                        modifier = Modifier.weight(1f).height(48.dp),
                    ) { Text("Abrir archivo") }
                }
            }
            if (syncing) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        }

        items(active, key = { it.id }) { p ->
            val category = state.category(p.categoryId)
            val spent = SatelliteImport.monthTotal(p.id, state.monthExpenses, monthPrefix)
            val budget = category?.monthlyBudget ?: 0
            val mine = satellites.filter { it.personId == p.id }
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("👤 ${p.name}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        if (budget > 0) "Este mes: ${Money.format(spent)} de ${Money.format(budget)}" else "Este mes: ${Money.format(spent)}",
                        style = MaterialTheme.typography.bodyLarge,
                        color = if (budget in 1 until spent) DeficitRed else MaterialTheme.colorScheme.onSurface,
                    )
                    if (budget > 0) {
                        LinearProgressIndicator(progress = { (spent.toFloat() / budget).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                    }
                    val card = p.debtId?.let { id -> state.debts.firstOrNull { it.id == id }?.name }
                    Text(
                        listOfNotNull(
                            card?.let { "Compras con tarjeta a $it" } ?: "Sin tarjeta asociada (entran como efectivo)",
                            p.cardLast4?.let { "tarjeta *$it" },
                        ).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    if (mine.isEmpty()) {
                        Text("Aún no hay un celular emparejado.", style = MaterialTheme.typography.bodySmall)
                    }
                    mine.forEach { s ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "📱 " + (s.lastSyncAt?.let { "Última vez: ${formatWhen(it)}" } ?: "Emparejado, aún sin traer gastos"),
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = {
                                scope.launch { app.persons.pairingCode(s.id, FrenoApp.OWNER_NAME)?.let { pairingCode = p.name to it } }
                            }) { Text("Código") }
                            TextButton(onClick = { removing = s.id }) { Text("Quitar", color = DeficitRed) }
                        }
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalButton(onClick = {
                            scope.launch {
                                val code = app.persons.newPairing(p.id, FrenoApp.OWNER_NAME)
                                SatelliteSyncWorker.schedule(context)
                                pairingCode = p.name to code
                            }
                        }) { Text(if (mine.isEmpty()) "Emparejar su celular" else "Emparejar otro celular") }
                        OutlinedButton(onClick = { editing = p }) { Text("Editar") }
                    }
                }
            }
        }

        item {
            FilledTonalButton(onClick = { adding = true }, modifier = Modifier.fillMaxWidth().height(48.dp)) {
                Text(if (active.isEmpty()) "Agregar a mamá (o a otra persona)" else "Agregar otra persona")
            }
        }
        item { SectionTitle("Cómo instalar Freno Satélite") }
        item {
            Text(
                "1. En Android Studio elige la variante \"sateliteDebug\" y dale ▶ Run con el celular de tu mamá conectado " +
                    "(o genera el APK y pásaselo).\n" +
                    "2. Aquí: agrega a tu mamá y toca \"Emparejar su celular\".\n" +
                    "3. En Freno Satélite: \"Escanear código\" y apunta a este QR.\n" +
                    "4. En su celular, dale a Freno Satélite \"Acceso a notificaciones\" para que lea los avisos de Nu.\n" +
                    "5. Listo: tu Freno trae sus gastos cada vez que lo abres en la casa y cada ~15 minutos con wifi.",
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }

    if (adding || editing != null) {
        PersonDialog(
            state = state,
            person = editing,
            onDismiss = { adding = false; editing = null },
            onSave = { name, budget, debtId, last4 ->
                val current = editing
                adding = false
                editing = null
                scope.launch {
                    if (current == null) {
                        app.persons.addPerson(name, budget, debtId, last4)
                        onSay("$name agregada. Ahora empareja su celular.")
                    } else {
                        app.persons.updatePerson(current.copy(name = name.trim().ifEmpty { current.name }, debtId = debtId, cardLast4 = last4), budget)
                        onSay("Guardado")
                    }
                }
            },
            onArchive = { p ->
                editing = null
                scope.launch { app.persons.updatePerson(p.copy(archived = true), null); onSay("${p.name} quitada") }
            },
        )
    }

    pairingCode?.let { (name, code) ->
        PairingDialog(name, code, onDismiss = { pairingCode = null })
    }

    removing?.let { id ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text("¿Quitar este celular?") },
            text = { Text("Sus gastos ya guardados se quedan. Ese Freno Satélite no podrá mandarte más gastos hasta que lo emparejes de nuevo.") },
            confirmButton = {
                TextButton(onClick = { removing = null; scope.launch { app.persons.removeSatellite(id); onSay("Celular quitado") } }) {
                    Text("Quitar", color = DeficitRed)
                }
            },
            dismissButton = { TextButton(onClick = { removing = null }) { Text("Cancelar") } },
        )
    }
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun PersonDialog(
    state: AppUiState,
    person: Person?,
    onDismiss: () -> Unit,
    onSave: (name: String, budget: Long, debtId: String?, last4: String?) -> Unit,
    onArchive: (Person) -> Unit,
) {
    var name by remember { mutableStateOf(person?.name ?: "Mamá") }
    var budget by remember { mutableStateOf(person?.let { state.category(it.categoryId)?.monthlyBudget?.takeIf { b -> b > 0 }?.toString() }.orEmpty()) }
    var debtId by remember { mutableStateOf(person?.debtId ?: state.cards.firstOrNull { it.isMom }?.id) }
    var last4 by remember { mutableStateOf(person?.cardLast4.orEmpty()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (person == null) "Nueva persona a cargo" else "Editar ${person.name}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name, onValueChange = { name = it.take(30) }, label = { Text("Nombre") },
                    singleLine = true, modifier = Modifier.fillMaxWidth(),
                )
                MoneyField("Tope del mes (opcional)", budget, { budget = it })
                Text(
                    "Sus gastos van en la categoría \"Gastos de ${name.trim().lowercase()}\" con este tope, dentro de tu presupuesto.",
                    style = MaterialTheme.typography.bodySmall,
                )
                Text("Su tarjeta", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = debtId == null, onClick = { debtId = null }, label = { Text("Ninguna") })
                    state.cards.forEach { c ->
                        FilterChip(selected = debtId == c.id, onClick = { debtId = c.id }, label = { Text(c.name) })
                    }
                }
                Text(
                    "Sus compras con tarjeta suben el saldo de esa tarjeta (la amparada está bajo tu cuenta).",
                    style = MaterialTheme.typography.bodySmall,
                )
                OutlinedTextField(
                    value = last4,
                    onValueChange = { last4 = it.filter(Char::isDigit).take(4) },
                    label = { Text("4 últimos dígitos de su tarjeta (opcional)") },
                    supportingText = { Text("Si a ti también te llega el aviso de esa compra, tu Freno no te pide aprobarla: llega por su satélite.") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (person != null) {
                    TextButton(onClick = { onArchive(person) }) { Text("Quitar a ${person.name}", color = DeficitRed) }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onSave(name.trim(), budget.toLongOrNull() ?: 0, debtId, last4.takeIf { it.length == 4 }) },
                enabled = name.isNotBlank() && (last4.isEmpty() || last4.length == 4),
            ) { Text("Guardar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

@Composable
private fun PairingDialog(name: String, code: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val qr = remember(code) { qrBitmap(code, 720) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Emparejar el celular de $name") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("En Freno Satélite toca \"Escanear código\" y apunta a este QR.", style = MaterialTheme.typography.bodyMedium)
                Image(qr.asImageBitmap(), contentDescription = "Código QR de emparejamiento", modifier = Modifier.size(260.dp))
                Text(
                    "Si no puede escanear, copia el código y pégalo en Freno Satélite. Es una clave: compártelo solo con $name.",
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(code.take(28) + "…", style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { copy(context, code) }) { Text("Copiar") }
                    OutlinedButton(onClick = {
                        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, code)
                        context.startActivity(Intent.createChooser(send, "Enviar código a $name"))
                    }) { Text("Enviar") }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Listo") } },
    )
}

private fun copy(context: Context, text: String) {
    val clipboard = context.getSystemService(ClipboardManager::class.java)
    clipboard.setPrimaryClip(ClipData.newPlainText("Código de Freno Satélite", text))
}

/** QR en blanco y negro con zxing. */
private fun qrBitmap(text: String, size: Int): Bitmap {
    val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, mapOf(EncodeHintType.MARGIN to 1))
    val pixels = IntArray(size * size) { i -> if (matrix.get(i % size, i / size)) 0xFF000000.toInt() else 0xFFFFFFFF.toInt() }
    return Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888)
}

private val whenFormat = DateTimeFormatter.ofPattern("d MMM, h:mm a", Locale.forLanguageTag("es-CO"))

internal fun formatWhen(iso: String): String = runCatching { ZonedDateTime.parse(iso).format(whenFormat) }.getOrDefault(iso.take(16))
