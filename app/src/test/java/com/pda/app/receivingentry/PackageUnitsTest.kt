package com.pda.app.receivingentry

import com.pda.app.data.NetworkResult
import com.pda.app.data.api.model.UnitPage
import com.pda.app.ui.receivingentry.logic.PackageUnits
import com.pda.app.ui.receivingentry.logic.UnitPresence
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PackageUnitsTest {

    /** 150 条别的包裹的单件，第 2 页才出现本包裹（id 3）的一条。 */
    private fun mixedPages(serial: String?, page: Int) = NetworkResult.Success(
        when (page) {
            1 -> UnitPage(List(100) { unit("x$it", 99) }, total = 151)
            else -> UnitPage(List(50) { unit("y$it", 98) } + unit("mine", 3), total = 151)
        }
    )

    @Test
    fun `presence pages until it finds one unit of the package and stops`() = runTest {
        val repo = FakeEntryRepo().apply { unitPages = ::mixedPages }
        assertEquals(UnitPresence.HasUnits, PackageUnits.presence(repo, 9, "1Z", 3))
        assertEquals(listOf<Pair<String?, Int>>(null to 1, null to 2), repo.unitQueries)
    }

    @Test
    fun `presence is NoUnits only after every page`() = runTest {
        val repo = FakeEntryRepo().apply {
            unitPages = { _, page -> NetworkResult.Success(if (page == 1) UnitPage(List(100) { unit("x$it", 99) }, 120) else UnitPage(List(20) { unit("y$it", 99) }, 120)) }
        }
        assertEquals(UnitPresence.NoUnits, PackageUnits.presence(repo, 9, "1Z", 3))
        assertEquals(2, repo.unitQueries.size)
    }

    @Test
    fun `presence query failure is Unknown`() = runTest {
        val repo = FakeEntryRepo().apply { unitPages = { _, _ -> NetworkResult.Error("offline") } }
        assertEquals(UnitPresence.Unknown, PackageUnits.presence(repo, 9, "1Z", 3))
    }

    @Test
    fun `collect returns only this package across pages, null on failure`() = runTest {
        val repo = FakeEntryRepo().apply { unitPages = ::mixedPages }
        assertEquals(listOf("mine"), PackageUnits.collect(repo, 9, "1Z", "SN1", 3)!!.map { it.id })
        assertEquals("SN1", repo.unitQueries.first().first)
        repo.unitPages = { _, page -> if (page == 1) mixedPages(null, 1) else NetworkResult.Error("x") }
        assertNull(PackageUnits.collect(repo, 9, "1Z", null, 3))
    }
}
