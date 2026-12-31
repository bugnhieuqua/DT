package com.example.core

import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Fast YouTube metadata/playlist path that talks directly to YouTube's InnerTube HTTP API.
 *
 * Used only for preview metadata and for listing playlists / Mix (Radio) entries.
 * Actual downloads still go through yt-dlp. Any failure here must throw so the caller
 * can fall back to the yt-dlp implementation.
 */
class YouTubeFastApi(
    client: OkHttpClient = DirectDownloader.createHttpClient()
) {
    private val client: OkHttpClient = client.newBuilder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()

    private val activeCall = AtomicReference<Call?>(null)

    fun cancelActiveCall() {
        activeCall.getAndSet(null)?.cancel()
    }

    fun fetchPreview(url: String, videoId: String, cookieFilePath: String?): MediaPreview {
        val cookieHeader = buildCookieHeader(cookieFilePath)
        val cacheKey = "preview|$videoId|${cookieStamp(cookieFilePath)}"
        getCachedPreview(cacheKey)?.let { return it }

        val payload = JSONObject()
            .put("context", buildContext())
            .put("videoId", videoId)
            .put("contentCheckOk", true)
            .put("racyCheckOk", true)
        val response = post("player", payload, cookieHeader)
        val preview = parsePlayerResponse(response.toString(), url)
        putCachedPreview(cacheKey, preview)
        return preview
    }

    fun fetchPlaylistPreview(url: String, playlistId: String, cookieFilePath: String?): MediaPreview {
        val cookieHeader = buildCookieHeader(cookieFilePath)
        val cacheKey = "pl_preview|$playlistId|${cookieStamp(cookieFilePath)}"
        getCachedPreview(cacheKey)?.let { return it }

        val payload = JSONObject()
            .put("context", buildContext())
            .put("browseId", "VL$playlistId")
        val response = post("browse", payload, cookieHeader)
        val parsed = parseBrowseResponse(response.toString())
        val alertError = extractAlertsError(response)
        if (parsed.entries.isEmpty() && !alertError.isNullOrBlank()) {
            throw IOException(alertError)
        }
        val title = parsed.title.takeIf { it.isNotBlank() } ?: DEFAULT_PLAYLIST_TITLE
        val preview = MediaPreview(
            url = url,
            title = title,
            platform = PlatformType.YOUTUBE,
            durationSeconds = null,
            thumbnailUrl = null,
            uploader = if (parsed.entries.isNotEmpty()) "${parsed.entries.size}+ bài" else null,
            isPlaylist = true
        )
        putCachedPreview(cacheKey, preview)
        return preview
    }

    fun fetchPlaylistProgressive(
        url: String,
        cookieFilePath: String?,
        isCancelled: () -> Boolean,
        onUpdate: (PlaylistFetchResult) -> Unit
    ): PlaylistFetchResult {
        val cacheKey = "playlist|$url|${cookieStamp(cookieFilePath)}"
        getCachedPlaylist(cacheKey)?.let { cached ->
            onUpdate(cached)
            return cached
        }

        val cookieHeader = buildCookieHeader(cookieFilePath)
        val outcome: FetchOutcome = if (UrlParser.isYouTubeRadioUrl(url)) {
            val videoId = UrlParser.extractYouTubeVideoId(url)
                ?: throw IOException("Không tìm thấy mã video trong liên kết Mix.")
            val listId = UrlParser.extractYouTubePlaylistId(url)
            val playlistId = listId?.takeIf { it.startsWith("RD", ignoreCase = true) } ?: "RD$videoId"
            fetchMixOutcome(videoId, playlistId, cookieHeader, isCancelled, onUpdate)
        } else {
            val playlistId = UrlParser.extractYouTubePlaylistId(url)
                ?: throw IOException("Không tìm thấy mã danh sách phát.")
            fetchBrowseOutcome(playlistId, cookieHeader, isCancelled, onUpdate)
        }

        if (outcome.complete && !isCancelled() && outcome.result.entries.isNotEmpty()) {
            putCachedPlaylist(cacheKey, outcome.result)
        }
        return outcome.result
    }

    private data class FetchOutcome(
        val result: PlaylistFetchResult,
        val complete: Boolean
    )

    private fun fetchMixOutcome(
        videoId: String,
        playlistId: String,
        cookieHeader: String?,
        isCancelled: () -> Boolean,
        onUpdate: (PlaylistFetchResult) -> Unit
    ): FetchOutcome {
        var title = ""
        val entries = ArrayList<PlaylistEntry>()
        val seen = HashSet<String>()
        var lastTailVideoId: String? = null
        var nextVideoId: String? = null
        var nextIndex: String? = null
        var nextParams: String? = null
        var lastPageSize = 0
        var page = 1
        var emitted = false
        var complete = false
        var lastError: Exception? = null

        while (page <= MAX_MIX_PAGES) {
            if (isCancelled()) break

            val payload = JSONObject().put("context", buildContext())
            if (page == 1) {
                payload.put("videoId", videoId)
                payload.put("playlistId", playlistId)
            } else {
                val targetVideo = nextVideoId ?: lastTailVideoId ?: break
                payload.put("videoId", targetVideo)
                payload.put("playlistId", playlistId)
                payload.put("index", nextIndex ?: lastPageSize.toString())
                payload.put("params", nextParams ?: DEFAULT_MIX_PARAMS)
            }

            val response = try {
                post("next", payload, cookieHeader)
            } catch (e: Exception) {
                lastError = e
                break
            }
            val parsed = parseMixResponse(response.toString())
            val pageItems = parsed.items
            if (page == 1) {
                if (pageItems.isEmpty()) {
                    lastError = IOException("Không đọc được danh sách Mix.")
                    break
                }
                title = parsed.title.takeIf { it.isNotBlank() } ?: DEFAULT_MIX_TITLE
            }
            if (pageItems.isEmpty()) {
                complete = true
                break
            }

            // Same paging rule as yt-dlp's inline playlist extraction: continue right after the
            // previous page's last item; stop once that item sits at the end of the new page.
            val start = if (lastTailVideoId == null) {
                0
            } else {
                pageItems.indexOfFirst { it.entry.url == watchUrl(lastTailVideoId) } + 1
            }
            if (start >= pageItems.size) {
                complete = true
                break
            }

            var added = 0
            for (i in start until pageItems.size) {
                val entry = pageItems[i].entry
                if (seen.add(entry.url)) {
                    entries.add(entry)
                    added++
                }
            }
            if (page > 1 && added == 0) {
                complete = true
                break
            }
            emitted = true
            onUpdate(
                PlaylistFetchResult(
                    title = title.ifBlank { DEFAULT_MIX_TITLE },
                    entries = entries.toList()
                )
            )

            val lastItem = pageItems.last()
            lastTailVideoId = videoIdFromWatchUrl(lastItem.entry.url)
            nextVideoId = lastItem.watchVideoId ?: lastTailVideoId
            nextIndex = lastItem.watchIndex ?: pageItems.size.toString()
            nextParams = lastItem.watchParams ?: DEFAULT_MIX_PARAMS
            lastPageSize = pageItems.size
            page++
        }

        val error = lastError
        if (!emitted && error != null) throw error
        return FetchOutcome(
            result = PlaylistFetchResult(
                title = title.ifBlank { DEFAULT_MIX_TITLE },
                entries = entries
            ),
            complete = complete && !isCancelled()
        )
    }

    private fun fetchBrowseOutcome(
        playlistId: String,
        cookieHeader: String?,
        isCancelled: () -> Boolean,
        onUpdate: (PlaylistFetchResult) -> Unit
    ): FetchOutcome {
        var title = ""
        val entries = ArrayList<PlaylistEntry>()
        val seen = HashSet<String>()
        var continuation: String? = null
        var page = 1
        var emitted = false
        var complete = false
        var lastError: Exception? = null

        while (page <= MAX_BROWSE_PAGES) {
            if (isCancelled()) break

            val payload = JSONObject().put("context", buildContext())
            if (page == 1) {
                payload.put("browseId", "VL$playlistId")
            } else {
                val token = continuation ?: break
                payload.put("continuation", token)
            }

            val response = try {
                post("browse", payload, cookieHeader)
            } catch (e: Exception) {
                lastError = e
                break
            }
            val parsed = parseBrowseResponse(response.toString())
            if (page == 1) {
                if (parsed.title.isNotBlank()) title = parsed.title
                if (parsed.entries.isEmpty()) {
                    val alertError = extractAlertsError(response)
                    if (!alertError.isNullOrBlank()) {
                        lastError = IOException(alertError)
                        break
                    }
                }
            } else if (title.isBlank() && parsed.title.isNotBlank()) {
                title = parsed.title
            }

            var added = 0
            for (entry in parsed.entries) {
                if (seen.add(entry.url)) {
                    entries.add(entry)
                    added++
                }
            }
            if (entries.isNotEmpty() && added > 0) {
                emitted = true
                onUpdate(
                    PlaylistFetchResult(
                        title = title.ifBlank { DEFAULT_PLAYLIST_TITLE },
                        entries = entries.toList()
                    )
                )
            }

            val next = parsed.continuation
            if (next.isNullOrBlank() || next == continuation || (page > 1 && added == 0)) {
                complete = true
                break
            }
            continuation = next
            page++
        }

        val error = lastError
        if (!emitted && error != null) throw error
        return FetchOutcome(
            result = PlaylistFetchResult(
                title = title.ifBlank { DEFAULT_PLAYLIST_TITLE },
                entries = entries
            ),
            complete = complete && !isCancelled()
        )
    }

    private fun post(endpoint: String, payload: JSONObject, cookieHeader: String?): JSONObject {
        val requestBuilder = Request.Builder()
            .url("$INNERTUBE_BASE/$endpoint?prettyPrint=false")
            .header("User-Agent", WEB_USER_AGENT)
            .header("Accept-Language", "vi-VN,vi;q=0.9,en;q=0.8")
            .header("Origin", "https://www.youtube.com")
            .header("Referer", "https://www.youtube.com/")
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
        if (!cookieHeader.isNullOrBlank()) {
            requestBuilder.header("Cookie", cookieHeader)
        }
        val call = client.newCall(requestBuilder.build())
        activeCall.set(call)
        try {
            call.execute().use { response ->
                val bodyText = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    throw IOException("YouTube trả về mã lỗi HTTP ${response.code}")
                }
                if (bodyText.isBlank()) {
                    throw IOException("Phản hồi YouTube rỗng.")
                }
                return JSONObject(bodyText)
            }
        } finally {
            activeCall.compareAndSet(call, null)
        }
    }

    companion object {
        private const val INNERTUBE_BASE = "https://www.youtube.com/youtubei/v1"
        private const val WEB_CLIENT_NAME = "WEB"
        private const val WEB_CLIENT_VERSION = "2.20241220.01.00"
        private const val WEB_LANGUAGE = "en"
        private const val WEB_REGION = "VN"
        private const val WEB_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
        private const val DEFAULT_MIX_TITLE = "Danh sách Mix"
        private const val DEFAULT_PLAYLIST_TITLE = "Danh sách phát"
        private const val DEFAULT_MIX_PARAMS = "OAE%3D"
        private const val MAX_MIX_PAGES = 40
        private const val MAX_BROWSE_PAGES = 60
        private const val CACHE_TTL_MS = 5 * 60 * 1000L

        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val VIDEO_ID_REGEX = Regex("^[A-Za-z0-9_-]{11}$")
        private val DURATION_REGEX = Regex("^\\d{1,3}(?::\\d{1,2}){1,2}$")

        private val previewCache = ConcurrentHashMap<String, Pair<Long, MediaPreview>>()
        private val playlistCache = ConcurrentHashMap<String, Pair<Long, PlaylistFetchResult>>()

        data class MixPage(
            val title: String,
            val items: List<MixPageItem>
        )

        data class MixPageItem(
            val entry: PlaylistEntry,
            val watchVideoId: String?,
            val watchIndex: String?,
            val watchParams: String?
        )

        data class BrowsePage(
            val title: String,
            val entries: List<PlaylistEntry>,
            val continuation: String?
        )

        private fun buildContext(): JSONObject = JSONObject().put(
            "client",
            JSONObject()
                .put("clientName", WEB_CLIENT_NAME)
                .put("clientVersion", WEB_CLIENT_VERSION)
                .put("hl", WEB_LANGUAGE)
                .put("gl", WEB_REGION)
        )

        private fun buildCookieHeader(cookieFilePath: String?): String? {
            val file = cookieFilePath?.takeIf { it.isNotBlank() }?.let { File(it) } ?: return null
            if (!file.exists() || !file.isFile) return null
            return try {
                val pairs = LinkedHashMap<String, String>()
                file.forEachLine { rawLine ->
                    val line = rawLine.trim()
                    if (line.isEmpty()) return@forEachLine
                    if (line.startsWith("#") && !line.startsWith("#HttpOnly_")) return@forEachLine
                    val clean = line.removePrefix("#HttpOnly_")
                    val parts = clean.split('\t')
                    if (parts.size >= 7) {
                        val domain = parts[0].trim().lowercase(Locale.ROOT)
                        val name = parts[5].trim()
                        val value = parts[6].trim()
                        if (name.isNotEmpty() &&
                            (domain.contains("youtube.com") || domain.contains("google.com"))
                        ) {
                            pairs[name] = value
                        }
                    }
                }
                if (pairs.isEmpty()) null
                else pairs.entries.joinToString("; ") { "${it.key}=${it.value}" }
            } catch (_: Exception) {
                null
            }
        }

        private fun cookieStamp(cookieFilePath: String?): String {
            val file = cookieFilePath?.takeIf { it.isNotBlank() }?.let { File(it) } ?: return "none"
            return "${file.length()}:${file.lastModified()}"
        }

        private fun getCachedPreview(key: String): MediaPreview? {
            val item = previewCache[key] ?: return null
            if (System.currentTimeMillis() - item.first > CACHE_TTL_MS) {
                previewCache.remove(key)
                return null
            }
            return item.second
        }

        private fun putCachedPreview(key: String, value: MediaPreview) {
            previewCache[key] = System.currentTimeMillis() to value
        }

        private fun getCachedPlaylist(key: String): PlaylistFetchResult? {
            val item = playlistCache[key] ?: return null
            if (System.currentTimeMillis() - item.first > CACHE_TTL_MS) {
                playlistCache.remove(key)
                return null
            }
            return item.second
        }

        private fun putCachedPlaylist(key: String, value: PlaylistFetchResult) {
            playlistCache[key] = System.currentTimeMillis() to value
        }

        // ---------------------------------------------------------------------------------
        // Response parsers (pure functions, unit-tested)
        // ---------------------------------------------------------------------------------

        fun parsePlayerResponse(jsonText: String, url: String): MediaPreview {
            val root = JSONObject(jsonText)
            val details = root.optJSONObject("videoDetails")
                ?: throw IOException("Không đọc được thông tin video.")
            val title = optNonNullString(details, "title").trim()
            if (title.isEmpty()) throw IOException("Video không có tiêu đề.")
            val duration = optNonNullString(details, "lengthSeconds").trim().toLongOrNull()?.takeIf { it > 0L }
            val uploader = optNonNullString(details, "author").trim().takeIf { it.isNotEmpty() }
            val thumbnailUrl = pickBestThumbnail(details.optJSONObject("thumbnail"))
            return MediaPreview(
                url = url,
                title = title,
                platform = PlatformType.YOUTUBE,
                durationSeconds = duration,
                thumbnailUrl = thumbnailUrl,
                uploader = uploader,
                isPlaylist = UrlParser.isPlaylistUrl(url)
            )
        }

        fun parseMixResponse(jsonText: String): MixPage {
            val root = JSONObject(jsonText)
            val playlist = root.optJSONObject("contents")
                ?.optJSONObject("twoColumnWatchNextResults")
                ?.optJSONObject("playlist")
                ?.optJSONObject("playlist")
                ?: return MixPage(title = "", items = emptyList())
            val title = extractText(playlist.opt("title")).trim()
            val items = ArrayList<MixPageItem>()
            val contents = playlist.optJSONArray("contents")
            if (contents != null) {
                for (i in 0 until contents.length()) {
                    val item = contents.optJSONObject(i) ?: continue
                    val renderer = item.optJSONObject("playlistPanelVideoRenderer") ?: continue
                    val videoId = optNonNullString(renderer, "videoId").trim()
                    if (!VIDEO_ID_REGEX.matches(videoId)) continue
                    val itemTitle = extractText(renderer.opt("title")).trim()
                    val lengthText = extractText(renderer.opt("lengthText")).trim()
                    val watch = renderer.optJSONObject("navigationEndpoint")?.optJSONObject("watchEndpoint")
                    items.add(
                        MixPageItem(
                            entry = PlaylistEntry(
                                url = watchUrl(videoId),
                                title = itemTitle.ifBlank { watchUrl(videoId) },
                                durationSeconds = parseDurationText(lengthText)
                            ),
                            watchVideoId = watch?.let { optNonNullString(it, "videoId").trim() }?.takeIf { it.isNotEmpty() },
                            watchIndex = watch?.let { optNonNullString(it, "index").trim() }?.takeIf { it.isNotEmpty() },
                            watchParams = watch?.let { optNonNullString(it, "params").trim() }?.takeIf { it.isNotEmpty() }
                        )
                    )
                }
            }
            return MixPage(title = title, items = items)
        }

        fun parseBrowseResponse(jsonText: String): BrowsePage {
            val root = JSONObject(jsonText)
            val entries = ArrayList<PlaylistEntry>()
            val seen = HashSet<String>()
            val tokens = LinkedHashSet<String>()
            collectBrowseNodes(root, entries, seen, tokens)
            return BrowsePage(
                title = extractBrowseTitle(root),
                entries = entries,
                continuation = tokens.firstOrNull()
            )
        }

        fun parseDurationText(text: String?): Long? {
            val trimmed = text?.trim().orEmpty()
            if (trimmed.isEmpty() || !DURATION_REGEX.matches(trimmed)) return null
            val parts = trimmed.split(":")
            return try {
                when (parts.size) {
                    2 -> parts[0].toLong() * 60L + parts[1].toLong()
                    3 -> parts[0].toLong() * 3600L + parts[1].toLong() * 60L + parts[2].toLong()
                    else -> null
                }
            } catch (_: Exception) {
                null
            }
        }

        private fun collectBrowseNodes(
            node: Any?,
            entries: MutableList<PlaylistEntry>,
            seen: MutableSet<String>,
            tokens: MutableSet<String>
        ) {
            when (node) {
                is JSONObject -> {
                    val keys = node.keys()
                    while (keys.hasNext()) {
                        val key = keys.next()
                        val value = node.opt(key)
                        when (key) {
                            "lockupViewModel" -> {
                                if (value is JSONObject) {
                                    val entry = parseLockupViewModel(value)
                                    if (entry != null && seen.add(entry.url)) entries.add(entry)
                                } else {
                                    collectBrowseNodes(value, entries, seen, tokens)
                                }
                            }
                            "playlistVideoRenderer" -> {
                                if (value is JSONObject) {
                                    val entry = parsePlaylistVideoRenderer(value)
                                    if (entry != null && seen.add(entry.url)) entries.add(entry)
                                } else {
                                    collectBrowseNodes(value, entries, seen, tokens)
                                }
                            }
                            "continuationCommand" -> {
                                if (value is JSONObject) {
                                    val token = optNonNullString(value, "token").trim()
                                    if (token.isNotEmpty()) {
                                        tokens.add(token)
                                    } else {
                                        collectBrowseNodes(value, entries, seen, tokens)
                                    }
                                } else {
                                    collectBrowseNodes(value, entries, seen, tokens)
                                }
                            }
                            else -> collectBrowseNodes(value, entries, seen, tokens)
                        }
                    }
                }
                is JSONArray -> {
                    for (i in 0 until node.length()) {
                        collectBrowseNodes(node.opt(i), entries, seen, tokens)
                    }
                }
            }
        }

        private fun parseLockupViewModel(viewModel: JSONObject): PlaylistEntry? {
            val contentType = optNonNullString(viewModel, "contentType")
            if (contentType.isNotEmpty() && !contentType.contains("VIDEO", ignoreCase = true)) return null
            val videoId = optNonNullString(viewModel, "contentId").trim()
            if (!VIDEO_ID_REGEX.matches(videoId)) return null
            val metadata = viewModel.optJSONObject("metadata")?.optJSONObject("lockupMetadataViewModel")
            val title = extractText(metadata?.opt("title")).trim()
            val duration = findDurationBadge(viewModel)
            return PlaylistEntry(
                url = watchUrl(videoId),
                title = title.ifBlank { watchUrl(videoId) },
                durationSeconds = duration
            )
        }

        private fun parsePlaylistVideoRenderer(renderer: JSONObject): PlaylistEntry? {
            val videoId = optNonNullString(renderer, "videoId").trim()
            if (!VIDEO_ID_REGEX.matches(videoId)) return null
            val title = extractText(renderer.opt("title")).trim()
            val duration = parseDurationText(extractText(renderer.opt("lengthText")))
            return PlaylistEntry(
                url = watchUrl(videoId),
                title = title.ifBlank { watchUrl(videoId) },
                durationSeconds = duration
            )
        }

        private fun findDurationBadge(node: Any?): Long? {
            when (node) {
                is JSONObject -> {
                    val keys = node.keys()
                    while (keys.hasNext()) {
                        val key = keys.next()
                        val value = node.opt(key)
                        if (key == "thumbnailBadgeViewModel" && value is JSONObject) {
                            val parsed = parseDurationText(extractText(value.opt("text")))
                            if (parsed != null) return parsed
                        }
                        findDurationBadge(value)?.let { return it }
                    }
                }
                is JSONArray -> {
                    for (i in 0 until node.length()) {
                        findDurationBadge(node.opt(i))?.let { return it }
                    }
                }
            }
            return null
        }

        private fun extractBrowseTitle(root: JSONObject): String {
            val metadata = root.optJSONObject("metadata")
            val header = root.optJSONObject("header")
            val candidates = listOf(
                metadata?.optJSONObject("playlistMetadataRenderer")?.opt("title"),
                header?.optJSONObject("pageHeaderRenderer")?.opt("pageTitle"),
                header?.optJSONObject("playlistHeaderRenderer")?.opt("title")
            )
            for (candidate in candidates) {
                val title = extractText(candidate).trim()
                if (title.isNotEmpty()) return title
            }
            return ""
        }

        private fun extractAlertsError(root: JSONObject): String? {
            val alerts = root.optJSONArray("alerts") ?: return null
            for (i in 0 until alerts.length()) {
                val renderer = alerts.optJSONObject(i)?.optJSONObject("alertRenderer") ?: continue
                val text = extractText(renderer.opt("text")).trim()
                if (text.isNotEmpty()) return text
            }
            return null
        }

        private fun pickBestThumbnail(thumbnail: JSONObject?): String? {
            val arr = thumbnail?.optJSONArray("thumbnails") ?: return null
            var bestUrl: String? = null
            var bestWidth = -1
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val url = optNonNullString(item, "url").trim()
                if (!url.startsWith("http", ignoreCase = true)) continue
                val width = item.optInt("width", 0)
                if (width >= bestWidth) {
                    bestWidth = width
                    bestUrl = url
                }
            }
            return bestUrl
        }

        private fun extractText(value: Any?): String {
            return when (value) {
                is String -> value
                is JSONObject -> {
                    val simple = optNonNullString(value, "simpleText")
                    if (simple.isNotEmpty()) return simple
                    val content = optNonNullString(value, "content")
                    if (content.isNotEmpty()) return content
                    val runs = value.optJSONArray("runs") ?: return ""
                    val builder = StringBuilder()
                    for (i in 0 until runs.length()) {
                        val run = runs.optJSONObject(i) ?: continue
                        builder.append(optNonNullString(run, "text"))
                    }
                    builder.toString()
                }
                else -> ""
            }
        }

        private fun optNonNullString(obj: JSONObject, key: String): String {
            if (!obj.has(key) || obj.isNull(key)) return ""
            return obj.optString(key, "")
        }

        private fun watchUrl(videoId: String): String = "https://www.youtube.com/watch?v=$videoId"

        private fun videoIdFromWatchUrl(url: String): String? {
            val idx = url.indexOf("v=")
            if (idx < 0) return null
            return url.substring(idx + 2).substringBefore('&').takeIf { it.isNotBlank() }
        }
    }
}
