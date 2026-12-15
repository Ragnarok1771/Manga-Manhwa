package com.mangamanhwa.app.data.tutorials

import java.text.Normalizer

/**
 * Centro de tutoriales (revisión v1.0.89 §14-20, M10 adelantado). Todo el contenido va dentro de la app
 * (funciona sin conexión) y describe solo lo que Shiori hace hoy. Las capturas son pantallas reales de la
 * app con datos inventados (carpeta assets/tutorials).
 */
enum class TutorialIcon { START, EXTENSIONS, EXPLORE, LIBRARY, SOURCES, READER, DOWNLOADS, MAL, CALENDAR, BACKUP, CUSTOMIZE, TROUBLE }

/** A dónde lleva un botón de un tutorial (siempre algo que existe en la app). */
enum class TutorialTarget(val label: String) {
    EXTENSIONS("Abrir Extensiones"),
    LIBRARY("Abrir Biblioteca"),
    EXPLORE("Abrir Explorar"),
    CALENDAR("Abrir Calendario"),
    DOWNLOADS("Abrir Descargas"),
    SETTINGS_APPEARANCE("Abrir Ajustes › Apariencia"),
    SETTINGS_READER("Abrir Ajustes › Lector"),
    SETTINGS_LIBRARY("Abrir Ajustes › Biblioteca"),
    SETTINGS_CALENDAR("Abrir Ajustes › Calendario y avisos"),
    SETTINGS_AUTO_DOWNLOADS("Abrir Ajustes › Descargas automáticas"),
    SETTINGS_MAL("Abrir Ajustes › MyAnimeList"),
    SETTINGS_EXPLORE("Abrir Ajustes › Explorar y fuentes"),
    SETTINGS_BACKUP("Abrir Ajustes › Copias de seguridad"),
    SETTINGS_STORAGE("Abrir Ajustes › Almacenamiento"),
    SETTINGS_UPDATES("Abrir Ajustes › Actualizaciones"),
    WELCOME("Ver la bienvenida"),
    ;

    /** Página de Ajustes a la que lleva (su nombre interno), o null si no es una página de Ajustes. */
    val settingsPage: String? get() = name.removePrefix("SETTINGS_").takeIf { name.startsWith("SETTINGS_") }
}

/** Un bloque del contenido de un tema. */
sealed interface TutorialBlock {
    val text: String

    data class Paragraph(override val text: String) : TutorialBlock
    data class Steps(val items: List<String>) : TutorialBlock {
        override val text: String get() = items.joinToString(" ")
    }
    data class Tip(override val text: String) : TutorialBlock
    data class Warning(override val text: String) : TutorialBlock

    /** Captura real de la app: assets/tutorials/[name].webp. */
    data class Image(val name: String, val caption: String) : TutorialBlock {
        override val text: String get() = caption
    }

    data class Action(val target: TutorialTarget) : TutorialBlock {
        override val text: String get() = ""
    }
}

data class TutorialTopic(
    val id: String,
    val categoryId: String,
    val title: String,
    val summary: String,
    val blocks: List<TutorialBlock>,
    /**
     * Revisión del tema (regla permanente de mantenimiento de tutoriales): empieza en 1 y solo se sube cuando
     * el tema se rehace a fondo (rediseño de su pantalla, pasos que cambian de verdad). Los retoques menores
     * no la cambian, para no marcar como «Actualizado» lo que el usuario ya sabe.
     */
    val revision: Int = 1,
    /** Qué cambió en la última revisión (se muestra a quien ya lo había completado). */
    val changes: String? = null,
) {
    val images: List<TutorialBlock.Image> get() = blocks.filterIsInstance<TutorialBlock.Image>()
    val actions: List<TutorialTarget> get() = blocks.filterIsInstance<TutorialBlock.Action>().map { it.target }
}

data class TutorialCategory(
    val id: String,
    val title: String,
    val description: String,
    val icon: TutorialIcon,
    val topics: List<TutorialTopic>,
)

/**
 * Progreso del centro de tutoriales con revisiones: [done] son los temas completados y [seen] la revisión
 * que el usuario vio de cada uno (si falta, la 1: el progreso de antes de que existieran las revisiones).
 * Un tema completado que luego se rehízo sigue contando como completado (no se pierde el progreso), pero
 * queda «Actualizado» hasta que se vuelve a abrir.
 */
object TutorialProgress {
    fun isUpdated(topic: TutorialTopic, done: Set<String>, seen: Map<String, Int>): Boolean =
        topic.id in done && (seen[topic.id] ?: 1) < topic.revision

    fun updated(topics: List<TutorialTopic>, done: Set<String>, seen: Map<String, Int>): Set<String> =
        topics.filter { isUpdated(it, done, seen) }.mapTo(LinkedHashSet()) { it.id }

    /** «id@2,otro@3» ⇄ mapa (solo se guardan las revisiones mayores que 1). */
    fun decode(text: String?): Map<String, Int> = text.orEmpty().split(',').mapNotNull { part ->
        val id = part.substringBeforeLast('@', "").takeIf { it.isNotBlank() } ?: return@mapNotNull null
        val rev = part.substringAfterLast('@').toIntOrNull()?.takeIf { it > 1 } ?: return@mapNotNull null
        id to rev
    }.toMap()

    fun encode(seen: Map<String, Int>): String? =
        seen.filterValues { it > 1 }.toSortedMap().entries.joinToString(",") { "${it.key}@${it.value}" }.takeIf { it.isNotEmpty() }
}

/** Un resultado de la búsqueda local. */
data class TutorialHit(val topic: TutorialTopic, val category: TutorialCategory, val inTitle: Boolean)

object TutorialSearch {
    /** Minúsculas y sin tildes (buscar «categoria» encuentra «Categoría»). */
    fun normalize(text: String): String =
        Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "")

    /**
     * Temas que contienen todas las palabras de [query] (en el título, el resumen o el contenido). Primero
     * los que las tienen en el título. Vacío si no se escribe nada.
     */
    fun search(categories: List<TutorialCategory>, query: String): List<TutorialHit> {
        val words = normalize(query).split(Regex("\\s+")).filter { it.length >= 2 }
        if (words.isEmpty()) return emptyList()
        return categories.flatMap { c ->
            c.topics.mapNotNull { t ->
                val title = normalize(t.title)
                val all = normalize(t.title + " " + t.summary + " " + c.title + " " + t.blocks.joinToString(" ") { it.text })
                if (words.all { it in all }) TutorialHit(t, c, words.all { it in title }) else null
            }
        }.sortedByDescending { it.inTitle }
    }
}

/** Construcción del contenido. */
internal class CategoryBuilder(private val categoryId: String) {
    val topics = mutableListOf<TutorialTopic>()

    fun topic(id: String, title: String, summary: String, revision: Int = 1, changes: String? = null, body: TopicBuilder.() -> Unit) {
        require(revision >= 1 && (revision == 1 || !changes.isNullOrBlank())) { "$id: una revisión nueva necesita decir qué cambió" }
        topics += TutorialTopic("$categoryId/$id", categoryId, title, summary, TopicBuilder().apply(body).blocks, revision, changes)
    }
}

internal class TopicBuilder {
    val blocks = mutableListOf<TutorialBlock>()
    fun p(text: String) { blocks += TutorialBlock.Paragraph(text) }
    fun steps(vararg items: String) { blocks += TutorialBlock.Steps(items.toList()) }
    fun tip(text: String) { blocks += TutorialBlock.Tip(text) }
    fun warn(text: String) { blocks += TutorialBlock.Warning(text) }
    fun image(name: String, caption: String) { blocks += TutorialBlock.Image(name, caption) }
    fun go(target: TutorialTarget) { blocks += TutorialBlock.Action(target) }
}

internal fun category(
    id: String,
    title: String,
    description: String,
    icon: TutorialIcon,
    body: CategoryBuilder.() -> Unit,
) = TutorialCategory(id, title, description, icon, CategoryBuilder(id).apply(body).topics)
