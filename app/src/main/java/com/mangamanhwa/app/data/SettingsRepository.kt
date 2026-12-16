package com.mangamanhwa.app.data

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject

private val Context.dataStore by preferencesDataStore(name = "settings")

data class Settings(
    val readerMode: ReaderMode = ReaderMode.AUTO,
    val dataSaver: Boolean = false,
    val checkUpdates: Boolean = true,
    val skippedVersion: String? = null,
    val notifyNewChapters: Boolean = true,
    /** Mostrar obras a las que les faltan muchos capítulos en español (p. ej. solo quedan del 115 al 122). */
    val showIncomplete: Boolean = false,
    /** Orden de las secciones de la biblioteca. */
    val statusOrder: List<ReadingStatus> = ReadingStatus.DEFAULT_ORDER,
    /** El usuario confirmó que tiene 18 años o más y quiere ver contenido para adultos. */
    val adultContent: Boolean = false,
    /** Botón "+18" encendido (apagado en una instalación nueva; luego se recuerda). */
    val showAdult: Boolean = false,
    /** Selector +18 (Excluir/Todos/Solo +18). Sin la edad confirmada siempre es [AdultFilter.EXCLUDE]. */
    val adultFilter: AdultFilter = AdultFilter.EXCLUDE,
    /** En qué orden se buscan proveedores para las obras de MyAnimeList (ver [SourcePriority]). */
    val sourcePriority: SourcePriority = SourcePriority.MANGADEX_FIRST,
    /** Cada cuánto se hace la copia automática (por defecto, una al día). */
    val backupFrequency: com.mangamanhwa.app.data.backup.BackupFrequency = com.mangamanhwa.app.data.backup.BackupFrequency.DAILY,
    /** Cuántas copias automáticas se conservan (las manuales no se borran solas). */
    val backupKeep: Int = com.mangamanhwa.app.data.backup.BackupRetention.DEFAULT_KEEP,
    /** Carpeta elegida para las copias (URI de documentos); null = carpeta privada de la app. */
    val backupFolder: String? = null,
    /** Orden de las secciones de Inicio y las que el usuario ocultó. */
    val homeOrder: List<HomeSection> = HomeSection.DEFAULT_ORDER,
    val homeHidden: Set<HomeSection> = emptySet(),
    /** Colores elegidos en Apariencia ("ACCENT=ff…;…"); vacío = los de Shiori. */
    val themeColors: String = "",
    /** Modalidad de búsqueda en "Todas las fuentes" (la exhaustiva no se guarda: se pide cada vez). */
    val searchMode: SearchMode = SearchMode.EXTENDED,
    /** Prioridad de cada fuente de extensión (las que no están aquí son normales). */
    val sourceTiers: Map<Long, SourceTier> = emptyMap(),
    /** Con el botón "+18" apagado: qué se hace con las obras que no se sabe si son para adultos. */
    val adultMode: AdultMode = AdultMode.BALANCED,
    /** Filtros de calidad de Explorar y Descubrir (nunca afectan a la biblioteca). */
    val quality: QualityFilters = QualityFilters(),
    /** Cómo se ve la biblioteca: cuadrícula de 2, 3 o 4 columnas, o lista. */
    val libraryLayout: LibraryLayout = LibraryLayout.GRID3,
    /** M3 §9: criterio de orden de la Biblioteca (nombre de `LibrarySort`; null = el de siempre). */
    val librarySort: String? = null,
    /** M3 §9: dirección del orden (null = la natural del criterio). */
    val librarySortAscending: Boolean? = null,
    /** M4 §13: orden de la lista de colecciones (nombre de `CollectionListSort`; null = el personalizado). */
    val collectionsSort: String? = null,
    /** M4 §13: qué colecciones se ven (Todas, Manuales, Inteligentes; null = todas). */
    val collectionsKind: String? = null,
    /** M3 §17: pesos de la valoración avanzada para las valoraciones nuevas (null = los originales). */
    val ratingWeights: String? = null,
    /** Visualización de Descargas (independiente de la Biblioteca; por defecto, lista). */
    val downloadsLayout: LibraryLayout = LibraryLayout.LIST,
    /** Cuándo se da un capítulo por leído (sin tiempo mínimo en ningún caso). */
    val completion: CompletionMode = CompletionMode.AUTO,
    /** Qué se sincroniza con MyAnimeList (ver docs/myanimelist.md). */
    val mal: MalOptions = MalOptions(),
    /** Precarga de los capítulos siguientes en el lector (auditoría v1.0.62 §4). */
    val prefetch: PrefetchOptions = PrefetchOptions(),
    /** Descargas automáticas por obra (M1): qué se baja y si solo con Wi-Fi (por defecto, sí). */
    val autoDownloadMode: com.mangamanhwa.app.data.download.AutoDownloadMode = com.mangamanhwa.app.data.download.AutoDownloadMode.PENDING,
    val autoDownloadWifiOnly: Boolean = true,
    /** Se restauró una copia con descargas automáticas: no se empieza hasta que el usuario lo confirme. */
    val autoDownloadsAwaitConfirm: Boolean = false,
    /** Avisos de las descargas (M1.2): independientes de los de capítulos nuevos. */
    val downloadNotices: DownloadNotices = DownloadNotices(),
    /** Calendario y avisos (M1.1): qué obras se siguen y cada cuánto se mira el día previsto. */
    val tracking: com.mangamanhwa.app.data.calendar.TrackingPrefs = com.mangamanhwa.app.data.calendar.TrackingPrefs(),
    /** Preferencias generales del lector de M2 (doble página, orientación, ajuste, brillo, pantalla completa). */
    val reader: ReaderPrefs = ReaderPrefs(),
)

/**
 * Avisos de las descargas (M1.2 §13): progreso mientras se descarga, aviso al terminar y aviso de
 * errores (todos activados por defecto) y sonido al terminar (desactivado por defecto). Van en las
 * copias. Desactivar los avisos de capítulos nuevos no los desactiva.
 */
data class DownloadNotices(
    val progress: Boolean = true,
    val finished: Boolean = true,
    val errors: Boolean = true,
    val sound: Boolean = false,
)

/**
 * Precarga del lector: cuántos capítulos siguientes se preparan (0 = nada; por defecto 1), solo con
 * Wi-Fi o redes sin límite de datos (por defecto, sí) y el tamaño de la caché temporal de imágenes
 * (independiente de las descargas, que nunca se borran solas).
 */
data class PrefetchOptions(
    val chapters: Int = 1,
    val wifiOnly: Boolean = true,
    val cacheMb: Int = DEFAULT_CACHE_MB,
) {
    companion object {
        val CHAPTER_OPTIONS = listOf(0, 1, 2)
        val CACHE_OPTIONS = listOf(150, 250, 500, 1000)
        const val DEFAULT_CACHE_MB = 250
    }
}

/** Cuándo se marca un capítulo como leído al llegar a su final. */
/**
 * Qué se sincroniza con MyAnimeList. La sincronización automática periódica sigue en
 * [com.mangamanhwa.app.data.mal.MalSync.autoSync]. Nada de esto borra nunca nada en MyAnimeList.
 */
data class MalOptions(
    /** Enviar los capítulos leídos (solo avanzan: nunca se reducen en MyAnimeList). */
    val chapters: Boolean = true,
    /** Enviar y recibir el estado de lectura (Leyendo, Completado…). */
    val statuses: Boolean = true,
    /** Traer tu nota de MyAnimeList para verla en la ficha (aparte de tu valoración de Shiori, que nunca se envía). */
    val scores: Boolean = true,
    /** Añadir a tu lista de MyAnimeList las obras vinculadas que aún no están en ella. */
    val autoAdd: Boolean = true,
    /** Enviar lo pendiente en cuanto vuelva la conexión, aunque la app esté cerrada. */
    val pushOnReconnect: Boolean = true,
    /** Traer a Shiori lo que cambies en MyAnimeList (estado y capítulos leídos). */
    val importRemote: Boolean = true,
)

enum class CompletionMode(val label: String, val description: String) {
    AUTO(
        "Automático",
        "Al llegar al final leyendo, o al pulsar «Siguiente» después de verlo, sea a la velocidad que sea. Si saltas al final de golpe, no se marca solo: el lector ofrece marcarlo.",
    ),
    CONFIRM(
        "Preguntar si salto al final",
        "Igual que el automático, pero si llegas al final de un salto (barra de páginas o capítulo abierto en su última página) te pregunta si lo marcas.",
    ),
    MANUAL(
        "Manual",
        "Nunca se marca solo: al final del capítulo aparece «Marcar como leído» (y se puede marcar en la ficha).",
    ),
    ;

    companion object {
        fun from(raw: String?) = entries.firstOrNull { it.name == raw } ?: AUTO
    }
}

/** Modalidad de búsqueda en muchas fuentes. */
enum class SearchMode(val label: String, val description: String) {
    QUICK("Rápida", "Solo tus proveedores principales (y MangaDex)."),
    EXTENDED("Ampliada", "Proveedores principales y secundarios (y MangaDex)."),
    EXHAUSTIVE("Exhaustiva", "Todas las fuentes activadas y compatibles. Tarda más; solo cuando la pides."),
    ;

    companion object {
        /** Las que se pueden dejar elegidas (la exhaustiva se pide cada vez). */
        val SAVED = listOf(QUICK, EXTENDED)
        fun from(raw: String?) = SAVED.firstOrNull { it.name == raw } ?: EXTENDED
    }
}

/** Prioridad de una fuente de extensión en las búsquedas. */
enum class SourceTier(val code: Char, val label: String) {
    PRIMARY('P', "Principal"),
    SECONDARY('S', "Secundario"),
    NORMAL('N', "Normal"),
    /** No se consulta en Explorar ni en Descubrir (sigue instalada; la biblioteca no cambia). */
    EXCLUDED('X', "Excluido"),
    /**
     * Confirmado por el usuario: la fuente solo publica cómics occidentales o novelas. No se consulta
     * en ninguna búsqueda (nunca se decide solo por el nombre de la extensión).
     */
    INCOMPATIBLE('I', "Formato incompatible"),
    /** Revisada por el usuario: mezcla formatos; se consulta como normal y se filtra obra a obra. */
    MIXED('M', "Mixta"),
    ;

    /** No se consulta en Explorar ni en Descubrir. */
    val skipped: Boolean get() = this == EXCLUDED || this == INCOMPATIBLE

    companion object {
        fun parse(raw: String?): Map<Long, SourceTier> = raw.orEmpty().split(';').mapNotNull { item ->
            val id = item.substringBefore(':').toLongOrNull() ?: return@mapNotNull null
            val tier = entries.firstOrNull { it.code == item.substringAfter(':', "").firstOrNull() } ?: return@mapNotNull null
            if (tier == NORMAL) null else id to tier
        }.toMap()

        fun encode(tiers: Map<Long, SourceTier>): String =
            tiers.filterValues { it != NORMAL }.entries.sortedBy { it.key }.joinToString(";") { "${it.key}:${it.value.code}" }
    }
}

/**
 * Selector +18 de Explorar (etapa C.0 §4). No es un género: decide qué obras se ven según su
 * clasificación de edad. Solo se puede salir de [EXCLUDE] con la edad confirmada en Ajustes.
 */
enum class AdultFilter(val label: String, val description: String) {
    EXCLUDE("Excluir +18", "No se muestran obras para adultos (según el modo Equilibrado o Estricto)."),
    ALL("Todos", "Se muestran todas las obras, también las de adultos."),
    ONLY("Solo +18", "Solo obras clasificadas como para adultos con seguridad; nunca las que no se sabe."),
    ;

    companion object {
        fun from(raw: String?, legacyShow: Boolean) = entries.firstOrNull { it.name == raw } ?: if (legacyShow) ALL else EXCLUDE
    }
}

/** Con el selector "+18" en «Excluir +18». */
enum class AdultMode(val label: String, val description: String) {
    BALANCED("Equilibrado", "Oculta las obras identificadas como para adultos; muestra las que no se sabe."),
    STRICT("Estricto", "Oculta también las obras que no se sabe si son para adultos."),
    ;

    companion object {
        fun from(raw: String?) = entries.firstOrNull { it.name == raw } ?: BALANCED
    }
}

/** Filtros de calidad de Explorar y Descubrir. Cada uno es independiente. */
data class QualityFilters(
    /** Ocultar las obras sin portada (confirmado: la fuente no da ninguna o no carga). */
    val hideNoCover: Boolean = false,
    /** Ocultar las obras con cero capítulos en español (comprobado, no por un error de la fuente). */
    val hideZeroChapters: Boolean = true,
    /** Ocultar las obras cuyos capítulos aún no se han podido comprobar. */
    val hideUnchecked: Boolean = false,
    /** Ocultar las obras de formato desconocido (ni manga, ni manhwa, ni manhua comprobado). */
    val hideUnknownFormat: Boolean = false,
)

/** Visualización de la biblioteca. */
enum class LibraryLayout(val label: String, val columns: Int) {
    GRID2("2 columnas", 2),
    GRID3("3 columnas", 3),
    GRID4("4 columnas", 4),
    LIST("Lista", 1),
    ;

    val isList: Boolean get() = this == LIST

    companion object {
        fun from(raw: String?) = entries.firstOrNull { it.name == raw } ?: GRID3
    }
}

class SettingsRepository(private val context: Context) {
    private object Keys {
        val readerMode = stringPreferencesKey("reader_mode")
        val dataSaver = booleanPreferencesKey("data_saver")
        val checkUpdates = booleanPreferencesKey("check_updates")
        val skippedVersion = stringPreferencesKey("skipped_version")
        val notifyNewChapters = booleanPreferencesKey("notify_new_chapters")
        val showIncomplete = booleanPreferencesKey("show_incomplete")
        val statusOrder = stringPreferencesKey("status_order")
        val adultContent = booleanPreferencesKey("adult_content")
        val showAdult = booleanPreferencesKey("show_adult")
        val adultFilter = stringPreferencesKey("adult_filter")
        val sourcePriority = stringPreferencesKey("source_priority")
        /** Ajuste antiguo («cada tantas horas»): solo se lee para elegir la frecuencia la primera vez. */
        val autoBackupHours = stringPreferencesKey("auto_backup_hours")
        val backupFrequency = stringPreferencesKey("backup_frequency")
        val backupKeep = stringPreferencesKey("backup_keep")
        val backupFolder = stringPreferencesKey("backup_folder")
        val homeOrder = stringPreferencesKey("home_order")
        val homeHidden = stringPreferencesKey("home_hidden")
        val themeColors = stringPreferencesKey("theme_colors")
        val searchMode = stringPreferencesKey("search_mode")
        val sourceTiers = stringPreferencesKey("source_tiers")
        val adultMode = stringPreferencesKey("adult_mode")
        val hideNoCover = booleanPreferencesKey("hide_no_cover")
        val hideZeroChapters = booleanPreferencesKey("hide_zero_chapters")
        val hideUnchecked = booleanPreferencesKey("hide_unchecked")
        val hideUnknownFormat = booleanPreferencesKey("hide_unknown_format")
        val libraryLayout = stringPreferencesKey("library_layout")
        val librarySort = stringPreferencesKey("library_sort")
        val librarySortAscending = booleanPreferencesKey("library_sort_ascending")
        val collectionsSort = stringPreferencesKey("collections_sort")
        val collectionsKind = stringPreferencesKey("collections_kind")
        val ratingWeights = stringPreferencesKey("rating_weights")
        val downloadsLayout = stringPreferencesKey("downloads_layout")
        val completion = stringPreferencesKey("chapter_completion")
        val prefetchChapters = stringPreferencesKey("prefetch_chapters")
        val prefetchWifiOnly = booleanPreferencesKey("prefetch_wifi_only")
        val readerCacheMb = stringPreferencesKey("reader_cache_mb")
        val autoDownloadMode = stringPreferencesKey("auto_download_mode")
        val autoDownloadWifiOnly = booleanPreferencesKey("auto_download_wifi_only")
        val autoDownloadsAwaitConfirm = booleanPreferencesKey("auto_downloads_await_confirm")
        val downloadNotifyProgress = booleanPreferencesKey("download_notify_progress")
        val downloadNotifyFinished = booleanPreferencesKey("download_notify_finished")
        val downloadNotifyErrors = booleanPreferencesKey("download_notify_errors")
        val downloadNotifySound = booleanPreferencesKey("download_notify_sound")
        val calendarPaused = booleanPreferencesKey("calendar_include_paused")
        val calendarPlanned = booleanPreferencesKey("calendar_include_planned")
        val calendarAltSources = booleanPreferencesKey("calendar_alt_sources")
        val calendarEstimated = booleanPreferencesKey("calendar_show_estimated")
        val calendarCatalogs = booleanPreferencesKey("calendar_public_catalogs")
        val calendarExpectedHours = stringPreferencesKey("calendar_expected_day_hours")
        val malChapters = booleanPreferencesKey("mal_send_chapters")
        val malStatus = booleanPreferencesKey("mal_send_status")
        val malScore = booleanPreferencesKey("mal_import_score")
        val malAutoAdd = booleanPreferencesKey("mal_auto_add")
        val malReconnect = booleanPreferencesKey("mal_push_on_reconnect")
        val malImport = booleanPreferencesKey("mal_import_remote")
        /** La bienvenida ya se mostró en este móvil (o se decidió no mostrarla). */
        val welcomeSeen = booleanPreferencesKey("welcome_seen")
        /** Temas de los tutoriales marcados como completados (identificadores separados por comas). */
        val tutorialsDone = stringPreferencesKey("tutorials_done")
        val tutorialsSeen = stringPreferencesKey("tutorials_revisions")
        fun mangaMode(mangaId: String) = stringPreferencesKey("reader_mode_$mangaId")
        fun chapterOrder(workId: String) = androidx.datastore.preferences.core.booleanPreferencesKey("chapters_asc_$workId")
    }

    val settings: Flow<Settings> = context.dataStore.data.map { it.toSettings() }

    suspend fun current(): Settings = settings.first()

    private fun Preferences.toSettings() = Settings(
        readerMode = ReaderMode.from(this[Keys.readerMode]),
        dataSaver = this[Keys.dataSaver] ?: false,
        checkUpdates = this[Keys.checkUpdates] ?: true,
        skippedVersion = this[Keys.skippedVersion],
        notifyNewChapters = this[Keys.notifyNewChapters] ?: true,
        showIncomplete = this[Keys.showIncomplete] ?: false,
        statusOrder = ReadingStatus.parseOrder(this[Keys.statusOrder]),
        adultContent = this[Keys.adultContent] ?: false,
        showAdult = (this[Keys.adultContent] ?: false) && (this[Keys.showAdult] ?: false),
        adultFilter = if (this[Keys.adultContent] == true) AdultFilter.from(this[Keys.adultFilter], this[Keys.showAdult] ?: false) else AdultFilter.EXCLUDE,
        sourcePriority = SourcePriority.from(this[Keys.sourcePriority]),
        backupFrequency = com.mangamanhwa.app.data.backup.BackupFrequency.from(
            this[Keys.backupFrequency],
            this[Keys.autoBackupHours]?.toIntOrNull(),
        ),
        backupKeep = this[Keys.backupKeep]?.toIntOrNull()?.takeIf { it in com.mangamanhwa.app.data.backup.BackupRetention.KEEP_OPTIONS }
            ?: com.mangamanhwa.app.data.backup.BackupRetention.DEFAULT_KEEP,
        backupFolder = this[Keys.backupFolder],
        homeOrder = HomeSection.parseOrder(this[Keys.homeOrder]),
        homeHidden = HomeSection.parseSet(this[Keys.homeHidden]),
        themeColors = this[Keys.themeColors].orEmpty(),
        searchMode = SearchMode.from(this[Keys.searchMode]),
        sourceTiers = SourceTier.parse(this[Keys.sourceTiers]),
        adultMode = AdultMode.from(this[Keys.adultMode]),
        quality = QualityFilters(
            hideNoCover = this[Keys.hideNoCover] ?: false,
            hideZeroChapters = this[Keys.hideZeroChapters] ?: true,
            hideUnchecked = this[Keys.hideUnchecked] ?: false,
            hideUnknownFormat = this[Keys.hideUnknownFormat] ?: false,
        ),
        libraryLayout = LibraryLayout.from(this[Keys.libraryLayout]),
        librarySort = this[Keys.librarySort],
        librarySortAscending = this[Keys.librarySortAscending],
        collectionsSort = this[Keys.collectionsSort],
        collectionsKind = this[Keys.collectionsKind],
        ratingWeights = this[Keys.ratingWeights],
        downloadsLayout = this[Keys.downloadsLayout]?.let(LibraryLayout::from) ?: LibraryLayout.LIST,
        completion = CompletionMode.from(this[Keys.completion]),
        mal = MalOptions(
            chapters = this[Keys.malChapters] ?: true,
            statuses = this[Keys.malStatus] ?: true,
            scores = this[Keys.malScore] ?: true,
            autoAdd = this[Keys.malAutoAdd] ?: true,
            pushOnReconnect = this[Keys.malReconnect] ?: true,
            importRemote = this[Keys.malImport] ?: true,
        ),
        prefetch = PrefetchOptions(
            chapters = this[Keys.prefetchChapters]?.toIntOrNull()?.takeIf { it in PrefetchOptions.CHAPTER_OPTIONS } ?: 1,
            wifiOnly = this[Keys.prefetchWifiOnly] ?: true,
            cacheMb = this[Keys.readerCacheMb]?.toIntOrNull()?.takeIf { it in PrefetchOptions.CACHE_OPTIONS } ?: PrefetchOptions.DEFAULT_CACHE_MB,
        ),
        autoDownloadMode = com.mangamanhwa.app.data.download.AutoDownloadMode.from(this[Keys.autoDownloadMode]),
        autoDownloadWifiOnly = this[Keys.autoDownloadWifiOnly] ?: true,
        autoDownloadsAwaitConfirm = this[Keys.autoDownloadsAwaitConfirm] ?: false,
        downloadNotices = DownloadNotices(
            progress = this[Keys.downloadNotifyProgress] ?: true,
            finished = this[Keys.downloadNotifyFinished] ?: true,
            errors = this[Keys.downloadNotifyErrors] ?: true,
            sound = this[Keys.downloadNotifySound] ?: false,
        ),
        tracking = com.mangamanhwa.app.data.calendar.TrackingPrefs(
            includePaused = this[Keys.calendarPaused] ?: true,
            includePlanned = this[Keys.calendarPlanned] ?: false,
            altSources = this[Keys.calendarAltSources] ?: true,
            showEstimated = this[Keys.calendarEstimated] ?: true,
            catalogs = this[Keys.calendarCatalogs] ?: true,
            expectedDayHours = this[Keys.calendarExpectedHours]?.toIntOrNull()
                ?.takeIf { it in com.mangamanhwa.app.data.calendar.TrackingPrefs.EXPECTED_DAY_OPTIONS } ?: 3,
        ),
        reader = ReaderPrefs.resolve(readerGeneral()),
    )

    /** Las preferencias generales del lector, como texto (las que el usuario eligió). */
    private fun Preferences.readerGeneral(): Map<ReaderOption, String> =
        ReaderOption.entries.mapNotNull { option -> this[stringPreferencesKey(option.key)]?.let { option to it } }.toMap()

    /**
     * Las capas de preferencias del lector para una obra (M2 §22): la general y la de la obra, buscada por
     * [workKeys] en orden (su identidad y después sus referencias, como el modo de lectura de siempre).
     */
    suspend fun readerLayers(workKeys: List<String>): ReaderPrefLayers {
        val prefs = context.dataStore.data.first()
        val work = ReaderOption.entries.filter { it.perWork }.mapNotNull { option ->
            workKeys.firstNotNullOfOrNull { id -> prefs[stringPreferencesKey(option.workKey(id))] }?.let { option to it }
        }.toMap()
        return ReaderPrefLayers(general = prefs.readerGeneral(), work = work)
    }

    /**
     * Guarda una preferencia del lector: para la obra [workId] o, si es null, la general. [value] null la
     * quita (la obra vuelve a usar la general; la general vuelve a la de siempre).
     */
    suspend fun setReaderOption(option: ReaderOption, value: String?, workId: String? = null) = edit { prefs ->
        val key = stringPreferencesKey(if (workId != null && option.perWork) option.workKey(workId) else option.key)
        if (value == null) prefs.remove(key) else prefs[key] = value
    }

    suspend fun setReaderMode(mode: ReaderMode) = edit { it[Keys.readerMode] = mode.name }
    suspend fun setDataSaver(enabled: Boolean) = edit { it[Keys.dataSaver] = enabled }
    suspend fun setCheckUpdates(enabled: Boolean) = edit { it[Keys.checkUpdates] = enabled }
    suspend fun setNotifyNewChapters(enabled: Boolean) = edit { it[Keys.notifyNewChapters] = enabled }
    suspend fun setShowIncomplete(enabled: Boolean) = edit { it[Keys.showIncomplete] = enabled }
    suspend fun setAdultContent(enabled: Boolean) {
        ContentPrefs.adult.value = enabled
        if (!enabled) {
            ContentPrefs.showAdult.value = false
            ContentPrefs.onlyAdult.value = false
        }
        edit {
            it[Keys.adultContent] = enabled
            if (!enabled) {
                it[Keys.showAdult] = false
                it[Keys.adultFilter] = AdultFilter.EXCLUDE.name
            }
        }
    }

    /** Botón "+18" de antes (encendido = Todos): se recuerda (solo con la edad confirmada). */
    suspend fun setShowAdult(enabled: Boolean) = setAdultFilter(if (enabled) AdultFilter.ALL else AdultFilter.EXCLUDE)

    /** Selector +18: se recuerda al volver a abrir Shiori (solo sale de «Excluir» con la edad confirmada). */
    suspend fun setAdultFilter(filter: AdultFilter) = edit {
        val allowed = if (it[Keys.adultContent] == true) filter else AdultFilter.EXCLUDE
        ContentPrefs.showAdult.value = allowed != AdultFilter.EXCLUDE
        ContentPrefs.onlyAdult.value = allowed == AdultFilter.ONLY
        it[Keys.adultFilter] = allowed.name
        // Para las versiones anteriores (y las copias de seguridad que las restauren).
        it[Keys.showAdult] = allowed != AdultFilter.EXCLUDE
    }

    suspend fun setSourcePriority(priority: SourcePriority) = edit { it[Keys.sourcePriority] = priority.name }
    suspend fun setBackupFrequency(frequency: com.mangamanhwa.app.data.backup.BackupFrequency) =
        edit { it[Keys.backupFrequency] = frequency.name }
    suspend fun setBackupKeep(count: Int) = edit { it[Keys.backupKeep] = count.toString() }
    suspend fun setBackupFolder(uri: String?) = edit {
        if (uri == null) it.remove(Keys.backupFolder) else it[Keys.backupFolder] = uri
    }
    suspend fun setStatusOrder(order: List<ReadingStatus>) =
        edit { it[Keys.statusOrder] = order.joinToString(",") { s -> s.name } }
    suspend fun setHomeLayout(order: List<HomeSection>, hidden: Set<HomeSection>) = edit {
        it[Keys.homeOrder] = order.joinToString(",") { s -> s.name }
        it[Keys.homeHidden] = hidden.joinToString(",") { s -> s.name }
    }
    suspend fun setThemeColors(encoded: String) = edit { it[Keys.themeColors] = encoded }
    suspend fun setSearchMode(mode: SearchMode) = edit { if (mode in SearchMode.SAVED) it[Keys.searchMode] = mode.name }
    suspend fun setSourceTier(sourceId: Long, tier: SourceTier) = edit {
        val tiers = SourceTier.parse(it[Keys.sourceTiers]).toMutableMap()
        if (tier == SourceTier.NORMAL) tiers.remove(sourceId) else tiers[sourceId] = tier
        it[Keys.sourceTiers] = SourceTier.encode(tiers)
    }
    suspend fun setAdultMode(mode: AdultMode) = edit {
        ContentPrefs.strict.value = mode == AdultMode.STRICT
        it[Keys.adultMode] = mode.name
    }
    suspend fun setQuality(filters: QualityFilters) = edit {
        it[Keys.hideNoCover] = filters.hideNoCover
        it[Keys.hideZeroChapters] = filters.hideZeroChapters
        it[Keys.hideUnchecked] = filters.hideUnchecked
        it[Keys.hideUnknownFormat] = filters.hideUnknownFormat
    }
    suspend fun setLibraryLayout(layout: LibraryLayout) = edit { it[Keys.libraryLayout] = layout.name }

    /** M3 §9: orden de la Biblioteca (se recuerda y va en las copias de seguridad, como la visualización). */
    suspend fun setLibrarySort(sort: String, ascending: Boolean) = edit {
        it[Keys.librarySort] = sort
        it[Keys.librarySortAscending] = ascending
    }

    /** M4 §13: orden y filtro de la lista de colecciones (se recuerdan y van en las copias). */
    suspend fun setCollectionsSort(sort: String) = edit { it[Keys.collectionsSort] = sort }
    suspend fun setCollectionsKind(kind: String?) = edit {
        if (kind == null) it.remove(Keys.collectionsKind) else it[Keys.collectionsKind] = kind
    }

    /**
     * M3 §17: pesos de la valoración avanzada (codificados con `RatingWeights.encode`); null vuelve a los
     * originales. Solo cambian las valoraciones que se hagan después: cada valoración guarda los suyos.
     */
    suspend fun setRatingWeights(encoded: String?) = edit {
        if (encoded == null) it.remove(Keys.ratingWeights) else it[Keys.ratingWeights] = encoded
    }

    suspend fun setDownloadsLayout(layout: LibraryLayout) = edit { it[Keys.downloadsLayout] = layout.name }
    suspend fun setCompletion(mode: CompletionMode) = edit { it[Keys.completion] = mode.name }
    suspend fun setPrefetchChapters(count: Int) = edit { it[Keys.prefetchChapters] = count.coerceIn(0, 2).toString() }
    suspend fun setPrefetchWifiOnly(enabled: Boolean) = edit { it[Keys.prefetchWifiOnly] = enabled }
    suspend fun setAutoDownloadMode(mode: com.mangamanhwa.app.data.download.AutoDownloadMode) = edit { it[Keys.autoDownloadMode] = mode.name }
    suspend fun setAutoDownloadWifiOnly(enabled: Boolean) = edit { it[Keys.autoDownloadWifiOnly] = enabled }
    suspend fun setAutoDownloadsAwaitConfirm(waiting: Boolean) = edit { it[Keys.autoDownloadsAwaitConfirm] = waiting }
    suspend fun setDownloadNotifyProgress(on: Boolean) = edit { it[Keys.downloadNotifyProgress] = on }
    suspend fun setDownloadNotifyFinished(on: Boolean) = edit { it[Keys.downloadNotifyFinished] = on }
    suspend fun setDownloadNotifyErrors(on: Boolean) = edit { it[Keys.downloadNotifyErrors] = on }
    suspend fun setDownloadNotifySound(on: Boolean) = edit { it[Keys.downloadNotifySound] = on }
    suspend fun setCalendarIncludePaused(on: Boolean) = edit { it[Keys.calendarPaused] = on }
    suspend fun setCalendarIncludePlanned(on: Boolean) = edit { it[Keys.calendarPlanned] = on }
    suspend fun setCalendarAltSources(on: Boolean) = edit { it[Keys.calendarAltSources] = on }
    suspend fun setCalendarShowEstimated(on: Boolean) = edit { it[Keys.calendarEstimated] = on }
    suspend fun setCalendarCatalogs(on: Boolean) = edit { it[Keys.calendarCatalogs] = on }
    suspend fun setCalendarExpectedDayHours(hours: Int) = edit { it[Keys.calendarExpectedHours] = hours.toString() }

    /**
     * Tamaño de la caché temporal de imágenes. También se apunta aparte (lectura inmediata al abrir la
     * app, cuando se crea el cargador de imágenes): el cambio se aplica la próxima vez que se abra.
     */
    suspend fun setReaderCacheMb(mb: Int) {
        val value = mb.takeIf { it in PrefetchOptions.CACHE_OPTIONS } ?: PrefetchOptions.DEFAULT_CACHE_MB
        edit { it[Keys.readerCacheMb] = value.toString() }
        ImageCacheSize.save(context, value)
    }
    suspend fun setMal(options: MalOptions) = edit {
        it[Keys.malChapters] = options.chapters
        it[Keys.malStatus] = options.statuses
        it[Keys.malScore] = options.scores
        it[Keys.malAutoAdd] = options.autoAdd
        it[Keys.malReconnect] = options.pushOnReconnect
        it[Keys.malImport] = options.importRemote
    }
    suspend fun skipVersion(tag: String) = edit { it[Keys.skippedVersion] = tag }

    /** Modo de lectura elegido para una obra concreta (o null si usa el general). */
    suspend fun mangaReaderMode(mangaId: String): ReaderMode? =
        context.dataStore.data.first()[Keys.mangaMode(mangaId)]?.let(ReaderMode::from)

    /**
     * El modo de la obra buscando en varios identificadores, en orden: su identidad y luego sus
     * referencias (los modos elegidos antes de la identidad propia se guardaron con la de la fuente).
     */
    suspend fun mangaReaderMode(ids: List<String>): ReaderMode? {
        val prefs = context.dataStore.data.first()
        return ids.firstNotNullOfOrNull { id -> prefs[Keys.mangaMode(id)]?.let(ReaderMode::from) }
    }

    suspend fun setMangaReaderMode(mangaId: String, mode: ReaderMode) =
        edit { it[Keys.mangaMode(mangaId)] = mode.name }

    /** Orden de la lista de capítulos de una obra (true = del 1 al último). Por defecto, del último al 1. */
    fun chapterOrder(workId: String): Flow<Boolean> = context.dataStore.data.map { it[Keys.chapterOrder(workId)] ?: false }

    suspend fun setChapterOrder(workId: String, ascending: Boolean) = edit { it[Keys.chapterOrder(workId)] = ascending }

    // ---- Bienvenida y tutoriales (revisión v1.0.89 §15-17) ----

    /** null: nunca se decidió (instalación nueva sin abrir aún la bienvenida). */
    val welcomeSeen: Flow<Boolean?> = context.dataStore.data.map { it[Keys.welcomeSeen] }

    suspend fun setWelcomeSeen() = edit { it[Keys.welcomeSeen] = true }

    /** Solo pruebas: como una instalación nueva que aún no ha visto la bienvenida. */
    internal suspend fun forgetWelcome() = edit { it.remove(Keys.welcomeSeen) }

    /** Temas de los tutoriales que el usuario marcó como completados. */
    val tutorialsDone: Flow<Set<String>> = context.dataStore.data.map { prefs ->
        prefs[Keys.tutorialsDone].orEmpty().split(',').filter { it.isNotBlank() }.toSet()
    }

    /** Revisión vista de cada tema completado (las que no aparecen son la 1). */
    val tutorialsSeen: Flow<Map<String, Int>> = context.dataStore.data.map { prefs ->
        com.mangamanhwa.app.data.tutorials.TutorialProgress.decode(prefs[Keys.tutorialsSeen])
    }

    /** Marca o desmarca [id] como completado; al marcarlo se anota la revisión [revision] que se ha visto. */
    suspend fun setTutorialDone(id: String, done: Boolean, revision: Int = 1) = edit { prefs ->
        val now = prefs[Keys.tutorialsDone].orEmpty().split(',').filter { it.isNotBlank() }.toMutableSet()
        if (done) now += id else now -= id
        if (now.isEmpty()) prefs.remove(Keys.tutorialsDone) else prefs[Keys.tutorialsDone] = now.sorted().joinToString(",")
        writeSeen(prefs, id, if (done) revision else null)
    }

    /**
     * Se abrió el tema [id] en su revisión [revision]: si estaba completado y era de una revisión anterior,
     * deja de aparecer como «Actualizado» (sigue completado). Si no estaba completado, no cambia nada.
     */
    suspend fun markTutorialSeen(id: String, revision: Int) = edit { prefs ->
        val done = prefs[Keys.tutorialsDone].orEmpty().split(',').any { it == id }
        if (!done) return@edit
        val seen = com.mangamanhwa.app.data.tutorials.TutorialProgress.decode(prefs[Keys.tutorialsSeen])
        if ((seen[id] ?: 1) < revision) writeSeen(prefs, id, revision)
    }

    private fun writeSeen(prefs: androidx.datastore.preferences.core.MutablePreferences, id: String, revision: Int?) {
        val progress = com.mangamanhwa.app.data.tutorials.TutorialProgress
        val seen = progress.decode(prefs[Keys.tutorialsSeen]).toMutableMap()
        if (revision == null || revision <= 1) seen -= id else seen[id] = revision
        val text = progress.encode(seen)
        if (text == null) prefs.remove(Keys.tutorialsSeen) else prefs[Keys.tutorialsSeen] = text
    }

    /** Reinicia el progreso de los tutoriales (solo si el usuario lo pide). */
    suspend fun resetTutorials() = edit {
        it.remove(Keys.tutorialsDone)
        it.remove(Keys.tutorialsSeen)
    }

    /** Todos los ajustes (para la copia de seguridad), salvo la versión que se decidió saltar. */
    suspend fun exportAll(): JsonObject {
        val prefs = context.dataStore.data.first().asMap()
        return buildJsonObject {
            prefs.forEach { (key, value) ->
                if (key.name in DEVICE_ONLY) return@forEach
                when (value) {
                    is Boolean -> put(key.name, JsonPrimitive(value))
                    is String -> put(key.name, JsonPrimitive(value))
                    else -> Unit
                }
            }
        }
    }

    /** Aplica los ajustes de una copia (solo los de tipo texto o sí/no, que son los que usa Shiori). */
    suspend fun importAll(values: JsonObject) = edit { prefs ->
        values.forEach { (name, element) ->
            if (name in DEVICE_ONLY) return@forEach
            val primitive = element as? JsonPrimitive ?: return@forEach
            if (primitive.isString) {
                prefs[stringPreferencesKey(name)] = primitive.content
            } else {
                primitive.booleanOrNull?.let { prefs[booleanPreferencesKey(name)] = it }
            }
        }
    }

    /**
     * Tras restaurar (M2 §22): los ajustes del lector de una obra de la copia ([values]) pasan a la obra de
     * este móvil con la que se ha unido ([ids]: identidad en la copia → identidad aquí). Si esa obra ya tiene
     * su propio ajuste, se respeta. La clave con la identidad antigua, que ya no es de ninguna obra, se quita.
     */
    suspend fun moveWorkReaderPrefs(values: JsonObject, ids: Map<String, String>) = edit { prefs ->
        val here = ids.values.toSet()
        ids.forEach { (old, new) ->
            if (old == new) return@forEach
            ReaderOption.entries.filter { it.perWork }.forEach { option ->
                val value = (values[option.workKey(old)] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return@forEach
                val target = stringPreferencesKey(option.workKey(new))
                if (prefs[target] == null) prefs[target] = value
                if (old !in here) prefs.remove(stringPreferencesKey(option.workKey(old)))
            }
        }
    }

    /** Ajustes que dependen de este móvil y no van en las copias. */
    private val DEVICE_ONLY = setOf("skipped_version", "backup_folder", "reader_cache_mb", "auto_downloads_await_confirm", "welcome_seen")

    private suspend fun edit(block: (androidx.datastore.preferences.core.MutablePreferences) -> Unit) {
        context.dataStore.edit { block(it) }
    }
}

/** Dónde se busca primero una fuente para las obras de MyAnimeList. MangaDex no es obligatorio. */
enum class SourcePriority(val label: String, val description: String) {
    MANGADEX_FIRST("MangaDex primero", "Si MangaDex no la tiene o le faltan capítulos, se busca en tus extensiones."),
    EXTENSIONS_FIRST("Extensiones primero", "Si tus extensiones no la tienen o les faltan capítulos, se busca en MangaDex."),
    EXTENSIONS_ONLY("Solo extensiones", "No se usa MangaDex para buscar fuente."),
    ;

    companion object {
        fun from(raw: String?) = entries.firstOrNull { it.name == raw } ?: MANGADEX_FIRST
    }
}

/** Tamaño de la caché de imágenes, legible sin esperar a DataStore (el cargador se crea al abrir la app). */
object ImageCacheSize {
    private const val FILE = "image_cache_size"
    private const val KEY = "mb"

    fun save(context: Context, mb: Int) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putInt(KEY, mb).apply()
    }

    fun bytes(context: Context): Long {
        val mb = context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getInt(KEY, PrefetchOptions.DEFAULT_CACHE_MB)
        return (mb.takeIf { it in PrefetchOptions.CACHE_OPTIONS } ?: PrefetchOptions.DEFAULT_CACHE_MB) * 1024L * 1024L
    }
}
