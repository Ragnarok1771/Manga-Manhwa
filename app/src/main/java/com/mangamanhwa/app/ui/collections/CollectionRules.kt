package com.mangamanhwa.app.ui.collections

import com.mangamanhwa.app.data.ReadingStatus
import com.mangamanhwa.app.data.calendar.PubStatus
import com.mangamanhwa.app.data.collections.CollectionEntity
import com.mangamanhwa.app.data.collections.CollectionKind
import com.mangamanhwa.app.data.collections.RuleCondition
import com.mangamanhwa.app.data.collections.RuleField
import com.mangamanhwa.app.data.collections.SmartRules
import com.mangamanhwa.app.ui.library.KindFilter
import com.mangamanhwa.app.ui.library.LibraryItem

/*
 * M4 §17–21: cómo se decide qué obras están en una colección inteligente. Todo sale de los mismos datos que usan
 * las tarjetas y los filtros de la Biblioteca (LibraryItem): ninguna condición pregunta a internet, y la vista
 * previa y la colección guardada usan exactamente esta misma función.
 *
 * Cada condición da sí, no o «no se sabe» (null). Lo que no se sabe nunca cumple una condición ni su contraria:
 * una obra sin valorar no entra en «nota menor de 5» ni en «no tiene nota menor de 5»; una obra sin datos de
 * capítulos no está «al día» ni «no al día».
 */
object CollectionRules {
    const val YES = "yes"
    const val NO = "no"

    /** El valor de [condition] para [item] antes de aplicar «excluir»: true, false o null (no se sabe). */
    fun raw(condition: RuleCondition, item: LibraryItem): Boolean? = when (condition.fieldOf) {
        RuleField.STATUS -> item.status.name in condition.values
        RuleField.FORMAT -> item.format?.let { f -> condition.values.any { v -> kindOf(v)?.accepts(f) == true } }
        // Debe tener todos los géneros elegidos (como el filtro de la Biblioteca). Sin géneros guardados: no se sabe.
        RuleField.GENRE -> item.genreKeys.takeIf { it.isNotEmpty() }?.let { keys -> condition.values.all { it.lowercase() in keys } }
        RuleField.PUB -> when {
            item.pub.name in condition.values -> true
            item.pub == PubStatus.UNKNOWN -> null
            else -> false
        }
        RuleField.RATING -> item.score?.let { inRange(it, condition.min, condition.max) }
        RuleField.RATED -> yesNo(condition) == (item.score != null)
        RuleField.PENDING -> item.pending?.let { inRange(it.toDouble(), condition.min, condition.max) }
        RuleField.UP_TO_DATE -> item.pending?.let { it == 0 }
        RuleField.NO_CHAPTER_DATA -> item.pending == null
        RuleField.PROGRESS -> item.progressFraction?.let { inRange(it * 100.0, condition.min, condition.max) }
        RuleField.STARTED -> yesNo(condition) == started(item)
        RuleField.DOWNLOADS -> yesNo(condition) == (item.offlineChapters > 0)
        null -> null
    }

    /** Si [item] cumple [condition] (con «excluir» aplicado). Lo que no se sabe nunca cumple. */
    fun test(condition: RuleCondition, item: LibraryItem): Boolean {
        val value = raw(condition, item) ?: return false
        return value != condition.exclude
    }

    /** Si [item] cumple las reglas: todas o alguna. Sin condiciones válidas no entra ninguna obra. */
    fun matches(rules: SmartRules, item: LibraryItem): Boolean {
        val conditions = rules.valid
        if (conditions.isEmpty()) return false
        return if (rules.matchAll) conditions.all { test(it, item) } else conditions.any { test(it, item) }
    }

    fun started(item: LibraryItem): Boolean = item.readUpTo > 0 || item.progress != null

    private fun yesNo(c: RuleCondition): Boolean = c.values.firstOrNull() != NO

    private fun inRange(value: Double, min: Double?, max: Double?): Boolean =
        (min == null || value >= min - 1e-9) && (max == null || value <= max + 1e-9)

    fun kindOf(value: String): KindFilter? = KindFilter.entries.firstOrNull { it.kind == value || it.name == value }

    // ---- Textos ----

    /** «Estado de lectura: Leyendo o Completado», «No: Tu valoración de 8 a 10»… */
    fun describe(c: RuleCondition): String {
        val field = c.fieldOf ?: return "Condición desconocida"
        val body = when (field) {
            RuleField.STATUS -> "${field.label}: " + c.values.mapNotNull { v -> ReadingStatus.entries.firstOrNull { it.name == v }?.label }.joinOr()
            RuleField.FORMAT -> "${field.label}: " + c.values.map { v -> kindOf(v)?.label ?: v }.joinOr()
            RuleField.GENRE -> if (c.values.size == 1) "Género: ${c.values.first()}" else "Géneros: " + c.values.joinToString(" y ")
            RuleField.PUB -> "Publicación: " + c.values.mapNotNull { v -> PubStatus.entries.firstOrNull { it.name == v }?.label }.joinOr()
            RuleField.RATING -> "Tu valoración " + range(c.min, c.max, "")
            RuleField.RATED -> if (yesNo(c)) "Valorada" else "Sin valorar"
            RuleField.PENDING -> "Capítulos pendientes " + range(c.min, c.max, "")
            RuleField.UP_TO_DATE -> "Al día"
            RuleField.NO_CHAPTER_DATA -> "Sin datos de capítulos"
            RuleField.PROGRESS -> "Progreso " + range(c.min, c.max, " %")
            RuleField.STARTED -> if (yesNo(c)) "Empezada" else "Sin empezar"
            RuleField.DOWNLOADS -> if (yesNo(c)) "Con capítulos descargados" else "Sin capítulos descargados"
        }
        return if (c.exclude) "No: $body" else body
    }

    private fun List<String>.joinOr(): String = when (size) {
        0 -> "(nada elegido)"
        1 -> first()
        else -> dropLast(1).joinToString(", ") + " o " + last()
    }

    private fun num(v: Double): String = if (v == kotlin.math.floor(v)) v.toLong().toString() else v.toString().replace('.', ',')

    private fun range(min: Double?, max: Double?, unit: String): String = when {
        min != null && max != null -> "de ${num(min)} a ${num(max)}$unit"
        min != null -> "de ${num(min)}$unit o más"
        max != null -> "de ${num(max)}$unit o menos"
        else -> "(sin límites)"
    }

    /** Qué dato falta para saber si una obra cumple la condición (para explicar los «no se sabe»). */
    fun unknownText(field: RuleField?): String = when (field) {
        RuleField.FORMAT -> "formato desconocido"
        RuleField.GENRE -> "sin géneros guardados"
        RuleField.PUB -> "estado de publicación desconocido"
        RuleField.RATING -> "sin valorar"
        RuleField.PENDING, RuleField.UP_TO_DATE -> "sin datos de capítulos"
        RuleField.PROGRESS -> "último capítulo desconocido"
        else -> "dato desconocido"
    }
}

/** Lo que cumple cada condición en la Biblioteca (para la vista previa y para explicar una colección vacía). */
data class ConditionStat(val condition: RuleCondition, val matching: Int, val unknown: Int)

/** El resultado de unas reglas sobre la Biblioteca. [items]: las que entran (sin las excluidas a mano). */
data class SmartPreview(
    val items: List<LibraryItem>,
    val excluded: List<LibraryItem>,
    val stats: List<ConditionStat>,
    val total: Int,
    val matchAll: Boolean,
) {
    /** Por qué no sale nada (null si sale algo). */
    val emptyReason: String?
        get() {
            if (items.isNotEmpty()) return null
            if (total == 0) return "Tu Biblioteca está vacía."
            if (stats.isEmpty()) return "Añade al menos una condición."
            if (excluded.isNotEmpty() && items.isEmpty()) {
                val n = excluded.size
                if (stats.isNotEmpty()) return if (n == 1) "La única obra que cumple las condiciones está excluida." else "Las $n obras que cumplen las condiciones están excluidas."
            }
            val none = stats.filter { it.matching == 0 }
            return when {
                none.isNotEmpty() -> "Ninguna obra cumple: " + none.joinToString("; ") { CollectionRules.describe(it.condition) } +
                    none.firstOrNull { it.unknown > 0 }?.let { s ->
                        " (${s.unknown} sin saberse: ${CollectionRules.unknownText(s.condition.fieldOf)})"
                    }.orEmpty() + "."
                matchAll -> "Hay obras que cumplen cada condición, pero ninguna las cumple todas a la vez."
                else -> "Ninguna obra cumple las condiciones."
            }
        }

    companion object {
        fun of(rules: SmartRules, all: List<LibraryItem>, excludedIds: Set<String>): SmartPreview {
            val valid = rules.valid
            val stats = valid.map { c ->
                var matching = 0
                var unknown = 0
                all.forEach { item ->
                    if (CollectionRules.raw(c, item) == null) unknown++ else if (CollectionRules.test(c, item)) matching++
                }
                ConditionStat(c, matching, unknown)
            }
            val matched = all.filter { CollectionRules.matches(rules, it) }
            val (excluded, kept) = matched.partition { it.entry.mangaId in excludedIds }
            return SmartPreview(kept, excluded, stats, all.size, rules.matchAll)
        }
    }
}

/**
 * Las obras de una colección ([visible]) y, de una manual, las que guardaba pero ya no están en la Biblioteca
 * ([hidden]: vuelven a verse si se añaden otra vez, M4 §26). De una inteligente, también las excluidas.
 */
data class CollectionContent(
    val collection: CollectionEntity,
    val visible: List<LibraryItem>,
    val hidden: Int = 0,
    val excluded: List<LibraryItem> = emptyList(),
) {
    val count: Int get() = visible.size

    companion object {
        /**
         * [manualOrder]: las obras de la colección manual en su orden (de collection_works); [byId]: la Biblioteca;
         * [excludedIds]: las excluidas de esta colección.
         */
        fun of(
            collection: CollectionEntity,
            byId: Map<String, LibraryItem>,
            all: List<LibraryItem>,
            manualOrder: List<String>,
            excludedIds: Set<String>,
        ): CollectionContent = when (collection.kindOf) {
            CollectionKind.MANUAL -> {
                val visible = manualOrder.mapNotNull { byId[it] }
                CollectionContent(collection, visible, hidden = manualOrder.size - visible.size)
            }
            CollectionKind.SMART -> {
                val rules = collection.smartRules
                val matched = all.filter { CollectionRules.matches(rules, it) }
                val (excluded, kept) = matched.partition { it.entry.mangaId in excludedIds }
                // Las excluidas que ya no cumplen las condiciones también se ven en «Excluidas» (para recuperarlas).
                val extra = excludedIds.mapNotNull { byId[it] }.filter { it !in excluded }
                CollectionContent(collection, kept, excluded = excluded + extra)
            }
        }
    }
}
