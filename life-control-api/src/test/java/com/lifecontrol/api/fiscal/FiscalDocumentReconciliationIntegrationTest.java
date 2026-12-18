package com.lifecontrol.api.fiscal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.lifecontrol.api.accounting.catalog.StarterAccountingCatalogApplier;
import com.lifecontrol.api.common.tenant.TenantScope;
import com.lifecontrol.api.fiscal.service.FiscalDocumentReconciliationService;
import com.lifecontrol.api.support.AbstractPostgresIntegrationTest;
import com.lifecontrol.api.support.TenantFixtures;
import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * Verification of the read-only reconciliation between charged tax and stamped fiscal documents of
 * {@code odd/tasks/fiscal-tax-reconciliation.md} — {@code S1}–{@code S4} — against real PostgreSQL, with the
 * migrations this API ships.
 *
 * <p><b>Why a database, and why not a mock.</b> Not a single figure this report prints is arithmetic this class
 * could restate: the tolerance is {@code currency.minor_units} read from the catalog, the money is
 * {@code sales_orders.tax_total} and {@code fiscal_document.tax_transferred} as the schema holds them, and the
 * three populations of the answer — stamped documents, cancellation rows, completed sales with no stamped
 * document — are the schema's own predicates ({@code uq_fiscal_document_cancels},
 * {@code uq_fiscal_document_one_stamped}, {@code ck_fiscal_document_status}). A fixture that invented its numbers
 * would prove nothing about what the tree produces.</p>
 *
 * <p><b>What each case observes.</b> {@code S2} by {@link #twoCurrenciesAreTwoBucketsAndTheSixFieldsAreTheirs()}
 * (one bucket per currency, the six fields, and the gate), {@code S3} by
 * {@link #aCancelledInvoiceIsOutOfTheStampedMoneyAndCountedOnce()} (the cancellation row excludes its original
 * and is counted once), by {@link #aDraftAttemptIsNeverMoney()} (only {@code STAMPED} contributes),
 * by {@link #theToleranceIsOneMinorUnitAndNotExactEquality()} (one minor unit is matched, more is mismatched),
 * by {@link #neverStampedIsNotTheSameAsEverySaleStamped()} (the count distinguishes zero from every sale),
 * by {@link #anEmptyRangeIsA200WithNoBucket()} (an empty range is not a 404), by
 * {@link #anInvertedRangeIsRefusedNamingBothValues()} (400 naming both dates), by
 * {@link #anotherTenantsStampedDocumentsAppearNowhereAndItsCallerIsRefused()} (403 plus invisibility) and by
 * {@link #theAnnotationIsWhatPutsTheTenantScopeInTheSession()} (the annotation itself, measured).</p>
 *
 * <p><b>The scope is stated by hand, and the read joins the open transaction.</b> The pool logs in as
 * {@code lifecontrol_app}, so every statement meets ADR-0005's policies; the suite is {@code @Transactional} and
 * each case states its tenant with {@link TenantFixtures#stateTenantWithinTheOpenTransaction}, which is what lets
 * the service's own {@code @Transactional(readOnly = true)} join the connection whose session carries the
 * scope.</p>
 *
 * <p><b>And one case that observes the annotation itself, not a clause.</b> Every case above runs inside the
 * test's transaction with the scope stated by hand, so all of them would stay green if
 * {@code @Transactional(readOnly = true)} were deleted from the service's public method — measured by mutation.
 * {@link #theAnnotationIsWhatPutsTheTenantScopeInTheSession()} runs with
 * {@code @Transactional(propagation = NOT_SUPPORTED)} and a <b>committed</b> tenant, so the rows are visible
 * <b>iff</b> {@code TenantScopeJpaTransactionManager#doBegin} installed the scope on the service's own
 * transaction. Both directions are asserted: the same read with the scope set is non-empty, and with the scope
 * cleared it is an empty bucket list — a positive without the negative proves nothing.</p>
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@DisplayName("Fiscal document — tax reconciliation (S1–S4)")
class FiscalDocumentReconciliationIntegrationTest extends AbstractPostgresIntegrationTest {

    private static final String BASE_URL = "/api/companies/{companyId}/fiscal-documents/reconciliation";

    /** The currency the fixture companies trade in unless a case states otherwise. */
    private static final String MXN = "MXN";

    /** The second currency of the case that proves two currencies are never added together. */
    private static final String USD = "USD";

    /** The first and last business day of the range every case works in unless it says otherwise. */
    private static final LocalDate DEC_FIRST = LocalDate.of(2026, 12, 1);

    private static final LocalDate DEC_SEVENTH = LocalDate.of(2026, 12, 7);

    /** The code and the rate the ordinary line of every case carries, as the fraction the column holds. */
    private static final String IVA = "IVA";

    private static final String IVA_SIXTEENTH = "0.160000";

    /** The receiver and issuer both a document and its cancellation row copy, frozen at stamp time. */
    private static final String RECEPTOR_RFC = "RECE010101AB1";

    private static final String EMISOR_RFC = "REC010101AB1";

    /** The motive a cancellation row carries: {@code 01}, "comprobante emitido con errores con relación". */
    private static final String CANCELLATION_MOTIVE = "01";

    /**
     * The document sequence this suite states, one value per document: {@code uq_sales_orders_doc_identity} is
     * unique over {@code (company_id, doc_type, seq_period, seq_value)}, so one number for every order would be
     * refused by the schema instead of by the rule under test.
     */
    private static final AtomicLong SEQ = new AtomicLong();

    /**
     * The container's own login, used by the one case that commits its fixtures.
     *
     * <p>{@link #theAnnotationIsWhatPutsTheTenantScopeInTheSession()} must read rows no ambient transaction can
     * roll back, so its tenant is committed and has to be removed afterwards through a login that can delete an
     * append-only table — the mechanism {@code AbstractPostgresIntegrationTest#deleteSalePayments} documents. One
     * {@code static final} pool for the class, never one per test method, for the reason the base class states: a
     * pool per lifecycle method exhausted the shared container's connections for unrelated suites.</p>
     */
    private static final DataSource CLEANUP = containerSuperuserPool();

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private StarterAccountingCatalogApplier starterCatalog;

    @Autowired
    private FiscalDocumentReconciliationService reconciliation;

    /** The company the current case trades in, stated as the transaction's tenant. */
    private UUID company;

    /**
     * The tenant {@link #commitASale} committed and committed only, so the teardown deletes exactly that one and
     * every other case's fixtures keep being rolled back with the test transaction.
     */
    private UUID committedCompany;

    @BeforeEach
    void authenticateAsAdmin() {
        RequestContextHolder.resetRequestAttributes();
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(new MockHttpServletRequest()));
        var identity = Jwt.withTokenValue("fiscal-reconciliation-token")
                .header("alg", "none")
                .subject("suite:fiscal-reconciliation")
                .claim("preferred_username", "suite:fiscal-reconciliation")
                .claim("company_id", List.of(UUID.randomUUID().toString()))
                .build();
        SecurityContextHolder.getContext()
                .setAuthentication(
                        new JwtAuthenticationToken(identity, List.of(new SimpleGrantedAuthority("ROLE_lc-admin"))));
    }

    /**
     * Removes the tenant the one committing case wrote, so nothing it created outlives it into the suites that
     * share this container. A no-op for the cases whose fixtures are rolled back.
     */
    @AfterEach
    void deleteTheTenantThisCaseCommitted() {
        if (committedCompany == null) {
            return;
        }
        deleteCommittedTenant(committedCompany);
        committedCompany = null;
    }

    // ──────────────────────────────────────
    // S2 — one bucket per currency, the six fields, and the gate
    // ──────────────────────────────────────

    @Test
    @DisplayName("S2: one bucket per currency carries the six fields, never one sum of both")
    void twoCurrenciesAreTwoBucketsAndTheSixFieldsAreTheirs() throws Exception {
        var store = openBook("BUCKETS");
        addCurrency(USD);
        var variant = variant("FDR BUCKETS");

        var pesos = completed(store, variant, "2026-12-02 10:00:00", MXN);
        var pesosTax = saleMoney(pesos).taxTotal();
        stamped(pesos, MXN, pesosTax);

        operateIn(USD);
        var dollars = completed(store, variant, "2026-12-03 10:00:00", USD);
        var dollarsTax = saleMoney(dollars).taxTotal();
        stamped(dollars, USD, dollarsTax);
        operateIn(MXN);

        mockMvc.perform(get(BASE_URL, company)
                        .param("from", "2026-12-01")
                        .param("to", "2026-12-07")
                        .with(caller(new String[] {"lc-sales"}, "company_id", company.toString())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.companyId").value(company.toString()))
                .andExpect(jsonPath("$.from").value("2026-12-01"))
                .andExpect(jsonPath("$.to").value("2026-12-07"))
                .andExpect(jsonPath("$.buckets", hasSize(2)))
                .andExpect(jsonPath("$.buckets[0].currency").value(MXN))
                .andExpect(jsonPath("$.buckets[0].stampedCount").value(1))
                .andExpect(jsonPath("$.buckets[0].matchedCount").value(1))
                .andExpect(jsonPath("$.buckets[0].mismatchedCount").value(0))
                .andExpect(jsonPath("$.buckets[0].stampedTotal").value(pesosTax.doubleValue()))
                .andExpect(jsonPath("$.buckets[0].neverStampedSalesCount").value(0))
                .andExpect(jsonPath("$.buckets[0].cancelledDocumentCount").value(0))
                .andExpect(jsonPath("$.buckets[1].currency").value(USD))
                .andExpect(jsonPath("$.buckets[1].stampedCount").value(1))
                .andExpect(jsonPath("$.buckets[1].matchedCount").value(1))
                .andExpect(jsonPath("$.buckets[1].mismatchedCount").value(0))
                .andExpect(jsonPath("$.buckets[1].stampedTotal").value(dollarsTax.doubleValue()))
                .andExpect(jsonPath("$.buckets[1].neverStampedSalesCount").value(0))
                .andExpect(jsonPath("$.buckets[1].cancelledDocumentCount").value(0));

        // The gate: lc-sales answers, and a role outside lc-admin/lc-sales is refused.
        mockMvc.perform(get(BASE_URL, company)
                        .param("from", "2026-12-01")
                        .param("to", "2026-12-07")
                        .with(caller(new String[] {"lc-readonly"}, "company_id", company.toString())))
                .andExpect(status().isForbidden());
    }

    // ──────────────────────────────────────
    // S3 — a cancelled invoice is out of the money and counted once
    // ──────────────────────────────────────

    @Test
    @DisplayName("S3: a cancelled invoice is out of the stamped money and counted once, and its sale is not "
            + "never stamped")
    void aCancelledInvoiceIsOutOfTheStampedMoneyAndCountedOnce() throws Exception {
        var store = openBook("CANCELLED");
        var variant = variant("FDR CANCELLED");

        var cancelledSale = completed(store, variant, "2026-12-02 10:00:00", MXN);
        var cancelledDocument =
                stamped(cancelledSale, MXN, saleMoney(cancelledSale).taxTotal());
        cancel(cancelledDocument, cancelledSale, MXN);

        var keptSale = completed(store, variant, "2026-12-03 10:00:00", MXN);
        var keptTax = saleMoney(keptSale).taxTotal();
        stamped(keptSale, MXN, keptTax);

        mockMvc.perform(get(BASE_URL, company)
                        .param("from", "2026-12-01")
                        .param("to", "2026-12-07")
                        .with(caller(new String[] {"lc-sales"}, "company_id", company.toString())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.buckets", hasSize(1)))
                .andExpect(jsonPath("$.buckets[0].currency").value(MXN))
                .andExpect(jsonPath("$.buckets[0].stampedCount").value(1))
                .andExpect(jsonPath("$.buckets[0].matchedCount").value(1))
                .andExpect(jsonPath("$.buckets[0].mismatchedCount").value(0))
                .andExpect(jsonPath("$.buckets[0].stampedTotal").value(keptTax.doubleValue()))
                .andExpect(jsonPath("$.buckets[0].neverStampedSalesCount").value(0))
                .andExpect(jsonPath("$.buckets[0].cancelledDocumentCount").value(1));
    }

    // ──────────────────────────────────────
    // S3 — a DRAFT attempt is never money
    // ──────────────────────────────────────

    @Test
    @DisplayName("S3: a DRAFT attempt is never money and never marks its sale as stamped")
    void aDraftAttemptIsNeverMoney() throws Exception {
        var store = openBook("DRAFT");
        var variant = variant("FDR DRAFT");

        var sale = completed(store, variant, "2026-12-02 10:00:00", MXN);
        draftAttempt(sale, MXN, new BigDecimal("16.0000"));

        mockMvc.perform(get(BASE_URL, company)
                        .param("from", "2026-12-01")
                        .param("to", "2026-12-07")
                        .with(caller(new String[] {"lc-sales"}, "company_id", company.toString())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.buckets", hasSize(1)))
                .andExpect(jsonPath("$.buckets[0].currency").value(MXN))
                .andExpect(jsonPath("$.buckets[0].stampedCount").value(0))
                .andExpect(jsonPath("$.buckets[0].matchedCount").value(0))
                .andExpect(jsonPath("$.buckets[0].mismatchedCount").value(0))
                .andExpect(jsonPath("$.buckets[0].stampedTotal").value(0.0))
                .andExpect(jsonPath("$.buckets[0].neverStampedSalesCount").value(1))
                .andExpect(jsonPath("$.buckets[0].cancelledDocumentCount").value(0));
    }

    // ──────────────────────────────────────
    // S3 — the tolerance is one minor unit, never exact equality
    // ──────────────────────────────────────

    @Test
    @DisplayName("S3: one minor unit of difference is matched and a larger one is mismatched")
    void theToleranceIsOneMinorUnitAndNotExactEquality() throws Exception {
        var store = openBook("TOLERANCE");
        var variant = variant("FDR TOLERANCE");

        var within = completed(store, variant, "2026-12-02 10:00:00", MXN);
        var withinTax = saleMoney(within).taxTotal();
        var withinStated = withinTax.add(new BigDecimal("0.01"));
        stamped(within, MXN, withinStated);

        var beyond = completed(store, variant, "2026-12-03 10:00:00", MXN);
        var beyondTax = saleMoney(beyond).taxTotal();
        var beyondStated = beyondTax.add(new BigDecimal("0.02"));
        stamped(beyond, MXN, beyondStated);

        assertThat(withinStated.subtract(withinTax))
                .as("the fixture's first difference is exactly one hundredth, the tolerance of a two-decimal "
                        + "currency")
                .isEqualByComparingTo("0.01");
        assertThat(beyondStated.subtract(beyondTax))
                .as("the fixture's second difference is larger than the tolerance, so exact equality and the "
                        + "minor-unit comparison answer differently")
                .isEqualByComparingTo("0.02");

        mockMvc.perform(get(BASE_URL, company)
                        .param("from", "2026-12-01")
                        .param("to", "2026-12-07")
                        .with(caller(new String[] {"lc-sales"}, "company_id", company.toString())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.buckets", hasSize(1)))
                .andExpect(jsonPath("$.buckets[0].currency").value(MXN))
                .andExpect(jsonPath("$.buckets[0].stampedCount").value(2))
                .andExpect(jsonPath("$.buckets[0].matchedCount").value(1))
                .andExpect(jsonPath("$.buckets[0].mismatchedCount").value(1))
                .andExpect(jsonPath("$.buckets[0].stampedTotal")
                        .value(withinStated.add(beyondStated).doubleValue()))
                .andExpect(jsonPath("$.buckets[0].neverStampedSalesCount").value(0))
                .andExpect(jsonPath("$.buckets[0].cancelledDocumentCount").value(0));
    }

    @Test
    @DisplayName("S3: a difference strictly inside one minor unit is matched, so the comparison is the bound and "
            + "not the exact tolerance value")
    void aDifferenceStrictlyInsideTheToleranceIsMatched() throws Exception {
        var store = openBook("TOLERANCE-INSIDE");
        var variant = variant("FDR TOLERANCE-INSIDE");

        var sale = completed(store, variant, "2026-12-02 10:00:00", MXN);
        var saleTax = saleMoney(sale).taxTotal();
        var stated = saleTax.add(new BigDecimal("0.005"));
        stamped(sale, MXN, stated);

        assertThat(stated.subtract(saleTax))
                .as("half a hundredth: inside the two-decimal currency's tolerance and different from it, so a "
                        + "comparison written as equality against the tolerance value answers mismatched here")
                .isEqualByComparingTo("0.005");

        mockMvc.perform(get(BASE_URL, company)
                        .param("from", "2026-12-01")
                        .param("to", "2026-12-07")
                        .with(caller(new String[] {"lc-sales"}, "company_id", company.toString())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.buckets", hasSize(1)))
                .andExpect(jsonPath("$.buckets[0].currency").value(MXN))
                .andExpect(jsonPath("$.buckets[0].stampedCount").value(1))
                .andExpect(jsonPath("$.buckets[0].matchedCount").value(1))
                .andExpect(jsonPath("$.buckets[0].mismatchedCount").value(0))
                .andExpect(jsonPath("$.buckets[0].stampedTotal").value(stated.doubleValue()));
    }

    // ──────────────────────────────────────
    // S3 — a cancelled invoice is excluded and counted once
    // ──────────────────────────────────────

    @Test
    @DisplayName("S3/L5b: a CANCELLATION_PENDING row excludes its stamped original and is counted, because the rule "
            + "is the pointer and not the status")
    void aPendingCancellationExcludesAndCountsItsOriginal() throws Exception {
        var store = openBook("PENDING-CANCEL");
        var variant = variant("FDR PENDING-CANCEL");

        var sale = completed(store, variant, "2026-12-02 10:00:00", MXN);
        var money = saleMoney(sale);
        var original = stamped(sale, MXN, money.taxTotal());
        insertDocument(
                sale,
                "CANCELLATION_PENDING",
                MXN,
                money.subtotal(),
                money.discountTotal(),
                money.taxTotal(),
                null,
                null,
                original,
                CANCELLATION_MOTIVE);

        mockMvc.perform(get(BASE_URL, company)
                        .param("from", "2026-12-01")
                        .param("to", "2026-12-07")
                        .with(caller(new String[] {"lc-sales"}, "company_id", company.toString())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.buckets", hasSize(1)))
                .andExpect(jsonPath("$.buckets[0].currency").value(MXN))
                .andExpect(jsonPath("$.buckets[0].stampedCount").value(0))
                .andExpect(jsonPath("$.buckets[0].stampedTotal").value(0.0))
                .andExpect(jsonPath("$.buckets[0].neverStampedSalesCount").value(0))
                .andExpect(jsonPath("$.buckets[0].cancelledDocumentCount").value(1));
    }

    @Test
    @DisplayName("S2: a currency that appears only in the cancelled population still gets its own bucket")
    void aCurrencyOnlyInTheCancelledPopulationStillGetsABucket() throws Exception {
        var store = openBook("CANCELLED-ONLY");
        var variant = variant("FDR CANCELLED-ONLY");

        var sale = completed(store, variant, "2026-12-02 10:00:00", MXN);
        var document = stamped(sale, MXN, saleMoney(sale).taxTotal());
        cancel(document, sale, MXN);

        mockMvc.perform(get(BASE_URL, company)
                        .param("from", "2026-12-01")
                        .param("to", "2026-12-07")
                        .with(caller(new String[] {"lc-sales"}, "company_id", company.toString())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.buckets", hasSize(1)))
                .andExpect(jsonPath("$.buckets[0].currency").value(MXN))
                .andExpect(jsonPath("$.buckets[0].stampedCount").value(0))
                .andExpect(jsonPath("$.buckets[0].stampedTotal").value(0.0))
                .andExpect(jsonPath("$.buckets[0].neverStampedSalesCount").value(0))
                .andExpect(jsonPath("$.buckets[0].cancelledDocumentCount").value(1));
    }

    // ──────────────────────────────────────
    // S3 — never stamped is a population of its own
    // ──────────────────────────────────────

    @Test
    @DisplayName("S3: a never-stamped sale contributes to no stamped figure, and zero is not every sale")
    void neverStampedIsNotTheSameAsEverySaleStamped() throws Exception {
        var store = openBook("NEVER");
        var variant = variant("FDR NEVER");

        var stampedSale = completed(store, variant, "2026-12-02 10:00:00", MXN);
        var stampedTax = saleMoney(stampedSale).taxTotal();
        stamped(stampedSale, MXN, stampedTax);
        completed(store, variant, "2026-12-03 10:00:00", MXN);

        // The stamped day alone: one stamped document, nothing never stamped.
        mockMvc.perform(get(BASE_URL, company)
                        .param("from", "2026-12-02")
                        .param("to", "2026-12-02")
                        .with(caller(new String[] {"lc-sales"}, "company_id", company.toString())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.buckets", hasSize(1)))
                .andExpect(jsonPath("$.buckets[0].stampedCount").value(1))
                .andExpect(jsonPath("$.buckets[0].stampedTotal").value(stampedTax.doubleValue()))
                .andExpect(jsonPath("$.buckets[0].neverStampedSalesCount").value(0));

        // The unstamped day alone: every sale never stamped, and no stamped figure at all.
        mockMvc.perform(get(BASE_URL, company)
                        .param("from", "2026-12-03")
                        .param("to", "2026-12-03")
                        .with(caller(new String[] {"lc-sales"}, "company_id", company.toString())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.buckets", hasSize(1)))
                .andExpect(jsonPath("$.buckets[0].stampedCount").value(0))
                .andExpect(jsonPath("$.buckets[0].matchedCount").value(0))
                .andExpect(jsonPath("$.buckets[0].mismatchedCount").value(0))
                .andExpect(jsonPath("$.buckets[0].stampedTotal").value(0.0))
                .andExpect(jsonPath("$.buckets[0].neverStampedSalesCount").value(1))
                .andExpect(jsonPath("$.buckets[0].cancelledDocumentCount").value(0));

        // Both days: the two populations are stated beside each other and never folded into one figure.
        mockMvc.perform(get(BASE_URL, company)
                        .param("from", "2026-12-01")
                        .param("to", "2026-12-07")
                        .with(caller(new String[] {"lc-sales"}, "company_id", company.toString())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.buckets", hasSize(1)))
                .andExpect(jsonPath("$.buckets[0].stampedCount").value(1))
                .andExpect(jsonPath("$.buckets[0].stampedTotal").value(stampedTax.doubleValue()))
                .andExpect(jsonPath("$.buckets[0].neverStampedSalesCount").value(1));
    }

    // ──────────────────────────────────────
    // S3 — the range: empty and inverted
    // ──────────────────────────────────────

    @Test
    @DisplayName("S3: an empty range is a 200 with no bucket")
    void anEmptyRangeIsA200WithNoBucket() throws Exception {
        var store = openBook("EMPTY");
        var variant = variant("FDR EMPTY");
        var sale = completed(store, variant, "2026-11-02 10:00:00", MXN);
        stamped(sale, MXN, saleMoney(sale).taxTotal());

        mockMvc.perform(get(BASE_URL, company)
                        .param("from", "2026-12-01")
                        .param("to", "2026-12-07")
                        .with(caller(new String[] {"lc-sales"}, "company_id", company.toString())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.companyId").value(company.toString()))
                .andExpect(jsonPath("$.from").value("2026-12-01"))
                .andExpect(jsonPath("$.to").value("2026-12-07"))
                .andExpect(jsonPath("$.buckets", hasSize(0)));
    }

    @Test
    @DisplayName("S3: an inverted range is refused naming both values")
    void anInvertedRangeIsRefusedNamingBothValues() throws Exception {
        var store = openBook("INVERTED");
        var variant = variant("FDR INVERTED");
        var sale = completed(store, variant, "2026-12-02 10:00:00", MXN);
        stamped(sale, MXN, saleMoney(sale).taxTotal());

        mockMvc.perform(get(BASE_URL, company)
                        .param("from", "2026-12-07")
                        .param("to", "2026-12-01")
                        .with(caller(new String[] {"lc-sales"}, "company_id", company.toString())))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", containsString("2026-12-07")))
                .andExpect(jsonPath("$.message", containsString("2026-12-01")));
    }

    // ──────────────────────────────────────
    // S3 — the tenant guard, and the other tenant's invisibility
    // ──────────────────────────────────────

    @Test
    @DisplayName("S3: another tenant's stamped documents appear nowhere and its caller gets 403")
    void anotherTenantsStampedDocumentsAppearNowhereAndItsCallerIsRefused() throws Exception {
        var mineStore = openBook("TENANT-MINE");
        var mineCompany = company;
        var mineVariant = variant("FDR TENANT-MINE");
        var mineSale = completed(mineStore, mineVariant, "2026-12-02 10:00:00", MXN);
        var mineTax = saleMoney(mineSale).taxTotal();
        stamped(mineSale, MXN, mineTax);

        var theirsStore = openBook("TENANT-THEIRS");
        var theirsCompany = company;
        var theirsVariant = variant("FDR TENANT-THEIRS");
        var theirsSale = completed(theirsStore, theirsVariant, "2026-12-03 10:00:00", MXN, "2000", "100");
        var theirsTax = saleMoney(theirsSale).taxTotal();
        stamped(theirsSale, MXN, theirsTax);
        assertThat(theirsTax)
                .as("the two tenants' money is different so a fold of both is visible in the answer")
                .isNotEqualByComparingTo(mineTax);

        TenantFixtures.stateTenantWithinTheOpenTransaction(mineCompany, jdbc);
        company = mineCompany;

        // This company's own answer: only its document, and never the other tenant's money.
        mockMvc.perform(get(BASE_URL, mineCompany)
                        .param("from", "2026-12-01")
                        .param("to", "2026-12-07")
                        .with(caller(new String[] {"lc-sales"}, "company_id", mineCompany.toString())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.companyId").value(mineCompany.toString()))
                .andExpect(jsonPath("$.buckets", hasSize(1)))
                .andExpect(jsonPath("$.buckets[0].currency").value(MXN))
                .andExpect(jsonPath("$.buckets[0].stampedCount").value(1))
                .andExpect(jsonPath("$.buckets[0].matchedCount").value(1))
                .andExpect(jsonPath("$.buckets[0].stampedTotal").value(mineTax.doubleValue()))
                .andExpect(jsonPath("$.buckets[0].neverStampedSalesCount").value(0))
                .andExpect(jsonPath("$.buckets[0].cancelledDocumentCount").value(0));

        // A caller of another company on this path is a refusal, never a wider scope.
        mockMvc.perform(get(BASE_URL, mineCompany)
                        .param("from", "2026-12-01")
                        .param("to", "2026-12-07")
                        .with(caller(new String[] {"lc-sales"}, "company_id", theirsCompany.toString())))
                .andExpect(status().isForbidden());
    }

    // ──────────────────────────────────────
    // the report's own boundary: the annotation, measured
    // ──────────────────────────────────────

    /**
     * The service's own transaction is what puts the row-level security in force — and this is the only case that
     * can observe it.
     *
     * <p><b>Why it has to run outside the test's transaction.</b> Every other case is {@code @Transactional} and
     * states its tenant with {@link TenantFixtures#stateTenantWithinTheOpenTransaction}, and the service's
     * {@code PROPAGATION_REQUIRED} joins that transaction: delete {@code @Transactional(readOnly = true)} from the
     * service's public method and every other case still runs on the connection the fixture already scoped, so
     * all of them stay green — measured by mutation, which is why this case exists. Here there is no ambient
     * transaction ({@code @Transactional(propagation = NOT_SUPPORTED)}), nothing states a session setting by hand,
     * and the only thing carrying the tenant is the thread-local the application's own {@code TenantScopeFilter}
     * sets per request. The rows are committed, so a fresh connection is the only way to see them: the read is
     * non-empty <b>iff</b> {@code TenantScopeJpaTransactionManager#doBegin} called {@code set_tenant_scope} on the
     * transaction's own connection. Without the annotation the pooled connection carries no scope, the policies
     * filter every row, and the report comes back empty and looks like a period that charged nothing.</p>
     *
     * <p><b>Both directions.</b> With the scope set the bucket list is the tenant's; with it cleared the same read
     * is an empty bucket list. The negative is the half that makes the positive mean something, and it is asserted
     * in a {@code finally} so a failing positive never leaves the scope behind on the thread.</p>
     *
     * <p><b>Why a committed fixture is the price.</b> An uncommitted row is invisible to another transaction, so a
     * case that asserts the boundary cannot also rely on the rollback the rest of the class uses. The tenant is
     * committed through {@link TenantFixtures#inTenant} — the same entry point and the same scope-first order the
     * fixtures already teach — and removed by {@link #deleteTheTenantThisCaseCommitted()} through the container's
     * login, because {@code status_transition} is append-only, {@code fiscal_document} refuses DELETE and
     * {@code sales_orders} is armed.</p>
     */
    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    @DisplayName("S3: the method's own transaction is what puts the tenant scope in the session")
    void theAnnotationIsWhatPutsTheTenantScopeInTheSession() {
        var committed = commitASale("SCOPE");
        var tenant = committedCompany;

        // Only the holder the request filter states. No `set_tenant_scope`, no fixture-stated session, no ambient
        // transaction: whatever makes these rows visible has to be the service's own boundary.
        TenantScope.set(tenant, null);
        try {
            var response = reconciliation.reconcile(tenant, DEC_FIRST, DEC_SEVENTH);

            assertThat(response.buckets())
                    .as("a report read with no scope comes back empty and looks like a range that never stamped "
                            + "anything (ADR-0008 decision 9), so a non-empty answer is the proof that doBegin "
                            + "installed the tenant")
                    .hasSize(1);
            var bucket = response.buckets().get(0);
            assertThat(bucket.currency()).isEqualTo(MXN);
            assertThat(bucket.stampedCount()).isEqualTo(1);
            assertThat(bucket.matchedCount()).isEqualTo(1);
            assertThat(bucket.mismatchedCount()).isZero();
            assertThat(bucket.stampedTotal()).isEqualByComparingTo(committed.taxTransferred());
            assertThat(bucket.neverStampedSalesCount()).isZero();
            assertThat(bucket.cancelledDocumentCount()).isZero();
        } finally {
            TenantScope.clear();
            var withoutTheScope = reconciliation.reconcile(tenant, DEC_FIRST, DEC_SEVENTH);
            assertThat(withoutTheScope.buckets())
                    .as("and with no scope stated anywhere, the same report is empty: the two halves are the proof")
                    .isEmpty();
        }
    }

    // ──────────────────────────────────────
    // fixtures: the caller
    // ──────────────────────────────────────

    /** A caller with the given roles and claim pairs, as a real JWT in the security context. */
    private RequestPostProcessor caller(String[] roles, Object... claimPairs) {
        var token = Jwt.withTokenValue("fiscal-reconciliation-http-token")
                .header("alg", "RS256")
                .subject("suite:fiscal-reconciliation");
        for (var index = 0; index < claimPairs.length; index += 2) {
            token = token.claim((String) claimPairs[index], claimPairs[index + 1]);
        }
        var authorities = Arrays.stream(roles)
                .map(role -> new SimpleGrantedAuthority("ROLE_" + role))
                .toArray(SimpleGrantedAuthority[]::new);
        return jwt().jwt(token.build()).authorities(authorities);
    }

    // ──────────────────────────────────────
    // fixtures: the tenant, its store and its catalog
    // ──────────────────────────────────────

    /** A company with its book, its store tree and one store. */
    private UUID openBook(String tag) {
        company = UUID.randomUUID();
        TenantFixtures.stateTenantWithinTheOpenTransaction(company, jdbc);
        jdbc.update(
                "INSERT INTO companies (id, company_key, company_name, rfc, currency) VALUES (?, ?, ?, ?, ?)",
                company,
                "FDR-" + tag + "-" + company.toString().substring(0, 8),
                "FDR Company " + tag,
                "FDR" + company.toString().replace("-", "").substring(0, 10).toUpperCase(),
                MXN);
        starterCatalog.applyTo(company);
        seedHierarchy();
        return newStore(tag);
    }

    /** What the committed fixture returns: the tax its stamped document states, read back from the schema. */
    private record CommittedSale(BigDecimal taxTransferred) {}

    /**
     * Writes one whole tenant with a completed taxable sale and its matching stamped document, and <b>commits
     * it</b>, for the one case that must read it from its own transaction.
     *
     * <p>The commit is the point and not a convenience: an uncommitted row is invisible to any other transaction,
     * so a case asserting that the service's boundary installs the scope cannot share the class's rollback. The
     * write goes through {@link TenantFixtures#inTenant}, which opens the {@code REQUIRES_NEW} boundary the
     * fixtures already teach and states the scope <b>before</b> it, so every statement here meets the policies
     * with the tenant it names. The document is written the way the application writes it — created in
     * {@code PENDING} with its history row, its line with its own {@code SALES_ORDER_ITEM} creation row, then
     * moved to {@code COMPLETED} — because {@code V68}'s deferred trigger refuses a commit that left either row
     * out, and its stamped document states the same money because {@code V109}'s deferred trigger refuses any
     * difference beyond one minor unit. What it creates is removed again by
     * {@link #deleteTheTenantThisCaseCommitted()}.</p>
     */
    private CommittedSale commitASale(String tag) {
        var tenant = UUID.randomUUID();
        committedCompany = tenant;
        company = tenant;
        return TenantFixtures.inTenant(tenant, () -> {
            jdbc.update(
                    "INSERT INTO companies (id, company_key, company_name, rfc, currency) VALUES (?, ?, ?, ?, ?)",
                    tenant,
                    "FDR-" + tag + "-" + tenant.toString().substring(0, 8),
                    "FDR Company " + tag,
                    "FDR" + tenant.toString().replace("-", "").substring(0, 10).toUpperCase(),
                    MXN);
            starterCatalog.applyTo(tenant);
            seedHierarchy();
            var store = newStore(tag);
            var variant = variant("FDR " + tag);
            var order = completed(store, variant, "2026-12-02 10:00:00", MXN);
            var tax = saleMoney(order).taxTotal();
            stamped(order, MXN, tax);
            return new CommittedSale(tax);
        });
    }

    /** The country → region → zone chain a store's composite keys require, one row per level. */
    private void seedHierarchy() {
        jdbc.update("""
                INSERT INTO company_countries (id, company_id, country_id)
                SELECT gen_random_uuid(), ?, c.id FROM countries c WHERE c.country_code = 'MX'
                """, company);
        var companyCountry =
                jdbc.queryForObject("SELECT id FROM company_countries WHERE company_id = ?", UUID.class, company);
        var region = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO company_regions (id, company_id, company_country_id, region_code, region_name)
                VALUES (?, ?, ?, ?, 'FDR Region')
                """, region, company, companyCountry, region.toString().substring(0, 6));
        var zone = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO company_zones (id, company_id, company_region_id, zone_code, zone_name)
                VALUES (?, ?, ?, ?, 'FDR Zone')
                """, zone, company, region, zone.toString().substring(0, 6));
    }

    /** One store with the area → zone → location chain a movement's key is built from. */
    private UUID newStore(String tag) {
        var store = UUID.randomUUID();
        var companyZone = jdbc.queryForObject("SELECT id FROM company_zones WHERE company_id = ?", UUID.class, company);
        jdbc.update(
                "INSERT INTO company_stores (id, company_id, company_zone_id, store_name, enabled)"
                        + " VALUES (?, ?, ?, ?, true)",
                store,
                company,
                companyZone,
                "FDR Store " + tag);
        var area = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO store_areas (id, company_store_id, area_code, area_name, enabled)
                VALUES (?, ?, ?, 'FDR Area', true)
                """, area, store, area.toString().substring(0, 6));
        var zone = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO store_zones (id, store_area_id, company_store_id, zone_code, zone_name, enabled)
                VALUES (?, ?, ?, ?, 'FDR Store zone', true)
                """, zone, area, store, zone.toString().substring(0, 6));
        var location = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO store_locations (id, store_zone_id, company_store_id, location_code, location_name, enabled)
                VALUES (?, ?, ?, ?, 'FDR Location', true)
                """, location, zone, store, location.toString().substring(0, 6));
        return store;
    }

    /** One product and one variant of it, owned by the company every line of the case names. */
    private UUID variant(String name) {
        var product = UUID.randomUUID();
        var suffix = product.toString().substring(0, 8);
        jdbc.update(
                "INSERT INTO products (id, sku, name, company_id) VALUES (?, ?, ?, ?)",
                product,
                "FDR-" + suffix,
                name + " product",
                company);
        var measureUnit = jdbc.queryForObject("SELECT id FROM measure_units WHERE sat_code = 'H87'", UUID.class);
        var variant = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO product_variants (id, product_id, bar_code, variant_name, measure_unit_id, company_id)
                VALUES (?, ?, ?, ?, ?, ?)
                """, variant, product, "FDR-BC-" + suffix, name, measureUnit, company);
        return variant;
    }

    /**
     * The company's operating currency, which {@code sales_order_currency_from_company} polices on every document:
     * the USD document of the currency case is accepted only because its company traded in USD when it was written.
     */
    private void operateIn(String currency) {
        jdbc.update("UPDATE companies SET currency = ? WHERE id = ?", currency, company);
    }

    /** One currency of the platform catalog, so a document in it is a row the schema accepts. */
    private void addCurrency(String code) {
        jdbc.update(
                "INSERT INTO currency (code, minor_units, symbol, enabled) VALUES (?, 2, '$', true)"
                        + " ON CONFLICT (code) DO NOTHING",
                code);
    }

    // ──────────────────────────────────────
    // fixtures: the sale and its line
    // ──────────────────────────────────────

    /** The four money columns of a sale as the schema holds them. */
    private record SaleMoney(BigDecimal subtotal, BigDecimal discountTotal, BigDecimal taxTotal) {}

    private SaleMoney saleMoney(UUID orderId) {
        return jdbc.queryForObject(
                """
                SELECT subtotal, discount_total, tax_total
                  FROM sales_orders
                 WHERE id = ? AND company_id = ?
                """,
                (result, index) -> new SaleMoney(
                        result.getBigDecimal("subtotal"),
                        result.getBigDecimal("discount_total"),
                        result.getBigDecimal("tax_total")),
                orderId,
                company);
    }

    /**
     * One completed sale with one taxable line: the document in {@code PENDING} with its creation history row,
     * the line at the suite's ordinary code and rate, the parts recomputed from the lines, and the transition to
     * {@code COMPLETED}.
     */
    private UUID completed(UUID storeId, UUID variantId, String orderDate, String currency) {
        return completed(storeId, variantId, orderDate, currency, "100", "10");
    }

    /** The same sale with its own line money, for the case whose two tenants must not state the same figure. */
    private UUID completed(
            UUID storeId, UUID variantId, String orderDate, String currency, String listPrice, String discount) {
        var order = document(storeId, orderDate, currency);
        line(order, variantId, "1", listPrice, discount, orderDate);
        recompute(order);
        transition(order, "PENDING", "COMPLETED", orderDate);
        return order;
    }

    /**
     * One document in {@code PENDING} with its creation history row and its four parts at zero, which is the one
     * shape {@code ck_order_total} accepts before any line exists.
     */
    private UUID document(UUID storeId, String orderDate, String currency) {
        var id = UUID.randomUUID();
        var number = "FDR-" + String.format("%06d", SEQ.incrementAndGet());
        jdbc.update("""
                INSERT INTO sales_orders
                    (id, order_number, customer_id, company_store_id, order_date, status, company_id, doc_type,
                     seq_period, seq_value, doc_number, currency, subtotal, discount_total, tax_total,
                     rounding_adjustment, total_amount, enabled)
                VALUES (?, ?, ?, ?, ?::timestamp, 'PENDING', ?, 'SALES_ORDER', '202612', ?, ?, ?::char(3),
                        0, 0, 0, 0, 0, true)
                """, id, number, customer(), storeId, orderDate, company, SEQ.incrementAndGet(), number, currency);
        recordCreation(id, "PENDING", orderDate);
        return id;
    }

    /** The document's parts from its own enabled lines, which is the writer's aggregate and not a fixture number. */
    private void recompute(UUID orderId) {
        jdbc.update("""
                UPDATE sales_orders o
                   SET subtotal = agg.subtotal,
                       discount_total = agg.discount_total,
                       tax_total = agg.tax_total,
                       rounding_adjustment = 0,
                       total_amount = agg.subtotal - agg.discount_total + agg.tax_total
                  FROM (SELECT coalesce(sum(i.subtotal), 0) AS subtotal,
                               coalesce(sum(i.discount_applied), 0) AS discount_total,
                               coalesce(sum(i.tax_amount), 0) AS tax_total
                          FROM sales_order_items i
                         WHERE i.sales_order_id = ? AND i.enabled) agg
                 WHERE o.id = ? AND o.company_id = ?
                """, orderId, orderId, company);
    }

    /**
     * One line at the suite's ordinary code and rate, with its own {@code SALES_ORDER_ITEM} creation row:
     * {@code subtotal}, {@code tax_amount} and {@code final_price} are written by {@code V81} and {@code V90},
     * which is the whole point of reading them back.
     */
    private UUID line(UUID orderId, UUID variantId, String quantity, String listPrice, String discount, String at) {
        var id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO sales_order_items
                    (id, sales_order_id, product_variant_id, quantity, list_price, discount_applied, tax_rate,
                     tax_code, status, product_name_snapshot, variant_name_snapshot, promotion_id, created_at,
                     updated_at)
                VALUES (?, ?, ?, ?::numeric, ?::numeric, ?::numeric, ?::numeric, ?, 'PENDING', 'FDR product',
                        'FDR variant', null, ?::timestamp, ?::timestamp)
                """, id, orderId, variantId, quantity, listPrice, discount, IVA_SIXTEENTH, IVA, at, at);
        recordItemCreation(id, "PENDING", at);
        return id;
    }

    // ──────────────────────────────────────
    // fixtures: the fiscal document, its cancellation and its draft attempt
    // ──────────────────────────────────────

    /**
     * One {@code STAMPED} document for the sale, stating {@code taxTransferred} as its transferred tax and the
     * sale's own subtotal and discount, at the currency the case names.
     */
    private UUID stamped(UUID orderId, String currency, BigDecimal taxTransferred) {
        var sale = saleMoney(orderId);
        return insertDocument(
                orderId,
                "STAMPED",
                currency,
                sale.subtotal(),
                sale.discountTotal(),
                taxTransferred,
                UUID.randomUUID(),
                "2026-12-02 11:00:00",
                null,
                null);
    }

    /** A {@code DRAFT} attempt for the sale: never money, whatever it states. */
    private UUID draftAttempt(UUID orderId, String currency, BigDecimal taxTransferred) {
        return insertDocument(
                orderId,
                "DRAFT",
                currency,
                new BigDecimal("100.0000"),
                new BigDecimal("0.0000"),
                taxTransferred,
                null,
                null,
                null,
                null);
    }

    /** The three money columns a cancellation row copies from the stamped document it names. */
    private record DocumentMoney(BigDecimal subtotal, BigDecimal discountTotal, BigDecimal taxTransferred) {}

    /**
     * The cancellation row of a stamped document, naming it in {@code cancels_fiscal_document_id} and copying its
     * money verbatim — the shape {@code FiscalDocument#cancellationRow} writes.
     */
    private void cancel(UUID originalDocumentId, UUID orderId, String currency) {
        var original = jdbc.queryForObject(
                """
                SELECT subtotal, discount_total, tax_transferred
                  FROM fiscal_document
                 WHERE id = ? AND company_id = ?
                """,
                (result, index) -> new DocumentMoney(
                        result.getBigDecimal("subtotal"),
                        result.getBigDecimal("discount_total"),
                        result.getBigDecimal("tax_transferred")),
                originalDocumentId,
                company);
        insertDocument(
                orderId,
                "CANCELLED",
                currency,
                original.subtotal(),
                original.discountTotal(),
                original.taxTransferred(),
                null,
                null,
                originalDocumentId,
                CANCELLATION_MOTIVE);
    }

    private UUID insertDocument(
            UUID orderId,
            String status,
            String currency,
            BigDecimal subtotal,
            BigDecimal discountTotal,
            BigDecimal taxTransferred,
            UUID uuidFiscal,
            String stampedAt,
            UUID cancelsDocumentId,
            String cancellationMotive) {
        var id = UUID.randomUUID();
        var totalAmount = subtotal.subtract(discountTotal).add(taxTransferred);
        jdbc.update(
                """
                INSERT INTO fiscal_document
                    (id, company_id, source_type, source_id, status, uuid_fiscal, stamped_at,
                     cancels_fiscal_document_id, cancellation_motive, issued_by,
                     receptor_rfc, receptor_name, receptor_regimen, receptor_zip_code, receptor_uso_cfdi,
                     emisor_rfc, emisor_name, emisor_regimen, lugar_expedicion,
                     currency, subtotal, discount_total, tax_transferred, tax_withheld, total_amount)
                VALUES (?, ?, 'SALES_ORDER', ?, ?, ?, ?::timestamptz,
                        ?, ?, 'suite:fiscal-reconciliation',
                        ?, 'FDR Receiver', '612', '44100', 'G03',
                        ?, 'FDR Issuer', '601', '06700',
                        ?::char(3), ?::numeric, ?::numeric, ?::numeric, 0, ?::numeric)
                """,
                id,
                company,
                orderId,
                status,
                uuidFiscal,
                stampedAt,
                cancelsDocumentId,
                cancellationMotive,
                RECEPTOR_RFC,
                EMISOR_RFC,
                currency,
                subtotal,
                discountTotal,
                taxTransferred,
                totalAmount);
        return id;
    }

    // ──────────────────────────────────────
    // fixtures: the book-keeping the schema requires
    // ──────────────────────────────────────

    private UUID customer() {
        var id = UUID.randomUUID();
        return TenantFixtures.insertCustomer(
                jdbc, company, id, "FDR Customer " + id.toString().substring(0, 8));
    }

    private void transition(UUID orderId, String from, String to, String occurredAt) {
        jdbc.queryForObject("""
                INSERT INTO status_transition
                    (company_id, document_type, document_id, from_status, to_status, actor, occurred_at)
                VALUES (?, 'SALES_ORDER', ?, ?, ?, 'suite:actor', ?::timestamptz)
                RETURNING id
                """, UUID.class, company, orderId, from, to, occurredAt);
        jdbc.update("UPDATE sales_orders SET status = ? WHERE id = ? AND company_id = ?", to, orderId, company);
    }

    private void recordCreation(UUID documentId, String status, String occurredAt) {
        jdbc.queryForObject("""
                INSERT INTO status_transition
                    (company_id, document_type, document_id, from_status, to_status, actor, occurred_at)
                VALUES (?, 'SALES_ORDER', ?, NULL, ?, 'suite:actor', ?::timestamptz)
                RETURNING id
                """, UUID.class, company, documentId, status, occurredAt);
    }

    /** The same creation row for a line, which is a document of its own family in {@code status_transition}. */
    private void recordItemCreation(UUID lineId, String status, String occurredAt) {
        jdbc.queryForObject("""
                INSERT INTO status_transition
                    (company_id, document_type, document_id, from_status, to_status, actor, occurred_at)
                VALUES (?, 'SALES_ORDER_ITEM', ?, NULL, ?, 'suite:actor', ?::timestamptz)
                RETURNING id
                """, UUID.class, company, lineId, status, occurredAt);
    }

    /**
     * Deletes everything {@link #commitASale} wrote, through the container's own login.
     *
     * <p>The same one-transaction {@code SET LOCAL session_replication_role = replica} that
     * {@code AbstractPostgresIntegrationTest#deleteSalePayments} documents: the setting dies at {@code COMMIT} on
     * a connection only this helper uses, so no sibling suite can observe a weaker rule. It also disables the
     * fiscal document's guard trigger, which refuses every {@code DELETE} on its row set by design.</p>
     */
    private static void deleteCommittedTenant(UUID companyId) {
        try (var connection = CLEANUP.getConnection()) {
            connection.setAutoCommit(false);
            try {
                try (var statement = connection.createStatement()) {
                    statement.execute("SET LOCAL session_replication_role = replica");
                }
                for (var sql : List.of(
                        "DELETE FROM account_entry_line WHERE company_id = ?",
                        "DELETE FROM account_entry WHERE company_id = ?",
                        "DELETE FROM posting_rule_line WHERE company_id = ?",
                        "DELETE FROM posting_rule WHERE company_id = ?",
                        "DELETE FROM account WHERE company_id = ?",
                        "DELETE FROM status_transition WHERE company_id = ?",
                        "DELETE FROM fiscal_document WHERE company_id = ?",
                        "DELETE FROM sales_order_items WHERE sales_order_id IN (SELECT id FROM sales_orders"
                                + " WHERE company_id = ?)",
                        "DELETE FROM sales_orders WHERE company_id = ?",
                        "DELETE FROM customers WHERE company_id = ?",
                        "DELETE FROM product_variants WHERE company_id = ?",
                        "DELETE FROM products WHERE company_id = ?",
                        "DELETE FROM store_locations WHERE company_store_id IN (SELECT id FROM company_stores"
                                + " WHERE company_id = ?)",
                        "DELETE FROM store_zones WHERE company_store_id IN (SELECT id FROM company_stores"
                                + " WHERE company_id = ?)",
                        "DELETE FROM store_areas WHERE company_store_id IN (SELECT id FROM company_stores"
                                + " WHERE company_id = ?)",
                        "DELETE FROM company_stores WHERE company_id = ?",
                        "DELETE FROM company_zones WHERE company_id = ?",
                        "DELETE FROM company_regions WHERE company_id = ?",
                        "DELETE FROM company_countries WHERE company_id = ?",
                        "DELETE FROM companies WHERE id = ?")) {
                    try (var prepared = connection.prepareStatement(sql)) {
                        prepared.setObject(1, companyId);
                        prepared.executeUpdate();
                    }
                }
                connection.commit();
            } catch (SQLException failed) {
                connection.rollback();
                throw new IllegalStateException("could not delete the committed tenant " + companyId, failed);
            } finally {
                connection.setAutoCommit(true);
            }
        } catch (SQLException failed) {
            throw new IllegalStateException(
                    "could not reach the container to delete the committed tenant " + companyId, failed);
        }
    }
}
