package com.nuvio.app.features.livetv.sports

import com.nuvio.app.features.livetv.model.BackupOrder
import com.nuvio.app.features.livetv.model.EpgProgram
import com.nuvio.app.features.livetv.model.LiveChannel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Today's search finds the same channels in the same order as the one at 48a9de3e ([SportsMatcherBefore]). All data is made up. */
class SportsMatcherSameOrderTest {
    private val hour = 3_600_000L
    private val now = 1_800_000_000_000L
    private val kickoff = now + hour

    private fun channel(key: String, name: String, group: String = "Sports", number: Int = 1) =
        LiveChannel(key, "pl", "Playlist", name, null, null, null, "pl::$group", group, number, "http://h/$key.ts")

    private fun team(league: String, id: String, name: String, location: String, abbr: String) =
        TeamInfo(league, id, name, if (name == location) name else "$location $name", abbr, location, null, null, null)

    private val lions = team("football/nfl", "8", "Lions", "Detroit", "DET")
    private val bears = team("football/nfl", "3", "Bears", "Chicago", "CHI")
    private val packers = team("football/nfl", "9", "Packers", "Green Bay", "GB")
    private val arsenal = team("soccer/eng.1", "359", "Arsenal", "Arsenal", "ARS")
    private val chelsea = team("soccer/eng.1", "363", "Chelsea", "Chelsea", "CHE")
    private val blazers = team("basketball/nba", "22", "Trail Blazers", "Portland", "POR")
    private val wizards = team("basketball/nba", "27", "Wizards", "Washington", "WSH")

    private fun game(id: String, away: TeamInfo, home: TeamInfo, vararg broadcasts: String, start: Long = kickoff) = SportsEvent(
        id = "espn:${home.leagueId}:$id", leagueId = home.leagueId, startMs = start, hasTime = true, state = GameState.PRE,
        title = "${away.name} at ${home.name}", subtitle = null, status = null,
        away = Side(away, null, null, false, false), home = Side(home, null, null, false, true),
        broadcasts = broadcasts.toList(), source = EventSource.ESPN, espnId = id,
    )

    private fun fight(id: String, title: String) = game(id, bears, lions, "ESPN").copy(
        id = "espn:mma/ufc:$id", leagueId = "mma/ufc", title = title, home = null, away = null)

    private fun show(title: String, start: Long = kickoff, hours: Long = 3) = EpgProgram(start, start + hours * hour, title)

    /** Both searches with the same input; they must agree on every game, channel, score, reason, show and place. */
    private fun search(guide: GuideSearch, input: SportsMatcher.Input): Map<String, List<ChannelMatch>> {
        val before = SportsMatcherBefore(guide).match(
            SportsMatcherBefore.Input(
                events = input.events, channels = input.channels, quality = input.quality, shiftMs = input.shiftMs,
                settings = input.settings, now = input.now, gentle = input.gentle, readGuide = input.readGuide,
                networksUntil = input.networksUntil, onlyEventId = input.onlyEventId, requestedIds = input.requestedIds,
                excludedGuideTitles = input.excludedGuideTitles, channelRanking = input.channelRanking, byKey = input.byKey,
            )
        )
        val after = SportsMatcher(guide).match(input)
        assertEquals(before.matches.mapValues { (_, list) -> list.map { it.channel.name } }, after.matches.mapValues { (_, list) -> list.map { it.channel.name } })
        assertEquals(before.matches, after.matches)
        assertEquals(before.summary.substringBefore(" channels searched"), after.summary.substringBefore(" channels searched"))
        return after.matches
    }

    private fun keys(list: List<ChannelMatch>?) = list.orEmpty().map { it.channel.key }

    // ------------------------------------------------------------------ many channels, many settings

    private val prefixes = listOf("US: ", "UK: ", "ES: ", "AU: ", "", "CA: ", "DE: ")
    private val suffixes = listOf(" HD", " FHD", " SD", " (1080p25)", " (720p59.94)", " [UK]")
    private val groups = listOf("Sports", "Mine", "USA | Sports", "UK | Sports", "Latino | Spanish")

    /** One network's copies: every start of a name with every end, in changing groups. */
    private fun copies(key: String, name: String): List<LiveChannel> = prefixes.flatMap { p -> suffixes.map { p + name + it } }
        .mapIndexed { i, full -> channel("$key-$i", full, groups[i % groups.size], number = 100 - i) }

    private val espn = copies("espn", "ESPN")
    private val fox = copies("fox", "FOX")
    private val sky = copies("sky", "Sky Sports")
    private val msg = copies("msg", "MSG")
    private val events45 = (1..45).map { channel("nfl-$it", "NFL $it: Bears @ Lions", groups[it % groups.size], number = it) }
    private val teamCopies = (1..12).map { channel("wizards-$it", listOf("US| ", "UK| ", "CA| ", "")[it % 4] + "NBA: WASHINGTON WIZARDS HD", groups[it % groups.size]) }
    private val manyChannels = espn + fox + sky + msg + events45 + teamCopies

    private val manyShows: Map<String, List<EpgProgram>> = buildMap {
        for (list in listOf(espn, fox, sky)) list.forEachIndexed { i, ch ->
            when (i % 6) {
                0 -> put(ch.key, listOf(show("NFL Football: Chicago Bears at Detroit Lions")))
                1 -> put(ch.key, listOf(show("College Football Tonight")))
                2 -> Unit
                3 -> put(ch.key, listOf(show("Basketball Classics")))
                4 -> put(ch.key, listOf(show("Premier League Live")))
                else -> put(ch.key, listOf(show("Premier League: Arsenal v Chelsea")))
            }
        }
        msg.forEach { put(it.key, listOf(show("NBA Basketball"))) }
    }

    private val nfl = game("1", bears, lions, "ESPN", "FOX")
    private val nflToo = game("2", packers, bears, "ESPN", start = kickoff + 10 * 60_000L)
    private val nba = game("3", blazers, wizards, "ESPN", "MSG")
    private val epl = game("4", chelsea, arsenal, "Sky Sports", "ESPN")
    private val nflTomorrow = game("5", lions, packers, "FOX", start = kickoff + 25 * hour)
    private val ufc = fight("6", "UFC 321: Silva vs Jones")
    private val manyEvents = listOf(nfl, nflToo, nba, epl, nflTomorrow, ufc)

    private val manyQualities: Map<String, String> = manyChannels.withIndex().filter { it.index % 3 == 0 }.associate { (i, ch) ->
        ch.key to listOf("1920×1080 · 25 fps", "1280×720 · 59.94 fps", "1920×1080 · 50 fps", "HD", "3840×2160")[i % 5]
    }

    private val manySettings: List<SportsSettings> = listOf("US", "UK", "OTHER").flatMap { region ->
        listOf(true, false).flatMap { best ->
            val plain = SportsSettings(region = region, bestChannelFirst = best)
            listOf(
                plain,
                plain.copy(preferredGroups = setOf("mine")),
                plain.copy(
                    leagueChannels = mapOf("football/nfl" to "espn-7"), networkChannels = mapOf("espn" to "espn-2"),
                    eventChannels = mapOf(epl.id to "sky-3|${epl.startMs}"), blocked = setOf("${nfl.id}|espn-0"),
                ),
            )
        }
    }

    private val smallFirst = BackupOrder.Ranking(qualityFirst = true, sourceRanks = emptyMap(), qualityRanks = mapOf("SD" to 0, "HD" to 1, "FHD" to 2), groupRanks = emptyMap())

    @Test
    fun everyLeagueAndSettingKeepsItsOrder() {
        val guide = GuideSearch.InMemory(manyShows)
        for (settings in manySettings) for (ranking in listOf(null, smallFirst)) {
            val found = search(guide, SportsMatcher.Input(manyEvents, manyChannels, manyQualities, 0L, settings, now, channelRanking = ranking))
            for (ev in listOf(nfl, nflToo, nba, epl, ufc)) assertTrue(found[ev.id].orEmpty().isNotEmpty(), ev.id)
            // 45 channels are named for it alone.
            assertEquals(40, found.getValue(nfl.id).size)
        }
    }

    @Test
    fun theQuickPassKeepsItsOrder() {
        val guide = GuideSearch.InMemory(manyShows)
        for (settings in manySettings) {
            val found = search(guide, SportsMatcher.Input(manyEvents, manyChannels, manyQualities, 0L, settings, now,
                readGuide = false, networksUntil = now + 3 * hour))
            for (ev in listOf(nfl, nba, epl)) assertTrue(found[ev.id].orEmpty().isNotEmpty(), ev.id)
        }
    }

    @Test
    fun aShiftedGuideKeepsItsOrder() {
        val shift = 2 * hour
        val guide = GuideSearch.InMemory(manyShows.mapValues { (_, l) -> l.map { it.copy(startMs = it.startMs - shift, stopMs = it.stopMs - shift) } })
        val found = search(guide, SportsMatcher.Input(manyEvents, manyChannels, manyQualities, shift, SportsSettings(region = "US"), now))
        assertTrue(found.getValue(epl.id).any { it.how is MatchReason.Guide })
    }

    @Test
    fun aNetworkGivesNoMoreThanItsLimit() {
        val found = search(GuideSearch.InMemory(manyShows), SportsMatcher.Input(listOf(nba), espn + msg, emptyMap(), 0L, SportsSettings(region = "US"), now))
        val reasons = found.getValue(nba.id).map { it.how }
        assertEquals(8, reasons.count { it == MatchReason.ListedByEspn("ESPN") })
        assertEquals(12, reasons.count { it == MatchReason.ListedByEspn("MSG") })
    }

    // ------------------------------------------------------------------ one thing at a time

    @Test
    fun aUsGameHasTheSmoothHomeChannelsFirst() {
        val channels = listOf(channel("sky", "UK: Sky Sports Action FHD"), channel("nfl05", "NFL 05: Bears @ Lions"), channel("nfl03", "NFL 03: Bears @ Lions"))
        val quality = mapOf("sky" to "1920×1080 · 25 fps", "nfl03" to "1280×720 · 59.94 fps")
        val guide = GuideSearch.InMemory(mapOf("sky" to listOf(show("NFL: Chicago Bears at Detroit Lions"))))
        val found = search(guide, SportsMatcher.Input(listOf(nfl), channels, quality, 0L, SportsSettings(region = "US"), now))
        assertEquals(listOf("nfl03", "nfl05", "sky"), keys(found[nfl.id]))
    }

    @Test
    fun aShowCountsForTheLeagueWhoseWordItHasOnly() {
        val channels = listOf(channel("espn", "US: ESPN HD"))
        val guide = GuideSearch.InMemory(mapOf("espn" to listOf(show("Premier League Live"))))
        val american = game("a", bears, lions, "ESPN")
        val english = game("b", chelsea, arsenal, "ESPN")
        // Whichever league asks first, the other gets its own answer.
        for (events in listOf(listOf(american, english), listOf(english, american))) {
            val found = search(guide, SportsMatcher.Input(events, channels, emptyMap(), 0L, SportsSettings(region = "US"), now))
            assertEquals(setOf(english.id), found.keys)
            assertEquals(listOf("espn"), keys(found[english.id]))
        }
    }

    @Test
    fun equalChannelsStayInTheListsOrder() {
        val channels = (0..9).map { channel("same$it", "ESPN HD") }
        val event = game("equal", chelsea, arsenal, "ESPN")
        for (best in listOf(true, false)) {
            val found = search(GuideSearch.InMemory(emptyMap()), SportsMatcher.Input(listOf(event), channels, emptyMap(), 0L,
                SportsSettings(region = "US", bestChannelFirst = best), now))
            // The first eight of the list: more than that is over the network's limit.
            assertEquals((0..7).map { "same$it" }.toSet(), keys(found[event.id]).toSet())
        }
    }

    @Test
    fun twoChannelsWithOneKeyEachKeepTheirOwnRank() {
        val channels = listOf(channel("twin", "US: ESPN HD")) + (0..7).map { channel("plain$it", "ESPN HD") } + channel("twin", "ES: ESPN HD")
        for (best in listOf(true, false)) for (event in listOf(game("e", chelsea, arsenal, "ESPN"), game("n", bears, lions, "ESPN"))) {
            val found = search(GuideSearch.InMemory(emptyMap()), SportsMatcher.Input(listOf(event), channels, emptyMap(), 0L,
                SportsSettings(region = "US", bestChannelFirst = best), now))
            // With the first one's rank the second would take one of the eight places.
            if (event.leagueId == "soccer/eng.1") assertEquals((0..6).map { "plain$it" }.toSet() + "twin", keys(found[event.id]).toSet())
            assertEquals(8, found.getValue(event.id).size)
        }
    }

    @Test
    fun aNumberedFightCardKeepsItsChannels() {
        fun programme(title: String, hours: Long) = listOf(show(title, kickoff + hours * hour, 1))
        val guide = GuideSearch.InMemory(mapOf(
            "early" to programme("UFC 321 Early Prelims", -4),
            "main" to programme("UFC 321 Main Card", 2),
            "wrong" to programme("UFC 320: Silva vs Jones", 0),
            "espn-wrong" to listOf(show("UFC 320 Main Card")),
            "espn-right" to listOf(show("UFC 321 Main Card")),
        ))
        val channels = listOf(
            channel("early", "Station 1"), channel("main", "Station 2"), channel("wrong", "Station 3"),
            channel("event", "US: UFC 321 Main Card HD"), channel("event-wrong", "ESPN HD: UFC 320 Silva vs Jones"),
            channel("espn-wrong", "US: ESPN HD"), channel("espn-right", "UK: ESPN HD"), channel("espn-plain", "ESPN FHD"),
        )
        val events = listOf(ufc, game("other", bears, lions, "ESPN"))
        for (only in listOf(ufc.id, null)) for (best in listOf(true, false)) {
            val found = search(guide, SportsMatcher.Input(events, channels, emptyMap(), 0L, SportsSettings(region = "US", bestChannelFirst = best), now,
                onlyEventId = only, requestedIds = setOf(ufc.id)))
            val card = keys(found[ufc.id])
            assertTrue(card.containsAll(listOf("early", "main", "event", "espn-right", "espn-plain")), card.toString())
            assertFalse(card.any { it == "wrong" || it == "event-wrong" || it == "espn-wrong" }, card.toString())
        }
    }

    @Test
    fun storedRanksSortAListLikeTheRankFunctions() {
        val reasons = listOf(MatchReason.Guide("Game") to 100, MatchReason.ChannelName to 95, MatchReason.ChannelName to 45,
            MatchReason.ListedByEspn("ESPN") to 62, MatchReason.ListedByEspn("MSG") to 52, MatchReason.YourChannel("NFL") to 75,
            MatchReason.YourChannel("NFL") to 140, MatchReason.YourPick to 200)
        val qualities = listOf(null, "1920×1080 · 25 fps", "HD", "1280×720 · 59.94 fps", "1920×1080")
        val channels = espn + sky + channel("espn-0", "ES: Another ESPN", "Latino | Spanish")
        val list = channels.mapIndexed { i, ch -> reasons[i % reasons.size].let { (how, score) -> ChannelMatch(ch, score, how, null, qualities[i % qualities.size], false) } }
        for (settings in manySettings) for (best in listOf(true, false)) for (usGame in listOf(true, false)) {
            val oldRank = if (usGame) SportsMatcherBefore.usGameRank(settings) else SportsMatcherBefore.preferenceRank(settings)
            val old = SportsMatcherBefore.sortMatches(list, best, usGame, oldRank)
            val ranks = SportsMatcher.ChannelRanks(settings)
            val rank: (LiveChannel) -> Int = { if (usGame) ranks.usRank(it) else ranks.rank(it) }
            assertEquals(old, SportsMatcher.sortMatches(list, best, usGame, rank, ranks::isFromAbroad))
            // A second game of the same search, and a caller that gives no answer of its own.
            assertEquals(old, SportsMatcher.sortMatches(list, best, usGame, rank, ranks::isFromAbroad))
            assertEquals(old, SportsMatcher.sortMatches(list, best, usGame, oldRank))
            assertEquals(MatchReason.YourPick, old.first().how)
        }
    }

    // ------------------------------------------------------------------ waiting while the viewer scrolls

    /** Knows whether the guide is being read. */
    private class WatchedGuide(private val guide: GuideSearch) : GuideSearch by guide {
        var isReading = false
            private set

        override fun showsOnAt(at: Long, channels: Collection<String>): Map<String, EpgProgram?> {
            isReading = true
            return guide.showsOnAt(at, channels).also { isReading = false }
        }

        override fun scanListings(fromMs: Long, toMs: Long, minStopMs: Long, requireComplete: Boolean,
            onRow: (String, Long, Long, String, String?, String?) -> Unit) {
            isReading = true
            guide.scanListings(fromMs, toMs, minStopMs, requireComplete, onRow)
            isReading = false
        }
    }

    /** The search with [scrolling]; gives what it found and every wait, in ms. */
    private fun scrolledSearch(gentle: Boolean = true, only: String? = null, scrolling: () -> Boolean): Pair<SportsMatcher.Result, List<Long>> {
        val guide = WatchedGuide(GuideSearch.InMemory(manyShows))
        val waits = ArrayList<Long>()
        val pauses = SportsMatcher.ScrollPauses(allowed = { true }, scrolling = scrolling, sleep = { ms ->
            assertFalse(guide.isReading)
            waits += ms
            ms
        })
        val result = SportsMatcher(guide).match(SportsMatcher.Input(manyEvents, manyChannels, manyQualities, 0L, SportsSettings(region = "US"), now,
            gentle = gentle, onlyEventId = only, scrollPauses = pauses))
        return result to waits
    }

    @Test
    fun waitingForAScrollChangesNoResultAndNeverHoldsTheGuide() {
        val usual = search(GuideSearch.InMemory(manyShows), SportsMatcher.Input(manyEvents, manyChannels, manyQualities, 0L, SportsSettings(region = "US"), now))
        // One short wait at every place the search may wait.
        var asked = 0
        val (steady, short) = scrolledSearch(gentle = true) { asked++ % 2 == 0 }
        assertEquals(usual, steady.matches)
        assertTrue(short.size > 10)
        assertTrue(short.sum() <= 10_000L)
        val (endless, long) = scrolledSearch(gentle = true) { true }
        assertEquals(usual, endless.matches)
        assertEquals(10_000L, long.sum())
        assertTrue("paused for scrolling 10.0 s" in endless.partTimes, endless.partTimes)
    }

    @Test
    fun homesRowOnScreenIsNoReasonNotToWait() {
        // The search isn't gentle then.
        assertEquals(10_000L, scrolledSearch(gentle = false) { true }.second.sum())
    }

    @Test
    fun aSearchForOneGameNeverWaits() {
        val (result, waits) = scrolledSearch(only = manyEvents.first().id) { true }
        assertEquals(emptyList<Long>(), waits)
        assertTrue("paused for scrolling 0.0 s" in result.partTimes, result.partTimes)
    }
}
