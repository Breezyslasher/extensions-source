package eu.kanade.tachiyomi.extension.en.marvelcomics

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonPrimitive

// Browse and search share one envelope; only the list matching the requested kind is filled.
@Serializable
class ExploreResponse(
    val data: ExploreData? = null,
)

@Serializable
class ExploreData(
    val series: List<SeriesItemDto> = emptyList(),
    val readingGuides: List<GuideItemDto> = emptyList(),
    val characters: List<CharacterItemDto> = emptyList(),
    val creators: List<CreatorItemDto> = emptyList(),
    val hasNext: Boolean = false,
    val cursor: String? = null,
)

@Serializable
class GuideItemDto(
    val readingGuideId: Int,
    val title: String,
    val thumbnailUrl: String? = null,
)

@Serializable
class CharacterItemDto(
    val characterId: Int,
    val name: String,
    val thumbnailUrl: String? = null,
)

@Serializable
class CreatorItemDto(
    val creatorId: Int,
    val name: String,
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
class GuideResponse(
    val data: GuideDto? = null,
)

@Serializable
class GuideDto(
    val title: String,
    val type: String? = null,
    val description: String? = null,
    val thumbnailUrl: String? = null,
    val sections: List<SectionDto> = emptyList(),
)

@Serializable
class SectionDto(
    val sectionId: Int,
    val title: String,
)

@Serializable
class CharacterResponse(
    val data: CharacterDto? = null,
)

@Serializable
class CharacterDto(
    val name: String,
    val bio: String? = null,
    val thumbnailUrl: String? = null,
)

@Serializable
class CreatorResponse(
    val data: CreatorDetailDto? = null,
)

@Serializable
class CreatorDetailDto(
    val name: String,
    val roles: List<String> = emptyList(),
)

// Titled issue lists use "issues"; the account's me/issues lists use "items".
@Serializable
class IssueListResponse(
    val data: IssueListData? = null,
)

@Serializable
class IssueListData(
    private val issues: List<IssueDto> = emptyList(),
    private val items: List<IssueDto> = emptyList(),
    val totalCount: Int = 0,
) {
    val all: List<IssueDto> get() = issues.ifEmpty { items }
}

@Serializable
class IssueDto(
    val issueId: Int,
    val issueNumber: String? = null,
    val title: String? = null,
    val publicationDate: String? = null,
    val sectionId: Int? = null,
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
