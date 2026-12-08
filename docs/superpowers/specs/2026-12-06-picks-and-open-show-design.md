# Picked for You + open the show in its app

Date: 2026-12-06
Status: draft, waiting for approval
Mockup: https://claude.ai/artifact/3BBYyD2QytMsBoEhBkRLeG (four screens; the reference for layout and wording)

## Why

The household (including a mature 11-year-old girl) uses My TV Shows on Google TV to keep track of what they watch. Two things are missing:

1. **Getting to the show takes extra steps.** "Watch S4 E3 on Hulu" opens Hulu's home screen, and you then search for the show. It should land on the show itself.
2. **There's nothing new to watch.** The app only knows what's already on the list. The family wants movie and TV show picks that suit them, judged as right for a mature 11-year-old, that get better as they rate things.

Today the only "recommended" thing they see is the "Start something new" row, which only holds shows they set to To watch. Refresh only re-checks air dates.

## Goals

- **Open the show itself.** Every button that opens a show on the list goes straight to that show's page in its streaming app.
- **Two new Home rows:** "Shows Picked for You" and "Movies Picked for You". Movies and shows stay separate.
- **Picks come from the family's taste:** Loved / Liked / Meh / Not for us on list shows, plus their ratings of picks.
- **Every pick can be rated:** Want to watch, Not for us, or Seen it (then Loved / Liked / Meh). Ratings change future picks.
- **Fine for a mature 11-year-old.** Every pick passes that bar, and each says why it does.
- **From every service the app knows.** Picks come from all 12 streaming services the app recognizes (`Services.all`: Netflix, Hulu, Disney+, HBO Max, Prime Video, Apple TV, Peacock, Paramount+, YouTube, YouTube TV, Acorn TV, BritBox), plus any other streaming app installed on the TV. Picks are not limited to what's installed or subscribed (user's decision, 2026-12-06).
- **Refresh brings new picks.**

## Non-goals

- **Movies don't go on the list.** No movie tracking, no movie statuses on the list.
- No separate profiles (one household taste).
- No server or account; everything stays on the TV, as today.
- No rentals or purchases: picks are only titles included with a subscription, free, or free with ads.

## Anti-goals (fail even if it technically works)

- Showing anything a parent would not want an 11-year-old to see (R, NC-17, TV-MA, or a PG-13 / TV-14 that is too much for her).
- Picking again something they already rated or already have on the list.
- An empty or broken Home if a service is down or a key is missing.
- Losing or changing the saved list (`files/user.json`).

## Constraints

- **Builds on the existing app.** Kotlin + Compose for TV, single module, package `com.dalethomas.mytvshows`. Everything already there (list, statuses, rows, tabs, By service, Coming up) stays as it is. Installed with `adb install -r`, so the list carries over.
- **No server.** API calls go straight from the TV.
- **Keys.** TMDB (free), Watchmode (free), and Claude API keys go in `local.properties` (gitignored, never committed) and are built into the app as `BuildConfig` fields. The keys end up inside the APK; fine for a personal sideloaded app, but the APK must not be shared. CLAUDE.md's setup steps gain a step for adding them.
- **Any key can be missing.** No Watchmode key: buttons behave as today. No TMDB key: the two pick rows don't appear. No Claude key: picks use the rules only (see Picks).
- **Free-tier terms.** TMDB and Watchmode free plans are non-commercial with attribution. Add a credit line to the Home footer and README: "Movie and show info from TMDB. Streaming availability from JustWatch via TMDB. Links from Watchmode." (TMDB's terms ask for the JustWatch credit.)
- **Watchmode free plan:** 2,500 credits a month. "App and episode deep links" are paid-only. Web links (`web_url`) are assumed to be included free; **this must be verified first** (Build order, step 1).
- **UI text:** plain words, no em dashes (CLAUDE.md rule).
- **Build setup:** JDK 17, AGP 8.7, minSdk 26, targetSdk 35. `buildFeatures { buildConfig = true }` must be turned on.

## Approaches considered

**Opening the show**
- **Watchmode web links sent to the show's app (picked).** Free key; gives each service's page address for a title from its IMDb ID. Most streaming TV apps open their own web addresses on the show's page.
- TMDB watch providers: only link to a JustWatch page, not the service. Rejected.
- JustWatch: has the links but no official access; can stop working any time. Rejected.
- Google TV search (today's fallback): one extra click. Kept as the last fallback.

**Picks** (the user asked for A and B combined)
- **A. Rules (TMDB):** ratings become genre and theme scores; hard filters for age, apps and already-seen; ranked list.
- **B. Claude:** reads the rating history and a shortlist, picks the best and writes the reason line.
- **C. Claude only:** rejected; it can name titles that don't exist, and has no posters or availability data.
- **Picked: A then B, with A standing in when B can't run.** A builds a shortlist of about 50 per type; B picks from it. If B fails (no key, offline, error, refusal), A's top picks show without Claude's reasons.

## Part 1: Open the show in its app

**Where:** Home's main button ("Watch S4 E3 on Hulu" / "Open Hulu"), the Details page's "Open <app>" buttons, and "Watch on <app>" on a pick.

**Getting the link** (for each list show, and for a pick only when its Watch button is pressed, so daily batches don't use up Watchmode's 2,500 monthly credits):
1. Get the show's IMDb ID. TVMaze `/shows/{id}` returns `externals.imdb`. TMDB gives it for picks.
2. Look it up on Watchmode (search by IMDb ID), then get the title's US sources.
3. Keep the source whose service matches the show's app package. That needs a table matching Watchmode source names to the 12 apps in `Services.all`, done like `Service.pattern`. Apps outside the 12 have no link and use the fallback.
4. Save it in a new `files/links.json` (TVMaze ID or TMDB ID → package → URL, plus fetched time), the way `BackdropRepository` caches backdrops. Look it up once. Re-check after 30 days, or when the show's app is changed.

**Opening it:** `Intent(ACTION_VIEW, Uri.parse(url)).setPackage(appPackage)` with `FLAG_ACTIVITY_NEW_TASK`. If the app has no handler for it (`resolveActivity` null or `ActivityNotFoundException`), fall back to `launchApp` (home screen, today's behavior). If that fails too, use `searchGoogleTv`.

**Picking the app when a show is added** (user's decision, 2026-12-06: TVMaze stays the source for episodes; Watchmode is the source for where a show streams). When Add looks up a show, also get its Watchmode US sources (search by IMDb ID, then sources: about 2 lookups). If exactly one installed app among the sources matches (`type` sub, free or tve, channel offers ignored), use it without asking, before falling back to TVMaze's network name (`autoPickApp`). Otherwise ask as today, listing the matching apps first. The same lookup fills the link cache for that show.

**Checked 2026-12-06 with the free key:** web links are returned for each service (e.g. `https://www.netflix.com/title/80144898`, `https://www.hulu.com/watch/...`); app deep links are paid-only, as expected.

**Honest limit:** each app decides whether to accept its web address. Some may still open on their home screen. Test each of the family's apps on the TV.

## Part 2: Shows Picked for You / Movies Picked for You

### Data

- **TMDB API (v3 key):**
  - search/find: `/find/{imdb_id}?external_source=imdb_id` maps list shows to TMDB
  - `/tv/{id}/recommendations`, `/movie/{id}/recommendations`
  - `/discover/movie` and `/discover/tv` by genre with `with_watch_providers`, `watch_region=US`, `with_watch_monetization_types=flatrate|free|ads`
  - ratings: `/movie/{id}/release_dates` (US certification), `/tv/{id}/content_ratings` (US rating)
  - `/{type}/{id}/watch/providers` for US availability
  - images (poster and backdrop) and overview from the details call
- **Which provider is which app:** a table matching TMDB watch-provider IDs to the app packages in `Services.all`. Providers that count: those 12, plus any other installed streaming app the table can match.
- **TVMaze** `/lookup/shows?imdb=` turns a show pick into a TVMaze show when it's added to the list.

### Taste (rules, A)

- **Signals:**

  | Signal | Weight |
  |---|---|
  | Loved | +3 |
  | Liked | +2 |
  | Watching | +1 |
  | Waiting for new season | +1 |
  | Want to watch (pick rating) | +1 |
  | To watch | +1 |
  | Meh | -1 |
  | Not for us | -2 |

  Signals come from list shows (by status) and from rated picks.
- **Per type, with borrowing.** Each row learns mainly from its own type: show ratings drive the Shows row and movie ratings the Movies row. Each also borrows from the other type at half weight. So loving Elsbeth (a mystery show) can still lift Enola Holmes (a mystery movie).
- **Scores.** Signals turn into scores per genre and per TMDB keyword, from each rated title's genres and keywords.

### Candidates and hard filters (both A and B)

- **Removed from the list:** a show removed from the list (Details' "Remove from my list") is never picked again but doesn't count against taste. Removal may just mean "done tracking it". (Claude's call: the remove path also records a `removed` entry in `picks.json`.)
- **Candidates:** TMDB recommendations for every positively rated title, plus discover results for the top-scoring genres, limited to the providers that count (above).
- **Removed before anything else** (these filters are code, never left to Claude):
  - Not available in the US with a subscription, for free, or free with ads on a provider that counts.
  - Already on the list, already rated (any rating), or removed from the list.
  - Shown in the last 3 days without being rated. They're pushed out so each new batch brings new titles, and may come back after that. (Claude's call: `picks.json` keeps each shown ID with the time it was last shown.)
  - Movies rated R, NC-17, or unrated, or flagged adult.
  - TV rated TV-MA, or with no US rating.
  - PG-13 movies and TV-14 shows: only allowed through Claude's judgment (B). Never in rules-only mode.
- **Ranking:** rank by taste score, plus a small bonus for each rated title that recommended it, with popularity as tiebreak.
- **Shortlist:** the top 50 of each type go to Claude.

### Claude picks (B)

- **One call per refresh, covering both types.**
  - Java SDK `com.anthropic:anthropic-java`.
  - Model `claude-haiku-5-5` (user's decision, 2026-12-06, for cost; chosen over an Ollama cloud model), effort `medium` (its default; set it explicitly).
  - Haiku 5.5 has no server-side refusal fallback: on `stop_reason: "refusal"`, use the rules-only picks for that batch.
  - Structured output (`output_config.format`, JSON schema).
- **Sent:**
  - Who it's for (a family including a mature 11-year-old girl).
  - The rating history: title, type, rating.
  - Both shortlists: TMDB ID, type, title, year, US rating, genres, overview.
- **Asked for:**
  - Up to 8 shows and 8 movies, chosen only from the shortlists.
  - PG-13 / TV-14 only when the content suits a mature 11-year-old.
  - For each: a reason under ~110 characters that names a title they rated ("Because you liked Elsbeth: ..."), and a short age note ("PG-13 for some fighting. Fine for a mature 11-year-old.").
- **Checked:**
  - Any ID not in the shortlist is dropped.
  - Text is cleaned of em dashes.
  - Too few picks come back: fill from A's ranking (only titles at PG or TV-PG and below).
- **Cost:** about 15K tokens in and 2K out, well under 1 cent per batch at Haiku 5.5 prices ($0.10 / $0.50 per million tokens). Up to twice a day plus Refresh comes to about 15 cents a month.

### Rules-only fallback

Used with no Claude key, offline, on an API error, or on a refusal.

- A's top 8 per type, at PG / TV-PG and below only.
- Reason line from the rules: "Because you liked <highest-rated title sharing its top genre>".
- The age note is just the rating.

### When picks are made

- **First time:** on first launch after the update (TMDB key present).
- **Refresh:** when Refresh is pressed. Refresh still re-checks episodes as today, and also makes new picks.
- **Daily:** when the app opens or comes back to the screen and the batch is over 12 hours old, so new picks arrive once or twice a day (user's decision, 2026-12-06). Done in the background; the old batch stays on screen until the new one is ready.
- **What's kept:** each new batch replaces unrated picks. Movies marked Want to watch stay at the front of the Movies row until rated Seen it or Not for us.
- **While loading:** the old batch stays on screen until the new one is ready. Errors are logged and the old batch kept.

### Ratings and what each does

| Button | Show pick | Movie pick |
|---|---|---|
| Watch on <app> | Opens it in the app (Part 1). If that app isn't on the TV, the button reads "Find on Google TV" and the details line still says which service has it | Same |
| Want to watch | Added to the list as To watch, on the app it's on (`autoPickApp`; if several apps match or none, ask as Add does today). Stays in the Shows row with an amber "On your list" caption until the next batch, then is filtered out like any list show. (Claude's call, matching the mockup.) | Stays in the Movies row with an amber "Want to watch" caption |
| Not for us | Leaves the row, never picked again, counts against | Same |
| Seen it → Loved / Liked / Meh | Leaves the row, counts toward taste. Not added to the list | Same |

### Storage

A new `files/picks.json` (same JSON style as `user.json`, read/written under a mutex like `UserRepository`):

- `ratings`: TMDB ID, type, title, rating (`want` | `not_for_us` | `loved` | `liked` | `meh`), time, genre IDs, keyword IDs.
- `batch`: generated time, plus shows and movies lists. Each pick holds: TMDB ID, IMDb ID, type, title, year, US rating, runtime or number of seasons, poster URL, backdrop URL, matching app packages, reason, age note.
- `tmdbIds`: TVMaze ID → TMDB ID for list shows (looked up once).

`user.json` is only changed by "Want to watch" on a show, through the existing `addShow` path.

### Screens (see mockup)

- **Placement.** The rows go on Home in this order:
  1. Ready to watch
  2. Your apps
  3. **Shows Picked for You**
  4. **Movies Picked for You**
  5. Start something new
  6. New this week
  7. Coming soon
  8. All caught up
  9. Finished

  A pick row is hidden when it has no picks.
- **Row subtitle:** "8 movies for you · new picks when you press Refresh".
- **Poster caption:** "PG · Netflix", or "Want to watch" in amber.
- **Hero when a pick is focused:**
  - Eyebrow "PICKED FOR YOU · MOVIE" (or SHOW).
  - Title.
  - Details line: year · rating · runtime (movies) or number of seasons (shows) · app.
  - Reason line, and the age note with a check icon.
  - Buttons: Watch on <app>, Want to watch, Not for us, Seen it. The backdrop comes from TMDB.
- **Seen it panel:** "You've seen it. How was it?" with Loved / Liked / Meh / Back.
- Show picks get the age note too; pick backdrops come from TMDB for both types. (The mockup's show screen lacks the age note and labels its backdrop TVMaze; the design wins there.)
- **Confirmation** when a show is added: "Added to Start something new".
- **Fonts and colors:** the existing Manrope, `Palette` and `Pill`.

## Build order

1. **Check the unknowns, before building anything else:**
   - The free Watchmode key returns `web_url` for a few of the family's shows.
   - Each of the family's apps opens a show's page from its web address (try with `adb shell am start -a android.intent.action.VIEW -d <url> <package>`).
   - The Anthropic Java SDK builds and runs on Android API 26.

   If any fails, stop and bring it back to the user; don't swap in another approach unasked.
2. Keys in `local.properties` → `BuildConfig`, plus the CLAUDE.md setup step.
3. Part 1 (links cache, launch with fallbacks, all buttons).
4. TMDB client, taste scoring, candidates, filters, rules-only picks, the two rows, rating buttons, `picks.json`.
5. Claude picks on top.
6. Footer and README credit lines, CLAUDE.md code map.

## Testing

- **Unit tests** (JUnit, like the existing `RowsTest`):
  - taste weights and the half-weight borrowing
  - every hard filter (each rating rule, apps, already rated, on list)
  - ranking
  - fallback filling
  - Claude response validation (unknown IDs dropped, em dashes removed)
  - provider and source → package matching
  - the "Want to watch" flows
- **On the TV** (ask before installing, per CLAUDE.md): each app's show link, the fallbacks, Refresh, each rating button, and starting with no Claude key.

## Left to the builder

- Exact TMDB endpoint parameters and paging.
- The provider and source matching tables.
- Prompt wording.
- Keyword vs. genre balance.
- Poster and backdrop image sizes.
- File and class layout (follow the existing `data/`, `domain/`, `ui/` split).
- Watchmode credit use per lookup (cache so a normal month stays well under 2,500).
