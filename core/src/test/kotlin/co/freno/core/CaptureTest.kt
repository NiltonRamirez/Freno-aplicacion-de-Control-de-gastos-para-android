package co.freno.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

// Textos de ejemplo con el estilo de los avisos de bancos colombianos (inventados, sin datos reales).
class CaptureTest {

    @Test fun leeMontosEnPesos() {
        assertEquals(45_900L, CopAmount.parseNumber("45.900"))
        assertEquals(45_900L, CopAmount.parseNumber("45.900,00"))
        assertEquals(45_900L, CopAmount.parseNumber("45,900.00"))
        assertEquals(45_900L, CopAmount.parseNumber("45900"))
        assertEquals(1_234_567L, CopAmount.parseNumber("1.234.567"))
        assertEquals(1_234_567L, CopAmount.parseNumber("1,234,567"))
        assertEquals(45L, CopAmount.parseNumber("45.9"))
        assertEquals(45_900L, CopAmount.first("Compra por $ 45.900,00 en EXITO"))
        assertEquals(12_000L, CopAmount.first("Pagaste 12.000 COP en Tostao"))
        assertEquals(30_000L, CopAmount.first("Compra COP30,000.00 en Uber"))
    }

    @Test fun compraConTarjetaDeCredito() {
        val r = GenericParser.parse("Compraste \$45.900,00 en EXITO CALLE 80 con tu T.Cred *1234, el 13/12/2026 a las 12:30.")
        assertNotNull(r)
        assertEquals(45_900L, r.amount)
        assertEquals("EXITO CALLE 80", r.merchant)
        assertEquals("1234", r.cardLast4)
        assertEquals(CaptureKind.COMPRA, r.kind)
    }

    @Test fun compraConTarjetaTerminadaEn() {
        val r = GenericParser.parse("BBVA: Compra aprobada por \$120.000 en ALKOSTO con tu tarjeta terminada en 5678.")
        assertNotNull(r)
        assertEquals(120_000L, r.amount)
        assertEquals("ALKOSTO", r.merchant)
        assertEquals("5678", r.cardLast4)
    }

    @Test fun pagoDesdeBilletera() {
        val r = GenericParser.parse("Pagaste \$8.500 en Juan Valdez desde tu Nequi")
        assertNotNull(r)
        assertEquals(8_500L, r.amount)
        assertEquals("Juan Valdez", r.merchant)
        assertNull(r.cardLast4)
    }

    @Test fun envioEsTransferencia() {
        val r = GenericParser.parse("Enviaste \$50.000 a CARLOS PEREZ")
        assertNotNull(r)
        assertEquals(CaptureKind.TRANSFERENCIA, r.kind)
        assertEquals(50_000L, r.amount)
        assertEquals("CARLOS PEREZ", r.merchant)
    }

    @Test fun descartaLoQueNoEsGasto() {
        listOf(
            "Tu compra por \$45.900 en EXITO fue rechazada por fondos insuficientes",
            "Tu código de verificación es 123456. No lo compartas.",
            "Retiro por \$200.000 en cajero BBVA",
            "Recibimos el pago de tu tarjeta por \$500.000",
            "Aprovecha 20% de descuento en compras con tu tarjeta",
            "Hola, ¿cómo estás?",
            "Compra aprobada en EXITO",
        ).forEach { assertNull(GenericParser.parse(it), it) }
    }

    // Aviso real de Nequi (15 de diciembre de 2026): envío a la cuenta de otra persona.
    @Test fun nequiEnvioDePlata() {
        val nequi = CaptureSources.byId("nequi")!!
        val r = nequi.parse(
            "Envío de plata exitoso. Te contamos que el envío de plata por \$30.000 fue exitoso. " +
                "Puedes revisar en tu app el detalle del movimiento.",
        )
        assertNotNull(r)
        assertEquals(30_000L, r.amount)
        assertEquals(CaptureKind.TRANSFERENCIA, r.kind)
        assertNull(r.merchant)
    }

    @Test fun plataQueLlegaEsIngreso() {
        listOf(
            "Te enviaron plata por Bre-B. Te enviaron \$50.000. Entra a tu app y revisa tu saldo.",
            "Recibiste \$4.500.000 en tu cuenta de nómina",
        ).forEach {
            val r = GenericParser.parse(it)
            assertNotNull(r, it)
            assertEquals(CaptureKind.INGRESO, r.kind)
            assertNull(r.merchant)
        }
        assertEquals(50_000L, GenericParser.parse("Te enviaron plata por Bre-B. Te enviaron \$50.000.")?.amount)
    }

    // Aviso real de BBVA (13 de diciembre de 2026), con el nombre y la llave cambiados.
    private val bbvaEnvio = "Tu envío con llave fue exitoso. 2026/12/13 18:02 Pedro Pérez Gómez recibió el valor de " +
        "\$ 50.000,00 que enviaste a su llave @3000000000 registrada en Nequi. Si no reconoces la operación, " +
        "comunícate al 01 8000 912 227."

    @Test fun bbvaEnvioConLlave() {
        val bbva = CaptureSources.byId("bbva")!!
        val r = bbva.parse(bbvaEnvio)
        assertNotNull(r)
        assertEquals(50_000L, r.amount)
        assertEquals(CaptureKind.TRANSFERENCIA, r.kind)
        assertEquals("Pedro Pérez Gómez", r.merchant)
        // El aviso de ingreso a la app no tiene monto: no es nada.
        assertNull(bbva.parse("Ingreso a App BBVA. BBVA te informa que ingresaste a la App el 2026-12-13 a las 18:01 desde el celular"))
    }

    @Test fun deBbvaANequiEsTraspasoEntreTusCuentas() {
        val envio = draft(50_000, 1_000_000).copy(sourceId = "bbva", kind = CaptureKind.TRANSFERENCIA)
        val llegada = draft(50_000, 1_000_000 + 30_000).copy(sourceId = "nequi", kind = CaptureKind.INGRESO, status = DraftStatus.INGRESO)
        // Llega primero el envío y después la entrada en Nequi…
        assertEquals(envio, CaptureRules.ownTransferPartner(CaptureKind.INGRESO, 50_000, "nequi", 1_030_000, listOf(envio)))
        // …o al revés.
        assertEquals(llegada, CaptureRules.ownTransferPartner(CaptureKind.TRANSFERENCIA, 50_000, "bbva", 1_000_000, listOf(llegada)))
        // Otro valor, la misma fuente, una compra o una hora después: no es traspaso.
        assertNull(CaptureRules.ownTransferPartner(CaptureKind.INGRESO, 40_000, "nequi", 1_030_000, listOf(envio)))
        assertNull(CaptureRules.ownTransferPartner(CaptureKind.INGRESO, 50_000, "bbva", 1_030_000, listOf(envio)))
        assertNull(CaptureRules.ownTransferPartner(CaptureKind.COMPRA, 50_000, "nequi", 1_030_000, listOf(envio)))
        assertNull(CaptureRules.ownTransferPartner(CaptureKind.INGRESO, 50_000, "nequi", 1_000_000 + 3_600_000, listOf(envio)))
        // Una llegada que todavía espera aprobación también cierra el traspaso.
        val llegadaPendiente = llegada.copy(status = DraftStatus.PENDIENTE)
        assertEquals(llegadaPendiente, CaptureRules.ownTransferPartner(CaptureKind.TRANSFERENCIA, 50_000, "bbva", 1_000_000, listOf(llegadaPendiente)))
        // Un envío que el usuario ya aprobó como gasto no se toca.
        assertNull(CaptureRules.ownTransferPartner(CaptureKind.INGRESO, 50_000, "nequi", 1_030_000, listOf(envio.copy(status = DraftStatus.APROBADO))))
    }

    @Test fun reconoceElSalario() {
        val salario = RecurringIncome("salario", "Salario", 4_500_000, toAccountId = Seed.MAIN_ACCOUNT_ID, day = 1)
        val d = java.time.LocalDate.parse("2027-01-01")
        assertEquals(salario to java.time.YearMonth.of(2027, 1), CaptureRules.salaryFor(d, Seed.MAIN_ACCOUNT_ID, 4_450_000, listOf(salario), emptySet()))
        // Llega un par de días antes: es el de enero.
        assertEquals(java.time.YearMonth.of(2027, 1), CaptureRules.salaryFor(java.time.LocalDate.parse("2026-12-30"), Seed.MAIN_ACCOUNT_ID, 4_500_000, listOf(salario), emptySet())?.second)
        // Otra cuenta, poca plata, lejos del día de pago o ya registrado: es un ingreso extra.
        assertNull(CaptureRules.salaryFor(d, "nequi", 4_500_000, listOf(salario), emptySet()))
        assertNull(CaptureRules.salaryFor(d, Seed.MAIN_ACCOUNT_ID, 50_000, listOf(salario), emptySet()))
        assertNull(CaptureRules.salaryFor(java.time.LocalDate.parse("2027-01-15"), Seed.MAIN_ACCOUNT_ID, 4_500_000, listOf(salario), emptySet()))
        assertNull(CaptureRules.salaryFor(d, Seed.MAIN_ACCOUNT_ID, 4_500_000, listOf(salario), setOf("salario-2027-01")))

        val marker = CaptureRules.recurringMarker(salario, java.time.YearMonth.of(2027, 1))
        assertEquals("salario" to java.time.YearMonth.of(2027, 1), CaptureRules.parseRecurringMarker(marker))
        assertNull(CaptureRules.parseRecurringMarker("comida"))
    }

    @Test fun comercioRaroNoInventa() {
        val r = GenericParser.parse("Transacción aprobada por \$15.000 con tu tarjeta *4321")
        assertNotNull(r)
        assertNull(r.merchant)
        assertEquals("4321", r.cardLast4)
    }

    @Test fun lectorPropioDelBancoVaPrimero() {
        val src = CaptureSource(
            "x", "Banco X", listOf("com.x"), listOf("banco x"),
            patterns = listOf(Regex("""Cargo de (?<amount>[\d.]+) pesos en (?<merchant>[A-Z ]+?) tarjeta (?<card>\d{4})""")),
        )
        val r = src.parse("Cargo de 23.400 pesos en FARMATODO tarjeta 9876")
        assertNotNull(r)
        assertEquals(23_400L, r.amount)
        assertEquals("FARMATODO", r.merchant)
        assertEquals("9876", r.cardLast4)
        // Y respeta los descartes.
        assertNull(src.parse("Cargo de 23.400 pesos en FARMATODO tarjeta 9876 fue rechazado"))
    }

    private fun n(pkg: String, text: String, title: String? = null) = IncomingNotification(pkg, title, text, 0)

    @Test fun identificaLaFuente() {
        assertEquals("bbva", CaptureSources.identify(n("co.com.bbva.mb", "Compra"))?.id)
        assertEquals("nequi", CaptureSources.identify(n("com.nequi.MobileApp", "Pagaste"))?.id)
        assertEquals("bancolombia", CaptureSources.identify(n("com.samsung.android.messaging", "Bancolombia le informa compra", "85540"))?.id)
        assertEquals("nu", CaptureSources.identify(n("com.google.android.apps.messaging", "Nu: compraste \$10.000 en D1"))?.id)
        assertEquals(CaptureSources.SMS_OTROS, CaptureSources.identify(n("com.samsung.android.messaging", "Compra por \$10.000"))?.id)
        assertEquals(CaptureSources.OTRAS_APPS, CaptureSources.identify(n("com.whatsapp", "hola"))?.id)
        assertNull(CaptureSources.identify(n("co.freno.app", "¿Registro este gasto?")))
    }

    private fun draft(amount: Long, at: Long, card: String? = null, merchant: String? = null) = ExpenseDraft(
        id = "d", sourceId = "bbva", amount = amount, merchant = merchant, cardLast4 = card, kind = CaptureKind.COMPRA,
        method = PaymentMethod.Debito, categoryId = null, date = "2026-12-13", postedAtMillis = at, rawText = "",
    )

    @Test fun laNotaQueEscribesVaPrimeroEnElGasto() {
        val d = draft(45_900, 0, merchant = "EXITO CALLE 80")
        assertEquals("EXITO CALLE 80 · BBVA", d.note("BBVA"))
        assertEquals("Mercado de la semana · EXITO CALLE 80 · BBVA", d.copy(userNote = "  Mercado de la semana ").note("BBVA"))
        assertEquals("EXITO CALLE 80 · BBVA", d.copy(userNote = "   ").note("BBVA"))
    }

    @Test fun elMismoGastoPorAppYSmsCuentaUnaVez() {
        val recent = listOf(draft(45_900, 1_000_000, card = "1234", merchant = "EXITO CALLE 80"))
        assertTrue(CaptureRules.isDuplicate(ParsedCapture(45_900, "Éxito Calle 80 #12", "1234", CaptureKind.COMPRA), 1_000_000 + 60_000, recent))
        assertTrue(CaptureRules.isDuplicate(ParsedCapture(45_900, null, null, CaptureKind.COMPRA), 1_000_000 + 60_000, recent))
        // Otro monto, otra tarjeta, otro comercio u horas después: es otro gasto.
        assertFalse(CaptureRules.isDuplicate(ParsedCapture(45_901, null, null, CaptureKind.COMPRA), 1_000_000, recent))
        assertFalse(CaptureRules.isDuplicate(ParsedCapture(45_900, null, "9999", CaptureKind.COMPRA), 1_000_000, recent))
        assertFalse(CaptureRules.isDuplicate(ParsedCapture(45_900, "CARULLA", null, CaptureKind.COMPRA), 1_000_000, recent))
        assertFalse(CaptureRules.isDuplicate(ParsedCapture(45_900, null, null, CaptureKind.COMPRA), 1_000_000 + 3_600_000, recent))
    }

    @Test fun elMetodoSaleDeLaTarjetaAsociada() {
        val links = mapOf("1234" to "tarjeta-b", "5555" to "tarjeta-borrada")
        val cards = setOf("tarjeta-b", "tarjeta-a")
        assertEquals(PaymentMethod.Tarjeta("tarjeta-b", 1), CaptureRules.method("1234", null, links, cards))
        assertEquals(PaymentMethod.Debito, CaptureRules.method("5555", null, links, cards))
        assertEquals(PaymentMethod.Tarjeta("tarjeta-a", 1), CaptureRules.method("0000", PaymentMethod.Tarjeta("tarjeta-a", 1), links, cards))
        assertEquals(PaymentMethod.Efectivo, CaptureRules.method(null, PaymentMethod.Efectivo, links, cards))
        assertEquals(PaymentMethod.Debito, CaptureRules.method(null, PaymentMethod.Tarjeta("vieja", 1), links, cards))
    }

    @Test fun sugiereCategoria() {
        val active = setOf("comida", "transporte", "hormiga", "gustos")
        assertEquals("comida", CaptureRules.suggestCategory("EXITO CALLE 80", emptyMap(), active))
        assertEquals("transporte", CaptureRules.suggestCategory("UBER *TRIP", emptyMap(), active))
        assertEquals("comida", CaptureRules.suggestCategory("D1 SUBA", emptyMap(), active))
        assertNull(CaptureRules.suggestCategory("FERRETERIA EL TORNILLO", emptyMap(), active))
        // Lo que el usuario eligió antes gana.
        val learned = mapOf(CaptureRules.merchantKey("Éxito Calle 80") to "gustos")
        assertEquals("gustos", CaptureRules.suggestCategory("EXITO CALLE 80 #12", learned, active))
        // No sugiere categorías archivadas.
        assertNull(CaptureRules.suggestCategory("EXITO", emptyMap(), setOf("transporte")))
    }
}
