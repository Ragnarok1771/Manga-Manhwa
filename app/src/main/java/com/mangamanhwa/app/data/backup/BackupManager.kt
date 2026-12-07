package com.mangamanhwa.app.data.backup

import android.content.Context
import android.net.Uri
import androidx.room.withTransaction
import com.mangamanhwa.app.BuildConfig
import com.mangamanhwa.app.data.SettingsRepository
import com.mangamanhwa.app.data.extensions.ExtensionManager
import com.mangamanhwa.app.data.extensions.SourcesConfig
import com.mangamanhwa.app.data.local.AppDatabase
import com.mangamanhwa.app.data.local.ChapterProgressEntity
import com.mangamanhwa.app.data.local.ChapterReadEntity
import com.mangamanhwa.app.data.local.HistoryEntity
import com.mangamanhwa.app.data.local.LibraryEntity
import com.mangamanhwa.app.data.local.ReadingTimeEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.io.IOException
import java.time.LocalDate

/**
 * Archivo de copia de seguridad de Shiori (JSON).
 * - Copia completa: ajustes, fuentes, biblioteca, progreso, historial y estadísticas.
 * - Solo fuentes: repositorios, extensiones instaladas y variantes de español.
 * Nunca incluye los archivos de las extensiones: al restaurar se vuelven a bajar de sus repositorios
 * con las mismas comprobaciones de firma que al instalarlas a mano.
 */
@Serializable
data class ShioriBackup(
    val app: String = APP_ID,
    val format: Int = FORMAT,
    val createdAt: Long = 0,
    val appVersion: String = "",
    val settings: JsonObject? = null,
    val sources: SourcesConfig? = null,
    val library: List<LibraryEntity> = emptyList(),
    val progress: List<ChapterProgressEntity> = emptyList(),
    val history: List<HistoryEntity> = emptyList(),
    val chapterReads: List<ChapterReadEntity> = emptyList(),
    val readingTime: List<ReadingTimeEntity> = emptyList(),
) {
    val isFull: Boolean get() = settings != null

    companion object {
        const val APP_ID = "Shiori"
        const val FORMAT = 1
    }
}

/** Lo que muestra la app mientras se crea o se restaura una copia. */
data class BackupStatus(val running: Boolean = false, val title: String = "", val message: String? = null)

class BackupManager(
    private val context: Context,
    private val db: AppDatabase,
    private val settings: SettingsRepository,
    private val extensions: ExtensionManager,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _status = MutableStateFlow<BackupStatus?>(null)
    /** null = nada que mostrar. */
    val status: StateFlow<BackupStatus?> = _status.asStateFlow()

    fun dismiss() {
        if (_status.value?.running != true) _status.value = null
    }

    fun suggestedName(full: Boolean): String =
        (if (full) "shiori-copia-" else "shiori-fuentes-") + LocalDate.now() + ".json"

    // ---- Crear ----

    suspend fun build(full: Boolean): ShioriBackup {
        val base = ShioriBackup(
            createdAt = System.currentTimeMillis(),
            appVersion = BuildConfig.VERSION_NAME,
            sources = extensions.exportConfig(),
        )
        if (!full) return base
        return base.copy(
            settings = settings.exportAll(),
            library = db.libraryDao().getAll(),
            progress = db.progressDao().getAllProgress(),
            history = db.historyDao().getAll(),
            chapterReads = db.statsDao().getAllReads(),
            readingTime = db.statsDao().getAllReadingTime(),
        )
    }

    fun encode(backup: ShioriBackup): String = json.encodeToString(backup)

    fun decode(text: String): ShioriBackup {
        val backup = runCatching { json.decodeFromString<ShioriBackup>(text) }
            .getOrElse { throw IOException("El archivo no es una copia de seguridad de Shiori.") }
        if (backup.app != ShioriBackup.APP_ID) throw IOException("El archivo no es una copia de seguridad de Shiori.")
        if (backup.format > ShioriBackup.FORMAT) {
            throw IOException("Esta copia es de una versión más nueva de Shiori. Actualiza la app para restaurarla.")
        }
        return backup
    }

    /** Guarda una copia en el archivo que eligió el usuario. */
    fun export(uri: Uri, full: Boolean) = launch(if (full) "Copia de seguridad" else "Exportar fuentes") {
        val backup = build(full)
        val text = encode(backup)
        withContext(Dispatchers.IO) {
            context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(text.toByteArray()) }
                ?: throw IOException("No se pudo escribir el archivo.")
        }
        if (full) {
            "Copia guardada: ${backup.library.size} obras, ${backup.progress.size} capítulos con progreso, " +
                "${backup.sources?.repos?.size ?: 0} repositorios y ${backup.sources?.extensions?.size ?: 0} extensiones."
        } else {
            "Fuentes exportadas: ${backup.sources?.repos?.size ?: 0} repositorios y " +
                "${backup.sources?.extensions?.size ?: 0} extensiones."
        }
    }

    // ---- Restaurar ----

    /** Restaura una copia. Con [onlySources] solo se aplican repositorios, extensiones e idiomas. */
    fun import(uri: Uri, onlySources: Boolean) = launch(if (onlySources) "Importar fuentes" else "Restaurar copia") {
        val text = withContext(Dispatchers.IO) {
            context.contentResolver.openInputStream(uri)?.use { input ->
                val bytes = input.readNBytesCompat(MAX_BYTES + 1)
                if (bytes.size > MAX_BYTES) throw IOException("El archivo es demasiado grande para ser una copia de Shiori.")
                bytes.decodeToString()
            } ?: throw IOException("No se pudo abrir el archivo.")
        }
        val backup = decode(text)
        val parts = mutableListOf<String>()
        if (!onlySources) {
            if (!backup.isFull) parts += "El archivo solo tenía la configuración de fuentes"
            val counts = restoreData(backup)
            if (backup.isFull) parts += counts
        }
        val config = backup.sources
        if (config != null) {
            _status.value = BackupStatus(true, _status.value?.title.orEmpty(), "Restaurando repositorios y extensiones…")
            parts += extensions.importConfig(config).summary.removeSuffix(".")
        }
        parts.joinToString(".\n") + "."
    }

    /** Une los datos de la copia con los actuales sin perder nada: de cada cosa se queda lo más reciente. */
    suspend fun restoreData(backup: ShioriBackup): String {
        backup.settings?.let { settings.importAll(it) }
        db.withTransaction {
            val library = db.libraryDao()
            backup.library.forEach { entry ->
                val current = library.get(entry.mangaId)
                if (current == null || entry.updatedAt > current.updatedAt) {
                    library.upsert(if (current != null && entry.genres.isEmpty()) entry.copy(genres = current.genres) else entry)
                }
            }
            val progress = db.progressDao()
            backup.progress.forEach { p ->
                val current = progress.get(p.chapterId)
                when {
                    current == null -> progress.upsert(p)
                    p.updatedAt > current.updatedAt -> progress.upsert(p.copy(completed = p.completed || current.completed))
                    p.completed && !current.completed -> progress.upsert(current.copy(completed = true))
                }
            }
            val history = db.historyDao()
            val currentHistory = history.getAll().associateBy { it.chapterId }
            backup.history.forEach { h ->
                val current = currentHistory[h.chapterId]
                if (current == null || h.readAt > current.readAt) history.upsert(h)
            }
            val stats = db.statsDao()
            backup.chapterReads.forEach { r ->
                val current = stats.getRead(r.chapterId)
                if (current == null || r.readAt < current.readAt) stats.upsertRead(r)
            }
            val days = stats.getAllReadingTime().associate { it.day to it.millis }
            backup.readingTime.forEach { t ->
                if (t.millis > (days[t.day] ?: 0)) stats.upsertDay(t)
            }
        }
        return "Restauradas ${backup.library.size} obras de la biblioteca, ${backup.progress.size} capítulos con progreso " +
            "y ${backup.history.size} entradas del historial"
    }

    private fun launch(title: String, work: suspend () -> String) {
        if (_status.value?.running == true) return
        _status.value = BackupStatus(running = true, title = title)
        scope.launch {
            val message = try {
                work()
            } catch (e: Exception) {
                e.message ?: "Algo salió mal."
            }
            _status.value = BackupStatus(running = false, title = title, message = message)
        }
    }

    private companion object {
        const val MAX_BYTES = 64 * 1024 * 1024
    }
}

/** Lee como mucho [limit] bytes (readNBytes no existe en Android 8). */
private fun java.io.InputStream.readNBytesCompat(limit: Int): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val buffer = ByteArray(64 * 1024)
    while (out.size() < limit) {
        val n = read(buffer, 0, minOf(buffer.size, limit - out.size()))
        if (n < 0) break
        out.write(buffer, 0, n)
    }
    return out.toByteArray()
}
