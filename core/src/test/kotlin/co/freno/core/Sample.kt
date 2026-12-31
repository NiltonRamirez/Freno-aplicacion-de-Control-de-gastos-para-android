package co.freno.core

/** Datos inventados para las pruebas: una persona con más compromisos que ingreso (modo rescate). */
object Sample {
    const val MONTHLY_INCOME: Long = 4_500_000
    const val HOURS_WORKED_PER_MONTH: Int = 192

    val categories = Seed.categories.map {
        when (it.id) {
            "arriendo" -> it.copy(monthlyBudget = 900_000)
            "comida" -> it.copy(monthlyBudget = 750_000)
            else -> it
        }
    }

    val debts = listOf(
        Debt("tarjeta-a", "Tarjeta A", DebtKind.TARJETA, 10_000_000, 10_000_000, 1_500_000, 30_000),
        Debt("tarjeta-b", "Tarjeta B", DebtKind.TARJETA, 4_000_000, 4_000_000, 400_000, 5_000),
        Debt("tarjeta-c", "Tarjeta C", DebtKind.TARJETA, 2_000_000, 2_000_000, 600_000, 30_000),
        Debt("credito", "Crédito", DebtKind.CREDITO, 6_000_000, 6_000_000, 800_000, 0, endDate = "2027-06-30"),
    )

    val cashAccounts = listOf(
        Account(Seed.MAIN_ACCOUNT_ID, "Banco", AccountType.ACTIVO, AccountKind.BANCO) to 300_000L,
        Account("nequi", "Nequi", AccountType.ACTIVO, AccountKind.BILLETERA, "Nequi") to 150_000L,
        Account("nu", "Nu", AccountType.ACTIVO, AccountKind.BANCO, "Nu", chargesGmf = true) to 0L,
        Account(Seed.EFECTIVO_ID, "Efectivo", AccountType.ACTIVO, AccountKind.EFECTIVO) to 0L,
    )

    val goals = Seed.goals.map { if (it.id == "emergencia") it.copy(target = 3 * MONTHLY_INCOME) else it }
}
