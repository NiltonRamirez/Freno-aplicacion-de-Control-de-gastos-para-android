package co.freno.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

// Freno Satélite: el celular de una persona a cargo (por ejemplo, la mamá de Nilton) registra sus
// gastos y se los pasa al Freno de Nilton por el wifi de la casa, sin servidores ni nube.
//
// - El Freno de Nilton crea una persona a cargo y muestra un código de emparejamiento (QR) con una
//   clave secreta. Freno Satélite lo lee una vez.
// - Freno Satélite escucha en la red local. El Freno de Nilton lo encuentra, se conecta y trae los
//   gastos que aún no tenía. Todo viaja cifrado con la clave del QR (AES-GCM) y nadie sin ella puede
//   leerlos ni marcarlos como recibidos.
// - Sin wifi, Freno Satélite puede compartir un archivo cifrado igual (por ejemplo, por WhatsApp).

/** Una persona a cargo de Nilton. Sus gastos son de Nilton y bajan su presupuesto. */
@Serializable
data class Person(
    val id: String,
    val name: String,
    /** Categoría en la que entran sus gastos ("Gastos de mamá"); su presupuesto es el tope del mes. */
    val categoryId: String,
    /** Tarjeta a la que van sus compras con tarjeta (por ejemplo, su tarjeta amparada). */
    val debtId: String? = null,
    /**
     * 4 últimos dígitos de su tarjeta. Si a Nilton también le llega el aviso de esa compra, su Freno
     * no le pide aprobarla: llega por el satélite.
     */
    val cardLast4: String? = null,
    val archived: Boolean = false,
)

/** Un celular con Freno Satélite emparejado con este Freno. */
@Serializable
data class Satellite(
    val id: String,
    /** Persona dueña del celular: sus compras leídas de avisos son de ella. */
    val personId: String,
    /** Clave secreta compartida (32 bytes en Base64). */
    val key: String,
    val pairedAt: String,
    val lastSyncAt: String? = null,
)

/** Un gasto registrado en Freno Satélite. */
@Serializable
data class SatelliteExpense(
    /** Id único en el satélite; en el Freno de Nilton queda como "satelliteId:id" para no repetir. */
    val id: String,
    val personId: String,
    val amount: Long,
    val merchant: String? = null,
    val note: String? = null,
    /** yyyy-MM-dd, Bogotá. */
    val date: String,
    /** "tarjeta" o "otro" (efectivo u otro medio). */
    val method: String,
    val cardLast4: String? = null,
    /** "aviso" (leído de una notificación del banco) o "manual". */
    val origin: String,
    val createdAt: String,
) {
    companion object {
        const val METHOD_CARD = "tarjeta"
        const val METHOD_OTHER = "otro"
        const val ORIGIN_NOTIFICATION = "aviso"
        const val ORIGIN_MANUAL = "manual"
    }
}

/** Nombre y id de una persona, como la ve el satélite. */
@Serializable
data class SatellitePerson(val id: String, val name: String)

/** Lo que lleva el código de emparejamiento (QR). */
@Serializable
data class PairingInfo(
    val satelliteId: String,
    val key: String,
    /** Persona dueña del celular satélite. */
    val personId: String,
    val persons: List<SatellitePerson>,
    /** Nombre de quien recibe los gastos ("Nilton"). */
    val ownerName: String,
)

/** Lo que manda el satélite en cada sincronización (o en el archivo). */
@Serializable
data class SatelliteBatch(
    val satelliteId: String,
    val expenses: List<SatelliteExpense>,
    val sentAt: String,
)

/** Respuesta del Freno de Nilton: qué recibió y la lista actual de personas a cargo. */
@Serializable
data class SatelliteAck(
    val received: List<String>,
    val persons: List<SatellitePerson>,
    val ownerName: String,
)

@Serializable
private data class ServerHello(val v: Int, val satelliteId: String, val nonce: String)

@Serializable
private data class ClientHello(val v: Int, val nonce: String)

class SatelliteException(message: String) : IOException(message)

object SatelliteCrypto {
    private val random = SecureRandom()
    private val b64 = Base64.getEncoder()
    private val unb64 = Base64.getDecoder()

    fun newKey(): String = b64.encodeToString(ByteArray(32).also(random::nextBytes))

    fun nonce(): ByteArray = ByteArray(16).also(random::nextBytes)

    fun keyBytes(key: String): ByteArray {
        val bytes = runCatching { unb64.decode(key) }.getOrNull()
        if (bytes == null || bytes.size != 32) throw SatelliteException("Clave de satélite inválida.")
        return bytes
    }

    fun encode(bytes: ByteArray): String = b64.encodeToString(bytes)
    fun decode(text: String): ByteArray = runCatching { unb64.decode(text) }.getOrElse { throw SatelliteException("Datos inválidos.") }

    /** Clave de una sola conexión: HMAC-SHA256(clave, etiqueta + nonce del satélite + nonce del cliente). */
    fun sessionKey(key: ByteArray, serverNonce: ByteArray, clientNonce: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        mac.update("freno-satelite-v1".toByteArray())
        mac.update(serverNonce)
        mac.update(clientNonce)
        return mac.doFinal()
    }

    /** Cifra y autentica: iv (12 bytes) + texto cifrado con etiqueta. [aad] liga el mensaje a su lugar. */
    fun seal(key: ByteArray, plain: ByteArray, aad: String): ByteArray {
        val iv = ByteArray(12).also(random::nextBytes)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        c.updateAAD(aad.toByteArray())
        return iv + c.doFinal(plain)
    }

    fun open(key: ByteArray, sealed: ByteArray, aad: String): ByteArray {
        if (sealed.size < 12 + 16) throw SatelliteException("Mensaje incompleto.")
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, sealed, 0, 12))
        c.updateAAD(aad.toByteArray())
        return try {
            c.doFinal(sealed, 12, sealed.size - 12)
        } catch (e: java.security.GeneralSecurityException) {
            throw SatelliteException("La clave no coincide: este satélite no está emparejado con este Freno.")
        }
    }
}

/** Código de emparejamiento: "FRENOSAT1:" + JSON en Base64 (cabe en un QR y se puede pegar como texto). */
object PairingCode {
    private const val PREFIX = "FRENOSAT1:"
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun encode(info: PairingInfo): String =
        PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(json.encodeToString(info).toByteArray())

    fun decode(text: String): PairingInfo {
        val t = text.trim()
        if (!t.startsWith(PREFIX)) throw SatelliteException("Ese no es un código de Freno.")
        val info = runCatching {
            json.decodeFromString<PairingInfo>(String(Base64.getUrlDecoder().decode(t.removePrefix(PREFIX))))
        }.getOrElse { throw SatelliteException("El código está incompleto. Vuelve a copiarlo o escanéalo.") }
        SatelliteCrypto.keyBytes(info.key)
        return info
    }
}

/**
 * Conversación por la red local, con mensajes de longitud fija (4 bytes) + contenido:
 *
 * 1. Satélite → Freno: hola {satelliteId, nonce}.
 * 2. Freno → Satélite: hola {nonce}. Los dos derivan la clave de esta conexión.
 * 3. Satélite → Freno: lote cifrado con los gastos pendientes.
 * 4. Freno → Satélite: recibo cifrado con los ids guardados y las personas a cargo.
 *
 * Sin la clave nadie puede leer el lote ni falsificar el recibo, y los nonces impiden repetir una
 * conversación grabada.
 */
object SatelliteProtocol {
    const val VERSION = 1
    /** Nombre del servicio en la red local (descubrimiento de Android, NSD). */
    const val SERVICE_TYPE = "_frenosat._tcp"
    /** Prefijo del nombre del servicio: "frenosat-<satelliteId>". */
    const val SERVICE_PREFIX = "frenosat-"
    private const val MAX_FRAME = 4 * 1024 * 1024
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private fun write(out: DataOutputStream, bytes: ByteArray) {
        out.writeInt(bytes.size)
        out.write(bytes)
        out.flush()
    }

    private fun read(input: DataInputStream): ByteArray {
        val size = input.readInt()
        if (size < 0 || size > MAX_FRAME) throw SatelliteException("Mensaje demasiado grande.")
        return ByteArray(size).also(input::readFully)
    }

    /**
     * Lado del satélite: atiende una conexión. [pending] da los gastos aún no confirmados. Devuelve el
     * recibo del Freno de Nilton (el satélite marca esos gastos como enviados).
     */
    fun serve(input: InputStream, output: OutputStream, satelliteId: String, key: String, pending: () -> List<SatelliteExpense>, now: () -> String): SatelliteAck {
        val inp = DataInputStream(input)
        val out = DataOutputStream(output)
        val k = SatelliteCrypto.keyBytes(key)
        val serverNonce = SatelliteCrypto.nonce()
        write(out, json.encodeToString(ServerHello(VERSION, satelliteId, SatelliteCrypto.encode(serverNonce))).toByteArray())
        val hello = runCatching { json.decodeFromString<ClientHello>(String(read(inp))) }
            .getOrElse { throw SatelliteException("Saludo inválido.") }
        if (hello.v != VERSION) throw SatelliteException("Versiones distintas de Freno. Actualiza las dos apps.")
        val sk = SatelliteCrypto.sessionKey(k, serverNonce, SatelliteCrypto.decode(hello.nonce))
        val batch = SatelliteBatch(satelliteId, pending(), now())
        write(out, SatelliteCrypto.seal(sk, json.encodeToString(batch).toByteArray(), "lote"))
        val ack = SatelliteCrypto.open(sk, read(inp), "recibo")
        return json.decodeFromString<SatelliteAck>(String(ack))
    }

    /**
     * Lado del Freno de Nilton: habla con un satélite. [keyFor] da la clave del satélite que saluda (o
     * null si no está emparejado). [store] guarda el lote y devuelve los ids que quedaron guardados
     * (nuevos o ya existentes); con eso se arma el recibo.
     */
    fun fetch(
        input: InputStream,
        output: OutputStream,
        keyFor: (satelliteId: String) -> String?,
        persons: List<SatellitePerson>,
        ownerName: String,
        store: (SatelliteBatch) -> List<String>,
    ): SatelliteBatch {
        val inp = DataInputStream(input)
        val out = DataOutputStream(output)
        val hello = runCatching { json.decodeFromString<ServerHello>(String(read(inp))) }
            .getOrElse { throw SatelliteException("Saludo inválido.") }
        if (hello.v != VERSION) throw SatelliteException("Versiones distintas de Freno. Actualiza las dos apps.")
        val key = keyFor(hello.satelliteId) ?: throw SatelliteException("Satélite no emparejado.")
        val clientNonce = SatelliteCrypto.nonce()
        write(out, json.encodeToString(ClientHello(VERSION, SatelliteCrypto.encode(clientNonce))).toByteArray())
        val sk = SatelliteCrypto.sessionKey(SatelliteCrypto.keyBytes(key), SatelliteCrypto.decode(hello.nonce), clientNonce)
        val batch = json.decodeFromString<SatelliteBatch>(String(SatelliteCrypto.open(sk, read(inp), "lote")))
        if (batch.satelliteId != hello.satelliteId) throw SatelliteException("Lote de otro satélite.")
        val received = store(batch)
        write(out, SatelliteCrypto.seal(sk, json.encodeToString(SatelliteAck(received, persons, ownerName)).toByteArray(), "recibo"))
        return batch
    }
}

/** Archivo para cuando no están en el mismo wifi: se comparte por WhatsApp y se abre con Freno. */
object SatelliteFile {
    private const val HEADER = "FRENOSAT-ARCHIVO-1"
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun encode(batch: SatelliteBatch, key: String): String {
        val sealed = SatelliteCrypto.seal(SatelliteCrypto.keyBytes(key), json.encodeToString(batch).toByteArray(), "archivo:${batch.satelliteId}")
        return "$HEADER\n${batch.satelliteId}\n${SatelliteCrypto.encode(sealed)}\n"
    }

    fun decode(text: String, keyFor: (satelliteId: String) -> String?): SatelliteBatch {
        val lines = text.trim().lines().map { it.trim() }
        if (lines.size < 3 || lines[0] != HEADER) throw SatelliteException("Ese archivo no es de Freno Satélite.")
        val id = lines[1]
        val key = keyFor(id) ?: throw SatelliteException("Ese archivo es de un satélite que no está emparejado con este Freno.")
        val plain = SatelliteCrypto.open(SatelliteCrypto.keyBytes(key), SatelliteCrypto.decode(lines[2]), "archivo:$id")
        val batch = json.decodeFromString<SatelliteBatch>(String(plain))
        if (batch.satelliteId != id) throw SatelliteException("Archivo alterado.")
        return batch
    }

    fun fileName(personName: String, date: String): String =
        "freno-satelite-${plain(personName).replace(Regex("[^a-z0-9]+"), "-").trim('-').ifEmpty { "persona" }}-$date.frenosat"
}

/** Cómo entra un gasto del satélite al Freno de Nilton. */
object SatelliteImport {
    fun remoteId(satelliteId: String, expenseId: String) = "$satelliteId:$expenseId"

    /**
     * Gasto confirmado para el Freno de Nilton: en la categoría de la persona, con su tarjeta si fue
     * con tarjeta (si no, efectivo), y el comercio como nota. Devuelve null si la persona no existe
     * (se usa la dueña del satélite) o si el valor no es válido.
     */
    fun toExpense(
        e: SatelliteExpense,
        satellite: Satellite,
        persons: Map<String, Person>,
        activeCardIds: Set<String>,
        newId: String,
        createdAt: String,
    ): Expense? {
        if (e.amount <= 0) return null
        val person = persons[e.personId] ?: persons[satellite.personId] ?: return null
        val card = person.debtId?.takeIf { e.method == SatelliteExpense.METHOD_CARD && it in activeCardIds }
        return Expense(
            id = newId,
            amount = e.amount,
            categoryId = person.categoryId,
            method = if (card != null) PaymentMethod.Tarjeta(card, installments = 1) else PaymentMethod.Efectivo,
            note = listOfNotNull(e.merchant?.trim()?.ifEmpty { null }, e.note?.trim()?.ifEmpty { null }).joinToString(" · ").ifEmpty { null },
            date = e.date,
            status = ExpenseStatus.CONFIRMADO,
            createdAt = createdAt,
            personId = person.id,
            remoteId = remoteId(satellite.id, e.id),
        )
    }

    /** true si un aviso que le llegó a Nilton es de la tarjeta de una persona a cargo (llega por su satélite). */
    fun belongsToPerson(cardLast4: String?, persons: List<Person>): Person? =
        cardLast4?.let { l4 -> persons.firstOrNull { !it.archived && it.cardLast4 == l4 } }

    /** Total del mes de una persona ([monthPrefix] = "yyyy-MM"), solo gastos confirmados. */
    fun monthTotal(personId: String, expenses: List<Expense>, monthPrefix: String): Long =
        expenses.filter { it.personId == personId && it.status == ExpenseStatus.CONFIRMADO && it.date.startsWith(monthPrefix) }
            .sumOf { it.amount }
}
