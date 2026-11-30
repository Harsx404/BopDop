package com.dopdop.bopdop.data.ytm

import com.dopdop.bopdop.data.account.AccountStore
import com.dopdop.bopdop.data.account.YtAccount
import com.dopdop.bopdop.data.model.ArtistPage
import com.dopdop.bopdop.data.model.Card
import com.dopdop.bopdop.data.model.CardKind
import com.dopdop.bopdop.data.model.Collection
import com.dopdop.bopdop.data.model.Episode
import com.dopdop.bopdop.data.model.PodcastShow
import com.dopdop.bopdop.data.model.isPodcast
import com.dopdop.bopdop.data.model.SearchResults
import com.dopdop.bopdop.data.model.Shelf
import com.dopdop.bopdop.data.model.ShelfStyle
import com.dopdop.bopdop.data.model.Track
import com.dopdop.bopdop.data.model.Source
import com.dopdop.bopdop.data.model.MusicVideoMatch
import com.dopdop.bopdop.data.model.VideoSegment
import com.dopdop.bopdop.data.model.musicVideoMatchScore
import com.dopdop.bopdop.data.model.pickMusicVideo
import com.dopdop.bopdop.data.net.Http
import com.dopdop.bopdop.data.net.TtlCache
import kotlinx.coroutines.async
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * YouTube Music InnerTube client (WEB_REMIX identity; anonymous, or signed in
 * through [AccountStore]) — port of the
 * DopDop desktop src/lib/ytmusic.mjs catalogue code. Responses are walked
 * generically because YouTube reshuffles wrapper renderers often, the
 * list-item / two-row-item renderers rarely.
 */
object YtMusic {
    private const val API = "https://music.youtube.com/youtubei/v1/"
    const val WEB_REMIX_VERSION = "1.20260213.01.00"
    const val WEB_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:140.0) Gecko/20100101 Firefox/140.0"
    private const val FILTER_SONGS = "EgWKAQIIAWoKEAkQBRAKEAMQBA%3D%3D"
    private const val FILTER_PODCASTS = "EgWKAQJQAWoOEBEQAxAQEAQQChAVEAk%3D"

    val gl: String = Locale.getDefault().country.takeIf { it.length == 2 } ?: "IN"
    val hl: String = "en"

    @Volatile var visitorData: String? = null
        private set

    /** ~12 MB of response text at most (2 bytes a char). */
    private val cache = com.dopdop.bopdop.data.net.TextCache(10 * 60_000L, 6_000_000L)

    suspend fun post(endpoint: String, body: JSONObject, cacheable: Boolean = true): JSONObject {
        val auth = AccountStore.authHeaders()
        val key = "${auth.isNotEmpty()}|$endpoint|$body"
        if (cacheable) cache.get(key)?.let { return JSONObject(it) }
        body.put("context", JSONObject().put("client", JSONObject()
            .put("hl", hl).put("gl", gl)
            .put("clientName", "WEB_REMIX").put("clientVersion", WEB_REMIX_VERSION)
            .apply { visitorData?.let { put("visitorData", it) } }))
        val text = Http.postText("$API$endpoint?prettyPrint=false", body, buildMap {
            put("User-Agent", WEB_UA)
            put("X-YouTube-Client-Name", "67")
            put("X-YouTube-Client-Version", WEB_REMIX_VERSION)
            put("Origin", "https://music.youtube.com")
            put("Referer", "https://music.youtube.com/")
            visitorData?.let { put("X-Goog-Visitor-Id", it) }
            putAll(auth)
        })
        val res = JSONObject(text)
        res.optJSONObject("responseContext")?.optString("visitorData")?.takeIf { it.isNotEmpty() }?.let { visitorData = it }
        if (cacheable) cache.put(key, text)
        return res
    }

    /** Drop memoised responses — after signing in or out the same request means something else. */
    fun clearCache() = cache.clear()

    // --- generic walking ----------------------------------------------------------------

    private fun walk(n: Any?, out: MutableList<JSONObject> = mutableListOf()): MutableList<JSONObject> {
        when (n) {
            is JSONArray -> for (i in 0 until n.length()) walk(n.opt(i), out)
            is JSONObject -> { out.add(n); n.keys().forEach { walk(n.opt(it), out) } }
        }
        return out
    }

    /** Visit every renderer of the given keys; matches aren't descended into. */
    private fun <T> collect(root: Any?, handlers: Map<String, (JSONObject) -> T?>): List<T> {
        val out = mutableListOf<T>()
        fun visit(n: Any?) {
            when (n) {
                is JSONArray -> for (i in 0 until n.length()) visit(n.opt(i))
                is JSONObject -> {
                    for ((key, fn) in handlers) {
                        val r = n.optJSONObject(key)
                        if (r != null) { fn(r)?.let(out::add); return }
                    }
                    n.keys().forEach { visit(n.opt(it)) }
                }
            }
        }
        visit(root)
        return out
    }

    private fun text(o: JSONObject?): String {
        val runs = o?.optJSONArray("runs") ?: return o?.optString("simpleText").orEmpty()
        return (0 until runs.length()).joinToString("") { runs.optJSONObject(it)?.optString("text").orEmpty() }
    }

    private fun runs(o: JSONObject?): List<JSONObject> {
        val r = o?.optJSONArray("runs") ?: return emptyList()
        return (0 until r.length()).mapNotNull { r.optJSONObject(it) }
    }

    private fun secs(s: String) = s.split(":").fold(0) { a, v -> a * 60 + (v.trim().toIntOrNull() ?: 0) }

    fun bigThumb(thumbs: JSONArray?, size: Int = 544): String {
        if (thumbs == null || thumbs.length() == 0) return ""
        val u = thumbs.optJSONObject(thumbs.length() - 1)?.optString("url").orEmpty()
        return resize(u, size)
    }

    /** googleusercontent / ytimg artwork at the requested square size. */
    fun resize(u: String, size: Int): String = when {
        u.contains("googleusercontent.com") || u.contains("ggpht.com") ->
            u.replace(Regex("=w\\d+-h\\d+[^=]*$"), "=w$size-h$size-l90-rj").replace(Regex("=s\\d+[^=]*$"), "=s$size")
        // hqdefault exists for every video; maxresdefault only for HD uploads, so it is asked for
        // only where the picture is big, and Artwork falls back to hqdefault when it is missing.
        u.contains("i.ytimg.com") -> u.replace(Regex("/(default|mqdefault|hqdefault|sddefault|maxresdefault)\\.jpg"), if (size > 480) "/maxresdefault.jpg" else "/hqdefault.jpg")
        else -> u
    }

    private fun pageType(be: JSONObject?) = be?.optJSONObject("browseEndpointContextSupportedConfigs")
        ?.optJSONObject("browseEndpointContextMusicConfig")?.optString("pageType").orEmpty()

    private data class Byline(val artist: String, val artistId: String?, val album: String, val albumId: String?, val duration: Int)

    /** Split "Artist • Album • 4:22" runs into parts. */
    private fun byline(rs: List<JSONObject>): Byline {
        val artists = mutableListOf<String>(); val artistIds = mutableListOf<String>()
        var album = ""; var albumId: String? = null; var duration = 0
        for (r in rs) {
            val be = r.optJSONObject("navigationEndpoint")?.optJSONObject("browseEndpoint")
            when (pageType(be)) {
                "MUSIC_PAGE_TYPE_ARTIST", "MUSIC_PAGE_TYPE_USER_CHANNEL" -> { artists += r.optString("text"); artistIds += be!!.optString("browseId") }
                "MUSIC_PAGE_TYPE_ALBUM" -> { album = r.optString("text"); albumId = be!!.optString("browseId") }
                else -> if (Regex("^\\d+:\\d{2}(:\\d{2})?$").matches(r.optString("text"))) duration = secs(r.optString("text"))
            }
        }
        if (artists.isEmpty()) {
            val first = rs.firstOrNull()?.optString("text")
            if (!first.isNullOrBlank() && first != " • " && !Regex("^\\d+:\\d{2}$").matches(first) && first !in setOf("Song", "Video", "Album", "Single", "EP", "Playlist", "Artist"))
                artists += first
            else if (first in setOf("Song", "Video") && rs.size > 2) artists += rs[2].optString("text")
        }
        return Byline(artists.joinToString(", "), artistIds.firstOrNull()?.let { "yt:$it" }, album, albumId?.let { "yt:$it" }, duration)
    }

    private fun track(videoId: String, title: String, b: Byline, thumb: String, explicit: Boolean = false) = Track(
        id = "yt:$videoId", title = title, artist = b.artist, artistId = b.artistId,
        album = b.album, albumId = b.albumId, durationSec = b.duration, artwork = thumb, explicit = explicit,
    )

    private val PAGE_KIND = mapOf(
        "MUSIC_PAGE_TYPE_PLAYLIST" to CardKind.PLAYLIST,
        "MUSIC_PAGE_TYPE_ALBUM" to CardKind.ALBUM,
        "MUSIC_PAGE_TYPE_AUDIOBOOK" to CardKind.ALBUM,
        "MUSIC_PAGE_TYPE_ARTIST" to CardKind.ARTIST,
        "MUSIC_PAGE_TYPE_LIBRARY_ARTIST" to CardKind.ARTIST,
        "MUSIC_PAGE_TYPE_USER_CHANNEL" to CardKind.ARTIST,
        // A podcast show: a playlist-like card whose id keeps its MPSP page prefix (see Card.isPodcast).
        "MUSIC_PAGE_TYPE_PODCAST_SHOW_DETAIL_PAGE" to CardKind.PLAYLIST,
    )

    private fun browseCard(be: JSONObject?, title: String, subtitle: String, thumbs: JSONArray?): Card? {
        val kind = PAGE_KIND[pageType(be)] ?: return null
        if (title.isBlank()) return null
        val bid = be!!.optString("browseId")
        val id = if (kind == CardKind.PLAYLIST) bid.removePrefix("VL") else bid
        return Card("yt:$id", kind, title, subtitle, bigThumb(thumbs))
    }

    /**
     * A mix ("My Supermix", "My Mix 1", Discover, New release mix…): a card that starts a play queue
     * (a watch playlist) instead of opening a page. Kept as a playlist card; [collection] loads it.
     */
    private fun mixCard(nav: JSONObject?, title: String, subtitle: String, thumbs: JSONArray?): Card? {
        val pid = nav?.optJSONObject("watchPlaylistEndpoint")?.optString("playlistId")?.ifEmpty { null } ?: return null
        if (title.isBlank()) return null
        return Card("yt:$pid", CardKind.PLAYLIST, title, subtitle, bigThumb(thumbs))
    }

    /** A YouTube Music mix or radio (RD…), played as a queue rather than browsed as a playlist page. */
    fun isMix(playlistId: String) = playlistId.startsWith("RD") && !playlistId.startsWith("RDCLAK")

    private fun isExplicit(r: JSONObject) = r.optJSONArray("badges")?.toString()?.contains("MUSIC_EXPLICIT_BADGE") == true

    private sealed interface Item { data class T(val t: Track) : Item; data class C(val c: Card) : Item }

    private fun listItem(r: JSONObject): Item? {
        val flex = r.optJSONArray("flexColumns")
        val cols = (0 until (flex?.length() ?: 0)).map {
            flex!!.optJSONObject(it)?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")?.optJSONObject("text")
        }
        val thumbs = r.optJSONObject("thumbnail")?.optJSONObject("musicThumbnailRenderer")?.optJSONObject("thumbnail")?.optJSONArray("thumbnails")
        val videoId = r.optJSONObject("playlistItemData")?.optString("videoId")?.ifEmpty { null }
            ?: runs(cols.getOrNull(0)).firstOrNull()?.optJSONObject("navigationEndpoint")?.optJSONObject("watchEndpoint")?.optString("videoId")?.ifEmpty { null }
            ?: r.optJSONObject("overlay")?.optJSONObject("musicItemThumbnailOverlayRenderer")?.optJSONObject("content")
                ?.optJSONObject("musicPlayButtonRenderer")?.optJSONObject("playNavigationEndpoint")?.optJSONObject("watchEndpoint")?.optString("videoId")?.ifEmpty { null }
        if (videoId == null) {
            mixCard(r.optJSONObject("navigationEndpoint"), text(cols.getOrNull(0)), text(cols.getOrNull(1)), thumbs)?.let { return Item.C(it) }
            val be = r.optJSONObject("navigationEndpoint")?.optJSONObject("browseEndpoint") ?: return null
            return browseCard(be, text(cols.getOrNull(0)), text(cols.getOrNull(1)), thumbs)?.let { Item.C(it) }
        }
        if (r.optString("musicItemRendererDisplayPolicy") == "MUSIC_ITEM_RENDERER_DISPLAY_POLICY_GREY_OUT") return null
        var b = byline(runs(cols.getOrNull(1)))
        if (b.album.isEmpty() && cols.getOrNull(2) != null && text(cols[2]).isNotEmpty() && !Regex("^[\\d.,]+[KMB]? (plays|views)$").matches(text(cols[2])))
            b = b.copy(album = text(cols[2]))
        if (b.duration == 0) {
            val fixed = r.optJSONArray("fixedColumns")?.optJSONObject(0)?.optJSONObject("musicResponsiveListItemFixedColumnRenderer")?.optJSONObject("text")
            b = b.copy(duration = secs(text(fixed)))
        }
        return Item.T(track(videoId, text(cols.getOrNull(0)), b, bigThumb(thumbs), isExplicit(r)))
    }

    private fun twoRowItem(r: JSONObject): Item? {
        val thumbs = r.optJSONObject("thumbnailRenderer")?.optJSONObject("musicThumbnailRenderer")?.optJSONObject("thumbnail")?.optJSONArray("thumbnails")
        val vid = r.optJSONObject("navigationEndpoint")?.optJSONObject("watchEndpoint")?.optString("videoId")?.ifEmpty { null }
        if (vid != null) return Item.T(track(vid, text(r.optJSONObject("title")), byline(runs(r.optJSONObject("subtitle"))), bigThumb(thumbs), isExplicit(r)))
        mixCard(r.optJSONObject("navigationEndpoint"), text(r.optJSONObject("title")), text(r.optJSONObject("subtitle")), thumbs)?.let { return Item.C(it) }
        return browseCard(r.optJSONObject("navigationEndpoint")?.optJSONObject("browseEndpoint"), text(r.optJSONObject("title")), text(r.optJSONObject("subtitle")), thumbs)?.let { Item.C(it) }
    }

    /** "1 hr 14 min", "37 min", "45 sec" → seconds. */
    private fun spokenSecs(s: String): Int {
        var total = 0
        Regex("(\\d+)\\s*(hr|hour|min|sec)").findAll(s).forEach { m ->
            val n = m.groupValues[1].toInt()
            total += when (m.groupValues[2]) { "hr", "hour" -> n * 3600; "min" -> n * 60; else -> n }
        }
        return total
    }

    /**
     * A podcast episode row (musicMultiRowListItemRenderer) as a track whose album is its show.
     * [show] is the show page's (id, title, author) when the row itself doesn't name it.
     */
    private fun episode(r: JSONObject, show: Triple<String, String, String>? = null): Episode? {
        val vid = r.optJSONObject("onTap")?.optJSONObject("watchEndpoint")?.optString("videoId")?.ifEmpty { null }
            ?: walk(r.optJSONObject("overlay")).firstNotNullOfOrNull { it.optJSONObject("watchEndpoint")?.optString("videoId")?.ifEmpty { null } }
            ?: return null
        val title = text(r.optJSONObject("title")).ifBlank { return null }
        val showRun = runs(r.optJSONObject("secondTitle")).firstOrNull()
        val showId = showRun?.optJSONObject("navigationEndpoint")?.optJSONObject("browseEndpoint")?.optString("browseId")?.ifEmpty { null } ?: show?.first
        val showTitle = showRun?.optString("text")?.ifBlank { null } ?: show?.second.orEmpty()
        val progress = r.optJSONObject("playbackProgress")?.optJSONObject("musicPlaybackProgressRenderer")
        val duration = spokenSecs(text(progress?.optJSONObject("durationText")))
        // "31K views • 2h ago": the last part is when it came out.
        val date = runs(r.optJSONObject("subtitle")).map { it.optString("text").trim() }.lastOrNull { it.isNotEmpty() && it != "•" }.orEmpty()
        val thumbs = r.optJSONObject("thumbnail")?.optJSONObject("musicThumbnailRenderer")?.optJSONObject("thumbnail")?.optJSONArray("thumbnails")
        val t = Track(
            id = "yt:$vid", title = title, artist = show?.third?.ifBlank { null } ?: showTitle,
            album = showTitle, albumId = showId?.let { "yt:$it" }, durationSec = duration, artwork = bigThumb(thumbs, 800),
        )
        return Episode(t, date, text(r.optJSONObject("description")).trim())
    }

    private val itemHandlers: Map<String, (JSONObject) -> Item?> = mapOf(
        "musicResponsiveListItemRenderer" to ::listItem,
        "musicTwoRowItemRenderer" to ::twoRowItem,
        "musicMultiRowListItemRenderer" to { r -> episode(r)?.let { Item.T(it.track) } },
    )

    private fun items(root: Any?) = collect(root, itemHandlers)
    private fun List<Item>.tracks() = filterIsInstance<Item.T>().map { it.t }
    private fun List<Item>.cards() = filterIsInstance<Item.C>().map { it.c }

    private fun contToken(d: JSONObject): String? {
        for (n in walk(d)) {
            n.optJSONObject("nextContinuationData")?.optString("continuation")?.takeIf { it.isNotEmpty() }?.let { return it }
            n.optJSONObject("continuationCommand")?.optString("token")?.takeIf { it.isNotEmpty() }?.let { return it }
        }
        return null
    }

    private suspend fun pageAll(first: JSONObject, pages: Int): List<Item> {
        var d = first
        val all = items(d).toMutableList()
        for (i in 1 until pages) {
            val t = contToken(d) ?: break
            d = post("browse", JSONObject().put("continuation", t))
            val more = items(d)
            if (more.isEmpty()) break
            all += more
        }
        return all
    }

    private suspend fun browse(id: String) = post("browse", JSONObject().put("browseId", id))

    // --- public API -----------------------------------------------------------------------

    suspend fun searchSongs(q: String): List<Track> {
        val d = post("search", JSONObject().put("query", q).put("params", java.net.URLDecoder.decode(FILTER_SONGS, "UTF-8")))
        return items(d).tracks()
    }

    /** Prefer YouTube Music's explicit Song/Video counterpart, then a checked video search. */
    /**
     * The official video for a song. YouTube Music's own song/video counterpart wins, with its
     * timing map so the switch lands on the same bar; otherwise only an official music video
     * (never a lyric card or fan upload) whose cut runs closest to the song.
     */
    suspend fun musicVideoFor(song: Track): MusicVideoMatch? {
        fun videoType(renderer: JSONObject) = renderer.optJSONObject("navigationEndpoint")?.optJSONObject("watchEndpoint")
            ?.optJSONObject("watchEndpointMusicSupportedConfigs")?.optJSONObject("watchEndpointMusicConfig")?.optString("musicVideoType")
        if (song.source == Source.YTM) {
            val next = try {
                post("next", JSONObject().put("videoId", song.rawId).put("isAudioOnly", true)
                    .put("enablePersistentPlaylistPanel", true))
            } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
            for (node in walk(next)) {
                val wrapper = node.optJSONObject("playlistPanelVideoWrapperRenderer")
                val primary = wrapper?.optJSONObject("primaryRenderer")?.optJSONObject("playlistPanelVideoRenderer")
                if (primary?.optString("videoId") == song.rawId) {
                    if (videoType(primary) == "MUSIC_VIDEO_TYPE_OMV") return MusicVideoMatch(song.rawId, durationSec = song.durationSec)
                    val counterpartNode = wrapper.optJSONArray("counterpart")?.optJSONObject(0)
                    val counterpart = counterpartNode?.optJSONObject("counterpartRenderer")?.optJSONObject("playlistPanelVideoRenderer")
                    if (counterpart != null && videoType(counterpart) != "MUSIC_VIDEO_TYPE_ATV") {
                        counterpart.optString("videoId").takeIf { it.isNotBlank() }?.let {
                            return MusicVideoMatch(it, segments(counterpartNode.optJSONObject("segmentMap")), secs(text(counterpart.optJSONObject("lengthText"))))
                        }
                    }
                }
                val current = node.optJSONObject("playlistPanelVideoRenderer") ?: continue
                if (current.optString("videoId") == song.rawId &&
                    videoType(current) == "MUSIC_VIDEO_TYPE_OMV") return MusicVideoMatch(song.rawId, durationSec = song.durationSec)
            }
        }
        val artist = song.artist.split(',', '&').first().trim()
        val types = HashMap<String, String>()
        val candidates = mutableListOf<Track>()
        // Videos tab, the mixed results (where the official video often tops a crowded tab), then a
        // "video song" search for films whose video is uploaded by the label rather than the artist.
        val searches = listOf("${song.title} $artist" to "EgWKAQIQAWoMEA4QChADEAQQCRAF", "${song.title} $artist" to null, "${song.title} $artist video song" to "EgWKAQIQAWoMEA4QChADEAQQCRAF")
        for ((i, search) in searches.withIndex()) {
            val (query, params) = search
            // The extra search is only worth it when no official video turned up.
            if (i == 2 && types.values.any { it == "MUSIC_VIDEO_TYPE_OMV" }) break
            val results = try {
                post("search", JSONObject().put("query", query).apply { params?.let { put("params", it) } })
            } catch (e: CancellationException) { throw e } catch (_: Exception) { continue }
            for (node in walk(results)) {
                val r = node.optJSONObject("musicResponsiveListItemRenderer") ?: continue
                val type = walk(r).firstNotNullOfOrNull { it.optJSONObject("watchEndpointMusicConfig")?.optString("musicVideoType")?.ifEmpty { null } }
                val id = r.optJSONObject("playlistItemData")?.optString("videoId")?.ifEmpty { null }
                if (type != null && id != null) types.putIfAbsent(id, type)
            }
            candidates += items(results).tracks()
        }
        return pickMusicVideo(song, candidates.distinctBy { it.rawId }, types)?.let { MusicVideoMatch(it.rawId, durationSec = it.durationSec) }
    }

    private fun segments(map: JSONObject?): List<VideoSegment> {
        val list = map?.optJSONArray("segment") ?: return emptyList()
        return (0 until list.length()).mapNotNull { i ->
            val s = list.optJSONObject(i) ?: return@mapNotNull null
            fun ms(key: String) = s.optString(key).toLongOrNull()
            VideoSegment(
                songStartMs = ms("primaryVideoStartTimeMilliseconds") ?: return@mapNotNull null,
                videoStartMs = ms("counterpartVideoStartTimeMilliseconds") ?: return@mapNotNull null,
                durationMs = ms("durationMilliseconds")?.takeIf { it > 0 } ?: return@mapNotNull null,
            )
        }.sortedBy { it.songStartMs }
    }

    suspend fun search(q: String): SearchResults = coroutineScope {
        val songs = async { runCatching { searchSongs(q) }.getOrDefault(emptyList()) }
        val all = async {
            runCatching {
                val d = post("search", JSONObject().put("query", q))
                // Top-result card (artist / album) sits in a musicCardShelfRenderer.
                val top = collect(d, mapOf("musicCardShelfRenderer" to { r: JSONObject ->
                    val t = runs(r.optJSONObject("title")).firstOrNull()
                    browseCard(t?.optJSONObject("navigationEndpoint")?.optJSONObject("browseEndpoint"), t?.optString("text").orEmpty(), text(r.optJSONObject("subtitle")),
                        r.optJSONObject("thumbnail")?.optJSONObject("musicThumbnailRenderer")?.optJSONObject("thumbnail")?.optJSONArray("thumbnails"))
                }))
                top + items(d).cards()
            }.getOrDefault(emptyList())
        }
        val podcasts = async { runCatching { searchPodcasts(q) }.getOrDefault(emptyList()) }
        val cards = all.await().distinctBy { it.id }
        SearchResults(
            tracks = songs.await(),
            albums = cards.filter { it.kind == CardKind.ALBUM },
            artists = cards.filter { it.kind == CardKind.ARTIST },
            playlists = cards.filter { it.kind == CardKind.PLAYLIST && !it.isPodcast },
            // Shows from the general results first (a top match), then the podcast search's own.
            podcasts = (cards.filter { it.isPodcast } + podcasts.await()).distinctBy { it.id },
        )
    }

    suspend fun suggestions(q: String): List<String> {
        val d = post("music/get_search_suggestions", JSONObject().put("input", q))
        return collect(d, mapOf("searchSuggestionRenderer" to { r: JSONObject -> text(r.optJSONObject("suggestion")) }))
            .filter { it.isNotBlank() }.distinct().take(8)
    }

    private fun musicVideoType(r: JSONObject?) = r?.optJSONObject("navigationEndpoint")?.optJSONObject("watchEndpoint")
        ?.optJSONObject("watchEndpointMusicSupportedConfigs")?.optJSONObject("watchEndpointMusicConfig")?.optString("musicVideoType").orEmpty()

    /**
     * Each entry of an up-next panel as one song. YouTube lists a song together with its music
     * video (a wrapper with a "counterpart"); the song version (ATV) is the one that's kept, so radio
     * never plays a video's soundtrack with its intro and skits.
     */
    private fun panelSongs(d: JSONObject): List<JSONObject> {
        val out = ArrayList<JSONObject>()
        val inWrapper = HashSet<String>()
        for (n in walk(d)) {
            val w = n.optJSONObject("playlistPanelVideoWrapperRenderer") ?: continue
            val primary = w.optJSONObject("primaryRenderer")?.optJSONObject("playlistPanelVideoRenderer")
            val counter = w.optJSONArray("counterpart")?.optJSONObject(0)?.optJSONObject("counterpartRenderer")?.optJSONObject("playlistPanelVideoRenderer")
            listOfNotNull(primary, counter).forEach { inWrapper += it.optString("videoId") }
            (listOfNotNull(primary, counter).firstOrNull { musicVideoType(it) == "MUSIC_VIDEO_TYPE_ATV" } ?: primary)?.let(out::add)
        }
        for (n in walk(d)) {
            val r = n.optJSONObject("playlistPanelVideoRenderer") ?: continue
            if (r.optString("videoId") !in inWrapper) out += r
        }
        return out.distinctBy { it.optString("videoId") }
    }

    /**
     * YouTube Music's radio for a video, as its "Start radio" plays it: songs only (see [panelSongs]),
     * [pages] pages deep (about fifty songs each).
     */
    suspend fun next(videoId: String, pages: Int = 2): List<Track> =
        watchQueue(JSONObject().put("videoId", videoId).put("playlistId", "RDAMVM$videoId"), pages).filter { it.rawId != videoId }

    /** The songs of a mix or radio playlist ([isMix]), as YouTube Music would queue them. */
    suspend fun watchPlaylist(playlistId: String, pages: Int = 2): List<Track> = watchQueue(JSONObject().put("playlistId", playlistId), pages)

    private suspend fun watchQueue(body: JSONObject, pages: Int): List<Track> {
        var d = post("next", body.put("isAudioOnly", true))
        val out = ArrayList<Track>()
        for (page in 0 until pages) {
            out += panelSongs(d).mapNotNull { r ->
                val vid = r.optString("videoId").ifEmpty { return@mapNotNull null }
                var b = byline(runs(r.optJSONObject("longBylineText")))
                if (b.duration == 0) b = b.copy(duration = secs(text(r.optJSONObject("lengthText"))))
                track(vid, text(r.optJSONObject("title")), b, bigThumb(r.optJSONObject("thumbnail")?.optJSONArray("thumbnails")))
            }
            if (page == pages - 1) break
            val token = walk(d).firstNotNullOfOrNull { n ->
                (n.optJSONObject("nextRadioContinuationData") ?: n.optJSONObject("nextContinuationData"))?.optString("continuation")?.ifEmpty { null }
            } ?: break
            d = runCatching { post("next", JSONObject().put("continuation", token).put("isAudioOnly", true)) }.getOrNull() ?: break
        }
        return out.distinctBy { it.id }
    }

    private val songVersions = com.dopdop.bopdop.data.net.TtlCache<String, String>(24 * 3600_000L, 400)

    /**
     * The song (audio track) to play for [videoId]: itself when it is a song, its song counterpart
     * when it is a music video that has one. Null when YouTube can't say; the caller then plays as is.
     */
    suspend fun songVersionOf(videoId: String): String? {
        songVersions.get(videoId)?.let { return it }
        val d = post("next", JSONObject().put("videoId", videoId).put("isAudioOnly", true).put("enablePersistentPlaylistPanel", true))
        var found: String? = null
        for (n in walk(d)) {
            val w = n.optJSONObject("playlistPanelVideoWrapperRenderer") ?: continue
            val primary = w.optJSONObject("primaryRenderer")?.optJSONObject("playlistPanelVideoRenderer") ?: continue
            val counter = w.optJSONArray("counterpart")?.optJSONObject(0)?.optJSONObject("counterpartRenderer")?.optJSONObject("playlistPanelVideoRenderer")
            val pair = listOfNotNull(primary, counter)
            if (pair.none { it.optString("videoId") == videoId }) continue
            found = pair.firstOrNull { musicVideoType(it) == "MUSIC_VIDEO_TYPE_ATV" }?.optString("videoId")?.ifBlank { null } ?: videoId
            break
        }
        val result = found ?: videoId
        songVersions.put(videoId, result)
        return result
    }

    /** Plain lyrics from YouTube Music's "Lyrics" tab (LyricFind / Musixmatch text). */
    private suspend fun lyricsBrowseId(videoId: String): String? {
        val d = post("next", JSONObject().put("videoId", videoId).put("isAudioOnly", true))
        return walk(d).firstNotNullOfOrNull { n ->
            n.optJSONObject("browseEndpoint")?.takeIf { pageType(it) == "MUSIC_PAGE_TYPE_TRACK_LYRICS" }?.optString("browseId")
        }
    }

    /**
     * Time-synced lyrics (LyricFind) as the YouTube Music Android app gets them: the same
     * lyrics tab, asked for as ANDROID_MUSIC, answers with a timedLyricsModel. Returns
     * (startMs, endMs, line) — timed to the YouTube recording.
     */
    suspend fun timedLyrics(videoId: String): List<Triple<Long, Long, String>>? {
        val bid = lyricsBrowseId(videoId) ?: return null
        val ver = "7.27.52"
        val body = JSONObject().put("browseId", bid).put("context", JSONObject().put("client", JSONObject()
            .put("hl", hl).put("gl", gl).put("clientName", "ANDROID_MUSIC").put("clientVersion", ver)
            .put("androidSdkVersion", 34).put("osName", "Android").put("osVersion", "14")
            .apply { visitorData?.let { put("visitorData", it) } }))
        val res = Http.postJson("${API}browse?prettyPrint=false", body, mapOf(
            "User-Agent" to "com.google.android.apps.youtube.music/$ver (Linux; U; Android 14) gzip",
            "X-YouTube-Client-Name" to "21", "X-YouTube-Client-Version" to ver,
        ))
        // …elementRenderer…timedLyricsModel.lyricsData.timedLyricsData[] — find the array wherever YouTube nests it.
        val data = walk(res).firstNotNullOfOrNull { it.optJSONArray("timedLyricsData") } ?: return null
        return (0 until data.length()).mapNotNull { i ->
            val o = data.optJSONObject(i) ?: return@mapNotNull null
            val cue = o.optJSONObject("cueRange") ?: return@mapNotNull null
            Triple(cue.optString("startTimeMilliseconds").toLongOrNull() ?: return@mapNotNull null,
                cue.optString("endTimeMilliseconds").toLongOrNull() ?: 0L, o.optString("lyricLine"))
        }.takeIf { it.size >= 3 }
    }

    suspend fun lyrics(videoId: String): String? {
        val bid = lyricsBrowseId(videoId) ?: return null
        val b = browse(bid)
        return collect(b, mapOf("musicDescriptionShelfRenderer" to { r: JSONObject -> text(r.optJSONObject("description")) }))
            .firstOrNull { it.isNotBlank() }?.replace("\r\n", "\n")?.replace('\r', '\n')
    }

    suspend fun collection(kind: CardKind, id: String): Collection {
        if (kind == CardKind.PLAYLIST && isMix(id)) {
            val tracks = watchPlaylist(id)
            return Collection(id = "yt:$id", kind = kind, title = "Mix", subtitle = "YouTube Music",
                artwork = tracks.firstOrNull()?.artwork?.let { resize(it, 1000) }.orEmpty(), tracks = tracks)
        }
        val d = browse(if (kind == CardKind.ALBUM) id else "VL$id")
        val hdr = walk(d).firstNotNullOfOrNull { it.optJSONObject("musicResponsiveHeaderRenderer") ?: it.optJSONObject("musicDetailHeaderRenderer") }
        val thumbs = hdr?.let { h -> walk(h.opt("thumbnail") ?: h).firstOrNull { it.has("thumbnails") }?.optJSONArray("thumbnails") }
        val image = bigThumb(thumbs, 1000)
        val title = text(hdr?.optJSONObject("title"))
        val sub = byline(runs(hdr?.optJSONObject("straplineTextOne")).ifEmpty { runs(hdr?.optJSONObject("subtitle")) })
        val year = runs(hdr?.optJSONObject("subtitle")).map { it.optString("text") }.firstOrNull { Regex("^\\d{4}$").matches(it) }.orEmpty()
        val tracks = pageAll(d, 10).tracks().map {
            if (kind == CardKind.ALBUM) it.copy(artwork = it.artwork.ifEmpty { resize(image, 544) }, artist = it.artist.ifEmpty { sub.artist }, artistId = it.artistId ?: sub.artistId, album = title.ifEmpty { it.album }, albumId = "yt:$id")
            else it
        }
        return Collection(
            id = "yt:$id", kind = kind,
            title = title.ifEmpty { if (id == "LM") "Liked Songs" else "Playlist" },
            subtitle = if (kind == CardKind.ALBUM) sub.artist else text(hdr?.optJSONObject("subtitle")).removePrefix("Playlist • "),
            artwork = image, tracks = tracks, year = year,
        )
    }

    suspend fun artist(id: String): ArtistPage {
        val d = browse(id)
        val hdr = walk(d).firstNotNullOfOrNull { it.optJSONObject("musicImmersiveHeaderRenderer") ?: it.optJSONObject("musicVisualHeaderRenderer") }
        val thumbs = hdr?.let { h -> walk(h.opt("thumbnail") ?: h).firstOrNull { it.has("thumbnails") }?.optJSONArray("thumbnails") }
        val all = items(d)
        val cards = all.cards()
        return ArtistPage(
            id = "yt:$id",
            name = text(hdr?.optJSONObject("title")).ifEmpty { "Artist" },
            artwork = bigThumb(thumbs, 1200),
            subtitle = text(hdr?.optJSONObject("subscriptionButton")?.optJSONObject("subscribeButtonRenderer")?.optJSONObject("subscriberCountText"))
                .let { if (it.isNotEmpty()) "$it subscribers" else "Artist" },
            topSongs = all.tracks().distinctBy { it.id },
            albums = cards.filter { it.kind == CardKind.ALBUM || it.kind == CardKind.PLAYLIST },
            similar = cards.filter { it.kind == CardKind.ARTIST && it.id != "yt:$id" },
        )
    }

    private fun shelves(d: JSONObject): List<Shelf> = collect(d, mapOf("musicCarouselShelfRenderer" to { sh: JSONObject ->
        val h = sh.optJSONObject("header")?.optJSONObject("musicCarouselShelfBasicHeaderRenderer")
        val found = collect(sh.optJSONArray("contents"), itemHandlers)
        val title = text(h?.optJSONObject("title"))
        if (title.isBlank() || found.isEmpty()) null else {
            val tracks = found.tracks(); val cards = found.cards()
            val listy = sh.optJSONArray("contents")?.optJSONObject(0)?.let { it.has("musicResponsiveListItemRenderer") || it.has("musicMultiRowListItemRenderer") } == true
            Shelf(
                title = title,
                subtitle = text(h?.optJSONObject("strapline")),
                tracks = tracks, cards = cards,
                style = when {
                    listy && tracks.isNotEmpty() -> ShelfStyle.QUICK_PICKS
                    cards.isNotEmpty() && cards.all { it.kind == CardKind.ARTIST } -> ShelfStyle.ARTISTS
                    else -> ShelfStyle.CARDS
                },
            )
        }
    }))

    /**
     * YouTube Music's Home, never from the cache: Quick picks and the rest follow your listening,
     * so a fresh copy is asked for every time. [params] is a mood chip ("Energize"…) or null for all.
     */
    /**
     * Home's first page and two continuations. [onPage] gets the shelves so far after each page,
     * so the first rows can show while the rest are still on the way.
     */
    suspend fun homeFeed(params: String? = null, onPage: suspend (List<Shelf>, List<Pair<String, String>>) -> Unit) {
        val body = JSONObject().put("browseId", "FEmusic_home").apply { params?.let { put("params", it) } }
        var d = post("browse", body, cacheable = false)
        val chips = collect(d, mapOf("chipCloudChipRenderer" to { c: JSONObject ->
            val label = text(c.optJSONObject("text"))
            val p = c.optJSONObject("navigationEndpoint")?.optJSONObject("browseEndpoint")?.optString("params").orEmpty()
            if (label.isBlank() || p.isBlank() || label.equals("Podcasts", true)) null else label to p
        }))
        val out = shelves(d).toMutableList()
        onPage(out.toList(), chips)
        for (i in 1 until 3) {
            val t = contToken(d) ?: break
            d = post("browse", JSONObject().put("continuation", t), cacheable = false)
            out += shelves(d)
            onPage(out.toList(), chips)
        }
    }

    private suspend fun feed(browseId: String, pages: Int): List<Shelf> {
        var d = browse(browseId)
        val out = shelves(d).toMutableList()
        for (i in 1 until pages) {
            val t = contToken(d) ?: break
            d = post("browse", JSONObject().put("continuation", t))
            out += shelves(d)
        }
        return out
    }

    suspend fun home(): List<Shelf> = feed("FEmusic_home", 3)

    /** Country charts (top songs, trending, top artists). */
    suspend fun charts(): List<Shelf> = feed("FEmusic_charts", 1)

    /** Name, handle and photo of the signed-in account. */
    suspend fun accountInfo(): YtAccount? {
        val d = post("account/account_menu", JSONObject(), cacheable = false)
        val h = walk(d).firstNotNullOfOrNull { it.optJSONObject("activeAccountHeaderRenderer") } ?: return null
        return YtAccount(
            name = text(h.optJSONObject("accountName")),
            handle = text(h.optJSONObject("channelHandle")),
            photo = bigThumb(h.optJSONObject("accountPhoto")?.optJSONArray("thumbnails"), 240),
        )
    }

    /** The signed-in user's saved / created playlists. */
    suspend fun libraryPlaylists(): List<Card> =
        pageAll(post("browse", JSONObject().put("browseId", "FEmusic_liked_playlists"), cacheable = false), 3).cards()
            .filter { it.kind == CardKind.PLAYLIST && it.rawId != "LM" }

    /** Metadata for a bare video id (shared playlists carry ids only). */
    suspend fun trackInfo(videoId: String): Track? {
        val d = post("next", JSONObject().put("videoId", videoId).put("isAudioOnly", true))
        collect(d, mapOf("playlistPanelVideoRenderer" to { r: JSONObject ->
            if (r.optString("videoId") != videoId) null else {
                var b = byline(runs(r.optJSONObject("longBylineText")))
                if (b.duration == 0) b = b.copy(duration = secs(text(r.optJSONObject("lengthText"))))
                track(videoId, text(r.optJSONObject("title")), b, bigThumb(r.optJSONObject("thumbnail")?.optJSONArray("thumbnails")))
            }
        })).firstOrNull()?.let { return it }
        val v = post("player", JSONObject().put("videoId", videoId)).optJSONObject("videoDetails") ?: return null
        return Track(
            id = "yt:$videoId", title = v.optString("title").ifEmpty { return null },
            artist = v.optString("author").removeSuffix(" - Topic"),
            artistId = v.optString("channelId").ifEmpty { null }?.let { "yt:$it" },
            durationSec = v.optString("lengthSeconds").toIntOrNull() ?: 0,
            artwork = bigThumb(v.optJSONObject("thumbnail")?.optJSONArray("thumbnails")),
        )
    }
    /** The video's description; for label uploads it's the auto-generated one with release date and credits. */
    suspend fun description(videoId: String): String =
        post("player", JSONObject().put("videoId", videoId)).optJSONObject("videoDetails")?.optString("shortDescription").orEmpty()

    suspend fun explore(): List<Shelf> = feed("FEmusic_explore", 2)

    /** YouTube Music's Podcasts tab: popular shows and episodes, then shelves by topic. */
    suspend fun podcasts(): List<Shelf> = feed("FEmusic_non_music_audio", 2)

    /** A podcast show page ([id] is "MPSP…") with its episodes, newest first, a few pages deep. */
    suspend fun podcastShow(id: String): PodcastShow {
        var d = browse(id)
        val hdr = walk(d).firstNotNullOfOrNull { it.optJSONObject("musicResponsiveHeaderRenderer") }
        val thumbs = hdr?.let { h -> walk(h.opt("thumbnail") ?: h).firstOrNull { it.has("thumbnails") }?.optJSONArray("thumbnails") }
        val title = text(hdr?.optJSONObject("title")).ifEmpty { "Podcast" }
        val authorRun = runs(hdr?.optJSONObject("straplineTextOne")).firstOrNull()
        val author = authorRun?.optString("text").orEmpty()
        val authorId = authorRun?.optJSONObject("navigationEndpoint")?.optJSONObject("browseEndpoint")?.optString("browseId")?.ifEmpty { null }?.let { "yt:$it" }
        val about = walk(hdr).firstNotNullOfOrNull { it.optJSONObject("musicDescriptionShelfRenderer") }?.let { text(it.optJSONObject("description")) }.orEmpty()
        val show = Triple(id, title, author)
        val eps = mutableListOf<Episode>()
        fun take(page: JSONObject) = walk(page).mapNotNull { n -> n.optJSONObject("musicMultiRowListItemRenderer")?.let { episode(it, show) } }
        eps += take(d)
        for (i in 1 until 4) {
            val t = contToken(d) ?: break
            d = post("browse", JSONObject().put("continuation", t))
            val more = take(d)
            if (more.isEmpty()) break
            eps += more
        }
        return PodcastShow("yt:$id", title, author, authorId, bigThumb(thumbs, 1000), about, eps.distinctBy { it.track.id })
    }

    /** Podcast shows matching [q]. */
    suspend fun searchPodcasts(q: String): List<Card> {
        val d = post("search", JSONObject().put("query", q).put("params", java.net.URLDecoder.decode(FILTER_PODCASTS, "UTF-8")))
        return items(d).cards().filter { it.isPodcast }
    }

    /** Moods & genres grid: (title, params) pairs for FEmusic_moods_and_genres_category. */
    suspend fun moods(): List<Pair<String, String>> {
        val d = browse("FEmusic_moods_and_genres")
        return collect(d, mapOf("musicNavigationButtonRenderer" to { r: JSONObject ->
            val be = r.optJSONObject("clickCommand")?.optJSONObject("browseEndpoint")
            val title = text(r.optJSONObject("buttonText"))
            val params = be?.optString("params").orEmpty()
            if (title.isBlank() || params.isEmpty()) null else title to params
        }))
    }

    suspend fun moodCategory(params: String): List<Shelf> {
        val d = post("browse", JSONObject().put("browseId", "FEmusic_moods_and_genres_category").put("params", params))
        val grid = collect(d, mapOf("gridRenderer" to { g: JSONObject ->
            val title = text(g.optJSONObject("header")?.optJSONObject("gridHeaderRenderer")?.optJSONObject("title"))
            val found = collect(g.optJSONArray("items"), itemHandlers)
            if (found.isEmpty()) null else Shelf(title.ifEmpty { "Playlists" }, cards = found.cards(), tracks = found.tracks())
        }))
        return shelves(d) + grid
    }
}
