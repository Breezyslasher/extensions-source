package eu.kanade.tachiyomi.extension.en.marvelcomics

import android.webkit.CookieManager
import eu.kanade.tachiyomi.source.model.Filter
import eu.kanade.tachiyomi.source.model.FilterList
import keiyoushi.annotation.Source
import keiyoushi.network.Fetch
import keiyoushi.network.get
import keiyoushi.source.KeiSource
import keiyoushi.source.model.MangasPage
import keiyoushi.source.model.Page
import keiyoushi.source.model.SChapter
import keiyoushi.source.model.SManga
import keiyoushi.source.model.SMangaUpdate
import keiyoushi.utils.firstInstanceOrNull
import keiyoushi.utils.getPreferencesLazy
import keiyoushi.utils.parseAs
import keiyoushi.utils.runWebView
import keiyoushi.utils.tryParseDate
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonElement
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response
import java.io.IOException
import java.net.URLDecoder
import java.time.format.DateTimeFormatter
import java.util.UUID
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

@Source
abstract class MarvelComics : KeiSource() {

    private val apiUrl get() = "$baseUrl/api/v1"
    private val apiHost get() = baseUrl.toHttpUrl().host

    private val preferences by getPreferencesLazy()

    private val dateFormat = DateTimeFormatter.ISO_LOCAL_DATE

    // A stable per-install id; the server accepts any UUID and only uses it to group a device.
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
            .header("D-Comics-Device-Id", deviceId)
            .header("D-Comics-Timezone", "UTC")
            .header("Accept-Language", "en")
            .header("traceparent", traceparent())
        val cookies = sessionCookie()
        cookies.takeIf { it.isNotEmpty() }?.let { builder.header("Cookie", it) }
        // The site stores the auth token in a D-Comics-Token cookie and resends it as a header; the API reads the header.
        authToken(cookies)?.let { builder.header("D-Comics-Token", it) }
        return chain.proceed(builder.build())
    }

    private fun traceparent(): String = "00-${randomHex(32)}-${randomHex(16)}-01"

    private fun randomHex(length: Int): String = (1..length).joinToString("") { "0123456789abcdef".random().toString() }

    private fun sessionCookie(): String = try {
        CookieManager.getInstance().getCookie(baseUrl).orEmpty()
    } catch (_: Exception) {
        ""
    }

    // The site stores the login JWT in a "d-comics-auth-token" cookie and resends it as the
    // D-Comics-Token header. Match that name first, then fall back to any JWT-shaped cookie value.
    private fun authToken(cookies: String): String? {
        val pairs = cookies.split(";")
            .mapNotNull { it.trim().split("=", limit = 2).takeIf { p -> p.size == 2 } }
            .map { (k, v) -> k to URLDecoder.decode(v, "UTF-8") }
        return pairs.firstOrNull { it.first.equals("d-comics-auth-token", ignoreCase = true) }?.second
            ?: pairs.map { it.second }.firstOrNull { JWT_REGEX.matches(it) }
    }

    // Popular (alphabetical catalog) & Latest (newest first)

    override suspend fun getPopularMangaList(page: Int): MangasPage = diagnostics()

    // TEMP diagnostic: the Popular tab reports what the extension can actually see of the login,
    // both from the shared cookie store and from the live logged-in page via a headless WebView.
    private suspend fun diagnostics(): MangasPage {
        fun entry(line: String) = SManga.create().apply {
            url = "/diag"
            title = line
        }
        val lines = ArrayList<String>()

        val native = try {
            CookieManager.getInstance().getCookie(baseUrl).orEmpty()
        } catch (e: Exception) {
            "ERR ${e.message}"
        }
        val nativeNames = native.split(";").mapNotNull { it.trim().substringBefore("=").ifBlank { null } }
        lines += "NATIVE cookies (${nativeNames.size}): ${nativeNames.joinToString(", ").ifBlank { "none" }}"
        lines += "NATIVE D-Comics-Token cookie: ${if (nativeNames.any { it.equals("D-Comics-Token", true) }) "YES" else "no"}"
        lines += "NATIVE d-comics-auth-token cookie: ${if (nativeNames.any { it.equals("d-comics-auth-token", true) }) "YES" else "no"}"
        lines += "NATIVE any JWT-shaped cookie: ${if (native.split(";").any { JWT_REGEX.containsMatchIn(it) }) "YES" else "no"}"

        val js = """
            (function(){
              function jwt(v){return /eyJ[\w-]+\.[\w-]+\.[\w-]+/.test(v||'')}
              var ck=document.cookie.split(';').map(function(c){return c.trim().split('=')[0]}).filter(Boolean);
              var ss=[],ls=[];
              try{for(var i=0;i<sessionStorage.length;i++){var k=sessionStorage.key(i);ss.push(k+(jwt(sessionStorage.getItem(k))?'*JWT':''))}}catch(e){}
              try{for(var j=0;j<localStorage.length;j++){var m=localStorage.key(j);ls.push(m+(jwt(localStorage.getItem(m))?'*JWT':''))}}catch(e){}
              var tok=document.cookie.match(/D-Comics-Token=([^;]*)/);
              return 'URL='+location.href+'///CKTOKEN='+(tok?'YES':'no')+'///COOKIES='+ck.join(', ')+'///SESSION='+ss.join(', ')+'///LOCAL='+ls.join(', ');
            })()
        """.trimIndent()

        val live = try {
            runWebView<String>(timeout = 28.seconds) {
                javaScriptEnabled = true
                domStorageEnabled = true
                blockImages = true
                loadUrl(baseUrl)
                var tries = 0
                var last = "null"
                poll(1500.milliseconds) {
                    evaluateJs(js) { r ->
                        if (r != null && r != "null") last = r
                        if ((r?.contains("CKTOKEN=YES") == true) || (r?.contains("*JWT") == true) || ++tries >= 8) {
                            resolve(last)
                        }
                    }
                }
            }
        } catch (e: Exception) {
            "WEBVIEW ERR: ${e.message}"
        }
        val decoded = live.removeSurrounding("\"").replace("\\/", "/").replace("\\\"", "\"").replace("\\\\", "\\")
        decoded.split("///").forEach { lines += "LIVE $it" }

        return MangasPage(lines.map(::entry), false)
    }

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

    private fun isLoggedIn(): Boolean = authToken(sessionCookie()) != null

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
        val response = client.get("$apiUrl/viewer/issues/${chapter.url}", headers, Fetch.XHR, ensureSuccess = false)
        val body = response.parseAs<ViewerResponse>()
        val pages = body.data?.pages?.map { it.imageUrl }
            ?: throw IOException("This issue isn't readable on your account. Log in with the WebView button and make sure your subscription covers it.")
        return pages.mapIndexed { i, url -> Page(i, imageUrl = url) }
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
        private val JWT_REGEX = Regex("""eyJ[\w-]+\.[\w-]+\.[\w-]+""")

        private val SORTS = listOf(
            "A-Z" to "A_TO_Z",
            "Z-A" to "Z_TO_A",
            "Newest" to "NEWEST_FIRST",
            "Oldest" to "OLDEST_FIRST",
        )
    }
}
