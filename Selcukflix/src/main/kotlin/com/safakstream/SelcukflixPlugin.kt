package com.safakstream

import com.lagradost.cloudstream3.plugins.BasePlugin
import com.lagradost.cloudstream3.plugins.CloudstreamPlugin

@CloudstreamPlugin
class SelcukflixPlugin : BasePlugin() {
    override fun load() {
        registerMainAPI(SelcukflixProvider())
    }
}
