package co.freno.app.ui.reports

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import co.freno.app.ui.AppUiState
import co.freno.core.Money
import co.freno.core.MonthlyReport
import co.freno.core.ReportBuilder

/** Lista de reportes mensuales y detalle de uno (PLAN: reporte de la vida financiera). */
@Composable
fun ReportsScreen(
    state: AppUiState,
    onClose: () -> Unit,
    onShare: (MonthlyReport) -> Unit,
    modifier: Modifier = Modifier,
    initialMonth: String? = null,
) {
    // null = lista; "actual" = mes en curso; "yyyy-MM" = reporte guardado.
    var selected by rememberSaveable { mutableStateOf(initialMonth) }
    val report = when (selected) {
        null -> null
        CURRENT -> state.currentMonthReport()
        else -> state.reports.firstOrNull { it.month == selected }
    }
    if (report != null) {
        ReportDetail(report, onBack = { selected = null }, onShare = { onShare(report) }, modifier = modifier)
        return
    }
    LazyColumn(
        modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item { TextButton(onClick = onClose) { Text("← Volver") } }
        item { Text("Reportes mensuales", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold) }
        item {
            Text(
                "El 1 de cada mes, al abrir la app, se guarda el reporte del mes que terminó.",
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        item {
            ListItem(
                modifier = Modifier.clickable { selected = CURRENT },
                headlineContent = { Text("${ReportBuilder.monthName(state.today.toString().take(7))} (en curso)") },
                supportingContent = { Text("Vista parcial con lo que va del mes") },
            )
            HorizontalDivider()
        }
        items(state.reports, key = { it.month }) { r ->
            ListItem(
                modifier = Modifier.clickable { selected = r.month },
                headlineContent = { Text(ReportBuilder.monthName(r.month)) },
                supportingContent = {
                    Text(
                        (if (r.leftover >= 0) "Sobró " else "Faltó ") + Money.format(kotlin.math.abs(r.leftover)) +
                            " · patrimonio " + Money.format(r.netWorth),
                    )
                },
            )
            HorizontalDivider()
        }
    }
}

const val CURRENT = "actual"

@Composable
private fun ReportDetail(report: MonthlyReport, onBack: () -> Unit, onShare: () -> Unit, modifier: Modifier = Modifier) {
    LazyColumn(
        modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { TextButton(onClick = onBack) { Text("← Reportes") } }
        item {
            Text(
                ReportBuilder.monthName(report.month) + if (report.partial) " (en curso)" else "",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
            )
        }
        item {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    ReportBuilder.highlights(report).forEach { Text("• $it", style = MaterialTheme.typography.bodyLarge) }
                }
            }
        }
        items(ReportBuilder.sections(report), key = { it.title }) { section ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(section.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    section.rows.forEach { (label, value) ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                            Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
        item {
            Text(
                "Saldos de deudas e inversiones al momento de generar el reporte. Intereses aproximados con las tasas que registraste.",
                style = MaterialTheme.typography.bodySmall,
            )
        }
        item {
            Button(onClick = onShare, modifier = Modifier.fillMaxWidth().height(48.dp)) { Text("Compartir PDF") }
        }
    }
}
