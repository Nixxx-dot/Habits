package com.nikita.habits

enum class SortMode(val label: String) {
    Title("название"), Due("срок"), Priority("приоритет"), Created("новые")
}

enum class StatusFilter(val label: String) {
    All("все"), Active("активные"), Done("готовые"), Postponed("отложены"), Archived("архив")
}

data class SearchQuery(
    val text: String = "",
    val type: ItemType? = null,
    val status: StatusFilter = StatusFilter.All,   // «все» не включает архив
    val category: String? = null,
    val sort: SortMode = SortMode.Title
)

/** Поиск по названию, заметке и категории с фильтрами и сортировкой. */
fun search(all: List<Item>, q: SearchQuery): List<Item> {
    val t = q.text.trim().lowercase()
    val filtered = all.filter { x ->
        (q.type == null || x.type == q.type) &&
            (q.category == null || x.category == q.category) &&
            (when (q.status) {
                StatusFilter.All -> x.status != ItemStatus.ARCHIVED
                StatusFilter.Active -> x.status == ItemStatus.ACTIVE
                StatusFilter.Done -> x.status == ItemStatus.DONE
                StatusFilter.Postponed -> x.status == ItemStatus.POSTPONED
                StatusFilter.Archived -> x.status == ItemStatus.ARCHIVED
            }) &&
            (t.isEmpty() ||
                x.title.lowercase().contains(t) ||
                x.note.lowercase().contains(t) ||
                x.category.lowercase().contains(t))
    }
    return when (q.sort) {
        SortMode.Title -> filtered.sortedBy { it.title.lowercase() }
        SortMode.Due -> filtered.sortedWith(
            compareBy<Item>({ it.date == null }, { it.date }, { it.time == null }, { it.time })
        )
        SortMode.Priority -> filtered.sortedWith(
            compareByDescending<Item> { it.priority }.thenBy { it.title.lowercase() }
        )
        SortMode.Created -> filtered.sortedByDescending { it.createdAt }
    }
}
