package com.mangamanhwa.app.data.extensions

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert
import com.mangamanhwa.app.data.Manga
import com.mangamanhwa.app.data.MdLookup
import com.mangamanhwa.app.data.local.AppDatabase
import com.mangamanhwa.app.data.remote.MangaDexApi
import com.mangamanhwa.app.ui.explore.normalizeTitle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import java.text.Normalizer
import java.util.concurrent.ConcurrentHashMap

/**
 * Si una obra es para adultos, solo con clasificaciones fiables: SÍ (MangaDex la clasifica como
 * erótica o pornográfica, o la fuente la etiqueta como hentai, porno, smut, erótico, adulto o +18), NO (MangaDex la clasifica
 * para todo público o sugerente) o DESCONOCIDO (no se sabe: se muestra con normalidad). Romance,
 * ecchi, violencia o gore no la hacen +18 por sí solos.
 */
object AdultRating {
    const val UNKNOWN = -1
    const val NO = 0
    const val YES = 1

    /**
     * Etiquetas de contenido sexual explícito (comparadas enteras, sin tildes): hentai, pornografía, smut,
     * erótico. Bastan para que la obra sea +18.
     */
    private val EXPLICIT = setOf(
        "hentai", "porn", "porno", "pornographic", "pornografico", "pornografia", "smut",
        "erotica", "erotico", "erotic", "erotismo", "erotica explicita", "contenido sexual explicito",
        "sexo explicito", "explicit sex", "explicit sexual content",
    )

    /**
     * Etiquetas genéricas (auditoría v1.0.62 §11): «Adulto», «+18», «+19», «Sexual», «Contenido sexual».
     * Las fuentes las ponen tanto a obras sexuales como a obras solo violentas o de temas duros (Berserk,
     * Vagabond), así que por sí solas no deciden: manda MangaDex si conoce la obra; si no, el contexto.
     */
    private val GENERIC = setOf(
        "adulto", "adultos", "adult", "+18", "18+", "r18", "r-18", "r 18",
        // Clasificación coreana para adultos (19 años).
        "+19", "19+", "r19", "r-19", "r 19",
        "sexual", "contenido sexual", "contenido para adultos",
    )

    /** Indicios sexuales claros que, junto a una etiqueta genérica, la hacen +18. */
    private val SEXUAL_HINTS = setOf("sexual", "contenido sexual", "sexo", "lolicon", "shotacon")

    /**
     * Indicios sugerentes (auditoría v1.0.74 §5): ecchi, desnudos o romance adulto no prueban contenido
     * sexual explícito. Con una etiqueta genérica dejan la obra sin clasificar (no +18).
     */
    private val SUGGESTIVE = setOf(
        "ecchi", "desnudos", "desnudo", "desnudez", "nudity", "nudez", "fan service", "fanservice", "mature romance",
        "romance adulto", "yaoi", "yuri", "boys love", "girls love", "harem",
    )

    /** Demografías: no son clasificaciones de contenido. */
    private val DEMOGRAPHIC = setOf("seinen", "josei", "shounen", "shonen", "shoujo", "shojo")

    /** Violencia gráfica. */
    private val VIOLENCE = setOf("gore", "violencia", "violento", "violence", "sangre", "violencia grafica", "graphic violence")

    /** Advertencias de madurez, violencia o temas duros (no sexuales). */
    private val MATURE_CONTEXT = setOf(
        "gore", "violencia", "violento", "violence", "sangre", "seinen", "madura", "maduro", "mature",
        "psicologico", "psychological", "horror", "terror", "tragedia", "tragedy", "militar", "military",
        "guerra", "war", "crimen", "crime", "drogas", "artes marciales", "martial arts", "samurai", "historico",
        "historical", "supervivencia", "survival", "suicidio",
    )

    /** Qué dicen las etiquetas de la fuente sobre el contenido para adultos. */
    enum class Evidence { EXPLICIT, GENERIC_SEXUAL, GENERIC_MATURE, NONE }

    /**
     * Lo que indica cada etiqueta, por separado (auditoría v1.0.74 §5): sexual explícito, erótica fiable
     * (de MangaDex o MyAnimeList), sugerente, violencia gráfica, madurez general, demografía o nada.
     * Solo lo sexual explícito y la erótica fiable hacen una obra +18.
     */
    enum class Signal(val label: String) {
        EXPLICIT_SEXUAL("Sexual explícito"),
        RELIABLE_EROTICA("Erótica según una clasificación fiable"),
        SUGGESTIVE("Sugerente (ecchi, desnudos…)"),
        GRAPHIC_VIOLENCE("Violencia gráfica"),
        GENERAL_MATURE("Madurez general («Adulto», «+18», temas duros)"),
        DEMOGRAPHIC("Demografía (seinen, josei…)"),
    }

    fun signals(genres: List<String>, mangaDexRating: String? = null, malAdult: Boolean? = null): Set<Signal> {
        val tags = genres.mapTo(HashSet()) { simple(it) }
        return buildSet {
            if (tags.any { it in EXPLICIT } || mangaDexRating == "pornographic") add(Signal.EXPLICIT_SEXUAL)
            if (mangaDexRating == "erotica" || malAdult == true) add(Signal.RELIABLE_EROTICA)
            if (tags.any { it in SUGGESTIVE } || mangaDexRating == "suggestive") add(Signal.SUGGESTIVE)
            if (tags.any { it in VIOLENCE }) add(Signal.GRAPHIC_VIOLENCE)
            if (tags.any { it in GENERIC || it in MATURE_CONTEXT && it !in VIOLENCE && it !in DEMOGRAPHIC }) add(Signal.GENERAL_MATURE)
            if (tags.any { it in DEMOGRAPHIC }) add(Signal.DEMOGRAPHIC)
        }
    }

    fun evidence(genres: List<String>): Evidence {
        val tags = genres.mapTo(HashSet()) { simple(it) }
        if (tags.any { it in EXPLICIT }) return Evidence.EXPLICIT
        if (tags.none { it in GENERIC }) return Evidence.NONE
        // «Sexual» o «Contenido sexual» ya son indicios sexuales por sí mismos.
        if (tags.any { it in SEXUAL_HINTS }) return Evidence.GENERIC_SEXUAL
        // «Adulto» con ecchi o desnudos (sugerente), violencia, seinen, psicológico… y ningún indicio sexual
        // claro: madurez, no sexo explícito (Berserk, Vagabond).
        if (tags.any { it in SUGGESTIVE || it in MATURE_CONTEXT || it in DEMOGRAPHIC }) return Evidence.GENERIC_MATURE
        // «Adulto» sin más contexto: por prudencia, +18 (salvo que MangaDex o MyAnimeList digan otra cosa).
        return Evidence.GENERIC_SEXUAL
    }

    /** Solo hay etiquetas genéricas: conviene preguntar a MangaDex (una vez). */
    fun onlyGeneric(genres: List<String>): Boolean =
        evidence(genres).let { it == Evidence.GENERIC_SEXUAL || it == Evidence.GENERIC_MATURE }

    /**
     * Clasificación de tres estados. Por orden: MangaDex erótica/pornográfica → +18; etiqueta explícita →
     * +18; MangaDex segura/sugerente → no adulta (aunque la fuente ponga «Adulto»); etiqueta genérica con
     * indicios sexuales (o sin contexto) → +18; genérica con solo violencia o temas duros → desconocida
     * (se ve en el modo equilibrado, se oculta en el estricto y no sale en «Solo +18»).
     */
    fun of(mangaDexRating: String?, genres: List<String>): Int {
        if (mangaDexRating == "erotica" || mangaDexRating == "pornographic") return YES
        val evidence = evidence(genres)
        if (evidence == Evidence.EXPLICIT) return YES
        if (mangaDexRating == "safe" || mangaDexRating == "suggestive") return NO
        return if (evidence == Evidence.GENERIC_SEXUAL) YES else UNKNOWN
    }

    private fun simple(text: String) =
        Normalizer.normalize(text.lowercase().trim(), Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "")

    fun label(rating: Int) = when (rating) {
        YES -> "+18"
        NO -> "No adulto"
        else -> "Clasificación desconocida"
    }
}

/**
 * Lo que se sabe de una obra de extensión tras comprobarla: de qué país es, sus géneros, su número
 * en MyAnimeList y su clasificación +18 ([rating], ver [AdultRating]). [adult]: sus géneros
 * parecen de adultos (dato antiguo e impreciso: no se usa para ocultar). Los listados de las
 * fuentes solo traen título y portada.
 */
data class ExtMeta(
    val adult: Boolean,
    val originalLanguage: String?,
    val genres: List<String>,
    val malId: Int?,
    val rating: Int = AdultRating.UNKNOWN,
    /** Idioma original según MangaDex (fiable). [originalLanguage] puede venir de las etiquetas de la fuente. */
    val mdOrigin: String? = null,
    val mdChecked: Boolean = false,
    val mdCover: String? = null,
    /** Entradas (capítulos) en español según la fuente; -1 = sin comprobar. */
    val chapters: Int = -1,
    val chaptersAt: Long = 0,
    /** [rating] lo decidió MyAnimeList (auditoría v1.0.74 §4): una etiqueta genérica no lo cambia. */
    val malRated: Boolean = false,
) {
    /** Se oculta con el botón +18 apagado. */
    val isAdult: Boolean get() = rating == AdultRating.YES

    /** Manga, manhwa, manhua, incompatible o sin clasificar (sin contar las correcciones del usuario). */
    val format: com.mangamanhwa.app.data.WorkFormat
        get() = com.mangamanhwa.app.data.FormatClassifier.classify(mdOrigin, genres)

    /**
     * Solo lo que dicen las etiquetas de la propia fuente (auditoría v1.0.74 §2): el país y el número de
     * MyAnimeList de MangaDex se averiguan buscando por el título, y una novela con el mismo título que su
     * manhwa recibiría los del manhwa. Null = la fuente no lo dice.
     */
    val ownFormat: com.mangamanhwa.app.data.WorkFormat?
        get() = com.mangamanhwa.app.data.FormatClassifier.classify(null, genres).takeIf { it.known }
}

@Entity(tableName = "ext_meta")
data class ExtMetaEntity(
    @PrimaryKey val mangaId: String,
    val adult: Boolean,
    val originalLanguage: String?,
    /** Separados por "|". */
    val genres: String,
    val malId: Int?,
    val checkedAt: Long,
    /** Ver [AdultRating]. */
    @ColumnInfo(defaultValue = "-1") val rating: Int = AdultRating.UNKNOWN,
    /** Idioma original según MangaDex (fiable), si se encontró la obra allí. */
    val mdOrigin: String? = null,
    /** Ya se buscó en MangaDex (aunque no se encontrara): no se vuelve a buscar. */
    @ColumnInfo(defaultValue = "0") val mdChecked: Boolean = false,
    /** Portada de MangaDex, por si la de la fuente falta o no carga. */
    val mdCover: String? = null,
    /** Entradas (capítulos) en español que da la fuente; -1 = sin comprobar. */
    @ColumnInfo(defaultValue = "-1") val chapters: Int = -1,
    @ColumnInfo(defaultValue = "0") val chaptersAt: Long = 0,
    @ColumnInfo(defaultValue = "0") val malRated: Boolean = false,
) {
    fun toMeta() = ExtMeta(
        adult,
        originalLanguage,
        genres.split('|').filter { it.isNotBlank() },
        malId,
        // Las guardadas antes de la clasificación de tres estados: se deduce de sus etiquetas.
        rating.takeIf { it != AdultRating.UNKNOWN } ?: AdultRating.of(null, genres.split('|')),
        mdOrigin = mdOrigin,
        mdChecked = mdChecked,
        mdCover = mdCover,
        chapters = chapters,
        chaptersAt = chaptersAt,
        malRated = malRated,
    )
}

@Dao
interface ExtMetaDao {
    @Query("SELECT * FROM ext_meta WHERE mangaId = :mangaId")
    suspend fun get(mangaId: String): ExtMetaEntity?

    @Upsert
    suspend fun upsert(entity: ExtMetaEntity)

    @Query("SELECT * FROM ext_meta WHERE rating = 1")
    suspend fun adultRated(): List<ExtMetaEntity>

    /** Olvida el país "japonés" guardado (ver [com.mangamanhwa.app.data.MangaRepository.repairGuessedOrigins]). */
    @Query("DELETE FROM ext_meta WHERE originalLanguage = 'ja'")
    suspend fun forgetJapanese()
}

/** Géneros que indican contenido sexual (como los ponen las fuentes en español e inglés). */
private val ADULT_WORDS = listOf(
    "hentai", "smut", "ecchi", "erotic", "erotismo", "adulto", "adult", "+18", "18+", "porn",
    "sexual", "lolicon", "shotacon", "desnudo", "nudity", "nudez", "sexo",
)

/** La obra tiene algún género de contenido sexual. */
fun isAdultGenres(genres: List<String>): Boolean = genres.any { genre ->
    val g = Normalizer.normalize(genre.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "")
    ADULT_WORDS.any { it in g } && "young adult" !in g
}

/** La obra de MangaDex que corresponde a estos títulos (cualquiera de sus títulos coincide). */
suspend fun MangaDexApi.findByTitle(titles: List<String>, maxQueries: Int = 2): MdLookup? {
    val names = titles.map(::normalizeTitle).filter { it.length >= 2 }.toSet()
    if (names.isEmpty()) return null
    for (query in titles.filter { it.isNotBlank() }.distinct().take(maxQueries)) {
        val found = lookup(query).firstOrNull { r ->
            (listOf(r.manga.title) + r.manga.altTitles).any { normalizeTitle(it) in names }
        }
        if (found != null) return found
    }
    return null
}

/**
 * Comprueba las obras de extensión que se ven en pantalla (pocas a la vez) y guarda el resultado,
 * así cada obra se comprueba una sola vez.
 */
/** Búsqueda de la portada de una obra cuyo listado no la trae (la ficha sí suele traerla). */
enum class CoverLookup {
    /** Se está pidiendo la ficha. */
    LOADING,
    /** La fuente no tiene portada para esta obra. */
    NONE,
    /** La consulta falló o tardó demasiado (no se repite sola en esta sesión). */
    FAILED,
}

/** Estado pasajero del recuento de capítulos de una obra (el resultado confirmado se guarda en [ExtMeta.chapters]). */
enum class ChapterProbe(val label: String) {
    CHECKING("Comprobando…"),
    ERROR("Error al consultar"),
    TIMEOUT("Sin respuesta"),
}

class ExtMetaStore(
    private val db: AppDatabase,
    private val catalog: ExtensionCatalog,
    private val api: MangaDexApi,
    private val formats: com.mangamanhwa.app.data.FormatStore? = null,
    private val malMeta: com.mangamanhwa.app.data.mal.MalMetaStore? = null,
) {
    private val dao get() = db.extMetaDao()
    private val _known = MutableStateFlow<Map<String, ExtMeta>>(emptyMap())

    /** Obras ya comprobadas (las que se han pedido en esta sesión). */
    val known: StateFlow<Map<String, ExtMeta>> = _known.asStateFlow()

    private val _chapterStatus = MutableStateFlow<Map<String, ChapterProbe>>(emptyMap())

    /**
     * Cómo va el recuento de capítulos de cada obra en esta sesión: consultando, con error o sin respuesta
     * a tiempo. Ni el error ni el tiempo agotado son "0 capítulos" (eso solo se guarda si se confirma).
     */
    val chapterStatus: StateFlow<Map<String, ChapterProbe>> = _chapterStatus.asStateFlow()

    private fun setProbe(id: String, probe: ChapterProbe?) =
        _chapterStatus.update { if (probe == null) it - id else it + (id to probe) }

    private val gate = Semaphore(MAX_PARALLEL)
    private val chapterGate = Semaphore(CHAPTER_PARALLEL)
    private val running = ConcurrentHashMap.newKeySet<String>()
    private val coverGate = Semaphore(COVER_PARALLEL)
    private val _covers = MutableStateFlow<Map<String, String>>(emptyMap())

    /** Portadas encontradas en la ficha de obras cuyo listado no las traía. */
    val covers: StateFlow<Map<String, String>> = _covers.asStateFlow()
    private val _coverLookup = MutableStateFlow<Map<String, CoverLookup>>(emptyMap())

    /** Cómo va la búsqueda de portada de cada obra sin portada en su listado (ver [CoverLookup]). */
    val coverLookup: StateFlow<Map<String, CoverLookup>> = _coverLookup.asStateFlow()

    /**
     * Busca la portada de una obra de extensión que no la trae en el listado, pidiendo su ficha (pocas a
     * la vez y solo de las tarjetas que se quedan a la vista). Una sola vez por obra en esta sesión.
     */
    suspend fun cover(manga: Manga): String? {
        if (!ExtIds.isExt(manga.id)) return manga.coverUrl
        manga.coverUrl?.let { return it }
        _covers.value[manga.id]?.let { return it }
        if (_coverLookup.value[manga.id] != null) return null
        _coverLookup.update { it + (manga.id to CoverLookup.LOADING) }
        var outcome = CoverLookup.FAILED
        try {
            val details = coverGate.withPermit { withTimeoutOrNull(COVER_TIMEOUT_MS) { catalog.details(manga.id, hint = manga) } }
            val url = details?.coverUrl ?: _known.value[manga.id]?.mdCover
            if (url != null) {
                _covers.update { it + (manga.id to url) }
                _coverLookup.update { it - manga.id }
                return url
            }
            if (details != null) outcome = CoverLookup.NONE
            return null
        } catch (e: CancellationException) {
            // Se dejó de ver: se podrá volver a pedir.
            _coverLookup.update { it - manga.id }
            throw e
        } catch (_: Exception) {
            return null
        } finally {
            _coverLookup.update { if (it[manga.id] == CoverLookup.LOADING) it + (manga.id to outcome) else it }
        }
    }
    private val _failed = MutableStateFlow<Set<String>>(emptySet())

    /** Obras cuya comprobación no se pudo hacer en esta sesión (sin internet, fuente caída…). */
    val failed: StateFlow<Set<String>> = _failed.asStateFlow()
    private val countingChapters = ConcurrentHashMap.newKeySet<String>()

    /** Lo guardado de esta obra, sin internet (null si aún no se comprobó). */
    suspend fun saved(mangaId: String): ExtMeta? =
        _known.value[mangaId] ?: dao.get(mangaId)?.toMeta()?.also { publish(mangaId, it) }

    /**
     * Comprueba la obra si hace falta (país, formato y clasificación +18). Si con lo que da la fuente no
     * basta, se pregunta una vez a MangaDex. Devuelve null si no se pudo (sin internet, fuente caída…).
     */
    suspend fun check(manga: Manga): ExtMeta? {
        if (!ExtIds.isExt(manga.id)) return null
        val previous = saved(manga.id)
        if (previous != null && !needsMangaDex(previous)) {
            // Ya comprobada: si es +18 o desconocida por las etiquetas y se sabe su número de MyAnimeList,
            // decide MyAnimeList (lo guardado o una consulta limitada).
            if (!needsMal(previous)) return previous
            val rated = withMal(previous)
            if (rated != previous) store(manga.id, rated)
            return rated
        }
        if (!running.add(manga.id)) return previous
        return try {
            val meta = gate.withPermit { fetch(manga, previous) }?.let { withMal(it) }
            if (meta != null) store(manga.id, meta)
            // Sin respuesta de la fuente o de MangaDex: queda sin clasificar en esta sesión (no se espera más).
            _failed.update { if (meta == null || needsMangaDex(meta)) it + manga.id else it - manga.id }
            meta ?: previous
        } finally {
            running.remove(manga.id)
        }
    }

    /**
     * Arreglo de una sola vez (auditoría v1.0.62 §11): las obras marcadas +18 solo por una etiqueta
     * genérica («Adulto», «+18», «+19») con las reglas anteriores vuelven a «sin clasificar» y se
     * comprueban de nuevo (con MangaDex) al verse. Las de etiqueta explícita no se tocan. Solo cambia
     * lo comprobado (una caché): ni la biblioteca ni el progreso. Devuelve cuántas se revisan.
     */
    suspend fun reviseGenericAdultRatings(): Int {
        val stale = dao.adultRated().filter { !it.malRated && AdultRating.evidence(it.genres.split('|')) != AdultRating.Evidence.EXPLICIT }
        stale.forEach { dao.upsert(it.copy(rating = AdultRating.UNKNOWN, mdChecked = false)) }
        if (stale.isNotEmpty()) _known.update { map -> map - stale.map { it.mangaId }.toSet() }
        return stale.size
    }

    /**
     * MyAnimeList puede decidir si es +18 (auditoría v1.0.74 §4-5): se conoce su número, aún no lo decidió,
     * y lo que hay no es seguro (+18 solo por etiquetas genéricas o por MangaDex, o desconocida). Las
     * etiquetas explícitas de la propia fuente (hentai, porno…) mandan siempre.
     */
    fun needsMal(meta: ExtMeta): Boolean =
        malMeta != null && meta.malId != null && !meta.malRated && meta.rating != AdultRating.NO &&
            AdultRating.evidence(meta.genres) != AdultRating.Evidence.EXPLICIT

    /** La clasificación de MyAnimeList, si se sabe (sin red si [network] es false). */
    private suspend fun withMal(meta: ExtMeta, network: Boolean = true): ExtMeta {
        if (!needsMal(meta)) return meta
        val id = meta.malId ?: return meta
        val store = malMeta ?: return meta
        val m = (if (network) store.get(id) else store.cached(id)) ?: return meta
        return meta.copy(rating = com.mangamanhwa.app.data.mal.MalAdult.rating(m), malRated = true)
    }

    /**
     * Arreglo de una sola vez (auditoría v1.0.74 §5): con las reglas nuevas, ecchi o desnudos junto a
     * «Adulto» ya no hacen +18; las +18 sin etiqueta explícita vuelven a comprobarse (MangaDex y, si se
     * sabe su número, MyAnimeList). Solo cambia lo comprobado (una caché).
     */
    suspend fun reviseAdultRatingsV1074(): Int = reviseGenericAdultRatings()

    /** Falta saber si es para adultos o su formato, y aún no se preguntó a MangaDex. */
    fun needsMangaDex(meta: ExtMeta) =
        !meta.mdChecked && (meta.rating == AdultRating.UNKNOWN || !meta.format.known || AdultRating.onlyGeneric(meta.genres))

    /** Se abrió la ficha completa: se guarda lo que trae (sin pedir nada más). */
    suspend fun record(manga: Manga) {
        if (!ExtIds.isExt(manga.id) || manga.genres.isEmpty()) return
        val previous = saved(manga.id)
        val fromGenres = AdultRating.of(null, manga.genres)
        val meta = ExtMeta(
            adult = isAdultGenres(manga.genres) || previous?.adult == true,
            originalLanguage = manga.originalLanguage ?: previous?.originalLanguage,
            genres = manga.genres,
            malId = previous?.malId ?: manga.malId,
            // Lo que ya se sabía (p. ej. por MangaDex) no se pierde; una etiqueta explícita lo hace +18.
            rating = when {
                AdultRating.evidence(manga.genres) == AdultRating.Evidence.EXPLICIT -> AdultRating.YES
                // Lo que dijeron MyAnimeList o MangaDex no lo cambia una etiqueta genérica («Adulto», «+18»).
                previous != null && previous.malRated -> previous.rating
                previous != null && previous.mdChecked && previous.rating != AdultRating.UNKNOWN -> previous.rating
                fromGenres != AdultRating.UNKNOWN -> fromGenres
                else -> previous?.rating ?: AdultRating.UNKNOWN
            },
            mdOrigin = previous?.mdOrigin,
            mdChecked = previous?.mdChecked ?: false,
            mdCover = previous?.mdCover,
            chapters = previous?.chapters ?: -1,
            chaptersAt = previous?.chaptersAt ?: 0,
            malRated = previous?.malRated == true && AdultRating.evidence(manga.genres) != AdultRating.Evidence.EXPLICIT,
        )
        // Sin país ni clasificación no se guarda: así la comprobación completa (con MangaDex) aún lo averigua.
        if (meta.originalLanguage == null && meta.rating == AdultRating.UNKNOWN && !meta.format.known) return
        if (meta != previous) store(manga.id, meta)
    }

    /**
     * Cuenta las entradas (capítulos) en español que da la fuente, si no se contaron hace poco. Pocas a la
     * vez y solo de las obras que se ven. Null si no se pudo (la fuente falló o tardó): eso no es "0 capítulos".
     */
    suspend fun checkChapters(manga: Manga): Int? {
        if (!ExtIds.isExt(manga.id)) return null
        val previous = saved(manga.id)
        if (previous != null && previous.chapters >= 0) {
            val ttl = if (previous.chapters == 0) ZERO_CHAPTERS_TTL_MS else CHAPTERS_TTL_MS
            if (System.currentTimeMillis() - previous.chaptersAt < ttl) return previous.chapters
        }
        if (!countingChapters.add(manga.id)) return null
        setProbe(manga.id, ChapterProbe.CHECKING)
        return try {
            var count = countOnce(manga)
            // Cero solo se da por confirmado si una segunda consulta, poco después, también da cero
            // (la primera ya repite una vez si falla o llega vacía sin la ficha: ver ExtensionCatalog).
            if (count == 0) {
                delay(ZERO_RECHECK_DELAY_MS)
                count = countOnce(manga)
            }
            if (count == null) {
                setProbe(manga.id, ChapterProbe.TIMEOUT)
                return null
            }
            setProbe(manga.id, null)
            val base = saved(manga.id) ?: ExtMeta(false, manga.originalLanguage, manga.genres, manga.malId, AdultRating.of(null, manga.genres))
            store(manga.id, base.copy(chapters = count, chaptersAt = System.currentTimeMillis()))
            count
        } catch (e: CancellationException) {
            // Se dejó de ver la tarjeta: queda "sin comprobar" (se volverá a intentar).
            setProbe(manga.id, null)
            throw e
        } catch (_: Exception) {
            setProbe(manga.id, ChapterProbe.ERROR)
            null
        } finally {
            countingChapters.remove(manga.id)
        }
    }

    /** Una consulta (con su repetición limitada dentro del catálogo). Null si se agotó el tiempo. */
    private suspend fun countOnce(manga: Manga): Int? = chapterGate.withPermit {
        withTimeoutOrNull(CHAPTERS_TIMEOUT_MS) {
            // Capítulos de la historia (sin avisos ni repetidos); los que no se pueden clasificar (un
            // oneshot sin número) cuentan, para no dar por vacía una obra que sí se puede leer.
            com.mangamanhwa.app.data.works.Coverage.of(catalog.chapterReport(manga.id).chapters).let { it.narrative + it.unknown }
        }
    }

    private suspend fun fetch(manga: Manga, previous: ExtMeta?): ExtMeta? {
        val details = try {
            catalog.details(manga.id, hint = manga)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        // De paso, la portada que el listado no traía.
        if (manga.coverUrl == null) details?.coverUrl?.let { url -> _covers.update { it + (manga.id to url) } }
        val genres = details?.genres.orEmpty().ifEmpty { previous?.genres.orEmpty() }
        val origin = details?.originalLanguage ?: manga.originalLanguage ?: previous?.originalLanguage
        // MangaDex sabe el país y la clasificación de casi cualquier obra, aunque no tenga capítulos en
        // español. Se le pregunta (una vez por obra) si con las etiquetas de la fuente no se sabe si es
        // para adultos o de qué formato es: antes solo se preguntaba sin país o sin géneros, y obras para
        // adultos sin etiqueta explícita se veían con el botón +18 apagado.
        val fromTags = AdultRating.of(null, genres)
        val needsMd = fromTags == AdultRating.UNKNOWN || AdultRating.onlyGeneric(genres) ||
            !com.mangamanhwa.app.data.FormatClassifier.classify(null, genres).known
        var asked = previous?.mdChecked ?: false
        val md = if (!needsMd || asked) null else try {
            api.findByTitle(listOf(manga.title) + details?.altTitles.orEmpty(), maxQueries = 1).also { asked = true }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        if (details == null && md == null && previous == null) return null
        return ExtMeta(
            adult = isAdultGenres(genres) || md?.adult == true || previous?.adult == true,
            originalLanguage = origin ?: md?.manga?.originalLanguage,
            genres = genres.ifEmpty { md?.manga?.genres.orEmpty() },
            malId = md?.manga?.malId ?: previous?.malId,
            // Con etiquetas, manda lo que dicen hoy (con las reglas de ahora); sin ninguna, lo que se sabía.
            rating = AdultRating.of(md?.contentRating, genres).takeIf { it != AdultRating.UNKNOWN || genres.isNotEmpty() }
                ?: previous?.rating ?: AdultRating.UNKNOWN,
            mdOrigin = md?.manga?.originalLanguage ?: previous?.mdOrigin,
            mdChecked = asked,
            mdCover = md?.manga?.coverUrl ?: previous?.mdCover,
            chapters = previous?.chapters ?: -1,
            chaptersAt = previous?.chaptersAt ?: 0,
        )
    }

    private suspend fun store(mangaId: String, fresh: ExtMeta) {
        // Si a la vez se contaron sus capítulos (otra comprobación), no se pierde ese recuento.
        val current = _known.value[mangaId]
        val meta = if (current != null && current.chaptersAt > fresh.chaptersAt) {
            fresh.copy(chapters = current.chapters, chaptersAt = current.chaptersAt)
        } else {
            fresh
        }
        publish(mangaId, meta)
        dao.upsert(
            ExtMetaEntity(
                mangaId, meta.adult, meta.originalLanguage, meta.genres.joinToString("|"), meta.malId,
                System.currentTimeMillis(), meta.rating, meta.mdOrigin, meta.mdChecked, meta.mdCover,
                meta.chapters, meta.chaptersAt, meta.malRated,
            ),
        )
        formats?.recordAuto(mangaId, meta.format)
    }

    private fun publish(mangaId: String, meta: ExtMeta) = _known.update { it + (mangaId to meta) }

    private companion object {
        const val MAX_PARALLEL = 3
        /** Recuentos de capítulos a la vez (en segundo plano: el lector y las búsquedas van primero). */
        const val CHAPTER_PARALLEL = 2
        const val COVER_PARALLEL = 2
        const val COVER_TIMEOUT_MS = 15_000L
        const val CHAPTERS_TIMEOUT_MS = 15_000L
        const val CHAPTERS_TTL_MS = 3 * 24 * 3600_000L
        const val ZERO_CHAPTERS_TTL_MS = 24 * 3600_000L
        const val ZERO_RECHECK_DELAY_MS = 2_000L
    }
}
