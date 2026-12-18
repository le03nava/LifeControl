package com.lifecontrol.api.fiscal.controller;

import static com.lifecontrol.api.common.security.Roles.ADMIN;
import static com.lifecontrol.api.common.security.Roles.SALES;

import com.lifecontrol.api.fiscal.dto.FiscalDocumentReconciliationResponse;
import com.lifecontrol.api.fiscal.service.FiscalDocumentReconciliationService;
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
 * The read-only reconciliation between charged tax and stamped fiscal documents
 * ({@code S1}–{@code S3} of {@code odd/tasks/fiscal-tax-reconciliation.md}): per currency, how many documents
 * are stamped, how much they declare, whether each still matches its sale within the schema's own tolerance, how
 * many charged sales have no stamped document, and how many documents are cancelled and therefore excluded.
 *
 * <p><b>The path nests under {@code /api/companies/{companyId}}</b> for the reason the whole tree does: the
 * company of an operation is the path variable, and {@code TenantScopeFilter} states it — verifying it against
 * the caller's claims — before any controller runs. That is also what makes the report work at all:
 * {@code sales_orders} and {@code fiscal_document} are armed with {@code FORCE} row-level security, so a read
 * without a stated tenant returns zero rows and looks like a range that never stamped anything, which is exactly
 * {@code ADR-0008} decision 9's failure.</p>
 *
 * <p><b>The gate is {@code lc-admin} / {@code lc-sales} and nothing else</b> — the pair the subject of this
 * report, money those two roles already see, is gated by elsewhere ({@code L3}, {@code L5}(h)). There is no new
 * role: a role is a realm contract change with its own provisioning, screens and {@code keycloak-setup.sh}
 * wiring.</p>
 *
 * <p><b>The class lives in {@code fiscal.controller} on purpose.</b> The activity audit aspect derives the
 * process from the controller's package segment after {@code com.lifecontrol.api.} — {@code fiscal.controller}
 * to {@code FISCAL} — and {@code V111} already seeds that process, so mounting this read here needs no
 * migration.</p>
 *
 * <p><b>{@code from} and {@code to} are inclusive business dates</b> compared against the sale's own
 * {@code order_date}, an absent bound is an open end, and an inverted range is a 400 that names both values. An
 * empty period is a 200 with no buckets, never a 404.</p>
 */
@RestController
@RequestMapping("/api/companies/{companyId}/fiscal-documents")
@Tag(
        name = "Fiscal Documents",
        description = "Read models over a company's fiscal documents: the reconciliation of charged tax against "
                + "stamped documents of one date range")
public class FiscalDocumentReconciliationController {

    private final FiscalDocumentReconciliationService reconciliationService;

    public FiscalDocumentReconciliationController(FiscalDocumentReconciliationService reconciliationService) {
        this.reconciliationService = reconciliationService;
    }

    @GetMapping("/reconciliation")
    @PreAuthorize("hasAnyRole('" + ADMIN + "','" + SALES + "')")
    @Operation(
            summary = "The reconciliation of charged tax against stamped fiscal documents of a date range",
            description = "One bucket per currency with how many fiscal documents are stamped, how much they "
                    + "declare as transferred tax, whether each still matches its sale within one minor unit of "
                    + "the document's currency read from the catalog, how many completed sales of the range have "
                    + "no stamped document, and how many documents are cancelled and therefore excluded from the "
                    + "stamped money. A cancelled invoice never contributes its figures twice, a DRAFT attempt is "
                    + "never money, and no currency is added to another. Both bounds are inclusive business dates "
                    + "compared against the sale's own order date; an absent bound is an open end, an inverted "
                    + "range is a 400, and an empty range is a 200 with no buckets.")
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "One reconciliation bucket per currency"),
        @ApiResponse(responseCode = "400", description = "The range ends before it starts"),
        @ApiResponse(responseCode = "403", description = "The company is not the caller's")
    })
    public ResponseEntity<FiscalDocumentReconciliationResponse> getReconciliation(
            @PathVariable UUID companyId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return ResponseEntity.ok(reconciliationService.reconcile(companyId, from, to));
    }
}
