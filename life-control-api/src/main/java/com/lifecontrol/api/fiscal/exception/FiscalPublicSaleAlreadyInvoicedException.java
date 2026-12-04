package com.lifecontrol.api.fiscal.exception;

import com.lifecontrol.api.exception.ConflictException;
import java.util.UUID;

/**
 * The sale behind a printed ticket was invoiced before the ticket was scanned, so this attempt stamps nothing
 * ({@code T2} of {@code odd/tasks/public-invoicing-page.md}).
 *
 * <p><b>Why the counter endpoint's refusal is not reused here.</b> {@link FiscalSaleAlreadyStampedException} answers
 * the operator who tried a second attempt and its message names the document and the fiscal UUID, which is right for
 * a caller who already holds that document's business. The public path has no such caller: an anonymous holder of a
 * bearer ticket learns the identifier of a document somebody else issued, and the record's own rule for this surface
 * is that a caller with no other door is not told what exists. So the two paths share the <b>guard</b> — one
 * {@code requireNoOtherStamp}, one answer of {@code 409} — and state different sentences about it.</p>
 *
 * <p>{@code 409} and not {@code 404}: the ticket is valid and the sale exists, and pretending otherwise would make
 * the page say "not invoiceable" about a sale that already has its document. What the page needs is one sentence
 * saying somebody already invoiced it, which is exactly what this refusal states.</p>
 */
public class FiscalPublicSaleAlreadyInvoicedException extends ConflictException {

    public FiscalPublicSaleAlreadyInvoicedException(UUID companyId, UUID salesOrderId) {
        super("Sales order " + salesOrderId + " (company " + companyId + ") is already invoiced: it has a stamped"
                + " fiscal document issued under another attempt, so this ticket stamps nothing and the authority is"
                + " not called. The existing document is not disclosed on this path, because the caller holds only"
                + " the paper and the document was not issued to this request.");
    }
}
