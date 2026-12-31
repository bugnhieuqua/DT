package com.example

import com.example.core.GoogleDriveHandler
import com.example.core.MediaFormat
import com.example.core.MediaStoreSaver
import com.example.core.PendingPlaylistPickerPrompt
import com.example.core.PlatformType
import com.example.core.PlaylistEntry
import com.example.core.SunoHandler
import com.example.core.TikTokFallback
import com.example.core.TrimRange
import com.example.core.UrlParser
import com.example.core.WebMediaHandler
import com.example.core.YouTubeFastApi
import com.example.core.YoutubeDlEngine
import com.example.service.DownloadSessionHolder
import com.example.ui.NhacViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
class NhacCoreUnitTest {

    @Test
    fun extractUrls_stripsShareNoiseAndTrailingPunctuation() {
        val shared = """
            Xem video hay lắm nè https://vt.tiktok.com/ZS2abcd12/!
            Nhạc chill cuối tuần: https://www.youtube.com/watch?v=dQw4w9WgXcQ.
            Trùng lặp: https://vt.tiktok.com/ZS2abcd12/
        """.trimIndent()

        val urls = UrlParser.extractUrls(shared)
        assertEquals(
            listOf(
                "https://vt.tiktok.com/ZS2abcd12/",
                "https://www.youtube.com/watch?v=dQw4w9WgXcQ"
            ),
            urls
        )
    }

    @Test
    fun detectPlatform_recognizesAllSupportedPlatforms() {
        assertEquals(PlatformType.YOUTUBE, UrlParser.detectPlatform("https://youtu.be/abc123"))
        assertEquals(PlatformType.YOUTUBE, UrlParser.detectPlatform("https://music.youtube.com/watch?v=xyz"))
        assertEquals(PlatformType.TIKTOK, UrlParser.detectPlatform("https://vm.tiktok.com/ZM1234/"))
        assertEquals(PlatformType.FACEBOOK, UrlParser.detectPlatform("https://fb.watch/abcd/"))
        assertEquals(PlatformType.SUNO, UrlParser.detectPlatform("https://suno.com/s/abc123"))
        assertEquals(PlatformType.SUNO, UrlParser.detectPlatform("https://app.suno.ai/song/123"))
        assertEquals(PlatformType.INSTAGRAM, UrlParser.detectPlatform("https://www.instagram.com/reel/abc/"))
        assertEquals(PlatformType.SOUNDCLOUD, UrlParser.detectPlatform("https://soundcloud.com/user/track"))
        assertEquals(PlatformType.DOUYIN, UrlParser.detectPlatform("https://v.douyin.com/iABC/"))
        assertEquals(PlatformType.ZINGMP3, UrlParser.detectPlatform("https://zingmp3.vn/bai-hat/test/123.html"))
        assertEquals(PlatformType.X, UrlParser.detectPlatform("https://x.com/user/status/123"))
        assertEquals(PlatformType.WEB, UrlParser.detectPlatform("https://example.org/video.mp4"))
    }

    @Test
    fun playlistDetectionAndStripParam() {
        val url = "https://www.youtube.com/watch?v=abc123&list=PL99999&index=3"
        assertTrue(UrlParser.isPlaylistUrl(url))
        assertEquals("https://www.youtube.com/watch?v=abc123", UrlParser.stripYouTubePlaylistParam(url))
        assertFalse(UrlParser.isPlaylistUrl("https://www.youtube.com/watch?v=abc123"))
        assertTrue(UrlParser.isPlaylistUrl("https://soundcloud.com/artist/sets/chill-mix"))
    }

    @Test
    fun sanitizeAndUniqueFileName() {
        assertEquals("Bai hat moi #1", UrlParser.sanitizeFileName("Bai: hat/moi*?#1..."))
        val existing = setOf("Song.mp3", "Song (1).mp3")
        val unique = UrlParser.buildUniqueFileName("Song", "mp3") { it in existing }
        assertEquals("Song (2).mp3", unique)
    }

    @Test
    fun trimValidation_handlesMmSsAndHhMmSs() {
        assertEquals(75L, UrlParser.parseTimestampToSeconds("01:15"))
        assertEquals(3665L, UrlParser.parseTimestampToSeconds("01:01:05"))
        assertNull(UrlParser.parseTimestampToSeconds("01:60"))
        assertNull(UrlParser.parseTimestampToSeconds("bad"))

        val (valid, err) = UrlParser.validateTrimRange("00:30", "01:45")
        assertNull(err)
        assertNotNull(valid)
        assertEquals("00:30", valid?.startFormatted)
        assertEquals("01:45", valid?.endFormatted)

        val (invalid, invalidErr) = UrlParser.validateTrimRange("02:00", "01:00")
        assertNull(invalid)
        assertNotNull(invalidErr)
    }

    @Test
    fun sunoParser_extractsMetadataAndLeavesVideoNullWhenAbsent() {
        val html = """
            <html><head>
              <meta property="og:title" content="Chiều Mưa Sài Gòn | Suno" />
              <meta property="og:audio" content="https://cdn1.suno.ai/11111111-2222-3333-4444-555555555555.mp3" />
              <meta property="og:image" content="https://cdn2.suno.ai/image_test.jpeg" />
            </head></html>
        """.trimIndent()

        val meta = SunoHandler.parseHtmlMetadata(
            html = html,
            finalUrl = "https://suno.com/song/11111111-2222-3333-4444-555555555555"
        )
        assertEquals("Chiều Mưa Sài Gòn", meta.title)
        assertEquals("https://cdn1.suno.ai/11111111-2222-3333-4444-555555555555.mp3", meta.audioUrl)
        assertEquals("https://cdn2.suno.ai/image_test.jpeg", meta.imageUrl)
        assertNull(meta.videoUrl)
    }

    @Test
    fun sunoParser_extractsOriginalMp4WhenPresent() {
        val html = """
            <html><head>
              <meta content="Sunset Beat" property="og:title" />
              <meta content="https://cdn1.suno.ai/abc.mp4" property="og:video" />
            </head></html>
        """.trimIndent()

        val meta = SunoHandler.parseHtmlMetadata(html, "https://suno.com/song/11111111-2222-3333-4444-555555555555")
        assertEquals("Sunset Beat", meta.title)
        assertEquals("https://cdn1.suno.ai/abc.mp4", meta.videoUrl)
    }

    @Test
    fun tikWmParser_extractsHdNoWatermarkAndAudio() {
        val json = """
            {
              "code": 0,
              "msg": "success",
              "data": {
                "id": "738291",
                "title": "Clip vui cuối ngày",
                "hdplay": "https://cdn.tikwm.com/video/hd.mp4",
                "play": "https://cdn.tikwm.com/video/sd.mp4",
                "music": "https://cdn.tikwm.com/audio/song.mp3"
              }
            }
        """.trimIndent()

        val media = TikTokFallback.parseTikWmJson(json)
        assertEquals("Clip vui cuối ngày", media.title)
        assertEquals("https://cdn.tikwm.com/video/hd.mp4", media.videoNoWatermarkUrl)
        assertEquals("https://cdn.tikwm.com/audio/song.mp3", media.audioUrl)
    }

    @Test(expected = IOException::class)
    fun tikWmParser_throwsOnApiErrorCode() {
        TikTokFallback.parseTikWmJson("""{"code":-1,"msg":"Rate limited"}""")
    }

    @Test
    fun progressParsers_extractSpeedAndEta() {
        val line = "[download]  42.3% of 10.50MiB at  3.21MiB/s ETA 00:02"
        assertEquals("3.21MiB/s", UrlParser.parseSpeed(line))
        assertEquals("00:02", UrlParser.parseEta(line))
    }

    @Test
    fun mediaStoreSaver_usesAudioDtFolders() {
        val context = RuntimeEnvironment.getApplication()
        val saver = MediaStoreSaver(context)
        assertEquals("Music/DT Studio", saver.relativeFolder(MediaFormat.MP3))
        assertEquals("Movies/DT Studio", saver.relativeFolder(MediaFormat.MP4))
    }

    @Test
    fun clipboardSuggestion_filtersDuplicatesAndDismissed() {
        val tiktokUrl = "https://vt.tiktok.com/ZS9xyz/"
        val existingUrl = "https://youtu.be/abc123"

        val suggestion = UrlParser.findClipboardSuggestion(
            clipboardText = "Xem clip này $tiktokUrl",
            currentUrls = listOf(existingUrl),
            dismissedUrls = emptySet()
        )
        assertNotNull(suggestion)
        assertEquals(tiktokUrl, suggestion?.url)
        assertEquals(PlatformType.TIKTOK, suggestion?.platform)

        assertNull(UrlParser.findClipboardSuggestion(existingUrl, listOf(existingUrl), emptySet()))
        assertNull(UrlParser.findClipboardSuggestion(tiktokUrl, emptyList(), setOf(tiktokUrl)))
        assertNull(UrlParser.findClipboardSuggestion("plain text without link", emptyList(), emptySet()))
    }

    @Test
    fun trimSliderClamp_enforcesValidDurationWindow() {
        val (s1, e1) = UrlParser.clampTrimSliderRange(10L, 40L, 120L)
        assertEquals(10L, s1)
        assertEquals(40L, e1)

        val (s2, e2) = UrlParser.clampTrimSliderRange(90L, 80L, 100L)
        assertEquals(90L, s2)
        assertEquals(91L, e2)

        val (s3, e3) = UrlParser.clampTrimSliderRange(0L, 500L, 120L)
        assertEquals(0L, s3)
        assertEquals(120L, e3)
    }

    @Test
    fun buildFfmpegMp3Args_embedsCoverAndId3Metadata() {
        val trim = TrimRange(10L, 70L, "00:10", "01:10")
        val argsWithCover = UrlParser.buildFfmpegMp3Args(
            inputPath = "/tmp/in.mp3",
            outputPath = "/tmp/out.mp3",
            audioBitrateKbps = 320,
            trimRange = trim,
            coverImagePath = "/tmp/cover.jpg",
            title = "Dem Mua",
            artist = "AudioDT Artist"
        )
        assertTrue(argsWithCover.contains("/tmp/cover.jpg"))
        assertTrue(argsWithCover.contains("attached_pic"))
        assertTrue(argsWithCover.contains("title=Dem Mua"))
        assertTrue(argsWithCover.contains("artist=AudioDT Artist"))
        assertTrue(argsWithCover.contains("00:10"))
        assertTrue(argsWithCover.contains("01:10"))

        val argsNoCover = UrlParser.buildFfmpegMp3Args(
            inputPath = "/tmp/in.mp3",
            outputPath = "/tmp/out.mp3",
            audioBitrateKbps = 192,
            trimRange = null,
            coverImagePath = null,
            title = "Track",
            artist = null
        )
        assertTrue(argsNoCover.contains("-vn"))
        assertFalse(argsNoCover.contains("attached_pic"))
    }

    @Test
    fun tikWmParser_extractsAuthorNickname() {
        val json = """
            {
              "code": 0,
              "msg": "success",
              "data": {
                "id": "123",
                "title": "Test",
                "hdplay": "https://cdn.tikwm.com/hd.mp4",
                "author": { "nickname": "DJ Minh" }
              }
            }
        """.trimIndent()
        val media = TikTokFallback.parseTikWmJson(json)
        assertEquals("DJ Minh", media.author)
    }

    @Test
    fun youtubeRadioMix_isNotClassifiedAsNormalPlaylist() {
        val mixRd = "https://www.youtube.com/watch?v=qwe9L7DU1X0&list=RDqwe9L7DU1X0&start_radio=1"
        val mixStartRadio = "https://www.youtube.com/watch?v=abc123&start_radio=1"
        val normalPl = "https://www.youtube.com/watch?v=abc123&list=PL99999&index=3"
        val directPl = "https://www.youtube.com/playlist?list=PL99999"

        assertTrue(UrlParser.isYouTubeRadioUrl(mixRd))
        assertTrue(UrlParser.isYouTubeRadioUrl(mixStartRadio))
        assertFalse(UrlParser.isPlaylistUrl(mixRd))
        assertFalse(UrlParser.isPlaylistUrl(mixStartRadio))

        assertFalse(UrlParser.isYouTubeRadioUrl(normalPl))
        assertTrue(UrlParser.isPlaylistUrl(normalPl))
        assertTrue(UrlParser.isPlaylistUrl(directPl))

        assertEquals(
            "https://www.youtube.com/watch?v=qwe9L7DU1X0",
            UrlParser.stripYouTubePlaylistParam(mixRd)
        )
    }

    @Test
    fun extractUrls_stripsZeroWidthAndControlCharacters() {
        val dirty = "\uFEFF\u200Bhttps://youtu.be/abc123\u200E \n\u2060https://suno.com/s/test123\u200D"
        val urls = UrlParser.extractUrls(dirty)
        assertEquals(listOf("https://youtu.be/abc123", "https://suno.com/s/test123"), urls)
    }

    @Test
    fun playlistParserAndSearchFilter_handleVietnameseDiacriticsAndDedup() {
        val json = """
            {
              "title": "Mix Nhạc Việt",
              "entries": [
                {"id": "vid1", "title": "Chiều Mưa Sài Gòn", "duration": 245},
                {"webpage_url": "https://www.youtube.com/watch?v=vid2", "title": "Đêm Đông Không Ngủ", "duration": 180},
                {"id": "vid1", "title": "Duplicate", "duration": 245}
              ]
            }
        """.trimIndent()

        val parsed = YoutubeDlEngine.parseFlatPlaylistJson(json, "https://www.youtube.com/playlist?list=PLtest")
        assertEquals("Mix Nhạc Việt", parsed.title)
        assertEquals(2, parsed.entries.size)
        assertEquals("https://www.youtube.com/watch?v=vid1", parsed.entries[0].url)
        assertEquals(245L, parsed.entries[0].durationSeconds)

        val filtered = UrlParser.filterPlaylistEntries(parsed.entries, "chieu mua")
        assertEquals(1, filtered.size)
        assertEquals("Chiều Mưa Sài Gòn", filtered[0].title)

        val filteredD = UrlParser.filterPlaylistEntries(parsed.entries, "dem dong")
        assertEquals(1, filteredD.size)
        assertEquals("Đêm Đông Không Ngủ", filteredD[0].title)

        val emptyJson = """{"title": "Rỗng", "entries": []}"""
        val emptyParsed = YoutubeDlEngine.parseFlatPlaylistJson(emptyJson, "https://www.youtube.com/playlist?list=PLempty")
        assertTrue(emptyParsed.entries.isEmpty())
    }

    @Test
    fun trimToggleDefaults_autofills0030WhenEmptyAndPreservesUserEdits() {
        assertEquals("00:00" to "00:30", NhacViewModel.applyTrimToggleDefaults(true, "", ""))
        assertEquals("00:15" to "01:20", NhacViewModel.applyTrimToggleDefaults(false, "00:15", "01:20"))
        assertEquals("00:15" to "01:20", NhacViewModel.applyTrimToggleDefaults(true, "00:15", "01:20"))
        assertEquals("00:45" to "", NhacViewModel.applyTrimToggleDefaults(true, "00:45", ""))
    }

    @Test
    fun saveLocationDefaultsAndTreeLabelParsing() {
        assertTrue(com.example.core.UserPreferences().askSaveLocation)
        assertEquals(
            "Download/NhacHay",
            MediaStoreSaver.resolveTreeDisplayNameFromRaw(
                "content://com.android.externalstorage.documents/tree/primary%3ADownload%2FNhacHay"
            )
        )
        assertEquals(
            "Thẻ nhớ/Music",
            MediaStoreSaver.resolveTreeDisplayNameFromRaw(
                "content://com.android.externalstorage.documents/tree/1234-5678%3AMusic"
            )
        )
    }

    @Test
    fun extractYouTubeIds_supportsCommonUrlShapes() {
        assertEquals(
            "scxMdT6AHKY",
            UrlParser.extractYouTubeVideoId("https://www.youtube.com/watch?v=scxMdT6AHKY&list=RDscxMdT6AHKY&start_radio=1")
        )
        assertEquals("RDscxMdT6AHKY", UrlParser.extractYouTubePlaylistId("https://www.youtube.com/watch?v=scxMdT6AHKY&list=RDscxMdT6AHKY&start_radio=1"))
        assertEquals("dQw4w9WgXcQ", UrlParser.extractYouTubeVideoId("https://youtu.be/dQw4w9WgXcQ?t=10"))
        assertEquals("abcdefghijk", UrlParser.extractYouTubeVideoId("https://www.youtube.com/shorts/abcdefghijk"))
        assertEquals("6i41YbU4QuA", UrlParser.extractYouTubeVideoId("https://music.youtube.com/watch?v=6i41YbU4QuA&list=PLynG8gQD-n8BMplEVZVsoYlaRgqzG1qc4"))
        assertEquals("PLynG8gQD-n8BMplEVZVsoYlaRgqzG1qc4", UrlParser.extractYouTubePlaylistId("https://music.youtube.com/watch?v=6i41YbU4QuA&list=PLynG8gQD-n8BMplEVZVsoYlaRgqzG1qc4"))
        assertEquals("PL123", UrlParser.extractYouTubePlaylistId("https://www.youtube.com/playlist?list=PL123"))
        assertNull(UrlParser.extractYouTubeVideoId("https://www.youtube.com/playlist?list=PL123"))
        assertNull(UrlParser.extractYouTubeVideoId("https://www.youtube.com/watch?v=short"))
        assertNull(UrlParser.extractYouTubeVideoId("https://example.com/watch?v=abcdefghijk"))
        assertNull(UrlParser.extractYouTubePlaylistId("https://example.com/?list=PL123"))
    }

    @Test
    fun fastApiPlayerParser_readsMetadataEvenWhenPlayabilityBlocked() {
        val json = """
            {
              "playabilityStatus": {"status": "UNPLAYABLE"},
              "videoDetails": {
                "videoId": "scxMdT6AHKY",
                "title": "Playlist 2026",
                "lengthSeconds": "5699",
                "author": "Chà Là Chill",
                "thumbnail": {"thumbnails": [
                  {"url": "https://i.ytimg.com/vi/scxMdT6AHKY/default.jpg", "width": 120},
                  {"url": "https://i.ytimg.com/vi/scxMdT6AHKY/maxresdefault.jpg", "width": 1280}
                ]}
              }
            }
        """.trimIndent()
        val url = "https://www.youtube.com/watch?v=scxMdT6AHKY&list=RDscxMdT6AHKY&start_radio=1"
        val preview = YouTubeFastApi.parsePlayerResponse(json, url)
        assertEquals("Playlist 2026", preview.title)
        assertEquals(PlatformType.YOUTUBE, preview.platform)
        assertEquals(5699L, preview.durationSeconds)
        assertEquals("Chà Là Chill", preview.uploader)
        assertEquals("https://i.ytimg.com/vi/scxMdT6AHKY/maxresdefault.jpg", preview.thumbnailUrl)
        assertFalse(preview.isPlaylist)
        assertTrue(preview.url == url)
    }

    @Test
    fun fastApiBrowseParser_readsLockupViewModelAndContinuation() {
        val json = """
            {
              "metadata": {"playlistMetadataRenderer": {"title": "Playlist test"}},
              "contents": {"twoColumnBrowseResultsRenderer": {"tabs": [{"tabRenderer": {"content": {"sectionListRenderer": {"contents": [
                {"itemSectionRenderer": {"contents": [
                  {"lockupViewModel": {
                    "contentId": "6Hw7Sdtk_Iw",
                    "contentType": "LOCKUP_CONTENT_TYPE_VIDEO",
                    "metadata": {"lockupMetadataViewModel": {"title": {"content": "Bài hát một"}}},
                    "contentImage": {"thumbnailViewModel": {"overlays": [{"thumbnailBottomOverlayViewModel": {"badges": [{"thumbnailBadgeViewModel": {"text": "22:33"}}]}}]}}
                  }},
                  {"lockupViewModel": {
                    "contentId": "3I2f-LtZcsk",
                    "contentType": "LOCKUP_CONTENT_TYPE_VIDEO",
                    "metadata": {"lockupMetadataViewModel": {"title": {"content": "Bài hát hai"}}},
                    "contentImage": {"thumbnailViewModel": {"overlays": [{"thumbnailBottomOverlayViewModel": {"badges": [{"thumbnailBadgeViewModel": {"text": "1:02:03"}}]}}]}}
                  }}
                ]}},
                {"continuationItemViewModel": {"continuationCommand": {"innertubeCommand": {"continuationCommand": {"token": "TOKEN_PAGE_2"}}}}}
              ]}}}}]}}
            }
        """.trimIndent()
        val page = YouTubeFastApi.parseBrowseResponse(json)
        assertEquals("Playlist test", page.title)
        assertEquals("TOKEN_PAGE_2", page.continuation)
        assertEquals(2, page.entries.size)
        assertEquals("https://www.youtube.com/watch?v=6Hw7Sdtk_Iw", page.entries[0].url)
        assertEquals("Bài hát một", page.entries[0].title)
        assertEquals(22L * 60 + 33L, page.entries[0].durationSeconds)
        assertEquals("Bài hát hai", page.entries[1].title)
        assertEquals(3723L, page.entries[1].durationSeconds)
    }

    @Test
    fun fastApiBrowseParser_readsLegacyPlaylistVideoRenderer() {
        val json = """
            {
              "header": {"playlistHeaderRenderer": {"title": {"runs": [{"text": "Danh sách cũ"}]}}},
              "contents": {"twoColumnBrowseResultsRenderer": {"tabs": [{"tabRenderer": {"content": {"sectionListRenderer": {"contents": [
                {"itemSectionRenderer": {"contents": [
                  {"playlistVideoRenderer": {
                    "videoId": "abcdefghijk",
                    "title": {"runs": [{"text": "Bài cũ"}]},
                    "lengthText": {"simpleText": "4:05"}
                  }}
                ]}}
              ]}}}}]}}
            }
        """.trimIndent()
        val page = YouTubeFastApi.parseBrowseResponse(json)
        assertEquals("Danh sách cũ", page.title)
        assertNull(page.continuation)
        assertEquals(1, page.entries.size)
        assertEquals("https://www.youtube.com/watch?v=abcdefghijk", page.entries[0].url)
        assertEquals("Bài cũ", page.entries[0].title)
        assertEquals(245L, page.entries[0].durationSeconds)
    }

    @Test
    fun fastApiMixParser_readsItemsTitleAndWatchEndpoint() {
        val json = """
            {
              "contents": {"twoColumnWatchNextResults": {"playlist": {"playlist": {
                "title": "Mix - Video gốc",
                "contents": [
                  {"playlistPanelVideoRenderer": {
                    "videoId": "scxMdT6AHKY",
                    "title": {"simpleText": "Video gốc"},
                    "lengthText": {"simpleText": "1:34:59"},
                    "navigationEndpoint": {"watchEndpoint": {"videoId": "scxMdT6AHKY", "index": "0", "params": "OAE%3D"}}
                  }},
                  {"playlistPanelVideoRenderer": {
                    "videoId": "gJAbDSse5WM",
                    "title": {"runs": [{"text": "Bài kế tiếp"}]},
                    "lengthText": {"simpleText": "4:33"},
                    "navigationEndpoint": {"watchEndpoint": {"videoId": "gJAbDSse5WM", "index": "1", "params": "OAE%3D"}}
                  }}
                ]
              }}}}
            }
        """.trimIndent()
        val page = YouTubeFastApi.parseMixResponse(json)
        assertEquals("Mix - Video gốc", page.title)
        assertEquals(2, page.items.size)
        assertEquals("https://www.youtube.com/watch?v=scxMdT6AHKY", page.items[0].entry.url)
        assertEquals("Video gốc", page.items[0].entry.title)
        assertEquals(5699L, page.items[0].entry.durationSeconds)
        assertEquals("Bài kế tiếp", page.items[1].entry.title)
        assertEquals(273L, page.items[1].entry.durationSeconds)
        assertEquals("gJAbDSse5WM", page.items[1].watchVideoId)
        assertEquals("1", page.items[1].watchIndex)
        assertEquals("OAE%3D", page.items[1].watchParams)
    }

    @Test
    fun fastApiDurationParser_handlesMinutesHoursAndInvalidText() {
        assertEquals(1353L, YouTubeFastApi.parseDurationText("22:33"))
        assertEquals(5699L, YouTubeFastApi.parseDurationText("1:34:59"))
        assertNull(YouTubeFastApi.parseDurationText("LIVE"))
        assertNull(YouTubeFastApi.parseDurationText(""))
        assertNull(YouTubeFastApi.parseDurationText(null))
        assertNull(YouTubeFastApi.parseDurationText("12"))
    }

    @Test
    fun playlistPickerHolder_streamsUpdatesAndCompletes() = kotlinx.coroutines.test.runTest {
        DownloadSessionHolder.cancelPendingDialogs()
        val entryA = PlaylistEntry(url = "https://www.youtube.com/watch?v=aaaaaaaaaaa", title = "A")
        val entryB = PlaylistEntry(url = "https://www.youtube.com/watch?v=bbbbbbbbbbb", title = "B")
        val deferred = DownloadSessionHolder.openPlaylistPicker(
            PendingPlaylistPickerPrompt(
                playlistTitle = "Mix - Test",
                sourceUrl = "https://www.youtube.com/watch?v=aaaaaaaaaaa&list=RDaaaaaaaaaaa",
                isRadioMix = true,
                entries = listOf(entryA),
                isLoadingMore = true
            )
        )
        var prompt = DownloadSessionHolder.state.value.pendingPlaylistPickerPrompt
        assertEquals(1, prompt?.entries?.size)
        assertTrue(prompt?.isLoadingMore == true)

        DownloadSessionHolder.updatePendingPlaylistPicker {
            it.copy(entries = listOf(entryA, entryB), isLoadingMore = false)
        }
        prompt = DownloadSessionHolder.state.value.pendingPlaylistPickerPrompt
        assertEquals(2, prompt?.entries?.size)
        assertFalse(prompt?.isLoadingMore == true)

        DownloadSessionHolder.submitPlaylistPickerDecision(listOf(entryB))
        assertNull(DownloadSessionHolder.state.value.pendingPlaylistPickerPrompt)
        val picked = DownloadSessionHolder.awaitPlaylistDecision(deferred)
        assertEquals(listOf(entryB), picked)
        assertNull(DownloadSessionHolder.state.value.pendingPlaylistPickerPrompt)
    }

    @Test
    fun playlistPickerHolder_earlyPickWhileLoadingMorePreservesSelection() = kotlinx.coroutines.test.runTest {
        DownloadSessionHolder.cancelPendingDialogs()
        val entryA = PlaylistEntry(url = "https://www.youtube.com/watch?v=aaaaaaaaaaa", title = "Bài 1")
        val deferred = DownloadSessionHolder.openPlaylistPicker(
            PendingPlaylistPickerPrompt(
                playlistTitle = "Mix - Fast",
                sourceUrl = "https://www.youtube.com/watch?v=aaaaaaaaaaa&list=RDaaaaaaaaaaa",
                isRadioMix = true,
                entries = listOf(entryA),
                isLoadingMore = true
            )
        )
        var cancelledCallbackFired = false
        deferred.invokeOnCompletion { cancelledCallbackFired = true }

        // User submits selection immediately while page 2 is still loading
        DownloadSessionHolder.submitPlaylistPickerDecision(listOf(entryA))
        assertTrue(deferred.isCompleted)
        assertFalse(deferred.isCancelled)
        assertTrue(cancelledCallbackFired)
        assertEquals(listOf(entryA), DownloadSessionHolder.awaitPlaylistDecision(deferred))
    }

    @Test
    fun googleDriveParser_detectsFoldersFilesAndFiltersMedia() {
        val folderUrl = "https://drive.google.com/drive/folders/1TqpegZ8a5fUGXdNJ2bV7iAOcqEvGJ2pM?usp=drive_link"
        val fileUrl = "https://drive.google.com/file/d/17gwz995CWHBPCDdWnEpF5pB-J8ODN46r/view?usp=sharing"

        assertEquals(PlatformType.GOOGLE_DRIVE, UrlParser.detectPlatform(folderUrl))
        assertTrue(UrlParser.isGoogleDriveFolderUrl(folderUrl))
        assertTrue(UrlParser.isPlaylistUrl(folderUrl))
        assertFalse(UrlParser.isGoogleDriveFileUrl(folderUrl))

        assertTrue(UrlParser.isGoogleDriveFileUrl(fileUrl))
        assertFalse(UrlParser.isPlaylistUrl(fileUrl))
        assertEquals("17gwz995CWHBPCDdWnEpF5pB-J8ODN46r", UrlParser.extractGoogleDriveFileId(fileUrl))

        val html = """
            <title>Kho Nhac</title>
            <div id="entry-sub1111111111"><a href="https://drive.google.com/drive/folders/sub1111111111"><div class="flip-entry-title">Bolero</div></a></div>
            <div id="entry-vid1111111111"><a href="https://drive.google.com/file/d/vid1111111111/view"><div class="flip-entry-title">MV 01.mp4</div></a></div>
            <div id="entry-pdf1111111111"><a href="https://drive.google.com/file/d/pdf1111111111/view"><div class="flip-entry-title">Doc.pdf</div></a></div>
            <div id="entry-mp3111111111"><a href="https://drive.google.com/file/d/mp3111111111/view"><div class="flip-entry-title">Chill.mp3</div></a></div>
        """.trimIndent()

        val (title, items) = GoogleDriveHandler.parseEmbeddedFolderHtml(html)
        assertEquals("Kho Nhac", title)
        assertEquals(4, items.size)
        val mediaNames = items.filter { !it.isFolder && UrlParser.isMediaFileName(it.name) }.map { it.name }
        assertEquals(listOf("MV 01.mp4", "Chill.mp3"), mediaNames)

        val confirmHtml = """<form id="download-form" action="https://drive.usercontent.google.com/download"><input type="hidden" name="id" value="abc123456789"><input type="hidden" name="confirm" value="t"></form>"""
        val confirmUrl = GoogleDriveHandler.parseConfirmForm(confirmHtml)
        assertNotNull(confirmUrl)
        assertTrue(confirmUrl!!.contains("confirm=t"))
    }

    @Test
    fun webMediaSniffer_detectsDirectUrlsAndExtractsHtmlMedia() {
        assertTrue(UrlParser.isDirectMediaUrl("https://cdn.example.com/tracks/song.mp3?sig=1"))
        assertTrue(UrlParser.isAudioOnlyFileName("song.wav"))
        assertFalse(UrlParser.isDirectMediaUrl("https://example.com/index.html"))

        val html = """
            <title>Album Test</title>
            <audio src="/audio/track1.mp3"></audio>
            <video><source src="https://cdn.site.vn/clip2.mp4"></video>
            <a href="https://cdn.site.vn/notes.pdf">PDF</a>
            <script>const bonus = "https://cdn.site.vn/bonus.flac";</script>
        """.trimIndent()
        val res = WebMediaHandler.extractMediaFromHtml(html, "https://site.vn/album/")
        assertEquals("Album Test", res.title)
        assertEquals(3, res.entries.size)
        assertEquals("https://site.vn/audio/track1.mp3", res.entries[0].url)
    }
}
