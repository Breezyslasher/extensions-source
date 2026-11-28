package eu.kanade.tachiyomi.extension.en.dcuniverseinfinite

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
class SearchResponseDto(
    val record_count: Int = 0,
    val records: Map<String, List<RecordDto>> = emptyMap(),
    val info: Map<String, SearchInfoDto> = emptyMap(),
) {
    val items: List<RecordDto>
        get() = records.values.firstOrNull().orEmpty()

    val pageInfo: SearchInfoDto?
        get() = info.values.firstOrNull()
}

@Serializable
class SearchInfoDto(
    val current_page: Int = 1,
    val num_pages: Int = 1,
    val per_page: Int = 20,
    val total_result_count: Int = 0,
)

@Serializable
class RecordDto(
    val uuid: String,
    val title: String? = null,
    val slug: String? = null,
    val description: String? = null,
    val base_asset_url: String? = null,
    val series_uuid: String? = null,
    val series_title: String? = null,
    val series_slug: String? = null,
    val issue_number: String? = null,
    val first_released: String? = null,
    val pages: Int? = null,
)

@Serializable
class SeriesDto(
    val uuid: String,
    val title: String,
    val slug: String? = null,
    val description: String? = null,
    val age_rating: String? = null,
    val base_asset_url: String? = null,
    val tags: List<TagDto> = emptyList(),
    val num_books: Map<String, Int> = emptyMap(),
)

@Serializable
class TagDto(
    val name: String,
    val categories: List<String> = emptyList(),
)

@Serializable
class SeriesBooksDto(
    val page: Int = 1,
    val num_pages: Int = 1,
    val total: Int = 0,
    val values: List<SeriesBookDto> = emptyList(),
)

@Serializable
class SeriesBookDto(
    val uuid: String,
    val slug: String? = null,
    val title: String? = null,
    val issue_number: String? = null,
    val publish_date: String? = null,
    val release_date: String? = null,
    val authors: List<CreatorDto> = emptyList(),
    val pencillers: List<CreatorDto> = emptyList(),
)

@Serializable
class CreatorDto(
    val name: String? = null,
)

@Serializable
class RightsDto(
    val rights: RightsInfoDto = RightsInfoDto(),
    val user_guid: String? = null,
)

@Serializable
class RightsInfoDto(
    val can_read: Boolean = false,
    val hd_available: Boolean = false,
)

@Serializable
class DownloadDto(
    val uuid: String = "",
    val job_id: String = "",
    val format: String = "",
    val page: Int = 1,
    val num_pages: Int = 1,
    val images: List<DownloadImageDto> = emptyList(),
)

@Serializable
class DownloadImageDto(
    val page_number: Int,
    val signed_url: String? = null,
)

@Serializable
class BrowseSectionDto(
    val name: String,
    @SerialName("document_type") val documentType: String? = null,
    @SerialName("browse_filters") val browseFilters: List<BrowseFilterDto> = emptyList(),
)

@Serializable
class BrowseFilterDto(
    val name: String,
    val search: List<BrowseSearchDto> = emptyList(),
)

@Serializable
class BrowseSearchDto(
    @SerialName("filter_key") val filterKey: String,
    @SerialName("filter_value") val filterValue: String = "",
    @SerialName("filter_type") val filterType: String? = null,
)

/** Browse filters as cached by the filter fetching. */
@Serializable
class FilterSection(
    val name: String,
    val options: List<FilterOption>,
)

@Serializable
class FilterOption(
    val name: String,
    val key: String,
    val value: String,
)
