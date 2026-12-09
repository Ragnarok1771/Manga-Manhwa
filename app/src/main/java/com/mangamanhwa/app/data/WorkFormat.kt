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
        val tags = genres.map(::simple).filter { it.isNotEmpty() }.toSet()
        val types = tags.mapNotNull(::typeOf).toSet()
        if (types.isEmpty() && tags.any { it in NOVEL }) return WorkFormat.INCOMPATIBLE
        WorkFormat.ofOrigin(reliableOrigin)?.let { return it }
        types.singleOrNull()?.let { return it }
        if (types.isEmpty() && tags.any { it in WESTERN }) return WorkFormat.INCOMPATIBLE
        return WorkFormat.UNKNOWN
    }

    private fun typeOf(tag: String): WorkFormat? = when {
        tag == "manhwa" || tag.startsWith("manhwa ") || tag in KOREAN -> WorkFormat.MANHWA
        tag == "manhua" || tag.startsWith("manhua ") || tag in CHINESE -> WorkFormat.MANHUA
        tag == "manga" || tag.startsWith("manga ") || tag in JAPANESE -> WorkFormat.MANGA
        else -> null
    }

    internal fun simple(text: String): String =
        Normalizer.normalize(text.lowercase().trim(), Normalizer.Form.NFD).replace(MARKS, "").replace(SPACES, " ")

    private val MARKS = Regex("\\p{Mn}+")
    private val SPACES = Regex("\\s+")
    private val KOREAN = setOf("coreano", "corea", "korean", "korea", "corea del sur")
    private val CHINESE = setOf("chino", "china", "chinese")
    private val JAPANESE = setOf("japones", "japon", "japanese", "japan")

    /** Etiquetas de novela (de cualquier tipo). */
    private val NOVEL = setOf(
        "novela", "novelas", "novel", "novels", "novela ligera", "novelas ligeras", "light novel", "light novels",
        "web novel", "webnovel", "novela web", "ln", "wn",
    )

    /** Etiquetas de cómic occidental (o de origen occidental). */
    private val WESTERN = setOf(
        // "western" solo no: también es un género (del oeste) en mangas.
        "comic", "comics", "comic occidental", "comics occidentales", "western comic", "oel",
        "comic americano", "comics americanos", "american comic", "bande dessinee",
    )
}
