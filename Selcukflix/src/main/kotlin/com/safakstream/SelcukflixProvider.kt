package com.safakstream

import com.lagradost.cloudstream3.*
import com.lagradost.cloudstream3.utils.*
import org.jsoup.Jsoup
import org.jsoup.nodes.Document

class SelcukflixProvider : MainAPI() {

    override var mainUrl = "https://selcukflix.app"
    override var name = "Selcukflix"
    override val lang = "tr"

    override val supportedTypes = setOf(
        TvType.Movie,
        TvType.TvSeries
    )

    private fun getDocument(url: String): Document {
        return app.get(
            url,
            headers = mapOf(
                "User-Agent" to "Mozilla/5.0 (Linux; Android 12) AppleWebKit/537.36 Chrome/120.0.0.0 Mobile Safari/537.36"
            )
        ).document
    }

    override suspend fun search(query: String): List<SearchResponse> {
        val results = mutableListOf<SearchResponse>()

        val searchUrls = listOf(
            "$mainUrl/film-izle?s=${query.replace(" ", "%20")}",
            "$mainUrl/arama-yap?s=${query.replace(" ", "%20")}"
        )

        for (url in searchUrls) {
            try {
                val document = getDocument(url)

                for (card in document.select("a.tc")) {
                    val href = card.attr("href")
                    val title = card.selectFirst(".tt")?.text()?.trim()
                        ?: continue

                    val poster = card.selectFirst("img")?.let {
                        it.attr("src").ifBlank { it.attr("data-src") }
                    }

                    if (href.isBlank()) continue

                    val fullUrl = if (href.startsWith("http")) {
                        href
                    } else {
                        "$mainUrl$href"
                    }

                    val isMovie = href.startsWith("/film/")

                    val response = if (isMovie) {
                        newMovieSearchResponse(
                            title,
                            fullUrl,
                            TvType.Movie
                        ) {
                            this.posterUrl = poster
                        }
                    } else {
                        newTvSeriesSearchResponse(
                            title,
                            fullUrl,
                            TvType.TvSeries
                        ) {
                            this.posterUrl = poster
                        }
                    }

                    if (results.none { it.url == fullUrl }) {
                        results.add(response)
                    }
                }
            } catch (e: Exception) {
                continue
            }
        }

        return results
    }

    override suspend fun load(url: String): LoadResponse? {
        return try {
            val document = getDocument(url)

            val jsonLd = document.select("script[type=application/ld+json]")
                .firstOrNull { script ->
                    script.data().contains("\"name\"")
                }?.data()

            val json = jsonLd?.let {
                try {
                    com.fasterxml.jackson.module.kotlin.jacksonObjectMapper()
                        .readTree(it)
                } catch (e: Exception) {
                    null
                }
            }

            val title = json?.get("name")?.asText()
                ?: document.title().substringBefore(" izle").trim()

            val poster = json?.get("image")?.asText()
                ?: document.selectFirst("meta[property=og:image]")?.attr("content")

            val description = json?.get("description")?.asText()
                ?: document.selectFirst("meta[name=description]")?.attr("content")

            if (url.contains("/film/")) {
                newMovieLoadResponse(
                    title,
                    url,
                    TvType.Movie,
                    url
                ) {
                    this.posterUrl = poster
                    this.plot = description
                }
            } else {
                val episodes = mutableListOf<Episode>()

                val seasons = json?.get("containsSeason")

                if (seasons != null && seasons.isArray) {
                    for (season in seasons) {
                        val seasonNumber =
                            season.get("seasonNumber")?.asInt() ?: 1

                        val seasonEpisodes = season.get("episode")

                        if (seasonEpisodes != null && seasonEpisodes.isArray) {
                            for (episode in seasonEpisodes) {
                                val episodeUrl = episode.get("url")?.asText()
                                    ?: continue

                                val episodeTitle =
                                    episode.get("name")?.asText()
                                        ?: "Bölüm"

                                val episodeNumber =
                                    episode.get("episodeNumber")?.asInt()

                                episodes.add(
                                    newEpisode(episodeUrl) {
                                        name = episodeTitle
                                        season = seasonNumber
                                        episode = episodeNumber
                                    }
                                )
                            }
                        }
                    }
                }

                newTvSeriesLoadResponse(
                    title,
                    url,
                    TvType.TvSeries,
                    episodes
                ) {
                    this.posterUrl = poster
                    this.plot = description
                }
            }
        } catch (e: Exception) {
            null
        }
    }

    override suspend fun loadLinks(
        data: String,
        isCasting: Boolean,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit
    ): Boolean {
        // Oynatıcı bağlantısı ayrı olarak geliştirilecek.
        return false
    }
}
