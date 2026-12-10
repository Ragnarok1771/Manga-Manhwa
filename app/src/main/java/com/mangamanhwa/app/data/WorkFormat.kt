package com.mangamanhwa.app.data

import java.text.Normalizer

/**
 * Formato de una obra. Shiori solo muestra manga (Japón), manhwa (Corea) y manhua (China) en Explorar y
 * Descubrir; los cómics occidentales y las novelas (ligeras, web o tradicionales) son de formato
 * incompatible. Las adaptaciones a manga, manhwa o manhua de una novela sí son compatibles.
 */
enum class WorkFormat(val label: String) {
    MANGA("Manga"),
    MANHWA("Manhwa"),
    MANHUA("Manhua"),
    INCOMPATIBLE("Formato incompatible"),
    UNKNOWN("Sin clasificar"),
    ;

    val compatible: Boolean get() = this == MANGA || this == MANHWA || this == MANHUA

    /** Se sabe con seguridad (no es "sin clasificar"). */
    val known: Boolean get() = this != UNKNOWN

    companion object {
        /** Por el idioma original que da MangaDex (fiable): ja, ko, zh; cualquier otro conocido es incompatible. */
        fun ofOrigin(originalLanguage: String?): WorkFormat? = when (originalLanguage?.lowercase()?.trim()) {
            null, "" -> null
            "ja", "ja-ro" -> MANGA
            "ko", "ko-ro" -> MANHWA
            "zh", "zh-hk", "zh-ro" -> MANHUA
            else -> INCOMPATIBLE
        }

        fun from(raw: String?): WorkFormat? = entries.firstOrNull { it.name == raw }

        /**
         * Por el tipo de MyAnimeList (fiable para una obra concreta): novela y novela ligera son
         * incompatibles aunque sean coreanas; "oel" (cómic occidental) también. Desconocido → null.
         */
        fun fromMalType(mediaType: String?): WorkFormat? = when (mediaType?.lowercase()?.trim()) {
            "manga", "one_shot", "doujinshi" -> MANGA
            "manhwa" -> MANHWA
            "manhua" -> MANHUA
            "novel", "light_novel", "oel" -> INCOMPATIBLE
            else -> null
        }
    }
}

/** El formato elegido en el filtro "Tipo" de Explorar corresponde a este formato. */
fun ComicKind.accepts(format: WorkFormat): Boolean = when (this) {
    ComicKind.ALL -> format != WorkFormat.INCOMPATIBLE
    ComicKind.MANGA -> format == WorkFormat.MANGA
    ComicKind.MANHWA -> format == WorkFormat.MANHWA
    ComicKind.MANHUA -> format == WorkFormat.MANHUA
}

/**
 * Clasifica una obra con datos fiables, nunca solo por el nombre de la fuente, el idioma del título o el
 * del proveedor (una fuente en español no dice de dónde es la obra), y "webtoon" no implica Corea.
 *
 * Orden: 1) la fuente la marca como novela (y no como manga/manhwa/manhua) → incompatible; 2) el idioma
 * original según MangaDex ([reliableOrigin]); 3) el tipo que indica la propia fuente entre sus etiquetas
 * (Manga, Manhwa, Manhua o el país: "Coreano"…); 4) la fuente la marca como cómic occidental → incompatible;
 * 5) si no, sin clasificar. Las correcciones manuales del usuario van por delante de todo esto.
 */
object FormatClassifier {
    fun classify(reliableOrigin: String?, genres: List<String>): WorkFormat {
        val tags = genres.map(::tagOf).filter { it.isNotEmpty() }.toSet()
        val types = tags.mapNotNull(::typeOf).toSet()
        // Una etiqueta de formato de cómic (Webtoon, a color…) junto a "Novela" indica una adaptación ilustrada.
        val comicForm = tags.any { it in COMIC_FORM }
        if (types.isEmpty() && !comicForm && tags.any(::isNovel)) return WorkFormat.INCOMPATIBLE
        WorkFormat.ofOrigin(reliableOrigin)?.let { return it }
        types.singleOrNull()?.let { return it }
        if (types.isEmpty() && tags.any { it in WESTERN }) return WorkFormat.INCOMPATIBLE
        return WorkFormat.UNKNOWN
    }

    private fun typeOf(tag: String): WorkFormat? = when {
        // "OEL manga", "manga occidental"…: cómic occidental con estética de manga, no manga.
        tag in WESTERN -> null
        tag == "manhwa" || tag.startsWith("manhwa ") || tag in KOREAN -> WorkFormat.MANHWA
        tag == "manhua" || tag.startsWith("manhua ") || tag in CHINESE -> WorkFormat.MANHUA
        tag == "manga" || tag.startsWith("manga ") || tag in JAPANESE -> WorkFormat.MANGA
        else -> null
    }

    /** "Novela", "Novela ligera (LN)", "Novela coreana", "Korean novel"… pero no "Novela gráfica" ni "Adaptación de novela". */
    private fun isNovel(tag: String): Boolean {
        if (tag in NOVEL) return true
        if (tag in WESTERN || tag in NOT_NOVEL) return false
        if (NOT_NOVEL_WORDS.any { it in tag }) return false
        val words = tag.split(' ')
        return words.first() in NOVEL_HEADS || words.last() in NOVEL_TAILS
    }

    /**
     * La etiqueta simplificada y sin el prefijo de categoría que ponen algunas fuentes ("Tipo: Manhwa",
     * "Type: Novel", "Formato: Novela ligera") ni lo que va entre paréntesis ("Novela ligera (LN)").
     */
    internal fun tagOf(text: String): String {
        var tag = simple(text)
        PREFIX.find(tag)?.let { tag = tag.substring(it.range.last + 1).trim() }
        return tag.replace(PARENS, "").replace(SPACES, " ").trim()
    }

    internal fun simple(text: String): String =
        Normalizer.normalize(text.lowercase().trim(), Normalizer.Form.NFD).replace(MARKS, "").replace(SPACES, " ")

    private val MARKS = Regex("\\p{Mn}+")
    private val SPACES = Regex("\\s+")
    private val PARENS = Regex("\\s*\\([^)]*\\)")
    private val PREFIX = Regex("^(tipo|type|formato|format|categoria|category|clase)\\s*:")
    private val KOREAN = setOf("coreano", "corea", "korean", "korea", "corea del sur", "comic coreano", "korean comic", "webtoon coreano")
    private val CHINESE = setOf("chino", "china", "chinese", "comic chino", "chinese comic")
    private val JAPANESE = setOf("japones", "japon", "japanese", "japan", "comic japones", "japanese comic")

    /** Etiquetas de novela (de cualquier tipo). */
    private val NOVEL = setOf(
        "novela", "novelas", "novel", "novels", "novela ligera", "novelas ligeras", "light novel", "light novels",
        "web novel", "webnovel", "web novels", "novela web", "novelas web", "ln", "wn", "lightnovel",
    )
    private val NOVEL_HEADS = setOf("novela", "novelas")
    private val NOVEL_TAILS = setOf("novel", "novels", "webnovel")
    /** Contienen "novela"/"novel" sin ser una novela: un género (visual novel) o una adaptación. */
    private val NOT_NOVEL = setOf("visual novel", "novela visual", "novel adaptation", "novela adaptada")
    private val NOT_NOVEL_WORDS = listOf("adaptacion", "adaptation", "adaptado", "adapted", "basado", "based on")

    /** Formatos de cómic: con ellos, una etiqueta de novela habla del original adaptado. */
    private val COMIC_FORM = setOf("webtoon", "webtoons", "long strip", "tira larga", "full color", "a color", "a todo color")

    /** Etiquetas de cómic occidental (o de origen occidental). */
    private val WESTERN = setOf(
        // "western" solo no: también es un género (del oeste) en mangas.
        "comic", "comics", "comic occidental", "comics occidentales", "western comic", "western comics", "oel",
        "comic americano", "comics americanos", "american comic", "american comics", "bande dessinee",
        "novela grafica", "novelas graficas", "graphic novel", "graphic novels", "comic europeo", "european comic",
        "oel manga", "global manga", "amerimanga", "manga occidental", "manga americano",
    )
}
