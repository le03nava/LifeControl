package com.lifecontrol.api.fiscal.exception;

import java.util.UUID;

/**
 * A sale whose receiver is one of the authority's two generic RFCs states a fiscal postal code that <b>differs</b>
 * from the document's effective place of issue — the store's declared zip when it has one, the company's otherwise
 * (ADR-0009, issue #1114) — ({@code S1} and {@code D3} of
 * {@code odd/tasks/generic-receiver-domicile.md}, issue {@code #1112}).
 *
 * <p><b>Why the two values have to be equal for a generic receiver.</b> The authority's CFDI requires
 * {@code DomicilioFiscalReceptor} to equal {@code LugarExpedicion} when the receiver is one of the two generic
 * RFCs — "público en general" or a foreign resident — and the refusal it answers is {@code CFDI40149}. That is a
 * fact about the two fields and not about the customer's own domicile: a non-generic
 * receiver keeps its own postal code ({@code S3}), which is why this comparison is scoped to those two RFCs.</p>
 *
 * <p><b>Why the message names both postal codes and both origins.</b> The receiver's value comes from
 * {@code customers.fiscal_zip_code} and the place of issue from {@code company_stores.fiscal_zip_code} when the
 * store declares one or {@code companies.fiscal_zip_code} otherwise — two rows the caller can edit independently. A message that named only the mismatch would leave the caller guessing which of the
 * two facts to correct, so the refusal names each value beside the column it came from.</p>
 *
 * <p><b>Why {@link IllegalArgumentException} and not a conflict.</b> Same answer its receiver siblings give
 * ({@link FiscalReceiverContradictionException}, {@link FiscalReceiverShapeInvalidException},
 * {@link FiscalReceiverDivergenceException}): the caller stated a receiver the authority cannot stamp, and only the
 * caller can align the two postal codes. {@code handleBadRequest} already serves every
 * {@link IllegalArgumentException} with the message-only envelope, so the 400 needs no new mapping.</p>
 */
public class FiscalReceiverDomicileMismatchException extends IllegalArgumentException {

    /**
     * @param salesOrderId the sale being invoiced, so the refusal locates the attempt
     * @param rfc the generic RFC the receiver states, which is what makes the equality mandatory
     * @param receiverZipCode {@code customers.fiscal_zip_code} as the document would state it
     * @param issuerZipCode the effective place of issue, the document's {@code LugarExpedicion}
     */
    public FiscalReceiverDomicileMismatchException(
            UUID salesOrderId, String rfc, String receiverZipCode, String issuerZipCode) {
        super("Sales order " + salesOrderId + " states a generic receiver with RFC '" + rfc + "' whose fiscal postal"
                + " code differs from the place of issue: the receiver's customers.fiscal_zip_code is '"
                + receiverZipCode + "' and the issuer's place of issue (LugarExpedicion) is '" + issuerZipCode
                + "'. The"
                + " authority refuses a CFDI whose DomicilioFiscalReceptor differs from LugarExpedicion"
                + " (CFDI40149), so the document is refused before the first write: align the two postal codes, or"
                + " issue from a place of issue that matches the receiver.");
    }
}
