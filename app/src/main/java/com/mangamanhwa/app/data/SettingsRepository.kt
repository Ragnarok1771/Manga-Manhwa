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
    )

    suspend fun setReaderMode(mode: ReaderMode) = edit { it[Keys.readerMode] = mode.name }
    suspend fun setDataSaver(enabled: Boolean) = edit { it[Keys.dataSaver] = enabled }
    suspend fun setCheckUpdates(enabled: Boolean) = edit { it[Keys.checkUpdates] = enabled }
    suspend fun setNotifyNewChapters(enabled: Boolean) = edit { it[Keys.notifyNewChapters] = enabled }
    suspend fun setShowIncomplete(enabled: Boolean) = edit { it[Keys.showIncomplete] = enabled }
    suspend fun setStatusOrder(order: List<ReadingStatus>) =
        edit { it[Keys.statusOrder] = order.joinToString(",") { s -> s.name } }
    suspend fun skipVersion(tag: String) = edit { it[Keys.skippedVersion] = tag }

    /** Modo de lectura elegido para una obra concreta (o null si usa el general). */
    suspend fun mangaReaderMode(mangaId: String): ReaderMode? =
        context.dataStore.data.first()[Keys.mangaMode(mangaId)]?.let(ReaderMode::from)

    suspend fun setMangaReaderMode(mangaId: String, mode: ReaderMode) =
        edit { it[Keys.mangaMode(mangaId)] = mode.name }

    /** Todos los ajustes (para la copia de seguridad), salvo la versión que se decidió saltar. */
    suspend fun exportAll(): JsonObject {
        val prefs = context.dataStore.data.first().asMap()
        return buildJsonObject {
            prefs.forEach { (key, value) ->
                if (key.name == Keys.skippedVersion.name) return@forEach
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
            if (name == Keys.skippedVersion.name) return@forEach
            val primitive = element as? JsonPrimitive ?: return@forEach
            if (primitive.isString) {
                prefs[stringPreferencesKey(name)] = primitive.content
            } else {
                primitive.booleanOrNull?.let { prefs[booleanPreferencesKey(name)] = it }
            }
        }
    }

    private suspend fun edit(block: (androidx.datastore.preferences.core.MutablePreferences) -> Unit) {
        context.dataStore.edit { block(it) }
    }
}
