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
import com.mangamanhwa.app.data.MalIds
import com.mangamanhwa.app.data.hasReadingSource
import com.mangamanhwa.app.data.works.WorkEntity
import com.mangamanhwa.app.data.works.WorkRefEntity
import com.mangamanhwa.app.data.works.WorkTitleEntity
import com.mangamanhwa.app.data.works.WorkStore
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
    /** Obras de Shiori y sus referencias (desde el formato 3; antes, cada obra era el id de su fuente). */
    val works: List<WorkEntity> = emptyList(),
    val workRefs: List<WorkRefEntity> = emptyList(),
    /**
     * Otros títulos y alias de las obras (añadido en el formato 3 sin cambiar de número: las
     * versiones que no lo conocen lo ignoran al restaurar).
     */
    val workTitles: List<WorkTitleEntity> = emptyList(),
    /**
     * Formatos corregidos a mano (también de obras que no están en la biblioteca). Añadido sin cambiar
     * el número de formato: las versiones que no lo conocen lo ignoran.
     */
    val formatOverrides: List<com.mangamanhwa.app.data.FormatOverrideEntity> = emptyList(),
    /**
     * Tipos de capítulo corregidos a mano (id del capítulo → tipo: aviso, extra, novela...). Auditoría
     * v1.0.74 §8: añadido sin cambiar el número de formato; las versiones que no lo conocen lo ignoran y
     * las copias anteriores, sin él, se restauran igual.
     */
    val chapterKinds: Map<String, String> = emptyMap(),
    /** Lo que dijo el usuario de cada fuente («Sí es esta obra» / «No es»): referencia → veredicto. */
    val sourceVerdicts: Map<String, String> = emptyMap(),
    /**
     * Obras con descarga automática y capítulos que el usuario quitó a mano (M1). Añadido sin cambiar
     * el número de formato: las versiones que no lo conocen lo ignoran. Nunca los archivos descargados.
     */
    val autoDownloads: List<com.mangamanhwa.app.data.download.AutoDownloadEntity> = emptyList(),
    val downloadExclusions: List<com.mangamanhwa.app.data.download.DownloadExclusionEntity> = emptyList(),
    /**
     * Calendario y avisos (M1.1), añadidos sin cambiar el número de formato: estados de publicación y
     * programaciones puestos a mano, el historial de publicaciones (para no perder el ritmo de cada obra)
     * y el registro de avisos (para no repetir avisos antiguos). Las copias anteriores se restauran igual.
     */
    val workTracking: List<com.mangamanhwa.app.data.calendar.WorkTrackingEntity> = emptyList(),
    val releaseHistory: List<com.mangamanhwa.app.data.calendar.ReleaseEntity> = emptyList(),
    val publicationEvents: List<com.mangamanhwa.app.data.update.PublicationEventEntity> = emptyList(),
    /**
     * Marcadores y notas de capítulo (M2 §13-14), añadidos sin cambiar el número de formato: las versiones
     * que no los conocen los ignoran y las copias anteriores, sin ellos, se restauran igual.
     */
    val bookmarks: List<com.mangamanhwa.app.data.bookmarks.BookmarkEntity> = emptyList(),
    val chapterNotes: List<com.mangamanhwa.app.data.bookmarks.ChapterNoteEntity> = emptyList(),
    /**
     * Valoraciones propias (M3 §14–18), también sin cambiar el número de formato: una copia sin ellas no quita
     * ninguna valoración del móvil (falta el campo = no hay nada que restaurar, no «borrar»).
     */
    val ratings: List<com.mangamanhwa.app.data.ratings.WorkRatingEntity> = emptyList(),
    /** Reseñas propias (M3 §19), igual: una copia sin ellas no quita ninguna reseña del móvil. */
    val reviews: List<com.mangamanhwa.app.data.reviews.WorkReviewEntity> = emptyList(),
    /**
     * M4 §28: colecciones (con sus condiciones, orden, obras y exclusiones) y portadas elegidas a mano, también
     * sin cambiar el número de formato: una copia sin ellas no quita nada del móvil.
     */
    val collections: List<com.mangamanhwa.app.data.collections.CollectionEntity> = emptyList(),
    val collectionWorks: List<com.mangamanhwa.app.data.collections.CollectionWorkEntity> = emptyList(),
    val collectionExclusions: List<com.mangamanhwa.app.data.collections.CollectionExclusionEntity> = emptyList(),
    val manualCovers: List<com.mangamanhwa.app.data.covers.WorkCoverEntity> = emptyList(),
) {
    val isFull: Boolean get() = settings != null

    /** Sin obras, progreso, historial ni repositorios: no hay nada que merezca guardarse. */
    val isEmpty: Boolean
        get() = library.isEmpty() && progress.isEmpty() && history.isEmpty() && sources?.repos.isNullOrEmpty()

    companion object {
        const val APP_ID = "Shiori"
        /**
         * 2: añade [malLinks]. 3: identidad propia de las obras ([works], [workRefs] y la fuente de cada
         * fila). Las copias de los formatos 1 y 2 se siguen pudiendo restaurar: se convierten al restaurar.
         */
        const val FORMAT = 3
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
    val kind: BackupKind = BackupKind.of(name),
    /** Versión de Shiori que la hizo y formato de la copia (si se pudieron leer). */
    val appVersion: String? = null,
    val format: Int? = null,
) {
    /** Las copias previas a una migración son la base de datos entera: no se restauran desde aquí. */
    val restorable: Boolean get() = kind != BackupKind.PRE_MIGRATION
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
        return snapshot(db, base.copy(settings = settings.exportAll()))
    }

    /** Los datos de [source] (biblioteca, progreso, historial, MyAnimeList, identidades...) en [base]. */
    private suspend fun snapshot(source: AppDatabase, base: ShioriBackup): ShioriBackup {
        val db = source
        return base.copy(
            library = db.libraryDao().getAll(),
            progress = db.progressDao().getAllProgress(),
            history = db.historyDao().getAll(),
            chapterReads = db.statsDao().getAllReads(),
            readingTime = db.statsDao().getAllReadingTime(),
            malLinks = db.malLinkDao().all(),
            works = db.workDao().allWorks(),
            workRefs = db.workDao().allRefs(),
            workTitles = db.workTitleDao().all(),
            formatOverrides = db.formatDao().overrides(),
            chapterKinds = com.mangamanhwa.app.data.works.ChapterKindOverrides.all(),
            sourceVerdicts = runCatching { com.mangamanhwa.app.data.works.RefMetaStore(db).verdicts() }.getOrDefault(emptyMap()),
            autoDownloads = runCatching { db.autoDownloadDao().all() }.getOrDefault(emptyList()),
            downloadExclusions = runCatching { db.autoDownloadDao().allExclusions() }.getOrDefault(emptyList()),
            workTracking = runCatching { com.mangamanhwa.app.data.calendar.PublicationTracker(db) { com.mangamanhwa.app.data.calendar.TrackingPrefs() }.exportManual() }.getOrDefault(emptyList()),
            releaseHistory = runCatching { db.trackingDao().allReleases() }.getOrDefault(emptyList()),
            publicationEvents = runCatching { db.publicationEventDao().all() }.getOrDefault(emptyList()),
            bookmarks = runCatching { db.bookmarkDao().all() }.getOrDefault(emptyList()),
            chapterNotes = runCatching { db.bookmarkDao().allNotes() }.getOrDefault(emptyList()),
            ratings = runCatching { db.ratingDao().all() }.getOrDefault(emptyList()),
            reviews = runCatching { db.reviewDao().all() }.getOrDefault(emptyList()),
            collections = runCatching { db.collectionDao().all() }.getOrDefault(emptyList()),
            collectionWorks = runCatching { db.collectionDao().allWorks() }.getOrDefault(emptyList()),
            collectionExclusions = runCatching { db.collectionDao().allExclusions() }.getOrDefault(emptyList()),
            manualCovers = runCatching { db.coverDao().manual() }.getOrDefault(emptyList()),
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

    /**
     * Escribe una copia completa del tipo [kind] (automática o manual). Antes de borrar ninguna copia
     * vieja se comprueba que la nueva se puede leer entera; si no, no se borra nada. Solo se borran
     * copias automáticas de la misma carpeta, más allá de las que se conservan según Ajustes.
     */
    suspend fun write(kind: BackupKind, skipIfEmpty: Boolean = false): BackupFile? = withContext(Dispatchers.IO) {
        require(kind == BackupKind.AUTO || kind == BackupKind.MANUAL)
        val backup = build(full = true)
        // Una app recién instalada (o reinstalada) no tiene nada que guardar: si se copiara,
        // las copias vacías acabarían desplazando a las buenas.
        if (skipIfEmpty && backup.isEmpty) return@withContext null
        val text = encode(backup)
        val bytes = text.toByteArray()
        val name = "${kind.prefix}${java.time.LocalDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss"))}.json"
        val folder = folderUri()
        val written = if (folder != null) {
            val parent = DocumentsContract.buildDocumentUriUsingTree(folder, DocumentsContract.getTreeDocumentId(folder))
            val created = DocumentsContract.createDocument(context.contentResolver, parent, "application/json", name)
                ?: throw IOException("No se pudo crear la copia en la carpeta elegida.")
            context.contentResolver.openOutputStream(created, "wt")?.use { it.write(bytes) }
                ?: throw IOException("No se pudo escribir la copia.")
            BackupFile(name, created, bytes.size.toLong(), System.currentTimeMillis(), inPrivateFolder = false)
        } else {
            // Nunca se sobrescribe otra copia (dos en el mismo segundo): se numera.
            var file = java.io.File(privateDir, name)
            var n = 2
            while (file.exists()) file = java.io.File(privateDir, name.removeSuffix(".json") + "-${n++}.json")
            file.writeBytes(bytes)
            BackupFile(file.name, Uri.fromFile(file), file.length(), file.lastModified(), inPrivateFolder = true)
        }
        verify(written, bytes.size)
        if (kind == BackupKind.AUTO) {
            BackupRetention.toDelete(listBackups(), settings.current().backupKeep, written).forEach { delete(it) }
        }
        written
    }

    /** Comprueba que la copia recién escrita está entera y es una copia de Shiori válida. */
    private fun verify(file: BackupFile, size: Int) {
        val read = context.contentResolver.openInputStream(file.uri)?.use { it.readNBytesCompat(MAX_BYTES + 1) }
            ?: throw IOException("No se pudo comprobar la copia.")
        if (read.size != size) throw IOException("La copia quedó incompleta.")
        decode(read.decodeToString())
    }

    /**
     * Copia automática si toca según la frecuencia elegida (una por día, semana o mes en la carpeta de
     * las copias; nunca dos del mismo periodo). Devuelve la copia hecha o null si no tocaba.
     */
    suspend fun runScheduled(now: Long = System.currentTimeMillis()): BackupFile? {
        val frequency = settings.current().backupFrequency
        val toPrivate = folderUri() == null
        val last = listBackups().filter { it.kind == BackupKind.AUTO && it.inPrivateFolder == toPrivate }.maxOfOrNull { it.modified }
        if (!BackupRetention.isDue(frequency, last, now)) return null
        return write(BackupKind.AUTO, skipIfEmpty = true)
    }

    /** Copias en la carpeta elegida y en la privada, de la más nueva a la más vieja. */
    suspend fun listBackups(): List<BackupFile> = withContext(Dispatchers.IO) {
        val found = mutableListOf<BackupFile>()
        privateDir.listFiles().orEmpty().filter { it.isFile && it.name.endsWith(".json") }.forEach { f ->
            found += BackupFile(f.name, Uri.fromFile(f), f.length(), f.lastModified(), inPrivateFolder = true)
        }
        // Copias exactas de la base de datos hechas antes de una migración: protegidas, nunca se borran solas.
        com.mangamanhwa.app.data.local.PreMigrationCopy.list(context).forEach { f ->
            val version = Regex("-v(\\d+)-").find(f.name)?.groupValues?.get(1)
            found += BackupFile(
                f.name, Uri.fromFile(f), f.length(), f.lastModified(), inPrivateFolder = true,
                kind = BackupKind.PRE_MIGRATION, appVersion = version?.let { "base de datos v$it" },
            )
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
        found.map { withHeader(it) }.sortedByDescending { it.modified }
    }

    /** Lee la versión y el formato del principio de la copia (sin leerla entera). */
    private fun withHeader(file: BackupFile): BackupFile {
        if (file.kind == BackupKind.PRE_MIGRATION) return file
        val start = runCatching {
            context.contentResolver.openInputStream(file.uri)?.use { it.readNBytesCompat(HEADER_BYTES).decodeToString() }
        }.getOrNull() ?: return file
        val (version, format) = BackupRetention.header(start)
        return file.copy(appVersion = version, format = format)
    }

    suspend fun delete(file: BackupFile) = withContext(Dispatchers.IO) {
        runCatching {
            if (file.inPrivateFolder) java.io.File(requireNotNull(file.uri.path)).delete()
            else DocumentsContract.deleteDocument(context.contentResolver, file.uri)
        }
    }

    /** "Hacer copia ahora" desde Ajustes. */
    fun backupNow(onDone: () -> Unit = {}) = launch("Copia de seguridad") {
        val file = requireNotNull(write(BackupKind.MANUAL))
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
            val report = restoreData(backup)
            if (backup.isFull) parts += report.lines()
        }
        val config = backup.sources
        if (config != null) {
            _status.value = BackupStatus(true, _status.value?.title.orEmpty(), "Restaurando repositorios y extensiones…")
            parts += "Repositorios y extensiones: " + extensions.importConfig(config).summary.replaceFirstChar { it.lowercase() }
        }
        restoreMessage(parts)
    }

    /**
     * Recupera los datos de una copia protegida (la base de datos exacta de antes de una migración) y
     * los **une** con los actuales, como una copia normal: no se sustituye la base de datos ni se borra
     * nada, y la copia protegida no se toca (se trabaja sobre un duplicado temporal que se pone al día
     * con las mismas migraciones que la app). Ni ajustes ni extensiones: solo los datos de lectura.
     */
    fun importDatabaseCopy(file: java.io.File) = launch("Recuperar copia protegida") {
        val backup = readDatabaseCopy(file)
        val report = restoreData(backup)
        restoreMessage(listOf("Datos de la copia protegida unidos con los actuales (no se ha borrado nada)") + report.lines())
    }

    suspend fun readDatabaseCopy(file: java.io.File): ShioriBackup = withContext(Dispatchers.IO) {
        if (!file.isFile) throw IOException("No se encuentra la copia protegida.")
        val name = "recuperar-${System.nanoTime()}.db"
        val tmp = context.getDatabasePath(name)
        tmp.parentFile?.mkdirs()
        try {
            file.copyTo(tmp, overwrite = true)
            val other = androidx.room.Room.databaseBuilder(context, AppDatabase::class.java, name)
                .addMigrations(*AppDatabase.ALL_MIGRATIONS)
                .build()
            try {
                snapshot(other, ShioriBackup(createdAt = file.lastModified(), appVersion = "copia protegida"))
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                throw IOException("No se pudo leer la copia protegida (${e.message ?: e.javaClass.simpleName}). No se ha cambiado nada.")
            } finally {
                other.close()
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    /** Une los datos de la copia con los actuales sin perder nada: de cada cosa se queda lo más reciente. */
    suspend fun restoreData(backup: ShioriBackup): RestoreReport {
        backup.settings?.let { settings.importAll(it) }
        val library = Tally(backup.library.size)
        val progressTally = Tally(backup.progress.size)
        val historyTally = Tally(backup.history.size)
        val linksTally = Tally(backup.malLinks.size)
        var separated = 0
        var corrections = 0
        var newAutoDownloads = 0
        var bookmarks = 0
        var ratings = 0
        var reviews = 0
        var collections = 0
        var covers = 0
        var workIds: Map<String, String> = emptyMap()
        db.withTransaction {
            // Cada obra de la copia pasa a su obra en este móvil (la misma si comparten referencia).
            val identity = BackupIdentity(db)
            val ids = identity.map(backup)
            workIds = ids
            separated = identity.separated
            fun work(id: String) = ids.getValue(id)
            // Copias de antes de la identidad propia: la fuente de cada fila es su id antiguo.
            fun source(id: String, given: String?) = given ?: id.takeIf { backup.format < 3 && hasReadingSource(it) }
            val libraryDao = db.libraryDao()
            backup.library.forEach { raw ->
                val entry = raw.copy(mangaId = work(raw.mangaId), sourceId = source(raw.mangaId, raw.sourceId))
                val current = libraryDao.get(entry.mangaId)
                if (current == null || entry.updatedAt > current.updatedAt) {
                    if (current == null) library.added++ else library.updated++
                    val sourceId = entry.sourceId ?: current?.sourceId
                    libraryDao.upsert(
                        entry.copy(
                            genres = entry.genres.ifEmpty { current?.genres.orEmpty() },
                            sourceId = sourceId,
                            // Sin avalancha de avisos (M1.1 §26): la siguiente revisión de una obra recuperada
                            // solo fija el punto de partida; lo publicado desde la copia no se avisa de golpe.
                            // Lo ya revisado en este móvil (misma fuente) se conserva.
                            latestChapter = current?.latestChapter?.takeIf { current.sourceId == sourceId },
                        ),
                    )
                }
            }
            val progress = db.progressDao()
            backup.progress.map { it.copy(mangaId = work(it.mangaId), sourceId = source(it.mangaId, it.sourceId)) }.forEach { p ->
                val current = progress.get(p.chapterId)
                when {
                    current == null -> progress.upsert(p).also { progressTally.added++ }
                    p.updatedAt > current.updatedAt -> {
                        val merged = p.copy(completed = p.completed || current.completed)
                        if (merged != current) progressTally.updated++
                        progress.upsert(merged)
                    }
                    p.completed && !current.completed -> progress.upsert(current.copy(completed = true)).also { progressTally.updated++ }
                }
            }
            val history = db.historyDao()
            val currentHistory = history.getAll().associateBy { it.chapterId }
            backup.history.map { it.copy(mangaId = work(it.mangaId), sourceId = source(it.mangaId, it.sourceId)) }.forEach { h ->
                val current = currentHistory[h.chapterId]
                if (current == null || h.readAt > current.readAt) {
                    if (current == null) historyTally.added++ else historyTally.updated++
                    history.upsert(h)
                }
            }
            val stats = db.statsDao()
            backup.chapterReads.map { it.copy(mangaId = work(it.mangaId), sourceId = source(it.mangaId, it.sourceId)) }.forEach { r ->
                val current = stats.getRead(r.chapterId)
                if (current == null || r.readAt < current.readAt) stats.upsertRead(r)
            }
            val days = stats.getAllReadingTime().associate { it.day to it.millis }
            backup.readingTime.forEach { t ->
                if (t.millis > (days[t.day] ?: 0)) stats.upsertDay(t)
            }
            val links = db.malLinkDao()
            val currentLinks = links.all().associateBy { it.mangaId }
            val changed = backup.malLinks.map { it.copy(mangaId = work(it.mangaId)) }
                .mapNotNull { link -> mergeMalLink(currentLinks[link.mangaId], link)?.also { if (currentLinks[link.mangaId] == null) linksTally.added++ else linksTally.updated++ } }
            links.upsertAll(changed)
            // Alias y otros títulos: se añaden los que falten (los del móvil no se tocan).
            val titles = db.workTitleDao()
            backup.workTitles.forEach { t ->
                val target = ids[t.workId] ?: return@forEach
                if (titles.of(target).none { it.norm == t.norm }) titles.upsert(t.copy(workId = target))
            }
            // Correcciones manuales de formato: se añaden las que falten (las del móvil mandan).
            val formatDao = db.formatDao()
            val currentFormats = formatDao.overrides().mapTo(HashSet()) { it.mangaId }
            formatDao.upsert(backup.formatOverrides.map { it.copy(mangaId = ids[it.mangaId] ?: it.mangaId) }.filter { it.mangaId !in currentFormats })
            // «Sí es» / «No es» de cada fuente: se añaden los que falten (los del móvil mandan).
            corrections += com.mangamanhwa.app.data.works.RefMetaStore(db).mergeVerdicts(backup.sourceVerdicts)
            // Descargas automáticas: se añaden las obras que falten y sus exclusiones (las del móvil mandan).
            val autoDao = db.autoDownloadDao()
            val enabled = autoDao.all().mapTo(HashSet()) { it.workId }
            val restoredAuto = backup.autoDownloads.map { it.copy(workId = ids[it.workId] ?: it.workId) }.filter { it.workId !in enabled }
            autoDao.upsert(restoredAuto)
            newAutoDownloads = restoredAuto.size
            autoDao.exclude(backup.downloadExclusions.map { it.copy(workId = ids[it.workId] ?: it.workId) })
            // Calendario: correcciones e historial que falten (los del móvil mandan) y los avisos ya
            // resueltos; lo que en la copia estaba pendiente de avisar queda como no avisado.
            corrections += com.mangamanhwa.app.data.calendar.PublicationTracker(db) { com.mangamanhwa.app.data.calendar.TrackingPrefs() }
                .restore(backup.workTracking, backup.releaseHistory, ids)
            com.mangamanhwa.app.data.update.PublicationLog(db).restore(backup.publicationEvents, ids)
            // Marcadores y notas: se añaden los que falten; de los que ya están, gana el cambiado más tarde.
            bookmarks = com.mangamanhwa.app.data.bookmarks.BookmarkStore(db)
                .restore(backup.bookmarks, backup.chapterNotes) { ids[it] ?: it }
            // Valoraciones: igual (gana la cambiada más tarde; ninguna se borra).
            ratings = com.mangamanhwa.app.data.ratings.RatingStore(db).restore(backup.ratings) { ids[it] ?: it }
            reviews = com.mangamanhwa.app.data.reviews.ReviewStore(db).restore(backup.reviews) { ids[it] ?: it }
            // M4 §28: colecciones (sin borrar ni duplicar las del móvil; gana la cambiada más tarde) y portadas
            // elegidas a mano, cada obra con su identidad en este móvil.
            collections = com.mangamanhwa.app.data.collections.CollectionStore(db).restore(
                com.mangamanhwa.app.data.collections.CollectionStore.Snapshot(backup.collections, backup.collectionWorks, backup.collectionExclusions),
                ids,
            ) { db.workDao().work(it) != null }
            covers = com.mangamanhwa.app.data.covers.restoreManualCovers(db, backup.manualCovers, ids)
        }
        // Los ajustes del lector de cada obra siguen a su obra aunque en este móvil tenga otra identidad.
        backup.settings?.let { settings.moveWorkReaderPrefs(it, workIds) }
        // No se empieza ninguna descarga por lo recuperado hasta que el usuario lo confirme (sin avalanchas).
        if (newAutoDownloads > 0) settings.setAutoDownloadsAwaitConfirm(true)
        // Tipos de capítulo corregidos: igual, sin pisar los del móvil.
        corrections += com.mangamanhwa.app.data.works.ChapterKindOverrides.merge(backup.chapterKinds)
        // Los formatos corregidos o comprobados de las obras restauradas se vuelven a leer.
        runCatching { afterRestore?.invoke() }
        return RestoreReport(library, progressTally, historyTally, linksTally, separated, corrections, bookmarks, ratings, reviews, collections, covers)
    }

    /** Se llama al terminar de restaurar los datos (p. ej. para releer los formatos de las obras). */
    var afterRestore: (suspend () -> Unit)? = null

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
        const val HEADER_BYTES = 512
    }
}

/**
 * Une el vínculo con MyAnimeList de la copia con el actual sin perder nada: los capítulos leídos y lo
 * ya aplicado nunca bajan, un vínculo encontrado gana a "no encontrado", y la valoración y el estado
 * sincronizado se toman del más reciente. Devuelve null si no hay nada que cambiar.
 */
/**
 * Relaciona las obras de una copia con las de este móvil, sin duplicar ni unir de más:
 * - Formato 3: cada obra de la copia es la obra del móvil con su misma identidad o con alguna de sus
 *   referencias; si no hay ninguna, se crea con su identidad y sus referencias.
 * - Formatos 1 y 2 (cada obra era el id de su fuente): ese id es una referencia; si en el móvil ya es
 *   de una obra, es esa; si no, se crea una obra nueva.
 * Los números de MyAnimeList de los vínculos quedan además como referencia de su obra (si están libres).
 */
internal class BackupIdentity(private val db: AppDatabase) {
    private val dao = db.workDao()
    private val works = WorkStore(db)

    /**
     * Obras de la copia que no se pudieron relacionar sin dudas (una referencia de dos obras de la
     * copia, o referencias que en el móvil son de obras distintas): se mantuvieron separadas.
     */
    var separated = 0
        private set

    suspend fun map(backup: ShioriBackup): Map<String, String> {
        val result = HashMap<String, String>()
        val refsByWork = backup.workRefs.groupBy { it.workId }
        // Una referencia que en la copia es de dos obras distintas no sirve para relacionarlas: se queda
        // con la primera que la tenga y no se usa para juntar ninguna (nunca se unen dos obras por ella).
        val owners = backup.workRefs.groupBy { it.ref }.mapValues { (_, list) -> list.map { it.workId }.distinct() }
        val contested = owners.filterValues { it.size > 1 }.keys
        // Cada obra del móvil la reclama como mucho una obra de la copia (si no, se unirían dos obras).
        val claimed = HashMap<String, String>()
        for (w in backup.works) {
            val refs = refsByWork[w.id].orEmpty()
            val usable = refs.filter { it.ref !in contested }
            val byIdentity = dao.work(w.id)?.id
            val byRefs = usable.mapNotNull { dao.ref(it.ref)?.workId }.distinct()
            var doubtful = refs.size != usable.size || byRefs.size > 1 || (byIdentity != null && byRefs.any { it != byIdentity })
            var target = byIdentity
                ?: byRefs.firstOrNull { it !in claimed || claimed[it] == w.id }
            if (target != null && claimed[target].let { it != null && it != w.id }) target = null
            if (target == null && byIdentity == null && byRefs.isNotEmpty()) doubtful = true
            if (target == null) {
                // Obra propia con su identidad: sin juntarla con otra de la que no se está seguro.
                target = w.id.also { if (dao.work(it) == null) dao.insertWork(w) }
            }
            claimed[target] = w.id
            if (doubtful) separated++
            refs.filter { r -> dao.ref(r.ref) == null && (r.ref !in contested || owners.getValue(r.ref).first() == w.id) }
                .forEach { dao.insertRef(it.copy(workId = target)) }
            // El formato de la copia (sobre todo si lo corrigió el usuario) se conserva en la obra de este móvil.
            if (target != w.id && w.format != null) {
                val current = dao.work(target)
                if (current != null && !current.formatManual && (w.formatManual || current.format == null)) {
                    dao.upsertWork(current.copy(format = w.format, formatManual = w.formatManual))
                }
            }
            result[w.id] = target
        }
        // Lo que no venga en la lista de obras (copias antiguas): por su id.
        val titles = HashMap<String, String>()
        backup.library.forEach { titles.putIfAbsent(it.mangaId, it.title) }
        backup.history.forEach { titles.putIfAbsent(it.mangaId, it.title) }
        backup.malLinks.forEach { titles.putIfAbsent(it.mangaId, it.malTitle) }
        val ids = backup.library.map { it.mangaId } + backup.progress.map { it.mangaId } + backup.history.map { it.mangaId } +
            backup.chapterReads.map { it.mangaId } + backup.malLinks.map { it.mangaId }
        for (id in ids.distinct()) {
            if (id in result) continue
            result[id] = works.ensure(id, titles[id].orEmpty())
        }
        backup.malLinks.filter { it.malId > 0 }.forEach { link ->
            works.attach(result.getValue(link.mangaId), MalIds.of(link.malId))
        }
        return result
    }
}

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
        // Una propuesta pendiente solo tiene sentido mientras no esté vinculada.
        proposedMalId = if (found.malId > 0) 0 else found.proposedMalId,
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

/**
 * Cuántos registros de un tipo había en la copia ([found]) y qué se hizo con ellos: [added] (no
 * estaban), [updated] (se fusionaron con los del móvil porque la copia tenía algo más nuevo) y el
 * resto, que ya estaban al día y no se tocaron.
 */
class Tally(val found: Int) {
    var added = 0
    var updated = 0
    val upToDate: Int get() = (found - added - updated).coerceAtLeast(0)

    fun line(name: String, feminine: Boolean): String {
        val o = if (feminine) "a" else "o"
        return if (found == 0) {
            "$name: ningun$o en la copia"
        } else {
            "$name: $found en la copia · $added nuev${o}s · $updated actualizad${o}s · $upToDate ya estaban al día"
        }
    }
}

/** Resultado de restaurar los datos de una copia (lo examinado no se presenta como restaurado). */
data class RestoreReport(
    val library: Tally,
    val progress: Tally,
    val history: Tally,
    val malLinks: Tally,
    val separated: Int = 0,
    /** Correcciones recuperadas (tipos de capítulo y «Sí es» / «No es» de fuentes) que no estaban en el móvil. */
    val corrections: Int = 0,
    /** Marcadores y notas añadidos o actualizados desde la copia. */
    val bookmarks: Int = 0,
    /** Valoraciones propias añadidas o actualizadas desde la copia. */
    val ratings: Int = 0,
    /** Reseñas propias añadidas o actualizadas desde la copia. */
    val reviews: Int = 0,
    /** Colecciones creadas o actualizadas desde la copia (M4). */
    val collections: Int = 0,
    /** Portadas elegidas a mano recuperadas (M4). */
    val covers: Int = 0,
) {
    fun lines(): List<String> = listOfNotNull(
        library.line("Obras de la biblioteca", feminine = true),
        progress.line("Capítulos con progreso", feminine = false),
        history.line("Entradas del historial", feminine = true),
        malLinks.line("Vínculos con MyAnimeList", feminine = false),
        separated.takeIf { it > 0 }?.let {
            "$it ${if (it == 1) "obra de la copia tenía" else "obras de la copia tenían"} referencias que no encajaban con las de " +
                "este móvil: se mantuvieron separadas, sin unir nada (revísalas en su ficha)"
        },
        corrections.takeIf { it > 0 }?.let {
            if (it == 1) "1 corrección tuya (tipo de capítulo o fuente) recuperada" else "$it correcciones tuyas (tipos de capítulo y fuentes) recuperadas"
        },
        bookmarks.takeIf { it > 0 }?.let { if (it == 1) "1 marcador o nota recuperado" else "$it marcadores y notas recuperados" },
        ratings.takeIf { it > 0 }?.let { if (it == 1) "1 valoración tuya recuperada" else "$it valoraciones tuyas recuperadas" },
        reviews.takeIf { it > 0 }?.let { if (it == 1) "1 reseña tuya recuperada" else "$it reseñas tuyas recuperadas" },
        collections.takeIf { it > 0 }?.let { if (it == 1) "1 colección recuperada" else "$it colecciones recuperadas" },
        covers.takeIf { it > 0 }?.let { if (it == 1) "1 portada elegida por ti recuperada" else "$it portadas elegidas por ti recuperadas" },
    )
}

/** Une las líneas del resultado con un punto al final de cada una (y nunca dos). */
internal fun restoreMessage(parts: List<String>): String =
    parts.map { it.trim() }.filter { it.isNotEmpty() }.joinToString("\n") { if (it.endsWith(".")) it else "$it." }
