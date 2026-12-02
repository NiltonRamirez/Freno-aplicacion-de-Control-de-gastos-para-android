package co.freno.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable

/** Botón atrás del sistema. Vive aparte porque es solo de Android. */
@Composable
fun PlatformBackHandler(enabled: Boolean, onBack: () -> Unit) = BackHandler(enabled, onBack)
