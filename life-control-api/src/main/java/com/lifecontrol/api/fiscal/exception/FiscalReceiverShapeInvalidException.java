package com.lifecontrol.api.fiscal.exception;

import com.lifecontrol.api.fiscal.dto.FiscalReceiverRequest;
import java.util.List;
import java.util.UUID;

/**
 * An issue request carries a receiver that states neither of the two shapes, or a partial version of one
 * ({@code S4} and decision {@code L7} of {@code odd/tasks/sale-receiver-at-issue.md}).
 *
 * <p><b>The two shapes, and why a third is not a third shape.</b> The receiver is either an
 * existing {@code customerId} of the sale's company or the five inline fiscal facts — {@code rfc},
 * {@code legalName}, {@code regimenFiscal}, {@code fiscalZipCode} and {@code defaultUsoCfdi} — all together. Both
 * at once is ambiguous (which one does the document state?), none at all is not a receiver, and a partial inline
 * form is a profile that looks declared and cannot be stamped: the same rule {@code @FiscalProfileComplete} states
 * on {@code CustomerRequest}, one entrance further in. Each is refused <b>before the first write</b>, because a
 * draft it did not mean to write is the defect {@code S11} names.</p>
 *
 * <p><b>Why every message names the shape the request stated.</b> The three refusals have one sentence and one
 * next step each, and a caller that cannot tell which of the two forms it half-wrote has nothing to correct.
 * {@code customerId} and {@code inline} are the words the request itself uses, so the message is a map back onto
 * the body rather than a rule quoted at the caller.</p>
 *
 * <p><b>Why {@link IllegalArgumentException} and not a conflict.</b> Same answer
 * {@code FiscalDeferredPaymentNotSupportedException} gives: the caller stated something this tree cannot read,
 * which is a bad request and not a state the server's own data is in — and {@code handleBadRequest} already serves
 * every {@link IllegalArgumentException} with the message-only envelope, so the 400 needs no new mapping.</p>
 */
public class FiscalReceiverShapeInvalidException extends IllegalArgumentException {

    private FiscalReceiverShapeInvalidException(String message) {
        super(message);
    }

    /** The request stated both shapes: a {@code customerId} and the inline facts. */
    public static FiscalReceiverShapeInvalidException ofBothShapes(UUID salesOrderId) {
        return new FiscalReceiverShapeInvalidException("Sales order " + salesOrderId + " carries a receiver that "
                + "states both shapes at once: a customerId and the inline fiscal facts ("
                + String.join(", ", FiscalReceiverRequest.INLINE_FACTS)
                + "). A receiver is one of the two — name an existing customer of this company, or state all five "
                + "facts inline — because the document states one receiver and this request cannot say which of "
                + "them it means.");
    }

    /**
     * The request stated neither shape: no {@code customerId} and none of the five inline facts.
     *
     * <p>The sentence is about the <b>request</b> and says nothing about the sale, because the shape rule runs
     * whatever the sale states ({@code FiscalDocumentSnapshotWriter#requireReceiver}): a body that carries an empty
     * receiver is refused on a sale that names a customer too, and a message claiming the sale named nobody would be
     * false there.</p>
     */
    public static FiscalReceiverShapeInvalidException ofNoShape(UUID salesOrderId) {
        return new FiscalReceiverShapeInvalidException("Sales order " + salesOrderId + " carries a receiver that "
                + "states neither of the two shapes — it names no customerId and none of the inline fiscal facts ("
                + String.join(", ", FiscalReceiverRequest.INLINE_FACTS)
                + "). A receiver is one of the two: an existing customer of this company, or all five facts stated "
                + "inline, because a document states one receiver and an empty one names nobody.");
    }

    /** The request stated the inline shape partially, so it names the facts that are missing. */
    public static FiscalReceiverShapeInvalidException ofMissingFacts(UUID salesOrderId, List<String> missing) {
        return new FiscalReceiverShapeInvalidException("Sales order " + salesOrderId + " carries a receiver that "
                + "states the inline shape and is missing " + String.join(", ", missing) + ". The inline form "
                + "states all five facts (" + String.join(", ", FiscalReceiverRequest.INLINE_FACTS)
                + ") or none of them, because a document states all five and a partial profile is one nobody can "
                + "invoice.");
    }
}
