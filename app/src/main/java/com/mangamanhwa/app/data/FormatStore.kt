package com.mangamanhwa.app.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert
import com.mangamanhwa.app.data.local.AppDatabase
import com.mangamanhwa.app.data.works.WorkStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Formato elegido a mano por el usuario para una obra (por su identificador o el de una de sus fuentes). */
@kotlinx.serialization.Serializable
@Entity(tableName = "format_overrides")
data class FormatOverrideEntity(
    @PrimaryKey val mangaId: String,
    val format: String,
    val updatedAt: Long,
)

/** Formato guardado en la identidad de una obra, con cada identificador que la representa. */
data class WorkFormatRow(val id: String, val format: String, val manual: Boolean)

@Dao
interface FormatDao {
    @Query("SELECT * FROM format_overrides")
    suspend fun overrides(): List<FormatOverrideEntity>

    @Upsert
    suspend fun upsert(entities: List<FormatOverrideEntity>)

    @Query("DELETE FROM format_overrides WHERE mangaId IN (:ids)")
    suspend fun delete(ids: List<String>)

    @Query("UPDATE works SET format = :format, formatManual = :manual WHERE id = :workId")
    suspend fun setWorkFormat(workId: String, format: String?, manual: Boolean)

    /** Clasificación automática: nunca pisa una corrección manual. */
    @Query("UPDATE works SET format = :format WHERE id = :workId AND formatManual = 0")
    suspend fun setWorkAuto(workId: String, format: String)

    @Query(
        "SELECT w.id AS id, w.format AS format, w.formatManual AS manual FROM works w WHERE w.format IS NOT NULL " +
            "UNION SELECT r.ref AS id, w.format AS format, w.formatManual AS manual FROM work_refs r " +
            "JOIN works w ON w.id = r.workId WHERE w.format IS NOT NULL",
    )
    suspend fun workFormats(): List<WorkFormatRow>
}

/**
 * Formato de cada obra que no depende de la fuente: las correcciones manuales (que mandan sobre
 * cualquier clasificación automática posterior) y el formato guardado en la identidad de las obras
 * de la biblioteca (que se conserva aunque cambie el proveedor).
 */
class FormatStore(private val db: AppDatabase, private val works: WorkStore) {
    private val dao get() = db.formatDao()
    private val _manual = MutableStateFlow<Map<String, WorkFormat>>(emptyMap())
    private val _saved = MutableStateFlow<Map<String, Pair<WorkFormat, Boolean>>>(emptyMap())

    /** Correcciones manuales por identificador (de obra o de fuente). */
    val manual: StateFlow<Map<String, WorkFormat>> = _manual.asStateFlow()

    /** Formato guardado en la identidad (y si es manual), por identificador de obra o de cualquiera de sus fuentes. */
    val saved: StateFlow<Map<String, Pair<WorkFormat, Boolean>>> = _saved.asStateFlow()

    suspend fun load() {
        _manual.value = dao.overrides().mapNotNull { e -> WorkFormat.from(e.format)?.let { e.mangaId to it } }.toMap()
        _saved.value = dao.workFormats().mapNotNull { r -> WorkFormat.from(r.format)?.let { r.id to (it to r.manual) } }.toMap()
    }

    /**
     * El formato que se muestra: la corrección manual, luego la clasificación automática [auto] si es
     * segura, y si no, la que quedó guardada en la identidad de la obra.
     */
    fun resolve(id: String, auto: WorkFormat?): WorkFormat = resolve(id, auto, _manual.value, _saved.value)

    /**
     * El formato **propio** de una fuente (auditoría v1.0.74 §2), sin heredar el de la identidad de la
     * obra a la que está vinculada: una novela vinculada por error a un manhwa no pasa a ser manhwa.
     * [ownAuto] es lo que dice la propia fuente (sus etiquetas, el país de MangaDex o el tipo de su número
     * de MyAnimeList). Una corrección manual cuenta si se hizo en esta fuente suelta o si la marca como
     * incompatible; las hechas en la obra entera se copian a todas sus fuentes y no prueban nada de cada una.
     * Null = la fuente no dice su formato.
     */
    fun own(id: String, ownAuto: WorkFormat?): WorkFormat? = own(id, ownAuto, _manual.value, _saved.value)

    companion object {
        /** Igual que [resolve] con los datos ya leídos (para las pantallas, que los observan). */
        fun resolve(
            id: String,
            auto: WorkFormat?,
            manual: Map<String, WorkFormat>,
            saved: Map<String, Pair<WorkFormat, Boolean>>,
        ): WorkFormat {
            manual[id]?.let { return it }
            val stored = saved[id]
            if (stored?.second == true) return stored.first
            if (auto != null && auto.known) return auto
            return stored?.first ?: auto ?: WorkFormat.UNKNOWN
        }

        fun own(
            id: String,
            ownAuto: WorkFormat?,
            manual: Map<String, WorkFormat>,
            saved: Map<String, Pair<WorkFormat, Boolean>>,
        ): WorkFormat? {
            val m = manual[id]
            if (m == WorkFormat.INCOMPATIBLE || (m != null && id !in saved)) return m
            return ownAuto?.takeIf { it.known }
        }

        /**
         * Lo mismo para una tarjeta que agrupa varias fuentes de la misma obra ([ids], la que se muestra
         * primero): una corrección manual hecha en cualquiera de ellas manda (etapa C.1 §13).
         */
        fun resolveAny(
            ids: List<String>,
            auto: WorkFormat?,
            manual: Map<String, WorkFormat>,
            saved: Map<String, Pair<WorkFormat, Boolean>>,
        ): WorkFormat {
            ids.firstNotNullOfOrNull { manual[it] }?.let { return it }
            ids.firstNotNullOfOrNull { id -> saved[id]?.takeIf { it.second }?.first }?.let { return it }
            if (auto != null && auto.known) return auto
            return ids.firstNotNullOfOrNull { saved[it]?.first } ?: auto ?: WorkFormat.UNKNOWN
        }
    }

    /** Corrección manual desde la ficha; null vuelve a la clasificación automática. */
    suspend fun setManual(id: String, format: WorkFormat?) {
        val workId = works.workIdOf(id)
        val keys = buildList {
            add(id)
            if (workId != null) {
                add(workId)
                db.workDao().refsOf(workId).forEach { add(it.ref) }
            }
        }.distinct()
        if (format == null) {
            dao.delete(keys)
            if (workId != null) dao.setWorkFormat(workId, null, false)
        } else {
            val now = System.currentTimeMillis()
            dao.upsert(keys.map { FormatOverrideEntity(it, format.name, now) })
            if (workId != null) dao.setWorkFormat(workId, format.name, true)
        }
        load()
    }

    /** Clasificación automática segura de una obra: se guarda en su identidad si está en la biblioteca. */
    suspend fun recordAuto(id: String, format: WorkFormat) {
        if (!format.known) return
        val workId = works.workIdOf(id) ?: return
        val current = _saved.value[workId]
        if (current?.second == true || current?.first == format) return
        dao.setWorkAuto(workId, format.name)
        load()
    }
}
