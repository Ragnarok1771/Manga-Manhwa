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
)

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
        val sourcePriority = stringPreferencesKey("source_priority")
        /** Ajuste antiguo («cada tantas horas»): solo se lee para elegir la frecuencia la primera vez. */
        val autoBackupHours = stringPreferencesKey("auto_backup_hours")
        val backupFrequency = stringPreferencesKey("backup_frequency")
        val backupKeep = stringPreferencesKey("backup_keep")
        val backupFolder = stringPreferencesKey("backup_folder")
        val homeOrder = stringPreferencesKey("home_order")
        val homeHidden = stringPreferencesKey("home_hidden")
        val themeColors = stringPreferencesKey("theme_colors")
        fun mangaMode(mangaId: String) = stringPreferencesKey("reader_mode_$mangaId")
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
    )

    suspend fun setReaderMode(mode: ReaderMode) = edit { it[Keys.readerMode] = mode.name }
    suspend fun setDataSaver(enabled: Boolean) = edit { it[Keys.dataSaver] = enabled }
    suspend fun setCheckUpdates(enabled: Boolean) = edit { it[Keys.checkUpdates] = enabled }
    suspend fun setNotifyNewChapters(enabled: Boolean) = edit { it[Keys.notifyNewChapters] = enabled }
    suspend fun setShowIncomplete(enabled: Boolean) = edit { it[Keys.showIncomplete] = enabled }
    suspend fun setAdultContent(enabled: Boolean) {
        ContentPrefs.adult.value = enabled
        if (!enabled) ContentPrefs.showAdult.value = false
        edit {
            it[Keys.adultContent] = enabled
            if (!enabled) it[Keys.showAdult] = false
        }
    }

    /** Botón "+18": se recuerda (solo se puede encender con la edad confirmada). */
    suspend fun setShowAdult(enabled: Boolean) = edit {
        val allowed = enabled && (it[Keys.adultContent] ?: false)
        ContentPrefs.showAdult.value = allowed
        it[Keys.showAdult] = allowed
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

    /** Ajustes que dependen de este móvil y no van en las copias. */
    private val DEVICE_ONLY = setOf("skipped_version", "backup_folder")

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
