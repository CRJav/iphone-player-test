package com.nuvio.app.features.home.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.nuvio.app.features.home.MetaPreview
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class HomePhoneHeroTest {

    private val film = MetaPreview(id = "tt1", type = "movie", name = "Night Harbor")

    @Test
    fun `info line has the year two genres and the age rating`() {
        val info = homeHeroInfo(
            film.copy(releaseInfo = "2026", genres = listOf("Drama", " ", "Mystery", "Crime"), ageRating = " R "),
        )
        assertEquals(HomeHeroInfo(year = "2026", genres = "Drama, Mystery", ageRating = "R"), info)
    }

    @Test
    fun `missing parts drop out of the info line`() {
        assertEquals(HomeHeroInfo(year = null, genres = null, ageRating = null), homeHeroInfo(film.copy(ageRating = " ")))
    }

    @Test
    fun `the year is the first one and may come from the release date`() {
        assertEquals("2019", homeHeroInfo(film.copy(releaseInfo = "2019–2023")).year)
        assertEquals("2021", homeHeroInfo(film.copy(rawReleaseDate = "2021-03-04")).year)
    }

    @Test
    fun `phone design has a taller hero with the picture ending above its lower edge`() {
        val layout = homeHeroLayout(maxWidthDp = 390f, viewportHeightDp = 844f, phoneDesign = true)
        assertEquals(573.92f, layout.heroHeight.value, 0.01f)
        assertEquals(463.92f, layout.pictureHeight.value, 0.01f)
        assertTrue(homeHeroLayout(maxWidthDp = 844f, viewportHeightDp = 390f, phoneDesign = true).isTablet)
    }

    @Test
    fun `text stays readable on the colour of a bright picture`() {
        val background = Color(0xFF0D0D0D)
        val color = homePageColor(Color.White, background)
        assertTrue(color.luminance() <= PAGE_COLOR_MAX_LUMINANCE)
        assertNotEquals(background, homePageColor(Color(0xFF1E6A7C), background))
    }

    @Test
    fun `the page keeps its background until the colour of the picture is there`() {
        val page = HomePageColor()
        page.picture = "a"
        assertEquals(Color.Black, page.over(Color.Black))
        page.found("b", Color.Red)
        assertEquals(Color.Black, page.over(Color.Black))
        page.found("a", Color.Red)
        assertNotEquals(Color.Black, page.over(Color.Black))
    }

    @Test
    fun onlyAnUprightIphoneGetsTheNewHome() {
        assertTrue(usesPhoneHomeDesign(393f, iphone = true))
        assertFalse(usesPhoneHomeDesign(852f, iphone = true))
        // An iPad's window can be as narrow as a phone.
        assertFalse(usesPhoneHomeDesign(375f, iphone = false))
    }
}
