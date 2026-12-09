package com.lifecontrol.android.scan

import com.lifecontrol.android.data.VariantRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * S3: the app never picks a row for the operator. The server's query matches the barcode by equality
 * **and** by `LIKE %q%` on barcode, sku, variant name and product name
 * (`ProductVariantRepository.java:325-330`), so a single scan can legally come back with several rows.
 *
 * These cases are the rule, in the order it is applied: nothing to search, nothing found, exactly one
 * row that *is* the scanned code, and everything else — which is a choice the operator makes, not the
 * app.
 */
class BarcodeResolutionTest {

    private fun row(barCode: String?, variantName: String = "v") = VariantRow(
        id = "id-${barCode ?: "null"}",
        barCode = barCode,
        variantName = variantName,
        productName = "p",
        sku = null,
        listPrice = null,
        stock = null,
        listed = true,
    )

    @Test
    fun `a blank scan sends no request`() {
        assertEquals(ScanOutcome.Blank, BarcodeResolution.resolve("", listOf(row("1234"))))
        assertEquals(ScanOutcome.Blank, BarcodeResolution.resolve("   ", listOf(row("1234"))))
    }

    @Test
    fun `the query is the scanned value trimmed`() {
        val outcome = BarcodeResolution.resolve("  1234  ", emptyList())
        assertEquals("1234", outcome.query)
    }

    @Test
    fun `exactly one row carrying the scanned code is the answer`() {
        val target = row("1234")
        val outcome = BarcodeResolution.resolve("1234", listOf(row("91234"), target))
        assertTrue(outcome is ScanOutcome.Exact)
        assertEquals(target, (outcome as ScanOutcome.Exact).row)
        assertEquals("1234", outcome.query)
    }

    @Test
    fun `two rows carrying the same scanned code are never one answer`() {
        val outcome = BarcodeResolution.resolve("1234", listOf(row("1234", "a"), row("1234", "b")))
        assertTrue(outcome is ScanOutcome.Ambiguous)
        outcome as ScanOutcome.Ambiguous
        assertEquals(ScanOutcome.Ambiguous.Reason.SEVERAL_EXACT_MATCHES, outcome.reason)
        assertEquals(2, outcome.rows.size)
    }

    @Test
    fun `a single candidate that is not the scanned code is still a choice`() {
        val outcome = BarcodeResolution.resolve("1234", listOf(row("912345")))
        assertTrue(outcome is ScanOutcome.Ambiguous)
        outcome as ScanOutcome.Ambiguous
        assertEquals(ScanOutcome.Ambiguous.Reason.NO_EXACT_MATCH, outcome.reason)
        assertEquals(1, outcome.rows.size)
    }

    @Test
    fun `the comparison is case sensitive, like the equality branch of the query`() {
        val outcome = BarcodeResolution.resolve("abc", listOf(row("ABC")))
        assertTrue(outcome is ScanOutcome.Ambiguous)
        assertEquals(
            ScanOutcome.Ambiguous.Reason.NO_EXACT_MATCH,
            (outcome as ScanOutcome.Ambiguous).reason,
        )
    }

    @Test
    fun `a row without a barcode is never the scanned code`() {
        val outcome = BarcodeResolution.resolve("1234", listOf(row(null), row(null)))
        assertTrue(outcome is ScanOutcome.Ambiguous)
        assertEquals(
            ScanOutcome.Ambiguous.Reason.NO_EXACT_MATCH,
            (outcome as ScanOutcome.Ambiguous).reason,
        )
    }

    @Test
    fun `no rows is its own outcome, not an empty choice`() {
        assertEquals(ScanOutcome.NothingFound("1234"), BarcodeResolution.resolve("1234", emptyList()))
    }

    // The page the app reads is a `size` the request chooses, and `totalElements` is how many rows the
    // server actually matched. A short scan code can match more rows than one page, and then the exact
    // row may sit outside what was read — the app cannot claim "no exact match" about rows it never saw.

    @Test
    fun `an incomplete page never claims that no row is the scanned code`() {
        val outcome = BarcodeResolution.resolve("1234", listOf(row("91234")), totalElements = 40)
        assertTrue(outcome is ScanOutcome.Ambiguous)
        assertEquals(
            ScanOutcome.Ambiguous.Reason.INCOMPLETE_PAGE,
            (outcome as ScanOutcome.Ambiguous).reason,
        )
    }

    @Test
    fun `an exact row on the page is the answer even when the page is incomplete`() {
        val target = row("1234")
        val outcome = BarcodeResolution.resolve("1234", listOf(target, row("91234")), totalElements = 40)
        assertTrue(outcome is ScanOutcome.Exact)
        assertEquals(target, (outcome as ScanOutcome.Exact).row)
    }

    @Test
    fun `a complete page of one candidate keeps the single-candidate reason`() {
        val outcome = BarcodeResolution.resolve("1234", listOf(row("91234")), totalElements = 1)
        assertEquals(
            ScanOutcome.Ambiguous.Reason.NO_EXACT_MATCH,
            (outcome as ScanOutcome.Ambiguous).reason,
        )
    }
}
