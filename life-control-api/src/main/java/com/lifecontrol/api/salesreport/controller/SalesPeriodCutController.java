package com.lifecontrol.api.salesreport.controller;

import static com.lifecontrol.api.common.security.Roles.ADMIN;
import static com.lifecontrol.api.common.security.Roles.SALES;

import com.lifecontrol.api.salesreport.dto.SalesByCustomerResponse;
import com.lifecontrol.api.salesreport.dto.SalesByItemResponse;
import com.lifecontrol.api.salesreport.dto.SalesPeriodCutResponse;
import com.lifecontrol.api.salesreport.dto.SalesShiftCutResponse;
import com.lifecontrol.api.salesreport.dto.SalesTaxDiscountResponse;
import com.lifecontrol.api.salesreport.service.SalesReportService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.LocalDate;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The read side of the sales reports: how much a company took in a period, per store and per currency, and how it
 * was paid ({@code S1}, {@code S3} of {@code odd/tasks/sales-report-period-cut.md}); what actually sold of each
 * variant, with its margin and its cancelled lines ({@code S1} of {@code odd/tasks/sales-report-by-item.md}); and
 * what was charged as tax, by the code and rate that produced it, with the discounts split between the half a
 * promotion explains and the half it does not ({@code S1}, {@code S2} of
 * {@code odd/tasks/sales-report-tax-discount.md}); who buys, with the counter sale kept apart because it is
 * not a customer ({@code S1}, {@code S2} of {@code odd/tasks/sales-report-by-customer.md}); and the same cut
 * at the shift grain, with the documents that carry no shift counted and the ones whose shift belongs to another
 * store named instead of dropped ({@code S1}–{@code S8} of
 * {@code odd/tasks/sales-report-period-cut-by-shift.md}).
 *
 * <p><b>The path nests under {@code /api/companies/{companyId}}</b> for the reason the whole tree does: the
 * company of an operation is the path variable, and {@code TenantScopeFilter} states it — verifying it against
 * the caller's claims — before any controller runs. That is also what makes the report work at all:
 * {@code sales_orders} and {@code sale_payment} are armed with {@code FORCE} row-level security, so a read
 * without a stated tenant returns zero rows and looks like a clean period, which is exactly
 * {@code ADR-0008} decision 9's failure.</p>
 *
 * <p><b>The gate is {@code lc-admin} / {@code lc-sales} and nothing else.</b> There is no new role: a role is a
 * realm contract change with its own provisioning, screens and {@code keycloak-setup.sh} wiring, and the subject
 * of this report is money those two roles already see.</p>
 *
 * <p><b>One response, no pagination</b> ({@code S1}): the payload is one bucket per {@code (currency, store)} —
 * per {@code (currency, store, variant)} for the report by item, per {@code (currency, store, tax code, rate)} for
 * the tax report, per {@code (currency, customer)} for the report by customer — and not a list of documents, so
 * there is nothing to page.</p>
 *
 * <p><b>{@code from} and {@code to} are inclusive business dates</b> compared against the sale's own
 * {@code order_date}, an absent bound is an open end, and an inverted range is a 400 that names both values. An
 * empty period is a 200 with no buckets, never a 404.</p>
 */
@RestController
@RequestMapping("/api/companies/{companyId}/sales-reports")
@Tag(
        name = "Sales Reports",
        description = "Read models over a company's sales: the period cut, the report by item, the tax and "
                + "discount report and the report by customer of one date range")
public class SalesPeriodCutController {

    private final SalesReportService salesReportService;

    public SalesPeriodCutController(SalesReportService salesReportService) {
        this.salesReportService = salesReportService;
    }

    @GetMapping("/period-cut")
    @PreAuthorize("hasAnyRole('" + ADMIN + "','" + SALES + "')")
    @Operation(
            summary = "The sales cut of a date range",
            description = "One bucket per (currency, store) and one total per currency over the completed orders "
                    + "of the range, the payments of each bucket grouped by method and direction, the count of "
                    + "documents in every other state, and the payments whose order is not completed. Both "
                    + "bounds are inclusive business dates compared against the sale's own date; an absent "
                    + "bound is an open end. Currencies are never added together, because there is no exchange "
                    + "rate, and only COMPLETED contributes money — the other states are counted beside the "
                    + "totals so an empty period and a period of documents waiting for confirmation never "
                    + "print the same report.")
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "The buckets, the totals per currency and the counts"),
        @ApiResponse(responseCode = "400", description = "The range ends before it starts"),
        @ApiResponse(responseCode = "403", description = "The company is not the caller's")
    })
    public ResponseEntity<SalesPeriodCutResponse> getPeriodCut(
            @PathVariable UUID companyId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return ResponseEntity.ok(salesReportService.periodCut(companyId, from, to));
    }

    @GetMapping("/period-cut-by-shift")
    @PreAuthorize("hasAnyRole('" + ADMIN + "','" + SALES + "')")
    @Operation(
            summary = "The sales cut of a date range, bucket by shift",
            description = "One bucket per (currency, store, shift) over the completed orders of the range with the "
                    + "cut's own money columns, the shift identified by its id and its opened_at, one total per "
                    + "currency from its own statement, the documents whose shift_id is null counted in "
                    + "ordersWithoutShift — never as a bucket with a null shift — and the documents whose shift "
                    + "belongs to another store named in misplacedShiftOrders instead of being folded into a "
                    + "bucket. Both bounds are inclusive business dates compared against the sale's own date; an "
                    + "absent bound is an open end, and an inverted range is a 400. Currencies are never added "
                    + "together, and an empty range is a 200 with no buckets. The sibling /period-cut path is "
                    + "unchanged for a caller that does not ask for this dimension.")
    @ApiResponses({
        @ApiResponse(
                responseCode = "200",
                description =
                        "The shift buckets, the totals per currency, the unshifted count and the misplaced documents"),
        @ApiResponse(responseCode = "400", description = "The range ends before it starts"),
        @ApiResponse(responseCode = "403", description = "The company is not the caller's")
    })
    public ResponseEntity<SalesShiftCutResponse> getPeriodCutByShift(
            @PathVariable UUID companyId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return ResponseEntity.ok(salesReportService.shiftCut(companyId, from, to));
    }

    @GetMapping("/by-item")
    @PreAuthorize("hasAnyRole('" + ADMIN + "','" + SALES + "')")
    @Operation(
            summary = "The sales report by item of a date range",
            description = "One bucket per (currency, store, variant) and one total per currency over the lines of "
                    + "the completed orders of the range, with the quantity sold, the line's own base, discount, "
                    + "tax and total, the margin where the ledger froze a cost, and the cancelled lines of the "
                    + "same bucket as their own figures. Both bounds are inclusive business dates compared "
                    + "against the sale's own date, an absent bound is an open end, and an inverted range is a "
                    + "400. Currencies are never added together, tax never enters the margin, and an unknown "
                    + "cost is null plus a count of uncosted quantity — never a zero margin nobody earned.")
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "The buckets per variant with their margin, and the totals"),
        @ApiResponse(responseCode = "400", description = "The range ends before it starts"),
        @ApiResponse(responseCode = "403", description = "The company is not the caller's")
    })
    public ResponseEntity<SalesByItemResponse> getByItem(
            @PathVariable UUID companyId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return ResponseEntity.ok(salesReportService.byItem(companyId, from, to));
    }

    @GetMapping("/tax-discount")
    @PreAuthorize("hasAnyRole('" + ADMIN + "','" + SALES + "')")
    @Operation(
            summary = "The tax and discount report of a date range",
            description = "One bucket per (currency, store, tax code, rate) over the lines of the completed orders "
                    + "of the range, carrying the taxable base the rate was applied to — the line's subtotal minus "
                    + "its discount — the tax, the total, and the discount split between the half a promotion "
                    + "explains and the half it does not; one total per currency from its own statement, so a "
                    + "bucket-level defect shows as a disagreement instead of becoming the total; and one discount "
                    + "bucket per (currency, store). Both bounds are inclusive business dates compared against the "
                    + "sale's own date, an absent bound is an open end, and an inverted range is a 400. Currencies "
                    + "are never added together, because there is no exchange rate. Only COMPLETED contributes: a "
                    + "cancelled line keeps its derived tax and stays inside its document's total, so it is "
                    + "excluded from the money and stated beside it in cancelledLines, which is the difference a "
                    + "reader adds back to reach the document. The tax is read from the line's frozen snapshot of "
                    + "code, rate and amount, so a later rate never restates a past sale.")
    @ApiResponses({
        @ApiResponse(
                responseCode = "200",
                description = "The tax buckets, the totals per currency and the discount buckets"),
        @ApiResponse(responseCode = "400", description = "The range ends before it starts"),
        @ApiResponse(responseCode = "403", description = "The company is not the caller's")
    })
    public ResponseEntity<SalesTaxDiscountResponse> getTaxAndDiscount(
            @PathVariable UUID companyId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return ResponseEntity.ok(salesReportService.taxAndDiscount(companyId, from, to));
    }

    @GetMapping("/by-customer")
    @PreAuthorize("hasAnyRole('" + ADMIN + "','" + SALES + "')")
    @Operation(
            summary = "The sales report by customer of a date range",
            description = "One bucket per (currency, customer) over the completed orders of the range that name a "
                    + "receiver, carrying the order count, the logically deleted count, the total and the average "
                    + "ticket, the customer's first and last completed purchase across the whole tenant — not "
                    + "the range's own dates — and whether the customer was returning (first purchase before "
                    + "the range; false for every bucket when from is open); the counter sales in their own "
                    + "bucket per currency, never folded into a customer row and with no name; and one total per "
                    + "currency from its own statement, so a bucket-level defect shows as a disagreement instead "
                    + "of becoming the total. Both bounds are inclusive business dates compared against the "
                    + "sale's own date, an absent bound is an open end, and an inverted range is a 400. "
                    + "Currencies are never added together, because there is no exchange rate, and only "
                    + "COMPLETED contributes money.")
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "The customer buckets, the counter sales and the totals"),
        @ApiResponse(responseCode = "400", description = "The range ends before it starts"),
        @ApiResponse(responseCode = "403", description = "The company is not the caller's")
    })
    public ResponseEntity<SalesByCustomerResponse> getByCustomer(
            @PathVariable UUID companyId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return ResponseEntity.ok(salesReportService.byCustomer(companyId, from, to));
    }
}
