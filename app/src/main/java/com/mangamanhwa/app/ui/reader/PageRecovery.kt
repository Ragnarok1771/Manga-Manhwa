package com.mangamanhwa.app.ui.reader

import java.io.IOException

/** Por qué no cargó una página (para el mensaje, el diagnóstico y qué hacer al reintentar). */
enum class PageFailureKind(val label: String) {
    OFFLINE("Sin conexión"),
    TIMEOUT("Tiempo de espera agotado"),
    NOT_FOUND("La imagen ya no está en esa dirección (referencia caducada o retirada)"),
    FORBIDDEN("La web denegó el acceso (protección o enlace caducado)"),
    SERVER("La web está caída o saturada"),
    NOT_IMAGE("La web devolvió otra cosa en lugar de la imagen"),
    DECODE("La imagen llegó dañada o en un formato que no se puede abrir"),
    LOCAL("El archivo descargado está dañado o falta"),
    MEMORY("No había memoria libre para preparar la imagen"),
    UNKNOWN("Error desconocido"),
}

/** Un fallo de una página: su tipo y el detalle técnico (sin direcciones ni credenciales). */
data class PageFailure(val kind: PageFailureKind, val detail: String? = null) {
    /** Volver a pedir la lista de páginas del capítulo puede arreglarlo (la dirección pudo caducar). */
    val refreshHelps: Boolean
        get() = kind == PageFailureKind.NOT_FOUND || kind == PageFailureKind.FORBIDDEN || kind == PageFailureKind.NOT_IMAGE
}

/**
 * Reintentos de una página: [token] cambia en cada intento (la página vuelve a pedirse sin usar la
 * caché), [attempts] los pedidos por el usuario, [working] qué se está haciendo ahora y [failure] el
 * último fallo. Los reintentos solo los pide el usuario: nunca hay bucles automáticos.
 */
data class PageRetry(
    val token: Int = 0,
    val attempts: Int = 0,
    val working: String? = null,
    val failure: PageFailure? = null,
    /** Qué se hizo en el último intento (para el diagnóstico). */
    val lastAction: String? = null,
    val note: String? = null,
)

object PageErrors {
    /** Clasifica el error de Coil (o de la fuente) de una página. */
    fun describe(error: Throwable?, local: Boolean = false): PageFailure {
        if (local) return PageFailure(PageFailureKind.LOCAL, error?.javaClass?.simpleName)
        val chain = generateSequence(error) { it.cause }.take(10).toList()
        val code = chain.firstNotNullOfOrNull(::httpCode)
        val kind = when {
            error == null -> PageFailureKind.UNKNOWN
            chain.any { it.message == MEMORY_MESSAGE || it is OutOfMemoryError } -> PageFailureKind.MEMORY
            chain.any { it is java.net.UnknownHostException || it is java.net.ConnectException } -> PageFailureKind.OFFLINE
            chain.any { it is java.io.InterruptedIOException } -> PageFailureKind.TIMEOUT
            code == 404 || code == 410 -> PageFailureKind.NOT_FOUND
            code == 401 || code == 403 -> PageFailureKind.FORBIDDEN
            code != null && code >= 500 -> PageFailureKind.SERVER
            chain.any { it.message?.contains(NOT_IMAGE_MESSAGE) == true } -> PageFailureKind.NOT_IMAGE
            chain.any { isDecodeError(it) } -> PageFailureKind.DECODE
            chain.any { it is IOException } -> PageFailureKind.UNKNOWN
            else -> PageFailureKind.DECODE
        }
        val detail = buildString {
            if (code != null) append("HTTP $code")
            error?.let { if (isNotEmpty()) append(" · "); append(it.javaClass.simpleName) }
        }.ifEmpty { null }
        return PageFailure(kind, detail)
    }

    /** Código HTTP del error (Coil o las extensiones lo dan de formas distintas). */
    private fun httpCode(t: Throwable): Int? {
        if (t.javaClass.name == "coil3.network.HttpException") {
            runCatching {
                val response = t.javaClass.getMethod("getResponse").invoke(t)
                return response.javaClass.getMethod("getCode").invoke(response) as Int
            }
        }
        return HTTP_CODE.find(t.message.orEmpty())?.groupValues?.get(1)?.toIntOrNull()
    }

    private fun isDecodeError(t: Throwable): Boolean {
        val m = t.message.orEmpty().lowercase()
        return "decode" in m || "bitmap" in m || t is IllegalArgumentException || t is IllegalStateException
    }

    /** Si [bytes] parecen una página web, un JSON o texto en vez de una imagen. */
    fun looksLikeText(bytes: ByteArray): Boolean {
        val first = bytes.firstOrNull { it != ' '.code.toByte() && it != '\n'.code.toByte() && it != '\r'.code.toByte() && it != '\t'.code.toByte() }
        return first == '<'.code.toByte() || first == '{'.code.toByte()
    }

    const val NOT_IMAGE_MESSAGE = "La web devolvió una página en lugar de la imagen"
    const val TIMEOUT_MESSAGE = "La página tardó demasiado en cargar."
    const val EMPTY_IMAGE_MESSAGE = "La imagen llegó vacía (sin píxeles)."
    const val MEMORY_MESSAGE = "No había memoria para preparar esta página."
    private val HTTP_CODE = Regex("""(?:HTTP(?: error)?|code)\s*:?\s*(\d{3})""", RegexOption.IGNORE_CASE)

    /** Texto para el usuario bajo el botón Reintentar. */
    fun userText(retry: PageRetry?): String {
        val failure = retry?.failure ?: return "No se pudo cargar la página."
        val base = failure.kind.label + "."
        return if ((retry.attempts) > 0) "$base Sigue sin cargar tras ${retry.attempts} ${if (retry.attempts == 1) "intento" else "intentos"}." else base
    }

    /** Líneas del diagnóstico de una página que falló. */
    fun diagnosis(retry: PageRetry?): String? {
        val r = retry ?: return null
        val failure = r.failure ?: return r.working?.let { "Estado: $it" }
        return buildString {
            appendLine("Error: ${failure.kind.label}" + (failure.detail?.let { " ($it)" } ?: ""))
            appendLine("Reintentos: ${r.attempts}" + (r.lastAction?.let { " · último: $it" } ?: ""))
            r.note?.let { appendLine(it) }
            r.working?.let { appendLine("Estado: $it") }
        }.trimEnd()
    }
}
