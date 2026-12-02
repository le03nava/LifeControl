package com.lifecontrol.api.fiscal.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;

/**
 * Asks for one sale's fiscal document: the sale, the attempt that names the stamp, and — when the sale states no
 * customer — the receiver the document is for.
 *
 * <p>Issue {@code #927} of {@code odd/tasks/cfdi-fiscal-document.md}: the port, the builder, the sealing pipeline
 * and the attempt have existed since {@code T6}/{@code T7} and nothing exposed them, so a stamped document could
 * not exist in a deployed system.</p>
 *
 * <p><b>Why the attempt key has no bean-validation constraint while the sale does.</b> The two absences are
 * different facts. A request that names no sale is malformed — there is nothing to stamp, and the binding layer is
 * where a missing required field is refused. An attempt key that is absent or blank is a <b>domain</b> refusal the
 * service already states with {@code FiscalAttemptKeyRequiredException} and a message that names the field, and
 * restating that rule here would be a second copy free to drift from the one {@code S11} depends on: a stamp
 * without an attempt key is the second stamp of the day, which is the one thing that cannot be undone
 * ({@code L12}(h)). One rule, one place, one message.</p>
 *
 * <p><b>Why the receiver is optional and why it is a third component.</b> {@code S4} of
 * {@code odd/tasks/sale-receiver-at-issue.md} decouples a counter sale from its invoice: the sale keeps stating
 * nobody, and the receiver enters here, at issue, because a {@code COMPLETED} sale is terminal
 * ({@code SalesOrderService.java:343}) and {@code sales_orders.customer_id} can never be written afterwards. An
 * absent receiver keeps today's behaviour byte for byte — a sale that names a customer still uses it, and a counter
 * sale with no receiver is still refused by name — so every existing caller is unaffected. When the sale <b>does</b>
 * name a customer, that customer stays the one the document states, and this receiver is <b>validated</b> and must not
 * <b>contradict</b> it: an echo of the sale's own receiver is accepted, and a different one is a 400 naming both
 * identities ({@code FiscalDocumentSnapshotWriter#requireReceiver}).</p>
 *
 * <p><b>Why {@code @Valid} and not a hand-rolled check.</b> The nested record carries the RFC's and the postal
 * code's shape constraints, and without {@code @Valid} the binding layer would never run them. The <b>shape</b> rule
 * itself — one of the two forms, all five inline facts or none — is the writer's, because its refusal owes the
 * caller the sale id, which shape was stated and which fact is missing, and none of those is a bean-validation
 * message.</p>
 *
 * @param salesOrderId the sale to invoice; it must be completed, it must be this tenant's, and its receiver must
 *     carry a complete fiscal profile, each refused by name rather than by a constraint
 * @param attemptKey the caller's key for this attempt; a replay of a key that already stamped answers the same
 *     document and does not call the authority again
 * @param receiver the receiver the document states, for a sale that names no customer: an existing
 *     {@code customerId} of the sale's company, or the five inline fiscal facts, never both and never a partial
 *     form. {@code null} states none. A receiver for a sale that already names a customer is validated and never
 *     applied: it must be that same receiver, or it is a 400
 */
public record FiscalDocumentIssueRequest(
        @NotNull UUID salesOrderId,
        String attemptKey,
        @Valid FiscalReceiverRequest receiver) {}
