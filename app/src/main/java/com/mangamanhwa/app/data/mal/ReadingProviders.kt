package com.mangamanhwa.app.data.mal

import com.mangamanhwa.app.data.Chapter
import com.mangamanhwa.app.data.ComicKind
import com.mangamanhwa.app.data.ContentPrefs
import com.mangamanhwa.app.data.Manga
import com.mangamanhwa.app.data.MangaRepository
import com.mangamanhwa.app.data.MdLookup
import com.mangamanhwa.app.data.SortOrder
import com.mangamanhwa.app.data.extensions.ExtIds
import com.mangamanhwa.app.data.extensions.SourceInfo
import com.mangamanhwa.app.ui.explore.normalizeTitle
import kotlinx.coroutines.CancellationException
import java.text.Normalizer

/**
 * Dónde se puede leer una obra (MangaDex y las extensiones instaladas), visto desde MyAnimeList.
 * MyAnimeList solo dice qué obra es y cómo va el usuario; estos proveedores dan los capítulos.
 */
interface ReadingProviders {
    /** Obras de MangaDex con capítulos en español que encajan con el título. */
    suspend fun mangaDexSearch(title: String): List<Manga>

    /**
     * ¿Tienen capítulos en español que se puedan leer? Las que no se pudieron comprobar no salen
     * (se guarda unos días, así que repetirlo no vuelve a preguntar).
     */
    suspend fun mangaDexReadable(ids: List<String>): Map<String, Boolean>

    /** La obra en todo MangaDex (aunque no tenga capítulos en español), con sus títulos en español. */
    suspend fun mangaDexLookup(titles: List<String>): MdLookup?

    /**
     * Obras de todo MangaDex cuyo título (en cualquier idioma, también en español) se parece al
     * texto, por relevancia; vacío si falló. Sirve para pasar de un título en español a su número de
     * MyAnimeList o a su título en inglés.
     */
    suspend fun mangaDexTitles(query: String): List<MdLookup> = emptyList()

    /** Fuentes de las extensiones, primero las más usadas (sin las +18 si no están permitidas). */
    suspend fun extensionSources(): List<SourceInfo>

    /** Busca en varias fuentes a la vez; null en las que fallaron o tardaron demasiado. */
    suspend fun searchSources(sources: List<SourceInfo>, query: String): List<Pair<SourceInfo, List<Manga>?>>

    /** Ficha completa de una obra de extensión (para comparar autores); null si falló. */
    suspend fun details(manga: Manga): Manga?

    /** Los capítulos que se pueden leer de verdad (en español); null si no se pudo comprobar. */
    suspend fun chapters(manga: Manga): List<Chapter>?
}

/** Los proveedores reales, a través del repositorio. */
class RepositoryProviders(private val repository: MangaRepository) : ReadingProviders {
    override suspend fun mangaDexSearch(title: String): List<Manga> =
        // Es la lista del propio usuario: se busca en todas las clasificaciones (el filtro +18 es para descubrir).
        repository.search(title, emptySet(), ComicKind.ALL, SortOrder.POPULAR, offset = 0, ratings = ContentPrefs.ALL_RATINGS).items

    override suspend fun mangaDexReadable(ids: List<String>): Map<String, Boolean> =
        quiet { repository.readability(ids).mapValues { it.value.hasChapters } }.orEmpty()

    override suspend fun mangaDexLookup(titles: List<String>): MdLookup? = quiet { repository.findOnMangaDexByTitle(titles) }

    override suspend fun mangaDexTitles(query: String): List<MdLookup> = quiet { repository.lookupOnMangaDex(query) }.orEmpty()

    override suspend fun extensionSources(): List<SourceInfo> = quiet { repository.extensionSourcesByUse() }.orEmpty()

    override suspend fun searchSources(sources: List<SourceInfo>, query: String) =
        repository.searchSources(sources, query, perSourceMs = 10_000)

    override suspend fun details(manga: Manga): Manga? = quiet {
        if (ExtIds.isExt(manga.id)) repository.extensions.remember(manga)
        repository.manga(manga.id)
    }

    override suspend fun chapters(manga: Manga): List<Chapter>? = quiet {
        if (ExtIds.isExt(manga.id)) repository.extensions.remember(manga)
        repository.chapters(manga.id)
    }

    private inline fun <T> quiet(block: () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }
}

/** Reglas para decidir si dos fichas son la misma obra (sin confundir obras con nombres parecidos). */
object WorkMatcher {
    /** Títulos normalizados ("Mi Bias, toma el último tren" -> "mibiastomaelultimotren"). */
    fun names(titles: List<String>): Set<String> = titles.map(::normalizeTitle).filter { it.length >= 2 }.toSet()

    /** El título coincide exactamente (sin mayúsculas, tildes ni signos) con alguno conocido. */
    fun sameTitle(manga: Manga, names: Set<String>): Boolean =
        (listOf(manga.title) + manga.altTitles).any { normalizeTitle(it) in names }

    /**
     * Los autores no se contradicen: si las dos fichas los dicen, alguno debe coincidir (basta una
     * parte del nombre, porque se escriben distinto: "Lee Hyun-min" / "Yi Hyeon-min").
     */
    fun sameAuthors(a: List<String>, b: List<String>): Boolean {
        val left = tokens(a)
        val right = tokens(b)
        if (left.isEmpty() || right.isEmpty()) return true
        return left.any { it in right }
    }

    /**
     * Partes de los nombres en alfabeto latino (un nombre en coreano y su romanización no se pueden
     * comparar), sin palabras que no son nombres ("Studio", "Desconocido"…).
     */
    private fun tokens(names: List<String>): Set<String> = names.flatMap { name ->
        Normalizer.normalize(name.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "")
            .split(Regex("[^\\p{L}\\p{N}]+"))
    }.filter { t -> t.length >= 3 && t.all { it in 'a'..'z' || it in '0'..'9' } && t !in NOT_NAMES }.toSet()

    private val NOT_NAMES = setOf(
        "studio", "studios", "desconocido", "unknown", "autor", "author", "artist", "artista",
        "original", "story", "art", "webtoon", "comics", "comic", "the", "and",
    )
}
