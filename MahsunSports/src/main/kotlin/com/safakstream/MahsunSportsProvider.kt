package com.safakstream

import com.fasterxml.jackson.core.JsonParser
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.readValue
import com.fasterxml.jackson.module.kotlin.registerKotlinModule
import com.lagradost.cloudstream3.*
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import com.lagradost.cloudstream3.utils.Qualities

class MahsunSportsProvider : MainAPI() {
    override var mainUrl = "https://mahsunsports66.xyz"
    override var name = "MahsunSports"
    override var lang = "tr"
    override val hasMainPage = true
    override val hasQuickSearch = true
    override val supportedTypes = setOf(TvType.Live)

    private val scriptUrl = "https://chatang0.com/script4.js"
    private val baseUrls = listOf(
        "https://andro.lordy299.click/checklist/",
        "https://andro.fatherhasarrived.site/checklist/",
        "https://andro.lordy265.click/checklist/",
        "https://andro.lordy267.click/checklist/"
    )

    // Yedek poster (site logosu)
    private val defaultPoster = "https://mahsunsports66.xyz/favicon.ico"

    private val mapper = ObjectMapper().registerKotlinModule().apply {
        configure(JsonParser.Feature.ALLOW_UNQUOTED_FIELD_NAMES, true)
    }

    override val mainPage = mainPageOf(
        "hepsi" to "Tüm Maçlar",
        "futbol" to "Futbol",
        "basketbol" to "Basketbol",
        "voleybol" to "Voleybol",
        "tenis" to "Tenis",
        "tv" to "TV Kanalları"
    )

    override suspend fun getMainPage(page: Int, request: MainPageRequest): HomePageResponse {
        val script = app.get(scriptUrl).text
        val items = when (request.data) {
            "futbol" -> parseItems(script, "futbolMatches")
            "basketbol" -> parseItems(script, "basketbolMatches")
            "voleybol" -> parseItems(script, "voleybolMatches")
            "tenis" -> parseItems(script, "tenisMatches")
            "tv" -> parseItems(script, "channels")
            "hepsi" -> parseItems(script, "karsilasmalar")
            else -> emptyList()
        }
        return newHomePageResponse(request.name, items)
    }

    override suspend fun search(query: String): List<SearchResponse>? {
        if (query.length < 2) return null
        val script = app.get(scriptUrl).text
        val all = parseItems(script, "karsilasmalar") + parseItems(script, "channels")
        return all.filter { it.name.contains(query, ignoreCase = true) }
    }

    override suspend fun load(url: String): LoadResponse {
        // URL'den id'yi çıkarıp başlık olarak kullanıyoruz
        val id = Regex("""[?&]id=([^&]+)""").find(url)?.groupValues?.get(1) ?: "Canlı Yayın"
        return newLiveStreamLoadResponse(
            name = id,
            url = url,
            dataUrl = url,
            posterUrl = defaultPoster
        )
    }

    private fun parseItems(script: String, varName: String): List<SearchResponse> {
        val regex = Regex("""(?:const|var|let)\s+$varName\s*=\s*(\[[\s\S]*?\]);""")
        val json = regex.find(script)?.groupValues?.get(1) ?: return emptyList()
        val list = mapper.readValue<List<Map<String, Any?>>>(json)
        return list.mapNotNull { item ->
            val title = item["title"] as? String ?: return@mapNotNull null
            val url = item["url"] as? String ?: return@mapNotNull null
            val time = item["time"] as? String
            val displayName = if (!time.isNullOrBlank()) "$time · $title" else title
            newLiveSearchResponse(
                name = displayName,
                url = url,
                type = TvType.Live,
                posterUrl = defaultPoster
            )
        }
    }

    override suspend fun loadLinks(
        data: String,
        isCasting: Boolean,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit
    ): Boolean {
        val id = Regex("""[?&]id=([^&]+)""").find(data)?.groupValues?.get(1) ?: return false

        val paths = mutableListOf<String>()
        if (id == "androstreamlivebs1" || id == "facebooklivebs1") {
            paths.add("$id.m3u8")
            paths.add("mahsuntok.m3u8")
        } else {
            paths.add("$id.m3u8")
        }

        for (path in paths) {
            for (base in baseUrls) {
                val m3u8Url = base + path
                try {
                    val response = app.get(m3u8Url)
                    if (response.isSuccessful && response.text.contains("#EXTM3U")) {
                        callback.invoke(
                            ExtractorLink(
                                source = this.name,
                                name = this.name,
                                url = m3u8Url,
                                referer = "",
                                type = ExtractorLinkType.M3U8,
                                quality = Qualities.Unknown.value
                            )
                        )
                        return true
                    }
                } catch (_: Exception) {
                }
            }
        }
        return false
    }
}
