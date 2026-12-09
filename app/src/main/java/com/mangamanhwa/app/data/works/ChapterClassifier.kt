package com.mangamanhwa.app.data.works

import com.mangamanhwa.app.data.Chapter
import java.text.Normalizer
import kotlin.math.floor

/**
 * Qué es cada entrada de la lista de capítulos de una fuente. Solo cuentan como capítulos de la
 * historia ([narrative]) los normales, los intermedios (10.5) y las partes de un capítulo partido;
 * los extras (historias paralelas, especiales) se cuentan aparte, y los avisos, anuncios, reseñas y
 * publicidad no cuentan nunca (pero se pueden seguir abriendo).
 */
enum class ChapterKind(val label: String, val narrative: Boolean, val extra: Boolean = false, val excluded: Boolean = false) {
    NARRATIVE("Capítulo", narrative = true),
    DECIMAL("Capítulo intermedio", narrative = true),
    SPLIT("Parte de un capítulo", narrative = true),
    SIDE_STORY("Historia paralela", narrative = false, extra = true),
    SPECIAL("Especial", narrative = false, extra = true),
    NOTICE("Aviso", narrative = false, excluded = true),
    ANNOUNCEMENT("Anuncio", narrative = false, excluded = true),
    REVIEW("Resumen o reseña", narrative = false, excluded = true),
    AD("Publicidad", narrative = false, excluded = true),
    DUPLICATE("Repetido", narrative = false),
    UNKNOWN("Sin clasificar", narrative = false),
}

/** La clase de una entrada y si la regla que la decidió es segura ([sure] = false: se muestra la duda). */
data class Classified(val chapter: Chapter, val kind: ChapterKind, val sure: Boolean, val reason: String)

/**
 * Clasifica capítulos solo con lo que dice la fuente (número, título, idioma, grupo, páginas): no se
 * descargan imágenes. Reglas (documentadas en docs/capitulos.md):
 *
 * 1. Palabras claras de aviso/anuncio/reseña/publicidad **al principio del título** ("Aviso: ...",
 *    "[Anuncio] Hiatus", "Recap") → esa clase. Palabras que también pueden ser un título normal
 *    ("Break", "Información", "Resumen") solo si son el título entero. Un capítulo cuyo título solo
 *    las menciona más adelante ("El aviso del rey") sigue siendo un capítulo.
 * 2. "Historia paralela", "side story", "extra", "bonus", "omake", "gaiden" → historia paralela;
 *    "especial", "special" → especial. Son extras: no suben ni bajan la cuenta de la historia.
 * 3. "Parte 1", "part 2", "(1/2)" → parte de un capítulo partido (cuenta una vez por número).
 * 4. Con número: entero → capítulo; decimal → capítulo intermedio (no se descarta).
 * 5. Sin número y sin palabras reconocibles → sin clasificar (dudoso).
 * 6. La misma entrada dos veces (mismo número, idioma, grupo, título y clase) → repetida. Otra
 *    traducción del mismo número no es repetida, pero tampoco cuenta dos veces.
 */
object ChapterClassifier {
    fun classify(chapters: List<Chapter>): List<Classified> {
        val seen = HashSet<String>()
        return chapters.map { c ->
            val single = classifyOne(c)
            val number = c.numberValue
            if (number != null && (single.kind.narrative || single.kind.extra)) {
                // Las partes de un capítulo partido llevan el mismo número: el título las distingue.
                val key = "${single.kind}|$number|${c.volume}|${c.language}|${c.groups.sorted().joinToString(",")}|${c.title.orEmpty().trim().lowercase()}"
                if (!seen.add(key)) return@map single.copy(kind = ChapterKind.DUPLICATE, reason = "Mismo número, idioma y grupo que otra entrada")
            }
            single
        }
    }

    fun classifyOne(c: Chapter): Classified {
        val title = clean(c.title.orEmpty())
        val number = c.numberValue
        excludedKind(title)?.let { (kind, why) ->
            // Solo por el título: el número de páginas no se usa (las extensiones no lo dicen).
            return Classified(c, kind, sure = true, reason = why)
        }
        if (SIDE.containsMatchIn(title)) return Classified(c, ChapterKind.SIDE_STORY, sure = true, reason = "El título indica historia paralela o extra")
        if (SPECIAL.containsMatchIn(title)) return Classified(c, ChapterKind.SPECIAL, sure = true, reason = "El título indica especial")
        if (number != null && SPLIT.containsMatchIn(title)) return Classified(c, ChapterKind.SPLIT, sure = true, reason = "El título indica una parte del capítulo")
        return when {
            number == null -> Classified(c, ChapterKind.UNKNOWN, sure = false, reason = "Sin número ni palabras reconocibles")
            number % 1.0 != 0.0 -> Classified(c, ChapterKind.DECIMAL, sure = true, reason = "Número decimal")
            else -> Classified(c, ChapterKind.NARRATIVE, sure = true, reason = "Número de capítulo")
        }
    }

    /** El capítulo no es de la historia y es seguro (aviso, anuncio, reseña o publicidad). */
    fun isExcluded(c: Chapter): Boolean = classifyOne(c).let { it.kind.excluded && it.sure }

    /** Números de los capítulos de la historia (para "último capítulo" y "capítulos nuevos"). */
    fun narrativeNumbers(chapters: List<Chapter>): List<Double> =
        classify(chapters).filter { it.kind.narrative }.mapNotNull { it.chapter.numberValue }.distinct()

    private fun excludedKind(title: String): Pair<ChapterKind, String>? {
        if (title.isEmpty()) return null
        for ((kind, regex) in EXCLUDED) {
            if (regex.containsMatchIn(title)) return kind to "El título empieza por «${regex.find(title)!!.value.trim()}»"
        }
        return null
    }

    /** Minúsculas, sin tildes, sin corchetes ni signos al principio. */
    private fun clean(s: String): String =
        Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "")
            .trim().trimStart('[', '(', '{', '-', '–', '·', ':', '|', '#', '!', '¡', '*', ' ')

    /** Palabras claras: basta con que el título empiece por ellas ("Aviso: el próximo capítulo..."). */
    private fun starts(words: String) = Regex("^(?:$words)(?![\\p{L}\\p{N}])")

    /**
     * Palabras que también pueden ser el título de un capítulo de verdad ("Break", "Información"):
     * solo cuentan si son el título entero (como mucho con "importante" o "del scan").
     */
    private fun whole(words: String) =
        Regex("^(?:$words)(?:\\s+(?:importante|important|del scan|del grupo|del equipo|semanal))?[\\s!.:)\\]]*$")

    private val EXCLUDED = listOf(
        ChapterKind.NOTICE to starts(
            "aviso|avisos|notice|nota del (?:scan|grupo|traductor|equipo)|nota importante|notas? del autor|author'?s note|" +
                "hiatus|hiato|comunicado|fin de temporada|season end|end of season|afterword|q ?& ?a|preguntas y respuestas|" +
                "no hay capitulo|sin capitulo esta semana",
        ),
        ChapterKind.NOTICE to whole(
            "info|informacion|important|importante|pausa|en pausa|descanso|break|retraso|delay|postdata|" +
                "cancelad[oa]|dropped|abandonad[oa]",
        ),
        ChapterKind.ANNOUNCEMENT to starts("anuncio|anuncios|announcement|actualizacion del scan|update notice"),
        ChapterKind.ANNOUNCEMENT to whole("novedades|news|announce"),
        ChapterKind.REVIEW to starts("recap|recapitulacion"),
        ChapterKind.REVIEW to whole("resumen|resena|review|repaso"),
        ChapterKind.AD to starts(
            "publicidad|patreon|discord|ko-?fi|donaciones|donations|reclutamiento|recruitment|se busca|buscamos|" +
                "we are recruiting|join us|unete a|staff wanted",
        ),
        ChapterKind.AD to whole("promo|promocion|donate|ads?"),
    )

    private val SIDE = Regex(
        "(?<![\\p{L}])(?:side ?story|side ?stories|historias? paralelas?|historias? secundarias?|historia extra|omake|gaiden)(?![\\p{L}])" +
            "|^(?:capitulo )?(?:extra|bonus)(?![\\p{L}])|(?<![\\p{L}])(?:extra|bonus)$",
    )
    private val SPECIAL = Regex("^(?:capitulo )?(?:especial|special)(?![\\p{L}])|(?<![\\p{L}])(?:especial|special)$")
    private val SPLIT = Regex("(?<![\\p{L}])(?:parte|part|pt\\.?)\\s*\\d+(?![\\p{N}])|\\(\\s*\\d+\\s*/\\s*\\d+\\s*\\)")
}

/**
 * Lo que de verdad tiene una fuente de la historia: capítulos distintos (otra traducción del mismo
 * número no cuenta dos veces; las partes de un capítulo partido cuentan como uno), el último, los
 * huecos y lo que se ha dejado fuera.
 */
data class Coverage(
    /** Capítulos distintos de la historia (por número; los partidos, una vez). */
    val narrative: Int,
    val first: Double?,
    val last: Double?,
    /** Capítulos enteros que faltan entre el primero y el último (rangos "12–14"). */
    val gaps: List<IntRange>,
    /** Historias paralelas y especiales. */
    val extras: Int,
    /** Avisos, anuncios, reseñas y publicidad (no cuentan). */
    val excluded: Int,
    val duplicates: Int,
    /** Entradas que no se pudieron clasificar (no cuentan, pero se avisa de la duda). */
    val unknown: Int,
    val languages: Set<String>,
    /** Números de la historia (para saber si tiene un capítulo concreto). */
    val storyNumbers: Set<Double>,
) {
    val missing: Int get() = gaps.sumOf { it.last - it.first + 1 }

    /** ¿Tiene el capítulo [n] (o una parte de él)? */
    fun has(n: Double): Boolean = n in storyNumbers

    fun gapsText(max: Int = 3): String =
        gaps.take(max).joinToString(", ") { if (it.first == it.last) "${it.first}" else "${it.first}–${it.last}" } +
            if (gaps.size > max) " y ${gaps.size - max} más" else ""

    companion object {
        val EMPTY = Coverage(0, null, null, emptyList(), 0, 0, 0, 0, emptySet(), emptySet())

        fun of(chapters: List<Chapter>): Coverage = from(ChapterClassifier.classify(chapters))

        fun from(classified: List<Classified>): Coverage {
            val story = classified.filter { it.kind.narrative }
            // Un capítulo partido (10 parte 1, 10 parte 2) cuenta como el 10.
            val numbers = story.mapNotNull { c ->
                val n = c.chapter.numberValue ?: return@mapNotNull null
                if (c.kind == ChapterKind.SPLIT && n % 1.0 != 0.0) floor(n) else n
            }.toSet()
            val integers = numbers.map { floor(it).toInt() }.toSortedSet()
            val first = numbers.minOrNull()
            val last = numbers.maxOrNull()
            val gaps = ArrayList<IntRange>()
            if (integers.size >= 2) {
                var prev = integers.first()
                for (n in integers.drop(1)) {
                    if (n > prev + 1) gaps += (prev + 1)..(n - 1)
                    prev = n
                }
            }
            return Coverage(
                narrative = numbers.size,
                first = first,
                last = last,
                gaps = gaps,
                extras = classified.count { it.kind.extra },
                excluded = classified.count { it.kind.excluded },
                duplicates = classified.count { it.kind == ChapterKind.DUPLICATE },
                unknown = classified.count { it.kind == ChapterKind.UNKNOWN },
                languages = story.map { it.chapter.language }.toSet(),
                storyNumbers = numbers,
            )
        }
    }
}
