package com.lifecontrol.api.salesorder.controller;

import com.lifecontrol.api.fiscal.dto.FiscalReceiverRequest;
import com.lifecontrol.api.salesorder.dto.PublicInvoiceResponse;
import com.lifecontrol.api.salesorder.dto.PublicTicketSummaryResponse;
import com.lifecontrol.api.salesorder.service.PublicTicketInvoicingService;
import com.lifecontrol.api.salesorder.service.PublicTicketService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The surface a printed ticket's QR opens (S4/S5, {@code T1} of {@code odd/tasks/public-invoicing-page.md}).
 *
 * <p><b>It carries no {@code @PreAuthorize}, and that is the whole point of the slice.</b> The customer holding
 * the paper has no session, no store scope and no key to one: the token on the ticket <b>is</b> the credential,
 * and the tenant is the one the path names. The security chain permits this exact pattern before
 * {@code /api/**} requires authentication, so removing the annotation is not what makes it public — a second
 * change would be needed to close it again, which is the pair a reviewer can see.</p>
 *
 * <p><b>Every cause of "not invoiceable" answers one {@code 404}.</b> An unknown token, a token that belongs to
 * another company, a sale whose token is {@code null} and a sale that is not {@code COMPLETED} are one answer:
 * the page states that this ticket cannot be invoiced and never learns which of them it was. A {@code 403} is
 * reserved for nothing here, because a caller with no other door must not be told what exists.</p>
 */
@RestController
@RequestMapping("/api/public/companies/{companyId}/tickets")
@Tag(name = "Public tickets", description = "The unauthenticated summary a printed ticket's QR opens")
public class PublicTicketController {

    private final PublicTicketService publicTicketService;

    private final PublicTicketInvoicingService publicTicketInvoicingService;

    public PublicTicketController(
            PublicTicketService publicTicketService, PublicTicketInvoicingService publicTicketInvoicingService) {
        this.publicTicketService = publicTicketService;
        this.publicTicketInvoicingService = publicTicketInvoicingService;
    }

    /**
     * The sale the token names, inside the company the path names.
     *
     * @param companyId the tenant the printed URL names. A sale of another company answers {@code 404}
     */
    @GetMapping("/{token}")
    @Operation(
            summary = "Read the summary a printed ticket's QR opens",
            description =
                    "Returns the sale behind a printed ticket's claim token with no bearer token: order number, date, state, currency and the document's money, plus whether the sale already declares a receiver — never who that receiver is, and never the line items or the payments. The tenant is the company named by the path, so the same token under another company answers 404. A sale that is not Completed, a token this company does not hold and a sale created before the claim token existed all answer the same 404: the page states that the ticket is not invoiceable without learning why.")
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "The sale's minimal summary"),
        @ApiResponse(
                responseCode = "404",
                description = "The token is unknown, belongs to another company, or names a sale that is not Completed")
    })
    public ResponseEntity<PublicTicketSummaryResponse> getTicket(
            @PathVariable UUID companyId, @PathVariable String token) {
        return publicTicketService
                .ticketOf(companyId, token)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    /**
     * Stamps the sale the ticket names, for the customer holding the paper.
     *
     * <p><b>It is a {@code POST} on the same path as the read, and that is the smaller surface on purpose.</b> Both
     * security chains admit the ticket path as a <b>single-segment</b> pattern — the company is one segment and the
     * token is one segment — and neither narrows the method, so this write travels the door the read already opened
     * and no permit had to be widened to let it in. A deeper path (the ticket, then a verb segment) would have needed
     * a second entry in two chains, and a pattern that spends a segment on a verb is a pattern the next verb can
     * reuse.</p>
     *
     * <p><b>What it does not accept.</b> The receiver is inline only: a body naming an existing {@code customerId} is
     * a {@code 400} that says so, because an id — or a search by RFC or name — would let any ticket holder enumerate
     * a company's customers, and the ticket is a bearer secret with no second factor. A sale that already names a
     * customer needs no receiver at all and is invoiced to that customer.</p>
     *
     * <p><b>{@code 201} for a stamp, {@code 200} for a replay, {@code 404} for a ticket that is not invoiceable and
     * {@code 409} for a sale another attempt already invoiced.</b> The first two are {@code stampedByThisAttempt}'s
     * existing contract: a customer who reloads the page is told the document already exists instead of watching a
     * second stamp fail. The last is a refusal and never a document: it names the sale and stops there, because the
     * counter endpoint's sentence names the existing document and its fiscal UUID, and a holder of the paper was not
     * issued that document by this request.</p>
     */
    @PostMapping("/{token}")
    @Operation(
            summary = "Stamp the sale a printed ticket names, with no bearer token",
            description =
                    "Issues the CFDI for the Completed sale behind a printed ticket's claim token, with no session and no store scope: the token is the credential and the company in the path is the tenant. The receiver is stated inline only — a customerId is a 400 that names the field — and a sale that already names a customer is invoiced to that customer. The token is the attempt key, so a repeated request answers the document it already stamped with 200 and stampedByThisAttempt=false; a sale the counter already invoiced answers 409 and never the document's bytes; a token this company does not hold, a sale of another company and a sale that is not Completed answer the same 404.")
    @ApiResponses({
        @ApiResponse(responseCode = "201", description = "The document was stamped by this request"),
        @ApiResponse(responseCode = "200", description = "This ticket already stamped the document and it is answered"),
        @ApiResponse(
                responseCode = "400",
                description = "The receiver states a customerId, or the inline facts are incomplete"),
        @ApiResponse(
                responseCode = "404",
                description =
                        "The token is unknown, belongs to another company, or names a sale that is not Completed"),
        @ApiResponse(
                responseCode = "409",
                description = "The sale already has a stamped document under another attempt")
    })
    public ResponseEntity<PublicInvoiceResponse> invoiceTicket(
            @PathVariable UUID companyId,
            @PathVariable String token,
            @Valid @RequestBody(required = false) FiscalReceiverRequest receiver) {
        return publicTicketInvoicingService
                .invoiceTicket(companyId, token, receiver)
                .map(stamp -> stamp.stampedByThisAttempt()
                        ? ResponseEntity.status(HttpStatus.CREATED).body(PublicInvoiceResponse.of(stamp))
                        : ResponseEntity.ok(PublicInvoiceResponse.of(stamp)))
                .orElseGet(() -> ResponseEntity.notFound().build());
    }
}
