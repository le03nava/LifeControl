package com.lifecontrol.api.salesorder.service;

import com.lifecontrol.api.common.tenant.TenantScope;
import com.lifecontrol.api.fiscal.dto.FiscalDocumentStamp;
import com.lifecontrol.api.fiscal.dto.FiscalReceiverRequest;
import com.lifecontrol.api.fiscal.exception.FiscalPublicCustomerIdRefusedException;
import com.lifecontrol.api.fiscal.exception.FiscalPublicSaleAlreadyInvoicedException;
import com.lifecontrol.api.fiscal.exception.FiscalSaleAlreadyStampedException;
import com.lifecontrol.api.fiscal.service.FiscalDocumentStamper;
import com.lifecontrol.api.salesorder.model.SalesOrderState;
import com.lifecontrol.api.salesorder.repository.SalesOrderRepository;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The unauthenticated write a printed ticket's QR opens: it stamps the sale the token names ({@code T2}, {@code S4}
 * and {@code S6} of {@code odd/tasks/public-invoicing-page.md}).
 *
 * <p><b>The token is resolved here and the sale id is then taken from the row, never from the request.</b> That is
 * what replaces the counter endpoint's store gate. The gate answers "may this caller act on this store" and there is
 * no caller to ask about; the credential is a 256-bit secret that names exactly one sale inside one company, so the
 * bound is that the request cannot name a sale at all — it names a ticket. A token this company does not hold, a sale
 * of another company and a sale that is not {@code COMPLETED} are one {@code 404}, the same single answer the read
 * gives and for the same reason.</p>
 *
 * <p><b>The scope is stated before the boundary is opened, and the stamp joins that boundary.</b> Identical to
 * {@link PublicTicketService} and for the identical reason: {@code TenantScopeJpaTransactionManager#doBegin} reads
 * the thread's scope when the transaction begins, and an anonymous request carries none because
 * {@code TenantScopeFilter} states one only for an authenticated caller. So this entry states the tenant first
 * ({@code SET LOCAL}, which needs a transaction block), opens the boundary second, resolves the sale third and calls
 * the stamper fourth — and the stamper's {@code REQUIRED} transaction joins that one, so the document and the sale's
 * attempt key are written under the tenant the path names or not at all. That is also why this entry point is
 * {@code NOT_SUPPORTED}: the caller's transaction, if there ever is one, is suspended so this boundary is a real
 * one.</p>
 *
 * <p><b>The credential is resolved here and never travels any further than this class.</b> The token is a bearer
 * secret that stays valid for the sale's whole life, and the fiscal layer writes the attempt key to a column and prints
 * it at {@code INFO} — so what this entry hands down is the token's <b>digest</b> ({@link #attemptKeyOf}), never the
 * ticket. The digest is a function of the token alone, so the idempotency contract is unchanged and obvious: one
 * ticket, one key, one document.</p>
 *
 * <p><b>What this class refuses and what it leaves to the writer.</b> It refuses a named customer, because a public
 * body may only state the five fiscal facts ({@code S6}) — a customer id, or a search by RFC or name, would let any
 * ticket holder enumerate a company's customers. Everything else about the receiver is the snapshot writer's rule,
 * unchanged: an inline form that is partial, a sale that names no customer and states no receiver, and a receiver
 * that contradicts the sale's own are the same {@code 400}s the counter path answers, because they are the same
 * code.</p>
 *
 * <p><b>The one answer this entry restates is the already-invoiced {@code 409}.</b> The guard is the counter
 * endpoint's — one {@code requireNoOtherStamp}, evaluated before the authority is called — but its sentence names the
 * existing document and its fiscal UUID, which an operator may read and an anonymous ticket holder may not. This
 * entry answers {@code 409} about the <b>sale</b> and stops there, so the disclosure is the one the ticket already
 * carries.</p>
 */
@Service
public class PublicTicketInvoicingService {

    private final SalesOrderRepository salesOrderRepository;
    private final FiscalDocumentStamper stamper;
    private final TransactionTemplate transactionTemplate;

    public PublicTicketInvoicingService(
            SalesOrderRepository salesOrderRepository,
            FiscalDocumentStamper stamper,
            PlatformTransactionManager transactionManager) {
        this.salesOrderRepository = salesOrderRepository;
        this.stamper = stamper;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    /**
     * Stamps the sale the token names, inside the company the path names, on behalf of the printed ticket.
     *
     * @param companyId the tenant the printed URL names. {@code null} answers empty rather than opening a scope with
     *     no tenant, which is the fail-closed direction: the policy would answer no row anyway
     * @param claimToken the bearer credential the printed ticket carries. Absent or blank answers empty, so a
     *     malformed path never becomes a query. It is never stored: the attempt key this stamp answers under is
     *     {@link #attemptKeyOf}'s digest of it
     * @param receiver the receiver the ticket holder states, or {@code null} when they state none and the sale names
     *     its own customer
     * @return the stamped document, or empty for every cause of "not invoiceable" the class states
     * @throws FiscalPublicCustomerIdRefusedException when the body names an existing customer — a {@code 400}
     * @throws com.lifecontrol.api.fiscal.exception.FiscalSaleAlreadyStampedException when the sale was already
     *     invoiced under another attempt key, which a ticket scanned after the counter stamped it produces: a
     *     {@code 409} that names the sale and never the receiver the document already states
     */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public Optional<FiscalDocumentStamp> invoiceTicket(
            UUID companyId, String claimToken, FiscalReceiverRequest receiver) {
        if (companyId == null || claimToken == null || claimToken.isBlank()) {
            return Optional.empty();
        }
        // Before the scope and before the lookup: a shape the public path does not offer is a 400 whether the token
        // resolves or not, and nothing is read to answer it.
        requireInlineReceiver(companyId, receiver);

        // Derived once, before the boundary: the fiscal layer must never receive the bearer secret, and one ticket has
        // to derive one key or the second POST would not be a replay.
        var attemptKey = attemptKeyOf(claimToken);

        Optional<FiscalDocumentStamp> answer = TenantScope.with(
                companyId,
                () -> transactionTemplate.execute(status -> {
                    var sale = salesOrderRepository
                            .findByClaimTokenAndCompanyId(claimToken, companyId)
                            .filter(candidate -> candidate.getStatus() == SalesOrderState.COMPLETED);
                    if (sale.isEmpty()) {
                        // Nothing to keep, and possibly a read inside this attempt that marked it rollback-only:
                        // end it here, quietly, instead of committing a doomed status.
                        status.setRollbackOnly();
                        return Optional.<FiscalDocumentStamp>empty();
                    }
                    return Optional.of(stampOfTheSale(companyId, sale.get().getId(), attemptKey, receiver));
                }));

        return answer == null ? Optional.empty() : answer;
    }

    /**
     * Stamps the resolved sale, answering the one refusal this entry restates for an anonymous caller.
     *
     * <p>The guard itself is the counter path's and it runs where it always runs — before the draft, and therefore
     * before the authority is called. Only the sentence changes: {@link FiscalSaleAlreadyStampedException} names the
     * existing document and its fiscal UUID, which is an operator's answer, while {@link
     * FiscalPublicSaleAlreadyInvoicedException} names the sale and stops there. Nothing is widened by the catch — the
     * original refusal still stopped the write — and the transaction is rolled back either way, so the second
     * exception is the whole change.</p>
     */
    private FiscalDocumentStamp stampOfTheSale(
            UUID companyId, UUID salesOrderId, String attemptKey, FiscalReceiverRequest receiver) {
        try {
            return stamper.stampOnBehalfOfTicket(salesOrderId, attemptKey, receiver);
        } catch (FiscalSaleAlreadyStampedException alreadyStamped) {
            throw new FiscalPublicSaleAlreadyInvoicedException(companyId, salesOrderId);
        }
    }

    /**
     * The attempt key one ticket stamps under: the SHA-256 digest of the token, base64url without padding.
     *
     * <p><b>Why a digest and not the token itself.</b> The attempt key is not a private value: it is written to
     * {@code fiscal_document.attempt_key}, it is logged at {@code INFO} by the stamp and by the snapshot writer, and it
     * is echoed by every diagnostic that names an attempt. The token, meanwhile, is a bearer credential that names
     * exactly one sale and stays valid for that sale's whole life — anyone who reads the table, the log or a trace
     * would hold a working ticket to the customer's invoice, with no second factor to stop them. So the fiscal layer
     * is handed a value derived from the credential instead of the credential, and the credential never leaves this
     * class.</p>
     *
     * <p><b>Why the idempotency contract does not change.</b> A digest is a function of the token and of nothing else,
     * so one ticket always derives one key: the first {@code POST} writes the document under it and the second reads
     * that same key back and answers the document, which is exactly what the token-as-key did. What is lost is only
     * the ability to guess the row's key from the printed paper — and that is the point.</p>
     *
     * <p><b>Why base64url without padding.</b> Thirty-two bytes render to 43 characters, the shape {@code V116} uses
     * for the token itself, so the derived key is the same length and alphabet the column already stored: no migration,
     * no truncation, and a reader cannot tell the two values apart by looking.</p>
     *
     * @param claimToken the bearer credential, never {@code null} or blank: the caller refuses that before asking
     * @return the 43-character key the stamp and the document state
     * @throws IllegalStateException when the JVM cannot provide SHA-256, which is a broken runtime and not a caller's
     *     mistake
     */
    static String attemptKeyOf(String claimToken) {
        try {
            var digest = MessageDigest.getInstance("SHA-256").digest(claimToken.getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
        } catch (NoSuchAlgorithmException missing) {
            throw new IllegalStateException(
                    "SHA-256 is required to derive a printed ticket's attempt key and this JVM does not provide it",
                    missing);
        }
    }

    /**
     * Refuses a body that names a customer, because on this path the receiver is inline only.
     *
     * <p>It names the field in the message rather than saying "invalid receiver", so the page can point at what to
     * remove instead of asking the customer to guess which of six fields was the wrong one.</p>
     */
    private static void requireInlineReceiver(UUID companyId, FiscalReceiverRequest receiver) {
        if (receiver != null && receiver.statesCustomer()) {
            throw new FiscalPublicCustomerIdRefusedException(companyId, receiver.customerId());
        }
    }
}
