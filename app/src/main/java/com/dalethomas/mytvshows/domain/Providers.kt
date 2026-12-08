package com.dalethomas.mytvshows.domain

import kotlinx.serialization.Serializable

/** One place a title streams, as Watchmode lists it. `type` is sub, free, tve, rent or buy. */
@Serializable
data class WatchSource(val name: String, val type: String, val webUrl: String?)

/** Watchmode source types that are included with a subscription or free (never rent or buy). */
private val INCLUDED_TYPES = setOf("sub", "free", "tve")

/**
 * The recognized service a provider or source name means, e.g. "Netflix basic with Ads" -> Netflix,
 * "Max" -> HBO Max. Null for channel offers bought through another service ("Paramount+ Amazon
 * Channel", "Max Roku Channel", "HBO (Via Hulu)") and for names that match no service or several.
 */
fun serviceForProvider(name: String): Service? {
    if (name.contains("channel", ignoreCase = true) || name.contains("(via", ignoreCase = true)) return null
    val normalized = name.replace("AppleTV", "Apple TV", ignoreCase = true)
    return Services.forPlatform(normalized).singleOrNull()
}

/**
 * The app on the TV a provider name means: a recognized service that is installed, or another
 * installed app whose name matches exactly (e.g. "Tubi").
 */
fun appForProvider(name: String, installed: List<Service>): Service? =
    serviceForProvider(name)?.let { s -> installed.firstOrNull { it.packageName == s.packageName } }
        ?: installed.firstOrNull { it.name.equals(name.trim(), ignoreCase = true) }

/** The web address of the title's page on this app, from Watchmode's sources. */
fun linkForApp(sources: List<WatchSource>, packageName: String): String? =
    sources.firstOrNull { s ->
        s.type in INCLUDED_TYPES && !s.webUrl.isNullOrBlank() && s.webUrl.startsWith("http") &&
            serviceForProvider(s.name)?.packageName == packageName
    }?.webUrl

/** The app to use without asking when a show is added: the one installed app Watchmode says carries it. */
fun autoPickFromSources(sources: List<WatchSource>, installed: List<Service>): Service? =
    sources.filter { it.type in INCLUDED_TYPES }
        .mapNotNull { s -> serviceForProvider(s.name)?.let { svc -> installed.firstOrNull { it.packageName == svc.packageName } } }
        .distinct()
        .singleOrNull()

/** Installed apps Watchmode says carry the title, for listing first when the app has to ask. */
fun appsFromSources(sources: List<WatchSource>, installed: List<Service>): List<Service> =
    sources.filter { it.type in INCLUDED_TYPES }
        .mapNotNull { s -> serviceForProvider(s.name)?.let { svc -> installed.firstOrNull { it.packageName == svc.packageName } } }
        .distinct()
