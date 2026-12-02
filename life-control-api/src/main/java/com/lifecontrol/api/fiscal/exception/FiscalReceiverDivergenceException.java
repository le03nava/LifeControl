package com.lifecontrol.api.fiscal.exception;

import java.util.List;
import java.util.UUID;

/**
 * An issue request states inline fiscal facts that <b>disagree</b> with the customer row the same company already
 * stores under the same RFC ({@code S4} and decision {@code L7} of {@code odd/tasks/sale-receiver-at-issue.md}).
 *
 * <p><b>Why the disagreement is a refusal and not a preference.</b> The row and the request are two statements
 * about one receiver, and neither is more recent in a way this code can see: the row may be the one an operator
 * corrected this morning, and the request may be the one the caller is reading right now. Silently keeping either
 * side writes a fiscal fact nobody decided onto a document the authority witnesses, and the document is the one
 * artifact a stamp cannot recompute — so the honest answer is the list of facts that differ, for the caller to
 * reconcile before issuing. The row is never rewritten either: correcting a customer's profile is
 * {@code PUT /api/customers/{id}}, an act with its own intent.</p>
 *
 * <p><b>Which facts are compared.</b> The four the document states besides the RFC, which is the lookup key:
 * {@code legalName}, {@code regimenFiscal}, {@code fiscalZipCode} and {@code defaultUsoCfdi}. The optional
 * half of the profile — street, state and country — is deliberately not, because the inline form does not carry
 * it and a request cannot disagree about a fact it never states.</p>
 *
 * <p><b>Why {@link IllegalArgumentException} and not a conflict.</b> The caller asked for one receiver and stated
 * another, which only the caller can fix; {@code handleBadRequest} already serves this family with the same
 * message-only envelope.</p>
 */
public class FiscalReceiverDivergenceException extends IllegalArgumentException {

    /**
     * @param salesOrderId the sale being invoiced, so the refusal locates the attempt
     * @param customerId the stored row the RFC resolved to
     * @param rfc the RFC both sides agree on, which is why they are the same receiver
     * @param differing the request's own field names of the facts that disagree, in the order
     *     {@code FiscalReceiverRequest} declares them
     */
    public FiscalReceiverDivergenceException(UUID salesOrderId, UUID customerId, String rfc, List<String> differing) {
        super("Sales order " + salesOrderId + " states an inline receiver with RFC '" + rfc + "', and customer "
                + customerId + " of this company already has that RFC but disagrees about: "
                + String.join(", ", differing) + ". The document states one receiver, so the two statements are "
                + "refused instead of one of them being preferred silently: correct the customer with "
                + "PUT /api/customers/" + customerId + ", or state the facts that customer carries.");
    }
}
