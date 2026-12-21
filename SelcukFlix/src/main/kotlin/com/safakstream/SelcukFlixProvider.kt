package com.safakstream

import com.lagradost.cloudstream3.*
import org.jsoup.nodes.Document
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.net.URLEncoder
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.loadExtractor

class SelcukFlixProvider : MainAPI() {
    override var mainUrl = "https://selcukflix.app"
    override var name = "SelcukFlix"
    override var lang = "tr"

    override val hasMainPage = true
    override val hasQuickSearch = false

    override val supportedTypes = setOf(
        TvType.Movie,
        TvType.TvSeries
    )

    override val mainPage = mainPageOf(
        "/film-izle" to "Filmler",
        "/dizi-izle" to "Diziler"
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
            hasNext = items.size >= 30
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

        val searchUrl = "$mainUrl/arama-yap?s=$encodedQuery"
        val document = app.get(searchUrl).document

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
            .take(4)
            .toIntOrNull()

        val duration = parseDuration(
            schema.optString("timeRequired")
        )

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
                    this.duration = duration
                }
            }

            hasSchemaType(schema, "TVSeries") -> {
                val episodes = parseEpisodes(schema, poster)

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

    override suspend fun loadLinks(
        data: String,
        isCasting: Boolean,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit
    ): Boolean {
        val pageUrl = fixUrl(data)
        val html = app.get(pageUrl).text

        val iframeUrl = decryptPlayerUrl(html)
            ?: return false

        return loadExtractor(
            fixUrl(iframeUrl),
            pageUrl,
            subtitleCallback,
            callback
        )
    }

    private fun decryptPlayerUrl(html: String): String? {
        val normalizedHtml = html.replace("\\\"", "\"")

        val pattern = Regex(
            "\"ciphertext\"\\s*:\\s*\"([^\"]+)\"\\s*,\\s*\"iv\"\\s*:\\s*\"([^\"]+)\"\\s*,\\s*\"salt\"\\s*:\\s*\"([^\"]+)\"\\s*}\\s*,\\s*\"k\"\\s*:\\s*\"([^\"]+)\"",
            RegexOption.DOT_MATCHES_ALL
        )

        val match = pattern.find(normalizedHtml)
            ?: pattern.find(html)
            ?: return null

        val ciphertext = match.groupValues[1]
        val iv = hexToBytes(match.groupValues[2])
        val salt = hexToBytes(match.groupValues[3])
        val password = match.groupValues[4]

        return runCatching {
            val key = pbkdf2Sha512(
                password.toByteArray(Charsets.UTF_8),
                salt,
                iterations = 999,
                keyLength = 32
            )

            val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")

            cipher.init(
                Cipher.DECRYPT_MODE,
                SecretKeySpec(key, "AES"),
                IvParameterSpec(iv)
            )

            val decrypted = cipher.doFinal(
                base64DecodeArray(ciphertext)
            )

            String(decrypted, Charsets.UTF_8).trim()
        }.getOrNull()?.takeIf {
            it.startsWith("//") || it.startsWith("https://")
        }
    }

    private fun hexToBytes(hex: String): ByteArray {
        require(hex.length % 2 == 0)

        return ByteArray(hex.length / 2) { index ->
            hex.substring(index * 2, index * 2 + 2)
                .toInt(16)
                .toByte()
        }
    }

    private fun pbkdf2Sha512(
        password: ByteArray,
        salt: ByteArray,
        iterations: Int,
        keyLength: Int
    ): ByteArray {
        require(iterations > 0)
        require(keyLength > 0)

        val mac = Mac.getInstance("HmacSHA512")
        mac.init(SecretKeySpec(password, "HmacSHA512"))

        val hashLength = mac.macLength
        val blockCount = (keyLength + hashLength - 1) / hashLength
        val output = ByteArray(blockCount * hashLength)

        for (block in 1..blockCount) {
            val blockInput = ByteArray(salt.size + 4)
            salt.copyInto(blockInput)

            blockInput[salt.size] = (block ushr 24).toByte()
            blockInput[salt.size + 1] = (block ushr 16).toByte()
            blockInput[salt.size + 2] = (block ushr 8).toByte()
            blockInput[salt.size + 3] = block.toByte()

            var u = mac.doFinal(blockInput)
            val result = u.copyOf()

            for (iteration in 1 until iterations) {
                u = mac.doFinal(u)

                for (index in result.indices) {
                    result[index] = (
                        result[index].toInt() xor u[index].toInt()
                    ).toByte()
                }
            }

            System.arraycopy(
                result,
                0,
                output,
                (block - 1) * hashLength,
                hashLength
            )
        }

        return output.copyOf(keyLength)
    }

    private fun findMediaSchema(document: Document): JSONObject? {
        val schemas = document.select(
            "script[type=application/ld+json]"
        )

        for (script in schemas) {
            val raw = script.data().ifBlank {
                script.html()
            }

            val parsed = runCatching {
                JSONTokener(raw).nextValue()
            }.getOrNull() ?: continue

            val roots = when (parsed) {
                is JSONObject -> listOf(parsed)
                is JSONArray -> asJsonObjects(parsed)
                else -> emptyList()
            }

            for (root in roots) {
                if (
                    hasSchemaType(root, "Movie") ||
                    hasSchemaType(root, "TVSeries")
                ) {
                    return root
                }

                val graph = asJsonObjects(root.opt("@graph"))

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

    private fun parseEpisodes(
        schema: JSONObject,
        seriesPoster: String?
    ): List<Episode> {
        val result = mutableListOf<Episode>()
        val usedUrls = mutableSetOf<String>()

        val seasons = asJsonObjects(
            schema.opt("containsSeason")
        )

        seasons.forEachIndexed { seasonIndex, season ->
            val seasonUrl = season.optString("url")

            val seasonNumber = Regex(
                """/sezon-(\d+)"""
            ).find(seasonUrl)
                ?.groupValues
                ?.getOrNull(1)
                ?.toIntOrNull()
                ?: seasonIndex + 1

            val seasonEpisodes = asJsonObjects(
                season.opt("episode")
            )

            seasonEpisodes.forEachIndexed { episodeIndex, item ->
                val rawUrl = item.optString("url")

                if (rawUrl.isBlank()) {
                    return@forEachIndexed
                }

                val episodeUrl = fixUrl(rawUrl)

                if (!usedUrls.add(episodeUrl)) {
                    return@forEachIndexed
                }

                val episodeNumber = item.optInt(
                    "episodeNumber",
                    episodeIndex + 1
                ).takeIf { it > 0 } ?: episodeIndex + 1

                val episodeTitle = item.optString("name")
                    .takeIf { it.isNotBlank() }
                    ?: "$episodeNumber. Bölüm"

                val episode = newEpisode(
                    url = episodeUrl,
                    initializer = {
                        name = episodeTitle
                        this.season = seasonNumber
                        this.episode = episodeNumber
                        posterUrl = seriesPoster

                        item.optString("description")
                            .takeIf { it.isNotBlank() }
                            ?.let { this.description = it }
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
        return document.select("a.tc[href]").mapNotNull { card ->
            val url = card.attr("href")

            val title = card.selectFirst(".tt")
                ?.text()
                ?.trim()
                ?: return@mapNotNull null

            if (title.isBlank()) {
                return@mapNotNull null
            }

            val poster = card.selectFirst("img")
                ?.let {
                    it.absUrl("src").ifBlank {
                        it.attr("src")
                    }
                }

            when {
                url.startsWith("/film/") -> {
                    newMovieSearchResponse(
                        name = title,
                        url = url
                    ) {
                        posterUrl = poster
                    }
                }

                url.startsWith("/dizi/") -> {
                    newTvSeriesSearchResponse(
                        name = title,
                        url = url
                    ) {
                        posterUrl = poster
                    }
                }

                else -> null
            }
        }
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

    private fun parseDuration(
        value: String
    ): Int? {
        val match = Regex(
            """PT(?:(\d+)H)?(?:(\d+)M)?(?:(\d+(?:\.\d+)?)S)?"""
        ).matchEntire(value)
            ?: return null

        val hours = match.groupValues[1].toIntOrNull() ?: 0
        val minutes = match.groupValues[2].toIntOrNull() ?: 0
        val seconds = match.groupValues[3].toDoubleOrNull() ?: 0.0

        return (
            hours * 60 +
            minutes +
            if (seconds > 0) 1 else 0
        ).takeIf { it > 0 }
    }
}
