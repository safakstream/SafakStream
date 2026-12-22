package com.safakstream

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.registerKotlinModule
import com.lagradost.cloudstream3.*
import com.lagradost.cloudstream3.utils.*
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

class DiziFilmizleProvider : MainAPI() {

    override var mainUrl = "https://dizifilmizle.to"
    override var name = "DiziFilmizle"
    override var lang = "tr"

    override val hasMainPage = true
    override val hasQuickSearch = true
    override val supportedTypes = setOf(TvType.Movie, TvType.TvSeries)

    private val mapper = ObjectMapper().registerKotlinModule()

    private val userAgent =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/131.0.0.0 Safari/537.36"

    override val mainPage = mainPageOf(
        "filmler" to "Popüler Filmler",
        "diziler" to "Yabancı Diziler",
        "efsane" to "Efsane Diziler"
    )

    private fun extractNextData(html: String): List<String> {
        val regex = Regex(
            """self\.__next_f\.push\((\[1,"(?:\\.|[^"\\])*"\])\)"""
        )

        return regex.findAll(html).mapNotNull { match ->
            try {
                mapper.readTree(match.groupValues[1])[1].asText()
            } catch (_: Exception) {
                null
            }
        }.toList()
    }

    private fun extractItems(content: String): List<JsonNode> {
        val keyIndex = content.indexOf("\"content\":")
        if (keyIndex < 0) return emptyList()

        val start = content.indexOf('[', keyIndex)
        if (start < 0) return emptyList()

        var depth = 0
        var inString = false
        var escaped = false

        for (i in start until content.length) {
            val c = content[i]

            if (inString) {
                if (escaped) {
                    escaped = false
                } else if (c == '\\') {
                    escaped = true
                } else if (c == '"') {
                    inString = false
                }
                continue
            }

            when (c) {
                '"' -> inString = true
                '[' -> depth++
                ']' -> {
                    depth--
                    if (depth == 0) {
                        return try {
                            mapper.readTree(
                                content.substring(start, i + 1)
                            ).toList()
                        } catch (_: Exception) {
                            emptyList()
                        }
                    }
                }
            }
        }

        return emptyList()
    }

    private fun extractJsonObject(
        content: String,
        slug: String
    ): JsonNode? {
        val slugIndex = content.indexOf("\"slug\":\"$slug\"")
        if (slugIndex < 0) return null

        val start = content.lastIndexOf("{\"_id\"", slugIndex)
        if (start < 0) return null

        var depth = 0
        var inString = false
        var escaped = false

        for (i in start until content.length) {
            val c = content[i]

            if (inString) {
                if (escaped) {
                    escaped = false
                } else if (c == '\\') {
                    escaped = true
                } else if (c == '"') {
                    inString = false
                }
                continue
            }

            when (c) {
                '"' -> inString = true
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) {
                        return try {
                            mapper.readTree(content.substring(start, i + 1))
                        } catch (_: Exception) {
                            null
                        }
                    }
                }
            }
        }

        return null
    }

    override suspend fun getMainPage(
        page: Int,
        request: MainPageRequest
    ): HomePageResponse {
        if (page > 1) {
            return newHomePageResponse(request.name, emptyList())
        }

        val html = app.get(mainUrl).text
        val blocks = extractNextData(html)

        val items = blocks.flatMap { content ->
            val isMovie = content.contains("\"contentType\":\"movies\"")
            val isSeries = content.contains("\"contentType\":\"series\"")

            val selected = when (request.data) {
                "filmler" -> isMovie
                "diziler", "efsane" -> isSeries
                else -> false
            }

            if (!selected) return@flatMap emptyList()

            val title = when (request.data) {
                "filmler" -> "Popüler Filmler"
                "diziler" -> "Yabancı Diziler"
                "efsane" -> "Efsane Diziler"
                else -> ""
            }

            if (!content.contains("\"title\":\"$title\"")) {
                return@flatMap emptyList()
            }

            extractItems(content).mapNotNull { item ->
                val itemTitle = item.path("title").asText("")
                val slug = item.path("slug").asText("")

                if (itemTitle.isBlank() || slug.isBlank()) {
                    return@mapNotNull null
                }

                val poster = item.path("poster_url").asText(null)

                val year = if (isMovie) {
                    item.path("year").takeIf { it.isInt }?.asInt()
                } else {
                    item.path("start_year").takeIf { it.isInt }?.asInt()
                }

                if (isMovie) {
                    newMovieSearchResponse(
                        itemTitle,
                        "$mainUrl/film/$slug",
                        TvType.Movie
                    ) {
                        this.posterUrl = poster
                        this.year = year
                    }
                } else {
                    newTvSeriesSearchResponse(
                        itemTitle,
                        "$mainUrl/dizi/$slug",
                        TvType.TvSeries
                    ) {
                        this.posterUrl = poster
                        this.year = year
                    }
                }
            }
        }

        return newHomePageResponse(request.name, items)
    }

    override suspend fun search(query: String): List<SearchResponse> {
        val encodedQuery = URLEncoder.encode(query, "UTF-8")
        val url = "$mainUrl/api/search?q=$encodedQuery&type=all&limit=12"

        val response = app.get(
            url,
            headers = mapOf(
                "Accept" to "application/json",
                "Referer" to "$mainUrl/"
            )
        )

        val root = mapper.readTree(response.text)

        if (!root.path("success").asBoolean(false)) {
            return emptyList()
        }

        return root.path("results").mapNotNull { item ->
            val title = item.path("title").asText("")
            val slug = item.path("slug").asText("")
            val type = item.path("content_type").asText("")
            val poster = item.path("poster_url").asText(null)

            if (title.isBlank() || slug.isBlank()) {
                return@mapNotNull null
            }

            when (type) {
                "movie" -> {
                    newMovieSearchResponse(
                        title,
                        "$mainUrl/film/$slug",
                        TvType.Movie
                    ) {
                        this.posterUrl = poster
                        this.year = item.path("year")
                            .takeIf { it.isInt }?.asInt()
                    }
                }

                "series" -> {
                    newTvSeriesSearchResponse(
                        title,
                        "$mainUrl/dizi/$slug",
                        TvType.TvSeries
                    ) {
                        this.posterUrl = poster
                        this.year = item.path("start_year")
                            .takeIf { it.isInt }?.asInt()
                    }
                }

                else -> null
            }
        }
    }

    override suspend fun load(url: String): LoadResponse? {
        val slug = url.trimEnd('/').substringAfterLast('/')

        return when {
            url.contains("/film/") -> loadMovie(url, slug)
            url.contains("/dizi/") -> loadSeries(url, slug)
            else -> null
        }
    }

    private suspend fun loadMovie(
        pageUrl: String,
        slug: String
    ): LoadResponse? {
        val html = app.get(
            pageUrl,
            headers = mapOf("Referer" to "$mainUrl/")
        ).text

        val blocks = extractNextData(html)

        val movie = blocks.firstNotNullOfOrNull { content ->
            if (!content.contains(slug)) {
                null
            } else {
                extractJsonObject(content, slug)
            }
        } ?: return null

        val title = movie.path("title").asText("")
        if (title.isBlank()) return null

        val parts = movie.path("parts")

        val players = parts.mapNotNull { part ->
            part.path("url").asText(null)
                ?.takeIf { it.isNotBlank() }
        }

        if (players.isEmpty()) return null

        val dataUrl = mapper.writeValueAsString(
            mapOf(
                "players" to players,
                "referer" to pageUrl
            )
        )

        return newMovieLoadResponse(
            title,
            pageUrl,
            TvType.Movie,
            dataUrl
        ) {
            this.posterUrl = movie.path("poster_url").asText(null)
            this.backgroundPosterUrl =
                movie.path("backdrop_url").asText(null)
            this.year = movie.path("year")
                .takeIf { it.isInt }?.asInt()
            this.plot = movie.path("description").asText(null)
            this.duration = movie.path("duration")
                .takeIf { it.isInt }?.asInt()
        }
    }

    private suspend fun loadSeries(
        pageUrl: String,
        slug: String
    ): LoadResponse? {
        val apiUrl = "$mainUrl/api/series/$slug/details"

        val response = app.get(
            apiUrl,
            headers = mapOf(
                "Accept" to "application/json",
                "Referer" to pageUrl
            )
        )

        val root = mapper.readTree(response.text)
        if (!root.path("success").asBoolean(false)) return null

        val data = root.path("data")
        val series = data.path("series")

        val title = series.path("title").asText("")
        if (title.isBlank()) return null

        val seasons = data.path("seasonsWithEpisodes")
        val episodes = mutableListOf<Episode>()
        val seasonNames = mutableListOf<SeasonData>()

        for (season in seasons) {
            val seasonNumber = season.path("season_number")
                .takeIf { it.isInt }?.asInt() ?: continue

            val seasonName = season.path("name")
                .asText("Sezon $seasonNumber")

            seasonNames.add(
                SeasonData(
                    seasonNumber,
                    seasonName,
                    seasonNumber
                )
            )

            for (ep in season.path("episodes")) {
                val episodeNumber = ep.path("episode_number")
                    .takeIf { it.isInt }?.asInt() ?: continue

                val embedUrl = ep.path("embed_player_url_1")
                    .asText("")

                if (embedUrl.isBlank()) continue

                val episodeTitle = ep.path("title_tr")
                    .asText(ep.path("title").asText("Bölüm $episodeNumber"))

                val episodePage =
                    "$mainUrl/dizi/$slug/sezon-$seasonNumber/bolum-$episodeNumber"

                val episodeData = mapper.writeValueAsString(
                    mapOf(
                        "players" to listOf(embedUrl),
                        "referer" to episodePage
                    )
                )

                episodes.add(
                    newEpisode(episodeData) {
                        this.name = episodeTitle
                        this.season = seasonNumber
                        this.episode = episodeNumber
                        this.posterUrl =
                            ep.path("thumbnail_url").asText(null)
                        this.description =
                            ep.path("overview").asText(null)
                        this.runTime =
                            ep.path("runtime").takeIf { it.isInt }?.asInt()
                    }
                )
            }
        }

        return newTvSeriesLoadResponse(
            title,
            pageUrl,
            TvType.TvSeries,
            episodes
        ) {
            this.posterUrl = series.path("poster_url").asText(null)
            this.backgroundPosterUrl =
                series.path("backdrop_url").asText(null)
            this.year = series.path("start_year")
                .takeIf { it.isInt }?.asInt()
            this.plot = series.path("description").asText(null)
            this.seasonNames = seasonNames
        }
    }

    private fun decryptPlayer(
        password: String,
        encrypted: JsonNode
    ): JsonNode {
        val ciphertext = Base64.getDecoder().decode(
            encrypted.path("ct").asText()
        )

        val salt = encrypted.path("s").asText()
            .chunked(2)
            .map { it.toInt(16).toByte() }
            .toByteArray()

        var derived = ByteArray(0)
        var block = ByteArray(0)

        val passwordBytes = password.toByteArray(Charsets.UTF_8)

        while (derived.size < 48) {
            val md5 = MessageDigest.getInstance("MD5")
            md5.update(block)
            md5.update(passwordBytes)
            md5.update(salt)
            block = md5.digest()
            derived += block
        }

        val key = derived.copyOfRange(0, 32)
        val iv = derived.copyOfRange(32, 48)

        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(
            Cipher.DECRYPT_MODE,
            SecretKeySpec(key, "AES"),
            IvParameterSpec(iv)
        )

        val plaintext = cipher.doFinal(ciphertext)
        return mapper.readTree(plaintext)
    }

    override suspend fun loadLinks(
        data: String,
        isCasting: Boolean,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit
    ): Boolean {
        val requestData = try {
            mapper.readTree(data)
        } catch (_: Exception) {
            return false
        }

        val players = requestData.path("players")
        val sourceReferer = requestData.path("referer").asText("")

        if (!players.isArray || players.isEmpty) return false

        var found = false

        for (playerNode in players) {
            val embedUrl = playerNode.asText("")
            if (embedUrl.isBlank()) continue

            try {
                val html = app.get(
                    embedUrl,
                    headers = mapOf(
                        "User-Agent" to userAgent,
                        "Referer" to sourceReferer
                    )
                ).text

                val regex = Regex(
                    """bePlayer\(\s*(['"])(.*?)\1\s*,\s*(['"])(.*?)\3""",
                    RegexOption.DOT_MATCHES_ALL
                )

                val match = regex.find(html) ?: continue

                val password = match.groupValues[2]
                val encrypted = mapper.readTree(match.groupValues[4])
                val playerData = decryptPlayer(password, encrypted)

                val videoUrl = playerData.path("video_location")
                    .asText("")

                if (videoUrl.isBlank()) continue

                val videoHeaders = mapOf(
                    "User-Agent" to userAgent,
                    "Referer" to embedUrl,
                    "Origin" to "https://vidmixi.com"
                )

                val link = newExtractorLink(
                    name,
                    name,
                    videoUrl,
                    ExtractorLinkType.M3U8
                ) {
                    this.referer = embedUrl
                    this.headers = videoHeaders
                    this.quality = Qualities.Unknown.value
                }

                callback(link)

                // Vidmixi altyazı adreslerini mutlak URL'ye çevir.
                val subtitles = playerData.path("strSubtitles")

                if (subtitles.isArray) {
                    for (subtitle in subtitles) {
                        val rawSubtitleUrl = sequenceOf(
                            "file", "url", "src", "subtitle_url"
                        ).map {
                            subtitle.path(it).asText("")
                        }.firstOrNull { it.isNotBlank() } ?: continue

                        val subtitleUrl = when {
                            rawSubtitleUrl.startsWith("http://") ||
                            rawSubtitleUrl.startsWith("https://") ->
                                rawSubtitleUrl

                            rawSubtitleUrl.startsWith("/") ->
                                "https://vidmixi.com$rawSubtitleUrl"

                            else ->
                                "https://vidmixi.com/$rawSubtitleUrl"
                        }

                        val subtitleLanguage = sequenceOf(
                            "label", "language", "lang", "name"
                        ).map {
                            subtitle.path(it).asText("")
                        }.firstOrNull { it.isNotBlank() }
                            ?: "Bilinmeyen"

                        val subtitleFile = SubtitleFile(
                            subtitleLanguage,
                            subtitleUrl
                        )

                        subtitleFile.headers = videoHeaders
                        subtitleCallback(subtitleFile)
                    }
                }

                found = true

            } catch (_: Exception) {
                continue
            }
        }

        return found
    }
}
