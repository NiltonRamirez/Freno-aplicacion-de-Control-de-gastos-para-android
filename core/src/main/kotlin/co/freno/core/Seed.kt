package co.freno.core

/** Datos iniciales del primer arranque (PLAN.md, sección 1). Todo editable después. */
object Seed {
    const val MONTHLY_INCOME: Long = 8_100_000
    const val PAYDAY: Int = 1
    const val HOURS_WORKED_PER_MONTH: Int = 192

    val categories = listOf(
        Category("arriendo", "Arriendo", "🏠", CategoryKind.FIJO, 500_000),
        Category("comida", "Comida", "🍲", CategoryKind.FIJO, 600_000),
        // Variables sin presupuesto propio todavía: se gastan del "libre del mes".
        Category("transporte", "Transporte", "🚌", CategoryKind.VARIABLE, 0),
        Category("gustos", "Gustos", "🎁", CategoryKind.VARIABLE, 0),
        Category("hormiga", "Hormiga", "🐜", CategoryKind.VARIABLE, 0),
    )

    val debts = listOf(
        Debt("mc-estandar", "MC Estándar", DebtKind.TARJETA, 18_300_171, 18_300_171, 4_538_985, 37_030),
        Debt("visa-oro", "Visa Oro", DebtKind.TARJETA, 5_544_720, 5_544_720, 524_665, 4_800),
        Debt("mc-clasica", "MC Clásica (mamá)", DebtKind.TARJETA, 3_812_322, 3_812_322, 1_523_488, 37_000, isMom = true),
        // Saldo estimado: 12 × 1.010.000. Termina en noviembre de 2027.
        Debt("moto", "Moto", DebtKind.CREDITO, 12_120_000, 12_120_000, 1_010_000, 0, endDate = "2027-11-30"),
    )

    val goals = listOf(
        Goal("emergencia", "Fondo de emergencia", target = 3 * MONTHLY_INCOME, saved = 0, monthlyPlan = 0),
        // Producto bancario: tipo, tasa y plazo pendientes. La meta queda en 0 hasta definirlos.
        Goal("producto", "Ahorro en producto bancario", target = 0, saved = 0, monthlyPlan = 0),
    )
}
