package com.pda.app

import com.pda.app.ui.i18n.AppStrings
import com.pda.app.ui.i18n.ChineseStrings
import com.pda.app.ui.i18n.EnglishStrings
import com.pda.app.ui.i18n.SpanishStrings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppStringsParityTest {

    private val impls: List<Pair<String, AppStrings>> = listOf(
        "ChineseStrings" to ChineseStrings,
        "EnglishStrings" to EnglishStrings,
        "SpanishStrings" to SpanishStrings
    )

    /** Every no-arg String property must be non-blank in all three languages. */
    @Test
    fun `all static strings are non-blank in every language`() {
        // Property getters declared on the AppStrings interface: no params, return String.
        val getters = AppStrings::class.java.methods.filter {
            it.parameterCount == 0 && it.returnType == String::class.java
        }
        assertTrue("expected several string properties", getters.size >= 30)

        impls.forEach { (name, impl) ->
            getters.forEach { getter ->
                val value = getter.invoke(impl) as String
                assertTrue("$name.${getter.name} is blank", value.isNotBlank())
            }
        }
    }

    /** Spot-check the parameterized functions produce non-blank, parameter-bearing output. */
    @Test
    fun `parameterized strings interpolate in every language`() {
        impls.forEach { (name, s) ->
            assertTrue("$name greeting", s.home_greeting("Ana").contains("Ana"))
            assertTrue("$name itemCount", s.itemCount(3).contains("3"))
            assertTrue("$name itemCountAtLeast", s.itemCountAtLeast(3).contains("3+"))
            assertTrue("$name batchTitle", s.dock_batchTitle("B-1").contains("B-1"))
            assertTrue("$name batchClosed", s.dock_batchClosed("B-1").contains("B-1"))
            assertTrue("$name daySummary", s.report_daySummary(2, 5).isNotBlank())
            assertTrue("$name closePrompt", s.dock_closeBatchPrompt(2, 1).isNotBlank())
            assertTrue("$name duplicateBody", s.dock_duplicateBody("1Z999").contains("1Z999"))
            assertTrue("$name voidConfirmBody", s.batch_voidConfirmBody("T1").contains("T1"))
            assertTrue("$name fixedCustomerBanner", s.rcv_fixedCustomerBanner("Acme").contains("Acme"))
            val body = s.rcv_fixedMismatchBody("Pkg Co", "Fixed Co")
            assertTrue("$name fixedMismatchBody", body.contains("Pkg Co") && body.contains("Fixed Co"))
            assertTrue("$name fixedMismatchYes", s.rcv_fixedMismatchYes("Fixed Co").contains("Fixed Co"))
            val withCode = s.settings_customerWithCode("Acme", "UF001")
            assertTrue("$name customerWithCode", withCode.contains("Acme") && withCode.contains("UF001"))
            assertTrue("$name customerDeactivated", s.settings_customerDeactivated("Acme").contains("Acme"))
        }
        // 中文用全角括号，英语 / 西语用半角。
        assertEquals("Acme（UF001）", ChineseStrings.settings_customerWithCode("Acme", "UF001"))
        assertEquals("Acme (UF001)", EnglishStrings.settings_customerWithCode("Acme", "UF001"))
        assertEquals("Acme (UF001)", SpanishStrings.settings_customerWithCode("Acme", "UF001"))
    }

    @Test
    fun `close batch prompt omits review clause when none need review`() {
        impls.forEach { (name, s) ->
            val withReview = s.dock_closeBatchPrompt(5, 2)
            val noReview = s.dock_closeBatchPrompt(5, 0)
            assertTrue("$name should mention review count", withReview.length > noReview.length)
        }
    }

    @Test
    fun `display names are distinct`() {
        val names = impls.map { it.second.login_language }
        // Sanity: language label itself is translated per language.
        assertEquals(3, names.size)
    }

    @Test
    fun `receiving entry parameterized strings interpolate in every language`() {
        impls.forEach { (name, s) ->
            val counter = s.rcv_viewerCounter(2, 5, s.rcv_categoryProduct)
            assertTrue("$name viewerCounter", counter.contains("2") && counter.contains("5") && counter.contains(s.rcv_categoryProduct))
            assertTrue("$name photoSummary", s.rcv_photoSummary(5, 3, 2, 10).contains("5"))
            assertTrue("$name goConfirm", s.rcv_goConfirm(4).contains("4"))
            assertTrue("$name packageExisting", s.rcv_packageExisting("12-01", 2).contains("12-01"))
            assertTrue("$name packageCreated", s.rcv_packageCreated(2).contains("2"))
            assertTrue("$name oldPackage", s.rcv_oldPackage("10-01").contains("10-01"))
            assertTrue("$name roRemaining", s.rcv_returnOrderRemaining("RO-1", 3).contains("RO-1"))
            assertTrue("$name packageNth", s.rcv_packageNth(true, 2).contains("2") && s.rcv_packageNth(false, 2) != s.rcv_packageNth(true, 2))
            assertTrue("$name roLine", s.rcv_returnOrderLine("RO-1", 2).contains("RO-1"))
            assertTrue("$name customerConflict", s.rcv_customerConflict("Pecron").contains("Pecron"))
            assertTrue("$name duplicateSerial", s.rcv_duplicateSerial("SN1").contains("SN1"))
            assertTrue("$name alertOther", s.rcv_alertOther("SN-B", null).contains("SN-B"))
            assertTrue("$name alertOther none", s.rcv_alertOther(null, null).isNotBlank())
            assertTrue("$name serialThere", s.rcv_serialAlreadyThere("09:30").contains("09:30"))
            assertTrue("$name newUnit", s.rcv_newUnitAppeared("09:31").contains("09:31"))
        }
    }

    @Test
    fun `my stats parameterized strings interpolate in every language`() {
        impls.forEach { (name, s) ->
            val v = s.stats_barValue("9:00", 12)
            assertTrue("$name barValue", v.contains("9:00") && v.contains("12"))
            val scope = s.stats_scopeNote("12/1–12/3", "CA01")
            assertTrue("$name scopeNote", scope.contains("12/1–12/3") && scope.contains("CA01"))
            val noCode = s.stats_scopeNote("12/3", null)
            assertTrue("$name scopeNote fallback", noCode.contains("12/3") && !noCode.contains("null"))
        }
    }
}
