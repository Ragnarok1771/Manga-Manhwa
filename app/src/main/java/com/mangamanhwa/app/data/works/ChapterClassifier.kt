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

    /**
     * Capítulo de una novela (texto) en un catálogo que también tiene el cómic, o en una fuente que es la
     * novela (auditoría v1.0.74 §2): no es un capítulo del cómic y no cuenta como cobertura.
     */
    TEXT("Capítulo de novela (texto)", narrative = false, excluded = true),
    DUPLICATE("Repetido", narrative = false),
    UNKNOWN("Sin clasificar", narrative = false),
}

/** La clase de una entrada y si la regla que la decidió es segura ([sure] = false: se muestra la duda). */
data class Classified(val chapter: Chapter, val kind: ChapterKind, val sure: Boolean, val reason: String)

/**
 * Clasifica capítulos solo con lo que dice la fuente (número, título, idioma, grupo, páginas): no se
 * descargan imágenes. Reglas (documentadas en docs/capitulos.md):
 *
 * 0. Marca de novela en el título ("[Novela] Capítulo 142", "Capítulo 142 (LN)", "Novela ligera: …",
 *    "Web novel 12") → capítulo de novela (texto): no cuenta como capítulo del cómic.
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

    fun classifyOne(c: Chapter): Classified =
        // Corrección del usuario (auditoría v1.0.62 §7): manda sobre las reglas.
        ChapterKindOverrides.of(c.id)?.let { Classified(c, it, sure = true, reason = "Corregido a mano") } ?: byRules(c)

    /** Solo con las reglas (sin las correcciones del usuario). */
    fun byRules(c: Chapter): Classified {
        val title = clean(c.title.orEmpty())
        val number = c.numberValue
        if (isTextMarked(c.title.orEmpty())) {
            return Classified(c, ChapterKind.TEXT, sure = true, reason = "El título indica un capítulo de la novela")
        }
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

    /**
     * El título marca la entrada como texto de una novela: al principio ("Novela: …", "[LN] …") o entre
     * corchetes o paréntesis en cualquier sitio ("Capítulo 142 (Novela)"). Un título que solo habla de
     * una novela ("La novela del rey") sigue siendo un capítulo.
     */
    fun isTextMarked(rawTitle: String): Boolean {
        val t = Normalizer.normalize(rawTitle.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "").trim()
        if (t.isEmpty()) return false
        return TEXT_BRACKETED.containsMatchIn(t) || TEXT_START.containsMatchIn(t)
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

    private const val NOVEL_WORDS =
        "novela(?: ligera| web)?|light ?novel|web ?novel|ln|wn|novel|texto|text version|version texto|version novela"
    private val TEXT_BRACKETED = Regex("[\\[(\\{]\\s*(?:$NOVEL_WORDS)\\s*[\\])\\}]")
    private val TEXT_START = Regex("^(?:novela(?: ligera| web)?|light ?novel|web ?novel)\\s*(?:[:\\-–|]|\\d|cap|vol|$)")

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
 * huecos y lo que se ha dejado fuera. Auditoría v1.0.62 §7:
 * - «140.1» y «140.2» sin un «140» entero son partes del 140 (I Killed the Main Player): cuentan una vez.
 * - Un capítulo partido al que le falta una parte conocida («(1/2)» sin «(2/2)», parte 1 y 3 sin la 2, o
 *   «141.1» solo cuando la fuente parte así sus capítulos) no está completo ([incompleteSplits]).
 * - Numeración que vuelve a empezar en cada volumen: se cuenta por volumen y número ([restartedNumbering]).
 * - Los capítulos en idiomas que no se pueden leer no cuentan ([ineligible]).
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
    /** Números de la historia (los de la fuente y el capítulo entero de cada parte). */
    val storyNumbers: Set<Double>,
    /** Capítulos partidos a los que les falta una parte que se sabe que existe. */
    val incompleteSplits: Set<Int> = emptySet(),
    /** Capítulos de la historia en idiomas que no se pueden leer (no cuentan). */
    val ineligible: Int = 0,
    /** La numeración vuelve a empezar en cada volumen (sin huecos calculables). */
    val restartedNumbering: Boolean = false,
    /** Entradas que son capítulos de una novela (texto): no cuentan (auditoría v1.0.74 §2). */
    val textChapters: Int = 0,
) {
    val missing: Int get() = gaps.sumOf { it.last - it.first + 1 }

    /** ¿Tiene el capítulo [n] (o una parte de él)? */
    fun has(n: Double): Boolean = n in storyNumbers

    /** ¿Lo tiene entero? (no solo una parte de un capítulo partido incompleto). */
    fun hasComplete(n: Double): Boolean = has(n) && floor(n).toInt() !in incompleteSplits

    fun gapsText(max: Int = 3): String =
        gaps.take(max).joinToString(", ") { if (it.first == it.last) "${it.first}" else "${it.first}–${it.last}" } +
            if (gaps.size > max) " y ${gaps.size - max} más" else ""

    companion object {
        val EMPTY = Coverage(0, null, null, emptyList(), 0, 0, 0, 0, emptySet(), emptySet())

        /** Idiomas que Shiori lee: español (de España o de Latinoamérica) o sin indicar. */
        fun readableLanguage(code: String): Boolean = code.isBlank() || code.lowercase().startsWith("es")

        fun of(chapters: List<Chapter>): Coverage = from(ChapterClassifier.classify(chapters))

        fun from(classified: List<Classified>, readable: (String) -> Boolean = ::readableLanguage): Coverage {
            val allStory = classified.filter { it.kind.narrative }
            val story = allStory.filter { readable(it.chapter.language) }
            val decimalParts = decimalPartBases(story)
            val restarted = restartedNumbering(story)
            fun base(c: Classified): Double? {
                val n = c.chapter.numberValue ?: return null
                return if ((c.kind == ChapterKind.SPLIT || floor(n).toInt() in decimalParts.keys) && n % 1.0 != 0.0) floor(n) else n
            }
            val bases = story.mapNotNull { base(it) }.toSet()
            val units = if (restarted) {
                story.mapNotNull { c -> base(c)?.let { "${c.chapter.volume}|$it" } }.toSet().size
            } else {
                bases.size
            }
            val raw = story.mapNotNull { it.chapter.numberValue }.toSet()
            val integers = bases.map { floor(it).toInt() }.toSortedSet()
            val gaps = ArrayList<IntRange>()
            if (!restarted && integers.size >= 2) {
                var prev = integers.first()
                for (n in integers.drop(1)) {
                    if (n > prev + 1) gaps += (prev + 1)..(n - 1)
                    prev = n
                }
            }
            return Coverage(
                narrative = units,
                first = bases.minOrNull(),
                last = bases.maxOrNull(),
                gaps = gaps,
                extras = classified.count { it.kind.extra },
                excluded = classified.count { it.kind.excluded },
                duplicates = classified.count { it.kind == ChapterKind.DUPLICATE },
                unknown = classified.count { it.kind == ChapterKind.UNKNOWN },
                languages = story.map { it.chapter.language }.toSet(),
                storyNumbers = raw + bases,
                incompleteSplits = incompleteSplits(story, decimalParts),
                ineligible = allStory.size - story.size,
                restartedNumbering = restarted,
                textChapters = classified.count { it.kind == ChapterKind.TEXT },
            )
        }

        /**
         * Números enteros que la fuente parte en decimales (140.1, 140.2…) sin dar el entero: su base y
         * las partes que tiene. Hace falta ver el patrón (.1 y .2) en algún capítulo; con él, un «141.1»
         * suelto también es una parte (y le falta la siguiente). Un «10.5» suelto sigue siendo intermedio.
         */
        private fun decimalPartBases(story: List<Classified>): Map<Int, Set<Int>> {
            val numbers = story.mapNotNull { it.chapter.numberValue }.toSet()
            val byBase = HashMap<Int, MutableSet<Int>>()
            for (n in numbers) {
                if (n % 1.0 == 0.0) continue
                val tenths = Math.round((n - floor(n)) * 10).toInt()
                // Solo una cifra decimal (140.1, no 140.15) y entre .1 y .9.
                if (Math.abs((n - floor(n)) * 10 - tenths) > 1e-6 || tenths !in 1..9) continue
                byBase.getOrPut(floor(n).toInt()) { HashSet() } += tenths
            }
            val wholes = numbers.filter { it % 1.0 == 0.0 }.map { it.toInt() }.toSet()
            val candidates = byBase.filterKeys { it !in wholes }
            val pattern = candidates.values.any { 1 in it && 2 in it }
            if (!pattern) return emptyMap()
            return candidates.filterValues { 1 in it }
        }

        private val TOTAL_PARTS = Regex("\\(\\s*(\\d+)\\s*/\\s*(\\d+)\\s*\\)")
        private val PART = Regex("(?:parte|part|pt\\.?)\\s*(\\d+)", RegexOption.IGNORE_CASE)

        /** Capítulos partidos a los que les falta una parte que se sabe que existe. */
        private fun incompleteSplits(story: List<Classified>, decimalParts: Map<Int, Set<Int>>): Set<Int> {
            val out = HashSet<Int>()
            // Partes decimales: deben ser 1..N seguidas; con el patrón visto, una sola parte (.1) está incompleta.
            decimalParts.forEach { (base, parts) -> if (parts.size < 2 || parts != (1..parts.max()).toSet()) out += base }
            // Partes por título: «(k/N)» dice cuántas son; «Parte k» solo deja ver huecos (1 y 3 sin la 2).
            val titled = story.filter { it.kind == ChapterKind.SPLIT }.groupBy { c -> c.chapter.numberValue?.let { floor(it).toInt() } ?: -1 }
            titled.forEach { (base, entries) ->
                if (base < 0) return@forEach
                val totals = entries.mapNotNull { TOTAL_PARTS.find(it.chapter.title.orEmpty())?.groupValues?.get(2)?.toIntOrNull() }
                val parts = entries.mapNotNull { e ->
                    val t = e.chapter.title.orEmpty()
                    TOTAL_PARTS.find(t)?.groupValues?.get(1)?.toIntOrNull() ?: PART.find(t)?.groupValues?.get(1)?.toIntOrNull()
                }.toSet()
                val total = totals.maxOrNull()
                if (total != null && parts != (1..total).toSet()) out += base
                if (total == null && parts.isNotEmpty() && parts != (1..parts.max()).toSet()) out += base
            }
            return out
        }

        /** Varios volúmenes empiezan por el mismo número (vol. 1 cap. 1, vol. 2 cap. 1…). */
        private fun restartedNumbering(story: List<Classified>): Boolean {
            val withVolume = story.filter { it.chapter.volume != null && it.chapter.numberValue != null }
            val volumes = withVolume.mapNotNull { it.chapter.volume }.toSet()
            if (volumes.size < 2) return false
            val first = withVolume.minOf { it.chapter.numberValue!! }
            return withVolume.filter { it.chapter.numberValue == first }.mapNotNull { it.chapter.volume }.toSet().size >= 2
        }
    }
}

/**
 * Correcciones del usuario a la clasificación de una entrada (por su id): «esto es un aviso», «esto sí
 * es un capítulo»… Se guardan en el móvil (sin tocar la base de datos) y mandan sobre las reglas.
 */
object ChapterKindOverrides {
    private const val FILE = "chapter_kind_overrides"
    private var prefs: android.content.SharedPreferences? = null
    private val _map = kotlinx.coroutines.flow.MutableStateFlow<Map<String, ChapterKind>>(emptyMap())
    val map: kotlinx.coroutines.flow.StateFlow<Map<String, ChapterKind>> = _map

    fun init(context: android.content.Context) {
        val p = context.getSharedPreferences(FILE, android.content.Context.MODE_PRIVATE)
        prefs = p
        _map.value = p.all.mapNotNull { (k, v) -> (v as? String)?.let { name -> ChapterKind.entries.firstOrNull { it.name == name } }?.let { k to it } }.toMap()
    }

    fun of(chapterId: String): ChapterKind? = _map.value[chapterId]

    /** [kind] null = volver a la clasificación automática. */
    fun set(chapterId: String, kind: ChapterKind?) {
        _map.value = if (kind == null) _map.value - chapterId else _map.value + (chapterId to kind)
        prefs?.edit()?.apply { if (kind == null) remove(chapterId) else putString(chapterId, kind.name) }?.apply()
    }

    /** Las clases que el usuario puede elegir a mano. */
    val CHOICES = listOf(ChapterKind.NARRATIVE, ChapterKind.SPLIT, ChapterKind.SIDE_STORY, ChapterKind.NOTICE, ChapterKind.TEXT)

    /** Todas las correcciones (para la copia de seguridad). */
    fun all(): Map<String, String> = _map.value.mapValues { it.value.name }

    /**
     * Junta las correcciones de una copia con las del móvil (las del móvil se quedan si chocan: son las
     * más recientes que se conocen). Nombres de clase desconocidos se ignoran.
     */
    fun merge(fromBackup: Map<String, String>): Int {
        val add = fromBackup.mapNotNull { (id, name) ->
            if (id in _map.value) return@mapNotNull null
            ChapterKind.entries.firstOrNull { it.name == name }?.let { id to it }
        }.toMap()
        if (add.isEmpty()) return 0
        _map.value = _map.value + add
        prefs?.edit()?.apply { add.forEach { (id, k) -> putString(id, k.name) } }?.apply()
        return add.size
    }
}
