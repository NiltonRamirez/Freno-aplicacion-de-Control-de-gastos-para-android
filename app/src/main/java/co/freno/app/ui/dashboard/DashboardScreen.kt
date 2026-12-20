package co.freno.app.ui.dashboard

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import co.freno.app.ui.AppUiState
import co.freno.app.ui.components.SectionTitle
import co.freno.app.ui.components.accountIcon
import co.freno.app.ui.theme.DeficitRed
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.TextButton
import co.freno.app.ui.components.MoneyField
import co.freno.core.AccountBar
import co.freno.core.AccountType
import co.freno.core.CategorySlice
import co.freno.core.Dashboard
import co.freno.core.Money
import co.freno.core.MonthPoint
import java.time.YearMonth
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

// Paleta de los gráficos (skill dataviz, paleta de referencia validada). Los colores van por
// entidad y en orden fijo; el texto siempre usa los colores del tema, nunca el de la serie.
private val SeriesLight = listOf(0xFF257DE0, 0xFFF47230, 0xFF00B894, 0xFFF2A600, 0xFFEE7FAC, 0xFF008A17).map { Color(it) }
private val SeriesDark = listOf(0xFF338CED, 0xFFE76624, 0xFF00A888, 0xFFD28E05, 0xFFE24D8B, 0xFF0AAC23).map { Color(it) }
private val OtherLight = Color(0xFF9E9E9E)
private val OtherDark = Color(0xFF757575)

private class Palette(val series: List<Color>, val other: Color) {
    val assets get() = series[0]
    val debts get() = series[1]
    val income get() = series[2]
    val expenses get() = series[1]
}

@Composable
private fun palette(): Palette = if (isSystemInDarkTheme()) Palette(SeriesDark, OtherDark) else Palette(SeriesLight, OtherLight)

private val esCO: Locale = Locale.forLanguageTag("es-CO")

private fun monthShort(m: YearMonth): String = m.month.getDisplayName(TextStyle.SHORT, esCO).trimEnd('.')
private fun monthLong(m: YearMonth): String = m.month.getDisplayName(TextStyle.FULL, esCO) + " ${m.year}"

/** Pesos abreviados para ejes y etiquetas cortas: "$ 1,2 M", "$ 350 mil". */
private fun compact(amount: Long): String {
    val a = abs(amount)
    val sign = if (amount < 0) "-" else ""
    return when {
        a >= 1_000_000 -> sign + "$ " + String.format(esCO, "%.1f M", a / 1_000_000.0)
        a >= 1_000 -> sign + "$ ${(a / 1_000.0).roundToInt()} mil"
        else -> Money.format(amount)
    }
}

/** Pestaña Cuentas: patrimonio, saldo por cuenta, evolución mes a mes y gastos por categoría. */
@Composable
fun DashboardScreen(state: AppUiState, onReconcile: (accountId: String, realBalance: Long) -> Unit, modifier: Modifier = Modifier) {
    val d = state.ledger.dashboard
    var reconciling by remember { mutableStateOf(false) }
    Column(
        modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("Tus cuentas", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        if (d == null) {
            Text("Las cuentas se crean al abrir la app. Vuelve en un momento.", style = MaterialTheme.typography.bodyLarge)
            return@Column
        }
        val p = palette()
        NetWorthHero(d)
        OutlinedButton(onClick = { reconciling = true }, modifier = Modifier.fillMaxWidth()) {
            Text("Cuadrar con mi banco o extracto")
        }
        BarsCard("Lo que tienes", d.assets, d.assetBars, p.assets, emptyText = "Todas tus cuentas están en 0.")
        BarsCard("Lo que debes", d.liabilities, d.debtBars, p.debts, emptyText = "No tienes deudas. ¡Bien!")
        if (d.months.isNotEmpty()) {
            NetWorthTrend(d.months, p)
            IncomeVsExpenses(d.months, p)
        }
        SpendingDonut(state, d.spending, p)
        Spacer(Modifier.height(24.dp))
    }
    if (reconciling) {
        ReconcileDialog(state, onDismiss = { reconciling = false }) { id, balance ->
            reconciling = false
            onReconcile(id, balance)
        }
    }
}

/**
 * Cuadrar: eliges la cuenta, escribes lo que dice el banco (o lo que debes según el extracto) y
 * la diferencia queda como ajuste.
 */
@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun ReconcileDialog(state: AppUiState, onDismiss: () -> Unit, onSave: (String, Long) -> Unit) {
    val ledger = state.ledger
    val accounts = ledger.reconcilable
    var accountId by remember { mutableStateOf(accounts.firstOrNull()?.id) }
    var real by remember { mutableStateOf("") }
    val account = accounts.firstOrNull { it.id == accountId }
    val current = accountId?.let { ledger.balance(it) } ?: 0L
    val isDebt = account?.type == AccountType.PASIVO
    val value = real.toLongOrNull()
    val diff = value?.let { it - current }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Cuadrar saldo") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    accounts.forEach { a ->
                        FilterChip(
                            selected = a.id == accountId,
                            onClick = { accountId = a.id; real = "" },
                            label = { Text("${accountIcon(a.kind)} ${a.name}") },
                        )
                    }
                }
                Text(
                    (if (isDebt) "Freno dice que debes " else "Freno dice que tienes ") + Money.format(current),
                    style = MaterialTheme.typography.bodyLarge,
                )
                MoneyField(if (isDebt) "Lo que debes según el extracto" else "Lo que dice tu banco", real, { real = it })
                if (diff != null && diff != 0L) {
                    val more = if (isDebt) diff < 0 else diff > 0
                    Text(
                        "Diferencia: ${Money.format(kotlin.math.abs(diff))} " +
                            if (more) "a tu favor." else "en contra. Puede ser un gasto que no anotaste.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (more) MaterialTheme.colorScheme.onSurface else DeficitRed,
                    )
                    Text("Queda como \"Ajuste de saldo\"; no cuenta como gasto del presupuesto.", style = MaterialTheme.typography.bodySmall)
                } else if (diff == 0L) {
                    Text("Ya cuadra. 👌", style = MaterialTheme.typography.bodyMedium)
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onSave(accountId!!, value!!) },
                enabled = accountId != null && value != null && diff != 0L,
            ) { Text("Cuadrar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

@Composable
private fun NetWorthHero(d: Dashboard) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Patrimonio neto", style = MaterialTheme.typography.labelLarge)
            Text(
                Money.format(d.netWorth),
                style = MaterialTheme.typography.displaySmall,
                fontWeight = FontWeight.Bold,
                color = if (d.netWorth < 0) DeficitRed else MaterialTheme.colorScheme.onSurface,
            )
            Text(
                "Tienes ${Money.format(d.assets)} y debes ${Money.format(d.liabilities)}.",
                style = MaterialTheme.typography.bodyMedium,
            )
            d.netWorthChange?.let { c ->
                Text(
                    (if (c >= 0) "▲ Mejoró " else "▼ Bajó ") + Money.format(abs(c)) + " desde el cierre del mes pasado",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = if (c < 0) DeficitRed else MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }
}

/** Barras horizontales: una por cuenta, con nombre y valor escritos (no dependen del color). */
@Composable
private fun BarsCard(title: String, total: Long, bars: List<AccountBar>, color: Color, emptyText: String) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth()) {
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                Text(Money.format(total), style = MaterialTheme.typography.titleMedium)
            }
            if (bars.isEmpty()) Text(emptyText, style = MaterialTheme.typography.bodyMedium)
            val max = bars.maxOfOrNull { abs(it.amount) }?.coerceAtLeast(1L) ?: 1L
            val track = MaterialTheme.colorScheme.surfaceVariant
            bars.forEach { b ->
                Column(
                    Modifier.semantics { contentDescription = "${b.name}: ${Money.format(b.amount)}" },
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Row(Modifier.fillMaxWidth()) {
                        Text("${accountIcon(b.kind)} ${b.name}", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        Text(
                            Money.format(b.amount),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = if (b.amount < 0) DeficitRed else MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    Canvas(Modifier.fillMaxWidth().height(10.dp)) {
                        val r = CornerRadius(4.dp.toPx())
                        drawRoundRect(track, cornerRadius = r)
                        val frac = (abs(b.amount).toFloat() / max).coerceIn(0f, 1f)
                        if (frac > 0f) drawRoundRect(color, size = Size(size.width * frac, size.height), cornerRadius = r)
                    }
                }
            }
        }
    }
}

/** Línea del patrimonio neto al cierre de cada mes. Tocar un punto muestra su valor. */
@Composable
private fun NetWorthTrend(months: List<MonthPoint>, p: Palette) {
    var selected by remember(months) { mutableStateOf(months.lastIndex) }
    val point = months[selected.coerceIn(0, months.lastIndex)]
    val values = months.map { it.netWorth }
    val min = minOf(values.min(), 0L)
    val max = maxOf(values.max(), 0L)
    val span = (max - min).coerceAtLeast(1L)
    val grid = MaterialTheme.colorScheme.outlineVariant
    val surface = MaterialTheme.colorScheme.surface
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Cómo va tu patrimonio", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(
                "${monthLong(point.month)}: ${Money.format(point.netWorth)}",
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
            )
            if (months.size == 1) {
                Text("La línea aparece desde el segundo mes de uso.", style = MaterialTheme.typography.bodySmall)
            }
            Canvas(
                Modifier
                    .fillMaxWidth()
                    .height(160.dp)
                    .pointerInput(months) {
                        detectTapGestures { o ->
                            val step = if (months.size > 1) size.width / (months.size - 1).toFloat() else 0f
                            selected = if (step == 0f) 0 else (o.x / step).roundToInt().coerceIn(0, months.lastIndex)
                        }
                    },
            ) {
                val pad = 8.dp.toPx()
                val h = size.height - 2 * pad
                fun y(v: Long) = pad + h * (1f - (v - min).toFloat() / span)
                val step = if (months.size > 1) size.width / (months.size - 1) else 0f
                fun x(i: Int) = if (months.size > 1) i * step else size.width / 2
                // Línea del cero, recesiva.
                drawLine(grid, Offset(0f, y(0)), Offset(size.width, y(0)), strokeWidth = 1.dp.toPx())
                if (months.size > 1) {
                    val path = Path().apply {
                        values.forEachIndexed { i, v -> if (i == 0) moveTo(x(i), y(v)) else lineTo(x(i), y(v)) }
                    }
                    drawPath(path, p.assets, style = Stroke(width = 2.dp.toPx()))
                }
                val sx = x(selected)
                drawLine(grid, Offset(sx, 0f), Offset(sx, size.height), strokeWidth = 1.dp.toPx())
                values.forEachIndexed { i, v ->
                    val r = if (i == selected) 6.dp.toPx() else 4.dp.toPx()
                    drawCircle(surface, radius = r + 2.dp.toPx(), center = Offset(x(i), y(v)))
                    drawCircle(p.assets, radius = r, center = Offset(x(i), y(v)))
                }
            }
            MonthAxis(months)
        }
    }
}

@Composable
private fun MonthAxis(months: List<MonthPoint>) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (months.size > 1) Arrangement.SpaceBetween else Arrangement.Center) {
        val every = if (months.size > 6) 2 else 1
        months.forEachIndexed { i, m ->
            Text(
                if (i % every == 0 || i == months.lastIndex) monthShort(m.month) else "",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Barras agrupadas por mes: lo que entró y lo que salió. Tocar un mes muestra los valores. */
@Composable
private fun IncomeVsExpenses(months: List<MonthPoint>, p: Palette) {
    var selected by remember(months) { mutableStateOf(months.lastIndex) }
    val point = months[selected.coerceIn(0, months.lastIndex)]
    val max = months.maxOf { maxOf(it.income, it.expenses) }.coerceAtLeast(1L)
    val selectedBg = MaterialTheme.colorScheme.surfaceVariant
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Entró y salió cada mes", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                LegendItem(p.income, "Entró ${Money.format(point.income)}")
                LegendItem(p.expenses, "Salió ${Money.format(point.expenses)}")
            }
            Text(
                monthLong(point.month) + ": " + (point.income - point.expenses).let {
                    if (it >= 0) "te sobraron ${Money.format(it)}" else "gastaste ${Money.format(-it)} más de lo que entró"
                },
                style = MaterialTheme.typography.bodyMedium,
                color = if (point.income < point.expenses) DeficitRed else MaterialTheme.colorScheme.onSurface,
            )
            Canvas(
                Modifier
                    .fillMaxWidth()
                    .height(140.dp)
                    .pointerInput(months) {
                        detectTapGestures { o ->
                            val slot = size.width / months.size.toFloat()
                            selected = (o.x / slot).toInt().coerceIn(0, months.lastIndex)
                        }
                    },
            ) {
                val slot = size.width / months.size
                val gap = 2.dp.toPx()
                val barW = ((slot * 0.7f) / 2 - gap / 2).coerceAtMost(18.dp.toPx())
                val r = CornerRadius(4.dp.toPx())
                months.forEachIndexed { i, m ->
                    val cx = slot * i + slot / 2
                    if (i == selected) drawRoundRect(selectedBg, Offset(slot * i, 0f), Size(slot, size.height), cornerRadius = r)
                    fun bar(v: Long, left: Float, c: Color) {
                        val h = size.height * v / max
                        if (h > 0) drawRoundRect(c, Offset(left, size.height - h), Size(barW, h), cornerRadius = r)
                    }
                    bar(m.income, cx - gap / 2 - barW, p.income)
                    bar(m.expenses, cx + gap / 2, p.expenses)
                }
            }
            MonthAxis(months)
        }
    }
}

@Composable
private fun LegendItem(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.size(10.dp).clip(RoundedCornerShape(2.dp)).background(color))
        Text(label, style = MaterialTheme.typography.bodySmall)
    }
}

/** Dona de gastos del mes; la leyenda con valores sirve también de tabla. Tocar una fila la resalta. */
@Composable
private fun SpendingDonut(state: AppUiState, slices: List<CategorySlice>, p: Palette) {
    var selected by remember(slices) { mutableStateOf<Int?>(null) }
    val surface = MaterialTheme.colorScheme.surface
    fun colorOf(i: Int, s: CategorySlice) = if (s.accountId == "otros") p.other else p.series[i % p.series.size]
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                "Gastos de ${state.today.month.getDisplayName(TextStyle.FULL, esCO)}",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            if (slices.isEmpty()) {
                Text("Todavía no hay gastos registrados desde tus cuentas este mes.", style = MaterialTheme.typography.bodyMedium)
                return@Column
            }
            val total = slices.sumOf { it.amount }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(140.dp), contentAlignment = Alignment.Center) {
                    Canvas(Modifier.fillMaxSize()) {
                        val stroke = 22.dp.toPx()
                        val inset = stroke / 2 + 4.dp.toPx()
                        val arcSize = Size(size.width - 2 * inset, size.height - 2 * inset)
                        var start = -90f
                        slices.forEachIndexed { i, s ->
                            val sweep = (s.share * 360f).toFloat()
                            val w = if (selected == i) stroke + 6.dp.toPx() else stroke
                            drawArc(colorOf(i, s), start, sweep, useCenter = false, topLeft = Offset(inset, inset), size = arcSize, style = Stroke(w))
                            // Separador de 2 dp del color de la superficie entre porciones.
                            if (slices.size > 1) {
                                drawArc(surface, start - 0.6f, 1.2f, useCenter = false, topLeft = Offset(inset, inset), size = arcSize, style = Stroke(w + 2))
                            }
                            start += sweep
                        }
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        val s = selected?.let { slices.getOrNull(it) }
                        Text(compact(s?.amount ?: total), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text(s?.let { "${(it.share * 100).roundToInt()} %" } ?: "total", style = MaterialTheme.typography.labelSmall)
                    }
                }
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    slices.forEachIndexed { i, s ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(4.dp))
                                .clickable { selected = if (selected == i) null else i }
                                .padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Box(Modifier.size(10.dp).clip(CircleShape).background(colorOf(i, s)))
                            Column {
                                Text(s.name, style = MaterialTheme.typography.bodySmall, fontWeight = if (selected == i) FontWeight.Bold else null)
                                Text("${Money.format(s.amount)} · ${(s.share * 100).roundToInt()} %", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }
        }
    }
}
