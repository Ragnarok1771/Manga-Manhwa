package com.mangamanhwa.app.data.meta

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Query
import androidx.room.Upsert
import com.mangamanhwa.app.data.WorkFormat
import com.mangamanhwa.app.data.calendar.Confidence
import com.mangamanhwa.app.data.calendar.Origin
import com.mangamanhwa.app.data.calendar.PubStatus
import com.mangamanhwa.app.data.calendar.StatusClaim
import com.mangamanhwa.app.ui.explore.normalizeTitle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

/*
 * Metadatos públicos de catálogos (cierre de M1.1 §5-§6): estado de publicación, capítulos de la obra
 * original, tipo, año, autores y títulos de otras webs de referencia, además de MyAnimeList.
 * - MangaUpdates: API pública sin cuenta. Condiciones (openapi.yaml de api.mangaupdates.com, «Acceptable
 *   Use Policy»): citar a MangaUpdates, espaciar las peticiones y guardar en caché. Se cumple: atribución
 *   en la ficha y el diagnóstico, una petición cada [MangaUpdatesApi.SPACING_MS] como mínimo (de una en
 *   una) y caché persistente de [CatalogPolicy.TTL_DAYS] días.
 * - AniList: sus condiciones prohíben usar la API en servicios de listas o seguimiento que compitan con
 *   el suyo salvo autorización (que se concede a quien se integra con sus cuentas). Shiori tiene
 *   biblioteca con estados, así que no se consulta AniList hasta tener esa autorización (M6).
 * Nunca se usan los registros de lanzamientos (traducciones, casi siempre en inglés) como prueba de que
 * haya algo en español.
 */

/** Lo guardado de una obra en un catálogo (caché persistente; no va en las copias: se vuelve a pedir). */
@Entity(tableName = "external_meta", primaryKeys = ["workId", "service"])
data class ExternalMetaEntity(
    val workId: String,
    /** [Origin] del catálogo (MANGAUPDATES...). */
    val service: String,
    val externalId: String?,
    val url: String?,
    val title: String?,
    val type: String?,
    val year: Int?,
    /** [PubStatus] según el catálogo (null = no lo dice o no se entendió). */
    val status: String?,
    /** El texto tal cual lo da el catálogo (para el diagnóstico). */
    val statusText: String?,
    /** Capítulos de la obra original (solo si el catálogo la da por terminada). */
    val totalChapters: Int?,
    val authors: String,
    val altTitles: String,
    /** [Confidence] de que sea la misma obra (HIGH, MEDIUM; LOW o NONE no se usan). */
    val identity: String,
    val matchNote: String?,
    /** Cuándo se editó la ficha en el catálogo (si lo dice). */
    val dataUpdatedAt: Long?,
    val fetchedAt: Long,
    /** Por qué no hay datos (sin resultados, varios posibles, error de red...). */
    val error: String?,
) {
    /** Lo que dice del estado, si la identidad es suficiente. */
    fun claim(): StatusClaim? {
        val status = PubStatus.from(status) ?: return null
        val identity = Confidence.from(identity)
        if (identity != Confidence.HIGH && identity != Confidence.MEDIUM) return null
        return StatusClaim(Origin.from(service), status, identity, dataUpdatedAt, fetchedAt)
    }
}

@Dao
interface ExternalMetaDao {
    @Query("SELECT * FROM external_meta")
    suspend fun all(): List<ExternalMetaEntity>

    @Query("SELECT * FROM external_meta")
    fun observeAll(): kotlinx.coroutines.flow.Flow<List<ExternalMetaEntity>>

    @Query("SELECT * FROM external_meta WHERE workId = :workId")
    suspend fun of(workId: String): List<ExternalMetaEntity>

    @Query("SELECT * FROM external_meta WHERE workId = :workId")
    fun observe(workId: String): kotlinx.coroutines.flow.Flow<List<ExternalMetaEntity>>

    @Query("SELECT * FROM external_meta WHERE workId = :workId AND service = :service")
    suspend fun get(workId: String, service: String): ExternalMetaEntity?

    @Upsert
    suspend fun upsert(item: ExternalMetaEntity)

    @Query("DELETE FROM external_meta WHERE workId = :workId AND service = :service")
    suspend fun delete(workId: String, service: String)
}

/** Cuándo volver a preguntar (caché con caducidad razonable). */
object CatalogPolicy {
    const val TTL_DAYS = 7L
    const val TTL_MISS_DAYS = 3L
    const val TTL_ERROR_HOURS = 6L

    fun fresh(row: ExternalMetaEntity?, now: Long = System.currentTimeMillis()): Boolean {
        row ?: return false
        val ttl = when {
            row.error != null && row.externalId == null && row.error.startsWith(ERROR_PREFIX) -> TTL_ERROR_HOURS * 3_600_000L
            row.externalId == null -> TTL_MISS_DAYS * 86_400_000L
            else -> TTL_DAYS * 86_400_000L
        }
        return now - row.fetchedAt < ttl
    }

    const val ERROR_PREFIX = "Error"
}

/** Una obra tal como se busca en un catálogo. */
data class CatalogQuery(
    val titles: List<String>,
    /** Formato esperado (manga, manhwa, manhua o incompatible = novela...); null = no se sabe. */
    val format: WorkFormat?,
    val authors: List<String>,
)

/**
 * Cliente mínimo de la API pública de MangaUpdates (sin cuenta). Las peticiones van de una en una y con
 * [SPACING_MS] entre ellas, para no saturar su servidor.
 */
class MangaUpdatesApi(
    private val client: OkHttpClient,
    private val json: Json,
    private val baseUrl: String = "https://api.mangaupdates.com/v1",
) {
    data class Hit(val id: Long, val title: String, val hitTitle: String?, val type: String?, val year: Int?)

    data class Series(
        val id: Long,
        val title: String,
        val url: String?,
        val type: String?,
        val year: Int?,
        val statusText: String?,
        val associated: List<String>,
        val authors: List<String>,
        val lastUpdated: Long?,
        /** Relaciones con otras entradas: (tipo, nombre), p. ej. («Adapted From», «... (Novel)»). */
        val related: List<Pair<String, String>>,
    )

    suspend fun search(title: String): List<Hit> {
        val body = buildJsonObject {
            put("search", title)
            put("perpage", 10)
        }.toString()
        val root = call(Request.Builder().url("$baseUrl/series/search").post(body.toRequestBody(JSON))) ?: return emptyList()
        return (root["results"] as? JsonArray).orEmpty().mapNotNull { item ->
            val obj = item as? JsonObject ?: return@mapNotNull null
            val record = obj["record"] as? JsonObject ?: return@mapNotNull null
            Hit(
                id = record.long("series_id") ?: return@mapNotNull null,
                title = record.string("title") ?: return@mapNotNull null,
                hitTitle = obj.string("hit_title"),
                type = record.string("type"),
                year = record.string("year")?.take(4)?.toIntOrNull(),
            )
        }
    }

    suspend fun series(id: Long): Series? {
        val root = call(Request.Builder().url("$baseUrl/series/$id").get()) ?: return null
        return Series(
            id = root.long("series_id") ?: id,
            title = root.string("title") ?: return null,
            url = root.string("url"),
            type = root.string("type"),
            year = root.string("year")?.take(4)?.toIntOrNull(),
            statusText = root.string("status"),
            associated = (root["associated"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.string("title") },
            authors = (root["authors"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.string("name") },
            lastUpdated = (root["last_updated"] as? JsonObject)?.long("timestamp")?.times(1000),
            related = (root["related_series"] as? JsonArray).orEmpty().mapNotNull { r ->
                val o = r as? JsonObject ?: return@mapNotNull null
                (o.string("relation_type") ?: return@mapNotNull null) to (o.string("related_series_name") ?: "")
            },
        )
    }

    private suspend fun call(builder: Request.Builder): JsonObject? = gate.withLock {
        val wait = lastAt + SPACING_MS - System.currentTimeMillis()
        if (wait > 0) delay(wait)
        try {
            withContext(Dispatchers.IO) {
                client.newCall(builder.header("Accept", "application/json").build()).execute().use { r ->
                    when {
                        r.code == 404 -> null
                        !r.isSuccessful -> throw IOException("MangaUpdates respondió ${r.code}")
                        else -> json.parseToJsonElement(r.body.string()).jsonObject
                    }
                }
            }
        } finally {
            lastAt = System.currentTimeMillis()
        }
    }

    companion object {
        const val SPACING_MS = 1_100L
        const val ATTRIBUTION = "Datos de publicación de MangaUpdates (mangaupdates.com)"
        private val JSON = "application/json".toMediaType()

        // Una sola cola para toda la app (varias instancias comparten el espaciado).
        private val gate = Mutex()

        @Volatile private var lastAt = 0L

        private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
        private fun JsonObject.long(key: String): Long? = (this[key] as? JsonPrimitive)?.longOrNull
    }
}

/**
 * Si un resultado de un catálogo es la misma obra (cierre de M1.1 §6). Nunca solo por compartir título:
 * - el título (o uno alternativo) tiene que coincidir exactamente (sin tildes ni signos);
 * - una novela nunca es su adaptación ilustrada, ni al revés; artbooks, doujinshi o dramas tampoco;
 * - si hay varias candidatas iguales y nada las distingue, no se elige ninguna;
 * - identidad alta: además coincide algún autor; media: coincide el tipo (manhwa, manga...) o un título
 *   alternativo de MyAnimeList.
 */
object CatalogMatcher {
    private val NOT_A_WORK = setOf("artbook", "doujinshi", "drama cd")

    data class Pick(val hit: MangaUpdatesApi.Hit?, val note: String)

    data class Verdict(val identity: Confidence, val note: String)

    fun isNovel(type: String?): Boolean = type?.trim()?.lowercase() == "novel"

    /** Tipo de MangaUpdates que corresponde a un formato de Shiori (null = no se puede comparar). */
    fun formatOf(type: String?): WorkFormat? = when (type?.trim()?.lowercase()) {
        "manga" -> WorkFormat.MANGA
        "manhwa" -> WorkFormat.MANHWA
        "manhua" -> WorkFormat.MANHUA
        "novel", "oel" -> WorkFormat.INCOMPATIBLE
        null, "" -> null
        else -> null
    }

    private fun compatibleType(query: CatalogQuery, type: String?): Boolean {
        val t = type?.trim()?.lowercase()
        if (t in NOT_A_WORK) return false
        val novel = isNovel(type)
        return when (query.format) {
            WorkFormat.INCOMPATIBLE -> novel
            null, WorkFormat.UNKNOWN -> !novel
            else -> !novel
        }
    }

    /** MangaUpdates distingue algunas entradas con el formato entre paréntesis («… (Novel)»): no es parte del título. */
    private val FORMAT_SUFFIX = Regex("""\s*\((?:light novel|web novel|novel|manhwa|manga|manhua|webtoon|comic)\)\s*$""", RegexOption.IGNORE_CASE)

    fun titleKey(title: String): String = normalizeTitle(title.replace(FORMAT_SUFFIX, ""))

    fun pick(query: CatalogQuery, hits: List<MangaUpdatesApi.Hit>): Pick {
        val titles = query.titles.map(::titleKey).filter { it.length >= 2 }.toSet()
        val same = hits.filter { h -> titleKey(h.title) in titles || h.hitTitle?.let(::titleKey) in titles }
        if (same.isEmpty()) return Pick(null, "Ningún resultado con el mismo título.")
        val typed = same.filter { compatibleType(query, it.type) }
        if (typed.isEmpty()) {
            return Pick(null, "Solo hay resultados de otro formato (p. ej. la novela original): no son la misma obra.")
        }
        val exactFormat = query.format?.takeIf { it.compatible }?.let { f -> typed.filter { formatOf(it.type) == f } }.orEmpty()
        val pool = exactFormat.ifEmpty { typed }
        return if (pool.size == 1) Pick(pool.single(), "Mismo título y formato compatible.") else Pick(null, "Varias obras con ese título: no se elige ninguna.")
    }

    fun verify(query: CatalogQuery, series: MangaUpdatesApi.Series): Verdict {
        if (!compatibleType(query, series.type)) return Verdict(Confidence.NONE, "Formato distinto (${series.type}).")
        val authors = query.authors.map(::normalizeTitle).filter { it.length >= 3 }.toSet()
        val theirs = series.authors.map { normalizeTitle(it.replace(Regex("""\(.*?\)"""), "")) }.toSet()
        if (authors.isNotEmpty() && authors.any { it in theirs }) return Verdict(Confidence.HIGH, "Mismo título, formato y autor.")
        if (authors.isNotEmpty() && theirs.isNotEmpty()) return Verdict(Confidence.LOW, "Mismo título, pero los autores no coinciden.")
        val format = formatOf(series.type)
        val titles = query.titles.map(::titleKey).toSet()
        val alsoAlt = series.associated.map(::titleKey).count { it in titles } + (if (titleKey(series.title) in titles) 1 else 0)
        return when {
            query.format?.compatible == true && format == query.format && alsoAlt >= 1 ->
                Verdict(Confidence.MEDIUM, "Mismo título y tipo (${series.type}); sin autores para comparar.")
            alsoAlt >= 2 -> Verdict(Confidence.MEDIUM, "Coinciden varios títulos.")
            else -> Verdict(Confidence.LOW, "Solo coincide el título: no basta para usar sus datos.")
        }
    }
}
