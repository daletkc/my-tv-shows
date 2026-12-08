# Picked for You + Open the Show Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Buttons open a show's own page in its streaming app, and Home gains "Shows Picked for You" and "Movies Picked for You" rows that learn from the family's ratings.

**Architecture:** Pure Kotlin domain code (provider matching, taste scoring, filters, ranking, Claude-answer validation) is unit-tested without Android. Thin `data/` clients call Watchmode, TMDB and Claude (Haiku 5.5), with results cached in JSON files in app storage, like `BackdropRepository`. The UI adds two rows, a pick hero and a "Seen it" panel to the existing Home.

**Tech Stack:** Kotlin, Compose for TV, kotlinx.serialization, OkHttp 4.12, Coil, `com.anthropic:anthropic-java`, JUnit 4.

**Spec:** `docs/superpowers/specs/2026-12-06-picks-and-open-show-design.md`

## Global Constraints

- Builds on the existing app; `files/user.json` is only changed through the existing `UserRepository` methods.
- JDK 17, AGP 8.7, Gradle 8.11, minSdk 26, targetSdk 35. Enable `buildFeatures { buildConfig = true }`.
- Keys are read from `local.properties` as `tmdb.key`, `watchmode.key`, `anthropic.key` and exposed as `BuildConfig.TMDB_KEY`, `BuildConfig.WATCHMODE_KEY`, `BuildConfig.ANTHROPIC_KEY` (empty string when missing). Never commit `local.properties`.
- Any missing key degrades the feature without an error:
  - no Watchmode key: buttons behave as today;
  - no TMDB key: no pick rows;
  - no Claude key: rules-only picks.
- UI text: plain words, no em dashes.
- Picks are only for US availability with a subscription, for free, or free with ads (`flatrate`, `free`, `ads`). Never rent or buy.
- Age rules:
  - Movies: G and PG always allowed. PG-13 only when Claude picked it. R, NC-17, NR and unrated never.
  - TV: TV-Y, TV-Y7, TV-Y7-FV, TV-G and TV-PG always allowed. TV-14 only when Claude picked it. TV-MA and unrated never.
- Taste weights: Loved +3, Liked +2, Watching +1, Waiting for new season +1, To watch +1, Want to watch +1, Meh -1, Not for us -2. Removed from list: 0 (excluded only). The other type borrows at half weight.
- Batch: up to 8 shows and 8 movies. Shortlist: 50 per type for Claude. Skipped picks are excluded for 3 days. A new batch is made when the current one is over 12 hours old (on app start or return), and on Refresh.
- Claude call:
  - model `claude-haiku-5-5`, `output_config.effort = medium`, structured output (JSON schema);
  - on `stop_reason == refusal`, an error or a missing key: rules-only for that batch.
- Pick links (Watchmode) are fetched only when Watch is pressed. List-show links are cached for 30 days in `files/links.json`.
- Credit line in the Home footer and README: "Movie and show info from TMDB. Streaming availability from JustWatch via TMDB. Links from Watchmode."

## Review Focus

1. **TMDB returns a title with no US rating or no US providers.** It must be dropped, never shown. Covered by `PickRulesTest.unratedAndUnavailableAreDropped`.
2. **Claude returns an ID that isn't in the shortlist, a duplicate, or more than 8 per type.** Drop extras and unknowns, then fill from rules. Covered by `ClaudeAnswerTest`.
3. **A provider name matches two services ("Paramount+ Amazon Channel").** Channel offers are ignored, so the title is not credited to Prime Video. Covered by `ProvidersTest.channelOffersIgnored`.
4. **Network is down when a batch is due.** The old batch stays and nothing crashes. Covered in Task 6 (`PicksRepository.refresh` catches and logs, keeps `batch`).
5. **A show pick added with "Want to watch" is already on the list from Add.** No duplicate entry; `UserRepository.addShow` already de-duplicates by TVMaze ID. Covered by `PickRulesTest.onListShowsExcluded`.

---

### Task 0: Machine setup and the three checks (needs the user)

- [ ] **Step 1:** Install JDK 17 and the Android SDK (platform 35, build-tools 35.0.0, platform-tools) per CLAUDE.md, and write `local.properties` with `sdk.dir`.
- [ ] **Step 2:** Sort out the app-signing key: either copy `debug.keystore` from the computer that installed the TV's app, or plan the list backup and restore with `adb shell run-as com.dalethomas.mytvshows`. Ask before touching the TV.
- [ ] **Step 3:** The user adds `tmdb.key`, `watchmode.key` and `anthropic.key` to `local.properties`.
- [ ] **Step 4:** `./gradlew :app:testDebugUnitTest` passes on the untouched code.
- [ ] **Step 5 (check 1):** Watchmode free key: search by IMDb ID for two of the family's shows, then fetch their sources. Expected: US sources with a non-empty `web_url`.
- [ ] **Step 6 (check 2):** With the user's OK, for each app on the TV run `adb shell am start -a android.intent.action.VIEW -d "<web_url>" <package>`. Expected: the show's page opens. Record which apps don't.
- [ ] **Step 7 (check 3):** This runs at the end of Task 7 on the TV. A debug build makes one Haiku call and logs the answer.

If check 1 or 3 fails, stop and bring it back to the user.

### Task 1: Build config and keys

**Files:**
- Modify: `app/build.gradle.kts`
- Create: `app/src/main/java/com/dalethomas/mytvshows/data/ApiKeys.kt`
- Modify: `CLAUDE.md` (setup step "Keys", after step 3)

**Interfaces:**
- Produces: `object ApiKeys { val tmdb: String; val watchmode: String; val anthropic: String }`, each `""` when missing.

- [ ] **Step 1:** In `build.gradle.kts`, read `local.properties` with `java.util.Properties`, then `buildConfigField("String", "TMDB_KEY", "\"…\"")` (and the same for `WATCHMODE_KEY` and `ANTHROPIC_KEY`). Turn on `buildConfig = true`, add `implementation("com.anthropic:anthropic-java:3.16.0")`, and add `packaging { resources { excludes += "/META-INF/{AL2.0,LGPL2.1,DEPENDENCIES,LICENSE*,NOTICE*,INDEX.LIST}" } }`.
- [ ] **Step 2:** Implement `ApiKeys`.
- [ ] **Step 3:** Run `./gradlew :app:assembleDebug`. Expected: BUILD SUCCESSFUL.

### Task 2: Matching provider and source names to apps

**Files:**
- Create: `domain/Providers.kt`
- Test: `app/src/test/java/com/dalethomas/mytvshows/ProvidersTest.kt`

**Interfaces:**
- Produces:
  - `fun serviceForProvider(name: String): Service?`: `null` for channel offers (name contains "Channel") or names matching zero or several of `Services.all`. Uses `Services.forPlatform`.
  - `fun linkForApp(sources: List<WatchSource>, packageName: String): String?`, with `data class WatchSource(val name: String, val type: String, val webUrl: String?)`. Only `type` in `sub`, `free`, `tve`.

- [ ] **Step 1: Write the failing tests:**
  - `netflixWithAdsIsNetflix`: "Netflix basic with Ads" → Netflix.
  - `disneyPlus`: "Disney Plus" → Disney+.
  - `maxIsHboMax`: "Max" → HBO Max.
  - `primeVideo`: "Amazon Prime Video" → Prime Video.
  - `channelOffersIgnored`: "Paramount+ Amazon Channel" → null.
  - `linkPicksMatchingSubSource`: sources [Hulu buy, Hulu sub with URL] and package `com.hulu.livingroomplus` → the sub URL.
- [ ] **Step 2:** Run `./gradlew :app:testDebugUnitTest --tests '*ProvidersTest'`. Expected: FAIL (unresolved).
- [ ] **Step 3:** Implement.
- [ ] **Step 4:** Run again. Expected: PASS.

### Task 3: Open the show in its app (Part 1)

**Files:**
- Modify: `data/TvMazeApi.kt`: add `externals: Externals? = null` to `MazeShow` (`@Serializable data class Externals(val imdb: String? = null)`), plus `suspend fun show(tvmazeId: Long): MazeShow` (`/shows/{id}`) and `suspend fun lookupByImdb(imdb: String): MazeShow?` (`/lookup/shows?imdb=`, `null` on 404).
- Create: `data/WatchmodeApi.kt`, `data/LinkRepository.kt`
- Modify: `ui/Components.kt` (add `openShow`), `ui/HomeScreen.kt:351-353`, `ui/DetailScreen.kt:105-107`, `ui/MainViewModel.kt`

**Interfaces:**
- Consumes: `linkForApp`, `WatchSource`, `ApiKeys.watchmode`.
- Produces:
  - `WatchmodeApi.sources(imdbId: String): List<WatchSource>`: search `search_field=imdb_id`, take the first title ID, then `/title/{id}/sources/?regions=US`.
  - `LinkRepository.get(context)`
  - `suspend fun LinkRepository.link(key: String, imdbId: String?, packageName: String): String?`: cache `files/links.json`, entries `{url, fetchedAtMs}` keyed by `"$key|$packageName"`, reused for 30 days, failures not cached.
  - `fun openShow(context: Context, url: String?, packageName: String?, title: String)`: try `ACTION_VIEW` + `setPackage` + `FLAG_ACTIVITY_NEW_TASK`; if `url` is null or the intent doesn't resolve, use `launchApp`; else `searchGoogleTv`.
  - `MainViewModel.watch(show: Show, app: Service)`: looks up the IMDb ID (`TvMazeApi.show`), then the link (key `"tvmaze:<id>"`), then calls `openShow`.

- [ ] **Step 1:** Implement `WatchmodeApi` and `LinkRepository` (same file-writing pattern as `BackdropRepository`).
- [ ] **Step 2:** Implement `openShow`. Replace `launchApp(context, x.packageName)` in the Home hero's main button and Details' "Open <app>" pills with `vm.watch(show, app)`. "Your apps" tiles keep `launchApp`.
- [ ] **Step 3:** Add uses Watchmode to pick the app. Add `fun autoPickFromSources(sources: List<WatchSource>, installed: List<Service>): Service?` in `domain/Providers.kt`: the single installed app among sources with type `sub`, `free` or `tve`, else null. In `AddShowScreen`'s pick flow, try it first, then `autoPickApp(channel, installed)`, then ask, listing the source-matching apps first. Test: `ProvidersTest.addPicksSingleInstalledSource` (Hulu + HBO Max sources, only Hulu installed → Hulu; both installed → null).
- [ ] **Step 4:** Run `./gradlew :app:testDebugUnitTest :app:assembleDebug`. Expected: PASS and BUILD SUCCESSFUL.

### Task 4: Pick models and rules (pure)

**Files:**
- Create: `domain/Picks.kt`
- Test: `PickRulesTest.kt`, `TasteTest.kt`

**Interfaces:**
- Produces (all `@Serializable`):
  - `enum class PickType { SHOW, MOVIE }`
  - `data class Pick(tmdbId: Long, type: PickType, title: String, year: String?, rating: String?, length: String?, posterUrl: String?, backdropUrl: String?, overview: String, genres: List<String>, keywordIds: List<Int>, providers: List<String>, imdbId: String?, reason: String = "", ageNote: String = "")`, with `val key: String get() = "${type.name.lowercase()}:$tmdbId"`
  - `data class PickRating(tmdbId: Long, type: PickType, title: String, rating: String, atMs: Long, genres: List<String>, keywordIds: List<Int>)`. `rating` ∈ `want`, `not_for_us`, `loved`, `liked`, `meh`, `removed`, `seen_list` (list-show signals use the status weights, below).
  - `data class TasteSignal(type: PickType, title: String, weight: Int, genres: List<String>, keywordIds: List<Int>)`
  - `fun weightFor(statusOrRating: String): Int`: the Global Constraints weights; `TrackerStatus` ids `watching`, `returning`, `to_watch`, `loved`, `liked`, `meh` and the pick ratings.
  - `fun normalizeGenres(tmdbNames: List<String>): List<String>`: splits "Action & Adventure" → Action, Adventure; "Sci-Fi & Fantasy" → Science Fiction, Fantasy; "War & Politics" → War, Politics.
  - `class Taste(signals: List<TasteSignal>)` with `fun score(p: Pick): Double`: own-type genre + keyword scores, plus 0.5 × other-type scores. Keyword weight is 0.5 of genre weight (builder may tune).
  - `fun ageAllowed(type: PickType, rating: String?, viaClaude: Boolean): Boolean`
  - `fun eligible(p: Pick, onListTmdbIds: Set<Long>, rated: Set<String>, shownRecently: Set<String>, countingProviders: List<String>): Boolean`
  - `fun rank(cands: List<Pick>, taste: Taste, recommendedBy: Map<String, Int>): List<Pick>`: score + 0.5 per recommending title, ties by input order (the TMDB popularity order).
  - `fun rulesReason(p: Pick, signals: List<TasteSignal>): String`: "Because you liked <title>" for the highest-weight positive signal sharing a genre; else "Popular with families".
  - `fun fillBatch(chosen: List<Pick>, ranked: List<Pick>, max: Int = 8): List<Pick>`: `chosen` first, then ranked picks with `ageAllowed(viaClaude = false)` and not already chosen, each given `rulesReason` and `ageNote = rating`.

- [ ] **Step 1: Write the failing tests:**
  - `TasteTest.lovedOutweighsLiked`
  - `TasteTest.mehLowersGenre`
  - `TasteTest.otherTypeBorrowsHalf`: a loved mystery show gives a mystery movie half the score a loved mystery movie would.
  - `TasteTest.genresNormalized`
  - `PickRulesTest.pg13OnlyViaClaude`
  - `PickRulesTest.rAndTvMaNever`
  - `PickRulesTest.unratedAndUnavailableAreDropped`
  - `PickRulesTest.ratedAndRecentlyShownExcluded`
  - `PickRulesTest.onListShowsExcluded`
  - `PickRulesTest.fillBatchCapsAtEightAndSkipsPg13`
  - `PickRulesTest.rulesReasonNamesBestMatch`
- [ ] **Step 2:** Run the tests. Expected: FAIL.
- [ ] **Step 3:** Implement.
- [ ] **Step 4:** Run the tests. Expected: PASS.

### Task 5: TMDB client

**Files:**
- Create: `data/TmdbApi.kt`

**Interfaces:**
- Consumes: `Pick`, `PickType`, `normalizeGenres`, `ApiKeys.tmdb`.
- Produces:
  - `suspend fun findByImdb(imdb: String): Pair<PickType, Long>?`
  - `suspend fun recommendations(type: PickType, id: Long): List<Long>`
  - `suspend fun discover(type: PickType, genreIds: List<Int>, providerIds: List<Int>, page: Int = 1): List<Long>`
  - `suspend fun details(type: PickType, id: Long): Pick?`: one call with `append_to_response=release_dates,content_ratings,watch/providers,keywords,external_ids`. It fills:
    - `rating`: US certification;
    - `providers`: US `flatrate`, `free` and `ads` provider names;
    - `length`: "2h 3m" or "3 seasons";
    - poster `w342` and backdrop `w1280` URLs;
    - `imdbId`.
  - `suspend fun providerIds(type: PickType): Map<String, Int>`: `/watch/providers/{movie|tv}?watch_region=US`, cached in memory.
  - `suspend fun genreIds(type: PickType): Map<String, Int>`

- [ ] **Step 1:** Implement on the `TvMazeApi.get` pattern (OkHttp, `FeedParser.json`, `api_key` query parameter).
- [ ] **Step 2:** Run `./gradlew :app:assembleDebug`. Expected: BUILD SUCCESSFUL.

### Task 6: Picks repository (storage, batches, ratings)

**Files:**
- Create: `data/PicksRepository.kt`
- Modify: `ui/MainViewModel.kt` (`refresh`, `refreshIfStale`, `removeShow`, new `ratePick`, `wantShow`)

**Interfaces:**
- Consumes: Tasks 4 and 5, `UserRepository`, `InstalledApps`, `Services`.
- Produces:
  - `@Serializable data class PicksData(ratings: List<PickRating> = emptyList(), shows: List<Pick> = emptyList(), movies: List<Pick> = emptyList(), generatedAtMs: Long = 0, shownAtMs: Map<String, Long> = emptyMap(), tmdbForTvmaze: Map<Long, Long> = emptyMap(), listInfo: Map<Long, Pick> = emptyMap())`
  - `PicksRepository.get(context)`, `val data: StateFlow<PicksData>`, `suspend fun load()`
  - `suspend fun refresh(added: List<AddedShow>, installed: List<Service>, force: Boolean)`: a no-op unless `force` or the batch is over 12 h old. Never throws; on any failure it logs and keeps the old batch.
  - `suspend fun rate(p: Pick, rating: String)`
  - `suspend fun recordRemoved(tvmazeId: Long)`

**Refresh steps:**
1. Map list shows to TMDB (`TvMazeApi.show` → IMDb → `findByImdb`), cached in `tmdbForTvmaze` and `listInfo`.
2. Build signals from list statuses and `ratings`.
3. Gather candidates:
   - recommendations for the top 10 positive titles per type;
   - discover for the top 3 genres per type, with the providers that count: names matching `Services.all` plus installed apps.
4. Get `details` for the top 80 per type by a pre-score.
5. Filter with `eligible` + `ageAllowed(viaClaude = true)` and `rank`.
6. Send the top 50 per type to `ClaudePicker` (Task 7). On null, use `fillBatch(emptyList(), ranked)`.
7. Save, and stamp `shownAtMs`.

**Keep across batches:** movie picks rated `want` stay at the front of `movies`. Show picks rated `want` stay with caption "On your list" until the next batch.

- [ ] **Step 1:** Implement `PicksRepository` (file `files/picks.json`, mutex and atomic write as in `UserRepository`).
- [ ] **Step 2:** Wire it into `MainViewModel`:
  - Refresh calls `picks.refresh(force = true)` after episodes; `refreshIfStale` and `init` call it with `force = false`.
  - `removeShow` also calls `recordRemoved`.
  - `wantShow(p)`: `TvMazeApi.lookupByImdb` → `addShow` with status `TO_WATCH` and the app from `autoPickApp(p.providers.joinToString(), installed)`. When that returns null, open the existing `AppPicker` through MainScreen state.
- [ ] **Step 3:** Run `./gradlew :app:testDebugUnitTest :app:assembleDebug`. Expected: PASS and BUILD SUCCESSFUL.

### Task 7: Claude picker

**Files:**
- Create: `data/ClaudePicker.kt`
- Create: `domain/ClaudeAnswer.kt`
- Test: `ClaudeAnswerTest.kt`

**Interfaces:**
- Produces:
  - `@Serializable data class ClaudeChoice(val tmdb_id: Long, val reason: String, val age_note: String)`
  - `@Serializable data class ClaudeAnswer(val shows: List<ClaudeChoice>, val movies: List<ClaudeChoice>)`
  - `fun applyAnswer(answer: ClaudeAnswer, showShortlist: List<Pick>, movieShortlist: List<Pick>): Pair<List<Pick>, List<Pick>>`. It:
    - keeps only IDs in the matching shortlist, first occurrence, at most 8;
    - copies in `reason` and `ageNote`;
    - replaces "—" and "–" with ", " in both, and trims each to 140 characters.
  - `suspend fun ClaudePicker.pick(signals: List<TasteSignal>, shows: List<Pick>, movies: List<Pick>): ClaudeAnswer?`. Uses Java SDK `AnthropicOkHttpClient.builder().apiKey(ApiKeys.anthropic).build()` and `MessageCreateParams` with model `claude-haiku-5-5`, `max_tokens` 4000, effort MEDIUM and a JSON-schema output format. Returns null on a missing key, an exception, or `stop_reason` refusal. Runs on `Dispatchers.IO`.
- **Prompt content** (wording left to the builder):
  - the household includes a mature 11-year-old girl;
  - choose only from the lists;
  - PG-13 / TV-14 only when suitable for her;
  - a reason that names a rated title, under 110 characters;
  - an age note in the style "PG-13 for some fighting. Fine for a mature 11-year-old.";
  - no em dashes.

  Sent as JSON lines: the rating history (title, type, rating), then each shortlist entry (`tmdb_id`, title, year, rating, genres, overview cut to 300 characters).

- [ ] **Step 1: Write the failing tests:**
  - `ClaudeAnswerTest.unknownIdsDropped`
  - `ClaudeAnswerTest.duplicatesAndOverEightDropped`
  - `ClaudeAnswerTest.dashesReplaced`
  - `ClaudeAnswerTest.reasonCopiedIn`
- [ ] **Step 2:** Run the tests. Expected: FAIL.
- [ ] **Step 3:** Implement `applyAnswer`, then `ClaudePicker` (check the SDK names against the claude-api skill's `java/claude-api/README.md`; let the compiler correct them).
- [ ] **Step 4:** Run the tests. Expected: PASS.
- [ ] **Step 5 (check 3):** With the user's OK, install on the TV and press Refresh. `adb logcat -s ClaudePicker` should show an answer with picks. On an SDK crash on Android, stop and report.

### Task 8: Home rows, pick hero, Seen it panel

**Files:**
- Create: `ui/PickScreens.kt` (`PickHero`, `SeenItPanel`, `PickPoster`)
- Modify: `ui/HomeScreen.kt` (insert the rows), `ui/MainScreen.kt` (state: hero can be a show or a pick; seen-it panel; "Added to Start something new" note shown 4 s; footer text)

**Interfaces:**
- Consumes: `PicksRepository.data`, `vm.ratePick`, `vm.wantShow`, `vm.watchPick(p)` (Watchmode link on press, key `"tmdb:<type>:<id>"`, app = first installed app matching `p.providers`; none installed → `searchGoogleTv`).
- **Exact copy** (from the spec and mockup):
  - row titles "Shows Picked for You" and "Movies Picked for You";
  - row subtitle "N shows for you · new picks when you press Refresh" (and the same with movies);
  - eyebrow "PICKED FOR YOU · MOVIE" or "PICKED FOR YOU · SHOW";
  - details line `year · rating · length · <first provider name>`;
  - buttons "Watch on <app>" or "Find on Google TV", "Want to watch" (becomes "On your list" for a show already added), "Not for us", "Seen it";
  - Seen it panel "You've seen it. How was it?", "It won't be picked again. Your answer shapes the next batch of picks." with Loved / Liked / Meh / Back;
  - poster caption "PG · Netflix", or "Want to watch" / "On your list" in `Palette.Accent`.
- **Row order:** Ready to watch, Your apps, Shows Picked for You, Movies Picked for You, then the remaining existing rows. Rows with no picks are hidden.

- [ ] **Step 1:** Implement the UI, reusing `Pill`, `Rail`, `PosterTile` styling and `CinematicBackdrop` (backdrop URL from the pick).
- [ ] **Step 2:** Run `./gradlew :app:testDebugUnitTest :app:assembleDebug`. Expected: PASS and BUILD SUCCESSFUL.

### Task 9: Docs and TV test

**Files:**
- Modify: `README.md` (credit line, a "Picked for You" bullet), `CLAUDE.md` (code map entries for the new files, keys step)

- [ ] **Step 1:** Update the docs.
- [ ] **Step 2:** With the user's OK, install with `adb install -r`, or the list backup/restore from Task 0 Step 2. Then walk through each app's Watch button, Refresh, every rating button, and a build with no Claude key.
