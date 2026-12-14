package eu.kanade.tachiyomi.extension.en.marvelcomics

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonPrimitive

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
    // Shape not observed yet (needs a RELEASE_GAP issue on a logged-in account), so read loosely.
    val accessibleDate: JsonPrimitive? = null,
    val dayCountdown: JsonPrimitive? = null,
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
    private val imageToken: String? = null,
    private val imageTokenEnabled: Boolean = false,
) {
    // Page images sit behind Akamai token auth; the site appends the issued token as __token__.
    val imageUrls: List<String>?
        get() = (horizontal ?: vertical)?.pages?.map { page ->
            val token = imageToken?.takeIf { imageTokenEnabled && it.isNotEmpty() }
                ?: return@map page.imageUrl
            page.imageUrl + (if ('?' in page.imageUrl) "&" else "?") + "__token__=" + token
        }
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

@Serializable
class CreatorSearchResponse(
    val data: CreatorSearchData? = null,
)

@Serializable
class CreatorSearchData(
    val creators: List<CreatorDto> = emptyList(),
)

@Serializable
class CreatorDto(
    val creatorId: Int,
)
