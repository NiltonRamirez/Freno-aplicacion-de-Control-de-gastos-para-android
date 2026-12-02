package co.freno.core

import java.text.NumberFormat
import java.util.Locale
import kotlin.math.roundToLong

object Money {
    private val locale: Locale = Locale.forLanguageTag("es-CO")

    /** Formatea pesos enteros como "$ 675.968" (sin decimales). Negativos: "-$ 675.968". */
    fun format(amount: Long): String {
        val digits = NumberFormat.getIntegerInstance(locale).apply { isGroupingUsed = true }
            .format(kotlin.math.abs(amount))
            // Algunas JVM usan el espacio duro como separador; el plan pide puntos.
            .replace(' ', '.').replace(' ', '.').replace(',', '.')
        return if (amount < 0) "-$ $digits" else "$ $digits"
    }

    /** Redondea un valor calculado a pesos enteros (mitad hacia arriba). Usar solo al guardar. */
    fun round(value: Double): Long = value.roundToLong()
}
