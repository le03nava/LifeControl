package com.lifecontrol.api.salesorder.controller;

import com.lifecontrol.api.salesorder.dto.PublicTicketSummaryResponse;
import com.lifecontrol.api.salesorder.service.PublicTicketService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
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

    public PublicTicketController(PublicTicketService publicTicketService) {
        this.publicTicketService = publicTicketService;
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
}
