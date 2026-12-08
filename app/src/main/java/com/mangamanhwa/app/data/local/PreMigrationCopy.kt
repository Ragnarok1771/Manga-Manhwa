package com.mangamanhwa.app.data.local

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import java.io.File

/**
 * Antes de que una versión nueva cambie la base de datos, se guarda una copia exacta del archivo en
 * la carpeta privada de la app (db-copias). La copia no se borra sola. Sirve para recuperar los datos
 * si una migración saliera mal (ver docs/auditoria-v1.0.37.md, «Recuperación»).
 */
object PreMigrationCopy {
    const val FOLDER = "db-copias"

    /**
     * Copia [name] si su versión es menor que [target]. Devuelve la copia hecha, o null si no hacía
     * falta (instalación nueva o ya migrada) o no se pudo (la migración sigue protegida por su transacción).
     */
    fun copyIfNeeded(context: Context, name: String, target: Int): File? {
        val file = context.getDatabasePath(name)
        if (!file.exists()) return null
        return runCatching {
            // Lo pendiente en el registro (WAL) pasa al archivo principal antes de copiarlo.
            val version = SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
                db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { it.moveToFirst() }
                db.version
            }
            if (version <= 0 || version >= target) return null
            val dir = File(context.filesDir, FOLDER).apply { mkdirs() }
            val copy = File(dir, "${file.nameWithoutExtension}-v$version-${System.currentTimeMillis()}.db")
            val partial = File(dir, copy.name + ".part")
            file.copyTo(partial, overwrite = true)
            check(partial.length() == file.length()) { "Copia incompleta" }
            check(partial.renameTo(copy)) { "No se pudo guardar la copia" }
            copy
        }.getOrNull()
    }

    /** Copias guardadas, de la más reciente a la más antigua. */
    fun list(context: Context): List<File> =
        File(context.filesDir, FOLDER).listFiles { f -> f.name.endsWith(".db") }.orEmpty().sortedByDescending { it.lastModified() }
}
