package com.nuvio.app

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PhoneMenuBarTest {
    private fun MenuBarState.finger(vararg moves: Float) =
        moves.fold(this) { state, move -> state.scrolled(move, atTop = false, byFinger = true) }

    @Test
    fun scrollingDownMakesTheMenuSmallAndScrollingUpBringsItBack() {
        val small = MenuBarState().finger(-10f, -10f, -10f)
        assertTrue(small.small)
        assertTrue(small.finger(10f, 10f).small)
        assertFalse(small.finger(10f, 10f, 10f).small)
    }

    @Test
    fun smallMovementsChangeNothing() {
        var state = MenuBarState()
        repeat(20) { state = state.finger(-15f, 12f) }
        assertFalse(state.small)

        state = MenuBarState(small = true)
        repeat(20) { state = state.finger(15f, -12f) }
        assertTrue(state.small)
    }

    @Test
    fun reachingTheTopBringsTheMenuBackAtOnce() {
        val top = MenuBarState(small = true).scrolled(2f, atTop = true, byFinger = false)
        assertFalse(top.small)
    }

    @Test
    fun pageTooShortToScrollKeepsTheWholeMenu() {
        // Such a page scrolls by nothing, however far the finger moves.
        assertFalse(MenuBarState().finger(*FloatArray(50)).small)
    }

    @Test
    fun menuOpenedByATapStaysOpenUntilTheNextFingerScroll() {
        val opened = MenuBarState(held = true)
        var gliding = opened
        repeat(20) { gliding = gliding.scrolled(-30f, atTop = false, byFinger = false) }
        assertFalse(gliding.small)
        assertTrue(gliding.finger(-30f).small)
    }

    private val all = MenuPage.entries.toSet()
    private fun iphoneTabs(raw: String?, visible: Set<MenuPage> = all) =
        PhoneMenu.nativeTabOrder(PhoneMenu.decode(raw, iphone = true), visible, iphone = true)

    // What version 10 wrote: every page, without a mark.
    private fun version10(vararg first: MenuPage, off: Set<MenuPage> = emptySet()): String {
        val order = first.toList() + MenuPage.entries.filter { it !in first }
        val layout = PhoneMenu.defaultLayout(iphone = false)
        return PhoneMenu.encode(layout.copy(order = order, bar = layout.bar - off, hidden = off), iphone = false)
    }

    @Test
    fun newOrderWhenNothingWasSaved() {
        assertEquals("Home,LiveTv,Sports,Library,NuTube,Music,Search", iphoneTabs(null))
        assertEquals("Home,LiveTv,Sports,Library,Search", iphoneTabs(null, all - MenuPage.NuTube - MenuPage.Music))
    }

    @Test
    fun version10DefaultOrderIsNoChoice() {
        assertEquals("Home,LiveTv,Sports,Library,NuTube,Music,Search", iphoneTabs(version10()))
    }

    @Test
    fun offOfVersion10HadNoEffectAndHasNone() {
        val off = setOf(MenuPage.Library, MenuPage.Search)
        assertEquals("Home,LiveTv,Sports,Library,NuTube,Music,Search", iphoneTabs(version10(off = off)))
        val ownOrder = version10(MenuPage.Home, MenuPage.Library, MenuPage.Sports, MenuPage.LiveTv, off = off)
        assertEquals("Home,Library,Sports,LiveTv,NuTube,Music,Search", iphoneTabs(ownOrder))
        // Chosen since then, it counts.
        val layout = PhoneMenu.decode(ownOrder, iphone = true).copy(hidden = setOf(MenuPage.Library))
        assertEquals("Home,Sports,LiveTv,NuTube,Music,Search", iphoneTabs(PhoneMenu.encode(layout, iphone = true)))
    }

    @Test
    fun orderChosenInVersion10Survives() {
        val saved = version10(MenuPage.Home, MenuPage.Library, MenuPage.Search, MenuPage.Sports, MenuPage.LiveTv)
        assertEquals("Home,Library,Sports,LiveTv,NuTube,Music,Search", iphoneTabs(saved))
    }

    @Test
    fun theOldOrderCanStillBeChosen() {
        val chosen = PhoneMenu.defaultLayout(iphone = true).copy(order = MenuPage.entries.toList())
        assertEquals(
            "Home,Library,LiveTv,Sports,NuTube,Music,Search",
            iphoneTabs(PhoneMenu.encode(chosen, iphone = true)),
        )
    }

    @Test
    fun searchIsTheLastOneOrGone() {
        val off = PhoneMenu.defaultLayout(iphone = true).copy(hidden = setOf(MenuPage.Search))
        assertEquals("Home,LiveTv,Sports,Library,NuTube,Music", iphoneTabs(PhoneMenu.encode(off, iphone = true)))
    }

    @Test
    fun androidAndIpadKeepTheirOrder() {
        assertEquals(MenuPage.entries.toList(), PhoneMenu.decode(null, iphone = false).order)
        val saved = version10(off = setOf(MenuPage.Search))
        val layout = PhoneMenu.decode(saved, iphone = false)
        assertEquals(MenuPage.entries.toList(), layout.order)
        assertEquals(saved, PhoneMenu.encode(layout, iphone = false))
        assertEquals(
            "Home,Search,Library,LiveTv,Sports,NuTube,Music",
            PhoneMenu.nativeTabOrder(layout, all, iphone = false),
        )
    }
}
