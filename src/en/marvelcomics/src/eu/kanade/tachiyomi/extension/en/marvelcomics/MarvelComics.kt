package eu.kanade.tachiyomi.extension.en.marvelcomics

import android.webkit.CookieManager
import eu.kanade.tachiyomi.source.model.Filter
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
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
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
        if (request.url.host.startsWith("dcp-content")) return imageDiagnostics(chain)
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

    // TEMP: explain image 403s so we can tell a missing token from an expired or rejected one.
    private fun imageDiagnostics(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val response = chain.proceed(request)
        if (response.code != 403) return response
        response.close()
        val token = request.url.queryParameter("__token__")
        val exp = token?.split("~")?.firstOrNull { it.startsWith("exp=") }?.substringAfter("=")?.toLongOrNull()
        val left = exp?.let { it - System.currentTimeMillis() / 1000 }
        val keys = token?.split("~")?.joinToString(",") { it.substringBefore("=") }
        throw IOException("Image 403: token=${if (token == null) "MISSING" else "present[$keys]"} expiresIn=${left ?: "?"}s query=${request.url.encodedQuery?.length ?: 0}ch")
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

    override suspend fun getPopularMangaList(page: Int): MangasPage = browse(page, "A_TO_Z")

    override suspend fun getLatestMangaList(page: Int): MangasPage = browse(page, "NEWEST_FIRST")

    // Browse is cursor-paged (offset is ignored), so the cursor for each page is cached as pages are walked.
    private val browseCursors = HashMap<String, HashMap<Int, String>>()

    private suspend fun browse(page: Int, sort: String): MangasPage {
        val cursors = browseCursors.getOrPut(sort) { HashMap() }
        if (page == 1) cursors.clear()
        val cursorParam = cursors[page]?.let { "&cursor=$it" }.orEmpty()
        val result = client.get(
            "$apiUrl/explore/categories/series?sort=$sort&limit=$LIMIT$cursorParam",
            headers,
            Fetch.XHR,
        ).parseAs<SeriesListResponse>().data ?: throw IOException("Could not load series.")
        val hasNext = result.hasNext && result.cursor != null
        if (hasNext) cursors[page + 1] = result.cursor!!
        return MangasPage(result.series.map { it.toSManga() }, hasNext)
    }

    // Search

    override suspend fun getSearchMangaList(page: Int, query: String, filters: FilterList): MangasPage {
        val sort = filters.firstInstanceOrNull<SortFilter>()?.selected ?: SORTS[0].second
        if (query.isBlank()) return browse(page, sort)
        val result = client.get(
            "$apiUrl/explore/search/series?query=$query&sort=$sort&offset=${(page - 1) * LIMIT}&limit=$LIMIT",
            headers,
            Fetch.XHR,
        ).parseAs<SeriesListResponse>().data ?: throw IOException("Search failed.")
        // The API keeps hasNext=true past the last result, so stop on the first empty page.
        return MangasPage(result.series.map { it.toSManga() }, result.hasNext && result.series.isNotEmpty())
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
                chunk.map { item -> async { fetchIssue(item.issueId).toSChapter(item.accessState) } }.awaitAll()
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
        genre = if (viewerType != null && viewerType != "HORIZONTAL") "Long Strip" else null
        status = when (this@toSManga.status) {
            "ONGOING" -> SManga.Status.ONGOING
            "COMPLETED" -> SManga.Status.COMPLETED
            else -> SManga.Status.UNKNOWN
        }
    }

    private fun IssueDto.toSChapter(access: String?): SChapter = SChapter.create().apply {
        url = issueId.toString()
        val label = title?.takeIf { it.isNotBlank() } ?: issueNumber?.let { "#$it" } ?: "Issue #$issueId"
        // Anything but READABLE (NOT_SUBSCRIBED, UPGRADE_REQUIRED, RELEASE_GAP) can't be opened.
        name = if (access != null && access != "READABLE") "🔒 $label" else label
        // -2 marks the number unknown so the app doesn't read a chapter number from the title.
        chapterNumber = issueNumber?.let { ISSUE_NUMBER_REGEX.find(it)?.value?.toFloatOrNull() } ?: -2f
        dateUpload = dateFormat.tryParseDate(publicationDate)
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

    private suspend fun fetchViewer(id: String): ViewerResponse {
        val text = client.get("$apiUrl/viewer/issues/$id", headers, Fetch.XHR, ensureSuccess = false).body.string()
        // TEMP: report the viewer's shape when it returns pages but no usable image token.
        val data = runCatching { Json.parseToJsonElement(text).jsonObject["data"]?.jsonObject }.getOrNull()
        if (data != null) {
            val token = data["imageToken"]
            val enabled = data["imageTokenEnabled"]
            val tokenText = (token as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()
            if (enabled?.toString() != "true" || tokenText.isEmpty()) {
                throw IOException(
                    "Viewer: keys=${data.keys} imageTokenEnabled=$enabled imageToken=" +
                        (
                            if (token == null) {
                                "absent"
                            } else if (tokenText.isEmpty()) {
                                "empty/${token::class.simpleName}"
                            } else {
                                "len${tokenText.length}"
                            }
                            ),
                )
            }
        }
        return text.parseAs<ViewerResponse>()
    }

    // Filters

    override fun getFilterList(data: JsonElement?): FilterList = FilterList(SortFilter())

    private class SortFilter : Filter.Select<String>("Sort by", SORTS.map { it.first }.toTypedArray()) {
        val selected: String get() = SORTS[state].second
    }

    companion object {
        private const val LIMIT = 20
        private const val CONCURRENCY = 8
        private const val PREF_DEVICE_ID = "pref_device_id"
        private val ISSUE_NUMBER_REGEX = Regex("""\d+(\.\d+)?""")

        private val SORTS = listOf(
            "A-Z" to "A_TO_Z",
            "Z-A" to "Z_TO_A",
            "Newest" to "NEWEST_FIRST",
            "Oldest" to "OLDEST_FIRST",
        )
    }
}
