package com.lifecontrol.api.fiscal.exception;

import java.util.UUID;

/**
 * A public body named an existing customer instead of stating the five fiscal facts ({@code S6} of
 * {@code odd/tasks/public-invoicing-page.md}).
 *
 * <p><b>Why the refusal is the entry's and not the writer's.</b> {@code FiscalReceiverRequest} is shared with the
 * counter endpoint, where a {@code customerId} is a legitimate shape: an operator names a customer the company
 * already has. The public path is the one place where that shape is not offered, because resolving an id — or, worse,
 * searching by RFC or name — would let any holder of any printed ticket enumerate a company's customers, and the
 * ticket is a bearer secret with no second factor. The rule belongs where the caller is anonymous, so the shared
 * record keeps its two shapes and this refusal happens before a scope is opened, before the token is resolved and
 * before the first catalog is read: a {@code 400} that states which field it refuses and writes nothing.</p>
 *
 * <p><b>Why it is an {@link IllegalArgumentException}.</b> That is the type the tree's
 * {@code GlobalExceptionHandler} answers with {@code 400}, and a separate handler for one refusal would be a second
 * mapping to keep in step with the first.</p>
 */
public class FiscalPublicCustomerIdRefusedException extends IllegalArgumentException {

    public FiscalPublicCustomerIdRefusedException(UUID companyId, UUID customerId) {
        super("The public ticket path accepts the receiver inline only, and this request names customerId "
                + customerId + " (company " + companyId + "): naming an existing customer would let any holder of a"
                + " printed ticket look up, or search, a company's customers, and the ticket is a bearer secret with"
                + " no second factor (S6 of odd/tasks/public-invoicing-page.md). State the five fiscal facts"
                + " instead: rfc, legalName, regimenFiscal, fiscalZipCode and defaultUsoCfdi.");
    }
}
