package eu.kanade.tachiyomi.extension.en.marvelcomics

import kotlinx.serialization.Serializable

@Serializable
class SeriesListResponse(
    val data: SeriesListData? = null,
)

@Serializable
class SeriesListData(
    val series: List<SeriesItemDto> = emptyList(),
    val hasNext: Boolean = false,
    val cursor: String? = null,
)

@Serializable
class SeriesItemDto(
    val seriesId: Int,
    val title: String,
    val thumbnailUrl: String? = null,
)

@Serializable
class SeriesResponse(
    val data: SeriesDto? = null,
)

@Serializable
class SeriesDto(
    val seriesId: Int,
    val title: String,
    val description: String? = null,
    val status: String? = null,
    val viewerType: String? = null,
    val thumbnailUrl: String? = null,
    val creators: List<String> = emptyList(),
)

@Serializable
class IssuesResponse(
    val data: IssuesData? = null,
)

@Serializable
class IssuesData(
    val items: List<IssueDto> = emptyList(),
    val hasNext: Boolean = false,
)

@Serializable
class IssueDto(
    val issueId: Int,
    val issueNumber: String? = null,
    val title: String? = null,
    val publicationDate: String? = null,
    val accessState: String? = null,
)

@Serializable
class ViewerResponse(
    val data: ViewerData? = null,
    val error: ApiError? = null,
)

@Serializable
class ApiError(
    val code: String? = null,
)

@Serializable
class ViewerData(
    private val horizontal: ViewerPages? = null,
    private val vertical: ViewerPages? = null,
) {
    val pages: List<PageDto>? get() = (horizontal ?: vertical)?.pages
}

@Serializable
class ViewerPages(
    val pages: List<PageDto> = emptyList(),
)

@Serializable
class PageDto(
    val imageUrl: String,
)

@Serializable
class IssueDetailResponse(
    val data: IssueDetailData? = null,
)

@Serializable
class IssueDetailData(
    val issue: IssueDto,
)
