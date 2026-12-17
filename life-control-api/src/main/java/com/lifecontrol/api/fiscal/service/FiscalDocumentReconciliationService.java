package com.lifecontrol.api.fiscal.service;

import com.lifecontrol.api.common.auth.CurrentUserContext;
import com.lifecontrol.api.fiscal.dto.FiscalDocumentReconciliationBucketResponse;
import com.lifecontrol.api.fiscal.dto.FiscalDocumentReconciliationResponse;
import com.lifecontrol.api.fiscal.exception.InvalidFiscalReconciliationRangeException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The read-only reconciliation between charged tax and stamped fiscal documents ({@code S1}–{@code S3} of
 * {@code odd/tasks/fiscal-tax-reconciliation.md}).
 *
 * <p><b>Why this read exists at all.</b> The comparison between charged tax and stamped fiscal documents already
 * exists as a write-time guard: a deferred trigger refuses a {@code STAMPED} document whose {@code tax_transferred}
 * differs from its sale's {@code tax_total} beyond one minor unit of the document's currency ({@code V109}), and
 * its line {@code tax_amount} differs from the sale line's. Nothing read it back, so nobody could answer which
 * charged sales were never stamped and whether a stamped document's figures still correspond to its sale.</p>
 *
 * <h2>Why the answer is three populations and not one join</h2>
 *
 * <p>{@code fiscal_document} is a <b>history</b> rather than a row per sale: many {@code DRAFT} attempts, at most
 * one {@code STAMPED} ({@code V108}'s partial unique index), plus a cancellation row that copies the money
 * verbatim while the original keeps {@code status = 'STAMPED'}. A naive join double-counts a cancelled invoice and
 * reads every never-stamped sale as zero, which is the normal case because stamping is a separate, optional
 * attempt. So the statement starts from the <b>stamped</b> side, with its own denominator, and states the other
 * two populations beside it:</p>
 *
 * <ol>
 *   <li><b>Stamped</b>: a {@code STAMPED} document of a sale in the range that no cancellation row names — the
 *       group yields the count, how many still match their sale within {@code currency.minor_units}, how many do
 *       not, and the sum of {@code tax_transferred}.</li>
 *   <li><b>Cancelled</b>: the cancellation rows of the range. A document is cancelled once
 *       ({@code uq_fiscal_document_cancels}), so this count equals the stamped originals the first population
 *       excludes: excluded and counted are the same cancelled invoices by construction.</li>
 *   <li><b>Never stamped</b>: {@code COMPLETED} sales of the range with no {@code STAMPED} document. A sale whose
 *       only attempt is a {@code DRAFT} belongs here, and contributes to no stamped figure.</li>
 * </ol>
 *
 * <h2>Why native SQL and no model</h2>
 *
 * <p>This slice adds no entity and reads none. The report is a group by over two money tables under the tenant's
 * row-level security; {@code JdbcTemplate} states exactly that, mirroring {@code SalesReportService}.</p>
 *
 * <h2>The scope, and why the public method is transactional</h2>
 *
 * <p>Row-level security is installed into the database session by {@code TenantScopeJpaTransactionManager#doBegin},
 * and a {@code JdbcTemplate} statement inside that transaction reuses the bound connection and therefore inherits
 * the scope. A statement <b>outside</b> a transaction borrows another pooled connection and reads with <b>no</b>
 * scope — {@code ADR-0008} decision 9's failure: a read that way comes back empty and looks like a range that
 * never stamped anything. {@code @Transactional(readOnly = true)} is what makes the numbers true, and it is not an
 * optimisation.</p>
 *
 * <h2>The rules the statement obeys</h2>
 *
 * <ol>
 *   <li><b>The range is a business date.</b> {@code from} is inclusive from the first instant of its day and
 *       {@code to} is inclusive through the last instant of that day, compared against
 *       {@code sales_orders.order_date} — the date the sale carries, which is the document's only date axis since
 *       {@code fiscal_document} has no date column of its own. An absent bound is an open end, and an inverted
 *       range is a 400 naming both values.</li>
 *   <li><b>Only {@code STAMPED} contributes money.</b> A {@code DRAFT} attempt is never money.</li>
 *   <li><b>The tolerance is the schema's own.</b> {@code abs(d.tax_transferred - s.tax_total) <=
 *       power(10::numeric, -c.minor_units)}, read from {@code currency.minor_units} and never exact equality — the
 *       expression {@code V109}'s guard states.</li>
 *   <li><b>A cancelled invoice is excluded from the money and counted once.</b> {@code enabled} is not filtered,
 *       because a logically deleted order still took its money; and no currency is ever added to another.</li>
 * </ol>
 */
@Service
public class FiscalDocumentReconciliationService {

    /**
     * The bound an absent {@code from} becomes. A sentinel and not a {@code NULL} parameter, because an open end
     * is a comparison the query can make, in the shape {@code SalesReportService} already states.
     */
    private static final LocalDate OPEN_START = LocalDate.of(1, 1, 1);

    /** The bound an absent {@code to} becomes, for the same reason. */
    private static final LocalDate OPEN_END = LocalDate.of(9999, 12, 31);

    /**
     * One row per currency from the full join of the three populations, all filtered by {@code company_id} and the
     * same half-open window over {@code sales_orders.order_date}.
     *
     * <p><b>Why a full join.</b> A currency can appear in one population and not the others: a sale that was never
     * stamped has no document, a cancelled invoice has no stamped money, and a range can carry a currency with
     * nothing stamped at all. The join keeps every currency any of the three names, and the outer {@code coalesce}
     * states absent populations as zero counts and {@code 0.0000} money instead of {@code NULL}.</p>
     *
     * <p><b>Why the stamped population repeats the tolerance expression once, inside its own CTE.</b> A boolean
     * alias cannot be referenced by {@code FILTER} in the same select level, and a second copy of the expression is
     * a second place the tolerance could drift from {@code V109}'s guard.</p>
     *
     * <p><b>Why the cancellation count joins the sale.</b> The range axis is the sale's {@code order_date}: a
     * cancellation row copies its original's {@code (source_type, source_id)} and has no date column, so the join
     * to its sale is how it lands in a period.</p>
     */
    private static final String RECONCILIATION = """
            WITH stamped_rows AS (
                SELECT btrim(d.currency) AS currency,
                       d.tax_transferred AS tax_transferred,
                       abs(d.tax_transferred - s.tax_total) <= power(10::numeric, -c.minor_units) AS matched
                  FROM fiscal_document d
                  JOIN sales_orders s ON s.company_id = d.company_id AND s.id = d.source_id
                  JOIN currency c ON c.code = d.currency
                 WHERE d.company_id = ?
                   AND d.source_type = 'SALES_ORDER'
                   AND d.status = 'STAMPED'
                   AND s.order_date >= ? AND s.order_date < ?
                   AND NOT EXISTS (
                       SELECT 1 FROM fiscal_document cancel
                        WHERE cancel.company_id = d.company_id
                          AND cancel.cancels_fiscal_document_id = d.id)
            ),
            stamped AS (
                SELECT currency,
                       count(*) AS stamped_count,
                       count(*) FILTER (WHERE matched) AS matched_count,
                       count(*) FILTER (WHERE NOT matched) AS mismatched_count,
                       coalesce(sum(tax_transferred), 0.0000) AS stamped_total
                  FROM stamped_rows
                 GROUP BY currency
            ),
            cancelled AS (
                SELECT btrim(d.currency) AS currency,
                       count(*) AS cancelled_document_count
                  FROM fiscal_document d
                  JOIN sales_orders s ON s.company_id = d.company_id AND s.id = d.source_id
                 WHERE d.company_id = ?
                   AND d.source_type = 'SALES_ORDER'
                   AND d.cancels_fiscal_document_id IS NOT NULL
                   AND s.order_date >= ? AND s.order_date < ?
                 GROUP BY btrim(d.currency)
            ),
            never_stamped AS (
                SELECT btrim(o.currency) AS currency,
                       count(*) AS never_stamped_sales_count
                  FROM sales_orders o
                 WHERE o.company_id = ?
                   AND o.status = 'COMPLETED'
                   AND o.order_date >= ? AND o.order_date < ?
                   AND NOT EXISTS (
                       SELECT 1 FROM fiscal_document d
                        WHERE d.company_id = o.company_id
                          AND d.source_type = 'SALES_ORDER'
                          AND d.source_id = o.id
                          AND d.status = 'STAMPED')
                 GROUP BY btrim(o.currency)
            )
            SELECT coalesce(st.currency, ca.currency, ns.currency) AS currency,
                   coalesce(st.stamped_count, 0) AS stamped_count,
                   coalesce(st.matched_count, 0) AS matched_count,
                   coalesce(st.mismatched_count, 0) AS mismatched_count,
                   coalesce(st.stamped_total, 0.0000) AS stamped_total,
                   coalesce(ns.never_stamped_sales_count, 0) AS never_stamped_sales_count,
                   coalesce(ca.cancelled_document_count, 0) AS cancelled_document_count
              FROM stamped st
              FULL JOIN cancelled ca ON ca.currency = st.currency
              FULL JOIN never_stamped ns ON ns.currency = coalesce(st.currency, ca.currency)
             ORDER BY 1
            """;

    private final JdbcTemplate jdbc;
    private final CurrentUserContext currentUserContext;

    public FiscalDocumentReconciliationService(JdbcTemplate jdbc, CurrentUserContext currentUserContext) {
        this.jdbc = jdbc;
        this.currentUserContext = currentUserContext;
    }

    /**
     * The reconciliation of one business-date range, per currency.
     *
     * @param companyId the company whose documents and sales are read; another company's is a 403
     * @param from the first business date of the range, inclusive, or {@code null} for an open start
     * @param to the last business date of the range, inclusive, or {@code null} for an open end
     * @return one bucket per currency that appears in any of the three populations, ordered by currency — an empty
     *     range is an empty bucket list and never a 404
     * @throws InvalidFiscalReconciliationRangeException when the end is before the start, naming both dates
     */
    @Transactional(readOnly = true)
    public FiscalDocumentReconciliationResponse reconcile(UUID companyId, LocalDate from, LocalDate to) {
        currentUserContext.verifyCompanyAccess(companyId);
        var range = range(from, to);

        var buckets = jdbc.query(
                RECONCILIATION,
                (result, index) -> new FiscalDocumentReconciliationBucketResponse(
                        result.getString("currency"),
                        result.getLong("stamped_count"),
                        result.getLong("matched_count"),
                        result.getLong("mismatched_count"),
                        result.getBigDecimal("stamped_total"),
                        result.getLong("never_stamped_sales_count"),
                        result.getLong("cancelled_document_count")),
                companyId,
                range.from(),
                range.toExclusive(),
                companyId,
                range.from(),
                range.toExclusive(),
                companyId,
                range.from(),
                range.toExclusive());

        return new FiscalDocumentReconciliationResponse(companyId, from, to, buckets);
    }

    /**
     * Validates the range and turns it into the half-open instant window the statements compare against.
     *
     * <p>{@code from} starts at the first instant of its day and {@code to} is exclusive at the first instant of
     * the day after it, so a sale at {@code 23:59:59} of {@code to} belongs to its own period and no microsecond
     * of that day can fall outside the range.</p>
     *
     * @throws InvalidFiscalReconciliationRangeException when the end is before the start, naming both dates
     */
    private static Range range(LocalDate from, LocalDate to) {
        if (from != null && to != null && to.isBefore(from)) {
            throw new InvalidFiscalReconciliationRangeException(from, to);
        }
        var start = (from == null ? OPEN_START : from).atStartOfDay();
        var endExclusive = (to == null ? OPEN_END : to).plusDays(1).atStartOfDay();
        return new Range(start, endExclusive);
    }

    /** The half-open window a statement compares {@code sales_orders.order_date} against. */
    private record Range(LocalDateTime from, LocalDateTime toExclusive) {}
}
