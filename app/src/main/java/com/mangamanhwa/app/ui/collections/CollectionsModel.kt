package com.mangamanhwa.app.ui.collections

import com.mangamanhwa.app.data.SettingsRepository
import com.mangamanhwa.app.data.collections.CollectionEntity
import com.mangamanhwa.app.data.collections.CollectionKind
import com.mangamanhwa.app.data.collections.CollectionStore
import com.mangamanhwa.app.data.collections.SmartRules
import com.mangamanhwa.app.ui.explore.normalizeTitle
import com.mangamanhwa.app.ui.library.LibraryFilters
import com.mangamanhwa.app.ui.library.LibraryItem
import com.mangamanhwa.app.ui.library.LibrarySort
import com.mangamanhwa.app.ui.library.libraryComparator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Orden de la lista de colecciones (M4 §13). */
enum class CollectionListSort(val label: String) {
    CUSTOM("Orden personalizado"),
    NAME("Nombre"),
    COUNT("Número de obras"),
    UPDATED("Modificadas recientemente"),
    CREATED("Creadas recientemente"),
    ;

    companion object {
        fun from(raw: String?): CollectionListSort = entries.firstOrNull { it.name == raw } ?: CUSTOM
    }
}

/** Qué colecciones se ven: todas, solo manuales o solo inteligentes. */
enum class CollectionKindFilter(val label: String, val kind: CollectionKind?) {
    ALL("Todas", null),
    MANUAL("Manuales", CollectionKind.MANUAL),
    SMART("Inteligentes", CollectionKind.SMART),
    ;

    companion object {
        fun from(raw: String?): CollectionKindFilter = entries.firstOrNull { it.name == raw } ?: ALL
    }
}

/** Una colección en la lista, con sus obras ya calculadas. */
data class CollectionRow(val content: CollectionContent) {
    val collection: CollectionEntity get() = content.collection
    val count: Int get() = content.count
}

data class CollectionsListState(
    val loaded: Boolean = false,
    val rows: List<CollectionRow> = emptyList(),
    /** Colecciones que hay en total (sin buscar ni filtrar). */
    val total: Int = 0,
    val query: String = "",
    val kind: CollectionKindFilter = CollectionKindFilter.ALL,
    val sort: CollectionListSort = CollectionListSort.CUSTOM,
    val libraryEmpty: Boolean = true,
)

/** El orden de las obras de una colección: el personalizado (solo manuales) o un criterio de la Biblioteca. */
data class CollectionSort(val custom: Boolean, val sort: LibrarySort, val ascending: Boolean) {
    val text: String get() = if (custom) "Orden personalizado" else sort.text(ascending)

    companion object {
        fun of(c: CollectionEntity): CollectionSort {
            val custom = c.sort == CollectionEntity.CUSTOM_SORT && c.kindOf == CollectionKind.MANUAL
            val sort = if (custom) LibrarySort.UPDATED else LibrarySort.from(c.sort)
            return CollectionSort(custom, sort, c.ascending ?: (custom || sort.naturalAscending))
        }
    }
}

/** Una colección abierta: sus obras con el orden y los filtros temporales aplicados. */
data class CollectionDetailState(
    val content: CollectionContent,
    val items: List<LibraryItem>,
    val sort: CollectionSort,
    /** Filtros temporales (no cambian las condiciones ni se guardan). */
    val filters: LibraryFilters,
) {
    val collection: CollectionEntity get() = content.collection
    val isManual: Boolean get() = collection.kindOf == CollectionKind.MANUAL
}

/**
 * Estado y acciones de la pestaña Colecciones (M4 §12–27). Usa las mismas obras que la Biblioteca ([items]),
 * así que las tarjetas, los filtros y las condiciones de las inteligentes ven exactamente los mismos datos, y
 * todo se recalcula solo cuando cambian (nunca con consultas a internet).
 */
class CollectionsModel(
    private val store: CollectionStore,
    private val settings: SettingsRepository,
    items: Flow<List<LibraryItem>>,
    private val scope: CoroutineScope,
    private val today: () -> Pair<java.time.LocalDate, java.time.ZoneId> = {
        java.time.LocalDate.now() to java.time.ZoneId.systemDefault()
    },
) {
    private val query = MutableStateFlow("")
    private val openId = MutableStateFlow<String?>(null)
    private val detailFilters = MutableStateFlow(LibraryFilters())

    private val _message = MutableStateFlow<String?>(null)
    /** Lo último que pasó (se muestra un momento): «3 obras añadidas a…». */
    val message: StateFlow<String?> = _message.asStateFlow()
    fun messageShown() { _message.value = null }

    /** Todas las colecciones con sus obras (lo comparten la lista, la colección abierta y la ficha). */
    private val contents: Flow<Pair<List<CollectionContent>, List<LibraryItem>>> = combine(
        store.observeAll(),
        store.observeWorks(),
        store.observeExclusions(),
        items,
    ) { collections, works, exclusions, all ->
        val byId = all.associateBy { it.entry.mangaId }
        val manual = works.groupBy { it.collectionId }.mapValues { (_, list) -> list.sortedBy { it.position }.map { it.workId } }
        val excluded = exclusions.groupBy { it.collectionId }.mapValues { (_, list) -> list.mapTo(HashSet()) { it.workId } }
        collections.map { c ->
            CollectionContent.of(c, byId, all, manual[c.id].orEmpty(), excluded[c.id].orEmpty())
        } to all
    }.shareIn(scope, SharingStarted.WhileSubscribed(5_000), replay = 1)

    val list: StateFlow<CollectionsListState> = combine(contents, query, settings.settings) { (all, library), q, s ->
        val kind = CollectionKindFilter.from(s.collectionsKind)
        val sort = CollectionListSort.from(s.collectionsSort)
        val norm = normalizeTitle(q.trim())
        val rows = all.asSequence()
            .filter { kind.kind == null || it.collection.kindOf == kind.kind }
            .filter { norm.isEmpty() || normalizeTitle(it.collection.name).contains(norm) || normalizeTitle(it.collection.description).contains(norm) }
            .map(::CollectionRow)
            .toList()
            .let { rows ->
                when (sort) {
                    CollectionListSort.CUSTOM -> rows.sortedWith(compareBy<CollectionRow> { it.collection.position }.thenBy { it.collection.createdAt })
                    CollectionListSort.NAME -> rows.sortedBy { normalizeTitle(it.collection.name) }
                    CollectionListSort.COUNT -> rows.sortedWith(compareByDescending<CollectionRow> { it.count }.thenBy { normalizeTitle(it.collection.name) })
                    CollectionListSort.UPDATED -> rows.sortedByDescending { it.collection.updatedAt }
                    CollectionListSort.CREATED -> rows.sortedByDescending { it.collection.createdAt }
                }
            }
        CollectionsListState(true, rows, all.size, q, kind, sort, library.isEmpty())
    }.stateIn(scope, SharingStarted.WhileSubscribed(5_000), CollectionsListState())

    val detail: StateFlow<CollectionDetailState?> = combine(contents, openId, detailFilters) { (all, _), id, f ->
        val content = all.firstOrNull { it.collection.id == id } ?: return@combine null
        val sort = CollectionSort.of(content.collection)
        val norm = normalizeTitle(f.query)
        val filtered = content.visible.filter { f.accepts(it, norm) }
        val (day, zone) = today()
        val sorted = if (sort.custom) {
            if (sort.ascending) filtered else filtered.reversed()
        } else {
            filtered.sortedWith(libraryComparator(LibraryFilters(sort = sort.sort, ascending = sort.ascending), day, zone))
        }
        CollectionDetailState(content, sorted, sort, f)
    }.stateIn(scope, SharingStarted.WhileSubscribed(5_000), null)

    /** Para la ficha: todas las colecciones y en cuáles está cada obra. */
    val all: StateFlow<List<CollectionContent>> = combine(contents, openId) { (all, _), _ -> all }
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Las obras de la Biblioteca (para la vista previa de las condiciones y los géneros que se pueden elegir). */
    val library: StateFlow<List<LibraryItem>> = combine(contents, openId) { (_, items), _ -> items }
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun setQuery(q: String) { query.value = q }
    fun setKind(kind: CollectionKindFilter) = scope.launch { settings.setCollectionsKind(kind.name.takeIf { kind != CollectionKindFilter.ALL }) }
    fun setListSort(sort: CollectionListSort) = scope.launch { settings.setCollectionsSort(sort.name) }

    fun open(id: String?) {
        if (openId.value != id) detailFilters.value = LibraryFilters()
        openId.value = id
    }

    val openedId: StateFlow<String?> = openId.asStateFlow()

    fun updateFilters(change: (LibraryFilters) -> LibraryFilters) = detailFilters.update(change)

    // ---- Acciones ----

    private fun act(block: suspend () -> Unit) = scope.launch {
        try {
            block()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            _message.value = e.message ?: "No se pudo completar."
        }
    }

    /** Crea la colección y, si se pide, la abre. [onCreated] recibe su id. */
    fun create(
        name: String,
        kind: CollectionKind,
        description: String,
        icon: String?,
        color: Long?,
        rules: SmartRules? = null,
        addWorks: Collection<String> = emptyList(),
        openAfter: Boolean = true,
        onCreated: (String) -> Unit = {},
    ) = act {
        val id = store.create(name, kind, description, icon, color, rules)
        if (kind == CollectionKind.MANUAL && addWorks.isNotEmpty()) {
            val added = store.addWorks(id, addWorks)
            _message.value = worksText(added) + " en «${name.trim()}»."
        } else {
            _message.value = "Colección «${name.trim()}» creada."
        }
        if (openAfter) open(id)
        onCreated(id)
    }

    fun edit(id: String, name: String, description: String, icon: String?, color: Long?) = act {
        store.edit(id, name = name, description = description, icon = icon, color = color, clearIcon = icon == null, clearColor = color == null)
    }

    fun saveRules(id: String, rules: SmartRules) = act {
        store.edit(id, rules = rules)
        _message.value = "Condiciones guardadas."
    }

    fun delete(id: String) = act {
        val name = store.get(id)?.name
        store.delete(id)
        if (openId.value == id) open(null)
        _message.value = "Colección «${name.orEmpty()}» eliminada. Las obras siguen en tu Biblioteca."
    }

    /** Sube o baja una colección en el orden personalizado. */
    fun move(id: String, by: Int) = act {
        val ids = store.all().sortedWith(compareBy<CollectionEntity> { it.position }.thenBy { it.createdAt }).map { it.id }.toMutableList()
        val i = ids.indexOf(id)
        val j = (i + by).coerceIn(0, ids.lastIndex)
        if (i < 0 || i == j) return@act
        ids.add(j, ids.removeAt(i))
        store.reorder(ids)
        if (CollectionListSort.from(settings.current().collectionsSort) != CollectionListSort.CUSTOM) {
            settings.setCollectionsSort(CollectionListSort.CUSTOM.name)
        }
    }

    fun setSort(id: String, custom: Boolean, sort: LibrarySort, ascending: Boolean) = act {
        store.setSort(id, if (custom) CollectionEntity.CUSTOM_SORT else sort.name, ascending)
    }

    /** Añade obras a una colección manual (sin repetir). */
    fun addWorks(collectionId: String, workIds: Collection<String>) = act {
        val name = store.get(collectionId)?.name.orEmpty()
        val added = store.addWorks(collectionId, workIds)
        val already = workIds.distinct().size - added
        _message.value = worksText(added) + " en «$name»" + (if (already > 0) " ($already ya estaba${if (already == 1) "" else "n"})" else "") + "."
    }

    fun removeWorks(collectionId: String, workIds: Collection<String>) = act {
        store.removeWorks(collectionId, workIds)
        _message.value = if (workIds.size == 1) "Obra quitada de la colección (sigue en tu Biblioteca)." else "${workIds.size} obras quitadas de la colección (siguen en tu Biblioteca)."
    }

    fun exclude(collectionId: String, workIds: Collection<String>) = act {
        store.exclude(collectionId, workIds)
        _message.value = if (workIds.size == 1) "Obra excluida de esta colección. Puedes recuperarla en «Excluidas»." else "${workIds.size} obras excluidas. Puedes recuperarlas en «Excluidas»."
    }

    fun restoreExcluded(collectionId: String, workIds: Collection<String>) = act {
        store.restoreExcluded(collectionId, workIds)
    }

    /** Mueve una obra en el orden personalizado de una colección manual. */
    fun moveWork(collectionId: String, workId: String, by: Int) = act {
        val order = detail.value?.takeIf { it.collection.id == collectionId }?.content?.visible?.map { it.entry.mangaId }
            ?: return@act
        val list = order.toMutableList()
        val i = list.indexOf(workId)
        val j = (i + by).coerceIn(0, list.lastIndex)
        if (i < 0 || i == j) return@act
        list.add(j, list.removeAt(i))
        store.reorderWorks(collectionId, list)
    }

    /** Desde la ficha: deja la obra en exactamente estas colecciones manuales. */
    fun setCollectionsOf(workId: String, ids: Set<String>) = act { store.setCollectionsOf(workId, ids) }

    private fun worksText(n: Int) = when (n) {
        0 -> "Ninguna obra nueva"
        1 -> "1 obra añadida"
        else -> "$n obras añadidas"
    }
}
