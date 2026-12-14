package eu.kanade.tachiyomi.extension.en.marvelcomics

import android.webkit.CookieManager
import eu.kanade.tachiyomi.source.model.FilterList
import keiyoushi.annotation.Source
import keiyoushi.network.Fetch
import keiyoushi.network.get
import keiyoushi.network.post
import keiyoushi.source.KeiSource
import keiyoushi.source.model.MangasPage
import keiyoushi.source.model.Page
import keiyoushi.source.model.SChapter
import keiyoushi.source.model.SManga
import keiyoushi.source.model.SMangaUpdate
import keiyoushi.utils.firstInstanceOrNull
import keiyoushi.utils.getPreferencesLazy
import keiyoushi.utils.parseAs
import keiyoushi.utils.tryParseDate
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.net.URLDecoder
import java.time.format.DateTimeFormatter
import java.util.UUID

@Source
abstract class MarvelComics : KeiSource() {

    private val apiUrl get() = "$baseUrl/api/v1"
    private val apiHost get() = baseUrl.toHttpUrl().host

    private val preferences by getPreferencesLazy()

    private val dateFormat = DateTimeFormatter.ISO_LOCAL_DATE

    // Fallback device id for when the user hasn't opened the site in WebView yet.
    private val deviceId: String
        get() = preferences.getString(PREF_DEVICE_ID, null) ?: UUID.randomUUID().toString().also {
            preferences.edit().putString(PREF_DEVICE_ID, it).apply()
        }

    override fun OkHttpClient.Builder.configureClient() = addInterceptor(::apiHeaders)

    // The web client sends a D-Comics-* header set and a random W3C traceparent on every /api call;
    // reading also needs the logged-in session cookie. The server rejects requests without these.
    private fun apiHeaders(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (request.url.host != apiHost) return chain.proceed(request)
        val builder = request.newBuilder()
            .header("D-Comics-Client-Platform", "Web")
            .header("D-Comics-Device-Name", "Android, Chrome")
            .header("Content-Type", "application/json")
            .header("D-Comics-Timezone", "UTC")
            .header("Accept-Language", "en")
            .header("traceparent", traceparent())
        val cookies = sessionCookies()
        if (cookies.isNotEmpty()) {
            builder.header("Cookie", cookies.entries.joinToString("; ") { "${it.key}=${it.value}" })
        }
        // The login token is bound to the server-issued device id the site keeps in a cookie,
        // so both must come from the WebView session; a made-up id makes the token count as logged out.
        builder.header("D-Comics-Device-Id", cookies["d-comics-device-id"]?.decoded() ?: deviceId)
        cookies["D-Comics-Token"]?.decoded()?.takeIf { it.isNotEmpty() }?.let { builder.header("D-Comics-Token", it) }
        return chain.proceed(builder.build())
    }

    private fun traceparent(): String = "00-${randomHex(32)}-${randomHex(16)}-01"

    private fun randomHex(length: Int): String = (1..length).joinToString("") { "0123456789abcdef".random().toString() }

    private fun sessionCookies(): Map<String, String> = try {
        CookieManager.getInstance().getCookie(baseUrl).orEmpty()
    } catch (_: Exception) {
        ""
    }.split(";")
        .mapNotNull { it.trim().split("=", limit = 2).takeIf { p -> p.size == 2 && p[0].isNotEmpty() } }
        .associate { (k, v) -> k to v }

    private fun String.decoded(): String = URLDecoder.decode(this, "UTF-8")

    // Popular (alphabetical catalog) & Latest (newest first)

    override suspend fun getPopularMangaList(page: Int): MangasPage = browse(page, "A_TO_Z", emptyMap())

    override suspend fun getLatestMangaList(page: Int): MangasPage = browse(page, "NEWEST_FIRST", emptyMap())

    // Browse is cursor-paged (offset is ignored), so the cursor for each page is cached per sort and filter set.
    private val browseCursors = HashMap<String, HashMap<Int, String>>()

    private suspend fun browse(page: Int, sort: String, params: Map<String, String>): MangasPage {
        val cursors = browseCursors.getOrPut("$sort $params") { HashMap() }
        if (page == 1) cursors.clear()
        val url = "$apiUrl/explore/categories/series".toHttpUrl().newBuilder()
            .addQueryParameter("sort", sort)
            .addQueryParameter("limit", LIMIT.toString())
            .apply { params.forEach { (k, v) -> addQueryParameter(k, v) } }
            .apply { cursors[page]?.let { addQueryParameter("cursor", it) } }
            .build()
        val result = client.get(url, headers, Fetch.XHR).parseAs<SeriesListResponse>().data
            ?: throw IOException("Could not load series.")
        val hasNext = result.hasNext && result.cursor != null
        if (hasNext) cursors[page + 1] = result.cursor!!
        return MangasPage(result.series.map { it.toSManga() }, hasNext)
    }

    // Search

    override suspend fun getSearchMangaList(page: Int, query: String, filters: FilterList): MangasPage {
        val sort = filters.firstInstanceOrNull<SortFilter>()?.selected ?: SORTS[0].second
        val params = filterParams(filters)
        if (query.isBlank()) return browse(page, sort, params)
        val url = "$apiUrl/explore/search/series".toHttpUrl().newBuilder()
            .addQueryParameter("query", query)
            .addQueryParameter("sort", sort)
            .addQueryParameter("offset", ((page - 1) * LIMIT).toString())
            .addQueryParameter("limit", LIMIT.toString())
            .apply { params.forEach { (k, v) -> addQueryParameter(k, v) } }
            .build()
        val result = client.get(url, headers, Fetch.XHR).parseAs<SeriesListResponse>().data
            ?: throw IOException("Search failed.")
        // The API keeps hasNext=true past the last result, so stop on the first empty page.
        return MangasPage(result.series.map { it.toSManga() }, result.hasNext && result.series.isNotEmpty())
    }

    private suspend fun filterParams(filters: FilterList): Map<String, String> = buildMap {
        filters.firstInstanceOrNull<BrandFilter>()?.selectedIds?.takeIf { it.isNotEmpty() }
            ?.let { put("brandIds", it.joinToString(",")) }
        filters.firstInstanceOrNull<CreatorFilter>()?.state?.trim()?.takeIf { it.isNotEmpty() }
            ?.let { put("creatorIds", creatorId(it).toString()) }
        filters.firstInstanceOrNull<YearFromFilter>()?.state?.let(::year)?.let { put("publicationDateFrom", "$it-01-01") }
        filters.firstInstanceOrNull<YearToFilter>()?.state?.let(::year)?.let { put("publicationDateTo", "$it-12-31") }
    }

    private fun year(text: String): Int? {
        val value = text.trim().ifEmpty { return null }
        return value.toIntOrNull()?.takeIf { it in 1900..2100 } ?: throw IOException("\"$value\" isn't a year, e.g. 2015.")
    }

    // The API filters by creator id; resolve the typed name to the site's best match once per name.
    private val creatorIds = HashMap<String, Int>()

    private suspend fun creatorId(name: String): Int = creatorIds.getOrPut(name.lowercase()) {
        val url = "$apiUrl/explore/search/creators".toHttpUrl().newBuilder()
            .addQueryParameter("query", name)
            .addQueryParameter("offset", "0")
            .addQueryParameter("limit", "1")
            .build()
        client.get(url, headers, Fetch.XHR).parseAs<CreatorSearchResponse>().data?.creators?.firstOrNull()?.creatorId
            ?: throw IOException("No creator found matching \"$name\".")
    }

    override suspend fun getMangaByUrl(url: HttpUrl): SManga? {
        val segments = url.pathSegments
        val id = segments.getOrNull(segments.indexOf("series") + 1)?.toIntOrNull() ?: return null
        return fetchSeries(id).toSManga()
    }

    private fun SeriesItemDto.toSManga(): SManga = SManga.create().apply {
        url = seriesId.toString()
        title = this@toSManga.title
        thumbnailUrl = this@toSManga.thumbnailUrl
    }

    // Details & chapters

    override suspend fun getMangaUpdate(
        manga: SManga,
        chapters: List<SChapter>,
        fetchDetails: Boolean,
        fetchChapters: Boolean,
    ): SMangaUpdate {
        val seriesId = manga.url
        val details = if (fetchDetails) fetchSeries(seriesId.toInt()).toSManga() else manga
        val chapterList = if (fetchChapters) fetchAllIssues(seriesId) else chapters
        return SMangaUpdate(details, chapterList)
    }

    private suspend fun fetchSeries(id: Int): SeriesDto = client.get("$apiUrl/series/$id", headers, Fetch.XHR).parseAs<SeriesResponse>().data
        ?: throw IOException("Could not load series $id.")

    // me/issues gives the ordered issue ids and the account's access state, but no titles; each issue's
    // number/title/date comes from its detail endpoint, fetched in small concurrent batches.
    private suspend fun fetchAllIssues(seriesId: String): List<SChapter> {
        val items = mutableListOf<IssueDto>()
        var offset = 0
        while (true) {
            val data = client.get(
                "$apiUrl/series/$seriesId/me/issues?offset=$offset&limit=$LIMIT",
                headers,
                Fetch.XHR,
                ensureSuccess = false,
            ).parseAs<IssuesResponse>().data
                ?: throw IOException(
                    if (isLoggedIn()) {
                        "Could not load the issue list for this series."
                    } else {
                        "Log in to see issues: tap the WebView button on this source and sign in to marvelcomicsapp.com."
                    },
                )
            items += data.items
            if (!data.hasNext || data.items.isEmpty()) break
            offset += LIMIT
        }
        return coroutineScope {
            items.chunked(CONCURRENCY).flatMap { chunk ->
                chunk.map { item -> async { fetchIssue(item.issueId).toSChapter(item) } }.awaitAll()
            }
        }.reversed()
    }

    private suspend fun fetchIssue(id: Int): IssueDto = client.get("$apiUrl/issues/$id", headers, Fetch.XHR).parseAs<IssueDetailResponse>().data?.issue
        ?: IssueDto(id)

    private fun isLoggedIn(): Boolean = sessionCookies()["D-Comics-Token"].isNullOrEmpty().not()

    private fun SeriesDto.toSManga(): SManga = SManga.create().apply {
        url = seriesId.toString()
        title = this@toSManga.title
        description = this@toSManga.description
        thumbnailUrl = this@toSManga.thumbnailUrl
        author = creators.joinToString()
        // Infinity Comics scroll vertically; MIXED series also hold page-based issues, so only VERTICAL is tagged.
        genre = if (viewerType == "VERTICAL") "Webtoon, Long Strip" else null
        status = when (this@toSManga.status) {
            "ONGOING" -> SManga.Status.ONGOING
            "COMPLETED" -> SManga.Status.COMPLETED
            else -> SManga.Status.UNKNOWN
        }
    }

    // `state` is the account's entry from me/issues; the issue detail itself carries no access info.
    private fun IssueDto.toSChapter(state: IssueDto): SChapter = SChapter.create().apply {
        url = issueId.toString()
        val label = title?.takeIf { it.isNotBlank() } ?: issueNumber?.let { "#$it" } ?: "Issue #$issueId"
        val lock = state.lockReason()
        name = if (lock != null) "🔒 $label" else label
        scanlator = lock
        // -2 marks the number unknown so the app doesn't read a chapter number from the title.
        chapterNumber = issueNumber?.let { ISSUE_NUMBER_REGEX.find(it)?.value?.toFloatOrNull() } ?: -2f
        dateUpload = dateFormat.tryParseDate(publicationDate)
    }

    // RELEASE_GAP issues are out in print but reach the subscription later; Marvel sends when they unlock.
    private fun IssueDto.lockReason(): String? = when (accessState) {
        null, "READABLE" -> null
        "RELEASE_GAP" -> accessibleDate?.contentOrNull?.substringBefore('T')?.let { "Unlocks $it" }
            ?: dayCountdown?.intOrNull?.let { "Unlocks in $it day${if (it == 1) "" else "s"}" }
            ?: "Not on your plan yet"
        "UPGRADE_REQUIRED" -> "Needs a higher plan"
        "NOT_SUBSCRIBED" -> "Subscription required"
        else -> "Locked"
    }

    override fun getMangaUrl(manga: SManga): String = "$baseUrl/series/${manga.url}"

    override fun getChapterUrl(chapter: SChapter): String = "$baseUrl/issues/${chapter.url}"

    // Pages

    override suspend fun getPageList(chapter: SChapter): List<Page> {
        var body = fetchViewer(chapter.url)
        if (body.data == null && body.error?.code?.startsWith("VWR_") == true) {
            // The viewer only serves devices registered to the account, as the site does before reading.
            client.post("$apiUrl/devices/permission", headers, Fetch.XHR, "".toRequestBody(null), ensureSuccess = false).close()
            body = fetchViewer(chapter.url)
        }
        val pages = body.data?.imageUrls
            ?: throw IOException("Can't open this issue (${body.error?.code ?: "unknown error"}). Log in with the WebView button and make sure your subscription covers it.")
        return pages.mapIndexed { i, url -> Page(i, imageUrl = url) }
    }

    private suspend fun fetchViewer(id: String): ViewerResponse = client.get("$apiUrl/viewer/issues/$id", headers, Fetch.XHR, ensureSuccess = false).parseAs<ViewerResponse>()

    // Filters

    override fun getFilterList(data: JsonElement?): FilterList = FilterList(
        SortFilter(),
        BrandFilter(),
        CreatorFilter(),
        YearFromFilter(),
        YearToFilter(),
    )

    companion object {
        private const val LIMIT = 20
        private const val CONCURRENCY = 8
        private const val PREF_DEVICE_ID = "pref_device_id"
        private val ISSUE_NUMBER_REGEX = Regex("""\d+(\.\d+)?""")
    }
}
