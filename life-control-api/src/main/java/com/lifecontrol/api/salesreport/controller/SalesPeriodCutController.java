package com.lifecontrol.api.salesreport.controller;

import static com.lifecontrol.api.common.security.Roles.ADMIN;
import static com.lifecontrol.api.common.security.Roles.SALES;

import com.lifecontrol.api.salesreport.dto.SalesByItemResponse;
import com.lifecontrol.api.salesreport.dto.SalesPeriodCutResponse;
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
 * was paid ({@code S1}, {@code S3} of {@code odd/tasks/sales-report-period-cut.md}); and what actually sold of each
 * variant, with its margin and its cancelled lines ({@code S1} of {@code odd/tasks/sales-report-by-item.md}).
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
 * per {@code (currency, store, variant)} for the report by item — and not a list of documents, so there is
 * nothing to page.</p>
 *
 * <p><b>{@code from} and {@code to} are inclusive business dates</b> compared against the sale's own
 * {@code order_date}, an absent bound is an open end, and an inverted range is a 400 that names both values. An
 * empty period is a 200 with no buckets, never a 404.</p>
 */
@RestController
@RequestMapping("/api/companies/{companyId}/sales-reports")
@Tag(
        name = "Sales Reports",
        description = "Read models over a company's sales: the period cut and the report by item of one date range")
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
}
