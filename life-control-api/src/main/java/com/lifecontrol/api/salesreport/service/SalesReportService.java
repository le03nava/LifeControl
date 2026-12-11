package com.lifecontrol.api.salesreport.service;

import com.lifecontrol.api.common.auth.CurrentUserContext;
import com.lifecontrol.api.salesreport.dto.SalesPeriodCutBucketResponse;
import com.lifecontrol.api.salesreport.dto.SalesPeriodCutPaymentResponse;
import com.lifecontrol.api.salesreport.dto.SalesPeriodCutResponse;
import com.lifecontrol.api.salesreport.dto.SalesPeriodCutStateCountResponse;
import com.lifecontrol.api.salesreport.dto.SalesPeriodCutTotalsResponse;
import com.lifecontrol.api.salesreport.dto.SalesPeriodCutUnplacedPaymentsResponse;
import com.lifecontrol.api.salesreport.exception.InvalidSalesReportRangeException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The read-only period cut of {@code odd/tasks/sales-report-period-cut.md}: how much a company took in a period,
 * on how many tickets, with how much discount and tax, per store and per currency — and how it was paid.
 *
 * <h2>Why native SQL and no model</h2>
 *
 * <p>This slice adds no entity and reads none. The report is a group by over the document's own money parts and
 * the payment rows, under the tenant's row-level security; {@code JdbcTemplate} states exactly that, and a
 * mapping layer would add a second vocabulary for {@code subtotal}, {@code discountTotal} and {@code taxTotal}
 * without answering anything. The rows it reads were created for this question
 * ({@code SalePayment}: "a drawer report per method") and no reader had aggregated them.</p>
 *
 * <h2>The scope, and why the public method is transactional</h2>
 *
 * <p>Row-level security is installed into the database session by
 * {@code TenantScopeJpaTransactionManager#doBegin}, and a {@code JdbcTemplate} statement inside that transaction
 * reuses the bound connection and therefore inherits the scope. A statement <b>outside</b> a transaction borrows
 * another pooled connection and reads with <b>no</b> scope — {@code ADR-0008} decision 9's failure measured: a
 * report read that way comes back empty and looks clean. {@code @Transactional(readOnly = true)} is what makes
 * the numbers true, and it is not an optimisation.</p>
 *
 * <h2>Five statements, and why they are not one</h2>
 *
 * <p>The wire contract states the reason for the money pair: {@link #BUCKETS} groups by
 * {@code (currency, store)} and {@link #TOTALS} groups by {@code currency} alone, so a bucket-level defect shows
 * as a disagreement between the two instead of silently becoming the total. The payments are three more
 * statements because each answers a question with a different shape — the groups of a bucket keyed by method and
 * direction, the payments whose order is not completed keyed only by currency, and the per-state counts of the
 * documents that took no money. All five run in one read-only transaction, so they read one tenant; each takes
 * its own snapshot under {@code READ COMMITTED}, which a drawer report is reconciled against as it stands.</p>
 *
 * <h2>The four rules every number here obeys</h2>
 *
 * <ol>
 *   <li><b>The range is a business date.</b> {@code from} is inclusive from the first instant of its day and
 *       {@code to} is inclusive through the last instant of that day, compared against
 *       {@code sales_orders.order_date} — the date the sale carries, never the instant the row was written. An
 *       absent bound is an open end, and an inverted range is a 400 that names both values instead of printing
 *       an empty period ({@code S3}).
 *   <li><b>Only {@code COMPLETED} contributes money.</b> Everything else is counted per state beside the totals,
 *       so a period that took nothing and a period with documents waiting for confirmation never print the same
 *       report ({@code S4}).
 *   <li><b>The money is the document's own parts.</b> {@code subtotal}, {@code discountTotal}, {@code taxTotal},
 *       {@code roundingAdjustment} and {@code totalAmount} are read as stored and never recomputed from lines or
 *       from payments; {@code ck_order_total} is what makes them one authority ({@code S5}).
 *   <li><b>A voided payment is not money at all.</b> The tree's rule, already in force in
 *       {@code SalePaymentRepository}, is that a payment is void if and only if a {@code sale_payment_void} row
 *       names it: such a row is excluded, never subtracted ({@code S6}).</li>
 * </ol>
 */
@Service
public class SalesReportService {

    /** The scale every money column of this report carries ({@code NUMERIC(19,4)}). */
    private static final int MONEY_SCALE = 4;

    /**
     * The bound an absent {@code from} becomes. A sentinel and not a {@code NULL} parameter, because an open end
     * is a comparison the query can make, in the shape {@code AccountingReportService} already states.
     */
    private static final LocalDate OPEN_START = LocalDate.of(1, 1, 1);

    /** The bound an absent {@code to} becomes, for the same reason. */
    private static final LocalDate OPEN_END = LocalDate.of(9999, 12, 31);

    /**
     * One bucket per {@code (currency, store)} over the completed orders of the range.
     *
     * <p>The store is <b>left-joined</b>: a store whose catalog row is odd still shows its money instead of
     * disappearing, and its {@code store_name} is then null. {@code count(*) FILTER (WHERE NOT o.enabled)} is
     * the deleted count — a deleted order stays inside the sums, because it did not un-take its money
     * ({@code S8}).</p>
     */
    private static final String BUCKETS = """
            SELECT btrim(o.currency) AS currency,
                   o.company_store_id AS store_id,
                   s.store_name AS store_name,
                   count(*) AS order_count,
                   count(*) FILTER (WHERE NOT o.enabled) AS deleted_order_count,
                   sum(o.subtotal) AS subtotal,
                   sum(o.discount_total) AS discount_total,
                   sum(o.tax_total) AS tax_total,
                   sum(o.rounding_adjustment) AS rounding_adjustment,
                   sum(o.total_amount) AS total_amount
              FROM sales_orders o
              LEFT JOIN company_stores s ON s.company_id = o.company_id AND s.id = o.company_store_id
             WHERE o.company_id = ? AND o.status = 'COMPLETED'
               AND o.order_date >= ? AND o.order_date < ?
             GROUP BY btrim(o.currency), o.company_store_id, s.store_name
             ORDER BY btrim(o.currency), s.store_name, o.company_store_id
            """;

    /**
     * One total per currency over the same completed orders, as its <b>own</b> statement.
     *
     * <p>Never a fold of {@link #BUCKETS}: folding would turn a bucket-level defect into the total, and the
     * contract states that the two must be able to disagree. The predicates are the same on purpose, so they
     * agree today and the agreement is checkable.</p>
     */
    private static final String TOTALS = """
            SELECT btrim(o.currency) AS currency,
                   count(*) AS order_count,
                   count(*) FILTER (WHERE NOT o.enabled) AS deleted_order_count,
                   sum(o.subtotal) AS subtotal,
                   sum(o.discount_total) AS discount_total,
                   sum(o.tax_total) AS tax_total,
                   sum(o.rounding_adjustment) AS rounding_adjustment,
                   sum(o.total_amount) AS total_amount
              FROM sales_orders o
             WHERE o.company_id = ? AND o.status = 'COMPLETED'
               AND o.order_date >= ? AND o.order_date < ?
             GROUP BY btrim(o.currency)
             ORDER BY btrim(o.currency)
            """;

    /**
     * The payment groups of every bucket, keyed by {@code (currency, store, method, direction)}.
     *
     * <p><b>The order's currency, not the payment's</b>: {@code sale_payment} has no currency column, and the
     * money it carried was denominated by the document it paid. The {@code NOT EXISTS} is the void rule
     * {@code SalePaymentRepository} states on the same two columns, so the drawer report and the charge guard
     * cannot drift on what "voided" means. {@code sum(tendered_amount)} stays null when no row of the group
     * stated a tender, which is the truthful answer for a card.</p>
     */
    private static final String BUCKET_PAYMENTS = """
            SELECT btrim(o.currency) AS currency,
                   o.company_store_id AS store_id,
                   p.method_id AS method_id,
                   m.payment_method_name AS method_name,
                   p.direction AS direction,
                   count(*) AS payment_count,
                   sum(p.amount) AS amount,
                   sum(p.tendered_amount) AS tendered_amount,
                   sum(p.change_amount) AS change_amount
              FROM sale_payment p
              JOIN sales_orders o ON o.company_id = p.company_id AND o.id = p.sales_order_id
              LEFT JOIN payment_methods m ON m.id = p.method_id
             WHERE p.company_id = ? AND o.status = 'COMPLETED'
               AND o.order_date >= ? AND o.order_date < ?
               AND NOT EXISTS (
                   SELECT 1 FROM sale_payment_void v
                    WHERE v.payment_id = p.id AND v.company_id = p.company_id)
             GROUP BY btrim(o.currency), o.company_store_id, p.method_id, m.payment_method_name, p.direction
             ORDER BY btrim(o.currency), o.company_store_id, m.payment_method_name, p.direction
            """;

    /**
     * The payments of the range whose order is not {@code COMPLETED}, per currency.
     *
     * <p>Surfaced and neither folded nor dropped ({@code S7}): a cancelled document that already recorded money
     * is a fact the append-only payment table preserves, and the only honest place for it is beside the totals,
     * labelled by its own currency.</p>
     */
    private static final String UNPLACED_PAYMENTS = """
            SELECT btrim(o.currency) AS currency,
                   count(*) AS payment_count,
                   sum(p.amount) AS amount
              FROM sale_payment p
              JOIN sales_orders o ON o.company_id = p.company_id AND o.id = p.sales_order_id
             WHERE p.company_id = ? AND o.status <> 'COMPLETED'
               AND o.order_date >= ? AND o.order_date < ?
               AND NOT EXISTS (
                   SELECT 1 FROM sale_payment_void v
                    WHERE v.payment_id = p.id AND v.company_id = p.company_id)
             GROUP BY btrim(o.currency)
             ORDER BY btrim(o.currency)
            """;

    /**
     * How many documents of the range are in each state that is not {@code COMPLETED}.
     *
     * <p>{@code COMPLETED} is excluded because it is the money and the buckets already count it. The row-level
     * policy bounds the counts to the transaction's tenant, and {@code enabled} is deliberately not filtered:
     * a deleted document still happened.</p>
     */
    private static final String ORDERS_NOT_COMPLETED = """
            SELECT o.status AS status, count(*) AS order_count
              FROM sales_orders o
             WHERE o.company_id = ? AND o.status <> 'COMPLETED'
               AND o.order_date >= ? AND o.order_date < ?
             GROUP BY o.status
             ORDER BY o.status
            """;

    private final JdbcTemplate jdbc;
    private final CurrentUserContext currentUserContext;

    public SalesReportService(JdbcTemplate jdbc, CurrentUserContext currentUserContext) {
        this.jdbc = jdbc;
        this.currentUserContext = currentUserContext;
    }

    /**
     * The period cut of a range: the buckets, the totals per currency, the counts beside them and the payments
     * with no completed order.
     *
     * @param companyId the company whose sales are read; another company's is a 403
     * @param from the first business date of the range, inclusive, or {@code null} for an open start
     * @param to the last business date of the range, inclusive, or {@code null} for an open end
     * @return the whole range in one response — no pagination, because the payload is a bucket per store and not
     *     a list of documents
     * @throws InvalidSalesReportRangeException when the end is before the start, naming both dates
     */
    @Transactional(readOnly = true)
    public SalesPeriodCutResponse periodCut(UUID companyId, LocalDate from, LocalDate to) {
        currentUserContext.verifyCompanyAccess(companyId);
        var range = range(from, to);

        var payments = bucketPayments(companyId, range);
        var buckets = jdbc.query(
                BUCKETS,
                (result, index) -> {
                    var orderCount = result.getLong("order_count");
                    var totalAmount = result.getBigDecimal("total_amount");
                    var key = new BucketKey(result.getString("currency"), result.getObject("store_id", UUID.class));
                    return new SalesPeriodCutBucketResponse(
                            key.currency(),
                            key.storeId(),
                            result.getString("store_name"),
                            orderCount,
                            result.getLong("deleted_order_count"),
                            result.getBigDecimal("subtotal"),
                            result.getBigDecimal("discount_total"),
                            result.getBigDecimal("tax_total"),
                            result.getBigDecimal("rounding_adjustment"),
                            totalAmount,
                            averageTicket(totalAmount, orderCount),
                            payments.getOrDefault(key, List.of()));
                },
                companyId,
                range.from(),
                range.toExclusive());

        var totals = jdbc.query(
                TOTALS,
                (result, index) -> {
                    var orderCount = result.getLong("order_count");
                    var totalAmount = result.getBigDecimal("total_amount");
                    return new SalesPeriodCutTotalsResponse(
                            result.getString("currency"),
                            orderCount,
                            result.getLong("deleted_order_count"),
                            result.getBigDecimal("subtotal"),
                            result.getBigDecimal("discount_total"),
                            result.getBigDecimal("tax_total"),
                            result.getBigDecimal("rounding_adjustment"),
                            totalAmount,
                            averageTicket(totalAmount, orderCount));
                },
                companyId,
                range.from(),
                range.toExclusive());

        var states = jdbc.query(
                ORDERS_NOT_COMPLETED,
                (result, index) ->
                        new SalesPeriodCutStateCountResponse(result.getString("status"), result.getLong("order_count")),
                companyId,
                range.from(),
                range.toExclusive());

        var unplaced = jdbc.query(
                UNPLACED_PAYMENTS,
                (result, index) -> new SalesPeriodCutUnplacedPaymentsResponse(
                        result.getString("currency"), result.getLong("payment_count"), result.getBigDecimal("amount")),
                companyId,
                range.from(),
                range.toExclusive());

        return new SalesPeriodCutResponse(companyId, from, to, buckets, totals, states, unplaced);
    }

    /**
     * The payment groups of the range, folded into the bucket they belong to.
     *
     * <p>Keyed by {@code (currency, store)} and not by the store alone: one store can hold two currencies, and a
     * group keyed by the store would attach MXN money to the USD bucket of that store.</p>
     */
    private Map<BucketKey, List<SalesPeriodCutPaymentResponse>> bucketPayments(UUID companyId, Range range) {
        Map<BucketKey, List<SalesPeriodCutPaymentResponse>> folded = new LinkedHashMap<>();
        jdbc.query(
                BUCKET_PAYMENTS,
                result -> {
                    var key = new BucketKey(result.getString("currency"), result.getObject("store_id", UUID.class));
                    folded.computeIfAbsent(key, ignored -> new ArrayList<>())
                            .add(new SalesPeriodCutPaymentResponse(
                                    result.getObject("method_id", UUID.class),
                                    result.getString("method_name"),
                                    result.getString("direction"),
                                    result.getLong("payment_count"),
                                    result.getBigDecimal("amount"),
                                    result.getBigDecimal("tendered_amount"),
                                    result.getBigDecimal("change_amount")));
                },
                companyId,
                range.from(),
                range.toExclusive());
        return folded;
    }

    /**
     * {@code totalAmount / orderCount} at the schema's scale, or {@code null} when there is no completed order.
     *
     * <p><b>Null and never zero</b> ({@code S5}): a zero average ticket would read as a real, empty ticket
     * instead of as a period that completed nothing.</p>
     */
    private static BigDecimal averageTicket(BigDecimal totalAmount, long orderCount) {
        if (orderCount <= 0 || totalAmount == null) {
            return null;
        }
        return totalAmount.divide(BigDecimal.valueOf(orderCount), MONEY_SCALE, RoundingMode.HALF_UP);
    }

    /**
     * Validates the range and turns it into the half-open instant window the statements compare against.
     *
     * <p>{@code from} starts at the first instant of its day and {@code to} is exclusive at the first instant of
     * the day after it, so a sale at {@code 23:59:59} of {@code to} belongs to its own period and no microsecond
     * of that day can fall outside the range.</p>
     *
     * @throws InvalidSalesReportRangeException when the end is before the start, naming both dates
     */
    private static Range range(LocalDate from, LocalDate to) {
        if (from != null && to != null && to.isBefore(from)) {
            throw new InvalidSalesReportRangeException(from, to);
        }
        var start = (from == null ? OPEN_START : from).atStartOfDay();
        var endExclusive = (to == null ? OPEN_END : to).plusDays(1).atStartOfDay();
        return new Range(start, endExclusive);
    }

    /** The half-open window a statement compares {@code sales_orders.order_date} against. */
    private record Range(LocalDateTime from, LocalDateTime toExclusive) {}

    /** The identity of a bucket: a store does not determine a currency, so both are part of it. */
    private record BucketKey(String currency, UUID storeId) {}
}
