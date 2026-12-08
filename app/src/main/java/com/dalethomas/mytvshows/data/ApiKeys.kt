package com.dalethomas.mytvshows.data

import com.dalethomas.mytvshows.BuildConfig

/** Keys from local.properties, built into the app. Empty when missing; the features that need one then switch off. */
object ApiKeys {
    val tmdb: String get() = BuildConfig.TMDB_KEY
    val watchmode: String get() = BuildConfig.WATCHMODE_KEY
    val anthropic: String get() = BuildConfig.ANTHROPIC_KEY
}
