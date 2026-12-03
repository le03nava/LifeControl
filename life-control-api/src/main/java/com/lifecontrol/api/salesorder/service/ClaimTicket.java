package com.lifecontrol.api.salesorder.service;

import com.lifecontrol.api.salesorder.model.SalesOrderState;
import java.util.Objects;
import java.util.UUID;

/**
 * What a printed ticket's QR needs from its sale, and nothing else.
 *
 * <p>{@code CompanyId} is here because {@code L9} of {@code odd/tasks/sale-receiver-at-issue.md} has the
 * unauthenticated claim resolve the token inside one tenant: the company travels in the QR's path, so the page the
 * ticket opens never has to search across companies. The token is nullable because the sales that existed before
 * {@code T4a} carry none and are not claimable online — a ticket for one of those is a receipt and nothing more.</p>
 *
 * <p>{@code Status} is here because the token exists from the moment the sale is created: an uncharged
 * {@code Draft} sale is claimable by token and is not something the operator has handed over. {@code T8}'s contract
 * prints a ticket only for a {@code Completed} sale, so a QR for any other state would be an image of a sale that
 * was never paid — the one promise a ticket cannot break.</p>
 *
 * @param companyId the company that owns the sale, never null: a sale always has one
 * @param claimToken the sale's claim token, or null for a sale created before the column existed
 * @param status the sale's state, never null: the ticket exists only for {@link SalesOrderState#COMPLETED}
 */
public record ClaimTicket(UUID companyId, String claimToken, SalesOrderState status) {

    public ClaimTicket {
        Objects.requireNonNull(companyId, "companyId");
        Objects.requireNonNull(status, "status");
    }

    /**
     * Whether this sale can be claimed online, which is the whole of the question the QR endpoint asks after the
     * caller has been authorized for the sale.
     *
     * <p>A blank token is treated as absent: the generator never produces one, so a whitespace value is a row
     * written by something other than this API, and rendering it would print a QR that opens nothing.</p>
     *
     * <p>A sale in any state other than {@code COMPLETED} makes this method answer {@code false} exactly as a sale
     * carrying no token does: the endpoint has one answer for "there is no claim block to print", and the state of
     * the sale is one more cause of it rather than a second sentence for the same silence.</p>
     */
    public boolean isClaimable() {
        return status == SalesOrderState.COMPLETED && claimToken != null && !claimToken.isBlank();
    }
}
