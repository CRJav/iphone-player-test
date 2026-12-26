package com.nuvio.app.features.livetv.sports

import kotlin.test.Test
import kotlin.test.assertEquals

class SportsPlaysPageTest {
    @Test
    fun theAddressNamesSportLeagueGameAndPage() {
        assertEquals(
            "https://sports.core.api.espn.com/v2/sports/football/leagues/college-football/events/42/competitions/42/plays?limit=25&page=1000",
            SportsFeeds.playsPageUrl("football/college-football", "42", 1000, 25),
        )
        assertEquals(
            "https://sports.core.api.espn.com/v2/sports/soccer/leagues/eng.1/events/7/competitions/7/plays?limit=25&page=3",
            SportsFeeds.playsPageUrl("soccer/eng.1", "7", 3, 25),
        )
    }
}
