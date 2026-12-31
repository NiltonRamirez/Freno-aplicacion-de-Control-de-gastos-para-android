package co.freno.core

/**
 * Punto de partida de una instalación nueva: todo en blanco, sin datos de nadie. Cada persona pone
 * su ingreso, sus gastos fijos, sus deudas y sus cuentas, o importa su propia copia de seguridad.
 */
object Seed {
    /** 0 = todavía no se ha configurado (el Inicio invita a hacerlo). */
    const val MONTHLY_INCOME: Long = 0
    const val PAYDAY: Int = 1
    const val HOURS_WORKED_PER_MONTH: Int = 192

    val categories = listOf(
        Category("arriendo", "Arriendo", "🏠", CategoryKind.FIJO, 0),
        Category("comida", "Comida", "🍲", CategoryKind.FIJO, 0),
        // Variables sin presupuesto propio: se gastan del "libre del mes".
        Category("transporte", "Transporte", "🚌", CategoryKind.VARIABLE, 0),
        Category("gustos", "Gustos", "🎁", CategoryKind.VARIABLE, 0),
        Category("hormiga", "Hormiga", "🐜", CategoryKind.VARIABLE, 0),
    )

    /**
     * Cuenta por defecto: a ella llega el salario y de ella sale el débito. El id se conserva de las
     * primeras versiones para que las instalaciones y copias que ya existen sigan funcionando.
     */
    const val MAIN_ACCOUNT_ID = "bbva-nomina"
    const val MAIN_ACCOUNT_NAME = "Cuenta principal"
    const val EFECTIVO_ID = "efectivo"

    /** Cuentas con las que arranca la app, en cero. Las demás se agregan desde el Inicio. */
    val cashAccounts = listOf(
        Account(MAIN_ACCOUNT_ID, MAIN_ACCOUNT_NAME, AccountType.ACTIVO, AccountKind.BANCO) to 0L,
        Account(EFECTIVO_ID, "Efectivo", AccountType.ACTIVO, AccountKind.EFECTIVO) to 0L,
    )

    /** El salario llega a la cuenta principal el día de pago; el valor es una base que se corrige cada mes. */
    fun salary(baseAmount: Long, payday: Int) =
        RecurringIncome("salario", "Salario", baseAmount, toAccountId = MAIN_ACCOUNT_ID, day = payday)

    val goals = listOf(
        Goal("emergencia", "Fondo de emergencia", target = 0, saved = 0, monthlyPlan = 0),
        Goal("producto", "Ahorro en producto bancario", target = 0, saved = 0, monthlyPlan = 0),
    )
}
