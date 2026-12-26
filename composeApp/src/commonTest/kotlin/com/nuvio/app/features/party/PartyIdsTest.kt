package com.nuvio.app.features.party

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PartyIdsTest {
    private val item = "0123456789abcdef0123456789abcdef"
    private val other = "fedcba9876543210fedcba9876543210"

    @Test
    fun onlyFilmsAndShowsCanBeWatchedTogether() {
        assertTrue(isPartyTitle("movie", "movie", "tt1"))
        assertTrue(isPartyTitle("series", "series", "tmdb:12"))
        assertTrue(isPartyTitle(null, "movie", "srv1:own:$item"))
        assertFalse(isPartyTitle("livetv", "livetv", "channel-1"))
        assertFalse(isPartyTitle("tv", "movie", "tt1"))
        assertFalse(isPartyTitle("movie", "tv", "tt1"))
        assertFalse(isPartyTitle("movie", "movie", ""))
        assertFalse(isPartyTitle("movie", "movie", "livetv-ondemand:movie:list:7"))
        assertFalse(isPartyTitle("movie", "movie", "recording:7"))
        assertFalse(isPartyTitle("movie", "movie", "https://media.example.invalid/film"))
    }

    @Test
    fun onlyIdsTitleSeasonAndEpisodeLeaveThePhone() {
        val sent = PartyMedia(
            type = "series",
            metaId = "tt9",
            metaType = "series",
            videoId = "tt9:1:2",
            season = 1,
            episode = 2,
            title = "A Show",
            episodeTitle = "Second",
            description = "Text",
            poster = "https://media.example.invalid/poster",
            background = "https://media.example.invalid/background",
            logo = "https://media.example.invalid/logo",
            source = PartySource(filename = "a.show.mkv", addonId = "addon", name = "Server"),
        ).forServer()
        assertEquals(
            PartyMedia(type = "series", metaId = "tt9", metaType = "series", videoId = "tt9:1:2", season = 1, episode = 2, title = "A Show"),
            sent,
        )
        val wire = PartyApi.json.encodeToString(PartyMedia.serializer(), sent)
        listOf("poster", "background", "logo", "description", "source", "episode_title", "example.invalid").forEach {
            assertFalse(it in wire, it)
        }
    }

    @Test
    fun addressesAndFileNamesAreNotSent() {
        val media = PartyMedia(type = "movie", metaId = "tt1", metaType = "movie")
        assertNull(media.copy(videoId = "http://media.example.invalid/1").forServer().videoId)
        assertEquals("", media.copy(title = "A.Film.2020.1080p.mkv").forServer().title)
        assertEquals("", media.copy(title = "https://media.example.invalid/film").forServer().title)
        assertEquals("", media.copy(title = "192.0.2.7 film").forServer().title)
        assertEquals("Mr. Film", media.copy(title = "Mr. Film").forServer().title)
    }

    @Test
    fun picturesFromOthersAreDropped() {
        val media = PartyMedia(type = "movie", metaId = "tt1", metaType = "movie", title = "Film", poster = "https://a.example.invalid/p", logo = "x", background = "y")
        assertEquals(PartyMedia(type = "movie", metaId = "tt1", metaType = "movie", title = "Film"), media.fromOthers())
    }

    @Test
    fun aMediaServerFilmIsSentByItsImdbId() {
        assertEquals("tt12", partyMetaIdFor("srv1:own:$item", "tt12", null))
        assertEquals("tt12", partyMetaIdFor("tmdb:5", " TT12 ", null))
        assertEquals("srv1:own:$item", partyMetaIdFor("srv1:own:$item", null, null))
        assertEquals("srv1:own:$item", partyMetaIdFor("srv1:own:$item", "nonsense", null))
        assertEquals("kitsu:5", partyMetaIdFor("kitsu:5", "tt12", null))
    }

    @Test
    fun theRoomsIdIsUsedForTheSameTitle() {
        assertEquals("srv1:tv:$item", partyMetaIdFor("srv1:own:$item", "tt12", "srv1:tv:$item"))
        assertEquals("jellyfin-home-$item", partyMetaIdFor("srv1:own:$item", null, "jellyfin-home-$item"))
        assertEquals("tt12", partyMetaIdFor("srv1:own:$item", "tt12", "tt12"))
        assertEquals("tt12", partyMetaIdFor("srv1:own:$item", "tt12", "srv1:tv:$other"))
        assertEquals("tt1", partyMetaIdFor("tt1", "tt1", "tt2"))
    }

    @Test
    fun itemsOfDifferentServersOrShapesDoNotMatch() {
        assertTrue(samePartyTitle("srv1:a:$item", "srv1:b:${item.uppercase()}"))
        assertTrue(samePartyTitle("srv1:a:$item", "jellyfin-my-server-$item"))
        assertFalse(samePartyTitle("srv1:a:$item", "srv1:b:$other"))
        assertFalse(samePartyTitle("srv1:a:12", "srv1:b:12"))
        assertNull(jellyfinItemId("tt1"))
    }

    @Test
    fun episodeIdsFollowTheSentTitle() {
        assertEquals("tt9:1:2", partyVideoId("tt9", "srv1:own:$item", "srv1:own:$other", 1, 2))
        assertEquals("tt9", partyVideoId("tt9", "srv1:own:$item", "srv1:own:$item", null, null))
        assertEquals("kitsu:5:3", partyVideoId("kitsu:5", "kitsu:5", "kitsu:5:3", 1, 3))
        assertNull(partyVideoId("srv1:tv:$item", "srv1:own:$item", "srv1:own:$other", 1, 2))
    }

    @Test
    fun anotherDevicesServerIdOpensOnTheOnlyJellyfinServer() {
        assertEquals("srv1:own:$item", ownServerId("srv1:tv:$item", listOf("own")))
        assertEquals("srv1:own:$item", ownServerId("jellyfin-home-$item", listOf("own")))
        assertEquals("srv1:tv:$item", ownServerId("srv1:tv:$item", listOf("one", "two")))
        assertEquals("srv1:tv:$item", ownServerId("srv1:tv:$item", emptyList()))
        assertEquals("tt1", ownServerId("tt1", listOf("own")))
    }

    @Test
    fun aLiveRoomHasItsOwnError() {
        assertEquals(PartyError.FilmsOnly, partyErrorOf(FILMS_ONLY))
    }
}
