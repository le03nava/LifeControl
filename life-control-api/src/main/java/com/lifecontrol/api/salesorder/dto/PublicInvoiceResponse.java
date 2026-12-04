package com.lifecontrol.api.salesorder.dto;

import com.lifecontrol.api.fiscal.dto.FiscalDocumentStamp;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * The stamped document a printed ticket's claim answers ({@code T2} of {@code odd/tasks/public-invoicing-page.md}).
 *
 * <p><b>Why this is not {@link FiscalDocumentStamp}, the counter endpoint's answer.</b> That record carries the
 * company and the sale the caller named, and the attempt key it posted. Here <b>the request names neither</b>: the
 * company came from the path and the sale from the token, so echoing them back states nothing the caller did not
 * already send, and echoing the attempt key would print the bearer secret in a response body. The four facts a
 * customer needs — which document, which fiscal UUID, when it was stamped and the bytes the authority returned — are
 * what the page renders and what a reprint is.</p>
 *
 * <p>{@code stampedByThisAttempt} stays because it is what tells a first stamp from a replay, the same contract the
 * counter answer keeps: {@code true} means this request called the provider, {@code false} means the document was
 * already stamped under this same ticket and nothing was sent.</p>
 *
 * @param documentId the row's id, which a cancellation or a reprint names
 * @param status the document's state, {@code STAMPED}
 * @param uuidFiscal the authority's UUID, frozen on the row
 * @param stampedAt when the authority stamped it, frozen on the row
 * @param xml the bytes the provider returned; {@code null} only for a replay of a stamped row that kept no artefact
 * @param stampedByThisAttempt {@code true} when this request called the provider, {@code false} on a replay
 */
@Schema(description = "The stamped document a printed ticket's claim answers")
public record PublicInvoiceResponse(
        UUID documentId,
        String status,
        UUID uuidFiscal,
        OffsetDateTime stampedAt,
        String xml,
        boolean stampedByThisAttempt) {

    /** The answer for one stamp, from the record the fiscal service produced. */
    public static PublicInvoiceResponse of(FiscalDocumentStamp stamp) {
        return new PublicInvoiceResponse(
                stamp.documentId(),
                stamp.status(),
                stamp.uuidFiscal(),
                stamp.stampedAt(),
                stamp.xml(),
                stamp.stampedByThisAttempt());
    }
}
