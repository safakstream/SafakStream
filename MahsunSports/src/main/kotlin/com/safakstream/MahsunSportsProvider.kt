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

    // Siyah arka plan, turuncu MahsunSports yazısı
    private val defaultPoster = "https://placehold.co/600x900/000000/FF8C00.png?text=MahsunSports&font=montserrat"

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

    private val categoryMap = mapOf(
        "futbol" to "futbolMatches",
        "basketbol" to "basketbolMatches",
        "voleybol" to "voleybolMatches",
        "tenis" to "tenisMatches",
        "tv" to "channels",
        "hepsi" to "karsilasmalar"
    )

    private fun encodeMeta(text: String): String {
        return android.util.Base64.encodeToString(
            text.toByteArray(Charsets.UTF_8),
            android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING
        )
    }

    private fun decodeMeta(text: String): String {
        return try {
            String(
                android.util.Base64.decode(text, android.util.Base64.URL_SAFE),
                Charsets.UTF_8
            )
        } catch (_: Exception) {
            text
        }
    }

    override suspend fun getMainPage(page: Int, request: MainPageRequest): HomePageResponse {
        val script = app.get(scriptUrl).text
        val varName = categoryMap[request.data]
        val items = if (varName != null) parseItems(script, varName) else emptyList()
        return newHomePageResponse(request.name, items)
    }

    override suspend fun search(query: String): List<SearchResponse>? {
        if (query.length < 2) return null
        val script = app.get(scriptUrl).text
        val all = parseItems(script, "karsilasmalar") + parseItems(script, "channels")
        return all.filter { it.name.contains(query, ignoreCase = true) }
    }

    override suspend fun load(url: String): LoadResponse {
        val id = Regex("""[?&]id=([^&]+)""").find(url)?.groupValues?.get(1) ?: "Canlı Yayın"
        val title = Regex("""[?&]t=([^&]+)""").find(url)?.groupValues?.get(1)?.let { decodeMeta(it) } ?: id
        val plot = Regex("""[?&]p=([^&]+)""").find(url)?.groupValues?.get(1)?.let { decodeMeta(it) }
            ?: "MahsunSports canlı spor yayını"

        val response = newLiveStreamLoadResponse(
            name = title,
            url = url,
            dataUrl = url
        )
        response.posterUrl = defaultPoster
        response.plot = plot
        return response
    }

    private fun parseItems(script: String, varName: String): List<SearchResponse> {
        val regex = Regex("""(?:const|var|let)\s+$varName\s*=\s*(\[[\s\S]*?\]);""")
        val json = regex.find(script)?.groupValues?.get(1) ?: return emptyList()
        val list = mapper.readValue<List<Map<String, Any?>>>(json)
        val isChannel = varName == "channels"

        return list.mapNotNull { item ->
            val title = item["title"] as? String ?: return@mapNotNull null
            val url = item["url"] as? String ?: return@mapNotNull null
            val time = item["time"] as? String
            val league = item["league"] as? String
            val live = (item["live"] as? Boolean) ?: isChannel

            val displayName = if (!time.isNullOrBlank()) "$time · $title" else title

            val plotParts = mutableListOf<String>()
            if (isChannel) {
                plotParts.add("Kategori: 7/24 TV Kanalı")
                plotParts.add("Durum: CANLI")
            } else {
                if (!time.isNullOrBlank()) plotParts.add("Saat: $time")
                if (!league.isNullOrBlank()) plotParts.add("Lig: $league")
                plotParts.add(if (live) "Durum: CANLI" else "Durum: Bekliyor")
            }
            val plotText = plotParts.joinToString(" • ")

            val fullUrl = "$url&t=${encodeMeta(displayName)}&p=${encodeMeta(plotText)}"
            val response = newLiveSearchResponse(
                name = displayName,
                url = fullUrl,
                type = TvType.Live
            )
            response.posterUrl = defaultPoster
            response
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
