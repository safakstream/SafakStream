pluginManagement {
    repositories {
        gradlePluginPortal()
        mavenCentral()
        maven("https://jitpack.io")
    }
    resolutionStrategy {
        eachPlugin {
            if (requested.id.id == "com.lagradost.cloudstream3.gradle") {
                useModule("com.github.recloudstream:gradle:master-SNAPSHOT")
            }
        }
    }
}
rootProject.name = "SafakStream"
include(":MahsunSports")
include(":SelcukFlix")

include(":DiziBal")
