package eu.kanade.tachiyomi.extension.en.marvelcomics

import eu.kanade.tachiyomi.source.model.Filter
import java.time.Year

// What an entry is. Series keep plain numeric urls so existing library entries stay valid.
enum class Kind(val label: String, val path: String, val prefix: String) {
    SERIES("Series", "series", ""),
    GUIDE("Reading guides", "reading-guides", "guide/"),
    CHARACTER("Characters", "characters", "character/"),
    CREATOR("Creators", "creators", "creator/"),
    ;

    companion object {
        fun of(url: String): Kind = entries.firstOrNull { it.prefix.isNotEmpty() && url.startsWith(it.prefix) } ?: SERIES
    }
}

class KindFilter : Filter.Select<String>("Browse", Kind.entries.map { it.label }.toTypedArray()) {
    val selected: Kind get() = Kind.entries[state]
}

class SortFilter : Filter.Select<String>("Sort by", SORTS.map { it.first }.toTypedArray()) {
    val selected: String get() = SORTS[state].second
}

class BrandCheckBox(name: String, val id: Int) : Filter.CheckBox(name)

class BrandFilter : Filter.Group<BrandCheckBox>("Brand", BRANDS.map { (name, id) -> BrandCheckBox(name, id) }) {
    val selectedIds: List<Int> get() = state.filter { it.state }.map { it.id }
}

class CreatorFilter : Filter.Text("Creator name")

open class YearFilter(name: String) : Filter.Select<String>(name, (listOf("Any") + YEARS.map(Int::toString)).toTypedArray()) {
    val selectedYear: Int? get() = if (state == 0) null else YEARS[state - 1]
}

class YearFromFilter : YearFilter("Published from")

class YearToFilter : YearFilter("Published to")

val SORTS = listOf(
    "A-Z" to "A_TO_Z",
    "Z-A" to "Z_TO_A",
    "Newest" to "NEWEST_FIRST",
    "Oldest" to "OLDEST_FIRST",
)

private val BRANDS = listOf(
    "Marvel" to 1,
    "Star Wars" to 3,
    "20th Century Studios" to 2,
    "Disney" to 4,
)

private val YEARS = (Year.now().value + 1 downTo 1939).toList()
