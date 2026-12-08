package com.mangamanhwa.app.data.backup

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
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
import com.mangamanhwa.app.data.mal.MalLinkEntity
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
 * - Copia completa: ajustes, fuentes, biblioteca, progreso, historial, estadísticas y el seguimiento
 *   de MyAnimeList (qué obra es, capítulos leídos, valoración…). Nunca las llaves de la cuenta.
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
    /** Vínculos con MyAnimeList (desde el formato 2; las copias anteriores no los tienen). */
    val malLinks: List<MalLinkEntity> = emptyList(),
) {
    val isFull: Boolean get() = settings != null

    /** Sin obras, progreso, historial ni repositorios: no hay nada que merezca guardarse. */
    val isEmpty: Boolean
        get() = library.isEmpty() && progress.isEmpty() && history.isEmpty() && sources?.repos.isNullOrEmpty()

    companion object {
        const val APP_ID = "Shiori"
        /** 2: añade [malLinks]. Las copias del formato 1 se siguen pudiendo restaurar. */
        const val FORMAT = 2
    }
}

/** Una copia guardada (automática o manual). */
data class BackupFile(
    val name: String,
    val uri: Uri,
    val size: Long,
    val modified: Long,
    /** true = en la carpeta privada de la app (se pierde al desinstalarla). */
    val inPrivateFolder: Boolean,
)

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
            malLinks = db.malLinkDao().all(),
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

    // ---- Copias automáticas ----

    /** Carpeta privada (se borra al desinstalar la app). */
    private val privateDir get() = java.io.File(context.filesDir, "backups").apply { mkdirs() }

    /** La carpeta elegida, si aún hay permiso para usarla. */
    private suspend fun folderUri(): Uri? {
        val raw = settings.current().backupFolder ?: return null
        val uri = Uri.parse(raw)
        val granted = context.contentResolver.persistedUriPermissions.any { it.uri == uri && it.isWritePermission }
        return uri.takeIf { granted }
    }

    /** Guarda la carpeta que eligió el usuario (con permiso permanente). */
    suspend fun setFolder(uri: Uri) {
        val flags = android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        runCatching { context.contentResolver.takePersistableUriPermission(uri, flags) }
        settings.setBackupFolder(uri.toString())
    }

    /** Nombre visible de la carpeta elegida, o null si se usa la privada. */
    suspend fun folderName(): String? {
        val uri = folderUri() ?: return null
        val doc = DocumentsContract.buildDocumentUriUsingTree(uri, DocumentsContract.getTreeDocumentId(uri))
        return runCatching {
            context.contentResolver.query(doc, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)
                ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        }.getOrNull() ?: "Carpeta elegida"
    }

    /** Copia completa automática (o "Hacer copia ahora"). Guarda las últimas [KEEP] y borra las más viejas. */
    suspend fun writeAuto(skipIfEmpty: Boolean = false): BackupFile? = withContext(Dispatchers.IO) {
        val backup = build(full = true)
        // Una app recién instalada (o reinstalada) no tiene nada que guardar: si se copiara,
        // las copias vacías acabarían desplazando a las buenas.
        if (skipIfEmpty && backup.isEmpty) return@withContext null
        val text = encode(backup)
        val bytes = text.toByteArray()
        val name = "$AUTO_PREFIX${java.time.LocalDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm"))}.json"
        val folder = folderUri()
        val written = if (folder != null) {
            val parent = DocumentsContract.buildDocumentUriUsingTree(folder, DocumentsContract.getTreeDocumentId(folder))
            val created = DocumentsContract.createDocument(context.contentResolver, parent, "application/json", name)
                ?: throw IOException("No se pudo crear la copia en la carpeta elegida.")
            context.contentResolver.openOutputStream(created, "wt")?.use { it.write(bytes) }
                ?: throw IOException("No se pudo escribir la copia.")
            BackupFile(name, created, bytes.size.toLong(), System.currentTimeMillis(), inPrivateFolder = false)
        } else {
            val file = java.io.File(privateDir, name)
            file.writeBytes(bytes)
            BackupFile(name, Uri.fromFile(file), file.length(), file.lastModified(), inPrivateFolder = true)
        }
        // Solo se borran copias automáticas, nunca las que el usuario guardó a mano.
        listBackups().filter { it.name.startsWith(AUTO_PREFIX) && it.inPrivateFolder == written.inPrivateFolder }
            .sortedByDescending { it.modified }
            .drop(KEEP)
            .forEach { delete(it) }
        written
    }

    /** Copias en la carpeta elegida y en la privada, de la más nueva a la más vieja. */
    suspend fun listBackups(): List<BackupFile> = withContext(Dispatchers.IO) {
        val found = mutableListOf<BackupFile>()
        privateDir.listFiles().orEmpty().filter { it.isFile && it.name.endsWith(".json") }.forEach { f ->
            found += BackupFile(f.name, Uri.fromFile(f), f.length(), f.lastModified(), inPrivateFolder = true)
        }
        folderUri()?.let { tree ->
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
            val columns = arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_SIZE,
                DocumentsContract.Document.COLUMN_LAST_MODIFIED,
            )
            runCatching {
                context.contentResolver.query(children, columns, null, null, null)?.use { c ->
                    while (c.moveToNext()) {
                        val name = c.getString(1) ?: continue
                        if (!name.startsWith("shiori-") || !name.endsWith(".json")) continue
                        found += BackupFile(
                            name = name,
                            uri = DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0)),
                            size = c.getLong(2),
                            modified = c.getLong(3),
                            inPrivateFolder = false,
                        )
                    }
                }
            }
        }
        found.sortedByDescending { it.modified }
    }

    suspend fun delete(file: BackupFile) = withContext(Dispatchers.IO) {
        runCatching {
            if (file.inPrivateFolder) java.io.File(requireNotNull(file.uri.path)).delete()
            else DocumentsContract.deleteDocument(context.contentResolver, file.uri)
        }
    }

    /** "Hacer copia ahora" desde Ajustes. */
    fun backupNow(onDone: () -> Unit = {}) = launch("Copia de seguridad") {
        val file = requireNotNull(writeAuto())
        onDone()
        if (file.inPrivateFolder) {
            "Copia guardada en la carpeta privada de Shiori. Elige una carpeta en Ajustes para que se conserve aunque desinstales la app."
        } else {
            "Copia guardada: ${file.name}"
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
            val links = db.malLinkDao()
            val currentLinks = links.all().associateBy { it.mangaId }
            links.upsertAll(backup.malLinks.mapNotNull { mergeMalLink(currentLinks[it.mangaId], it) })
        }
        return "Restauradas ${backup.library.size} obras de la biblioteca, ${backup.progress.size} capítulos con progreso, " +
            "${backup.history.size} entradas del historial y ${backup.malLinks.count { it.malId > 0 }} vínculos con MyAnimeList"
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
        const val AUTO_PREFIX = "shiori-auto-"
        const val KEEP = 5
    }
}

/**
 * Une el vínculo con MyAnimeList de la copia con el actual sin perder nada: los capítulos leídos y lo
 * ya aplicado nunca bajan, un vínculo encontrado gana a "no encontrado", y la valoración y el estado
 * sincronizado se toman del más reciente. Devuelve null si no hay nada que cambiar.
 */
internal fun mergeMalLink(current: MalLinkEntity?, backup: MalLinkEntity): MalLinkEntity? {
    if (current == null) return backup
    // Seguimiento de cuentas distintas (o de una cuenta y sin cuenta): no se mezclan. Se queda el del
    // móvil, salvo que este no se encontrara en MyAnimeList y el de la copia sí.
    if (current.account != backup.account) {
        return backup.takeIf { current.malId == 0 && it.malId > 0 }
    }
    val newer = if (backup.checkedAt > current.checkedAt) backup else current
    val found = when {
        current.malId > 0 -> current
        backup.malId > 0 -> backup
        else -> newer
    }
    val merged = current.copy(
        malId = found.malId,
        malTitle = found.malTitle,
        malChaptersRead = maxOf(current.malChaptersRead, backup.malChaptersRead),
        checkedAt = maxOf(current.checkedAt, backup.checkedAt),
        dirty = current.dirty || backup.dirty,
        appliedRead = maxOf(current.appliedRead, backup.appliedRead),
        syncedStatus = newer.syncedStatus ?: current.syncedStatus ?: backup.syncedStatus,
        malScore = if (newer.malScore > 0) newer.malScore else maxOf(current.malScore, backup.malScore),
    )
    return merged.takeIf { it != current }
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
