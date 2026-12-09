package com.mangamanhwa.app.data

/** Obra tal y como la usa la app (independiente de la fuente). */
@kotlinx.serialization.Serializable
data class Manga(
    val id: String,
    val title: String,
    val coverUrl: String?,
    val description: String,
    val status: String?,
    val year: Int?,
    val originalLanguage: String?,
    val genres: List<String>,
    val authors: List<String>,
    /** Nombre de la fuente si viene de una extensión (null = MangaDex). */
    val sourceName: String? = null,
    /** Otros títulos de la obra (en otros idiomas), para ordenar bien las búsquedas. */
    val altTitles: List<String> = emptyList(),
    /** Número de la obra en MyAnimeList (MangaDex lo indica en muchas obras). */
    val malId: Int? = null,
    /** Clasificación de edad de MangaDex (safe, suggestive, erotica, pornographic); null si no se sabe. */
    val contentRating: String? = null,
) {
    /** Obra para adultos según MangaDex (erótica o pornográfica). Las de extensiones se miran en ExtMeta. */
    val adult: Boolean get() = contentRating == "erotica" || contentRating == "pornographic"

    /** Manga (japonés), Manhwa (coreano) o Manhua (chino); null si no se sabe. */
    val kind: String?
        get() = kindOf(originalLanguage)
}

/**
 * Obras de la lista de MyAnimeList que aún no tienen dónde leerse ("mal:<número>"): están en la
 * biblioteca con su estado y su progreso, sin fuente, hasta que se les asigna una.
 */
object MalIds {
    private const val PREFIX = "mal:"

    fun of(malId: Int) = "$PREFIX$malId"

    fun isMal(id: String) = id.startsWith(PREFIX)

    fun parse(id: String): Int? = if (isMal(id)) id.removePrefix(PREFIX).toIntOrNull() else null
}

/** Es una obra de MangaDex (ni de una extensión, ni sin fuente, ni una identidad de Shiori). */
fun isMangaDexId(id: String) =
    !com.mangamanhwa.app.data.extensions.ExtIds.isExt(id) && !MalIds.isMal(id) && !com.mangamanhwa.app.data.works.WorkIds.isWork(id)

/** El identificador es de una fuente de lectura (MangaDex o una extensión), no de una obra sin fuente. */
fun hasReadingSource(id: String) = !MalIds.isMal(id) && !com.mangamanhwa.app.data.works.WorkIds.isWork(id)

/** Una obra encontrada en MangaDex por su título, con su clasificación de edad. */
data class MdLookup(
    val manga: Manga,
    val contentRating: String?,
    /** Sus títulos en español (los que usan las webs en español). */
    val spanishTitles: List<String> = emptyList(),
) {
    /** MangaDex la marca como erótica o pornográfica. */
    val adult: Boolean get() = contentRating == "erotica" || contentRating == "pornographic"
}

/** Idiomas originales de manga, manhwa y manhua (lo único que muestra Shiori). */
val ASIAN_ORIGINS = setOf("ja", "ko", "zh", "zh-hk")

fun kindOf(originalLanguage: String?): String? = when (originalLanguage) {
    "ja" -> "Manga"
    "ko" -> "Manhwa"
    "zh", "zh-hk" -> "Manhua"
    else -> null
}

fun isVerticalLanguage(originalLanguage: String?): Boolean =
    originalLanguage == "ko" || originalLanguage == "zh" || originalLanguage == "zh-hk"

data class Chapter(
    val id: String,
    val mangaId: String,
    val number: String?,
    val volume: String?,
    val title: String?,
    val language: String,
    val groups: List<String>,
    val pages: Int,
    val publishedAt: String?,
) {
    val numberValue: Double? get() = number?.toDoubleOrNull()

    val displayName: String
        get() = buildString {
            append(if (number != null) "Capítulo $number" else "Oneshot")
            if (!title.isNullOrBlank()) append(" · ").append(title)
        }

    val languageLabel: String
        get() = if (language == "es-la" || language == "es-419") "ES-LA" else "ES"
}

enum class ReadingStatus(val label: String) {
    READING("Leyendo"),
    PLANNED("Plan para leer"),
    COMPLETED("Completado"),
    PAUSED("Pausado"),
    DROPPED("Abandonado");

    companion object {
        fun from(name: String?): ReadingStatus =
            entries.firstOrNull { it.name == name } ?: PLANNED

        /** Orden por defecto de las secciones de la biblioteca. */
        val DEFAULT_ORDER = listOf(READING, PAUSED, PLANNED, COMPLETED, DROPPED)

        /** Lee un orden guardado ("READING,PAUSED,..."); completa lo que falte con el orden por defecto. */
        fun parseOrder(saved: String?): List<ReadingStatus> {
            val parsed = saved.orEmpty().split(',').mapNotNull { n -> entries.firstOrNull { it.name == n.trim() } }.distinct()
            return parsed + DEFAULT_ORDER.filter { it !in parsed }
        }
    }
}

/** Secciones de la pantalla de Inicio (el usuario elige su orden y cuáles ver). */
enum class HomeSection(val label: String) {
    CONTINUE("Continuar leyendo"),
    MY_LIST("Mi lista"),
    DISCOVER("Descubrimiento inteligente"),
    TOP10("Top 10 de hoy"),
    LIBRARY_NEWS("Nuevos capítulos de tu biblioteca"),
    UPDATES("Últimas actualizaciones"),
    GENRES("Explorar por género"),
    ;

    companion object {
        val DEFAULT_ORDER = entries.toList()

        /** Lee un orden guardado; lo que falte (secciones nuevas) se añade al final. */
        fun parseOrder(saved: String?): List<HomeSection> {
            val parsed = saved.orEmpty().split(',').mapNotNull { n -> entries.firstOrNull { it.name == n.trim() } }.distinct()
            return parsed + DEFAULT_ORDER.filter { it !in parsed }
        }

        fun parseSet(saved: String?): Set<HomeSection> =
            saved.orEmpty().split(',').mapNotNull { n -> entries.firstOrNull { it.name == n.trim() } }.toSet()
    }
}

enum class ReaderMode(val label: String) {
    AUTO("Automático"),
    PAGED_RTL("Páginas (derecha a izquierda)"),
    PAGED_LTR("Páginas (izquierda a derecha)"),
    VERTICAL("Scroll vertical");

    companion object {
        fun from(name: String?): ReaderMode = entries.firstOrNull { it.name == name } ?: AUTO
    }
}

enum class SortOrder(val label: String, val param: String, val descending: Boolean = true) {
    POPULAR("Populares", "followedCount"),
    LATEST("Actualizados", "latestUploadedChapter"),
    RATING("Mejor valorados", "rating"),
    NEWEST("Nuevos", "createdAt"),
    ALPHABETICAL("A–Z", "title", descending = false),
}

/** Estado de publicación de la obra (filtro de Explorar). */
enum class PublicationStatus(val label: String, val apiValue: String?) {
    ANY("Cualquier estado", null),
    ONGOING("En emisión", "ongoing"),
    COMPLETED("Completado", "completed"),
    HIATUS("En pausa", "hiatus"),
    CANCELLED("Cancelado", "cancelled"),
}

enum class ComicKind(val label: String, val languages: List<String>) {
    // "Todos" = manga + manhwa + manhua: los cómics occidentales no se muestran.
    ALL("Todos", listOf("ja", "ko", "zh", "zh-hk")),
    MANGA("Manga", listOf("ja")),
    MANHWA("Manhwa", listOf("ko")),
    MANHUA("Manhua", listOf("zh", "zh-hk")),
}

/** [adult]: solo se muestra con el contenido +18 activado. */
data class Genre(val id: String, val name: String, val adult: Boolean = false)

/**
 * Contenido para adultos: solo se muestra si el usuario confirmó que tiene 18 años o más (Ajustes).
 * Se lee desde la red y las extensiones, por eso vive aquí y no solo en los ajustes.
 */
object ContentPrefs {
    /** El usuario confirmó en Ajustes que tiene 18 años o más (permite usar el botón "+18"). */
    val adult = kotlinx.coroutines.flow.MutableStateFlow(false)

    /**
     * Botón "+18" de Explorar: aunque esté permitido, el contenido para adultos solo se ve al
     * activarlo. Apagado en una instalación nueva; luego se recuerda (ajuste "show_adult").
     */
    val showAdult = kotlinx.coroutines.flow.MutableStateFlow(false)

    /** Modo estricto (ajuste "adult_mode"): con el botón "+18" apagado se ocultan también las obras sin clasificar. */
    val strict = kotlinx.coroutines.flow.MutableStateFlow(false)

    /** Selector +18 en «Solo +18»: solo se muestran obras clasificadas como para adultos con seguridad. */
    val onlyAdult = kotlinx.coroutines.flow.MutableStateFlow(false)

    val ALL_RATINGS = listOf("safe", "suggestive", "erotica", "pornographic")
    val ADULT_RATINGS = listOf("erotica", "pornographic")
    val SAFE_RATINGS = listOf("safe", "suggestive")

    /** Se está mostrando contenido para adultos ahora mismo. */
    val adultNow: Boolean get() = adult.value && showAdult.value

    /** Clasificaciones de MangaDex que se piden al buscar. */
    fun ratings(): List<String> = if (adultNow) ALL_RATINGS else SAFE_RATINGS

    /**
     * Clasificaciones que se piden al buscar en Explorar: en «Solo +18», solo las de adultos (así no
     * se piden obras que luego se ocultarían). El resto de consultas (biblioteca, fichas) usa [ratings].
     */
    fun searchRatings(): List<String> = if (adultNow && onlyAdult.value) ADULT_RATINGS else ratings()
}

data class MangaPage(val items: List<Manga>, val total: Int, val offset: Int) {
    val hasMore: Boolean get() = offset + items.size < total
}

/**
 * Capítulos en español que se pueden leer de verdad en una obra.
 * [first]/[last]: números del primer y último capítulo disponibles.
 */
data class Readability(val chapters: Int, val first: Double?, val last: Double?) {
    val hasChapters: Boolean get() = chapters > 0

    /**
     * Le falta el principio (p. ej. solo quedan los capítulos 115–122) o la mayor parte:
     * casi siempre porque MangaDex retiró el resto por derechos de autor.
     */
    val isIncomplete: Boolean
        get() = (first != null && first > 1.0) || (last != null && last >= 10 && chapters < last * 0.5)

    fun isShown(showIncomplete: Boolean) = hasChapters && (showIncomplete || !isIncomplete)

    val label: String get() = if (chapters == 1) "1 cap." else "$chapters caps."
}

/** Un capítulo recién publicado en español, de cualquier obra (para "Novedades"). */
data class RecentChapter(val mangaId: String, val number: String?, val publishedAt: String?)
