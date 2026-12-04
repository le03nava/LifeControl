package com.lifecontrol.api.salesorder.service;

import com.lifecontrol.api.common.tenant.TenantScope;
import com.lifecontrol.api.salesorder.dto.PublicTicketSummaryResponse;
import com.lifecontrol.api.salesorder.model.SalesOrder;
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
 * The unauthenticated read a printed ticket's QR opens (S4/S5, {@code T1} of {@code odd/tasks/public-invoicing-page.md}).
 *
 * <p><b>The tenant comes from the path and the scope is opened around the transaction, never inside it.</b>
 * {@code TenantScopeJpaTransactionManager#doBegin} reads the thread's {@link TenantScope} when the transaction
 * begins, so a {@code @Transactional} method would already have begun — under no scope, because the request
 * carries no token — before any {@code TenantScope.with} inside it ran, and the armed queries would answer zero
 * rows or, worse, whatever the previous request left on a reused thread. The shape is
 * {@code ProfileTenantReads#underEachClaimedCompany}'s, for the same reason: the scope is stated first, a
 * {@link TransactionTemplate} opens the boundary second, and the read happens third. That is also why the entry
 * point carries {@code NOT_SUPPORTED}: the caller's transaction, if there is one, is suspended so the boundary
 * this method opens is a real one of its own.</p>
 *
 * <p><b>An answer that is not there is rolled back, not committed.</b> The callback may have marked the
 * transaction rollback-only on its way out — a read through a participating boundary does that when it throws —
 * and committing such a status raises {@code UnexpectedRollbackException} <b>after</b> the callback returned,
 * outside every catch this class has. This method only reads, so an attempt that answered nothing has nothing to
 * lose by ending explicitly, which is exactly what {@code ProfileTenantReads} does.</p>
 *
 * <p><b>One answer for every cause of "not invoiceable".</b> A token the company does not hold, a row whose
 * token is {@code null} (every sale created before {@code V116}), a sale of another company and a sale that is
 * not {@code COMPLETED} all answer {@link Optional#empty()}, and the endpoint turns that into a single
 * {@code 404}. The state rule is the one {@code GET /api/sales-orders/{id}/claim-qr} already states: a draft or
 * pending sale is not a purchase yet. The page says "not invoiceable" without learning why, because the caller
 * holds a bearer secret and the reason is not theirs to enumerate.</p>
 */
@Service
public class PublicTicketService {

    private final SalesOrderRepository salesOrderRepository;
    private final TransactionTemplate transactionTemplate;

    public PublicTicketService(
            SalesOrderRepository salesOrderRepository, PlatformTransactionManager transactionManager) {
        this.salesOrderRepository = salesOrderRepository;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    /**
     * Reads the sale the token names inside the company the path names, as the public summary.
     *
     * @param companyId the tenant stated by the path. {@code null} answers empty rather than opening a scope
     *     with no tenant, which is the fail-closed direction: the policy would answer zero rows anyway
     * @param claimToken the bearer credential the printed ticket carries. Absent or blank answers empty, so a
     *     malformed path never becomes a query
     * @return the summary of a {@code COMPLETED} sale of this company, or empty for every cause named in the
     *     class javadoc
     */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public Optional<PublicTicketSummaryResponse> ticketOf(UUID companyId, String claimToken) {
        if (companyId == null || claimToken == null || claimToken.isBlank()) {
            return Optional.empty();
        }

        Optional<PublicTicketSummaryResponse> answer = TenantScope.with(
                companyId,
                () -> transactionTemplate.execute(status -> {
                    var summary = salesOrderRepository
                            .findByClaimTokenAndCompanyId(claimToken, companyId)
                            .filter(sale -> sale.getStatus() == SalesOrderState.COMPLETED)
                            .map(this::summaryOf);
                    if (summary.isEmpty()) {
                        // Nothing to keep, and possibly a read inside this attempt that marked it
                        // rollback-only: end it here, quietly, instead of committing a doomed status.
                        status.setRollbackOnly();
                    }
                    return summary;
                }));

        return answer == null ? Optional.empty() : answer;
    }

    /**
     * The sale's own numbers as the public summary.
     *
     * <p>The lines are not read at all: the summary's contract has no items and no payments, and a read that does
     * not happen cannot leak them. The currency is read from the row through the repository's column query because
     * the entity does not map it (see {@link PublicTicketSummaryResponse}).</p>
     */
    private PublicTicketSummaryResponse summaryOf(SalesOrder sale) {
        return new PublicTicketSummaryResponse(
                sale.getOrderNumber(),
                sale.getOrderDate(),
                sale.getStatus() == null ? null : sale.getStatus().name(),
                currencyOf(sale),
                sale.getSubtotal(),
                sale.getDiscountTotal(),
                sale.getTaxTotal(),
                sale.getRoundingAdjustment(),
                sale.getTotalAmount(),
                sale.getCustomerId() != null);
    }

    /**
     * The currency the document itself states, read because no entity maps the column.
     *
     * <p><b>A missing answer is a refusal and never a default.</b> {@code sales_orders.currency} is
     * {@code NOT NULL} since {@code V80}, so a sale this method has already loaded states one; an empty answer
     * means the read is broken, and printing no currency would hand the page an amount with no money behind it —
     * the same failure class the authenticated read refuses.</p>
     */
    private String currencyOf(SalesOrder sale) {
        return salesOrderRepository
                .findCurrencyCode(sale.getId())
                .orElseThrow(() -> new IllegalStateException("Sales order " + sale.getId()
                        + " was loaded and its currency cannot be read, so the public summary has no money to state"));
    }
}
