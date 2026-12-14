package com.lifecontrol.api.salesreport.service;

import com.lifecontrol.api.common.auth.CurrentUserContext;
import com.lifecontrol.api.salesreport.dto.SalesByCustomerBucketResponse;
import com.lifecontrol.api.salesreport.dto.SalesByCustomerCounterSaleResponse;
import com.lifecontrol.api.salesreport.dto.SalesByCustomerResponse;
import com.lifecontrol.api.salesreport.dto.SalesByCustomerTotalsResponse;
import com.lifecontrol.api.salesreport.dto.SalesByItemBucketResponse;
import com.lifecontrol.api.salesreport.dto.SalesByItemCancelledLinesResponse;
import com.lifecontrol.api.salesreport.dto.SalesByItemResponse;
import com.lifecontrol.api.salesreport.dto.SalesByItemTotalsResponse;
import com.lifecontrol.api.salesreport.dto.SalesDiscountBucketResponse;
import com.lifecontrol.api.salesreport.dto.SalesPeriodCutBucketResponse;
import com.lifecontrol.api.salesreport.dto.SalesPeriodCutPaymentResponse;
import com.lifecontrol.api.salesreport.dto.SalesPeriodCutResponse;
import com.lifecontrol.api.salesreport.dto.SalesPeriodCutStateCountResponse;
import com.lifecontrol.api.salesreport.dto.SalesPeriodCutTotalsResponse;
import com.lifecontrol.api.salesreport.dto.SalesPeriodCutUnplacedPaymentsResponse;
import com.lifecontrol.api.salesreport.dto.SalesShiftCutBucketResponse;
import com.lifecontrol.api.salesreport.dto.SalesShiftCutMisplacedOrderResponse;
import com.lifecontrol.api.salesreport.dto.SalesShiftCutResponse;
import com.lifecontrol.api.salesreport.dto.SalesShiftCutUnassignedResponse;
import com.lifecontrol.api.salesreport.dto.SalesTaxBucketResponse;
import com.lifecontrol.api.salesreport.dto.SalesTaxCancelledLinesResponse;
import com.lifecontrol.api.salesreport.dto.SalesTaxDiscountResponse;
import com.lifecontrol.api.salesreport.dto.SalesTaxTotalsResponse;
import com.lifecontrol.api.salesreport.exception.InvalidSalesReportRangeException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.ResultSet;
import java.sql.SQLException;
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
 * The read-only sales reports of this package: the period cut of {@code odd/tasks/sales-report-period-cut.md} —
 * how much a company took in a period, on how many tickets, with how much discount and tax, per store and per
 * currency, and how it was paid — and the report by item of {@code odd/tasks/sales-report-by-item.md} — what
 * actually sold of each variant, with the margin the ledger froze and the lines that were cancelled beside it.
 *
 * <p>The third report of the family — {@code odd/tasks/sales-report-by-customer.md} — reads the same header
 * grain as the period cut and groups it by {@code (currency, customer)} instead of {@code (currency, store)},
 * with a customer's lifetime purchase dates and a counter-sale bucket of its own for the orders that name no
 * receiver.</p>
 *
 * <h2>The second report reads a different grain of the same tree</h2>
 *
 * <p>The period cut reads the <b>document's</b> own parts, because the question is how much the store took. The
 * report by item reads the <b>line's</b> parts, because the question is what sold, and the two are not a
 * restatement of each other: a document's breakdown is written from its {@code enabled} lines with no
 * {@code status} predicate, so a cancelled line stays inside the document and outside the sale, and the report
 * states that difference as its own figures instead of hiding it. The margin adds a third authority, the frozen
 * cost of {@code stock_allocation}, and the same rule holds: it is read, never recomputed.</p>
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

    /**
     * One bucket per {@code (currency, store, shift)} over the completed orders of the range — {@code S1}, {@code
     * S2} of {@code odd/tasks/sales-report-period-cut-by-shift.md}.
     *
     * <p><b>The shift is joined through the document's own store, and that join is the whole rule.</b>
     * {@code shifts} carries no {@code company_id} ({@code V1:448-458}), so the tenant enters only through
     * {@code company_stores}: {@code sh.company_store_id = o.company_store_id} is what makes a shift belong to
     * this store and this company at once. A sale whose {@code shift_id} names another store's shift matches no
     * row here at all and is named by {@link #SHIFT_MISPLACED_ORDERS} instead of being folded into a bucket it
     * does not belong to ({@code S5}).</p>
     *
     * <p><b>{@code shifts.status} and {@code shifts.enabled} are not filtered.</b> Closing a shift is the moment
     * its takings are read, so a closed shift must report them; a disabled shift is counted the way a logically
     * deleted document is — inside the money, with the row still named by its id and its {@code opened_at}.</p>
     *
     * <p><b>Its own statement, never a fold of {@link #BUCKETS}.</b> The two group the same predicate at two
     * grains, so a defect in a shift bucket disagrees with the store bucket instead of becoming it ({@code S6}).
     * The money columns are the cut's own, read as stored.</p>
     */
    private static final String SHIFT_BUCKETS = """
            SELECT btrim(o.currency) AS currency,
                   o.company_store_id AS store_id,
                   s.store_name AS store_name,
                   o.shift_id AS shift_id,
                   sh.opened_at AS opened_at,
                   count(*) AS order_count,
                   count(*) FILTER (WHERE NOT o.enabled) AS deleted_order_count,
                   sum(o.subtotal) AS subtotal,
                   sum(o.discount_total) AS discount_total,
                   sum(o.tax_total) AS tax_total,
                   sum(o.rounding_adjustment) AS rounding_adjustment,
                   sum(o.total_amount) AS total_amount
              FROM sales_orders o
              JOIN shifts sh ON sh.id = o.shift_id AND sh.company_store_id = o.company_store_id
              LEFT JOIN company_stores s ON s.company_id = o.company_id AND s.id = o.company_store_id
             WHERE o.company_id = ? AND o.status = 'COMPLETED'
               AND o.order_date >= ? AND o.order_date < ?
               AND o.shift_id IS NOT NULL
             GROUP BY btrim(o.currency), o.company_store_id, s.store_name, o.shift_id, sh.opened_at
             ORDER BY btrim(o.currency), s.store_name, o.company_store_id, sh.opened_at, o.shift_id
            """;

    /**
     * The completed documents of the range whose {@code shift_id} is null, counted per {@code (currency,
     * store)} — {@code ordersWithoutShift} of {@code S4}.
     *
     * <p>A count with its money and never a bucket with a null shift: a null shift printed as a bucket reads
     * like a value ({@code S4}). The {@code total_amount} is what makes the range reconcile, because these
     * documents are in {@link #TOTALS} and in no bucket.</p>
     */
    private static final String SHIFT_UNASSIGNED = """
            SELECT btrim(o.currency) AS currency,
                   o.company_store_id AS store_id,
                   s.store_name AS store_name,
                   count(*) AS order_count,
                   count(*) FILTER (WHERE NOT o.enabled) AS deleted_order_count,
                   sum(o.total_amount) AS total_amount
              FROM sales_orders o
              LEFT JOIN company_stores s ON s.company_id = o.company_id AND s.id = o.company_store_id
             WHERE o.company_id = ? AND o.status = 'COMPLETED'
               AND o.order_date >= ? AND o.order_date < ?
               AND o.shift_id IS NULL
             GROUP BY btrim(o.currency), o.company_store_id, s.store_name
             ORDER BY btrim(o.currency), s.store_name, o.company_store_id
            """;

    /**
     * The completed documents of the range whose {@code shift_id} names a shift of a <b>different</b> store —
     * {@code S5}.
     *
     * <p>Named one row per document, with both stores and the money, so the remainder of the reconciliation has
     * an owner and a correction has an id to look at. The complement of {@link #SHIFT_BUCKETS}'s join: the same
     * predicate, negated, which is why the two cannot leave a document unaccounted for.</p>
     */
    private static final String SHIFT_MISPLACED_ORDERS = """
            SELECT o.id AS order_id,
                   o.order_number AS order_number,
                   o.company_store_id AS store_id,
                   s.store_name AS store_name,
                   o.shift_id AS shift_id,
                   sh.company_store_id AS shift_store_id,
                   ss.store_name AS shift_store_name,
                   btrim(o.currency) AS currency,
                   o.total_amount AS total_amount
              FROM sales_orders o
              JOIN shifts sh ON sh.id = o.shift_id
              LEFT JOIN company_stores s ON s.company_id = o.company_id AND s.id = o.company_store_id
              LEFT JOIN company_stores ss ON ss.company_id = o.company_id AND ss.id = sh.company_store_id
             WHERE o.company_id = ? AND o.status = 'COMPLETED'
               AND o.order_date >= ? AND o.order_date < ?
               AND o.shift_id IS NOT NULL
               AND sh.company_store_id <> o.company_store_id
             ORDER BY o.order_date, o.id
            """;

    /**
     * One bucket per {@code (currency, store, variant)} over the completed orders of the range, with the sold
     * half and the cancelled half of the same bucket <b>in the same row</b>.
     *
     * <p><b>Why the cancelled half is a {@code FILTER} and not a second statement.</b> A bucket whose only
     * activity in the range was a cancelled line still exists, and it exists precisely because its cancelled
     * figures are askable: a second statement keyed by the bucket would have to invent that row, and the two
     * statements could then disagree about which buckets exist. Splitting one group by predicate keeps the
     * identity — {@code (currency, store, variant)} — written once.</p>
     *
     * <p><b>Why {@code i.enabled} is in the {@code WHERE} and {@code i.status} is not.</b> A disabled line was
     * removed from the document and is not part of either half; a cancelled one keeps {@code enabled = true} and
     * keeps its money, which is exactly the half this row states beside the sold one. So {@code enabled} selects
     * the rows and {@code status} only splits them.</p>
     *
     * <p><b>Why the names are the snapshots and never the catalog.</b> The snapshot is frozen per line and a
     * variant can be renamed between two sales, so the bucket carries the name of its <b>most recent</b> line —
     * the name the last sale of that variant used. A join to {@code products} would print today's name over a
     * range that sold under another one.</p>
     *
     * <p>The store is <b>left-joined</b>, for the reason the period cut states: a store whose catalog row is odd
     * still reports its money and carries a null name.</p>
     */
    private static final String ITEM_BUCKETS = """
            SELECT btrim(o.currency) AS currency,
                   o.company_store_id AS store_id,
                   s.store_name AS store_name,
                   i.product_variant_id AS variant_id,
                   (array_agg(i.product_name_snapshot ORDER BY i.created_at DESC, i.id DESC))[1] AS product_name,
                   (array_agg(i.variant_name_snapshot ORDER BY i.created_at DESC, i.id DESC))[1] AS variant_name,
                   count(DISTINCT o.id) FILTER (WHERE i.status <> 'CANCELLED') AS order_count,
                   count(*) FILTER (WHERE i.status <> 'CANCELLED') AS line_count,
                   coalesce(sum(i.quantity) FILTER (WHERE i.status <> 'CANCELLED'), 0) AS quantity,
                   coalesce(sum(i.subtotal) FILTER (WHERE i.status <> 'CANCELLED'), 0) AS subtotal,
                   coalesce(sum(i.discount_applied) FILTER (WHERE i.status <> 'CANCELLED'), 0)
                       AS discount_total,
                   coalesce(sum(i.tax_amount) FILTER (WHERE i.status <> 'CANCELLED'), 0) AS tax_total,
                   coalesce(sum(i.final_price) FILTER (WHERE i.status <> 'CANCELLED'), 0) AS total_amount,
                   count(*) FILTER (WHERE i.status = 'CANCELLED') AS cancelled_line_count,
                   coalesce(sum(i.subtotal) FILTER (WHERE i.status = 'CANCELLED'), 0)
                       AS cancelled_subtotal,
                   coalesce(sum(i.tax_amount) FILTER (WHERE i.status = 'CANCELLED'), 0)
                       AS cancelled_tax_total,
                   coalesce(sum(i.final_price) FILTER (WHERE i.status = 'CANCELLED'), 0)
                       AS cancelled_total_amount
              FROM sales_order_items i
              JOIN sales_orders o ON o.company_id = ? AND o.id = i.sales_order_id
              LEFT JOIN company_stores s ON s.company_id = o.company_id AND s.id = o.company_store_id
             WHERE o.status = 'COMPLETED'
               AND o.order_date >= ? AND o.order_date < ?
               AND i.enabled
             GROUP BY btrim(o.currency), o.company_store_id, s.store_name, i.product_variant_id
             ORDER BY btrim(o.currency), s.store_name, o.company_store_id, i.product_variant_id
            """;

    /**
     * One total per currency over the same lines, as its <b>own</b> statement.
     *
     * <p>Never a fold of {@link #ITEM_BUCKETS}: folding would turn a bucket-level defect into the total, and the
     * contract is that the two must be able to disagree. The predicates are the same on purpose, so they agree
     * today and the agreement is checkable, and the {@code FILTER} split is the same for the same reason.</p>
     */
    private static final String ITEM_TOTALS = """
            SELECT btrim(o.currency) AS currency,
                   count(DISTINCT o.id) FILTER (WHERE i.status <> 'CANCELLED') AS order_count,
                   count(*) FILTER (WHERE i.status <> 'CANCELLED') AS line_count,
                   coalesce(sum(i.quantity) FILTER (WHERE i.status <> 'CANCELLED'), 0) AS quantity,
                   coalesce(sum(i.subtotal) FILTER (WHERE i.status <> 'CANCELLED'), 0) AS subtotal,
                   coalesce(sum(i.discount_applied) FILTER (WHERE i.status <> 'CANCELLED'), 0)
                       AS discount_total,
                   coalesce(sum(i.tax_amount) FILTER (WHERE i.status <> 'CANCELLED'), 0) AS tax_total,
                   coalesce(sum(i.final_price) FILTER (WHERE i.status <> 'CANCELLED'), 0) AS total_amount,
                   count(*) FILTER (WHERE i.status = 'CANCELLED') AS cancelled_line_count,
                   coalesce(sum(i.subtotal) FILTER (WHERE i.status = 'CANCELLED'), 0)
                       AS cancelled_subtotal,
                   coalesce(sum(i.tax_amount) FILTER (WHERE i.status = 'CANCELLED'), 0)
                       AS cancelled_tax_total,
                   coalesce(sum(i.final_price) FILTER (WHERE i.status = 'CANCELLED'), 0)
                       AS cancelled_total_amount
              FROM sales_order_items i
              JOIN sales_orders o ON o.company_id = ? AND o.id = i.sales_order_id
             WHERE o.status = 'COMPLETED'
               AND o.order_date >= ? AND o.order_date < ?
               AND i.enabled
             GROUP BY btrim(o.currency)
             ORDER BY btrim(o.currency)
            """;

    /**
     * The cost the ledger froze for the sold lines of the range, per {@code (currency, store, variant)}.
     *
     * <p><b>This is the {@code COST_OF_SALES} definition, not a second one.</b> The allocation rows are the same
     * ones {@code AccountingReportService} posts that entry from, reached from the line through its sale
     * movement, so this report and {@code /accounting/gross-margin} cannot print two costs for one sale.</p>
     *
     * <p><b>Why the two predicates on the movement.</b> {@code uq_movement_source} is not one movement per line —
     * it is {@code (source_type, source_id, movement_type, store_location_id, write_seq)} — so a line can carry
     * several sale movements and a movement several allocations. Summing over all of them and dividing by the
     * quantity they carried is the quantity-weighted mean the spec asks for, and it is the only mean that survives
     * a sale that drained two layers at two costs. A reversal is not a cost of this sale, so it is excluded.</p>
     *
     * <p><b>Why a bucket with no row here gets {@code null} and not zero.</b> An order that never completed has no
     * allocations at all — stock is booked by the charge — so an absent row is a real, frequent answer, and a zero
     * would print a 100% margin nobody earned.</p>
     */
    private static final String ITEM_COST = """
            SELECT btrim(o.currency) AS currency,
                   o.company_store_id AS store_id,
                   i.product_variant_id AS variant_id,
                   sum(a.quantity * a.unit_cost) AS cost_amount,
                   sum(a.quantity) AS costed_quantity
              FROM sales_order_items i
              JOIN sales_orders o ON o.company_id = ? AND o.id = i.sales_order_id
              JOIN stock_movement m
                ON m.company_id = o.company_id
               AND m.source_type = 'SALES_ORDER_ITEM'
               AND m.source_id = i.id
               AND m.movement_type = 'SALE'
               AND m.reverses_movement_id IS NULL
              JOIN stock_allocation a ON a.company_id = o.company_id AND a.out_movement_id = m.id
             WHERE o.status = 'COMPLETED'
               AND o.order_date >= ? AND o.order_date < ?
               AND i.enabled
               AND i.status <> 'CANCELLED'
             GROUP BY btrim(o.currency), o.company_store_id, i.product_variant_id
            """;

    /**
     * The tax charged, keyed by the code and the rate that produced it, per {@code (currency, store)}.
     *
     * <p><b>Why the rate is part of the key.</b> The code says what was charged and the rate says how much; two
     * lines of the same code under 8% and 16% are two answers, and folding them would print a rate nobody applied.
     * The pair comes from the line's frozen snapshot ({@code V81:87-88}), never from {@code tax_rate}'s catalog,
     * whose rows carry the region axis and change: a later rate must not restate a past sale.</p>
     *
     * <p><b>Why the base is {@code subtotal - discount_applied} and not {@code subtotal}.</b> The schema derives
     * {@code tax_amount = round((subtotal - discount_applied) * tax_rate, 4)} ({@code V81:171}, {@code V90:61-62}),
     * so the money the rate was applied to is the subtotal minus the discount. Summing {@code subtotal} alone would
     * print a base that never existed and that the tax does not divide into even where it can.</p>
     *
     * <p><b>Why the discount is three figures and not one.</b> {@code discount_applied} is stated per line, and
     * {@code promotion_id} is the column that says whether a promotion explains it — so the split into the two
     * {@code FILTER} halves answers "what did promotions cost" without a join to the promotions catalog, which a
     * rename or a deletion there would otherwise let restate. The whole is stated beside its halves on purpose: an
     * identity the report prints is checkable, one the Java side enforces by subtraction is not.</p>
     *
     * <p><b>Why a cancelled line is stated and not merely dropped.</b> Cancelling writes only {@code status}
     * ({@code SalesOrderService.java:1365}), so the row keeps {@code enabled = true}, keeps its derived tax and stays
     * inside its document's {@code tax_total}. Filtering on {@code status} therefore tells the truth about what
     * sold and lands below the document; the cancelled figures are printed beside the money so the reader can add
     * them back, which is what this report's subject — whether what was charged agrees with what was declared in
     * full — needs.</p>
     */
    private static final String TAX_BUCKETS = """
            SELECT btrim(o.currency) AS currency,
                   o.company_store_id AS store_id,
                   s.store_name AS store_name,
                   i.tax_code AS tax_code,
                   i.tax_rate AS tax_rate,
                   count(*) FILTER (WHERE i.status <> 'CANCELLED') AS line_count,
                   coalesce(sum(i.subtotal - i.discount_applied) FILTER (WHERE i.status <> 'CANCELLED'), 0)
                       AS base,
                   coalesce(sum(i.tax_amount) FILTER (WHERE i.status <> 'CANCELLED'), 0) AS tax_amount,
                   coalesce(sum(i.final_price) FILTER (WHERE i.status <> 'CANCELLED'), 0) AS total_amount,
                   coalesce(sum(i.discount_applied) FILTER (WHERE i.status <> 'CANCELLED'), 0)
                       AS discount_total,
                   coalesce(sum(i.discount_applied) FILTER (WHERE i.status <> 'CANCELLED'
                                                             AND i.promotion_id IS NOT NULL), 0)
                       AS promotion_discount_total,
                   coalesce(sum(i.discount_applied) FILTER (WHERE i.status <> 'CANCELLED'
                                                             AND i.promotion_id IS NULL), 0)
                       AS unexplained_discount_total,
                   count(*) FILTER (WHERE i.status = 'CANCELLED') AS cancelled_line_count,
                   coalesce(sum(i.subtotal - i.discount_applied) FILTER (WHERE i.status = 'CANCELLED'), 0)
                       AS cancelled_base,
                   coalesce(sum(i.discount_applied) FILTER (WHERE i.status = 'CANCELLED'), 0)
                       AS cancelled_discount_total,
                   coalesce(sum(i.tax_amount) FILTER (WHERE i.status = 'CANCELLED'), 0)
                       AS cancelled_tax_total,
                   coalesce(sum(i.final_price) FILTER (WHERE i.status = 'CANCELLED'), 0)
                       AS cancelled_total_amount
              FROM sales_order_items i
              JOIN sales_orders o ON o.company_id = ? AND o.id = i.sales_order_id
              LEFT JOIN company_stores s ON s.company_id = o.company_id AND s.id = o.company_store_id
             WHERE o.status = 'COMPLETED'
               AND o.order_date >= ? AND o.order_date < ?
               AND i.enabled
             GROUP BY btrim(o.currency), o.company_store_id, s.store_name, i.tax_code, i.tax_rate
             ORDER BY btrim(o.currency), s.store_name, o.company_store_id, i.tax_code, i.tax_rate
            """;

    /**
     * One total per currency over the same lines, as its <b>own</b> statement.
     *
     * <p>Never a fold of {@link #TAX_BUCKETS}: folding would turn a bucket-level defect into the total, and the
     * contract is that the two must be able to disagree. The predicates are the same on purpose, so they agree
     * today and the agreement is checkable — the {@code FILTER} splits included. {@code orderCount} counts documents
     * and not lines, because one order can carry several tax codes: a bucket's {@code lineCount} sums to this
     * total's, and its order count cannot, which is the asymmetry that makes the two mutually checkable.</p>
     */
    private static final String TAX_TOTALS = """
            SELECT btrim(o.currency) AS currency,
                   count(DISTINCT o.id) FILTER (WHERE i.status <> 'CANCELLED') AS order_count,
                   count(*) FILTER (WHERE i.status <> 'CANCELLED') AS line_count,
                   coalesce(sum(i.subtotal - i.discount_applied) FILTER (WHERE i.status <> 'CANCELLED'), 0)
                       AS base,
                   coalesce(sum(i.tax_amount) FILTER (WHERE i.status <> 'CANCELLED'), 0) AS tax_amount,
                   coalesce(sum(i.final_price) FILTER (WHERE i.status <> 'CANCELLED'), 0) AS total_amount,
                   coalesce(sum(i.discount_applied) FILTER (WHERE i.status <> 'CANCELLED'), 0)
                       AS discount_total,
                   coalesce(sum(i.discount_applied) FILTER (WHERE i.status <> 'CANCELLED'
                                                             AND i.promotion_id IS NOT NULL), 0)
                       AS promotion_discount_total,
                   coalesce(sum(i.discount_applied) FILTER (WHERE i.status <> 'CANCELLED'
                                                             AND i.promotion_id IS NULL), 0)
                       AS unexplained_discount_total,
                   count(*) FILTER (WHERE i.status = 'CANCELLED') AS cancelled_line_count,
                   coalesce(sum(i.subtotal - i.discount_applied) FILTER (WHERE i.status = 'CANCELLED'), 0)
                       AS cancelled_base,
                   coalesce(sum(i.discount_applied) FILTER (WHERE i.status = 'CANCELLED'), 0)
                       AS cancelled_discount_total,
                   coalesce(sum(i.tax_amount) FILTER (WHERE i.status = 'CANCELLED'), 0)
                       AS cancelled_tax_total,
                   coalesce(sum(i.final_price) FILTER (WHERE i.status = 'CANCELLED'), 0)
                       AS cancelled_total_amount
              FROM sales_order_items i
              JOIN sales_orders o ON o.company_id = ? AND o.id = i.sales_order_id
             WHERE o.status = 'COMPLETED'
               AND o.order_date >= ? AND o.order_date < ?
               AND i.enabled
             GROUP BY btrim(o.currency)
             ORDER BY btrim(o.currency)
            """;

    /**
     * What the discounts of one store cost, split by whether a promotion explains them, per {@code (currency,
     * store)}.
     *
     * <p><b>Why its own statement instead of a fold of {@link #TAX_BUCKETS}.</b> The tax bucket is keyed by code and
     * rate, so folding its discount figures by store would make a bucket-level defect invisible in the answer to
     * "what did promotions cost" — the same reason every total in this package has its own statement. The grain
     * here is {@code (currency, store)}, which is the grain a promotion is asked about.</p>
     *
     * <p><b>Why the counts.</b> A large promotional spend and a single deeply discounted sale cost the same and are
     * not the same fact, so each side carries how many lines produced it. Cancelled lines are out, on the same
     * predicate the money above uses: a cancelled line did not sell, so its discount cost nothing.</p>
     *
     * <p><b>And why the cancelled discount is stated beside the sold one.</b> {@code discount_total} holds what the
     * sold lines cost, while {@code sales_orders.discount_total} still holds what the cancelled ones would have
     * cost too — a cancellation writes only {@code status} and never restates the parts above it. The two figures
     * here add up to the document's own, so the reader reconciles instead of discovering a remainder; the tax
     * report's {@code cancelledLines} states the same pair for tax and base.</p>
     */
    private static final String DISCOUNTS = """
            SELECT btrim(o.currency) AS currency,
                   o.company_store_id AS store_id,
                   s.store_name AS store_name,
                   coalesce(sum(i.discount_applied) FILTER (WHERE i.status <> 'CANCELLED'), 0)
                       AS discount_total,
                   coalesce(sum(i.discount_applied) FILTER (WHERE i.status <> 'CANCELLED'
                                                             AND i.promotion_id IS NOT NULL), 0)
                       AS promotion_discount_total,
                   coalesce(sum(i.discount_applied) FILTER (WHERE i.status <> 'CANCELLED'
                                                             AND i.promotion_id IS NULL), 0)
                       AS unexplained_discount_total,
                   count(*) FILTER (WHERE i.status <> 'CANCELLED' AND i.promotion_id IS NOT NULL)
                       AS promotion_line_count,
                   count(*) FILTER (WHERE i.status <> 'CANCELLED' AND i.promotion_id IS NULL)
                       AS other_line_count,
                   count(*) FILTER (WHERE i.status = 'CANCELLED') AS cancelled_line_count,
                   coalesce(sum(i.discount_applied) FILTER (WHERE i.status = 'CANCELLED'), 0)
                       AS cancelled_discount_total
              FROM sales_order_items i
              JOIN sales_orders o ON o.company_id = ? AND o.id = i.sales_order_id
              LEFT JOIN company_stores s ON s.company_id = o.company_id AND s.id = o.company_store_id
             WHERE o.status = 'COMPLETED'
               AND o.order_date >= ? AND o.order_date < ?
               AND i.enabled
             GROUP BY btrim(o.currency), o.company_store_id, s.store_name
             ORDER BY btrim(o.currency), s.store_name, o.company_store_id
            """;

    /**
     * One bucket per {@code (currency, customer)} over the completed orders of the range that name a receiver,
     * with the customer's lifetime purchase dates read beside the range's own money.
     *
     * <p><b>Why the lifetime aggregate is a second CTE and not {@code min}/{@code max} of the range.</b>
     * {@code firstPurchase} and {@code lastPurchase} are facts about the customer across <b>all</b> their
     * completed orders in the tenant ({@code S8}), so {@code lifetime} groups by {@code customer_id} with no
     * range predicate and the bucket joins it. Reading the pair inside the range would print the same two dates
     * for every customer who bought once in the period, and {@code returning} would be false for all of them
     * ({@code S3}).</p>
     *
     * <p><b>Why the customer is left-joined.</b> {@code sales_orders} carries no name snapshot, so
     * {@code customers} is the only source of the name; {@code V106}'s composite key guarantees the row, and the
     * join is left so an odd catalog row still reports its money with a null name. {@code c.enabled} is
     * deliberately not filtered: a disabled customer still resolves its name ({@code S4}).</p>
     *
     * <p><b>{@code count(*) FILTER (WHERE NOT o.enabled)}</b> counts the logically deleted orders among the
     * included ones — a deleted order did not un-take its money — exactly as the period cut does, so the two
     * reconcile ({@code S7}). The order is deterministic: currency, the largest bucket, then the name;
     * {@code customer_id} breaks the last tie.</p>
     */
    private static final String CUSTOMER_BUCKETS = """
            WITH lifetime AS (
                SELECT o.customer_id AS customer_id,
                       min(o.order_date::date) AS first_purchase,
                       max(o.order_date::date) AS last_purchase
                  FROM sales_orders o
                 WHERE o.company_id = ? AND o.status = 'COMPLETED'
                   AND o.customer_id IS NOT NULL
                 GROUP BY o.customer_id
            )
            SELECT btrim(o.currency) AS currency,
                   o.customer_id AS customer_id,
                   c.name AS customer_name,
                   count(*) AS order_count,
                   count(*) FILTER (WHERE NOT o.enabled) AS deleted_order_count,
                   sum(o.total_amount) AS total_amount,
                   l.first_purchase AS first_purchase,
                   l.last_purchase AS last_purchase
              FROM sales_orders o
              JOIN lifetime l ON l.customer_id = o.customer_id
              LEFT JOIN customers c ON c.company_id = o.company_id AND c.id = o.customer_id
             WHERE o.company_id = ? AND o.status = 'COMPLETED'
               AND o.order_date >= ? AND o.order_date < ?
               AND o.customer_id IS NOT NULL
             GROUP BY btrim(o.currency), o.customer_id, c.name, l.first_purchase, l.last_purchase
             ORDER BY btrim(o.currency), sum(o.total_amount) DESC, c.name ASC, o.customer_id ASC
            """;

    /**
     * The counter sales of the range: one bucket per currency over the completed orders that name no receiver
     * ({@code S4} of {@code odd/tasks/sales-report-by-customer.md}).
     *
     * <p><b>Why it is its own statement and never a customer bucket.</b> {@code sales_orders.customer_id} is
     * nullable since {@code V105} and the seeded {@code 'Cliente General'} was deleted on purpose: a null is a
     * fact about the sale — nobody to invoice — and not a missing value, so there is no customer to group by and
     * no name to print ({@code S5}). The row it produces carries no name and no id, and it is never folded into a
     * customer bucket.</p>
     */
    private static final String COUNTER_SALES = """
            SELECT btrim(o.currency) AS currency,
                   count(*) AS order_count,
                   count(*) FILTER (WHERE NOT o.enabled) AS deleted_order_count,
                   sum(o.total_amount) AS total_amount
              FROM sales_orders o
             WHERE o.company_id = ? AND o.status = 'COMPLETED'
               AND o.order_date >= ? AND o.order_date < ?
               AND o.customer_id IS NULL
             GROUP BY btrim(o.currency)
             ORDER BY btrim(o.currency)
            """;

    /**
     * One total per currency over every completed order of the range, as its <b>own</b> statement.
     *
     * <p>Never a fold of {@link #CUSTOMER_BUCKETS} plus {@link #COUNTER_SALES}: folding them would turn a
     * bucket-level defect into the total silently, and the family's rule is that the two must be able to
     * disagree ({@code S7}). The buckets plus the counter-sale bucket reconcile with it at the currency grain,
     * and with the period cut's totals for the same range, and both are pinned by test rather than left to
     * memory.</p>
     */
    private static final String CUSTOMER_TOTALS = """
            SELECT btrim(o.currency) AS currency,
                   count(*) AS order_count,
                   count(*) FILTER (WHERE NOT o.enabled) AS deleted_order_count,
                   sum(o.total_amount) AS total_amount
              FROM sales_orders o
             WHERE o.company_id = ? AND o.status = 'COMPLETED'
               AND o.order_date >= ? AND o.order_date < ?
             GROUP BY btrim(o.currency)
             ORDER BY btrim(o.currency)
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
     * The period cut at the shift grain: one bucket per {@code (currency, store, shift)}, one total per currency
     * from its own statement, the documents with no shift counted beside them, and the documents whose shift
     * belongs to another store named instead of dropped ({@code S1}–{@code S8} of
     * {@code odd/tasks/sales-report-period-cut-by-shift.md}).
     *
     * <p><b>Why this method is transactional, in the same words as the sibling.</b> Row-level security is
     * installed into the database session by {@code TenantScopeJpaTransactionManager#doBegin}, and a
     * {@code JdbcTemplate} statement inside that transaction reuses the bound connection and therefore inherits
     * the scope. A statement <b>outside</b> a transaction borrows another pooled connection and reads with
     * <b>no</b> scope — {@code ADR-0008} decision 9's failure: a report read that way comes back empty and looks
     * like a period that took nothing. {@code shifts} answers to no policy of its own ({@code V53:108-144} lists
     * the armed tables and it is absent, because it has no company column), so the tenant enters through
     * {@code sales_orders} and the shift is joined through the document's own store: an unarmed table read
     * through an armed one is bounded by the armed one, and only while the transaction is.</p>
     *
     * <p><b>Four statements, and why they are not one.</b> {@link #SHIFT_BUCKETS} groups by {@code (currency,
     * store, shift)}; {@link #TOTALS} is the cut's own per-currency statement, reused verbatim, so the two
     * grainings reconcile against one authority instead of two; {@link #SHIFT_UNASSIGNED} and
     * {@link #SHIFT_MISPLACED_ORDERS} are the two populations that are in no bucket, each with its own shape.
     * All four run in one read-only transaction, so they read one tenant and one snapshot.</p>
     *
     * @param companyId the company whose shifts are read; another company's is a 403
     * @param from the first business date of the range, inclusive, or {@code null} for an open start
     * @param to the last business date of the range, inclusive, or {@code null} for an open end
     * @return the whole range in one response — a bucket per shift, the totals per currency and the two
     *     populations that belong to no bucket
     * @throws InvalidSalesReportRangeException when the end is before the start, naming both dates
     */
    @Transactional(readOnly = true)
    public SalesShiftCutResponse shiftCut(UUID companyId, LocalDate from, LocalDate to) {
        currentUserContext.verifyCompanyAccess(companyId);
        var range = range(from, to);

        var buckets = jdbc.query(
                SHIFT_BUCKETS,
                (result, index) -> {
                    var orderCount = result.getLong("order_count");
                    var totalAmount = result.getBigDecimal("total_amount");
                    return new SalesShiftCutBucketResponse(
                            result.getString("currency"),
                            result.getObject("store_id", UUID.class),
                            result.getString("store_name"),
                            result.getObject("shift_id", UUID.class),
                            result.getObject("opened_at", LocalDateTime.class),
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

        var unassigned = jdbc.query(
                SHIFT_UNASSIGNED,
                (result, index) -> new SalesShiftCutUnassignedResponse(
                        result.getString("currency"),
                        result.getObject("store_id", UUID.class),
                        result.getString("store_name"),
                        result.getLong("order_count"),
                        result.getLong("deleted_order_count"),
                        result.getBigDecimal("total_amount")),
                companyId,
                range.from(),
                range.toExclusive());

        var misplaced = jdbc.query(
                SHIFT_MISPLACED_ORDERS,
                (result, index) -> new SalesShiftCutMisplacedOrderResponse(
                        result.getObject("order_id", UUID.class),
                        result.getString("order_number"),
                        result.getObject("store_id", UUID.class),
                        result.getString("store_name"),
                        result.getObject("shift_id", UUID.class),
                        result.getObject("shift_store_id", UUID.class),
                        result.getString("shift_store_name"),
                        result.getString("currency"),
                        result.getBigDecimal("total_amount")),
                companyId,
                range.from(),
                range.toExclusive());

        return new SalesShiftCutResponse(companyId, from, to, buckets, totals, unassigned, misplaced);
    }

    /**
     * The report by item of a range: what sold of each variant, per currency and store, with the margin where the
     * ledger froze a cost and the cancelled lines beside the money.
     *
     * <p><b>Why this method is transactional, in the same words as the sibling.</b> Row-level security is
     * installed into the database session by {@code TenantScopeJpaTransactionManager#doBegin}, and a
     * {@code JdbcTemplate} statement inside that transaction reuses the bound connection and therefore inherits
     * the scope. A statement <b>outside</b> a transaction borrows another pooled connection and reads with
     * <b>no</b> scope — {@code ADR-0008} decision 9's failure: a report read that way comes back empty and looks
     * like a period that sold nothing. {@code sales_order_items} carries no {@code company_id} and no policy of
     * its own ({@code V68:33}), so the tenant enters through the join to {@code sales_orders} — and that join,
     * like every statement here, is only bounded because the transaction bound it. The annotation is what makes
     * the numbers true, and it is not an optimisation.</p>
     *
     * <p><b>Three statements, and why they are not one.</b> {@link #ITEM_BUCKETS} groups by
     * {@code (currency, store, variant)} and {@link #ITEM_TOTALS} by {@code currency} alone, so a bucket-level
     * defect shows as a disagreement between the two instead of silently becoming the total. {@link #ITEM_COST}
     * is separate because it reads a different authority — the frozen allocations — keyed by the same identity;
     * joining it into the buckets would multiply the money sums by the number of layers a sale drained, which is
     * the defect the weighted mean exists to avoid. All three run in one read-only transaction, so they read one
     * tenant and one snapshot.</p>
     *
     * @param companyId the company whose sales are read; another company's is a 403
     * @param from the first business date of the range, inclusive, or {@code null} for an open start
     * @param to the last business date of the range, inclusive, or {@code null} for an open end
     * @return the whole range in one response — no pagination, because the payload is a bucket per variant and not
     *     a list of documents
     * @throws InvalidSalesReportRangeException when the end is before the start, naming both dates
     */
    @Transactional(readOnly = true)
    public SalesByItemResponse byItem(UUID companyId, LocalDate from, LocalDate to) {
        currentUserContext.verifyCompanyAccess(companyId);
        var range = range(from, to);

        var costs = itemCosts(companyId, range);

        var buckets = jdbc.query(
                ITEM_BUCKETS,
                (result, index) -> {
                    var key = new ItemBucketKey(
                            result.getString("currency"),
                            result.getObject("store_id", UUID.class),
                            result.getObject("variant_id", UUID.class));
                    var cost = costs.get(key);
                    var quantity = result.getBigDecimal("quantity");
                    var subtotal = result.getBigDecimal("subtotal");
                    var discountTotal = result.getBigDecimal("discount_total");
                    var costAmount = cost == null ? null : cost.amount();
                    var costedQuantity = cost == null ? null : cost.quantity();
                    var marginAmount = marginAmount(subtotal, discountTotal, costAmount);
                    return new SalesByItemBucketResponse(
                            key.currency(),
                            key.storeId(),
                            result.getString("store_name"),
                            key.variantId(),
                            result.getString("product_name"),
                            result.getString("variant_name"),
                            result.getLong("order_count"),
                            result.getLong("line_count"),
                            quantity,
                            subtotal,
                            discountTotal,
                            result.getBigDecimal("tax_total"),
                            result.getBigDecimal("total_amount"),
                            costedQuantity(costedQuantity),
                            uncostedQuantity(quantity, costedQuantity),
                            costAmount,
                            unitCost(costAmount, costedQuantity),
                            marginAmount,
                            marginRate(marginAmount, subtotal, discountTotal),
                            cancelledLines(
                                    result.getLong("cancelled_line_count"),
                                    result.getBigDecimal("cancelled_subtotal"),
                                    result.getBigDecimal("cancelled_tax_total"),
                                    result.getBigDecimal("cancelled_total_amount")));
                },
                companyId,
                range.from(),
                range.toExclusive());

        var currencyCosts = currencyCosts(costs);
        var totals = jdbc.query(
                ITEM_TOTALS,
                (result, index) -> {
                    var currency = result.getString("currency");
                    var cost = currencyCosts.get(currency);
                    var quantity = result.getBigDecimal("quantity");
                    var subtotal = result.getBigDecimal("subtotal");
                    var discountTotal = result.getBigDecimal("discount_total");
                    var costAmount = cost == null ? null : cost.amount();
                    var costedQuantity = cost == null ? null : cost.quantity();
                    var marginAmount = marginAmount(subtotal, discountTotal, costAmount);
                    return new SalesByItemTotalsResponse(
                            currency,
                            result.getLong("order_count"),
                            result.getLong("line_count"),
                            quantity,
                            subtotal,
                            discountTotal,
                            result.getBigDecimal("tax_total"),
                            result.getBigDecimal("total_amount"),
                            costedQuantity(costedQuantity),
                            uncostedQuantity(quantity, costedQuantity),
                            costAmount,
                            unitCost(costAmount, costedQuantity),
                            marginAmount,
                            marginRate(marginAmount, subtotal, discountTotal),
                            cancelledLines(
                                    result.getLong("cancelled_line_count"),
                                    result.getBigDecimal("cancelled_subtotal"),
                                    result.getBigDecimal("cancelled_tax_total"),
                                    result.getBigDecimal("cancelled_total_amount")));
                },
                companyId,
                range.from(),
                range.toExclusive());

        return new SalesByItemResponse(companyId, from, to, buckets, totals);
    }

    /**
     * The tax and discount report of a range: what was charged as tax, by the code and rate that produced it, and
     * what the discounts cost, split by whether a promotion explains them.
     *
     * <p><b>Why this method is transactional, in the same words as the siblings.</b> Row-level security is
     * installed into the database session by {@code TenantScopeJpaTransactionManager#doBegin}, and a
     * {@code JdbcTemplate} statement inside that transaction reuses the bound connection and therefore inherits the
     * scope. A statement <b>outside</b> a transaction borrows another pooled connection and reads with <b>no</b>
     * scope — {@code ADR-0008} decision 9's failure: a report read that way comes back empty and looks like a
     * period that charged nothing. {@code sales_order_items} carries no {@code company_id} and no policy of its
     * own ({@code V68:33}), so the tenant enters through the join to {@code sales_orders} — and that join is only
     * bounded because the transaction bound it. The annotation is what makes the numbers true, not an
     * optimisation.</p>
     *
     * <p><b>Three statements, and why they are not one.</b> {@link #TAX_BUCKETS} groups by {@code (currency, store,
     * tax code, rate)}, {@link #TAX_TOTALS} by currency alone, and {@link #DISCOUNTS} by {@code (currency, store)}:
     * three grains over one predicate, so a defect in one shows as a disagreement instead of silently becoming the
     * other's figure. All three run in one read-only transaction, so they read one tenant and one snapshot.</p>
     *
     * @param companyId the company whose sales are read; another company's is a 403
     * @param from the first business date of the range, inclusive, or {@code null} for an open start
     * @param to the last business date of the range, inclusive, or {@code null} for an open end
     * @return the buckets, the totals per currency and the discount buckets — no pagination, because the payload is
     *     a bucket per tax code and not a list of documents
     * @throws InvalidSalesReportRangeException when the end is before the start, naming both dates
     */
    @Transactional(readOnly = true)
    public SalesTaxDiscountResponse taxAndDiscount(UUID companyId, LocalDate from, LocalDate to) {
        currentUserContext.verifyCompanyAccess(companyId);
        var range = range(from, to);

        var taxBuckets = jdbc.query(
                TAX_BUCKETS,
                (result, index) -> new SalesTaxBucketResponse(
                        result.getString("currency"),
                        result.getObject("store_id", UUID.class),
                        result.getString("store_name"),
                        result.getString("tax_code"),
                        result.getBigDecimal("tax_rate"),
                        result.getLong("line_count"),
                        result.getBigDecimal("base"),
                        result.getBigDecimal("tax_amount"),
                        result.getBigDecimal("total_amount"),
                        result.getBigDecimal("discount_total"),
                        result.getBigDecimal("promotion_discount_total"),
                        result.getBigDecimal("unexplained_discount_total"),
                        taxCancelledLines(result)),
                companyId,
                range.from(),
                range.toExclusive());

        var taxTotals = jdbc.query(
                TAX_TOTALS,
                (result, index) -> new SalesTaxTotalsResponse(
                        result.getString("currency"),
                        result.getLong("order_count"),
                        result.getLong("line_count"),
                        result.getBigDecimal("base"),
                        result.getBigDecimal("tax_amount"),
                        result.getBigDecimal("total_amount"),
                        result.getBigDecimal("discount_total"),
                        result.getBigDecimal("promotion_discount_total"),
                        result.getBigDecimal("unexplained_discount_total"),
                        taxCancelledLines(result)),
                companyId,
                range.from(),
                range.toExclusive());

        var discounts = jdbc.query(
                DISCOUNTS,
                (result, index) -> new SalesDiscountBucketResponse(
                        result.getString("currency"),
                        result.getObject("store_id", UUID.class),
                        result.getString("store_name"),
                        result.getBigDecimal("discount_total"),
                        result.getBigDecimal("promotion_discount_total"),
                        result.getBigDecimal("unexplained_discount_total"),
                        result.getLong("promotion_line_count"),
                        result.getLong("other_line_count"),
                        result.getLong("cancelled_line_count"),
                        result.getBigDecimal("cancelled_discount_total")),
                companyId,
                range.from(),
                range.toExclusive());

        return new SalesTaxDiscountResponse(companyId, from, to, taxBuckets, taxTotals, discounts);
    }

    /**
     * The report by customer of a range: what each customer left per currency, with their lifetime purchase dates
     * and whether they were already a customer before it, and the counter sales as a bucket of their own.
     *
     * <p><b>Why this method is transactional, in the same words as the siblings.</b> Row-level security is
     * installed into the database session by {@code TenantScopeJpaTransactionManager#doBegin}, and a
     * {@code JdbcTemplate} statement inside that transaction reuses the bound connection and therefore inherits
     * the scope. A statement <b>outside</b> a transaction borrows another pooled connection and reads with
     * <b>no</b> scope — {@code ADR-0008} decision 9's failure: a report read that way comes back empty and looks
     * like a period in which nobody bought. The annotation is what makes the numbers true, not an
     * optimisation.</p>
     *
     * <p><b>Three statements, and why they are not one.</b> {@link #CUSTOMER_BUCKETS} groups by
     * {@code (currency, customer)} and {@link #COUNTER_SALES} by currency alone over the orders that name no
     * receiver, while {@link #CUSTOMER_TOTALS} groups by currency alone over every completed order of the range:
     * three grains over one predicate, so a defect in one shows as a disagreement instead of silently becoming
     * the other's figure. All three run in one read-only transaction, so they read one tenant and one
     * snapshot.</p>
     *
     * <p><b>{@code returning} is measured against the resolved lower bound of the range</b>, never inside it
     * ({@code S3}): a customer whose first completed purchase falls inside the range is new, one whose first
     * completed purchase predates it is returning, and an open {@code from} makes everyone new because the range
     * then starts at the beginning ({@code S8}).</p>
     *
     * @param companyId the company whose sales are read; another company's is a 403
     * @param from the first business date of the range, inclusive, or {@code null} for an open start
     * @param to the last business date of the range, inclusive, or {@code null} for an open end
     * @return the customer buckets, the counter-sale buckets and the totals per currency — no pagination, because
     *     the payload is a bucket per customer and not a list of documents
     * @throws InvalidSalesReportRangeException when the end is before the start, naming both dates
     */
    @Transactional(readOnly = true)
    public SalesByCustomerResponse byCustomer(UUID companyId, LocalDate from, LocalDate to) {
        currentUserContext.verifyCompanyAccess(companyId);
        var range = range(from, to);
        // The resolved lower bound: OPEN_START when from is absent, so nobody is returning to an open range.
        var effectiveFrom = range.from().toLocalDate();

        var buckets = jdbc.query(
                CUSTOMER_BUCKETS,
                (result, index) -> {
                    var orderCount = result.getLong("order_count");
                    var totalAmount = result.getBigDecimal("total_amount");
                    var firstPurchase = result.getObject("first_purchase", LocalDate.class);
                    return new SalesByCustomerBucketResponse(
                            result.getString("currency"),
                            result.getObject("customer_id", UUID.class),
                            result.getString("customer_name"),
                            orderCount,
                            result.getLong("deleted_order_count"),
                            totalAmount,
                            averageTicket(totalAmount, orderCount),
                            firstPurchase,
                            result.getObject("last_purchase", LocalDate.class),
                            firstPurchase.isBefore(effectiveFrom));
                },
                companyId,
                companyId,
                range.from(),
                range.toExclusive());

        var counterSales = jdbc.query(
                COUNTER_SALES,
                (result, index) -> {
                    var orderCount = result.getLong("order_count");
                    var totalAmount = result.getBigDecimal("total_amount");
                    return new SalesByCustomerCounterSaleResponse(
                            result.getString("currency"),
                            orderCount,
                            result.getLong("deleted_order_count"),
                            totalAmount,
                            averageTicket(totalAmount, orderCount));
                },
                companyId,
                range.from(),
                range.toExclusive());

        var totals = jdbc.query(
                CUSTOMER_TOTALS,
                (result, index) -> {
                    var orderCount = result.getLong("order_count");
                    var totalAmount = result.getBigDecimal("total_amount");
                    return new SalesByCustomerTotalsResponse(
                            result.getString("currency"),
                            orderCount,
                            result.getLong("deleted_order_count"),
                            totalAmount,
                            averageTicket(totalAmount, orderCount));
                },
                companyId,
                range.from(),
                range.toExclusive());

        return new SalesByCustomerResponse(companyId, from, to, buckets, counterSales, totals);
    }

    /** The cancelled half of one tax row: its line count and its money, stated positive and never negated. */
    private static SalesTaxCancelledLinesResponse taxCancelledLines(ResultSet result) throws SQLException {
        return new SalesTaxCancelledLinesResponse(
                result.getLong("cancelled_line_count"),
                result.getBigDecimal("cancelled_base"),
                result.getBigDecimal("cancelled_discount_total"),
                result.getBigDecimal("cancelled_tax_total"),
                result.getBigDecimal("cancelled_total_amount"));
    }

    /**
     * The frozen cost of the range, keyed by the identity it shares with the buckets.
     *
     * <p>Keyed by {@code (currency, store, variant)} and not by the variant alone: one variant sold in two stores,
     * or in one store under two currencies, is two buckets, and a cost keyed by the variant would attach one
     * store's cost to the other's money.</p>
     */
    private Map<ItemBucketKey, Cost> itemCosts(UUID companyId, Range range) {
        Map<ItemBucketKey, Cost> folded = new LinkedHashMap<>();
        jdbc.query(
                ITEM_COST,
                result -> {
                    folded.put(
                            new ItemBucketKey(
                                    result.getString("currency"),
                                    result.getObject("store_id", UUID.class),
                                    result.getObject("variant_id", UUID.class)),
                            new Cost(result.getBigDecimal("cost_amount"), result.getBigDecimal("costed_quantity")));
                },
                companyId,
                range.from(),
                range.toExclusive());
        return folded;
    }

    /**
     * The same cost rows folded by currency alone, for the totals.
     *
     * <p>A fold of the <b>cost</b> rows and not of the money: the totals' money comes from its own statement, and
     * it is only the cost that has no second statement — the spec forbids a fourth one, and the cost of a currency
     * is the arithmetic sum of its buckets' costs, which cannot hide a defect the way a sum of money totals can.
     * </p>
     */
    private static Map<String, Cost> currencyCosts(Map<ItemBucketKey, Cost> costs) {
        Map<String, Cost> folded = new LinkedHashMap<>();
        costs.forEach((key, cost) -> folded.merge(
                key.currency(),
                cost,
                (left, right) -> new Cost(
                        left.amount().add(right.amount()), left.quantity().add(right.quantity()))));
        return folded;
    }

    /** The cancelled half of one row: its count and the money it would have been worth, stated positive. */
    private static SalesByItemCancelledLinesResponse cancelledLines(
            long count, BigDecimal subtotal, BigDecimal taxTotal, BigDecimal totalAmount) {
        return new SalesByItemCancelledLinesResponse(count, subtotal, taxTotal, totalAmount);
    }

    /**
     * The quantity the ledger froze a cost for, a zero when it froze none.
     *
     * <p>Zero is the right figure <b>here</b> and nowhere else: this is a quantity and not money, so "nothing was
     * costed" is a real count of zero, while the cost itself stays {@code null}. It is what makes
     * {@link #uncostedQuantity} read as the sold quantity the ledger could not price.</p>
     */
    private static BigDecimal costedQuantity(BigDecimal costedQuantity) {
        return costedQuantity == null ? BigDecimal.ZERO : costedQuantity;
    }

    /**
     * The quantity sold without a frozen cost: {@code quantity - costedQuantity}.
     *
     * <p>Never negative by accident and never a substitute for a missing cost: it is the one figure that makes an
     * unknown margin an amount a reader can see instead of an absence they cannot size.</p>
     */
    private static BigDecimal uncostedQuantity(BigDecimal quantity, BigDecimal costedQuantity) {
        return quantity.subtract(costedQuantity(costedQuantity));
    }

    /**
     * {@code costAmount / costedQuantity} at the schema's scale, or {@code null} when nothing was costed.
     *
     * <p>The <b>quantity-weighted mean</b> and not an average of the layers: one sale drains several allocations at
     * several costs, and the mean of the layers it actually drained is the cost per unit of that sale.</p>
     */
    private static BigDecimal unitCost(BigDecimal costAmount, BigDecimal costedQuantity) {
        if (costAmount == null || costedQuantity == null || costedQuantity.signum() == 0) {
            return null;
        }
        return costAmount.divide(costedQuantity, MONEY_SCALE, RoundingMode.HALF_UP);
    }

    /**
     * {@code subtotal - discountTotal - costAmount}, or {@code null} when the cost is unknown.
     *
     * <p><b>Tax is not revenue</b>: it is collected on behalf of somebody else, so it never enters the margin. And
     * a zero cost would be a 100% margin nobody earned, so an unknown cost makes the margin unknown.</p>
     */
    private static BigDecimal marginAmount(BigDecimal subtotal, BigDecimal discountTotal, BigDecimal costAmount) {
        if (costAmount == null) {
            return null;
        }
        return subtotal.subtract(discountTotal).subtract(costAmount);
    }

    /**
     * {@code marginAmount / (subtotal - discountTotal)} at the schema's scale, or {@code null} when the base is
     * zero or the margin is unknown.
     *
     * <p>Null and never zero for a zero base ({@code S3}): a bucket whose net base is zero has no rate to state,
     * and printing {@code 0} would read as a margin of nothing on money that was all discount.</p>
     */
    private static BigDecimal marginRate(BigDecimal marginAmount, BigDecimal subtotal, BigDecimal discountTotal) {
        if (marginAmount == null) {
            return null;
        }
        var base = subtotal.subtract(discountTotal);
        if (base.signum() == 0) {
            return null;
        }
        return marginAmount.divide(base, MONEY_SCALE, RoundingMode.HALF_UP);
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

    /**
     * The identity of a bucket of the report by item: the period cut's key plus the variant, because two variants
     * of one store in one currency are two answers.
     */
    private record ItemBucketKey(String currency, UUID storeId, UUID variantId) {}

    /** What the ledger froze for one bucket: the money and the quantity it covered, from {@link #ITEM_COST}. */
    private record Cost(BigDecimal amount, BigDecimal quantity) {}
}
