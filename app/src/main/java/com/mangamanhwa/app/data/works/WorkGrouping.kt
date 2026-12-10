package com.mangamanhwa.app.data.works

import com.mangamanhwa.app.data.Manga
import com.mangamanhwa.app.data.WorkFormat
import java.text.Normalizer

/** Una obra tal como la da un proveedor, dentro de un grupo de resultados equivalentes. */
data class GroupMember(val manga: Manga, val source: String)

/**
 * Resultados de varios proveedores que son la misma obra (etapa C.1 §6). Nada se fusiona ni se pierde:
 * cada proveedor conserva su entrada en [members]; [shown] es la que se enseña en la tarjeta.
 */
data class WorkGroup(val shown: Manga, val members: List<GroupMember>) {
    /** Proveedores distintos que la tienen (lo que se cuenta en la tarjeta). */
    val sources: List<String> get() = members.map { it.source }.distinct()
}

/**
 * Decide qué resultados de búsqueda son la misma obra, sin agrupar solo porque los títulos se parezcan:
 * 0. La novela y el cómic (por el título o por lo que dice la propia fuente) nunca: ni aunque estén vinculados.
 * 1. La misma identidad de Shiori (referencias ya vinculadas) o el mismo número de MyAnimeList: la misma.
 *    Identidades o números de MyAnimeList distintos: obras distintas.
 * 2. Algo que las contradice las separa: país de origen distinto, o autores conocidos sin ninguno en común.
 * 3. La novela y su adaptación, ediciones distintas (color, remasterizada), remakes y spin-offs marcados
 *    en el título, o formatos comprobados distintos (manga frente a manhwa): obras distintas.
 * 4. Sin contradicciones, comparten un título exacto (en cualquier idioma, sin tildes ni signos) y además
 *    algún autor en común; o el título es distintivo (largo, de varias palabras) y algo más lo corrobora:
 *    el mismo país de origen conocido, el mismo formato comprobado o el mismo año. Un título largo solo
 *    no basta (auditoría v1.0.62 §6), ni un título corto o genérico («86», «Horizon», «Berserk»): con la
 *    duda, quedan como resultados separados.
 */
class WorkGrouper(
    /** Identidad de Shiori de una referencia ya conocida (null si no se ha vinculado nunca). */
    private val identityOf: (String) -> String? = { null },
    /** Títulos de una misma obra según MangaDex (en varios idiomas): sirven de puente entre proveedores. */
    aliases: List<List<String>> = emptyList(),
    /**
     * Formato de una referencia según ella misma (sin preguntar a la red ni heredarlo de la obra a la que
     * esté vinculada); null = no se sabe.
     */
    private val formatOf: (String) -> WorkFormat? = { null },
) {
    private val groups = mutableListOf<MutableGroup>()
    private val byId = HashMap<String, MutableGroup>()
    private val byKey = HashMap<String, MutableList<MutableGroup>>()
    private val ids = HashSet<String>()

    /** Títulos equivalentes según MangaDex: el título normalizado → todos los de esa obra. */
    private val aliasSets = HashMap<String, Set<String>>().also { map ->
        aliases.forEach { names ->
            val keys = names.map(::titleKey).filter { it.isNotEmpty() }.toSet()
            keys.forEach { map[it] = (map[it] ?: emptySet()) + keys }
        }
    }

    /** [id]: la referencia del primer resultado (la tarjeta no cambia de identificador al crecer el grupo). */
    private class MutableGroup(val id: String, var shown: Manga, val members: MutableList<GroupMember>)

    /** Dónde quedó un resultado: [groupId] es la referencia de la tarjeta del grupo; [isNew], si la abrió él. */
    data class Placed(val groupId: String, val isNew: Boolean)

    /** Añade un resultado. null si ese mismo resultado (misma referencia) ya estaba. */
    fun add(manga: Manga, source: String): Placed? {
        if (!ids.add(manga.id)) return null
        val keys = keysOf(manga)
        val candidates = keys.flatMap { byKey[it].orEmpty() }.distinct()
        val target = candidates.firstOrNull { group -> belongs(manga, group) }
        return if (target == null) {
            val group = MutableGroup(manga.id, manga, mutableListOf(GroupMember(manga, source)))
            groups += group
            byId[group.id] = group
            index(group, keys)
            Placed(group.id, isNew = true)
        } else {
            target.members += GroupMember(manga, source)
            target.shown = enrich(target.shown, manga)
            index(target, keys)
            Placed(target.id, isNew = false)
        }
    }

    fun groups(): List<WorkGroup> = groups.map { WorkGroup(it.shown, it.members.toList()) }

    /** El grupo cuya tarjeta es [groupId]. */
    fun group(groupId: String): WorkGroup? = byId[groupId]?.let { WorkGroup(it.shown, it.members.toList()) }

    private fun index(group: MutableGroup, keys: Collection<String>) {
        keys.forEach { key -> byKey.getOrPut(key) { mutableListOf() }.let { if (group !in it) it += group } }
    }

    /** Va en el grupo si es la misma obra que alguno de sus miembros y no contradice a ninguno. */
    private fun belongs(manga: Manga, group: MutableGroup): Boolean {
        val verdicts = group.members.map { compare(manga, it.manga) }
        return Match.DIFFERENT !in verdicts && Match.SAME in verdicts
    }

    /** Claves por las que se buscan candidatos: títulos (con sus equivalentes de MangaDex), número de MyAnimeList e identidad. */
    private fun keysOf(manga: Manga): Set<String> = buildSet {
        titlesOf(manga).forEach { add("t:$it") }
        manga.malId?.let { add("mal:$it") }
        identityOf(manga.id)?.let { add("w:$it") }
    }

    private fun titlesOf(manga: Manga): Set<String> {
        val own = (listOf(manga.title) + manga.altTitles).map(::titleKey).filter { it.isNotEmpty() }.toSet()
        return own + own.flatMap { aliasSets[it].orEmpty() }
    }

    enum class Match { SAME, DIFFERENT, UNSURE }

    fun compare(a: Manga, b: Manga): Match {
        if (a.id == b.id) return Match.SAME
        val fa = formatOf(a.id)?.takeIf { it.known }
        val fb = formatOf(b.id)?.takeIf { it.known }
        // La novela (por su título o por lo que dice la propia fuente) y el cómic nunca son el mismo
        // resultado, aunque una vinculación antigua los juntara (auditoría v1.0.74 §2).
        val novelA = Editions.isNovel(a.title) || fa == WorkFormat.INCOMPATIBLE
        val novelB = Editions.isNovel(b.title) || fb == WorkFormat.INCOMPATIBLE
        if (novelA != novelB) return Match.DIFFERENT
        val wa = identityOf(a.id)
        val wb = identityOf(b.id)
        if (wa != null && wb != null) return if (wa == wb) Match.SAME else Match.DIFFERENT
        if (a.malId != null && b.malId != null) return if (a.malId == b.malId) Match.SAME else Match.DIFFERENT
        if (Editions.differ(a.title, b.title)) return Match.DIFFERENT
        if (fa != null && fb != null && fa != fb) return Match.DIFFERENT
        if (contradicts(a, b)) return Match.DIFFERENT
        val shared = titlesOf(a) intersect titlesOf(b)
        if (shared.isEmpty()) return Match.DIFFERENT
        if (sharesAuthor(a, b)) return Match.SAME
        if (!shared.any(::distinctive)) return Match.UNSURE
        val corroborated = sameKnownOrigin(a, b) || (fa != null && fa == fb) || (a.year != null && a.year == b.year)
        return if (corroborated) Match.SAME else Match.UNSURE
    }

    companion object {
        /**
         * Título comparable: minúsculas, sin tildes y sin signos, con las palabras separadas por un espacio
         * («86: Operation High School» y «86 Operation High School» → «86 operation high school»).
         */
        fun titleKey(title: String): String =
            Normalizer.normalize(title.lowercase(), Normalizer.Form.NFD).replace(MARKS, "")
                .replace(NON_WORD, " ").trim()

        private val MARKS = Regex("\\p{Mn}+")
        private val NON_WORD = Regex("[^\\p{L}\\p{N}]+")

        /** Título distintivo: con él, dos obras distintas casi nunca coinciden (no «86» ni «Horizon»). */
        fun distinctive(normalized: String): Boolean =
            normalized.length >= MIN_DISTINCTIVE && normalized.split(' ').count { it.isNotBlank() } >= 2

        private const val MIN_DISTINCTIVE = 12

        fun contradicts(a: Manga, b: Manga): Boolean {
            val oa = a.originalLanguage?.let(::originKey)
            val ob = b.originalLanguage?.let(::originKey)
            if (oa != null && ob != null && oa != ob) return true
            val authorsA = authorKeys(a)
            val authorsB = authorKeys(b)
            return authorsA.isNotEmpty() && authorsB.isNotEmpty() && authorsA.none { it in authorsB }
        }

        /** Las dos dicen de qué país son, y es el mismo. */
        fun sameKnownOrigin(a: Manga, b: Manga): Boolean {
            val oa = a.originalLanguage?.let(::originKey) ?: return false
            return oa == b.originalLanguage?.let(::originKey)
        }

        fun sharesAuthor(a: Manga, b: Manga): Boolean {
            val authorsA = authorKeys(a)
            return authorsA.isNotEmpty() && authorKeys(b).any { it in authorsA }
        }

        private fun originKey(lang: String) = when {
            lang.startsWith("zh") -> "zh"
            lang.startsWith("ja") -> "ja"
            lang.startsWith("ko") -> "ko"
            else -> lang
        }

        /**
         * Autores comparables: cada nombre en minúsculas, sin tildes y con las palabras ordenadas
         * («Chugong», «Jang Sung-Rak» y «Sung-Rak Jang» → lo mismo).
         */
        private fun authorKeys(manga: Manga): Set<String> = manga.authors.mapNotNull { name ->
            val plain = Normalizer.normalize(name.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "")
            plain.split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotBlank() }.sorted().joinToString(" ").takeIf { it.isNotEmpty() }
        }.toSet()

        /** La tarjeta usa la primera entrada, completada con lo que sepa otra (títulos, origen, autores). */
        private fun enrich(shown: Manga, other: Manga): Manga {
            var result = shown
            if (other.title != result.title && other.title !in result.altTitles) {
                result = result.copy(altTitles = result.altTitles + other.title)
            }
            if (result.originalLanguage == null && other.originalLanguage != null) result = result.copy(originalLanguage = other.originalLanguage)
            if (result.authors.isEmpty() && other.authors.isNotEmpty()) result = result.copy(authors = other.authors)
            if (result.coverUrl == null && other.coverUrl != null) result = result.copy(coverUrl = other.coverUrl)
            return result
        }
    }
}

/**
 * La mejor cobertura ya comprobada de un grupo (auditoría v1.0.62 §6), sin consultar nada nuevo: lo que
 * quedó guardado de comparaciones anteriores. «hasta 120» si hay alguna comprobada; «· incompleta» si
 * a alguna del grupo le falta comprobarse (o falló). null si no hay ninguna comprobada con capítulos.
 */
fun groupCoverageNote(states: List<CoverageState?>): String? {
    val best = states.filterIsInstance<CoverageState.Counted>().mapNotNull { it.coverage.last }.maxOrNull() ?: return null
    val number = if (best % 1.0 == 0.0) best.toLong().toString() else best.toString()
    val incomplete = states.any { it !is CoverageState.Counted }
    return "hasta $number" + if (incomplete) " · incompleta" else ""
}

/** Lo que se ve bajo la tarjeta: la fuente, o cuántas la tienen ("3 fuentes"). null = solo MangaDex. */
fun groupCaption(sources: List<String>): String? = when {
    sources.size > 1 -> "${sources.size} fuentes"
    sources.firstOrNull() == "MangaDex" -> null
    else -> sources.firstOrNull()
}

/**
 * Los grupos de la última búsqueda (para que la ficha conozca los demás proveedores de una obra sin
 * volver a buscar). Pocos y solo en memoria.
 */
object ResultGroups {
    private const val MAX = 400
    private val map = object : LinkedHashMap<String, List<GroupMember>>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<GroupMember>>?) = size > MAX
    }

    @Synchronized fun remember(groups: Collection<WorkGroup>) {
        groups.filter { it.members.size > 1 }.forEach { group -> group.members.forEach { map[it.manga.id] = group.members } }
    }

    /** Las entradas de otros proveedores de la misma obra que [id] (sin ella). */
    @Synchronized fun othersOf(id: String): List<GroupMember> = map[id].orEmpty().filter { it.manga.id != id }
}
