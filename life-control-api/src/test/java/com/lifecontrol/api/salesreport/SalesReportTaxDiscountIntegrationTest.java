package com.lifecontrol.api.salesreport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.lifecontrol.api.accounting.catalog.StarterAccountingCatalogApplier;
import com.lifecontrol.api.common.tenant.TenantScope;
import com.lifecontrol.api.salesreport.dto.SalesDiscountBucketResponse;
import com.lifecontrol.api.salesreport.dto.SalesTaxBucketResponse;
import com.lifecontrol.api.salesreport.dto.SalesTaxDiscountResponse;
import com.lifecontrol.api.salesreport.dto.SalesTaxTotalsResponse;
import com.lifecontrol.api.salesreport.exception.InvalidSalesReportRangeException;
import com.lifecontrol.api.salesreport.service.SalesReportService;
import com.lifecontrol.api.support.AbstractPostgresIntegrationTest;
import com.lifecontrol.api.support.TenantFixtures;
import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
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
 * Verification of the read-only tax and discount sales report of
 * {@code odd/tasks/sales-report-tax-discount.md} — {@code S1} and {@code S2} — against real PostgreSQL, with the
 * migrations this API ships.
 *
 * <p><b>Why a database, and why not a mock.</b> Not a single figure this report prints is arithmetic this class
 * could restate. A line's money is derived by the schema — {@code subtotal} by {@code V81}'s trigger,
 * {@code tax_amount} and {@code final_price} by {@code V90}'s one function — and held by {@code ck_item_subtotal},
 * {@code ck_item_tax} and {@code ck_item_total}, so a fixture that stated those numbers by hand would prove
 * nothing about what the tree produces. The taxable base is defined by {@code ck_item_tax}'s own expression,
 * {@code round((subtotal - discount_applied) * tax_rate, 4)}: the discount is inside the base, and only the schema
 * can say so. And the cancelled remainder is a property of a writer that changes one column — cancelling a line
 * writes {@code status} and nothing else ({@code SalesOrderService.java:1365}), so the row keeps its derived money
 * and stays inside its document's {@code tax_total}. Every case below therefore reads the numbers back through
 * {@code jdbc} and compares them with the report, never with a figure this class computed.</p>
 *
 * <p><b>What each case observes.</b> {@code S2} by {@link #twoTaxCodesAndTwoRatesAreTwoSeparateBuckets()} (the
 * code and the rate are both the bucket's identity), by
 * {@link #theMoneyIsTheDerivedOneAndTheBaseIsNetOfTheDiscount()} (base, tax and total are the schema's),
 * by {@link #aCancelledLineIsOutOfTheMoneyAndStatedBesideIt()} and by
 * {@link #aCancelledDiscountIsOutOfTheDiscountAndStatedBesideIt()} (the cancelled remainder, tax and discount
 * alike), and by {@link #theDiscountIsSplitBetweenThePromotionAndTheRest()} (the discount halves); {@code S1} by
 * {@link #twoCurrenciesAreTwoBucketSetsAndTwoTotals()}, by
 * {@link #aDocumentThatIsNotCompletedContributesNothing()}, by
 * {@link #aSoftDeletedLineContributesNothing()}, by {@link #theThreeGrainsAgreeWithTheDocuments()}, by
 * {@link #anEmptyRangeStatesNoBucket()}, by {@link #anInvertedRangeIsRefusedNamingBothValues()}, by
 * {@link #anotherTenantsTaxAppearsNowhere()} and by
 * {@link #theEndpointAnswersTheWireContractForTheSalesRoleAndRefusesAnyOtherCaller()} (the path, its gate and its
 * JSON).</p>
 *
 * <p><b>The scope is stated by hand, and the read joins the open transaction.</b> The pool logs in as
 * {@code lifecontrol_app}, so every statement meets ADR-0005's policies; the suite is {@code @Transactional} and
 * each case states its tenant with {@link TenantFixtures#stateTenantWithinTheOpenTransaction}, which is what lets
 * the service's own {@code @Transactional(readOnly = true)} join the connection whose session carries the scope.
 * {@code sales_order_items} participates through its parent: it carries no {@code company_id} and has no policy of
 * its own ({@code V68:33}), so the tenant of a line is the tenant of its order.</p>
 *
 * <p><b>And one case that observes the annotation itself, not a clause.</b> Every case above runs inside the
 * test's transaction with the scope stated by hand, so all of them would stay green if
 * {@code @Transactional(readOnly = true)} were deleted from {@link SalesReportService#taxAndDiscount} — measured
 * by mutation. {@link #theAnnotationIsWhatPutsTheTenantScopeInTheSession()} runs with
 * {@code @Transactional(propagation = NOT_SUPPORTED)} and a <b>committed</b> tenant, so the rows are visible
 * <b>iff</b> {@code TenantScopeJpaTransactionManager#doBegin} installed the scope on the service's own
 * transaction. Both directions are asserted: the same read with the scope set is non-empty, and with the scope
 * cleared it is three empty lists — a positive without the negative proves nothing.</p>
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@DisplayName("Sales report — tax and discount (S1–S2)")
class SalesReportTaxDiscountIntegrationTest extends AbstractPostgresIntegrationTest {

    private static final String BASE_URL = "/api/companies/{companyId}/sales-reports/tax-discount";

    /** The currency the fixture companies trade in unless a case states otherwise. */
    private static final String MXN = "MXN";

    /** The second currency of the one case that proves two currencies are never added together. */
    private static final String USD = "USD";

    /** The first and last business day of the range every case works in unless it says otherwise. */
    private static final LocalDate DEC_FIRST = LocalDate.of(2026, 12, 1);

    private static final LocalDate DEC_SEVENTH = LocalDate.of(2026, 12, 7);

    /** The code and the rate the ordinary line of every case carries, as the fraction the column holds. */
    private static final String IVA = "IVA";

    private static final String IVA_SIXTEENTH = "0.160000";

    /** The reduced rate of the case that proves the rate is part of the bucket's identity. */
    private static final String IVA_EIGHTH = "0.080000";

    /** One of {@code TaxCodeService.ZERO_RATE_CODES}, whose charge is zero by definition. */
    private static final String EXEMPT = "TASA_0";

    private static final String ZERO_RATE = "0.000000";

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
    private SalesReportService reports;

    @Autowired
    private StarterAccountingCatalogApplier starterCatalog;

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
        var identity = Jwt.withTokenValue("sales-tax-discount-token")
                .header("alg", "none")
                .subject("suite:sales-tax-discount")
                .claim("preferred_username", "suite:sales-tax-discount")
                .claim("company_id", List.of(UUID.randomUUID().toString()))
                .build();
        SecurityContextHolder.getContext()
                .setAuthentication(
                        new JwtAuthenticationToken(identity, List.of(new SimpleGrantedAuthority("ROLE_lc-admin"))));
    }

    /**
     * Removes the tenant the one committing case wrote, so nothing it created outlives it into the suites that
     * share this container. A no-op for the twelve cases whose fixtures are rolled back.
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
    // S2 — the bucket's identity, and the money it carries
    // ──────────────────────────────────────

    @Test
    @DisplayName("S2: two tax codes are two buckets, and the same code at two rates is two more")
    void twoTaxCodesAndTwoRatesAreTwoSeparateBuckets() {
        var store = openBook("S2a");
        var variant = variant("SRT S2a");
        var order = document(store, "2026-12-02 10:00:00", MXN);
        var sixteenth = line(order, variant, "1", "100", "0", IVA, IVA_SIXTEENTH, "2026-12-02 10:00:00");
        var eighth = line(order, variant, "1", "100", "0", IVA, IVA_EIGHTH, "2026-12-02 10:00:00");
        var exempt = line(order, variant, "1", "100", "0", EXEMPT, ZERO_RATE, "2026-12-02 10:00:00");
        close(order, "2026-12-02 10:00:00");

        var report = reports.taxAndDiscount(company, DEC_FIRST, DEC_SEVENTH);

        assertThat(report.taxBuckets())
                .as("three lines, three identities: the code and the rate are both part of the key")
                .hasSize(3)
                .extracting(
                        SalesTaxBucketResponse::taxCode,
                        candidate -> candidate.taxRate().stripTrailingZeros().toPlainString())
                .containsExactly(tuple(IVA, "0.08"), tuple(IVA, "0.16"), tuple(EXEMPT, "0"));

        var sixteenthBucket = bucket(report, MXN, store, IVA, IVA_SIXTEENTH);
        assertThat(sixteenthBucket.lineCount()).isEqualTo(1);
        assertThat(sixteenthBucket.taxAmount())
                .as("the tax of the line charged at that rate, derived by V90 and read back")
                .isEqualByComparingTo(derived(sixteenth).taxAmount());

        var eighthBucket = bucket(report, MXN, store, IVA, IVA_EIGHTH);
        assertThat(eighthBucket.taxAmount())
                .as("the same code at half the rate is a different answer")
                .isEqualByComparingTo(derived(eighth).taxAmount())
                .isNotEqualByComparingTo(sixteenthBucket.taxAmount());

        var exemptBucket = bucket(report, MXN, store, EXEMPT, ZERO_RATE);
        assertThat(exemptBucket.taxAmount())
                .as("a zero charge is a bucket and not an absence")
                .isEqualByComparingTo(derived(exempt).taxAmount())
                .isEqualByComparingTo(BigDecimal.ZERO);

        assertThat(total(report, MXN).lineCount())
                .as("three lines of one order")
                .isEqualTo(3);
        assertThat(total(report, MXN).orderCount())
                .as("one document, whatever it carries")
                .isEqualTo(1);
    }

    @Test
    @DisplayName("S2: the money is the derived one, and the base is the subtotal net of the discount")
    void theMoneyIsTheDerivedOneAndTheBaseIsNetOfTheDiscount() {
        var store = openBook("S2b");
        var variant = variant("SRT S2b");
        var order = document(store, "2026-12-02 10:00:00", MXN);
        var sold = line(order, variant, "2", "50", "12", IVA, IVA_SIXTEENTH, "2026-12-02 10:00:00");
        close(order, "2026-12-02 10:00:00");

        var lineMoney = derived(sold);
        assertThat(lineMoney.discountApplied())
                .as("the fixture states a discount, so the base and the subtotal cannot coincide")
                .isNotEqualByComparingTo(BigDecimal.ZERO);

        var report = reports.taxAndDiscount(company, DEC_FIRST, DEC_SEVENTH);
        var bucket = bucket(report, MXN, store, IVA, IVA_SIXTEENTH);

        assertThat(bucket.base())
                .as("the money the rate was applied to: subtotal minus discount, never the subtotal")
                .isEqualByComparingTo(lineMoney.subtotal().subtract(lineMoney.discountApplied()));
        assertThat(bucket.base())
                .as("and that is a different figure from the line's subtotal")
                .isNotEqualByComparingTo(lineMoney.subtotal());
        assertThat(bucket.taxAmount())
                .as("the tax is V90's derived tax_amount, never a recomputation")
                .isEqualByComparingTo(lineMoney.taxAmount());
        assertThat(bucket.totalAmount())
                .as("and the total is the line's final_price, which is base plus tax")
                .isEqualByComparingTo(lineMoney.finalPrice());
        assertThat(bucket.discountTotal())
                .as("the discount the line states")
                .isEqualByComparingTo(lineMoney.discountApplied());
        assertThat(bucket.totalAmount())
                .as("the derived total is the base plus the tax the report prints")
                .isEqualByComparingTo(bucket.base().add(bucket.taxAmount()));
    }

    @Test
    @DisplayName("S2: a cancelled line is out of the money, stated beside its bucket and its total")
    void aCancelledLineIsOutOfTheMoneyAndStatedBesideIt() {
        var store = openBook("S2c");
        var sold = variant("SRT S2c sold");
        var abandoned = variant("SRT S2c abandoned");
        var order = document(store, "2026-12-02 10:00:00", MXN);
        var soldLine = line(order, sold, "1", "100", "0", IVA, IVA_SIXTEENTH, "2026-12-02 10:00:00");
        var cancelledLine = line(order, abandoned, "1", "40", "0", IVA, IVA_SIXTEENTH, "2026-12-02 10:00:00");
        // The document states its parts from both lines, and only then is one of them cancelled: that is what the
        // writer does — the document is not recomputed on a cancellation — so its tax_total keeps the cancelled
        // line inside it.
        close(order, "2026-12-02 10:00:00");
        cancel(cancelledLine);
        var documentTax = documentTax(order);

        var report = reports.taxAndDiscount(company, DEC_FIRST, DEC_SEVENTH);
        var bucket = bucket(report, MXN, store, IVA, IVA_SIXTEENTH);
        var cancelledMoney = derived(cancelledLine);

        assertThat(bucket.lineCount()).as("the sold line only").isEqualTo(1);
        assertThat(bucket.base())
                .as("a cancelled line did not sell, so it contributes no base")
                .isEqualByComparingTo(
                        derived(soldLine).subtotal().subtract(derived(soldLine).discountApplied()));
        assertThat(bucket.taxAmount()).isEqualByComparingTo(derived(soldLine).taxAmount());
        assertThat(bucket.taxAmount())
                .as("and the report lands below the document that still includes it")
                .isLessThan(documentTax);

        assertThat(bucket.cancelledLines().lineCount()).isEqualTo(1);
        assertThat(bucket.cancelledLines().base())
                .as("the base it would have been charged on, stated positive and in its own bucket")
                .isEqualByComparingTo(cancelledMoney.subtotal().subtract(cancelledMoney.discountApplied()));
        assertThat(bucket.cancelledLines().taxAmount()).isEqualByComparingTo(cancelledMoney.taxAmount());
        assertThat(bucket.cancelledLines().totalAmount()).isEqualByComparingTo(cancelledMoney.finalPrice());

        var total = total(report, MXN);
        assertThat(total.taxAmount()).isEqualByComparingTo(derived(soldLine).taxAmount());
        assertThat(total.cancelledLines().lineCount()).isEqualTo(1);
        assertThat(total.cancelledLines().taxAmount()).isEqualByComparingTo(cancelledMoney.taxAmount());
        assertThat(bucket.taxAmount().add(bucket.cancelledLines().taxAmount()))
                .as("the sold tax plus the cancelled one is the document's own tax_total: the difference the "
                        + "field exists to name")
                .isEqualByComparingTo(documentTax);
        assertThat(total.taxAmount().add(total.cancelledLines().taxAmount()))
                .as("and the same holds for the total of the currency")
                .isEqualByComparingTo(documentTax);
    }

    @Test
    @DisplayName("S2: a cancelled discount is out of the sold discount and stated beside it, both grains")
    void aCancelledDiscountIsOutOfTheDiscountAndStatedBesideIt() {
        var store = openBook("S2e");
        var sold = variant("SRT S2e sold");
        var abandoned = variant("SRT S2e abandoned");
        var promotion = promotion("SRT S2e promotion");
        var order = document(store, "2026-12-02 10:00:00", MXN);
        var soldLine = line(order, sold, "1", "100", "10", IVA, IVA_SIXTEENTH, "2026-12-02 10:00:00", promotion);
        var cancelledLine = line(order, abandoned, "1", "40", "7", IVA, IVA_SIXTEENTH, "2026-12-02 10:00:00");
        // The document states its parts from both lines and only then is one cancelled, so its discount_total
        // keeps the cancelled line's discount inside it — what the writer does, and what has to be explained.
        close(order, "2026-12-02 10:00:00");
        cancel(cancelledLine);
        var cancelledMoney = derived(cancelledLine);

        var report = reports.taxAndDiscount(company, DEC_FIRST, DEC_SEVENTH);
        var discounts = discount(report, MXN, store);
        var bucket = bucket(report, MXN, store, IVA, IVA_SIXTEENTH);

        assertThat(discounts.discountTotal())
                .as("the cancelled line's discount is out of the sold one")
                .isEqualByComparingTo(derived(soldLine).discountApplied())
                .isNotEqualByComparingTo(derived(soldLine).discountApplied().add(cancelledMoney.discountApplied()));
        assertThat(discounts.cancelledLineCount()).isEqualTo(1);
        assertThat(discounts.cancelledDiscountTotal())
                .as("and stated beside it, as the schema holds it")
                .isEqualByComparingTo(cancelledMoney.discountApplied());
        assertThat(discounts.promotionLineCount())
                .as("a cancelled line is in neither half of the sold split")
                .isEqualTo(1);
        assertThat(discounts.otherLineCount()).isZero();

        assertThat(bucket.cancelledLines().discountTotal())
                .as("and the tax bucket's cancelled block states the same figure, in the same bucket")
                .isEqualByComparingTo(cancelledMoney.discountApplied());
        assertThat(bucket.discountTotal())
                .as("while its sold discount stays where it was")
                .isEqualByComparingTo(derived(soldLine).discountApplied());
        assertThat(total(report, MXN).cancelledLines().discountTotal())
                .isEqualByComparingTo(cancelledMoney.discountApplied());

        var documentsDiscount = documentDiscountOfTheRange(MXN);
        assertThat(discounts.discountTotal().add(discounts.cancelledDiscountTotal()))
                .as("the sold discount plus the cancelled one is the document's own discount_total")
                .isEqualByComparingTo(documentsDiscount);
        assertThat(discounts.discountTotal())
                .as("and the sold half alone does not, so the figure is the one that closes the gap")
                .isLessThan(documentsDiscount);
    }

    @Test
    @DisplayName("S2: a discount is split between what a promotion explains and what it does not")
    void theDiscountIsSplitBetweenThePromotionAndTheRest() {
        var store = openBook("S2d");
        var promoted = variant("SRT S2d promoted");
        var manual = variant("SRT S2d manual");
        var promotion = promotion("SRT S2d promotion");
        var order = document(store, "2026-12-02 10:00:00", MXN);
        var promotedLine =
                line(order, promoted, "1", "100", "10", IVA, IVA_SIXTEENTH, "2026-12-02 10:00:00", promotion);
        var manualLine = line(order, manual, "1", "100", "5", IVA, IVA_SIXTEENTH, "2026-12-02 10:00:00");
        close(order, "2026-12-02 10:00:00");

        var report = reports.taxAndDiscount(company, DEC_FIRST, DEC_SEVENTH);
        var bucket = bucket(report, MXN, store, IVA, IVA_SIXTEENTH);

        assertThat(bucket.promotionDiscountTotal())
                .as("the half a promotion explains")
                .isEqualByComparingTo(derived(promotedLine).discountApplied());
        assertThat(bucket.unexplainedDiscountTotal())
                .as("and the half it does not")
                .isEqualByComparingTo(derived(manualLine).discountApplied());
        assertThat(bucket.discountTotal())
                .as("the whole is stated beside its halves, and they add up")
                .isEqualByComparingTo(bucket.promotionDiscountTotal().add(bucket.unexplainedDiscountTotal()));

        var discounts = discount(report, MXN, store);
        assertThat(discounts.promotionDiscountTotal()).isEqualByComparingTo(bucket.promotionDiscountTotal());
        assertThat(discounts.unexplainedDiscountTotal()).isEqualByComparingTo(bucket.unexplainedDiscountTotal());
        assertThat(discounts.discountTotal()).isEqualByComparingTo(bucket.discountTotal());
        assertThat(discounts.promotionLineCount())
                .as("one deeply discounted sale and two shallow ones are not the same fact")
                .isEqualTo(1);
        assertThat(discounts.otherLineCount()).isEqualTo(1);
    }

    // ──────────────────────────────────────
    // S1 — the range, the state and the currencies
    // ──────────────────────────────────────

    @Test
    @DisplayName("S1: two currencies are two bucket sets and two totals, never one sum")
    void twoCurrenciesAreTwoBucketSetsAndTwoTotals() {
        var store = openBook("S1a");
        addCurrency(USD);
        var pesos = variant("SRT S1a pesos");
        var dollars = variant("SRT S1a dollars");
        var inPesos = document(store, "2026-12-02 10:00:00", MXN);
        line(inPesos, pesos, "1", "100", "0", IVA, IVA_SIXTEENTH, "2026-12-02 10:00:00");
        close(inPesos, "2026-12-02 10:00:00");
        operateIn(USD);
        var inDollars = document(store, "2026-12-03 10:00:00", USD);
        line(inDollars, dollars, "1", "50", "0", IVA, IVA_SIXTEENTH, "2026-12-03 10:00:00");
        close(inDollars, "2026-12-03 10:00:00");

        var report = reports.taxAndDiscount(company, DEC_FIRST, DEC_SEVENTH);

        assertThat(report.taxBuckets())
                .as("one store, two currencies: the currency is part of the bucket's identity")
                .hasSize(2)
                .extracting(SalesTaxBucketResponse::currency)
                .containsExactly(MXN, USD);
        assertThat(report.taxTotals())
                .as("and one total per currency, never one total for both")
                .hasSize(2)
                .extracting(SalesTaxTotalsResponse::currency)
                .containsExactly(MXN, USD);
        assertThat(report.discounts())
                .extracting(SalesDiscountBucketResponse::currency)
                .containsExactly(MXN, USD);

        var mexican = total(report, MXN);
        var american = total(report, USD);
        assertThat(mexican.base())
                .isEqualByComparingTo(
                        bucket(report, MXN, store, IVA, IVA_SIXTEENTH).base());
        assertThat(american.base())
                .isEqualByComparingTo(
                        bucket(report, USD, store, IVA, IVA_SIXTEENTH).base());
        var bothBases = mexican.base().add(american.base());
        assertThat(mexican.base())
                .as("the two are read apart: the MXN figure is not the USD one, and neither is the sum of both")
                .isNotEqualByComparingTo(american.base())
                .isNotEqualByComparingTo(bothBases);
        assertThat(american.base()).isNotEqualByComparingTo(bothBases);
        assertThat(mexican.taxAmount())
                .as("and no tax figure mixes the two currencies either")
                .isNotEqualByComparingTo(american.taxAmount())
                .isNotEqualByComparingTo(mexican.taxAmount().add(american.taxAmount()));
    }

    @Test
    @DisplayName("S1: a document that is not completed contributes nothing at all")
    void aDocumentThatIsNotCompletedContributesNothing() {
        var store = openBook("S1b");
        var variant = variant("SRT S1b");
        var pending = document(store, "2026-12-02 10:00:00", MXN);
        line(pending, variant, "1", "100", "10", IVA, IVA_SIXTEENTH, "2026-12-02 10:00:00");
        recompute(pending);

        var report = reports.taxAndDiscount(company, DEC_FIRST, DEC_SEVENTH);

        assertThat(report.taxBuckets())
                .as("a document waiting for confirmation sold nothing")
                .isEmpty();
        assertThat(report.taxTotals()).isEmpty();
        assertThat(report.discounts()).as("and its discount cost nothing").isEmpty();
    }

    @Test
    @DisplayName("S1: a soft-deleted line contributes nothing, while the document keeps its own money")
    void aSoftDeletedLineContributesNothing() {
        var store = openBook("S1c");
        var variant = variant("SRT S1c");
        var order = document(store, "2026-12-02 10:00:00", MXN);
        var kept = line(order, variant, "1", "100", "0", IVA, IVA_SIXTEENTH, "2026-12-02 10:00:00");
        var removed = line(order, variant, "1", "500", "0", IVA, IVA_SIXTEENTH, "2026-12-02 10:00:00");
        jdbc.update("UPDATE sales_order_items SET enabled = false WHERE id = ?", removed);
        close(order, "2026-12-02 10:00:00");

        var report = reports.taxAndDiscount(company, DEC_FIRST, DEC_SEVENTH);
        var bucket = bucket(report, MXN, store, IVA, IVA_SIXTEENTH);

        assertThat(bucket.lineCount())
                .as("the line that was removed from the document")
                .isEqualTo(1);
        assertThat(bucket.base())
                .isEqualByComparingTo(
                        derived(kept).subtotal().subtract(derived(kept).discountApplied()));
        assertThat(bucket.totalAmount()).isEqualByComparingTo(derived(kept).finalPrice());
        assertThat(bucket.totalAmount())
                .as("the removed line's money is nowhere in the bucket")
                .isNotEqualByComparingTo(derived(removed).finalPrice());
        assertThat(total(report, MXN).lineCount()).isEqualTo(1);
        assertThat(discount(report, MXN, store).otherLineCount())
                .as("and it is not one of the discount statement's lines either")
                .isEqualTo(1);
    }

    @Test
    @DisplayName("S1: the buckets, the totals, the discounts and the documents agree")
    void theThreeGrainsAgreeWithTheDocuments() {
        var first = openBook("S1d");
        var second = newStore("S1d-b");
        var taxed = variant("SRT S1d taxed");
        var exempt = variant("SRT S1d exempt");
        var cancelled = variant("SRT S1d cancelled");
        var promotion = promotion("SRT S1d promotion");
        var order = document(first, "2026-12-02 10:00:00", MXN);
        line(order, taxed, "1", "100", "10", IVA, IVA_SIXTEENTH, "2026-12-02 10:00:00", promotion);
        line(order, exempt, "1", "50", "5", EXEMPT, ZERO_RATE, "2026-12-02 10:00:00");
        var abandoned = line(order, cancelled, "1", "40", "0", IVA, IVA_SIXTEENTH, "2026-12-02 10:00:00");
        close(order, "2026-12-02 10:00:00");
        cancel(abandoned);
        var elsewhere = document(second, "2026-12-03 10:00:00", MXN);
        line(elsewhere, taxed, "2", "30", "0", IVA, IVA_SIXTEENTH, "2026-12-03 10:00:00");
        close(elsewhere, "2026-12-03 10:00:00");

        var report = reports.taxAndDiscount(company, DEC_FIRST, DEC_SEVENTH);

        assertThat(report.taxBuckets())
                .as("two stores: the taxed code, the zero-rate code and the cancelled line's code")
                .hasSize(3);
        assertThat(report.discounts()).hasSize(2);

        assertThat(report.discounts()).allSatisfy(discounts -> {
            var sameStore = report.taxBuckets().stream()
                    .filter(candidate -> candidate.currency().equals(discounts.currency())
                            && candidate.storeId().equals(discounts.storeId()))
                    .toList();
            assertThat(sameStore).as("every discount statement has its buckets").isNotEmpty();
            assertThat(sum(sameStore.stream()
                            .map(SalesTaxBucketResponse::discountTotal)
                            .toList()))
                    .as("the buckets' discounts of %s fold to the discount statement", discounts.storeName())
                    .isEqualByComparingTo(discounts.discountTotal());
            assertThat(sum(sameStore.stream()
                            .map(SalesTaxBucketResponse::promotionDiscountTotal)
                            .toList()))
                    .isEqualByComparingTo(discounts.promotionDiscountTotal());
            assertThat(sum(sameStore.stream()
                            .map(SalesTaxBucketResponse::unexplainedDiscountTotal)
                            .toList()))
                    .isEqualByComparingTo(discounts.unexplainedDiscountTotal());
            assertThat(sum(sameStore.stream()
                            .map(candidate -> candidate.cancelledLines().discountTotal())
                            .toList()))
                    .as("and the cancelled discount of the same store is the one stated beside it")
                    .isEqualByComparingTo(discounts.cancelledDiscountTotal());
        });

        assertThat(report.taxTotals()).allSatisfy(currencyTotal -> {
            var sameCurrency = report.taxBuckets().stream()
                    .filter(candidate -> candidate.currency().equals(currencyTotal.currency()))
                    .toList();
            assertThat(sum(sameCurrency.stream()
                            .map(SalesTaxBucketResponse::base)
                            .toList()))
                    .as("the buckets of %s sum to its own statement", currencyTotal.currency())
                    .isEqualByComparingTo(currencyTotal.base());
            assertThat(sum(sameCurrency.stream()
                            .map(SalesTaxBucketResponse::taxAmount)
                            .toList()))
                    .isEqualByComparingTo(currencyTotal.taxAmount());
            assertThat(sum(sameCurrency.stream()
                            .map(SalesTaxBucketResponse::totalAmount)
                            .toList()))
                    .isEqualByComparingTo(currencyTotal.totalAmount());
            assertThat(sameCurrency.stream()
                            .mapToLong(SalesTaxBucketResponse::lineCount)
                            .sum())
                    .as("a bucket's lines sum to the total's; an order count cannot, and does not")
                    .isEqualTo(currencyTotal.lineCount());
            assertThat(sameCurrency.stream()
                            .mapToLong(candidate -> candidate.cancelledLines().lineCount())
                            .sum())
                    .isEqualTo(currencyTotal.cancelledLines().lineCount());
            assertThat(sum(sameCurrency.stream()
                            .map(candidate -> candidate.cancelledLines().taxAmount())
                            .toList()))
                    .isEqualByComparingTo(currencyTotal.cancelledLines().taxAmount());
            assertThat(sum(report.discounts().stream()
                            .filter(candidate -> candidate.currency().equals(currencyTotal.currency()))
                            .map(SalesDiscountBucketResponse::cancelledDiscountTotal)
                            .toList()))
                    .as("the discount statements' cancelled half is the tax total's cancelled discount")
                    .isEqualByComparingTo(currencyTotal.cancelledLines().discountTotal());
        });

        var documentsTax = documentTaxOfTheRange(MXN);
        assertThat(total(report, MXN)
                        .taxAmount()
                        .add(total(report, MXN).cancelledLines().taxAmount()))
                .as("what the report sold plus what it excluded is what the documents state")
                .isEqualByComparingTo(documentsTax);
        assertThat(total(report, MXN).taxAmount())
                .as("and the sold half alone does not, because a line of the range was cancelled")
                .isLessThan(documentsTax);
    }

    @Test
    @DisplayName("S1: an empty range is a 200 with no bucket, no total and no discount")
    void anEmptyRangeStatesNoBucket() {
        var store = openBook("S1e");
        var variant = variant("SRT S1e");
        var order = document(store, "2026-11-02 10:00:00", MXN);
        line(order, variant, "1", "100", "0", IVA, IVA_SIXTEENTH, "2026-11-02 10:00:00");
        close(order, "2026-11-02 10:00:00");

        var report = reports.taxAndDiscount(company, DEC_FIRST, DEC_SEVENTH);

        assertThat(report.taxBuckets())
                .as("a period that charged nothing states no bucket")
                .isEmpty();
        assertThat(report.taxTotals()).isEmpty();
        assertThat(report.discounts()).isEmpty();
        assertThat(report.from()).isEqualTo(DEC_FIRST);
        assertThat(report.to()).isEqualTo(DEC_SEVENTH);
        assertThat(report.companyId()).isEqualTo(company);
    }

    @Test
    @DisplayName("S1: an inverted range is refused naming both values, over HTTP and in the service")
    void anInvertedRangeIsRefusedNamingBothValues() throws Exception {
        var store = openBook("S1f");
        var variant = variant("SRT S1f");
        var order = document(store, "2026-12-02 10:00:00", MXN);
        line(order, variant, "1", "100", "0", IVA, IVA_SIXTEENTH, "2026-12-02 10:00:00");
        close(order, "2026-12-02 10:00:00");

        assertThatThrownBy(() -> reports.taxAndDiscount(company, DEC_SEVENTH, DEC_FIRST))
                .isInstanceOf(InvalidSalesReportRangeException.class)
                .hasMessageContaining("2026-12-07")
                .hasMessageContaining("2026-12-01");

        mockMvc.perform(get(BASE_URL, company)
                        .param("from", "2026-12-07")
                        .param("to", "2026-12-01")
                        .with(caller(new String[] {"lc-sales"}, "company_id", company.toString())))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", containsString("2026-12-07")))
                .andExpect(jsonPath("$.message", containsString("2026-12-01")));
    }

    @Test
    @DisplayName("S1: another tenant's tax and discounts are nowhere in this company's report")
    void anotherTenantsTaxAppearsNowhere() {
        var mine = openBook("TENANT-MINE");
        var mineCompany = company;
        var mineVariant = variant("SRT TENANT-MINE");
        var mineOrder = document(mine, "2026-12-02 10:00:00", MXN);
        line(mineOrder, mineVariant, "1", "100", "0", IVA, IVA_SIXTEENTH, "2026-12-02 10:00:00");
        close(mineOrder, "2026-12-02 10:00:00");

        var theirs = openBook("TENANT-THEIRS");
        var theirsCompany = company;
        var theirsVariant = variant("SRT TENANT-THEIRS");
        var theirsOrder = document(theirs, "2026-12-03 10:00:00", MXN);
        line(theirsOrder, theirsVariant, "1", "2000", "100", IVA, IVA_SIXTEENTH, "2026-12-03 10:00:00");
        close(theirsOrder, "2026-12-03 10:00:00");

        TenantFixtures.stateTenantWithinTheOpenTransaction(mineCompany, jdbc);
        company = mineCompany;

        var report = reports.taxAndDiscount(mineCompany, DEC_FIRST, DEC_SEVENTH);

        assertThat(report.taxBuckets())
                .as("the other tenant's store is not a bucket of this company's report")
                .extracting(SalesTaxBucketResponse::storeId)
                .containsExactly(mine)
                .doesNotContain(theirs);
        assertThat(bucket(report, MXN, mine, IVA, IVA_SIXTEENTH).lineCount()).isEqualTo(1);
        assertThat(report.taxBuckets())
                .allSatisfy(candidate -> assertThat(candidate.base())
                        .as("and its money is not this company's")
                        .isNotEqualByComparingTo("2000"));
        assertThat(report.taxTotals())
                .extracting(SalesTaxTotalsResponse::currency)
                .containsExactly(MXN);
        assertThat(total(report, MXN).orderCount()).isEqualTo(1);
        assertThat(report.discounts())
                .extracting(SalesDiscountBucketResponse::storeId)
                .containsExactly(mine)
                .doesNotContain(theirs);
        assertThat(report.discounts())
                .allSatisfy(candidate -> assertThat(candidate.discountTotal()).isNotEqualByComparingTo("100"));

        // The other direction: ask for this company while the transaction states the other one. Zero rows is the
        // only acceptable answer, because both the policy and the predicate have to exclude what neither names.
        TenantFixtures.stateTenantWithinTheOpenTransaction(theirsCompany, jdbc);
        company = theirsCompany;
        var forMineUnderTheirScope = reports.taxAndDiscount(mineCompany, DEC_FIRST, DEC_SEVENTH);
        assertThat(forMineUnderTheirScope.taxBuckets()).isEmpty();
        assertThat(forMineUnderTheirScope.taxTotals()).isEmpty();
        assertThat(forMineUnderTheirScope.discounts()).isEmpty();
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
     * {@code PROPAGATION_REQUIRED} joins that transaction: delete {@code @Transactional(readOnly = true)} from
     * {@link SalesReportService#taxAndDiscount} and the three statements still run on the connection the fixture
     * already scoped, so all twelve stay green — measured by mutation, which is why this case exists. Here there is
     * no ambient transaction ({@code @Transactional(propagation = NOT_SUPPORTED)}), nothing states a session
     * setting by hand, and the only thing carrying the tenant is the thread-local the application's own
     * {@code TenantScopeFilter} sets per request. The rows are committed, so a fresh connection is the only way to
     * see them: the read is non-empty <b>iff</b> {@code TenantScopeJpaTransactionManager#doBegin} called
     * {@code set_tenant_scope} on the transaction's own connection. Without the annotation the pooled connection
     * carries no scope, the policies filter every row, and the report comes back empty and looks like a period that
     * charged nothing.</p>
     *
     * <p><b>Both directions.</b> With the scope set the three lists are the tenant's; with it cleared the same read
     * is three empty lists. The negative is the half that makes the positive mean something, and it is asserted in
     * a {@code finally} so a failing positive never leaves the scope behind on the thread.</p>
     *
     * <p><b>Why a committed fixture is the price.</b> An uncommitted row is invisible to another transaction, so a
     * case that asserts the boundary cannot also rely on the rollback the rest of the class uses. The tenant is
     * committed through {@link TenantFixtures#inTenant} — the same entry point and the same scope-first order the
     * fixtures already teach — and removed by {@link #deleteTheTenantThisCaseCommitted()} through the container's
     * login, because {@code status_transition} is append-only and {@code sales_orders} is armed.</p>
     */
    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    @DisplayName("S1/Risk 2: the method's own transaction is what puts the tenant scope in the session")
    void theAnnotationIsWhatPutsTheTenantScopeInTheSession() {
        var store = commitASale("SCOPE");
        var tenant = committedCompany;

        // Only the holder the request filter states. No `set_tenant_scope`, no fixture-stated session, no ambient
        // transaction: whatever makes these rows visible has to be the service's own boundary.
        TenantScope.set(tenant, null);
        try {
            var response = reports.taxAndDiscount(tenant, DEC_FIRST, DEC_SEVENTH);

            assertThat(response.taxBuckets())
                    .as("a report read with no scope comes back empty and looks like a period that charged nothing "
                            + "(ADR-0008 decision 9), so a non-empty answer is the proof that doBegin installed "
                            + "the tenant")
                    .hasSize(1)
                    .extracting(SalesTaxBucketResponse::storeId)
                    .containsExactly(store);
            assertThat(response.taxTotals())
                    .hasSize(1)
                    .extracting(SalesTaxTotalsResponse::currency)
                    .containsExactly(MXN);
            assertThat(response.discounts())
                    .hasSize(1)
                    .extracting(SalesDiscountBucketResponse::storeId)
                    .containsExactly(store);
        } finally {
            TenantScope.clear();
            var withoutTheScope = reports.taxAndDiscount(tenant, DEC_FIRST, DEC_SEVENTH);
            assertThat(withoutTheScope.taxBuckets())
                    .as("and with no scope stated anywhere, the same report is empty: the two halves are the proof")
                    .isEmpty();
            assertThat(withoutTheScope.taxTotals()).isEmpty();
            assertThat(withoutTheScope.discounts()).isEmpty();
        }
    }

    // ──────────────────────────────────────
    // the wire contract and the gate
    // ──────────────────────────────────────

    @Test
    @DisplayName("S1: the path answers the wire contract for the sales role, and refuses any other caller")
    void theEndpointAnswersTheWireContractForTheSalesRoleAndRefusesAnyOtherCaller() throws Exception {
        var store = openBook("S1g");
        var variant = variant("SRT S1g");
        var promotion = promotion("SRT S1g promotion");
        var order = document(store, "2026-12-02 10:00:00", MXN);
        line(order, variant, "1", "100", "10", IVA, IVA_SIXTEENTH, "2026-12-02 10:00:00", promotion);
        close(order, "2026-12-02 10:00:00");

        mockMvc.perform(get(BASE_URL, company)
                        .param("from", "2026-12-01")
                        .param("to", "2026-12-07")
                        .with(caller(new String[] {"lc-sales"}, "company_id", company.toString())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.companyId").value(company.toString()))
                .andExpect(jsonPath("$.from").value("2026-12-01"))
                .andExpect(jsonPath("$.to").value("2026-12-07"))
                .andExpect(jsonPath("$.taxBuckets", org.hamcrest.Matchers.hasSize(1)))
                .andExpect(jsonPath("$.taxBuckets[0].currency").value(MXN))
                .andExpect(jsonPath("$.taxBuckets[0].storeId").value(store.toString()))
                .andExpect(jsonPath("$.taxBuckets[0].storeName").value("SRT Store S1g"))
                .andExpect(jsonPath("$.taxBuckets[0].taxCode").value(IVA))
                .andExpect(jsonPath("$.taxBuckets[0].taxRate").value(0.16))
                .andExpect(jsonPath("$.taxBuckets[0].lineCount").value(1))
                .andExpect(jsonPath("$.taxBuckets[0].base").value(90.0))
                .andExpect(jsonPath("$.taxBuckets[0].taxAmount").value(14.4))
                .andExpect(jsonPath("$.taxBuckets[0].totalAmount").value(104.4))
                .andExpect(jsonPath("$.taxBuckets[0].discountTotal").value(10.0))
                .andExpect(jsonPath("$.taxBuckets[0].promotionDiscountTotal").value(10.0))
                .andExpect(jsonPath("$.taxBuckets[0].unexplainedDiscountTotal").value(0.0))
                .andExpect(jsonPath("$.taxBuckets[0].cancelledLines.lineCount").value(0))
                .andExpect(jsonPath("$.taxBuckets[0].cancelledLines.base").value(0.0))
                .andExpect(
                        jsonPath("$.taxBuckets[0].cancelledLines.discountTotal").value(0.0))
                .andExpect(jsonPath("$.taxBuckets[0].cancelledLines.taxAmount").value(0.0))
                .andExpect(jsonPath("$.taxTotals", org.hamcrest.Matchers.hasSize(1)))
                .andExpect(jsonPath("$.taxTotals[0].currency").value(MXN))
                .andExpect(jsonPath("$.taxTotals[0].orderCount").value(1))
                .andExpect(jsonPath("$.taxTotals[0].lineCount").value(1))
                .andExpect(jsonPath("$.taxTotals[0].taxAmount").value(14.4))
                .andExpect(jsonPath("$.taxTotals[0].cancelledLines.lineCount").value(0))
                .andExpect(jsonPath("$.discounts", org.hamcrest.Matchers.hasSize(1)))
                .andExpect(jsonPath("$.discounts[0].currency").value(MXN))
                .andExpect(jsonPath("$.discounts[0].storeId").value(store.toString()))
                .andExpect(jsonPath("$.discounts[0].discountTotal").value(10.0))
                .andExpect(jsonPath("$.discounts[0].promotionDiscountTotal").value(10.0))
                .andExpect(jsonPath("$.discounts[0].unexplainedDiscountTotal").value(0.0))
                .andExpect(jsonPath("$.discounts[0].promotionLineCount").value(1))
                .andExpect(jsonPath("$.discounts[0].otherLineCount").value(0))
                .andExpect(jsonPath("$.discounts[0].cancelledLineCount").value(0))
                .andExpect(jsonPath("$.discounts[0].cancelledDiscountTotal").value(0.0));

        mockMvc.perform(get(BASE_URL, company)
                        .with(caller(new String[] {"lc-readonly"}, "company_id", company.toString())))
                .andExpect(status().isForbidden());
    }

    // ──────────────────────────────────────
    // fixtures: the caller
    // ──────────────────────────────────────

    /** A caller with the given roles and claim pairs, as a real JWT in the security context. */
    private RequestPostProcessor caller(String[] roles, Object... claimPairs) {
        var token = Jwt.withTokenValue("sales-tax-discount-http-token")
                .header("alg", "RS256")
                .subject("suite:sales-tax-discount");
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
                "SRT-" + tag + "-" + company.toString().substring(0, 8),
                "SRT Company " + tag,
                "SRT" + company.toString().replace("-", "").substring(0, 10).toUpperCase(),
                MXN);
        starterCatalog.applyTo(company);
        seedHierarchy();
        return newStore(tag);
    }

    /**
     * Writes one whole tenant with a completed taxable sale and <b>commits it</b>, for the one case that must read
     * it from its own transaction.
     *
     * <p>The commit is the point and not a convenience: an uncommitted row is invisible to any other transaction,
     * so a case asserting that the service's boundary installs the scope cannot share the class's rollback. The
     * write goes through {@link TenantFixtures#inTenant}, which opens the {@code REQUIRES_NEW} boundary the fixtures
     * already teach and states the scope <b>before</b> it, so every statement here meets the policies with the
     * tenant it names. The document is written the way the application writes it — created in {@code PENDING} with
     * its history row, its line with its own {@code SALES_ORDER_ITEM} creation row, then moved to
     * {@code COMPLETED} — because {@code V68}'s deferred trigger refuses a commit that left either row out. What it
     * creates is removed again by {@link #deleteTheTenantThisCaseCommitted()}.</p>
     *
     * @return the store the sale was made in
     */
    private UUID commitASale(String tag) {
        var tenant = UUID.randomUUID();
        committedCompany = tenant;
        company = tenant;
        return TenantFixtures.inTenant(tenant, () -> {
            jdbc.update(
                    "INSERT INTO companies (id, company_key, company_name, rfc, currency) VALUES (?, ?, ?, ?, ?)",
                    tenant,
                    "SRT-" + tag + "-" + tenant.toString().substring(0, 8),
                    "SRT Company " + tag,
                    "SRT" + tenant.toString().replace("-", "").substring(0, 10).toUpperCase(),
                    MXN);
            starterCatalog.applyTo(tenant);
            seedHierarchy();
            var store = newStore(tag);
            var variant = variant("SRT " + tag);
            var order = document(store, "2026-12-02 10:00:00", MXN);
            line(order, variant, "1", "100", "10", IVA, IVA_SIXTEENTH, "2026-12-02 10:00:00");
            close(order, "2026-12-02 10:00:00");
            return store;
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
                VALUES (?, ?, ?, ?, 'SRT Region')
                """, region, company, companyCountry, region.toString().substring(0, 6));
        var zone = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO company_zones (id, company_id, company_region_id, zone_code, zone_name)
                VALUES (?, ?, ?, ?, 'SRT Zone')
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
                "SRT Store " + tag);
        var area = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO store_areas (id, company_store_id, area_code, area_name, enabled)
                VALUES (?, ?, ?, 'SRT Area', true)
                """, area, store, area.toString().substring(0, 6));
        var zone = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO store_zones (id, store_area_id, company_store_id, zone_code, zone_name, enabled)
                VALUES (?, ?, ?, ?, 'SRT Store zone', true)
                """, zone, area, store, zone.toString().substring(0, 6));
        var location = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO store_locations (id, store_zone_id, company_store_id, location_code, location_name, enabled)
                VALUES (?, ?, ?, ?, 'SRT Location', true)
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
                "SRT-" + suffix,
                name + " product",
                company);
        var measureUnit = jdbc.queryForObject("SELECT id FROM measure_units WHERE sat_code = 'H87'", UUID.class);
        var variant = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO product_variants (id, product_id, bar_code, variant_name, measure_unit_id, company_id)
                VALUES (?, ?, ?, ?, ?, ?)
                """, variant, product, "SRT-BC-" + suffix, name, measureUnit, company);
        return variant;
    }

    /**
     * One promotion of the platform catalog. {@code promotions} carries no {@code company_id} — it is a global
     * table since {@code V1:424} — which is why the fixture states one row and no tenant.
     */
    private UUID promotion(String name) {
        var id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO promotions (id, promotion_name, discount_type, discount_value)
                VALUES (?, ?, ?, ?::numeric)
                """, id, name, "PERCENTAGE", "10");
        return id;
    }

    /**
     * The company's operating currency, which {@code sales_order_currency_from_company} polices on every document:
     * the USD document of the currency case is accepted only because its company traded in USD when it was written.
     * That is the shape {@code ADR-0002} decision 2 describes, and it is what makes two currencies in one book a
     * real state.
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
    // fixtures: the documents and their lines
    // ──────────────────────────────────────

    /**
     * One document in {@code PENDING} with its creation history row and its four parts at zero, which is the one
     * shape {@code ck_order_total} accepts before any line exists ({@code 0 = 0 - 0 + 0 + 0}).
     */
    private UUID document(UUID storeId, String orderDate, String currency) {
        var id = UUID.randomUUID();
        var number = "SRT-" + String.format("%06d", SEQ.incrementAndGet());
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

    /**
     * States the document's own parts from the lines it already carries — the one aggregate
     * {@code SalesOrderService#recomputeBreakdown} writes — and then moves it to {@code COMPLETED}.
     *
     * <p>The parts are read from {@code sales_order_items}, so the document's {@code tax_total} is the schema's
     * derived money and never a figure this class computed. That is what lets a case compare "what the report sold
     * plus what it excluded" against "what the document states" without asserting a hand-written number.</p>
     */
    private void close(UUID orderId, String occurredAt) {
        recompute(orderId);
        transition(orderId, "PENDING", "COMPLETED", occurredAt);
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

    /** One line at the ordinary code and rate of the suite. */
    private UUID line(UUID orderId, UUID variantId, String quantity, String listPrice, String discount, String at) {
        return line(orderId, variantId, quantity, listPrice, discount, IVA, IVA_SIXTEENTH, at, null);
    }

    private UUID line(
            UUID orderId,
            UUID variantId,
            String quantity,
            String listPrice,
            String discount,
            String taxCode,
            String taxRate,
            String at) {
        return line(orderId, variantId, quantity, listPrice, discount, taxCode, taxRate, at, null);
    }

    /**
     * One line, with the columns the schema needs and nothing derived: {@code subtotal}, {@code tax_amount} and
     * {@code final_price} are written by {@code V81} and {@code V90}, which is the whole point of reading them.
     *
     * <p>Its own {@code SALES_ORDER_ITEM} creation row is written too, because {@code V68}'s deferred trigger
     * refuses a commit in which a line was created without one — and the case that commits its fixture is the only
     * one where that judgement runs. Writing it here keeps every case's fixture the shape the application writes.
     * </p>
     */
    private UUID line(
            UUID orderId,
            UUID variantId,
            String quantity,
            String listPrice,
            String discount,
            String taxCode,
            String taxRate,
            String at,
            UUID promotionId) {
        var id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO sales_order_items
                    (id, sales_order_id, product_variant_id, quantity, list_price, discount_applied, tax_rate,
                     tax_code, status, product_name_snapshot, variant_name_snapshot, promotion_id, created_at,
                     updated_at)
                VALUES (?, ?, ?, ?::numeric, ?::numeric, ?::numeric, ?::numeric, ?, 'PENDING', 'SRT product',
                        'SRT variant', ?, ?::timestamp, ?::timestamp)
                """, id, orderId, variantId, quantity, listPrice, discount, taxRate, taxCode, promotionId, at, at);
        recordItemCreation(id, "PENDING", at);
        return id;
    }

    /**
     * Moves a line to {@code CANCELLED} and nothing else, which is exactly what
     * {@code SalesOrderService.moveItem} writes: no {@code enabled = false}, no recompute, no zeroed money.
     */
    private void cancel(UUID lineId) {
        jdbc.update("UPDATE sales_order_items SET status = 'CANCELLED' WHERE id = ?", lineId);
    }

    // ──────────────────────────────────────
    // fixtures: what the schema derived, read back
    // ──────────────────────────────────────

    /** The four money columns of a line exactly as {@code V81} and {@code V90} left them. */
    private record LineMoney(
            BigDecimal subtotal, BigDecimal discountApplied, BigDecimal taxAmount, BigDecimal finalPrice) {}

    private LineMoney derived(UUID lineId) {
        return jdbc.queryForObject(
                """
                SELECT subtotal, discount_applied, tax_amount, final_price
                  FROM sales_order_items
                 WHERE id = ?
                """,
                (result, index) -> new LineMoney(
                        result.getBigDecimal("subtotal"),
                        result.getBigDecimal("discount_applied"),
                        result.getBigDecimal("tax_amount"),
                        result.getBigDecimal("final_price")),
                lineId);
    }

    /** The document's own stored {@code tax_total}, which a cancellation does not recompute. */
    private BigDecimal documentTax(UUID orderId) {
        return jdbc.queryForObject(
                "SELECT tax_total FROM sales_orders WHERE id = ? AND company_id = ?",
                BigDecimal.class,
                orderId,
                company);
    }

    /** What every completed document of the range states as its {@code tax_total}, summed by the schema. */
    private BigDecimal documentTaxOfTheRange(String currency) {
        return jdbc.queryForObject("""
                SELECT coalesce(sum(o.tax_total), 0)
                  FROM sales_orders o
                 WHERE o.company_id = ? AND o.status = 'COMPLETED' AND btrim(o.currency) = ?
                   AND o.order_date::date BETWEEN ?::date AND ?::date
                """, BigDecimal.class, company, currency, DEC_FIRST, DEC_SEVENTH);
    }

    /** What every completed document of the range states as its {@code discount_total}, summed by the schema. */
    private BigDecimal documentDiscountOfTheRange(String currency) {
        return jdbc.queryForObject("""
                SELECT coalesce(sum(o.discount_total), 0)
                  FROM sales_orders o
                 WHERE o.company_id = ? AND o.status = 'COMPLETED' AND btrim(o.currency) = ?
                   AND o.order_date::date BETWEEN ?::date AND ?::date
                """, BigDecimal.class, company, currency, DEC_FIRST, DEC_SEVENTH);
    }

    // ──────────────────────────────────────
    // fixtures: the book-keeping the schema requires
    // ──────────────────────────────────────

    private UUID customer() {
        var id = UUID.randomUUID();
        return TenantFixtures.insertCustomer(
                jdbc, company, id, "SRT Customer " + id.toString().substring(0, 8));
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
     * <p><b>Why this login and this mechanism.</b> {@code status_transition} is append-only by trigger,
     * {@code sales_orders}, {@code companies} and the product catalog are armed by ADR-0005, and
     * {@code lifecontrol_app} owns neither the tables nor the permission to bypass them. It is the same
     * one-transaction {@code SET LOCAL session_replication_role = replica} that
     * {@code AbstractPostgresIntegrationTest#deleteSalePayments} documents: the setting dies at {@code COMMIT} on a
     * connection only this helper uses, so no sibling suite can observe a weaker rule.</p>
     *
     * <p><b>Why every table is named.</b> The list is every row {@link #commitASale} creates — including the line's
     * own row and the store tree, which the period cut's fixtures create none of — and a table missing from it
     * leaves an orphan that fails the next suite's own cleanup.</p>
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

    // ──────────────────────────────────────
    // assertions
    // ──────────────────────────────────────

    private static SalesTaxBucketResponse bucket(
            SalesTaxDiscountResponse response, String currency, UUID storeId, String taxCode, String taxRate) {
        var expectedRate = new BigDecimal(taxRate);
        var matching = response.taxBuckets().stream()
                .filter(candidate -> candidate.currency().equals(currency)
                        && candidate.storeId().equals(storeId)
                        && candidate.taxCode().equals(taxCode)
                        && candidate.taxRate() != null
                        && candidate.taxRate().compareTo(expectedRate) == 0)
                .toList();
        assertThat(matching)
                .as("one bucket for (currency %s, store %s, code %s, rate %s)", currency, storeId, taxCode, taxRate)
                .hasSize(1);
        return matching.get(0);
    }

    private static SalesTaxTotalsResponse total(SalesTaxDiscountResponse response, String currency) {
        var matching = response.taxTotals().stream()
                .filter(candidate -> candidate.currency().equals(currency))
                .toList();
        assertThat(matching).as("one total for currency %s", currency).hasSize(1);
        return matching.get(0);
    }

    private static SalesDiscountBucketResponse discount(
            SalesTaxDiscountResponse response, String currency, UUID storeId) {
        var matching = response.discounts().stream()
                .filter(candidate -> candidate.currency().equals(currency)
                        && candidate.storeId().equals(storeId))
                .toList();
        assertThat(matching)
                .as("one discount bucket for (currency %s, store %s)", currency, storeId)
                .hasSize(1);
        return matching.get(0);
    }

    private static BigDecimal sum(List<BigDecimal> values) {
        return values.stream().filter(Objects::nonNull).reduce(BigDecimal.ZERO, BigDecimal::add);
    }
}
