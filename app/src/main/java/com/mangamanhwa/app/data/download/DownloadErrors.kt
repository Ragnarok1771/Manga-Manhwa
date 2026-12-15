package com.mangamanhwa.app.data.download

import java.io.IOException

/**
 * Por qué no se pudo completar una descarga (M2 §4). Solo se dice «imágenes no disponibles» cuando la
 * fuente contestó de verdad que no las tiene (HTTP 404/410): el resto de los fallos se distinguen.
 */
enum class DownloadErrorKind(
    /** Nombre corto (Descargas, diagnóstico). */
    val label: String,
    /** Frase para el aviso y el detalle. */
    val reason: String,
) {
    UNAVAILABLE("Imágenes no disponibles", "Una o varias imágenes no están disponibles en la fuente"),
    CHAPTER_GONE("Capítulo no disponible", "La fuente ya no tiene este capítulo o no da sus páginas"),
    CONNECTION("Error de conexión", "Se perdió la conexión con la fuente"),
    TIMEOUT("Tiempo de espera agotado", "La fuente tardó demasiado en responder"),
    SERVER("Error del servidor", "La web de la fuente tiene un error o está caída"),
    RESTRICTED("Restricción del proveedor", "La fuente no deja descargar ahora mismo (protección o límite de peticiones)"),
    SPACE("Espacio insuficiente", "No queda espacio suficiente en el móvil"),
    INVALID_FILE("Archivo inválido", "La fuente envió algo que no es una imagen"),
    STORAGE("Error de almacenamiento", "No se pudo guardar el capítulo en el móvil"),
    UNKNOWN("Error desconocido", "No se pudo descargar"),
    ;

    companion object {
        fun of(name: String?): DownloadErrorKind? = entries.firstOrNull { it.name == name }
    }
}

/**
 * Un capítulo que no se pudo completar. [pages]: las páginas (desde 1) que faltan, si el fallo es de
 * imágenes concretas; [total]: cuántas tiene el capítulo; [httpCode]: el código de la fuente, si lo dio.
 */
class DownloadFailure(
    val kind: DownloadErrorKind,
    val httpCode: Int? = null,
    val pages: List<Int> = emptyList(),
    val total: Int = 0,
    cause: Throwable? = null,
    /** Qué le pasaba a una imagen no válida («La imagen llegó cortada (incompleta).»), si se sabe. */
    detail: String? = null,
) : IOException(DownloadErrors.message(kind, httpCode, pages, total) + (detail?.let { " $it" } ?: ""), cause)

/**
 * Lo que llegó como imagen no lo es o no está entero (complemento de M2 §3): una página web, un JSON de
 * error, nada, algo cortado o dañado. [reason] lo dice ([ImageCheck]).
 */
class InvalidImage(val reason: String) : IOException(reason)

/** Clasificación de los fallos, textos y reintentos automáticos de las descargas. */
object DownloadErrors {
    private val HTTP_CODE = Regex("""(?i)\b(?:HTTP(?: error)?|error|code)\s*:?\s*(\d{3})\b""")

    /** El código HTTP de un error (en su mensaje o en el de sus causas), si lo tiene. */
    fun httpCode(e: Throwable?): Int? = generateSequence(e) { it.cause }.take(10)
        .firstNotNullOfOrNull { t -> HTTP_CODE.find(t.message.orEmpty())?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it in 400..599 } }

    /** Qué clase de fallo es [e] al pedir una página o la lista de páginas. */
    fun classify(e: Throwable?): DownloadErrorKind {
        if (e is DownloadFailure) return e.kind
        val chain = generateSequence(e) { it.cause }.take(10).toList()
        val code = httpCode(e)
        return when {
            e == null -> DownloadErrorKind.UNKNOWN
            chain.any { it is InvalidImage } -> DownloadErrorKind.INVALID_FILE
            chain.any { it is java.net.SocketTimeoutException || it is java.io.InterruptedIOException } -> DownloadErrorKind.TIMEOUT
            code == 404 || code == 410 -> DownloadErrorKind.UNAVAILABLE
            code == 401 || code == 403 || code == 429 || code == 503 -> DownloadErrorKind.RESTRICTED
            code != null && code >= 500 -> DownloadErrorKind.SERVER
            chain.any {
                it is java.net.UnknownHostException || it is java.net.ConnectException || it is java.net.SocketException ||
                    it is javax.net.ssl.SSLException || it is java.net.NoRouteToHostException
            } -> DownloadErrorKind.CONNECTION
            chain.any { it.message?.contains(com.mangamanhwa.app.ui.reader.PageErrors.NOT_IMAGE_MESSAGE) == true || it.message?.contains(EMPTY_PAGE) == true } ->
                DownloadErrorKind.INVALID_FILE
            code != null -> DownloadErrorKind.SERVER
            else -> DownloadErrorKind.UNKNOWN
        }
    }

    /**
     * El fallo de una página afecta solo a esa imagen (las demás se siguen bajando, para saber cuáles
     * faltan): la fuente dice que no la tiene, o envía algo que no es una imagen. Los demás (conexión,
     * protección, servidor...) paran el capítulo: no se insiste con la fuente.
     */
    fun pageOnly(kind: DownloadErrorKind): Boolean = kind == DownloadErrorKind.UNAVAILABLE || kind == DownloadErrorKind.INVALID_FILE

    /** «Faltan 6 imágenes en la fuente (páginas 25, 26, 27, 29, 30 y 32 de 48; HTTP 404).» */
    fun message(kind: DownloadErrorKind, httpCode: Int?, pages: List<Int>, total: Int): String {
        val http = httpCode?.let { "HTTP $it" }
        if (pages.isNotEmpty() && pageOnly(kind)) {
            val single = pages.size == 1
            val what = when {
                kind == DownloadErrorKind.UNAVAILABLE && single -> "1 imagen no está disponible en la fuente"
                kind == DownloadErrorKind.UNAVAILABLE -> "${pages.size} imágenes no están disponibles en la fuente"
                single -> "1 imagen no es válida"
                else -> "${pages.size} imágenes no son válidas"
            }
            val which = (if (single) "página " else "páginas ") + pageList(pages) + if (total > 0) " de $total" else ""
            return "$what ($which${http?.let { "; $it" } ?: ""})."
        }
        return kind.reason + (http?.let { " ($it)" } ?: "") + "."
    }

    /** «25, 26, 27, 29, 30 y 32» (como mucho 12; luego «y N más»). */
    fun pageList(pages: List<Int>): String {
        val shown = pages.take(12)
        val rest = pages.size - shown.size
        val text = if (shown.size == 1) "${shown[0]}" else shown.dropLast(1).joinToString(", ") + if (rest > 0) ", ${shown.last()}" else " y ${shown.last()}"
        return if (rest > 0) "$text y $rest más" else text
    }

    /** Páginas guardadas como texto («25,26,27»). */
    fun encodePages(pages: List<Int>): String? = pages.takeIf { it.isNotEmpty() }?.joinToString(",")

    fun decodePages(text: String?): List<Int> = text.orEmpty().split(',').mapNotNull { it.trim().toIntOrNull() }

    // ---- Reintentos automáticos (M2 §5) ----

    /**
     * Esperas entre los reintentos automáticos de una descarga automática que falló, según el motivo:
     * espaciadas y acotadas (una imagen que falta se reintenta, como mucho, 5 veces en dos días). Sin
     * reintentos automáticos para lo que no se arregla solo esperando.
     */
    fun retryDelays(kind: DownloadErrorKind): List<Long> = when (kind) {
        DownloadErrorKind.UNAVAILABLE, DownloadErrorKind.CHAPTER_GONE, DownloadErrorKind.INVALID_FILE ->
            listOf(1 * HOUR, 3 * HOUR, 6 * HOUR, 12 * HOUR, 24 * HOUR)
        DownloadErrorKind.RESTRICTED -> listOf(2 * HOUR, 6 * HOUR, 24 * HOUR)
        DownloadErrorKind.SERVER, DownloadErrorKind.TIMEOUT, DownloadErrorKind.CONNECTION, DownloadErrorKind.UNKNOWN ->
            listOf(30 * MINUTE, 2 * HOUR, 6 * HOUR, 24 * HOUR)
        DownloadErrorKind.STORAGE -> listOf(6 * HOUR, 24 * HOUR)
        // Sin espacio no es un fallo: la descarga queda en pausa y sigue al liberar sitio.
        DownloadErrorKind.SPACE -> emptyList()
    }

    /** Cuándo toca el siguiente reintento automático tras [attemptsDone] reintentos, o null si ya no hay más. */
    fun nextRetryAt(kind: DownloadErrorKind, attemptsDone: Int, now: Long): Long? =
        retryDelays(kind).getOrNull(attemptsDone)?.let { now + it }

    /** «hoy a las 18:40», «mañana a las 09:05» o «el 17/12 a las 10:00» (hora del móvil). */
    fun whenText(at: Long, now: Long = System.currentTimeMillis(), zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): String {
        val time = java.time.Instant.ofEpochMilli(at).atZone(zone)
        val today = java.time.Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val hour = "%02d:%02d".format(time.hour, time.minute)
        return when (time.toLocalDate()) {
            today -> "hoy a las $hour"
            today.plusDays(1) -> "mañana a las $hour"
            else -> "el ${time.dayOfMonth}/${time.monthValue} a las $hour"
        }
    }

    /** «Capítulo 191» (o su título, si no tiene número). */
    fun chapterLabel(row: DownloadEntity): String =
        row.chapterNumber?.takeIf { it.isNotBlank() }?.let { "Capítulo $it" } ?: row.chapterTitle?.takeIf { it.isNotBlank() } ?: "Capítulo sin número"

    /**
     * Qué pasará con un capítulo que falló: «Se volverá a intentar sola hoy a las 18:40 (reintento 2 de 5).»,
     * «Ya no se reintentará sola (se hicieron los 5 reintentos).» o null si nunca se reintenta sola (manual).
     */
    fun retryText(row: DownloadEntity, now: Long = System.currentTimeMillis()): String? {
        if (isLegacyFailure(row)) return if (row.auto) LEGACY_AUTO else null
        val kind = row.failureKind ?: return null
        val planned = retryDelays(kind).size
        row.nextRetryAt?.let { return "Se volverá a intentar sola ${whenText(it, now)} (reintento ${row.retries + 1} de $planned)." }
        return if (row.auto && row.retries > 0) "Ya no se reintentará sola (se hicieron los ${row.retries} reintentos)." else null
    }

    /**
     * Falló con una versión anterior a M2 (sin motivo ni fecha del intento guardados): no tiene reintentos
     * automáticos programados, y no se le programan solos al actualizar (M3 §4: no se reactivan de golpe
     * todos los errores antiguos). Un reintento manual la pasa al sistema de M2.
     */
    fun isLegacyFailure(row: DownloadEntity): Boolean =
        row.downloadState == DownloadState.FAILED && row.errorKind == null && row.lastAttemptAt == null

    /** Qué pasa con una descarga automática que falló antes de M2. */
    const val LEGACY_AUTO = "Falló con una versión anterior de Shiori, que no reintentaba sola: no tiene reintentos automáticos " +
        "programados. Reinténtala una vez; si vuelve a fallar y la obra sigue con la descarga automática, se reintentará sola."

    const val MINUTE = 60_000L
    const val HOUR = 60 * MINUTE

    /** Una página llegó sin datos. */
    const val EMPTY_PAGE = "Una página llegó vacía."
}
