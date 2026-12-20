package com.safakstream

import com.lagradost.cloudstream3.plugins.BasePlugin
import com.lagradost.cloudstream3.plugins.CloudstreamPlugin

@CloudstreamPlugin
class MahsunSportsPlugin : BasePlugin() {
    override var name = "MahsunSports"
    override var description = "MahsunSports - Canlı spor yayınları"
    override var authors = listOf("safakstream")
    override var tvTypes = listOf(com.lagradost.cloudstream3.TvType.Live)
    override var lang = "tr"
    override var iconUrl = "https://mahsunsports66.xyz/favicon.ico"
    override var siteUrl = "https://mahsunsports66.xyz"

    override fun load(context: android.content.Context) {
        // Eklenti yüklendiğinde çalışacak kod (şimdilik boş)
    }

    override fun getProvides(): List<com.lagradost.cloudstream3.MainAPI> {
        return listOf(MahsunSportsProvider())
    }
}
