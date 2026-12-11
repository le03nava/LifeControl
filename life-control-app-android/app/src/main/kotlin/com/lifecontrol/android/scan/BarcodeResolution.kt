package com.lifecontrol.android.scan

import com.lifecontrol.android.data.VariantRow

/**
 * What a scan resolved to, before anything is rendered. S3: an [Exact] is the only outcome the app
 * treats as "this is the article", and it exists only when exactly one row carries the scanned code.
 */
sealed interface ScanOutcome {
    /** The scanned value, trimmed — the string that was or would be sent as `q`. */
    val query: String

    /** Nothing to search: a blank scan (or a blank manual entry) is not a request. */
    data object Blank : ScanOutcome {
        override val query: String = ""
    }

    /** The server answered with no rows at all. */
    data class NothingFound(override val query: String) : ScanOutcome

    /** Exactly one row carries the scanned code. */
    data class Exact(override val query: String, val row: VariantRow) : ScanOutcome

    /**
     * The operator chooses. [rows] is everything the server returned, not a filtered subset: hiding a
     * candidate is the same failure as picking one for them.
     */
    data class Ambiguous(
        override val query: String,
        val rows: List<VariantRow>,
        val reason: Reason,
    ) : ScanOutcome {
        enum class Reason {
            /** No row's barcode equals the scan; the rows matched by substring. */
            NO_EXACT_MATCH,

            /** More than one row carries that exact barcode, so "the" article is not decided. */
            SEVERAL_EXACT_MATCHES,

            /**
             * The server matched more rows than the one page the app read, so no row on that page carries
             * the scan and the app cannot rule out that one further down does. Measured shape of the
             * endpoint: `q` is a substring match (`ProductVariantRepository.java:325-330`) and the answer
             * is a `Page`, so the exact row can legally sit past `size`.
             */
            INCOMPLETE_PAGE,
        }
    }
}

/**
 * S3, and the measurement `T5` asks for. The server's query matches the barcode by equality **and** by
 * `LIKE %q%` on barcode, sku, variant name and product name
 * (`life-control-api/.../ProductVariantRepository.java:325-330`), so a scan of a short code legally
 * returns rows whose barcode merely contains it. This function is the app's half of the answer: it
 * never turns "several candidates" into "the article", and the equality it trusts is the server's own,
 * case-sensitive one (`pv.barCode = :query`).
 */
object BarcodeResolution {
    /**
     * @param totalElements how many rows the server matched, which is `size` of the page it answered
     *   with when there is only one. Defaulting it to [rows]' size is the "this page is everything"
     *   claim, so a caller that does not know must pass the envelope's count instead of guessing.
     */
    fun resolve(scanned: String, rows: List<VariantRow>, totalElements: Long = rows.size.toLong()): ScanOutcome {
        val query = scanned.trim()
        if (query.isEmpty()) return ScanOutcome.Blank
        if (rows.isEmpty()) return ScanOutcome.NothingFound(query)

        val exact = rows.filter { it.barCode == query }
        return when {
            exact.size == 1 -> ScanOutcome.Exact(query, exact.single())
            exact.size > 1 -> ScanOutcome.Ambiguous(query, rows, ScanOutcome.Ambiguous.Reason.SEVERAL_EXACT_MATCHES)
            totalElements > rows.size -> ScanOutcome.Ambiguous(query, rows, ScanOutcome.Ambiguous.Reason.INCOMPLETE_PAGE)
            else -> ScanOutcome.Ambiguous(query, rows, ScanOutcome.Ambiguous.Reason.NO_EXACT_MATCH)
        }
    }
}
