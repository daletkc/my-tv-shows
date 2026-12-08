package com.dalethomas.mytvshows.data

import com.dalethomas.mytvshows.domain.Pick
import com.dalethomas.mytvshows.domain.PickType
import com.dalethomas.mytvshows.domain.normalizeGenres
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * TMDB (free API key, non-commercial with attribution): movies and shows for the picks, their
 * US ratings, and where they stream in the US (provider data from JustWatch).
 */
object TmdbApi {
    private const val BASE = "https://api.themoviedb.org/3"
    private const val IMG = "https://image.tmdb.org/t/p"
    private val INCLUDED = "flatrate|free|ads"

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    val enabled: Boolean get() = ApiKeys.tmdb.isNotBlank()

    private fun PickType.path() = if (this == PickType.MOVIE) "movie" else "tv"

    @Serializable private data class IdOnly(val id: Long)
    @Serializable private data class Page(val results: List<IdOnly> = emptyList())
    @Serializable private data class Find(
        @SerialName("movie_results") val movies: List<IdOnly> = emptyList(),
        @SerialName("tv_results") val shows: List<IdOnly> = emptyList(),
    )
    @Serializable private data class Named(val id: Int = 0, val name: String = "")
    @Serializable private data class GenreList(val genres: List<Named> = emptyList())
    @Serializable private data class ProviderName(
        @SerialName("provider_id") val id: Int = 0,
        @SerialName("provider_name") val name: String = "",
    )
    @Serializable private data class ProviderList(val results: List<ProviderName> = emptyList())
    @Serializable private data class RegionOffers(
        val flatrate: List<ProviderName> = emptyList(),
        val free: List<ProviderName> = emptyList(),
        val ads: List<ProviderName> = emptyList(),
    )
    @Serializable private data class Offers(val results: Map<String, RegionOffers> = emptyMap())
    @Serializable private data class Certification(val certification: String = "", val type: Int = 0)
    @Serializable private data class CountryDates(
        @SerialName("iso_3166_1") val country: String = "",
        @SerialName("release_dates") val dates: List<Certification> = emptyList(),
    )
    @Serializable private data class ReleaseDates(val results: List<CountryDates> = emptyList())
    @Serializable private data class CountryRating(@SerialName("iso_3166_1") val country: String = "", val rating: String = "")
    @Serializable private data class ContentRatings(val results: List<CountryRating> = emptyList())
    @Serializable private data class Keywords(val keywords: List<Named> = emptyList(), val results: List<Named> = emptyList())
    @Serializable private data class ExternalIds(@SerialName("imdb_id") val imdb: String? = null)

    @Serializable
    private data class Details(
        val id: Long,
        val title: String? = null,
        val name: String? = null,
        @SerialName("release_date") val releaseDate: String? = null,
        @SerialName("first_air_date") val firstAirDate: String? = null,
        val runtime: Int? = null,
        @SerialName("number_of_seasons") val seasons: Int? = null,
        @SerialName("poster_path") val poster: String? = null,
        @SerialName("backdrop_path") val backdrop: String? = null,
        val overview: String = "",
        val genres: List<Named> = emptyList(),
        val adult: Boolean = false,
        @SerialName("imdb_id") val imdb: String? = null,
        @SerialName("release_dates") val releaseDates: ReleaseDates? = null,
        @SerialName("content_ratings") val contentRatings: ContentRatings? = null,
        @SerialName("watch/providers") val offers: Offers? = null,
        val keywords: Keywords? = null,
        @SerialName("external_ids") val externalIds: ExternalIds? = null,
    )

    /** The TMDB movie or show for an IMDb id. */
    suspend fun findByImdb(imdb: String): Pair<PickType, Long>? {
        val f = get(url("/find/$imdb").addQueryParameter("external_source", "imdb_id").build(), Find.serializer())
        return f.shows.firstOrNull()?.let { PickType.SHOW to it.id } ?: f.movies.firstOrNull()?.let { PickType.MOVIE to it.id }
    }

    /** TMDB's "if you liked this" titles of the same type. */
    suspend fun recommendations(type: PickType, id: Long): List<Long> =
        get(url("/${type.path()}/$id/recommendations").build(), Page.serializer()).results.map { it.id }

    /** Popular titles in these genres (any of them) on these providers in the US. */
    suspend fun discover(type: PickType, genreIds: List<Int>, providerIds: List<Int>, page: Int = 1): List<Long> {
        val b = url("/discover/${type.path()}")
            .addQueryParameter("watch_region", "US")
            .addQueryParameter("with_watch_monetization_types", INCLUDED)
            .addQueryParameter("sort_by", "popularity.desc")
            .addQueryParameter("include_adult", "false")
            .addQueryParameter("page", page.toString())
        if (genreIds.isNotEmpty()) b.addQueryParameter("with_genres", genreIds.joinToString("|"))
        if (providerIds.isNotEmpty()) b.addQueryParameter("with_watch_providers", providerIds.joinToString("|"))
        if (type == PickType.MOVIE) b.addQueryParameter("certification_country", "US").addQueryParameter("certification.lte", "PG-13")
        return get(b.build(), Page.serializer()).results.map { it.id }
    }

    private val providerCache = HashMap<PickType, Map<String, Int>>()
    private val genreCache = HashMap<PickType, Map<String, Int>>()

    /** US provider name -> TMDB provider id. */
    suspend fun providerIds(type: PickType): Map<String, Int> = providerCache[type] ?: get(
        url("/watch/providers/${type.path()}").addQueryParameter("watch_region", "US").build(), ProviderList.serializer(),
    ).results.associate { it.name to it.id }.also { providerCache[type] = it }

    /** Genre name (as TMDB spells it for this type) -> TMDB genre id. */
    suspend fun genreIds(type: PickType): Map<String, Int> = genreCache[type] ?: get(
        url("/genre/${type.path()}/list").build(), GenreList.serializer(),
    ).genres.associate { it.name to it.id }.also { genreCache[type] = it }

    /** Everything a pick needs, in one call. Null for adult titles. */
    suspend fun details(type: PickType, id: Long): Pick? {
        val append = if (type == PickType.MOVIE) "release_dates,watch/providers,keywords,external_ids"
            else "content_ratings,watch/providers,keywords,external_ids"
        val d = get(url("/${type.path()}/$id").addQueryParameter("append_to_response", append).build(), Details.serializer())
        if (d.adult) return null
        val rating = when (type) {
            // Prefer the theatrical rating (type 3), then any US certification.
            PickType.MOVIE -> d.releaseDates?.results?.firstOrNull { it.country == "US" }?.dates
                ?.filter { it.certification.isNotBlank() }
                ?.let { c -> (c.firstOrNull { it.type == 3 } ?: c.firstOrNull())?.certification }
            PickType.SHOW -> d.contentRatings?.results?.firstOrNull { it.country == "US" }?.rating?.takeIf { it.isNotBlank() }
        }
        val us = d.offers?.results?.get("US")
        val providers = us?.let { (it.flatrate + it.free + it.ads).map { p -> p.name } }.orEmpty().distinct()
        val length = when (type) {
            PickType.MOVIE -> d.runtime?.takeIf { it > 0 }?.let { m -> if (m >= 60) "${m / 60}h ${m % 60}m" else "${m}m" }
            PickType.SHOW -> d.seasons?.takeIf { it > 0 }?.let { if (it == 1) "1 season" else "$it seasons" }
        }
        return Pick(
            tmdbId = d.id,
            type = type,
            title = d.title ?: d.name ?: return null,
            year = (d.releaseDate ?: d.firstAirDate)?.take(4)?.takeIf { it.length == 4 },
            rating = rating,
            length = length,
            posterUrl = d.poster?.let { "$IMG/w342$it" },
            backdropUrl = d.backdrop?.let { "$IMG/w1280$it" },
            overview = d.overview,
            genres = normalizeGenres(d.genres.map { it.name }),
            keywordIds = (d.keywords?.keywords.orEmpty() + d.keywords?.results.orEmpty()).map { it.id },
            providers = providers,
            imdbId = d.imdb ?: d.externalIds?.imdb,
        )
    }

    private fun url(path: String): HttpUrl.Builder =
        "$BASE$path".toHttpUrl().newBuilder().addQueryParameter("api_key", ApiKeys.tmdb).addQueryParameter("language", "en-US")

    private suspend fun <T> get(url: HttpUrl, serializer: kotlinx.serialization.KSerializer<T>): T = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(url).header("User-Agent", "MyTvShows-AndroidTV").build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("TMDB HTTP ${response.code}")
            FeedParser.json.decodeFromString(serializer, response.body?.string().orEmpty())
        }
    }
}
