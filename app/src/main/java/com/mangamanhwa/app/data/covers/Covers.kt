package com.mangamanhwa.app.data.covers

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert
import com.mangamanhwa.app.data.local.AppDatabase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable

/*
 * M4 §3–6: la portada de una obra es independiente de su fuente de lectura. Una fuente puede tener todos los
 * capítulos y ninguna portada; otra, la portada y un hueco en los capítulos. Shiori lee de la primera y enseña
 * la portada de la segunda (o de MyAnimeList), sin cambiar la fuente, los capítulos, el progreso, las
 * descargas, el vínculo con MyAnimeList ni la identidad. La portada elegida por el usuario nunca se cambia sola.
 */

/** De dónde sale la portada que se ve (M4 §5: se conserva la procedencia). */
enum class CoverOrigin(val label: String) {
    USER("Elegida por ti"),
    READ("Tu fuente de lectura"),
    MAL("MyAnimeList"),
    LINKED("Otra fuente vinculada"),
    MANGADEX("MangaDex"),
    /** La que ya tenía guardada la obra (de antes de M4: no se sabe de dónde salió). */
    STORED("Guardada en Shiori"),
    NONE("Sin portada"),
    ;

    companion object {
        fun from(raw: String?): CoverOrigin = entries.firstOrNull { it.name == raw } ?: STORED
    }
}

/**
 * Lo que sabe Shiori de la portada de cada obra (por su identidad permanente): la que se usa ([url], también
 * copiada en la Biblioteca), de dónde salió ([origin], [originRef]: la referencia de la fuente o «mal:<número>»),
 * si la eligió el usuario ([manual]), las direcciones que se comprobó que no sirven ([failed], separadas por
 * espacios, las 8 últimas) y cuándo se buscó la última vez sin que se pidiera ([checkedAt]).
 */
@Serializable
@Entity(tableName = "work_covers")
data class WorkCoverEntity(
    @PrimaryKey val workId: String,
    val url: String?,
    val origin: String,
    val originRef: String? = null,
    @androidx.room.ColumnInfo(defaultValue = "0") val manual: Boolean = false,
    val updatedAt: Long,
    val failed: String = "",
    @androidx.room.ColumnInfo(defaultValue = "0") val checkedAt: Long = 0,
) {
    val failedUrls: List<String> get() = failed.split(' ').filter { it.isNotBlank() }

    fun withFailed(url: String): WorkCoverEntity =
        copy(failed = (failedUrls.filter { it != url } + url).takeLast(MAX_FAILED).joinToString(" "))

    val originKind: CoverOrigin get() = CoverOrigin.from(origin)

    companion object {
        const val MAX_FAILED = 8
    }
}

@Dao
interface CoverDao {
    @Query("SELECT * FROM work_covers WHERE workId = :workId")
    suspend fun get(workId: String): WorkCoverEntity?

    @Query("SELECT * FROM work_covers WHERE workId = :workId")
    fun observe(workId: String): Flow<WorkCoverEntity?>

    @Query("SELECT * FROM work_covers")
    suspend fun all(): List<WorkCoverEntity>

    @Query("SELECT * FROM work_covers WHERE manual = 1")
    suspend fun manual(): List<WorkCoverEntity>

    @Upsert
    suspend fun upsert(entity: WorkCoverEntity)

    @Query("UPDATE library SET coverUrl = :url WHERE mangaId = :workId")
    suspend fun setLibraryCover(workId: String, url: String?)

    @Query("UPDATE works SET coverUrl = :url WHERE id = :workId")
    suspend fun setWorkCover(workId: String, url: String?)

    @Query("SELECT coverUrl FROM library WHERE mangaId = :workId")
    suspend fun libraryCover(workId: String): String?

    @Query("SELECT coverUrl FROM works WHERE id = :workId")
    suspend fun workCover(workId: String): String?
}

/** Una portada posible de una obra y de dónde sale. [note]: lo que conviene saber antes de elegirla. */
data class CoverCandidate(
    val url: String,
    val origin: CoverOrigin,
    val ref: String? = null,
    /** Nombre de la fuente (para que se sepa de cuál es). */
    val sourceName: String? = null,
    val note: String? = null,
)

/** Resultado de comprobar una imagen: sirve, no sirve (4xx, no es una imagen…) o no se pudo saber (red). */
enum class CoverCheck { VALID, INVALID, UNREACHABLE }

object CoverUrls {
    private val SCHEMES = listOf("https://", "http://", "shiori-ext://", "shiori-dl://", "file:", "content:")

    /** Una dirección que se puede intentar cargar (no nula, no vacía, con un esquema que Shiori sabe cargar). */
    fun usable(url: String?): Boolean {
        val u = url?.trim() ?: return false
        if (u.isEmpty() || u.any { it.isWhitespace() }) return false
        return SCHEMES.any { u.startsWith(it, ignoreCase = true) } && u.length > 10
    }
}

/**
 * Si un fallo al cargar una imagen dice que la imagen no sirve (un 404, datos que no son una imagen) o solo que
 * ahora no se llega (sin red, tiempo agotado, error del servidor). Ante la duda, «no se pudo saber»: nunca se
 * cambia una portada por un corte de red.
 */
object CoverErrors {
    fun classify(error: Throwable?): CoverCheck {
        if (error == null) return CoverCheck.UNREACHABLE
        val chain = generateSequence(error) { it.cause.takeIf { c -> c !== it } }.take(8).toList()
        chain.firstNotNullOfOrNull { httpCode(it) }?.let { code ->
            return if (code in 400..499 && code != 408 && code != 429) CoverCheck.INVALID else CoverCheck.UNREACHABLE
        }
        if (chain.any { it is java.io.IOException || it is java.util.concurrent.TimeoutException }) return CoverCheck.UNREACHABLE
        // Lo demás (no se pudo descodificar, no es una imagen…) dice que esa dirección no da una imagen válida.
        return CoverCheck.INVALID
    }

    /** El código HTTP de una excepción de Coil, OkHttp o las extensiones (sin depender de sus clases). */
    private fun httpCode(t: Throwable): Int? {
        if (!t.javaClass.simpleName.contains("HttpException")) return null
        return runCatching { t.javaClass.getMethod("getCode").invoke(t) as? Int }.getOrNull()
            ?: runCatching {
                val response = t.javaClass.getMethod("getResponse").invoke(t)
                response?.javaClass?.getMethod("getCode")?.invoke(response) as? Int
            }.getOrNull()
            ?: Regex("\\b([45]\\d\\d)\\b").find(t.message.orEmpty())?.groupValues?.get(1)?.toIntOrNull()
    }
}

/**
 * Las portadas que se pueden pedir de una obra, por orden (M4 §4): la de su fuente de lectura, la de
 * MyAnimeList (con un vínculo fiable), las de otras fuentes vinculadas y confirmadas como la misma obra y la de
 * MangaDex (solo si su número de MyAnimeList es el de la obra). [broad]: para la lista de elegir a mano también
 * se ofrecen resultados de MangaDex con el mismo título (avisando de que hay que comprobarlos); nunca se
 * eligen solos.
 */
interface CoverSources {
    suspend fun active(workId: String): CoverCandidate?
    suspend fun mal(workId: String): CoverCandidate?
    suspend fun linked(workId: String): List<CoverCandidate>
    suspend fun mangaDex(workId: String, broad: Boolean): List<CoverCandidate>
}

/** Cómo terminó una búsqueda automática de portada. */
enum class CoverOutcome { KEPT_MANUAL, KEPT, CHANGED, NONE, OFFLINE }

/**
 * Busca, comprueba y guarda la portada de las obras (M4 §4–6).
 *
 * - Orden: la elegida por el usuario; la ya guardada si sirve; su fuente de lectura; MyAnimeList; otras fuentes
 *   vinculadas; MangaDex; y si no hay ninguna, la imagen genérica de la app (sin dirección).
 * - Cada candidata se comprueba cargándola de verdad ([verify]) antes de usarla: una dirección que da error o
 *   que no es una imagen no se guarda, y queda apuntada para no volver a probarla.
 * - Pocas obras a la vez ([PARALLEL]), cada fuente con su tiempo máximo, una vez por obra y sesión en lo
 *   automático y, si no se encontró nada, no se vuelve a buscar sola hasta pasados [RETRY_MS].
 * - Sin conexión no se busca nada (ni se da por mala ninguna portada).
 * - La portada válida ya guardada no se vuelve a pedir al abrir la Biblioteca (va en la caché de imágenes).
 */
class CoverResolver(
    private val db: AppDatabase,
    private val sources: CoverSources,
    private val verify: suspend (String) -> CoverCheck,
    private val online: () -> Boolean = { true },
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val dao get() = db.coverDao()
    private val gate = Semaphore(PARALLEL)
    private val attempted = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val reported = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    @Volatile var automaticThisSession = 0
        private set

    /** Cuántas veces se ha pedido una portada a una fuente (para las pruebas: nada de consultas masivas). */
    @Volatile var lookups = 0
        private set

    private val _working = MutableStateFlow<Set<String>>(emptySet())

    /** Obras cuya portada se está buscando ahora (la ficha enseña «Buscando portada…»). */
    val working: StateFlow<Set<String>> = _working.asStateFlow()

    fun observe(workId: String): Flow<WorkCoverEntity?> = dao.observe(workId)

    suspend fun get(workId: String): WorkCoverEntity? = dao.get(workId)

    /** La portada que se ve ahora de la obra (la de la Biblioteca o, si no está, la de su identidad). */
    private suspend fun shown(workId: String): String? = dao.libraryCover(workId) ?: dao.workCover(workId)

    /** La eligió el usuario (nada automático la cambia). */
    suspend fun isManual(workId: String): Boolean = dao.get(workId)?.manual == true

    /**
     * Busca una portada válida para [workId] por el orden de [CoverSources]. Sin [force], si la que tiene sirve
     * (no está vacía, tiene un esquema válido y no se comprobó que falla) se queda como está sin pedir nada.
     */
    suspend fun resolve(workId: String, force: Boolean = false): CoverOutcome {
        val row = dao.get(workId)
        if (row?.manual == true) return CoverOutcome.KEPT_MANUAL
        val current = shown(workId)
        val failed = row?.failedUrls.orEmpty().toSet()
        if (!force && CoverUrls.usable(current) && current !in failed) {
            if (row == null && current != null) dao.upsert(WorkCoverEntity(workId, current, CoverOrigin.STORED.name, updatedAt = now()))
            return CoverOutcome.KEPT
        }
        if (!online()) return CoverOutcome.OFFLINE
        _working.update { it + workId }
        try {
            gate.withPermit {
                for (step in steps()) {
                    val candidates = try {
                        step(workId)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        emptyList()
                    }
                    for (c in candidates) {
                        if (!CoverUrls.usable(c.url) || c.url in failed) continue
                        when (verify(c.url)) {
                            CoverCheck.VALID -> {
                                apply(workId, c, manual = false)
                                return CoverOutcome.CHANGED
                            }
                            CoverCheck.INVALID -> markFailed(workId, c.url)
                            CoverCheck.UNREACHABLE -> if (!online()) return CoverOutcome.OFFLINE
                        }
                    }
                }
                // Ninguna sirve: imagen genérica (sin dirección). Se apunta cuándo se buscó para no insistir.
                val latest = dao.get(workId)
                if (latest?.manual == true) return CoverOutcome.KEPT_MANUAL
                val keep = shown(workId)?.takeIf { CoverUrls.usable(it) && it !in latest?.failedUrls.orEmpty() }
                if (keep != null) {
                    dao.upsert((latest ?: WorkCoverEntity(workId, keep, CoverOrigin.STORED.name, updatedAt = now())).copy(checkedAt = now()))
                    return CoverOutcome.KEPT
                }
                dao.upsert(
                    (latest ?: WorkCoverEntity(workId, null, CoverOrigin.NONE.name, updatedAt = now()))
                        .copy(url = null, origin = CoverOrigin.NONE.name, originRef = null, checkedAt = now(), updatedAt = now()),
                )
                dao.setLibraryCover(workId, null)
                return CoverOutcome.NONE
            }
        } finally {
            _working.update { it - workId }
        }
    }

    private fun steps(): List<suspend (String) -> List<CoverCandidate>> = listOf(
        { id -> lookup { listOfNotNull(sources.active(id)) } },
        { id -> lookup { listOfNotNull(sources.mal(id)) } },
        { id -> lookup { sources.linked(id) } },
        { id -> lookup { sources.mangaDex(id, broad = false) } },
    )

    private suspend fun lookup(block: suspend () -> List<CoverCandidate>): List<CoverCandidate> {
        lookups++
        return withTimeoutOrNull(STEP_TIMEOUT_MS) { block() }.orEmpty()
    }

    /** La fuente de lectura [ref] dio la portada [url] (al añadir la obra o cambiar de fuente): se apunta su procedencia. */
    suspend fun noteFromSource(workId: String, url: String?, ref: String?) {
        if (!CoverUrls.usable(url)) return
        val row = dao.get(workId)
        if (row?.manual == true || row?.url == url) return
        dao.upsert(
            (row ?: WorkCoverEntity(workId, url, CoverOrigin.READ.name, updatedAt = now()))
                .copy(url = url, origin = CoverOrigin.READ.name, originRef = ref, updatedAt = now()),
        )
    }

    /** Apunta que [url] no sirve para [workId] (no se volverá a usar sola). */
    suspend fun markFailed(workId: String, url: String) {
        val row = dao.get(workId) ?: WorkCoverEntity(workId, shown(workId), CoverOrigin.STORED.name, updatedAt = now())
        dao.upsert(row.withFailed(url))
    }

    private suspend fun apply(workId: String, c: CoverCandidate, manual: Boolean) {
        val row = dao.get(workId)
        dao.upsert(
            WorkCoverEntity(
                workId = workId,
                url = c.url,
                origin = (if (manual) CoverOrigin.USER else c.origin).name,
                originRef = c.ref ?: c.origin.takeIf { manual }?.name,
                manual = manual,
                updatedAt = now(),
                failed = row?.failedUrls.orEmpty().filter { it != c.url }.joinToString(" "),
                checkedAt = now(),
            ),
        )
        dao.setLibraryCover(workId, c.url)
        dao.setWorkCover(workId, c.url)
    }

    /**
     * La imagen de la tarjeta de [workId] no cargó ([error]). Si de verdad no sirve (comprobada de nuevo con
     * conexión) se busca otra; un corte de red no cambia nada. Una vez por obra y dirección en cada sesión: un
     * fallo nunca provoca peticiones en bucle.
     */
    suspend fun reportBroken(workId: String, url: String, error: Throwable?): CoverOutcome? {
        if (!reported.add("$workId $url")) return null
        if (CoverErrors.classify(error) == CoverCheck.UNREACHABLE && error != null) {
            // Puede ser la red: se comprueba una vez más antes de darla por mala.
            if (!online()) return null
        }
        if (verify(url) != CoverCheck.INVALID) return null
        markFailed(workId, url)
        if (isManual(workId)) return CoverOutcome.KEPT_MANUAL
        attempted.add(workId)
        return resolve(workId, force = true)
    }

    /**
     * Repara en segundo plano las portadas que faltan o no sirven de [workIds] (nulas, vacías, con una dirección
     * no válida o apuntada como fallida). Pocas a la vez, una vez por obra y sesión, como mucho
     * [MAX_AUTOMATIC] por sesión, y sin volver a buscar las que no tenían ninguna hasta pasados [RETRY_MS].
     */
    suspend fun repairMissing(workIds: Map<String, String?>): Int {
        if (!online()) return 0
        val rows = dao.all().associateBy { it.workId }
        val due = workIds.filter { (id, url) ->
            val row = rows[id]
            row?.manual != true && id !in attempted &&
                (!CoverUrls.usable(url) || url in row?.failedUrls.orEmpty()) &&
                (row == null || now() - row.checkedAt > RETRY_MS)
        }.keys
        var changed = 0
        for (id in due) {
            if (automaticThisSession >= MAX_AUTOMATIC || !online()) break
            if (!attempted.add(id)) continue
            automaticThisSession++
            if (resolve(id, force = true) == CoverOutcome.CHANGED) changed++
        }
        return changed
    }

    /**
     * Todas las portadas posibles de la obra, para elegir a mano (M4 §5): la actual y las de cada fuente,
     * sin repetir. Incluye resultados de MangaDex con el mismo título (avisando de comprobarlos).
     */
    suspend fun candidates(workId: String): List<CoverCandidate> {
        val out = LinkedHashMap<String, CoverCandidate>()
        val row = dao.get(workId)
        shown(workId)?.takeIf { CoverUrls.usable(it) }?.let { url ->
            out[url] = CoverCandidate(url, row?.originKind ?: CoverOrigin.STORED, row?.originRef)
        }
        val steps: List<suspend () -> List<CoverCandidate>> = listOf(
            { listOfNotNull(sources.active(workId)) },
            { listOfNotNull(sources.mal(workId)) },
            { sources.linked(workId) },
            { sources.mangaDex(workId, broad = true) },
        )
        for (step in steps) {
            val list = try {
                lookup { step() }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyList()
            }
            list.filter { CoverUrls.usable(it.url) }.forEach { c -> out.putIfAbsent(c.url, c) }
        }
        return out.values.toList()
    }

    /** El usuario elige [candidate]: queda como suya y nada automático la cambia (M4 §5). */
    suspend fun choose(workId: String, candidate: CoverCandidate) = apply(workId, candidate, manual = true)

    /** Vuelve a la portada automática: deja de ser «elegida por ti» y se busca la mejor por el orden normal. */
    suspend fun clearManual(workId: String): CoverOutcome {
        val row = dao.get(workId) ?: return resolve(workId, force = true)
        dao.upsert(row.copy(manual = false, origin = CoverOrigin.STORED.name, updatedAt = now()))
        return resolve(workId, force = true)
    }

    // ---- Copias de seguridad ----

    /** Solo las elegidas a mano: las automáticas se vuelven a buscar solas. */
    suspend fun exportManual(): List<WorkCoverEntity> = dao.manual()

    /**
     * Restaura las portadas elegidas a mano (con [ids], de la identidad de la copia a la de este móvil): gana la
     * más reciente; repetirlo no cambia nada. Una portada elegida en el móvil después de la copia se conserva.
     */
    suspend fun restore(rows: List<WorkCoverEntity>, ids: Map<String, String>): Int = restoreManualCovers(db, rows, ids)

    companion object {
        const val PARALLEL = 2
        const val STEP_TIMEOUT_MS = 20_000L
        const val MAX_AUTOMATIC = 60
        const val RETRY_MS = 3L * 24 * 3600_000
    }
}

/** Ver [CoverResolver.restore] (lo usa también la restauración de copias, sin consultar nada a internet). */
suspend fun restoreManualCovers(db: com.mangamanhwa.app.data.local.AppDatabase, rows: List<WorkCoverEntity>, ids: Map<String, String>): Int {
        val dao = db.coverDao()
        var restored = 0
        rows.filter { it.manual && CoverUrls.usable(it.url) }.forEach { r ->
            val workId = ids[r.workId] ?: r.workId
            if (db.workDao().work(workId) == null) return@forEach
            val current = dao.get(workId)
            if (current != null && current.manual && current.updatedAt >= r.updatedAt) return@forEach
            if (current != null && current.manual && current.url == r.url) return@forEach
            dao.upsert(r.copy(workId = workId, failed = current?.failed.orEmpty()))
            dao.setLibraryCover(workId, r.url)
            dao.setWorkCover(workId, r.url)
            restored++
        }
        return restored
}

/**
 * M4 §4: qué portadas de otros catálogos son de la misma obra (y la misma adaptación). Nunca la de una novela para
 * su manga o manhwa, ni la de otra obra según MyAnimeList, ni la de un cómic no asiático con el mismo título.
 */
object CoverCompat {
    /** La de MyAnimeList sirve salvo que allí la obra sea una novela u otro formato que no es un cómic. */
    fun malAccepts(mediaType: String?): Boolean =
        com.mangamanhwa.app.data.WorkFormat.fromMalType(mediaType) != com.mangamanhwa.app.data.WorkFormat.INCOMPATIBLE

    /**
     * Una obra de MangaDex como portada de la obra con número de MyAnimeList [malId] y título normalizado [norm]:
     * con el mismo número de MyAnimeList, sí; con solo el mismo título, únicamente si se piden todas ([broad]) y
     * avisando de comprobarlo; en cualquier otro caso, no.
     */
    fun mangaDex(m: com.mangamanhwa.app.data.Manga, malId: Int?, norm: String, broad: Boolean, asianOrigins: Set<String>): CoverCandidate? {
        val url = m.coverUrl?.takeIf { CoverUrls.usable(it) } ?: return null
        if (malId != null && m.malId != null && m.malId != malId) return null
        if (com.mangamanhwa.app.data.works.Editions.isNovel(m.title)) return null
        if (m.originalLanguage != null && m.originalLanguage !in asianOrigins) return null
        return when {
            malId != null && m.malId == malId -> CoverCandidate(url, CoverOrigin.MANGADEX, m.id, "MangaDex")
            broad && com.mangamanhwa.app.ui.explore.normalizeTitle(m.title) == norm ->
                CoverCandidate(url, CoverOrigin.MANGADEX, m.id, "MangaDex", note = "Mismo título en MangaDex: comprueba que es la misma obra")
            else -> null
        }
    }
}
