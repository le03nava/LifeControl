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
     * @param claimToken the bearer credential the printed ticket carries, and the attempt key this stamp answers
     *     under. Absent or blank answers empty, so a malformed path never becomes a query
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
                    return Optional.of(stampOfTheSale(companyId, sale.get().getId(), claimToken, receiver));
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
            UUID companyId, UUID salesOrderId, String claimToken, FiscalReceiverRequest receiver) {
        try {
            return stamper.stampOnBehalfOfTicket(salesOrderId, claimToken, receiver);
        } catch (FiscalSaleAlreadyStampedException alreadyStamped) {
            throw new FiscalPublicSaleAlreadyInvoicedException(companyId, salesOrderId);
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
