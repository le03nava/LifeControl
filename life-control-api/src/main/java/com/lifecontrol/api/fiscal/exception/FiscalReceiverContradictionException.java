package com.lifecontrol.api.fiscal.exception;

import java.util.List;
import java.util.UUID;

/**
 * An issue request states a receiver that <b>contradicts</b> the receiver the sale already names ({@code S4} and
 * decision {@code L7} of {@code odd/tasks/sale-receiver-at-issue.md}).
 *
 * <p><b>The rule this refusal states.</b> A receiver stated at issue is always <b>validated</b>, never
 * <b>changes</b> the sale's own, and must not <b>contradict</b> it. {@code L7} is "Sólo aplica a ventas sin
 * cliente": the request is the entrance a counter sale needs and not a way to restate a sale that already names a
 * customer — so the sale's customer is the one the document states, and a request that names a different one is
 * not silently outranked, it is refused. The distinction matters because a stamp cannot be undone
 * ({@code V108}): a caller that asked for customer B and received a document stating customer A would be told
 * nothing, and the authority already holds the wrong receiver.</p>
 *
 * <p><b>What "the same receiver" means, and why each shape answers it differently.</b> A {@code customerId} is an
 * identity, so it has to be <b>the</b> id the sale names. The inline form carries no id, so it is the same receiver
 * when it is the same <b>taxpayer</b> — the same RFC, compared case-insensitively, because case is a spelling and
 * an RFC identifies a taxpayer — and the four facts a document states agree, which is the comparison
 * {@code FiscalDocumentSnapshotWriter} already applies to a stored customer of that RFC. An echo of the sale's own
 * receiver is therefore accepted through both shapes, which is the case the sale screen sends.</p>
 *
 * <p><b>Why the message names both identities.</b> The caller has to be able to see which two receivers it is
 * holding before it can decide which one is right, and the sale's customer is not something the request said. A
 * message that named only the stated side would leave the caller guessing which receiver the document would
 * actually state, which is precisely the silent adoption this refusal replaces.</p>
 *
 * <p><b>Why {@link IllegalArgumentException} and not a conflict.</b> Same answer its two siblings give
 * ({@link FiscalReceiverShapeInvalidException}, {@link FiscalReceiverDivergenceException}): the caller stated
 * something that cannot be applied, which only the caller can fix, and {@code handleBadRequest} already serves
 * every {@link IllegalArgumentException} with the message-only envelope, so the 400 needs no new mapping.</p>
 */
public class FiscalReceiverContradictionException extends IllegalArgumentException {

    private FiscalReceiverContradictionException(String message) {
        super(message);
    }

    /**
     * The request names a {@code customerId} that is not the customer the sale names.
     *
     * @param salesOrderId the sale being invoiced, so the refusal locates the attempt
     * @param saleReceiverId the customer the sale names, which is the receiver the document would state
     * @param saleReceiverRfc that customer's RFC, so the caller recognises it without another read
     * @param statedCustomerId the customer the request states
     */
    public static FiscalReceiverContradictionException ofAnotherCustomer(
            UUID salesOrderId, UUID saleReceiverId, String saleReceiverRfc, UUID statedCustomerId) {
        return new FiscalReceiverContradictionException("Sales order " + salesOrderId + " states a receiver that "
                + "contradicts the customer the sale names: the sale names customer " + saleReceiverId + " (RFC '"
                + saleReceiverRfc + "') and this request states customer " + statedCustomerId + ". A receiver stated "
                + "at issue never changes the sale's customer, so the document can only state " + saleReceiverId
                + ": state that customer, or correct the sale before issuing it.");
    }

    /**
     * The request states the inline form and it is not the taxpayer the sale names: another RFC, other facts, or
     * both.
     *
     * @param salesOrderId the sale being invoiced, so the refusal locates the attempt
     * @param saleReceiverId the customer the sale names, which is the receiver the document would state
     * @param saleReceiverRfc that customer's RFC
     * @param statedRfc the RFC the request states inline, as this path normalises it
     * @param differing the request's own field names of the inline facts that disagree with that customer, which is
     *     empty when the two statements differ only in the RFC
     */
    public static FiscalReceiverContradictionException ofInlineFacts(
            UUID salesOrderId, UUID saleReceiverId, String saleReceiverRfc, String statedRfc, List<String> differing) {
        var disagreement = differing.isEmpty()
                ? ""
                : " and that also disagrees with that customer about: " + String.join(", ", differing);
        return new FiscalReceiverContradictionException("Sales order " + salesOrderId + " states a receiver that "
                + "contradicts the customer the sale names: the sale names customer " + saleReceiverId + " (RFC '"
                + saleReceiverRfc + "') and this request states an inline receiver with RFC '" + statedRfc + "'"
                + disagreement + ". A receiver stated at issue never changes the sale's customer, so the document can "
                + "only state " + saleReceiverId + ": state the facts that customer carries, or correct it with "
                + "PUT /api/customers/" + saleReceiverId + " before issuing the sale.");
    }
}
