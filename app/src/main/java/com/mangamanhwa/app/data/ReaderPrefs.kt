package com.mangamanhwa.app.data

/**
 * Preferencias del lector de M2 (§15-§17, §22). Cada una tiene tres niveles: la general (Ajustes ›
 * Lector), la de una obra (elegida en el lector para esa obra) y la de esta sesión (solo mientras el
 * lector está abierto). Manda la más concreta: sesión > obra > general. Las de una obra y la general se
 * guardan como texto en los ajustes, así que van en las copias de seguridad; las copias anteriores, que
 * no las tienen, dejan los valores de siempre.
 *
 * Los valores por defecto son el comportamiento de la v1.0.120: activar M2 no cambia nada por sí solo.
 */
enum class ReaderOption(
    /** Clave del ajuste general; la de una obra es «clave_identidad» (como el modo de lectura de siempre). */
    val key: String,
    val label: String,
    /** Se puede elegir para una obra concreta (el brillo y las barras del sistema son del móvil, no de la obra). */
    val perWork: Boolean,
) {
    MODE("reader_mode", "Modo de lectura", true),
    DOUBLE_PAGE("reader_double_page", "Doble página", true),
    ORIENTATION("reader_orientation", "Orientación", true),
    FIT("reader_fit", "Ajuste de la página", true),
    BRIGHTNESS("reader_brightness", "Brillo", false),
    SYSTEM_BARS("reader_system_bars", "Pantalla completa", false),
    ;

    fun workKey(workId: String) = "${key}_$workId"
}

/** Dónde se guarda un cambio hecho desde el lector. */
enum class ReaderScope(val label: String) {
    WORK("Solo esta obra"),
    GENERAL("Todas las obras"),
    SESSION("Solo ahora"),
}

/** Doble página en los modos de páginas (§8). */
enum class DoublePage(val label: String) {
    OFF("Una página"),
    LANDSCAPE("Dos páginas en horizontal"),
    ALWAYS("Dos páginas siempre"),
    ;

    /** ¿Se ven dos páginas con la pantalla así? */
    fun active(landscape: Boolean) = this == ALWAYS || (this == LANDSCAPE && landscape)

    companion object {
        fun from(raw: String?) = entries.firstOrNull { it.name == raw } ?: OFF
    }
}

/** Orientación mientras se lee (§15). Solo afecta a la ventana del lector, nunca al ajuste del móvil. */
enum class ReaderOrientation(val label: String) {
    AUTO("Automática (la del móvil)"),
    PORTRAIT("Vertical"),
    LANDSCAPE("Horizontal"),
    ;

    companion object {
        fun from(raw: String?) = entries.firstOrNull { it.name == raw } ?: AUTO
    }
}

/** Cómo se ajusta una página al espacio (§16), en los modos de páginas. */
enum class PageFit(val label: String) {
    SCREEN("Ajustar a la pantalla"),
    WIDTH("Ajustar al ancho"),
    HEIGHT("Ajustar al alto"),
    ORIGINAL("Tamaño original"),
    ;

    companion object {
        fun from(raw: String?) = entries.firstOrNull { it.name == raw } ?: SCREEN
    }
}

/** Barras del sistema (hora, batería, navegación) mientras se lee (§17). */
enum class SystemBars(val label: String) {
    WITH_MENU("Se ven con el menú del lector"),
    HIDDEN("Siempre ocultas (desliza desde el borde para verlas)"),
    ;

    companion object {
        fun from(raw: String?) = entries.firstOrNull { it.name == raw } ?: WITH_MENU
    }
}

/** Las preferencias del lector ya resueltas (lo que se usa ahora). */
data class ReaderPrefs(
    val mode: ReaderMode = ReaderMode.AUTO,
    val doublePage: DoublePage = DoublePage.OFF,
    val orientation: ReaderOrientation = ReaderOrientation.AUTO,
    val fit: PageFit = PageFit.SCREEN,
    /** Brillo propio del lector (0,05-1); null = el del sistema. */
    val brightness: Float? = null,
    val systemBars: SystemBars = SystemBars.WITH_MENU,
) {
    companion object {
        const val MIN_BRIGHTNESS = 0.05f

        /** El texto guardado de un brillo (o null si es el del sistema o no es válido). */
        fun brightnessOf(raw: String?): Float? = raw?.toFloatOrNull()?.takeIf { it in MIN_BRIGHTNESS..1f }

        /**
         * Resuelve las preferencias con las tres capas (texto por opción): [session] > [work] > [general].
         * Una opción que no se puede elegir por obra ignora lo que diga [work].
         */
        fun resolve(
            general: Map<ReaderOption, String>,
            work: Map<ReaderOption, String> = emptyMap(),
            session: Map<ReaderOption, String> = emptyMap(),
        ): ReaderPrefs {
            fun pick(option: ReaderOption): String? =
                session[option] ?: work[option]?.takeIf { option.perWork } ?: general[option]
            return ReaderPrefs(
                mode = ReaderMode.from(pick(ReaderOption.MODE)),
                doublePage = DoublePage.from(pick(ReaderOption.DOUBLE_PAGE)),
                orientation = ReaderOrientation.from(pick(ReaderOption.ORIENTATION)),
                fit = PageFit.from(pick(ReaderOption.FIT)),
                // «SYSTEM» en una capa más concreta vuelve al brillo del sistema aunque la general tenga otro.
                brightness = brightnessOf(pick(ReaderOption.BRIGHTNESS)),
                systemBars = SystemBars.from(pick(ReaderOption.SYSTEM_BARS)),
            )
        }

        /** Valor guardado para «el brillo del sistema». */
        const val SYSTEM_BRIGHTNESS = "SYSTEM"
    }
}

/**
 * De dónde sale cada preferencia del lector abierto (para decirlo en sus ajustes): de esta sesión, de
 * la obra o la general.
 */
data class ReaderPrefLayers(
    val general: Map<ReaderOption, String> = emptyMap(),
    val work: Map<ReaderOption, String> = emptyMap(),
    val session: Map<ReaderOption, String> = emptyMap(),
) {
    val effective: ReaderPrefs get() = ReaderPrefs.resolve(general, work, session)

    fun scopeOf(option: ReaderOption): ReaderScope? = when {
        option in session -> ReaderScope.SESSION
        option.perWork && option in work -> ReaderScope.WORK
        option in general -> ReaderScope.GENERAL
        else -> null
    }
}

/**
 * El modo «Automático» (M2 §7): decide con datos fiables del formato, no solo por el país de origen ni
 * por el título, y dice por qué. Orden:
 * 1. Etiquetas de la fuente que describen la forma de las páginas (webtoon, tira larga): scroll vertical.
 * 2. El formato comprobado de la obra (corrección manual, tipo de MyAnimeList, MangaDex o las etiquetas
 *    de tipo de la fuente; ver [FormatClassifier]): manga → páginas de derecha a izquierda; manhwa o
 *    manhua → scroll vertical.
 * 3. El idioma original, si se conoce (japonés → páginas; coreano o chino → vertical).
 * 4. Sin nada fiable: scroll vertical (sirve para cualquier formato) y se avisa de que se puede elegir.
 *
 * Nunca hay excepciones por título. Lo elegido a mano para una obra va siempre por delante.
 */
object AutoMode {
    data class Decision(val mode: ReaderMode, val reason: String, val reliable: Boolean)

    private val VERTICAL_FORMS = setOf("webtoon", "webtoons", "long strip", "tira larga", "tira vertical")

    fun decide(format: WorkFormat?, genres: List<String>, originalLanguage: String?): Decision {
        val tags = genres.map(FormatClassifier::tagOf).toSet()
        if (tags.any { it in VERTICAL_FORMS }) {
            return Decision(ReaderMode.VERTICAL, "la fuente indica que es una tira vertical (webtoon)", true)
        }
        when (format) {
            WorkFormat.MANGA -> return Decision(ReaderMode.PAGED_RTL, "la obra es un manga", true)
            WorkFormat.MANHWA -> return Decision(ReaderMode.VERTICAL, "la obra es un manhwa", true)
            WorkFormat.MANHUA -> return Decision(ReaderMode.VERTICAL, "la obra es un manhua", true)
            else -> Unit
        }
        when (WorkFormat.ofOrigin(originalLanguage)) {
            WorkFormat.MANGA -> return Decision(ReaderMode.PAGED_RTL, "su idioma original es el japonés", true)
            WorkFormat.MANHWA, WorkFormat.MANHUA -> return Decision(ReaderMode.VERTICAL, "su idioma original es el coreano o el chino", true)
            else -> Unit
        }
        return Decision(ReaderMode.VERTICAL, "no hay datos fiables de su formato (el scroll vertical sirve para todo)", false)
    }
}
