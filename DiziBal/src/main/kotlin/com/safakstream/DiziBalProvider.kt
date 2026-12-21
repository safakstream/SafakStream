package com.safakstream

import com.lagradost.cloudstream3.*
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.net.URLEncoder

class DiziBalProvider : MainAPI() {

    override var mainUrl = "https://dizibal.org"
    override var name = "DiziBal"
    override var lang = "tr"

    override val hasMainPage = true
    override val hasQuickSearch = false

    override val supportedTypes = setOf(
        TvType.Movie,
        TvType.TvSeries
    )

    override val mainPage = mainPageOf(
        "/filmler" to "Filmler",
        "/diziler" to "Diziler",
        "/animes" to "Animeler"
    )

    override suspend fun getMainPage(
        page: Int,
        request: MainPageRequest
    ): HomePageResponse {
        val baseUrl = fixUrl(request.data)
        val pageUrl = if (page > 1) {
            "$baseUrl?page=$page"
        } else {
            baseUrl
        }

        val document = app.get(pageUrl).document
        val items = parseCards(document)

        return newHomePageResponse(
            request.name,
            items,
            hasNext = items.size >= 20
        )
    }

    override suspend fun search(
        query: String
    ): List<SearchResponse>? {
        val cleanedQuery = query.trim()

        if (cleanedQuery.length < 2) {
            return emptyList()
        }

        val encodedQuery = URLEncoder.encode(
            cleanedQuery,
            "UTF-8"
        )

        val document = app.get(
            "$mainUrl/ara?q=$encodedQuery"
        ).document

        return parseCards(document)
    }

    override suspend fun load(url: String): LoadResponse? {
        val pageUrl = fixUrl(url)
        val document = app.get(pageUrl).document
        val schema = findMediaSchema(document) ?: return null

        val title = schema.optString("name")
            .takeIf { it.isNotBlank() }
            ?: return null

        val description = schema.optString("description")
            .takeIf { it.isNotBlank() }

        val poster = getImageUrl(schema)

        val year = schema.optString("datePublished")
            .ifBlank { schema.optString("startDate") }
            .take(4)
            .toIntOrNull()

        return when {
            hasSchemaType(schema, "Movie") -> {
                newMovieLoadResponse(
                    name = title,
                    url = pageUrl,
                    type = TvType.Movie,
                    dataUrl = pageUrl
                ) {
                    posterUrl = poster
                    plot = description
                    this.year = year
                }
            }

            hasSchemaType(schema, "TVSeries") -> {
                val episodes = parseEpisodes(
                    document = document,
                    seriesPoster = poster
                )

                newTvSeriesLoadResponse(
                    name = title,
                    url = pageUrl,
                    type = TvType.TvSeries,
                    episodes = episodes
                ) {
                    posterUrl = poster
                    plot = description
                    this.year = year
                }
            }

            else -> null
        }
    }

    private suspend fun parseEpisodes(
        document: Document,
        seriesPoster: String?
    ): List<Episode> {
        val result = mutableListOf<Episode>()
        val usedUrls = mutableSetOf<String>()

        val seasonLinks = document.select(
            "a[href*='?sezon=']"
        )

        val seasons = seasonLinks.mapNotNull { link ->
            val href = link.absUrl("href")
            val seasonNumber = Regex(
                """[?&]sezon=(\d+)"""
            ).find(href)?.groupValues?.getOrNull(1)?.toIntOrNull()

            if (seasonNumber == null) null
            else seasonNumber to href.substringBefore("#")
        }.distinctBy { it.first }

        for ((seasonNumber, seasonUrl) in seasons) {
            val seasonDocument = app.get(seasonUrl).document

            val episodeLinks = seasonDocument.select(
                "a[href*='/season/$seasonNumber/episode/']"
            )

            for (link in episodeLinks) {
                val episodeUrl = link.absUrl("href")
                    .ifBlank { fixUrl(link.attr("href")) }

                if (episodeUrl.isBlank() || !usedUrls.add(episodeUrl)) {
                    continue
                }

                val episodeNumber = Regex(
                    """/episode/(\d+)"""
                ).find(episodeUrl)
                    ?.groupValues
                    ?.getOrNull(1)
                    ?.toIntOrNull()
                    ?: continue

                val episodeTitle = link.selectFirst("p")
                    ?.text()
                    ?.trim()
                    ?.takeIf { it.isNotBlank() }
                    ?: "$episodeNumber. Bölüm"

                val episode = newEpisode(
                    url = episodeUrl,
                    initializer = {
                        name = episodeTitle
                        this.season = seasonNumber
                        this.episode = episodeNumber
                        posterUrl = seriesPoster
                    }
                )

                result.add(episode)
            }
        }

        return result
    }

    private fun parseCards(
        document: Document
    ): List<SearchResponse> {
        return document.select("a.group.block[href]")
            .mapNotNull { card ->
                val url = card.absUrl("href")
                    .ifBlank { card.attr("href") }

                val title = card.selectFirst("h3")
                    ?.text()
                    ?.trim()
                    ?.takeIf { it.isNotBlank() }
                    ?: return@mapNotNull null

                val poster = card.selectFirst("img")
                    ?.let {
                        it.absUrl("src").ifBlank {
                            it.attr("src")
                        }
                    }

                when {
                    url.contains("/movie/") -> {
                        newMovieSearchResponse(
                            title,
                            url,
                            TvType.Movie
                        ) {
                            posterUrl = poster
                        }
                    }

                    url.contains("/series/") ||
                    url.contains("/anime/") -> {
                        newTvSeriesSearchResponse(
                            title,
                            url,
                            TvType.TvSeries
                        ) {
                            posterUrl = poster
                        }
                    }

                    else -> null
                }
            }
    }

    private fun findMediaSchema(
        document: Document
    ): JSONObject? {
        val scripts = document.select(
            "script[type=application/ld+json]"
        )

        for (script in scripts) {
            val raw = script.data().ifBlank {
                script.html()
            }

            val parsed = runCatching {
                JSONTokener(raw).nextValue()
            }.getOrNull() ?: continue

            val roots = asJsonObjects(parsed)

            for (root in roots) {
                if (
                    hasSchemaType(root, "Movie") ||
                    hasSchemaType(root, "TVSeries")
                ) {
                    return root
                }

                val graph = asJsonObjects(
                    root.opt("@graph")
                )

                for (item in graph) {
                    if (
                        hasSchemaType(item, "Movie") ||
                        hasSchemaType(item, "TVSeries")
                    ) {
                        return item
                    }
                }
            }
        }

        return null
    }

    private fun hasSchemaType(
        schema: JSONObject,
        expected: String
    ): Boolean {
        return when (val type = schema.opt("@type")) {
            is String -> type == expected

            is JSONArray -> {
                (0 until type.length()).any {
                    type.optString(it) == expected
                }
            }

            else -> false
        }
    }

    private fun asJsonObjects(
        value: Any?
    ): List<JSONObject> {
        return when (value) {
            is JSONObject -> listOf(value)

            is JSONArray -> {
                (0 until value.length()).mapNotNull {
                    value.optJSONObject(it)
                }
            }

            else -> emptyList()
        }
    }

    private fun getImageUrl(
        schema: JSONObject
    ): String? {
        val image = schema.opt("image")

        val url = when (image) {
            is String -> image
            is JSONObject -> image.optString("url")
            is JSONArray -> {
                val first = image.opt(0)

                when (first) {
                    is String -> first
                    is JSONObject -> first.optString("url")
                    else -> null
                }
            }

            else -> null
        }

        return url?.takeIf {
            it.startsWith("http", ignoreCase = true)
        }
    }
}
