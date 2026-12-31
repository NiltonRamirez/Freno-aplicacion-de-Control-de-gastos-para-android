package co.freno.core

import java.text.Normalizer

// Captura de gastos desde las notificaciones de bancos y billeteras.
// Todo pasa en el teléfono: Freno lee el aviso, arma un BORRADOR y no registra nada hasta que
// el usuario lo aprueba. Aquí vive la parte sin Android (lectura de textos, fuentes, duplicados y
// sugerencias), para poder probarla con JUnit.

/** Lo que interesa de una notificación de otra app. */
data class IncomingNotification(
    val packageName: String,
    val title: String?,
    val text: String,
    /** Hora del aviso en milisegundos (System.currentTimeMillis). */
    val postedAtMillis: Long,
)

/**
 * Qué describe el aviso. COMPRA y TRANSFERENCIA son salidas de plata (posibles gastos). INGRESO es
 * plata que te llegó: no es gasto, pero sirve para reconocer movimientos entre tus propias cuentas
 * (por ejemplo, de BBVA a Nequi), que tampoco son gasto.
 */
enum class CaptureKind { COMPRA, TRANSFERENCIA, INGRESO }

/** Lo que se pudo leer del texto de un aviso. */
data class ParsedCapture(
    val amount: Long,
    val merchant: String?,
    /** Últimos 4 dígitos de la tarjeta o cuenta, si el aviso los trae. */
    val cardLast4: String?,
    val kind: CaptureKind,
)

/** Lee montos en pesos tal como los escriben los bancos: "$45.900", "$ 45.900,00", "COP 45,900.00". */
object CopAmount {
    private val withSymbol = Regex("""(?:\$|COP|cop)\s?([0-9][0-9.,]*[0-9]|[0-9])""")
    private val withSuffix = Regex("""\b([0-9][0-9.,]*[0-9]|[0-9])\s?(?:COP|cop|pesos)\b""")

    /** Convierte "45.900", "45.900,00", "45,900.00" o "45900" a pesos enteros (sin centavos). */
    fun parseNumber(raw: String): Long? {
        var s = raw.trim().trimEnd('.', ',')
        if (s.isEmpty() || !s[0].isDigit()) return null
        val lastDot = s.lastIndexOf('.')
        val lastComma = s.lastIndexOf(',')
        val lastSep = maxOf(lastDot, lastComma)
        if (lastSep >= 0) {
            val decimals = s.length - lastSep - 1
            val sep = s[lastSep]
            val onlyOneOfThisSep = s.count { it == sep } == 1
            // Separador decimal: el último, con 1 o 2 dígitos después (los miles siempre llevan 3).
            if (decimals in 1..2 && onlyOneOfThisSep) s = s.substring(0, lastSep)
        }
        val digits = s.filter { it.isDigit() }
        if (digits.isEmpty() || digits.length > 12) return null
        return digits.toLong()
    }

    /** Todos los montos del texto, en el orden en que aparecen, con su posición. */
    fun findAll(text: String): List<Pair<Int, Long>> {
        val found = (withSymbol.findAll(text) + withSuffix.findAll(text))
            .mapNotNull { m -> parseNumber(m.groupValues[1])?.let { m.range.first to it } }
            .filter { it.second > 0 }
            .sortedBy { it.first }
            .toList()
        return found.distinctBy { it.second to it.first / 4 }
    }

    /** El primer monto del texto, o null si no hay ninguno. */
    fun first(text: String): Long? = findAll(text).firstOrNull()?.second
}

/** Minúsculas y sin tildes, para comparar palabras clave. */
internal fun plain(s: String): String =
    Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").lowercase()

/**
 * Lector genérico: sirve de respaldo para cualquier banco. Exige una palabra de gasto (compra,
 * pagaste, enviaste…) y un monto, y descarta avisos que no son salidas de plata (códigos, compras
 * rechazadas, plata recibida, retiros en cajero, pagos a tus propias tarjetas y publicidad).
 */
object GenericParser {
    private val ignoreWords = listOf(
        "tu codigo", "codigo de verificacion", "codigo de seguridad", "codigo es", "es tu codigo", "clave dinamica",
        "tu clave", "otp", "contrasena", "token",
        "rechaz", "declin", "no fue aprobad", "no aprobad", "fallid", "no exitos", "no se pudo",
        "recibimos", "abono", "abonamos", "reembolso", "devolucion", "reversion", "reverso", "te devolv",
        "retiro", "retiraste", "cajero",
        // Pagos a tus propias tarjetas o créditos: se registran aparte, en Tarjetas.
        "pago de tu tarjeta", "pago a tu tarjeta", "pagaste tu tarjeta", "pago de tarjeta", "pago tarjeta",
        "pago a tu credito", "pago de tu credito", "pagaste tu credito",
        // Publicidad y recordatorios.
        "oferta", "promo", "descuento", "aprovecha", "gana ", "participa", "recuerda", "vence", "fecha limite",
        "pago minimo", "extracto", "cupo disponible",
    )
    /** Plata que te llegó (de otra persona o de otra cuenta tuya). */
    private val incomingWords = listOf(
        "recibiste", "te envio", "te enviaron", "te llego", "te llegaron", "te consignaron", "consignacion recibida",
        "deposito recibido", "transferencia recibida",
    )
    private val transferWords = listOf(
        "enviaste", "transferiste", "transferencia", "envio de dinero", "envio de plata", "envio con llave",
        "envio por", "pagaste a",
    )
    private val purchaseWords = listOf(
        "compra", "compraste", "pagaste", "pago en", "pago por", "pago a ", "debito", "debitamos", "cargo", "cobro",
        "transaccion", "usaste tu", "utilizaste",
    )

    private val cardPatterns = listOf(
        Regex("""\*\s?(\d{4})\b"""),
        Regex("""(?i)termina(?:da|cion)?\s+en\s+(\d{4})\b"""),
        Regex("""(?i)terminaci[oó]n\s+(\d{4})\b"""),
        Regex("""(?i)\b(?:T\.?\s?Cred|T\.?\s?Deb|TC|TD)\.?\s*\*?\s*(\d{4})\b"""),
        Regex("""(?i)\bfinal(?:izada)?\s+(?:en\s+)?(\d{4})\b"""),
        Regex("""(?i)\b(?:tarjeta|cuenta)\s+(?:No\.?\s*)?[xX*.]{2,}\s?(\d{4})\b"""),
    )

    // Comercio: lo que sigue a " en " (compras) o a " a " (envíos) hasta la siguiente pista.
    private const val STOP =
        """(?=\s+(?:con|el|la|por|a\s+las|desde|hoy|fecha|hora|tu|su|T\.?\s?Cred|T\.?\s?Deb|TC|TD)\b|\s+\d{1,2}[/:-]\d{1,2}|\s*[.,;:\n(]|\s+\$|$)"""
    private val merchantAfterEn = Regex("""(?i)\ben\s+(.{2,60}?)$STOP""")
    private val merchantAfterA = Regex("""(?i)\b(?:a|para)\s+(.{2,60}?)$STOP""")
    private val badMerchantStarts = listOf("tu ", "su ", "la cuenta", "el cajero", "linea", "la app", "nuestra", "www", "http")

    /** true si el aviso no es una salida de plata (código, rechazo, plata recibida, retiro, publicidad…). */
    fun isIgnored(text: String): Boolean = plain(text).let { p -> ignoreWords.any { it in p } }

    /** Tipo de gasto según sus palabras, o null si no habla de un gasto. */
    fun kindOf(text: String): CaptureKind? = plain(text).let { p ->
        when {
            incomingWords.any { it in p } -> CaptureKind.INGRESO
            transferWords.any { it in p } -> CaptureKind.TRANSFERENCIA
            purchaseWords.any { it in p } -> CaptureKind.COMPRA
            else -> null
        }
    }

    fun parse(text: String): ParsedCapture? {
        if (isIgnored(text)) return null
        val kind = kindOf(text) ?: return null
        val amount = CopAmount.first(text) ?: return null
        return ParsedCapture(amount, merchant(text, kind), cardLast4(text), kind)
    }

    fun cardLast4(text: String): String? =
        cardPatterns.firstNotNullOfOrNull { it.find(text)?.groupValues?.get(1) }

    fun merchant(text: String, kind: CaptureKind): String? {
        if (kind == CaptureKind.INGRESO) return null
        val regexes = if (kind == CaptureKind.TRANSFERENCIA) listOf(merchantAfterA, merchantAfterEn) else listOf(merchantAfterEn)
        for (r in regexes) {
            for (m in r.findAll(text)) {
                val candidate = m.groupValues[1].trim().trim('*', '-', ' ')
                val c = plain(candidate)
                if (candidate.length < 2) continue
                if (badMerchantStarts.any { c.startsWith(it) }) continue
                if (candidate.first() == '$' || candidate.all { it.isDigit() || it == '.' || it == ',' }) continue
                return candidate.take(40)
            }
        }
        return null
    }
}

/**
 * Un banco o billetera que Freno sabe leer. [packages] son prefijos del nombre del paquete de su
 * app; [keywords] identifican al banco en un SMS (los SMS llegan por la app de mensajes).
 * [patterns] son lectores propios del banco (con grupos amount, merchant y card), que se prueban
 * antes del lector genérico.
 */
data class CaptureSource(
    val id: String,
    val name: String,
    val packages: List<String>,
    val keywords: List<String>,
    val patterns: List<Regex> = emptyList(),
) {
    fun parse(text: String): ParsedCapture? {
        // Los lectores propios también respetan los descartes (códigos, rechazos, plata recibida…).
        if (GenericParser.isIgnored(text)) return null
        for (r in patterns) {
            val m = r.find(text) ?: continue
            val amount = m.groups["amount"]?.value?.let(CopAmount::parseNumber) ?: continue
            val kind = GenericParser.kindOf(text) ?: CaptureKind.COMPRA
            return ParsedCapture(
                amount = amount,
                merchant = runCatching { m.groups["merchant"]?.value?.trim() }.getOrNull()?.takeIf { it.isNotEmpty() }
                    ?: GenericParser.merchant(text, kind),
                cardLast4 = runCatching { m.groups["card"]?.value }.getOrNull() ?: GenericParser.cardLast4(text),
                kind = kind,
            )
        }
        return GenericParser.parse(text)
    }
}

object CaptureSources {
    /** Apps de mensajes de texto: ahí llegan los SMS de los bancos. */
    val smsPackages = listOf(
        "com.samsung.android.messaging",
        "com.google.android.apps.messaging",
        "com.android.mms",
        "com.android.messaging",
    )

    const val SMS_OTROS = "sms-otros"
    const val OTRAS_APPS = "otras-apps"

    /**
     * Bancos y billeteras conocidos. Los nombres de paquete son prefijos: si una app usa otro, el
     * aviso cae en "Otras apps" (si está activa) y se corrige aquí.
     */
    val known = listOf(
        CaptureSource(
            "bbva", "BBVA", listOf("co.com.bbva"), listOf("bbva"),
            patterns = listOf(
                // "Tu envío con llave fue exitoso. 2026/12/13 18:02 NOMBRE recibió el valor de $ 50.000,00 que enviaste a su llave…"
                Regex("""(?<merchant>\p{L}[^.$]*?)\s+recibi[oó]\s+el\s+valor\s+de\s+\$\s?(?<amount>[\d.,]+)"""),
            ),
        ),
        CaptureSource("nequi", "Nequi", listOf("com.nequi"), listOf("nequi")),
        CaptureSource("nu", "Nu", listOf("com.nu.production", "com.nu."), listOf("nu colombia", "nubank", "tarjeta nu", "cuenta nu")),
        CaptureSource("bancolombia", "Bancolombia", listOf("com.todo1.mobile", "com.bancolombia"), listOf("bancolombia")),
        CaptureSource("davivienda", "Davivienda", listOf("com.davivienda.daviviendaapp"), listOf("davivienda")),
        CaptureSource("daviplata", "Daviplata", listOf("com.davivienda.daviplataapp"), listOf("daviplata")),
        CaptureSource("bogota", "Banco de Bogotá", listOf("com.bancodebogota"), listOf("banco de bogota", "bancodebogota")),
        CaptureSource("falabella", "Banco Falabella", listOf("co.com.bancofalabella", "com.bancofalabella"), listOf("falabella", "cmr")),
        CaptureSource("colpatria", "Scotiabank Colpatria", listOf("com.colpatria", "com.scotiabank"), listOf("colpatria", "scotiabank")),
        CaptureSource("avvillas", "AV Villas", listOf("com.avvillas"), listOf("av villas", "avvillas")),
        CaptureSource("occidente", "Banco de Occidente", listOf("com.bancodeoccidente", "co.com.bancodeoccidente"), listOf("banco de occidente", "bancodeoccidente")),
        CaptureSource("itau", "Itaú", listOf("com.itau", "co.com.itau"), listOf("itau")),
        CaptureSource("lulo", "Lulo Bank", listOf("com.lulobank"), listOf("lulo bank", "lulobank")),
        CaptureSource("wallet", "Google Wallet / Samsung Wallet", listOf("com.google.android.apps.walletnfcrel", "com.samsung.android.spay"), emptyList()),
    )

    private val smsOtros = CaptureSource(SMS_OTROS, "Otros SMS con montos", emptyList(), emptyList())
    private val otras = CaptureSource(OTRAS_APPS, "Otras apps", emptyList(), emptyList())

    /** Todas las fuentes que se muestran en Ajustes, en orden. */
    val all: List<CaptureSource> = known + smsOtros + otras

    fun byId(id: String): CaptureSource? = all.firstOrNull { it.id == id }

    /** Cuenta de Freno de cada fuente: de ahí sale la plata de una compra con débito. */
    val accountBySource = mapOf("bbva" to Seed.MAIN_ACCOUNT_ID, "nequi" to "nequi", "nu" to "nu")

    /**
     * Id para una cuenta nueva llamada como un banco con lector propio ("Nequi", "Nu"), para que sus
     * avisos se registren en ella. Null si no es uno de esos o si esa cuenta ya existe.
     */
    fun accountIdFor(name: String, existing: Set<String>): String? =
        known.firstOrNull { it.name.equals(name.trim(), ignoreCase = true) }?.let { accountBySource[it.id] }?.takeIf { it !in existing }

    /**
     * Fuentes activas por defecto la primera vez. Solo leen avisos si se da "Acceso a notificaciones".
     * Las tarjetas se distinguen por sus 4 últimos dígitos (ver [CaptureRules.method]).
     */
    val enabledByDefault = setOf("bbva", "nequi", "nu")

    /**
     * A qué fuente pertenece un aviso. Primero por la app que lo muestra; los SMS, por el nombre
     * del banco en el remitente o en el texto. Devuelve null para la propia app y para avisos sin
     * texto; "Otras apps" para cualquier otra app.
     */
    fun identify(n: IncomingNotification): CaptureSource? {
        if (n.packageName.startsWith("co.freno.")) return null
        known.firstOrNull { s -> s.packages.any { n.packageName.startsWith(it) } }?.let { return it }
        if (n.packageName in smsPackages) {
            val p = " " + plain(listOfNotNull(n.title, n.text).joinToString(" ")).replace(Regex("[^a-z0-9]+"), " ") + " "
            return known.firstOrNull { s -> s.keywords.any { k -> p.contains(k) } }
                ?: if (p.contains(" nu ")) byId("nu") else smsOtros
        }
        return otras
    }
}

/** Cómo quiere el usuario tratar cada fuente. */
data class CaptureSourceConfig(
    val sourceId: String,
    val enabled: Boolean,
    /** Método con que se registran sus compras cuando el aviso no trae una tarjeta conocida. */
    val defaultMethod: PaymentMethod? = null,
)

/**
 * PENDIENTE espera decisión. TRASPASO = envío entre tus propias cuentas (no es gasto ni ingreso;
 * Freno lo reconoce solo). INGRESO = plata que llegó y se guardó sin preguntar (versiones de prueba
 * anteriores); hoy las llegadas son borradores PENDIENTE de tipo [CaptureKind.INGRESO].
 */
enum class DraftStatus { PENDIENTE, APROBADO, RECHAZADO, TRASPASO, INGRESO }

/** Un gasto leído de un aviso, esperando que el usuario lo apruebe, lo corrija o lo rechace. */
data class ExpenseDraft(
    val id: String,
    val sourceId: String,
    val amount: Long,
    val merchant: String?,
    val cardLast4: String?,
    val kind: CaptureKind,
    val method: PaymentMethod,
    /** Categoría sugerida; null si Freno no sabe cuál. Sin categoría no se puede aprobar desde el aviso. */
    val categoryId: String?,
    /** Fecha del gasto (yyyy-MM-dd, Bogotá). */
    val date: String,
    val postedAtMillis: Long,
    /** Texto original del aviso, para revisarlo. Solo vive en el teléfono. */
    val rawText: String,
    val status: DraftStatus = DraftStatus.PENDIENTE,
    val expenseId: String? = null,
    /**
     * Nota que escribes al revisar el borrador ("almuerzo con el equipo"). No se guarda en el
     * borrador: pasa directo a la nota del gasto o ingreso al aprobarlo.
     */
    val userNote: String? = null,
) {
    /** Nota del gasto al aprobarlo: tu nota (si escribiste una), comercio y fuente. */
    fun note(sourceName: String): String =
        listOfNotNull(userNote?.trim()?.ifEmpty { null }, merchant, sourceName).joinToString(" · ")
}

/** Reglas para pasar de un aviso leído a un borrador. */
object CaptureRules {
    /** Ventana en que dos avisos del mismo gasto (por ejemplo, la app y el SMS) se toman como uno solo. */
    const val DUPLICATE_WINDOW_MILLIS = 10 * 60 * 1000L

    /**
     * true si [candidate] repite un borrador reciente: mismo monto y hora cercana, y no se
     * contradicen ni la tarjeta ni el comercio (cuando ambos los traen).
     */
    fun isDuplicate(candidate: ParsedCapture, postedAtMillis: Long, recent: List<ExpenseDraft>): Boolean =
        recent.any { d ->
            d.amount == candidate.amount && d.kind == candidate.kind &&
                kotlin.math.abs(d.postedAtMillis - postedAtMillis) <= DUPLICATE_WINDOW_MILLIS &&
                (d.cardLast4 == null || candidate.cardLast4 == null || d.cardLast4 == candidate.cardLast4) &&
                (d.merchant == null || candidate.merchant == null || merchantKey(d.merchant) == merchantKey(candidate.merchant))
        }

    /**
     * Con qué se pagó: si los 4 dígitos están asociados a una tarjeta vigente, esa tarjeta;
     * si no, lo que la fuente tenga configurado; si nada, débito.
     */
    fun method(
        cardLast4: String?,
        sourceDefault: PaymentMethod?,
        cardLinks: Map<String, String>,
        activeCardIds: Set<String>,
    ): PaymentMethod {
        val linked = cardLast4?.let { cardLinks[it] }?.takeIf { it in activeCardIds }
        if (linked != null) return PaymentMethod.Tarjeta(linked, installments = 1)
        return when (sourceDefault) {
            is PaymentMethod.Tarjeta -> if (sourceDefault.debtId in activeCardIds) sourceDefault else PaymentMethod.Debito
            null -> PaymentMethod.Debito
            else -> sourceDefault
        }
    }

    /**
     * Un envío y una entrada del mismo valor, en fuentes distintas y con pocos minutos de diferencia,
     * son plata que pasó de una cuenta tuya a otra (por ejemplo, de BBVA a Nequi): no es gasto.
     * Devuelve el registro de la otra mitad, o null si no hay.
     */
    fun ownTransferPartner(
        kind: CaptureKind,
        amount: Long,
        sourceId: String,
        postedAtMillis: Long,
        recent: List<ExpenseDraft>,
    ): ExpenseDraft? {
        val partnerKind = when (kind) {
            CaptureKind.INGRESO -> CaptureKind.TRANSFERENCIA
            CaptureKind.TRANSFERENCIA -> CaptureKind.INGRESO
            CaptureKind.COMPRA -> return null
        }
        val partnerStatus = if (partnerKind == CaptureKind.INGRESO) setOf(DraftStatus.INGRESO, DraftStatus.PENDIENTE) else setOf(DraftStatus.PENDIENTE)
        return recent
            .filter {
                it.kind == partnerKind && it.status in partnerStatus && it.amount == amount && it.sourceId != sourceId &&
                    kotlin.math.abs(it.postedAtMillis - postedAtMillis) <= DUPLICATE_WINDOW_MILLIS
            }
            .minByOrNull { kotlin.math.abs(it.postedAtMillis - postedAtMillis) }
    }

    /** Prefijo de [ExpenseDraft.categoryId] en un ingreso que es el salario: "recurrente:<id>:<yyyy-MM>". */
    const val RECURRING_PREFIX = "recurrente:"

    /** Días antes o después del día de pago en que una llegada a la cuenta del salario se toma como el salario. */
    const val SALARY_WINDOW_DAYS = 3L

    /**
     * Si una llegada de plata es el salario (u otro ingreso fijo): llega a su cuenta, cerca del día de
     * pago (hasta [SALARY_WINDOW_DAYS] antes o después), es al menos la mitad del valor base y ese mes
     * aún no se ha registrado. Devuelve el ingreso fijo y el mes al que corresponde.
     */
    fun salaryFor(
        date: java.time.LocalDate,
        accountId: String?,
        amount: Long,
        recurring: List<RecurringIncome>,
        registeredSourceIds: Set<String>,
    ): Pair<RecurringIncome, java.time.YearMonth>? {
        accountId ?: return null
        for (r in recurring) {
            if (r.toAccountId != accountId || amount * 2 < r.baseAmount) continue
            val here = java.time.YearMonth.from(date)
            for (month in listOf(here, here.plusMonths(1), here.minusMonths(1))) {
                val payday = LedgerSync.recurringDate(r, month)
                val days = kotlin.math.abs(java.time.temporal.ChronoUnit.DAYS.between(payday, date))
                if (days <= SALARY_WINDOW_DAYS && LedgerSync.recurringSourceId(r, month) !in registeredSourceIds) return r to month
            }
        }
        return null
    }

    fun recurringMarker(r: RecurringIncome, month: java.time.YearMonth) = "$RECURRING_PREFIX${r.id}:$month"

    /** Lee "recurrente:<id>:<yyyy-MM>" de vuelta. */
    fun parseRecurringMarker(categoryId: String?): Pair<String, java.time.YearMonth>? {
        if (categoryId == null || !categoryId.startsWith(RECURRING_PREFIX)) return null
        val rest = categoryId.removePrefix(RECURRING_PREFIX)
        val id = rest.substringBeforeLast(':')
        val month = runCatching { java.time.YearMonth.parse(rest.substringAfterLast(':')) }.getOrNull() ?: return null
        return id to month
    }

    /** Llave para recordar comercios: "EXITO CALLE 80 #123" y "Éxito Calle 80" quedan iguales. */
    fun merchantKey(merchant: String): String =
        plain(merchant).replace(Regex("[^a-z ]"), " ").trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
            .take(2).joinToString(" ")

    private val keywordCategories: List<Pair<String, List<String>>> = listOf(
        "transporte" to listOf(
            "uber", "didi", "cabify", "indrive", "picap", "transmilenio", "tullave", "sitp", "metro de",
            "terpel", "primax", "biomax", "esso", "mobil", "texaco", "zeuss", "peaje", "parqueadero", "gasolin", "eds ",
        ),
        "comida" to listOf(
            "exito", "carulla", "d1", "ara ", "jumbo", "olimpica", "metro ", "makro", "pricesmart", "isimo", "surtimax",
            "colsubsidio", "mercado", "supermercado", "fruver", "carniceria", "panaderia", "restaurante", "rappi", "ifood",
            "domicilio", "frisby", "kfc", "mcdonald", "burger", "corral", "crepes", "presto", "subway", "dominos", "pizza",
        ),
        "hormiga" to listOf("oxxo", "juan valdez", "tostao", "starbucks", "dollarcity", "justo y bueno", "cafe", "drogueria", "farmatodo"),
        "gustos" to listOf("netflix", "spotify", "amazon", "mercadolibre", "mercado libre", "steam", "playstation", "cine", "cinemark", "cinecolombia", "falabella", "zara", "adidas", "nike"),
    )

    /**
     * Categoría sugerida para un comercio: primero la que el usuario eligió antes para ese comercio;
     * si no, una por palabras clave conocidas. Solo devuelve categorías vigentes.
     */
    fun suggestCategory(merchant: String?, learned: Map<String, String>, activeCategoryIds: Set<String>): String? {
        merchant ?: return null
        learned[merchantKey(merchant)]?.takeIf { it in activeCategoryIds }?.let { return it }
        val p = " " + plain(merchant) + " "
        return keywordCategories.firstOrNull { (id, words) -> id in activeCategoryIds && words.any { w -> p.contains(if (w.length <= 3) " $w" else w) } }?.first
    }
}
