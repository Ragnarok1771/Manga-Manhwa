package com.mangamanhwa.app.data.remote

import com.mangamanhwa.app.data.Chapter
import com.mangamanhwa.app.data.ComicKind
import com.mangamanhwa.app.data.ContentPrefs
import com.mangamanhwa.app.data.Genre
import com.mangamanhwa.app.data.Manga
import com.mangamanhwa.app.data.MangaPage
import com.mangamanhwa.app.data.MdLookup
import com.mangamanhwa.app.data.PublicationStatus
import com.mangamanhwa.app.data.Readability
import com.mangamanhwa.app.data.RecentChapter
import com.mangamanhwa.app.data.SortOrder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

/**
 * Cliente de la API pública de MangaDex. No necesita claves ni cuenta.
 * Solo trae capítulos traducidos al español (España y Latinoamérica).
 */
class MangaDexApi(
    private val client: OkHttpClient,
    private val json: Json,
) {
    private val baseUrl = "https://api.mangadex.org".toHttpUrl()

    suspend fun searchManga(
        query: String,
        genreIds: Collection<String>,
        kind: ComicKind,
        order: SortOrder,
        offset: Int,
        status: PublicationStatus = PublicationStatus.ANY,
        limit: Int = PAGE_SIZE,
        /** true = basta con uno de los géneros (por defecto hacen falta todos). */
        anyGenre: Boolean = false,
        /** Solo obras añadidas a MangaDex desde esta fecha (ISO, "2026-06-01T00:00:00"). */
        createdSince: String? = null,
        ratings: List<String> = ContentPrefs.ratings(),
    ): MangaPage {
        val url = baseUrl.newBuilder()
            .addPathSegment("manga")
            .addQueryParameter("limit", limit.toString())
            .addQueryParameter("offset", offset.toString())
            .addQueryParameter("hasAvailableChapters", "true")
            .addQueryParameter("includes[]", "cover_art")
            .apply {
                SPANISH.forEach { addQueryParameter("availableTranslatedLanguage[]", it) }
                ratings.forEach { addQueryParameter("contentRating[]", it) }
                kind.languages.forEach { addQueryParameter("originalLanguage[]", it) }
                genreIds.forEach { addQueryParameter("includedTags[]", it) }
                if (anyGenre && genreIds.size > 1) addQueryParameter("includedTagsMode", "OR")
                createdSince?.let { addQueryParameter("createdAtSince", it) }
                status.apiValue?.let { addQueryParameter("status[]", it) }
                if (query.isNotBlank()) {
                    addQueryParameter("title", query.trim())
                    addQueryParameter("order[relevance]", "desc")
                } else {
                    addQueryParameter("order[${order.param}]", if (order.descending) "desc" else "asc")
                }
            }
            .build()
        val response: MdListResponse<MdManga> = get(url)
        return MangaPage(
            items = response.data.map { it.toManga() },
            total = response.total,
            offset = response.offset,
        )
    }

    /**
     * Busca una obra por título en todo MangaDex (en cualquier idioma, aunque no tenga capítulos en
     * español): sirve para saber de qué país es, si es +18 y su número en MyAnimeList.
     */
    suspend fun lookup(title: String, limit: Int = 10): List<MdLookup> {
        val url = baseUrl.newBuilder()
            .addPathSegment("manga")
            .addQueryParameter("limit", limit.toString())
            .addQueryParameter("title", title.trim())
            .addQueryParameter("order[relevance]", "desc")
            .addQueryParameter("includes[]", "cover_art")
            .apply { ALL_RATINGS.forEach { addQueryParameter("contentRating[]", it) } }
            .build()
        val response: MdListResponse<MdManga> = get(url)
        return response.data.map { md ->
            val spanish = md.attributes.altTitles.mapNotNull { alt ->
                (alt as? JsonObject)?.let { o -> (o["es-la"] ?: o["es"])?.jsonPrimitive?.contentOrNull }
            }.filter { it.isNotBlank() }.distinct()
            MdLookup(md.toManga(), md.attributes.contentRating, spanish)
        }
    }

    suspend fun getManga(id: String): Manga {
        val url = baseUrl.newBuilder()
            .addPathSegments("manga/$id")
            .addQueryParameter("includes[]", "cover_art")
            .addQueryParameter("includes[]", "author")
            .addQueryParameter("includes[]", "artist")
            .build()
        val response: MdEntityResponse<MdManga> = get(url)
        return response.data.toManga()
    }

    /** Todos los capítulos en español que se pueden leer dentro de la app. */
    suspend fun getChapters(mangaId: String): List<Chapter> {
        val result = mutableListOf<Chapter>()
        var offset = 0
        while (true) {
            val url = baseUrl.newBuilder()
                .addPathSegments("manga/$mangaId/feed")
                .addQueryParameter("limit", FEED_PAGE_SIZE.toString())
                .addQueryParameter("offset", offset.toString())
                .addQueryParameter("includes[]", "scanlation_group")
                .addQueryParameter("order[volume]", "desc")
                .addQueryParameter("order[chapter]", "desc")
                .apply {
                    SPANISH.forEach { addQueryParameter("translatedLanguage[]", it) }
                    ALL_RATINGS.forEach { addQueryParameter("contentRating[]", it) }
                }
                .build()
            val page: MdListResponse<MdChapter> = get(url)
            page.data
                // Los capítulos "externos" (enlaces a webs oficiales) no tienen páginas en MangaDex.
                .filter { it.attributes.externalUrl == null && !it.attributes.isUnavailable && it.attributes.pages > 0 }
                .mapTo(result) { it.toChapter(mangaId) }
            offset += page.data.size
            if (page.data.isEmpty() || offset >= page.total) break
        }
        // Si MangaDex añade capítulos mientras se pagina, uno puede llegar dos veces.
        return result.distinctBy { it.id }.sortedWith(Chapters.descending)
    }

    /** Los capítulos en español publicados más recientemente (para detectar novedades). */
    suspend fun getLatestChapters(mangaId: String, limit: Int = 100): List<Chapter> {
        val url = baseUrl.newBuilder()
            .addPathSegments("manga/$mangaId/feed")
            .addQueryParameter("limit", limit.toString())
            .addQueryParameter("order[readableAt]", "desc")
            .apply {
                SPANISH.forEach { addQueryParameter("translatedLanguage[]", it) }
                ALL_RATINGS.forEach { addQueryParameter("contentRating[]", it) }
            }
            .build()
        val page: MdListResponse<MdChapter> = get(url)
        return page.data
            .filter { it.attributes.externalUrl == null && !it.attributes.isUnavailable && it.attributes.pages > 0 }
            .map { it.toChapter(mangaId) }
    }

    /**
     * Capítulos en español que de verdad se pueden leer (MangaDex marca como "disponibles en español"
     * muchas obras cuyos capítulos retiró por derechos de autor). Una sola petición por obra.
     */
    suspend fun getReadability(mangaId: String): Readability {
        val url = baseUrl.newBuilder()
            .addPathSegments("manga/$mangaId/aggregate")
            .apply { SPANISH.forEach { addQueryParameter("translatedLanguage[]", it) } }
            .build()
        val root: JsonObject = get(url)
        // "volumes" es un objeto, o una lista vacía si no hay nada.
        val chapters = (root["volumes"] as? JsonObject)?.values.orEmpty()
            .flatMap { volume -> ((volume as? JsonObject)?.get("chapters") as? JsonObject)?.values.orEmpty() }
            .mapNotNull { (it as? JsonObject)?.get("chapter")?.jsonPrimitive?.contentOrNull }
        val numbers = chapters.mapNotNull { it.toDoubleOrNull() }.distinct()
        return Readability(
            chapters = if (numbers.isEmpty()) chapters.size else numbers.size,
            first = numbers.minOrNull(),
            last = numbers.maxOrNull(),
        )
    }

    /** Capítulos en español publicados más recientemente en todo MangaDex (para "Novedades"). */
    suspend fun getRecentChapters(offset: Int = 0, limit: Int = 100): List<RecentChapter> {
        val url = baseUrl.newBuilder()
            .addPathSegment("chapter")
            .addQueryParameter("limit", limit.toString())
            .addQueryParameter("offset", offset.toString())
            .addQueryParameter("includeExternalUrl", "0")
            .addQueryParameter("order[readableAt]", "desc")
            .apply {
                SPANISH.forEach { addQueryParameter("translatedLanguage[]", it) }
                ContentPrefs.ratings().forEach { addQueryParameter("contentRating[]", it) }
            }
            .build()
        val page: MdListResponse<MdChapter> = get(url)
        return page.data.filter { it.attributes.pages > 0 && !it.attributes.isUnavailable }.mapNotNull { chapter ->
            val mangaId = chapter.relationships.firstOrNull { it.type == "manga" }?.id ?: return@mapNotNull null
            RecentChapter(mangaId, chapter.attributes.chapter, chapter.attributes.readableAt ?: chapter.attributes.publishAt)
        }
    }

    /** Varias obras de una vez (máx. 100), opcionalmente ordenadas por número de seguidores. */
    suspend fun getMangaBatch(
        ids: List<String>,
        byPopularity: Boolean = false,
        ratings: List<String> = ContentPrefs.ratings(),
    ): List<Manga> {
        if (ids.isEmpty()) return emptyList()
        val url = baseUrl.newBuilder()
            .addPathSegment("manga")
            .addQueryParameter("limit", ids.size.coerceAtMost(100).toString())
            .addQueryParameter("includes[]", "cover_art")
            .apply {
                ids.take(100).forEach { addQueryParameter("ids[]", it) }
                ratings.forEach { addQueryParameter("contentRating[]", it) }
                if (byPopularity) addQueryParameter("order[followedCount]", "desc")
            }
            .build()
        val response: MdListResponse<MdManga> = get(url)
        return response.data.map { it.toManga() }
    }

    /** Seguidores de cada obra (máx. 100 por llamada). */
    suspend fun getFollows(ids: List<String>): Map<String, Int> {
        if (ids.isEmpty()) return emptyMap()
        val url = baseUrl.newBuilder()
            .addPathSegments("statistics/manga")
            .apply { ids.take(100).forEach { addQueryParameter("manga[]", it) } }
            .build()
        val response: JsonObject = get(url)
        val stats = response["statistics"] as? JsonObject ?: return emptyMap()
        return stats.mapNotNull { (id, value) ->
            val follows = (value as? JsonObject)?.get("follows")?.jsonPrimitive?.contentOrNull?.toIntOrNull()
            follows?.let { id to it }
        }.toMap()
    }

    /** URLs de las imágenes de un capítulo. [dataSaver] = imágenes comprimidas (ocupan menos). */
    suspend fun getPageUrls(chapterId: String, dataSaver: Boolean): List<String> {
        val url = baseUrl.newBuilder().addPathSegments("at-home/server/$chapterId").build()
        val response: MdAtHomeResponse = get(url)
        val chapter = response.chapter
        return if (dataSaver && chapter.dataSaver.isNotEmpty()) {
            chapter.dataSaver.map { "${response.baseUrl}/data-saver/${chapter.hash}/$it" }
        } else {
            chapter.data.map { "${response.baseUrl}/data/${chapter.hash}/$it" }
        }
    }

    /** Géneros y temáticas disponibles para filtrar, ya traducidos. */
    suspend fun getGenres(): List<Genre> {
        val url = baseUrl.newBuilder().addPathSegments("manga/tag").build()
        val response: MdListResponse<MdTag> = get(url)
        return response.data
            .filter { it.attributes.group == "genre" || it.attributes.group == "theme" || it.attributes.group == "content" }
            .mapNotNull { tag ->
                val english = tag.attributes.name.localized("en") ?: return@mapNotNull null
                val spanish = GenreNames.spanishOrNull(english) ?: return@mapNotNull null
                Genre(tag.id, spanish, adult = GenreNames.isAdult(english))
            }
            .sortedBy { it.name }
    }

    private suspend inline fun <reified T> get(url: HttpUrl): T = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(url).build()
        var attempt = 0
        var response = client.newCall(request).execute()
        // Si MangaDex pide calma, se espera un momento y se reintenta (hasta 3 veces).
        while (response.code == 429 && attempt < 3) {
            val wait = response.header("Retry-After")?.toLongOrNull()?.times(1000) ?: (1000L shl attempt)
            response.close()
            attempt++
            kotlinx.coroutines.delay(wait.coerceIn(500, 5000))
            response = client.newCall(request).execute()
        }
        response.use {
            if (!it.isSuccessful) {
                throw IOException(
                    when (it.code) {
                        429 -> "MangaDex está limitando las peticiones. Espera unos segundos."
                        404 -> "No se encontró en MangaDex."
                        else -> "Error de MangaDex (${it.code})."
                    },
                )
            }
            json.decodeFromString<T>(it.body.string())
        }
    }

    private fun MdManga.toManga(): Manga {
        val cover = relationships.firstOrNull { it.type == "cover_art" }
            ?.attributes?.get("fileName")?.jsonPrimitive?.contentOrNull
        val people = relationships
            .filter { it.type == "author" || it.type == "artist" }
            .mapNotNull { it.attributes?.get("name")?.jsonPrimitive?.contentOrNull }
            .distinct()
        return Manga(
            id = id,
            title = pickTitle(attributes),
            coverUrl = cover?.let { "https://uploads.mangadex.org/covers/$id/$it.512.jpg" },
            description = cleanDescription(
                attributes.description.localized("es-la")
                    ?: attributes.description.localized("es")
                    ?: attributes.description.localized("en")
                    ?: "",
            ),
            status = attributes.status,
            year = attributes.year,
            originalLanguage = attributes.originalLanguage,
            genres = attributes.tags.mapNotNull { tag ->
                tag.attributes.name.localized("en")?.let(GenreNames::spanishOrNull)
            },
            authors = people,
            altTitles = searchTitles(attributes),
            contentRating = attributes.contentRating,
            malId = (attributes.links as? kotlinx.serialization.json.JsonObject)
                ?.get("mal")?.jsonPrimitive?.contentOrNull?.trim()?.toIntOrNull(),
        )
    }

    /** Título original y alternativos en español, inglés y romanizados (sin repetir, máx. 12). */
    private fun searchTitles(attributes: MdMangaAttributes): List<String> {
        val langs = setOf("es-la", "es", "en", "ja-ro", "ko-ro", "zh-ro")
        val values = buildList {
            (attributes.title as? JsonObject)?.values?.forEach { v -> v.jsonPrimitive.contentOrNull?.let(::add) }
            attributes.altTitles.forEach { alt ->
                (alt as? JsonObject)?.forEach { (lang, v) -> if (lang in langs) v.jsonPrimitive.contentOrNull?.let(::add) }
            }
        }
        return values.filter { it.isNotBlank() }.distinct().take(12)
    }

    private fun MdChapter.toChapter(mangaId: String) = Chapter(
        id = id,
        mangaId = mangaId,
        number = attributes.chapter,
        volume = attributes.volume,
        title = attributes.title,
        language = attributes.translatedLanguage ?: "es",
        groups = relationships
            .filter { it.type == "scanlation_group" }
            .mapNotNull { it.attributes?.get("name")?.jsonPrimitive?.contentOrNull },
        pages = attributes.pages,
        publishedAt = attributes.readableAt ?: attributes.publishAt,
    )

    private fun pickTitle(attributes: MdMangaAttributes): String {
        val alt = attributes.altTitles
        return alt.firstLocalized("es-la")
            ?: alt.firstLocalized("es")
            ?: attributes.title.localized("en")
            ?: alt.firstLocalized("en")
            ?: attributes.title.firstValue()
            ?: "Sin título"
    }

    companion object {
        const val PAGE_SIZE = 30
        private const val FEED_PAGE_SIZE = 500
        private val SPANISH = listOf("es-la", "es")
        /** Para los capítulos de una obra concreta (si ya la tienes, se lee aunque sea +18). */
        private val ALL_RATINGS = ContentPrefs.ALL_RATINGS

        private fun JsonElement?.localized(lang: String): String? =
            (this as? JsonObject)?.get(lang)?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }

        private fun JsonElement?.firstValue(): String? =
            (this as? JsonObject)?.values?.firstOrNull()?.jsonPrimitive?.contentOrNull

        private fun List<JsonElement>.firstLocalized(lang: String): String? =
            firstNotNullOfOrNull { it.localized(lang) }

        /** Quita el formato Markdown de MangaDex (enlaces, negritas, separadores). */
        fun cleanDescription(raw: String): String = raw
            .replace(Regex("\\[([^\\]]*)]\\([^)]*\\)"), "$1")
            .replace(Regex("\\*\\*|__"), "")
            .lines()
            .filterNot { line -> line.trim().let { it.startsWith("---") || it.startsWith("___") } }
            .joinToString("\n")
            .replace(Regex("\n{3,}"), "\n\n")
            .trim()
    }
}

object Chapters {
    /** Del más nuevo al más antiguo. */
    val descending: Comparator<Chapter> = compareByDescending<Chapter> { it.numberValue ?: -1.0 }
        .thenBy { it.language }

    /**
     * Siguiente capítulo para leer: el primero con número mayor. Si hay varias traducciones
     * del mismo número, se prefiere la del mismo grupo/idioma que se estaba leyendo.
     */
    fun next(all: List<Chapter>, current: Chapter): Chapter? {
        val number = current.numberValue ?: return null
        val candidates = all.filter { (it.numberValue ?: return@filter false) > number }
        val nextNumber = candidates.minOfOrNull { it.numberValue!! } ?: return null
        return candidates.filter { it.numberValue == nextNumber }.preferSimilarTo(current)
    }

    fun previous(all: List<Chapter>, current: Chapter): Chapter? {
        val number = current.numberValue ?: return null
        val candidates = all.filter { (it.numberValue ?: return@filter false) < number }
        val prevNumber = candidates.maxOfOrNull { it.numberValue!! } ?: return null
        return candidates.filter { it.numberValue == prevNumber }.preferSimilarTo(current)
    }

    fun first(all: List<Chapter>): Chapter? {
        val min = all.mapNotNull { it.numberValue }.minOrNull()
        return if (min == null) all.lastOrNull() else all.filter { it.numberValue == min }.preferLatinAmerican()
    }

    private fun List<Chapter>.preferSimilarTo(current: Chapter): Chapter? =
        firstOrNull { it.groups == current.groups && it.language == current.language }
            ?: firstOrNull { it.language == current.language }
            ?: firstOrNull()

    private fun List<Chapter>.preferLatinAmerican(): Chapter? =
        firstOrNull { it.language == "es-la" } ?: firstOrNull()
}
