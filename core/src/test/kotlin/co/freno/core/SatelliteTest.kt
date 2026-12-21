package co.freno.core

import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SatelliteTest {
    private val key = SatelliteCrypto.newKey()
    private val mama = Person("mama", "Mamá", categoryId = "cat-mama", debtId = "nu-tc", cardLast4 = "1234")
    private val sat = Satellite("sat-1", "mama", key, "2026-12-21T10:00:00-05:00")

    private fun expense(id: String, amount: Long = 45_000, method: String = SatelliteExpense.METHOD_CARD) = SatelliteExpense(
        id = id, personId = "mama", amount = amount, merchant = "Éxito", date = "2026-12-21", method = method,
        cardLast4 = "1234", origin = SatelliteExpense.ORIGIN_NOTIFICATION, createdAt = "2026-12-21T10:05:00-05:00",
    )

    @Test fun codigoDeEmparejamientoIdaYVuelta() {
        val info = PairingInfo("sat-1", key, "mama", listOf(SatellitePerson("mama", "Mamá")), "Nilton")
        val code = PairingCode.encode(info)
        assertTrue(code.startsWith("FRENOSAT1:"))
        assertEquals(info, PairingCode.decode("  $code\n"))
        assertFailsWith<SatelliteException> { PairingCode.decode("hola") }
        assertFailsWith<SatelliteException> { PairingCode.decode(code.dropLast(10)) }
    }

    @Test fun cifradoDetectaClaveEquivocadaYCambios() {
        val k = SatelliteCrypto.keyBytes(key)
        val sealed = SatelliteCrypto.seal(k, "hola".toByteArray(), "lote")
        assertEquals("hola", String(SatelliteCrypto.open(k, sealed, "lote")))
        assertFailsWith<SatelliteException> { SatelliteCrypto.open(k, sealed, "recibo") }
        assertFailsWith<SatelliteException> { SatelliteCrypto.open(SatelliteCrypto.keyBytes(SatelliteCrypto.newKey()), sealed, "lote") }
        val altered = sealed.copyOf().also { it[it.size - 1] = (it[it.size - 1] + 1).toByte() }
        assertFailsWith<SatelliteException> { SatelliteCrypto.open(k, altered, "lote") }
    }

    /** Satélite y Freno de Nilton conversando por un socket local, como en el wifi de la casa. */
    private fun converse(clientKey: String?, pending: List<SatelliteExpense>, alreadyStored: Set<String> = emptySet()): Pair<Result<SatelliteAck>, Result<SatelliteBatch>> {
        val server = ServerSocket(0)
        val pool = Executors.newSingleThreadExecutor()
        val serverSide = pool.submit<SatelliteAck> {
            server.accept().use { s ->
                SatelliteProtocol.serve(s.getInputStream(), s.getOutputStream(), "sat-1", key, { pending }, { "2026-12-21T19:00:00-05:00" })
            }
        }
        val client = runCatching {
            Socket("127.0.0.1", server.localPort).use { s ->
                SatelliteProtocol.fetch(
                    s.getInputStream(), s.getOutputStream(),
                    keyFor = { id -> if (id == "sat-1") clientKey else null },
                    persons = listOf(SatellitePerson("mama", "Mamá"), SatellitePerson("tio", "Tío Luis")),
                    ownerName = "Nilton",
                    store = { b -> b.expenses.map { it.id }.filter { it !in alreadyStored } + alreadyStored.toList() },
                )
            }
        }
        val ack = runCatching { serverSide.get(5, TimeUnit.SECONDS) }
        pool.shutdownNow()
        server.close()
        return ack to client
    }

    @Test fun sincronizaPorLaRedYDevuelveElRecibo() {
        val (ack, batch) = converse(key, listOf(expense("a"), expense("b", 12_000)))
        assertEquals(listOf("a", "b"), batch.getOrThrow().expenses.map { it.id })
        val recibo = ack.getOrThrow()
        assertEquals(setOf("a", "b"), recibo.received.toSet())
        assertEquals(listOf("Mamá", "Tío Luis"), recibo.persons.map { it.name })
        assertEquals("Nilton", recibo.ownerName)
    }

    @Test fun sinLaClaveNoSeLeeNadaNiSeMarcaComoEnviado() {
        val (ack, batch) = converse(SatelliteCrypto.newKey(), listOf(expense("a")))
        assertTrue(batch.isFailure)
        assertTrue(ack.isFailure, "el satélite no debe recibir un recibo válido")
        val (ack2, batch2) = converse(null, listOf(expense("a")))
        assertTrue(batch2.isFailure && ack2.isFailure)
    }

    @Test fun archivoParaWhatsapp() {
        val b = SatelliteBatch("sat-1", listOf(expense("a")), "2026-12-21T19:00:00-05:00")
        val text = SatelliteFile.encode(b, key)
        assertEquals(b, SatelliteFile.decode(text) { if (it == "sat-1") key else null })
        assertFailsWith<SatelliteException> { SatelliteFile.decode(text) { null } }
        assertFailsWith<SatelliteException> { SatelliteFile.decode(text) { SatelliteCrypto.newKey() } }
        assertFailsWith<SatelliteException> { SatelliteFile.decode("{\"app\":\"freno\"}") { key } }
        assertEquals("freno-satelite-mama-2026-12-21.frenosat", SatelliteFile.fileName("Mamá", "2026-12-21"))
    }

    @Test fun gastoDelSateliteEntraEnLaCategoriaYTarjetaDeLaPersona() {
        val persons = mapOf("mama" to mama)
        val e = SatelliteImport.toExpense(expense("a"), sat, persons, setOf("nu-tc"), "x1", "2026-12-21T19:00:00-05:00")!!
        assertEquals("cat-mama", e.categoryId)
        assertEquals(PaymentMethod.Tarjeta("nu-tc", 1), e.method)
        assertEquals("mama", e.personId)
        assertEquals("sat-1:a", e.remoteId)
        assertEquals("Éxito", e.note)
        assertEquals(ExpenseStatus.CONFIRMADO, e.status)
        // A mano y sin tarjeta, o si la tarjeta ya no existe: efectivo.
        val otro = SatelliteImport.toExpense(expense("b", method = SatelliteExpense.METHOD_OTHER), sat, persons, setOf("nu-tc"), "x2", "t")!!
        assertEquals(PaymentMethod.Efectivo, otro.method)
        val sinTarjeta = SatelliteImport.toExpense(expense("c"), sat, persons, emptySet(), "x3", "t")!!
        assertEquals(PaymentMethod.Efectivo, sinTarjeta.method)
        // Persona que ya no existe en el Freno de Nilton: va a la dueña del satélite.
        val desconocida = SatelliteImport.toExpense(expense("d").copy(personId = "otra"), sat, persons, emptySet(), "x4", "t")!!
        assertEquals("mama", desconocida.personId)
        assertNull(SatelliteImport.toExpense(expense("e", amount = 0), sat, persons, emptySet(), "x5", "t"))
    }

    @Test fun reconoceLaTarjetaDeLaPersonaYSumaSuMes() {
        assertEquals(mama, SatelliteImport.belongsToPerson("1234", listOf(mama)))
        assertNull(SatelliteImport.belongsToPerson("9999", listOf(mama)))
        assertNull(SatelliteImport.belongsToPerson("1234", listOf(mama.copy(archived = true))))
        val gastos = listOf(
            Expense("1", 100_000, "cat-mama", PaymentMethod.Efectivo, null, "2026-12-03", ExpenseStatus.CONFIRMADO, null, "t", personId = "mama"),
            Expense("2", 50_000, "cat-mama", PaymentMethod.Efectivo, null, "2026-11-30", ExpenseStatus.CONFIRMADO, null, "t", personId = "mama"),
            Expense("3", 70_000, "comida", PaymentMethod.Efectivo, null, "2026-12-04", ExpenseStatus.CONFIRMADO, null, "t"),
        )
        assertEquals(100_000, SatelliteImport.monthTotal("mama", gastos, "2026-12"))
    }

    @Test fun copiaGuardaPersonasYSatelites() {
        val settings = BackupSettings(Seed.MONTHLY_INCOME, 1, 192, createdAt = "2026-12-01T08:00:00-05:00")
        val cat = Category("cat-mama", "Gastos de mamá", "👵", CategoryKind.VARIABLE, 2_000_000, false)
        val b = Backup(
            exportedAt = "2026-12-21", settings = settings, categories = Seed.categories + cat,
            expenses = listOf(Expense("1", 100_000, "cat-mama", PaymentMethod.Efectivo, null, "2026-12-03", ExpenseStatus.CONFIRMADO, null, "t", personId = "mama", comment = "remedios", remoteId = "sat-1:a")),
            persons = listOf(mama.copy(debtId = null)), satellites = listOf(sat),
        )
        assertEquals(b, BackupCodec.decode(BackupCodec.encode(b)))
        assertFailsWith<InvalidBackupException> { BackupCodec.decode(BackupCodec.encode(b.copy(persons = emptyList()))) }
    }
}
