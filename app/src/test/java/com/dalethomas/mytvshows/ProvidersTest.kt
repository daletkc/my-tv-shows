package com.dalethomas.mytvshows

import com.dalethomas.mytvshows.domain.Services
import com.dalethomas.mytvshows.domain.WatchSource
import com.dalethomas.mytvshows.domain.appForProvider
import com.dalethomas.mytvshows.domain.autoPickFromSources
import com.dalethomas.mytvshows.domain.linkForApp
import com.dalethomas.mytvshows.domain.serviceForProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ProvidersTest {
    private fun svc(name: String) = Services.all.first { it.name == name }

    @Test fun netflixWithAdsIsNetflix() = assertEquals("Netflix", serviceForProvider("Netflix basic with Ads")?.name)
    @Test fun disneyPlus() = assertEquals("Disney+", serviceForProvider("Disney Plus")?.name)
    @Test fun maxIsHboMax() = assertEquals("HBO Max", serviceForProvider("Max")?.name)
    @Test fun hboMaxIsHboMax() = assertEquals("HBO Max", serviceForProvider("HBO Max")?.name)
    @Test fun primeVideo() = assertEquals("Prime Video", serviceForProvider("Amazon Prime Video")?.name)
    @Test fun appleTvPlusBothSpellings() {
        assertEquals("Apple TV", serviceForProvider("Apple TV Plus")?.name)
        assertEquals("Apple TV", serviceForProvider("AppleTV+")?.name)
    }
    @Test fun peacockPremium() = assertEquals("Peacock", serviceForProvider("Peacock Premium Plus")?.name)
    @Test fun youTubeTvIsNotYouTube() = assertEquals("YouTube TV", serviceForProvider("YouTube TV")?.name)

    @Test fun channelOffersIgnored() {
        assertNull(serviceForProvider("Paramount+ Amazon Channel"))
        assertNull(serviceForProvider("Max Roku Channel"))
        assertNull(serviceForProvider("HBO (Via Hulu)"))
    }

    @Test fun unknownProviderIsNull() = assertNull(serviceForProvider("fuboTV"))

    @Test fun otherInstalledAppMatchedByName() {
        val tubi = Services.otherApp("Tubi", "com.tubitv")
        assertEquals("com.tubitv", appForProvider("Tubi", listOf(tubi))?.packageName)
        assertNull(appForProvider("Netflix", listOf(tubi)))
    }

    @Test fun linkPicksMatchingSubSource() {
        val sources = listOf(
            WatchSource("Hulu", "buy", "https://www.hulu.com/buy"),
            WatchSource("HBO Max", "sub", "https://play.max.com/x"),
            WatchSource("Hulu", "sub", "https://www.hulu.com/watch/abc"),
        )
        assertEquals("https://www.hulu.com/watch/abc", linkForApp(sources, svc("Hulu").packageName))
        assertNull(linkForApp(sources, svc("Netflix").packageName))
    }

    @Test fun addPicksSingleInstalledSource() {
        val sources = listOf(WatchSource("Hulu", "sub", "u1"), WatchSource("HBO Max", "sub", "u2"), WatchSource("Hulu", "buy", "u3"))
        assertEquals("Hulu", autoPickFromSources(sources, listOf(svc("Hulu"), svc("Netflix")))?.name)
        assertNull(autoPickFromSources(sources, listOf(svc("Hulu"), svc("HBO Max"))))
        assertNull(autoPickFromSources(sources, listOf(svc("Netflix"))))
    }
}
