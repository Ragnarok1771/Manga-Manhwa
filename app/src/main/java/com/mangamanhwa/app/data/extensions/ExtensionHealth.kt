package com.mangamanhwa.app.data.extensions

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import java.io.PrintWriter
import java.io.StringWriter
import java.util.concurrent.Executors

/** Lo que Shiori le estaba pidiendo a la extensión cuando falló. */
enum class ExtOp(val label: String) {
    INIT("cargar la extensión"),
    BROWSE("cargar la lista"),
    SEARCH("buscar"),
    FILTERS("leer los filtros"),
    DETAILS("leer la ficha"),
    CHAPTERS("leer los capítulos"),
    PAGES("cargar las páginas"),
    IMAGE("cargar una imagen"),
    BACKGROUND("trabajo en segundo plano"),
    CHECK("la comprobación"),
    ;

    /** Clave para anotar la operación: la comprobación es cargar la lista. */
    val key: String get() = if (this == CHECK) BROWSE.name else name
}

/**
 * Estado de una extensión. Los que se guardan son los que dependen de lo que pasó al usarla; "deshabilitada
 * por el usuario" y "en pausa por el modo seguro" se deducen de los ajustes (ver [ExtensionHealth.display]).
 */
enum class ExtState(val label: String, val problem: Boolean) {
    OK("Operativa", false),
    /** Funciona (p. ej. busca bien) pero falla una operación concreta (p. ej. leer la ficha). */
    PARTIAL("Operativa con fallos", false),
    UNCHECKED("Sin comprobar", false),
    CONNECTION("Error temporal de conexión", true),
    TIMEOUT("Tiempo de espera agotado", true),
    SEARCH_ERROR("Error de búsqueda", true),
    CHAPTERS_ERROR("Error de capítulos", true),
    SOURCE_ERROR("Error de la fuente", true),
    BINARY("Incompatibilidad binaria", true),
    INIT("Error de inicialización", true),
    SUSPENDED("Suspendida temporalmente", true),
    USER_DISABLED("Deshabilitada por el usuario", false),
    SAFE_MODE("En pausa (modo seguro)", true),
}

/** Lo que se sabe de una extensión para identificarla en el registro. */
data class ExtIdentity(val pkg: String, val name: String, val versionName: String, val versionCode: Long)

/** Último diagnóstico guardado de una extensión. Sin cookies, contraseñas, tokens ni datos personales. */
@Serializable
data class ExtHealthRecord(
    val pkg: String,
    val name: String = "",
    val versionName: String = "",
    val versionCode: Long = 0,
    /** Versión de Shiori en la que se anotó (una incompatibilidad se vuelve a comprobar si cambia). */
    val shioriVersion: String = "",
    val state: ExtState = ExtState.UNCHECKED,
    val operation: ExtOp? = null,
    val sourceId: Long? = null,
    /** Tipo y mensaje del error, ya limpios. */
    val error: String? = null,
    val trace: String? = null,
    val at: Long = 0,
    /** Fallos temporales seguidos (tiempo agotado, conexión). */
    val failures: Int = 0,
    /** Desactivada automáticamente por una incompatibilidad confirmada (no se carga su código). */
    val blocked: Boolean = false,
    val suspendedUntil: Long = 0,
    val lastOkAt: Long = 0,
    /** Por qué se volvió a "sin comprobar" (p. ej. cambió la versión). */
    val note: String? = null,
    /** Última vez que salió bien cada operación (nombre de [ExtOp] → fecha). */
    val okOps: Map<String, Long> = emptyMap(),
)

/**
 * Registro persistente del estado de cada extensión (archivo JSON privado de la app).
 *
 * Reglas:
 * - Una incompatibilidad binaria (LinkageError: clases o métodos que no encajan con esta versión de Shiori)
 *   es determinista: la extensión se desactiva sola ([ExtHealthRecord.blocked]) hasta que cambie su versión,
 *   la de Shiori o el usuario pida volver a comprobarla. Nunca se desinstala.
 * - Un tiempo agotado o un fallo de conexión no la desactivan: tras [SUSPEND_AFTER] seguidos se suspende
 *   [SUSPEND_MS] solo en las búsquedas en muchas fuentes a la vez; se puede seguir usando directamente.
 * - Cualquier respuesta correcta la vuelve a dejar "operativa".
 */
class ExtensionHealth(
    private val file: File,
    private val shioriVersion: String,
    private val now: () -> Long = System::currentTimeMillis,
    /** Escritura en disco (en un hilo aparte; las pruebas la hacen directa). */
    private val writer: (Runnable) -> Unit = defaultWriter,
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }
    private val _records = MutableStateFlow(load())
    val records: StateFlow<Map<String, ExtHealthRecord>> = _records.asStateFlow()

    fun record(pkg: String): ExtHealthRecord? = _records.value[pkg]

    /** Bloqueada por incompatibilidad para esta versión de la extensión y de Shiori. */
    fun isBlocked(pkg: String, versionCode: Long): Boolean =
        _records.value[pkg]?.let { it.blocked && it.versionCode == versionCode && it.shioriVersion == shioriVersion } == true

    fun isBlocked(pkg: String): Boolean = _records.value[pkg]?.blocked == true

    /** Suspendida por fallos temporales seguidos (solo para las búsquedas en muchas fuentes). */
    fun isSuspended(pkg: String): Boolean =
        _records.value[pkg]?.let { it.state == ExtState.SUSPENDED && now() < it.suspendedUntil } == true

    /**
     * Al cargar: si cambió la versión de la extensión o la de Shiori, lo anotado ya no vale y se vuelve a
     * comprobar (una incompatibilidad puede haberse arreglado).
     */
    fun reevaluate(ext: ExtIdentity) {
        val old = _records.value[ext.pkg] ?: return
        if (old.versionCode == ext.versionCode && old.shioriVersion == shioriVersion) return
        if (old.state == ExtState.OK || old.state == ExtState.UNCHECKED) {
            put(old.copy(versionCode = ext.versionCode, versionName = ext.versionName, shioriVersion = shioriVersion, name = ext.name))
            return
        }
        val what = if (old.versionCode != ext.versionCode) "la versión de la extensión" else "la versión de Shiori"
        put(
            ExtHealthRecord(
                pkg = ext.pkg, name = ext.name, versionName = ext.versionName, versionCode = ext.versionCode,
                shioriVersion = shioriVersion, state = ExtState.UNCHECKED, at = now(),
                note = "Cambió $what: se vuelve a comprobar (antes: ${old.state.label.lowercase()}).",
            ),
        )
    }

    /** El usuario pide volver a comprobarla: se quita el bloqueo y la suspensión. */
    fun recheck(pkg: String) {
        val old = _records.value[pkg] ?: return
        put(old.copy(state = ExtState.UNCHECKED, blocked = false, suspendedUntil = 0, failures = 0, at = now(), note = "Comprobación pedida por el usuario."))
    }

    fun success(ext: ExtIdentity, sourceId: Long?, op: ExtOp? = null) {
        val old = _records.value[ext.pkg]
        val now = now()
        val okOps = old?.okOps.orEmpty().let { if (op != null) it + (op.key to now) else it }
        // Lo que falló era otra operación (y no un fallo de conexión): sigue "con fallos" en esa operación.
        val stillPartial = old != null && op != null && old.versionCode == ext.versionCode && old.operation != null &&
            old.operation.key != op.key && (old.state == ExtState.PARTIAL || old.state in OPERATION_ERRORS)
        if (stillPartial) {
            if (old.state == ExtState.PARTIAL && now - (old.okOps[op.key] ?: 0) < OK_REFRESH_MS) return
            put(old.copy(state = ExtState.PARTIAL, lastOkAt = now, okOps = okOps, failures = 0, suspendedUntil = 0))
            return
        }
        if (old != null && old.state == ExtState.OK && old.versionCode == ext.versionCode && now - old.lastOkAt < OK_REFRESH_MS) return
        put(
            ExtHealthRecord(
                pkg = ext.pkg, name = ext.name, versionName = ext.versionName, versionCode = ext.versionCode,
                shioriVersion = shioriVersion, state = ExtState.OK, sourceId = sourceId, at = now, lastOkAt = now,
                okOps = okOps,
            ),
        )
    }

    /** Anota un fallo y devuelve el registro resultante. [sync]: escribir ya (la app está a punto de cerrarse). */
    fun failure(ext: ExtIdentity, sourceId: Long?, op: ExtOp, error: Throwable, sync: Boolean = false): ExtHealthRecord {
        val old = _records.value[ext.pkg]
        val kind = classify(op, error)
        val temporary = kind == ExtState.TIMEOUT || kind == ExtState.CONNECTION
        val failures = if (temporary) (old?.failures ?: 0) + 1 else 0
        val suspend = temporary && failures >= SUSPEND_AFTER
        // Falla una operación concreta pero otra salió bien hace poco (p. ej. busca pero no lee la ficha):
        // no se da por inoperativa toda la extensión.
        val okOps = old?.okOps.orEmpty().takeIf { old?.versionCode == ext.versionCode }.orEmpty()
        val worksOtherwise = kind in OPERATION_ERRORS &&
            okOps.any { (key, at) -> key != op.key && now() - at < PARTIAL_WINDOW_MS }
        val record = ExtHealthRecord(
            pkg = ext.pkg, name = ext.name, versionName = ext.versionName, versionCode = ext.versionCode,
            shioriVersion = shioriVersion,
            state = when {
                suspend -> ExtState.SUSPENDED
                worksOtherwise -> ExtState.PARTIAL
                else -> kind
            },
            okOps = okOps,
            operation = op, sourceId = sourceId,
            error = describe(error), trace = traceOf(error), at = now(),
            failures = failures,
            blocked = kind == ExtState.BINARY,
            suspendedUntil = if (suspend) now() + SUSPEND_MS else 0,
            lastOkAt = old?.lastOkAt ?: 0,
        )
        put(record, sync)
        return record
    }

    /** Tiempo agotado medido fuera de la extensión (las búsquedas en muchas fuentes). */
    fun timeout(ext: ExtIdentity, sourceId: Long?, op: ExtOp, millis: Long) =
        failure(ext, sourceId, op, InterruptedIOException("no respondió en ${millis / 1000} s"))

    /** Informe para copiar y enviar (sin datos personales). */
    fun report(pkg: String, sourceIds: List<Long> = emptyList()): String {
        val r = _records.value[pkg] ?: return "Sin registro para $pkg."
        return buildString {
            appendLine("Extensión: ${r.name} (${r.pkg})")
            appendLine("Versión: ${r.versionName} (${r.versionCode}) · Shiori ${r.shioriVersion}")
            if (sourceIds.isNotEmpty()) appendLine("Fuentes: ${sourceIds.joinToString()}")
            appendLine("Estado: ${r.state.label}" + if (r.blocked) " · desactivada automáticamente" else "")
            r.operation?.let { appendLine("Al ${it.label}" + (r.sourceId?.let { id -> " (fuente $id)" } ?: "")) }
            if (r.at > 0) appendLine("Fecha: ${java.time.Instant.ofEpochMilli(r.at)}")
            r.note?.let { appendLine(it) }
            r.error?.let { appendLine("Error: $it") }
            r.trace?.let { appendLine(); append(it) }
        }.trimEnd()
    }

    private fun put(record: ExtHealthRecord, sync: Boolean = false) {
        _records.update { it + (record.pkg to record) }
        val snapshot = _records.value
        val write = Runnable { save(snapshot) }
        if (sync) write.run() else writer(write)
    }

    @Synchronized
    private fun save(snapshot: Map<String, ExtHealthRecord>) {
        runCatching {
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(json.encodeToString(snapshot.values.toList()))
            if (!tmp.renameTo(file)) {
                file.delete()
                tmp.renameTo(file)
            }
        }
    }

    private fun load(): Map<String, ExtHealthRecord> = runCatching {
        if (!file.exists()) return emptyMap()
        json.decodeFromString<List<ExtHealthRecord>>(file.readText()).associateBy { it.pkg }
    }.getOrDefault(emptyMap())

    companion object {
        const val SUSPEND_AFTER = 4
        const val SUSPEND_MS = 30 * 60_000L
        private const val OK_REFRESH_MS = 6 * 60 * 60_000L
        /** Una operación que salió bien en este plazo hace que un fallo de otra sea "con fallos", no un error. */
        private const val PARTIAL_WINDOW_MS = 3 * 24 * 60 * 60_000L
        /** Fallos de una operación concreta (no de conexión ni de compatibilidad). */
        private val OPERATION_ERRORS = setOf(ExtState.SEARCH_ERROR, ExtState.CHAPTERS_ERROR, ExtState.SOURCE_ERROR)
        private val defaultWriter: (Runnable) -> Unit = Executors.newSingleThreadExecutor { r ->
            Thread(r, "shiori-ext-health").apply { isDaemon = true }
        }.let { pool -> { task -> pool.execute(task) } }

        /** Estado que se enseña de una extensión instalada, uniendo lo anotado con los ajustes. */
        fun display(ext: InstalledExtension, record: ExtHealthRecord?, safeMode: Boolean, now: Long = System.currentTimeMillis()): ExtState = when {
            safeMode && ext.error == PAUSED_TEXT -> ExtState.SAFE_MODE
            !ext.enabled -> ExtState.USER_DISABLED
            record == null -> ExtState.UNCHECKED
            record.blocked -> ExtState.BINARY
            record.state == ExtState.SUSPENDED && now >= record.suspendedUntil -> ExtState.TIMEOUT
            else -> record.state
        }

        /** Qué tipo de fallo es (mirando también las causas encadenadas). */
        fun classify(op: ExtOp, error: Throwable): ExtState {
            val chain = generateSequence(error) { it.cause }.take(10).toList()
            if (linkageErrorIn(error) != null) return ExtState.BINARY
            if (op == ExtOp.INIT) return ExtState.INIT
            if (chain.any { it is InterruptedIOException }) {
                return ExtState.TIMEOUT
            }
            val code = chain.firstNotNullOfOrNull { HTTP_CODE.find(it.message.orEmpty())?.groupValues?.get(1)?.toIntOrNull() }
            if (chain.any {
                    it is java.net.UnknownHostException || it is java.net.ConnectException ||
                        it is java.net.NoRouteToHostException || it is java.net.SocketException ||
                        it is javax.net.ssl.SSLException
                } || code == 403 || code == 429 || (code != null && code >= 500)
            ) {
                return ExtState.CONNECTION
            }
            return when (op) {
                ExtOp.SEARCH, ExtOp.BROWSE, ExtOp.FILTERS -> ExtState.SEARCH_ERROR
                ExtOp.CHAPTERS -> ExtState.CHAPTERS_ERROR
                else -> ExtState.SOURCE_ERROR
            }
        }

        /** "Tipo: mensaje" del error de fondo, sin datos sensibles. */
        fun describe(error: Throwable): String {
            val root = generateSequence(error) { it.cause }.take(10).last()
            val main = error
            val text = buildString {
                append(main.javaClass.name)
                main.message?.let { append(": ").append(it) }
                if (root !== main) {
                    append(" ← ").append(root.javaClass.name)
                    root.message?.let { append(": ").append(it) }
                }
            }
            return sanitize(text).take(600)
        }

        fun traceOf(error: Throwable): String {
            val text = StringWriter().also { error.printStackTrace(PrintWriter(it)) }.toString()
            return sanitize(text).take(4_000)
        }

        private val HTTP_CODE = Regex("""(?i)\bHTTP error (\d{3})""")
        private val QUERY = Regex("""(https?://[^\s?#"']+)\?[^\s"']*""")
        private val SECRET = Regex("""(?i)\b(cookie|set-cookie|authorization|token|access_token|refresh_token|password|passwd|secret|api[_-]?key|session)\b(\s*[:=]\s*)(?:(?:Bearer|Basic|Token)\s+)?[^\s,;]+""")
        private val EMAIL = Regex("""[\w.+-]+@[\w-]+\.[\w.-]+""")

        /** Quita de un texto lo que podría ser privado: parámetros de URL, cookies, claves y correos. */
        fun sanitize(text: String): String = text
            .replace(QUERY) { it.groupValues[1] + "?…" }
            .replace(SECRET) { it.groupValues[1] + it.groupValues[2] + "[oculto]" }
            .replace(EMAIL, "[correo]")
    }
}

/**
 * El LinkageError que hay detrás de un error, si lo hay: en sus causas o en sus excepciones suprimidas.
 * En Android, cargar por nombre una clase que no puede enlazarse (le falta la clase madre, por ejemplo)
 * lanza ClassNotFoundException con el NoClassDefFoundError como suprimida, no como causa.
 */
fun linkageErrorIn(error: Throwable): LinkageError? {
    val seen = HashSet<Throwable>()
    val pending = ArrayDeque<Throwable>().apply { add(error) }
    while (pending.isNotEmpty() && seen.size < 20) {
        val e = pending.removeFirst()
        if (!seen.add(e)) continue
        if (e is LinkageError) return e
        e.cause?.let(pending::add)
        e.suppressed.forEach(pending::add)
    }
    return null
}

/** Motivo que se enseña de una extensión desactivada por incompatibilidad (no se ejecuta su código). */
internal const val BLOCKED_TEXT = "Desactivada: no es compatible con esta versión de Shiori"

/** Motivo de una extensión en pausa por el modo seguro. */
internal const val PAUSED_TEXT = "En pausa (modo seguro)"

/** Texto para el usuario cuando una extensión no es compatible con esta versión de Shiori. */
fun incompatibleMessage(what: String): IOException = IOException(
    "$what: la extensión no es compatible con esta versión de Shiori y se ha desactivado sola. " +
        "Puedes volver a comprobarla en Extensiones.",
)
