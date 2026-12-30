package com.nuvio.app.features.servicepages

import androidx.compose.runtime.mutableStateOf
import com.nuvio.app.features.home.MetaPreview
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ServicePageDataTest {
    private val page = mutableStateOf(
        ServicePageState(
            StreamingService.DISNEY_PLUS,
            servicePageRows(StreamingService.DISNEY_PLUS, "2026-12-29").map { ServicePageRow(it) },
        ),
    )
    private val data = ServicePageData(page, mutableStateOf(emptyMap()), mutableStateOf("2026-12-29"))
    private val rows = ServiceTabRows(data, ServiceTab.HOME)

    private fun answer(rowId: String, state: ServiceRowState) {
        page.value = page.value.copy(rows = page.value.rows.map { if (it.row.id == rowId) it.copy(state = state) else it })
    }

    @Test
    fun anAnswerChangesItsOwnRowAndNothingThePageReads() {
        val plan = rows.plan
        val ids = rows.ids
        val other = rows.find("new")
        val items = listOf(ServiceRowItem(MetaPreview(id = "tmdb:1", type = "movie", name = "One")))

        answer("popular", ServiceRowState.Ready(items))

        assertEquals(items, rows.itemsOf("popular"))
        assertEquals(plan, rows.plan)
        assertEquals(ids, rows.ids)
        assertEquals(other, rows.find("new"))
        assertNull(rows.itemsOf("new"), "it is still loading")
        assertNull(rows.find(null))
    }

    @Test
    fun aPageWithoutAnythingSaysSo() {
        assertEquals(false, rows.areAllHidden)
        rows.ids.forEach { answer(it, ServiceRowState.Hidden) }
        assertTrue(rows.areAllHidden, "My list isn't one of the rows")
    }
}
