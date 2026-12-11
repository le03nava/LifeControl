package com.lifecontrol.api.salesreport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.lifecontrol.api.accounting.catalog.StarterAccountingCatalogApplier;
import com.lifecontrol.api.common.tenant.TenantScope;
import com.lifecontrol.api.salesreport.dto.SalesPeriodCutBucketResponse;
import com.lifecontrol.api.salesreport.dto.SalesPeriodCutPaymentResponse;
import com.lifecontrol.api.salesreport.dto.SalesPeriodCutResponse;
import com.lifecontrol.api.salesreport.dto.SalesPeriodCutStateCountResponse;
import com.lifecontrol.api.salesreport.dto.SalesPeriodCutTotalsResponse;
import com.lifecontrol.api.salesreport.exception.InvalidSalesReportRangeException;
import com.lifecontrol.api.salesreport.service.SalesReportService;
import com.lifecontrol.api.support.AbstractPostgresIntegrationTest;
import com.lifecontrol.api.support.TenantFixtures;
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
 * Verification of the read-only sales report of {@code odd/tasks/sales-report-period-cut.md} — {@code S1} to
 * {@code S8} and {@code S10} — against real PostgreSQL, with the migrations this API ships.
 *
 * <p><b>Why a database and why not a mock.</b> The report is two statements over the document's own money
 * parts and the payment rows, under the tenant's row-level security. Every number here is written by
 * {@code JdbcTemplate} into {@code sales_orders} and {@code sale_payment}, so the schema's own rules —
 * {@code ck_order_total} over the four parts, {@code ck_payment_tender} over the cash pair — are the ones a
 * production write meets. A fixture that inserted a total the schema would refuse would prove arithmetic
 * nothing in the tree can produce.</p>
 *
 * <p><b>Which role, and why the scope is stated by hand.</b> The pool logs in as {@code lifecontrol_app}, so
 * every statement runs as the role ADR-0005's policies apply to. The suite is {@code @Transactional} and each
 * case states its tenant with {@link TenantFixtures#stateTenantWithinTheOpenTransaction}: the service is
 * {@code @Transactional(readOnly = true)} and joins the open transaction, which is what makes the read reuse
 * the connection whose session carries the scope. Nothing is committed, so a fixture cannot outlive the class
 * and be read by the suites that share this container.</p>
 *
 * <p><b>What each clause observes.</b> {@code S1} by
 * {@link #theEndpointAnswersTheWireContractForTheSalesRole()} and
 * {@link #aCallerOutsideTheTwoRolesIsRefused()}; {@code S2} by
 * {@link #currenciesAreSplitAndNeverAddedTogether()}; {@code S3} by
 * {@link #theTwoEdgesOfTheRangeBelongToThePeriod()} and
 * {@link #anInvertedRangeIsRefusedNamingBothValues()} and
 * {@link #anEmptyRangeStatesNoBucketAndThereforeNoAverageTicket()}; {@code S4} by
 * {@link #onlyCompletedContributesMoneyAndEveryOtherStateIsCountedBesideIt()}; {@code S5} by
 * {@link #theMoneyIsTheDocumentsOwnPartsAndTheAverageTicketDividesByTheCount()}; {@code S6} by
 * {@link #paymentsAreGroupedPerMethodAndDirectionAndAVoidIsNotMoney()}; {@code S7} by
 * {@link #aPaymentOnANonCompletedOrderIsSurfacedAndNeverFoldedIntoABucket()}; {@code S8} by
 * {@link #aDeletedCompletedOrderStillCountsAndTheBucketSaysHowMany()}.</p>
 *
 * <p><b>The two cases that observe the report's <em>own</em> boundary rather than a clause.</b> Item 2 of the
 * record's risk declares that the guard is {@code @PreAuthorize} plus {@code TenantScopeFilter} stating the
 * path's company, and that the failure mode is a report that looks clean because row-level security filtered
 * every row instead of failing. Two facts make that measurable here and nowhere else in the class: every other
 * case runs inside the test's transaction with the scope stated by hand, so they would all stay green if the
 * service's {@code @Transactional(readOnly = true)} were deleted —
 * {@link #theServicesOwnTransactionIsWhatInstallsTheTenantScope()} runs with <b>no</b> ambient transaction and a
 * committed tenant, so only {@code doBegin} can make the rows visible — and nothing else asserts the negative
 * between two tenants, which {@link #anotherTenantsMoneyAppearsNowhereInThisCompanysCut()} does in both
 * directions.</p>
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@DisplayName("Sales report — period cut (S1–S8, S10)")
class SalesReportPeriodCutIntegrationTest extends AbstractPostgresIntegrationTest {

    private static final String BASE_URL = "/api/companies/{companyId}/sales-reports/period-cut";

    /** The currency the fixture companies trade in unless a case states otherwise. */
    private static final String MXN = "MXN";

    /** The second currency of the one case that proves two currencies are never added together. */
    private static final String USD = "USD";

    /** The first and last business day of the range every case works in unless it says otherwise. */
    private static final LocalDate DEC_FIRST = LocalDate.of(2026, 12, 1);

    private static final LocalDate DEC_SEVENTH = LocalDate.of(2026, 12, 7);

    /**
     * The document sequence this suite states, one value per document: {@code uq_sales_orders_doc_identity} is
     * unique over {@code (company_id, doc_type, seq_period, seq_value)}, and one number for every order would be
     * refused by the schema instead of by the rule under test.
     */
    private static final AtomicLong SEQ = new AtomicLong();

    /**
     * The container's own login, used by the one case that commits its fixtures.
     *
     * <p><b>Why a pool is needed at all.</b> {@link #theServicesOwnTransactionIsWhatInstallsTheTenantScope()}
     * must read rows that no ambient transaction can roll back, so its tenant is committed and has to be
     * removed afterwards through a login that can delete an append-only table — the mechanism
     * {@code AbstractPostgresIntegrationTest#deleteSalePayments} documents. It is one {@code static final} pool
     * for the class and never one per test method, for the reason this base class states: 26 pools leaked from
     * lifecycle methods exhausted the shared container's 300 connections for unrelated suites.</p>
     */
    private static final DataSource CLEANUP = containerSuperuserPool();

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private SalesReportService reports;

    /**
     * The tenant's book, seeded through the production applier.
     *
     * <p><b>Why this report's fixture needs a chart of accounts.</b> It reads no accounting row, but since
     * {@code V100} a {@code status_transition} into {@code COMPLETED} and every {@code sale_payment} insert post a
     * fact, and the poster <b>refuses</b> a tenant with no revenue or collection rule instead of writing nothing.
     * The fixtures therefore write documents the way production does, and the book is seeded by the same
     * {@link StarterAccountingCatalogApplier} a real company receives — not by a copy of the chart, which would be
     * a second definition of it.</p>
     */
    @Autowired
    private StarterAccountingCatalogApplier starterCatalog;

    /** The tenant the case works on, and the one its transaction states while the fixtures are written. */
    private UUID company;

    /**
     * The tenant {@link #commitABook} committed and committed only, so the teardown deletes exactly that one
     * and every other case's fixtures keep being rolled back with the test transaction.
     */
    private UUID committedCompany;

    @BeforeEach
    void bindARequestWithACaller() {
        // The service reads the request-scoped CurrentUserContext, so calling it outside a web request needs a
        // bound request for the scoped proxy to resolve.
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(new MockHttpServletRequest()));
        authenticateAsAdmin();
    }

    @AfterEach
    void unbindTheRequest() {
        RequestContextHolder.resetRequestAttributes();
        SecurityContextHolder.clearContext();
    }

    /**
     * Removes the tenant the one committing case wrote, so nothing it created outlives it into the suites that
     * share this container.
     *
     * <p>Independent of {@link #unbindTheRequest()} and of the other cases: {@link #committedCompany} is
     * {@code null} unless that case ran, so this is a no-op for the eleven cases whose fixtures are rolled back.
     * It runs after the case's own transaction has already been rolled back by Spring (or, for the committing
     * case, with no transaction at all), which is what lets it use its own connection.</p>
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
    // S1 — the endpoint, its gate and the company from the path
    // ──────────────────────────────────────

    @Test
    @DisplayName("S1: GET /api/companies/{companyId}/sales-reports/period-cut answers the wire contract for "
            + "lc-sales, with the whole range in one response")
    void theEndpointAnswersTheWireContractForTheSalesRole() throws Exception {
        var book = openBook("S1");
        completed(book.store(), "2026-12-02 10:00:00", MXN, "100", "0", "16", "0", "116");

        mockMvc.perform(get(BASE_URL, company)
                        .param("from", "2026-12-01")
                        .param("to", "2026-12-07")
                        .with(caller(new String[] {"lc-sales"}, "company_id", company.toString())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.companyId").value(company.toString()))
                .andExpect(jsonPath("$.from").value("2026-12-01"))
                .andExpect(jsonPath("$.to").value("2026-12-07"))
                .andExpect(jsonPath("$.buckets", hasSize(1)))
                .andExpect(jsonPath("$.buckets[0].currency").value(MXN))
                .andExpect(jsonPath("$.buckets[0].storeId").value(book.store().toString()))
                .andExpect(jsonPath("$.buckets[0].storeName").value("SR Store S1"))
                .andExpect(jsonPath("$.buckets[0].orderCount").value(1))
                .andExpect(jsonPath("$.buckets[0].deletedOrderCount").value(0))
                .andExpect(jsonPath("$.buckets[0].subtotal").exists())
                .andExpect(jsonPath("$.buckets[0].discountTotal").exists())
                .andExpect(jsonPath("$.buckets[0].taxTotal").exists())
                .andExpect(jsonPath("$.buckets[0].roundingAdjustment").exists())
                .andExpect(jsonPath("$.buckets[0].totalAmount").exists())
                .andExpect(jsonPath("$.buckets[0].averageTicket").exists())
                .andExpect(jsonPath("$.buckets[0].payments", hasSize(0)))
                .andExpect(jsonPath("$.totals", hasSize(1)))
                .andExpect(jsonPath("$.totals[0].currency").value(MXN))
                .andExpect(jsonPath("$.totals[0].averageTicket").exists())
                .andExpect(jsonPath("$.ordersNotCompleted", hasSize(0)))
                .andExpect(jsonPath("$.paymentsWithoutCompletedOrder", hasSize(0)));
    }

    @Test
    @DisplayName("S1: a caller outside lc-admin/lc-sales is refused, and so is a token that does not claim the "
            + "company the path names")
    void aCallerOutsideTheTwoRolesIsRefused() throws Exception {
        openBook("S1-DENIED");

        mockMvc.perform(get(BASE_URL, company)
                        .with(caller(new String[] {"lc-company-read"}, "company_id", company.toString())))
                .andExpect(status().isForbidden());

        mockMvc.perform(get(BASE_URL, company)
                        .with(caller(
                                new String[] {"lc-sales"},
                                "company_id",
                                UUID.randomUUID().toString())))
                .andExpect(status().isForbidden());
    }

    // ──────────────────────────────────────
    // S2 — one bucket per (currency, store), one total per currency
    // ──────────────────────────────────────

    @Test
    @DisplayName("S2: the response states one bucket per (currency, store) and one total per currency, and "
            + "never an amount that adds two currencies together")
    void currenciesAreSplitAndNeverAddedTogether() {
        var book = openBook("S2");
        addCurrency(USD);
        completed(book.store(), "2026-12-02 10:00:00", MXN, "100", "0", "16", "0", "116");
        completed(book.otherStore(), "2026-12-03 10:00:00", MXN, "50", "0", "8", "0", "58");
        // The two currencies are one company's two eras, which is the only shape the schema admits: M7
        // (`sales_order_currency_from_company`) freezes a document in the company's operating currency at the
        // moment it is written, and the company's currency is editable. So the MXN documents come first, the
        // company switches, and the USD document is written under the new one — the older rows keep MXN.
        jdbc.update("UPDATE companies SET currency = ? WHERE id = ?", USD, company);
        completed(book.store(), "2026-12-04 10:00:00", USD, "200", "0", "0", "0", "200");

        var response = reports.periodCut(company, DEC_FIRST, DEC_SEVENTH);

        assertThat(response.buckets())
                .as("one bucket per (currency, store), ordered by currency and store name")
                .extracting(SalesPeriodCutBucketResponse::currency, SalesPeriodCutBucketResponse::storeId)
                .containsExactly(tuple(MXN, book.store()), tuple(MXN, book.otherStore()), tuple(USD, book.store()));
        assertThat(response.totals())
                .extracting(SalesPeriodCutTotalsResponse::currency)
                .as("one total per currency; there is no exchange rate, so there is no total over both")
                .containsExactly(MXN, USD);
        assertThat(total(response, MXN).totalAmount())
                .as("the MXN total is the sum of the two MXN buckets")
                .isEqualByComparingTo("174");
        assertThat(total(response, USD).totalAmount()).isEqualByComparingTo("200");
        assertThat(response.totals())
                .as("neither total is derived from the other: 116 + 58 + 200 would be an amount of nothing")
                .allSatisfy(total -> assertThat(total.totalAmount()).isNotEqualByComparingTo("374"));
    }

    // ──────────────────────────────────────
    // S3 — the range is a business date, both edges inclusive
    // ──────────────────────────────────────

    @Test
    @DisplayName("S3: a sale at 00:00:00 of from and a sale at 23:59:59 of to both belong to the period, and an "
            + "absent bound is an open end")
    void theTwoEdgesOfTheRangeBelongToThePeriod() {
        var book = openBook("S3-EDGES");
        completed(book.store(), "2026-12-01 00:00:00", MXN, "10", "0", "0", "0", "10");
        completed(book.store(), "2026-12-07 23:59:59", MXN, "20", "0", "0", "0", "20");
        completed(book.store(), "2026-11-30 23:59:59", MXN, "40", "0", "0", "0", "40");
        completed(book.store(), "2026-12-08 00:00:00", MXN, "80", "0", "0", "0", "80");

        var range = reports.periodCut(company, DEC_FIRST, DEC_SEVENTH);
        assertThat(total(range, MXN).orderCount())
                .as("from is inclusive from the first instant of its day and to through the last")
                .isEqualTo(2);
        assertThat(total(range, MXN).totalAmount()).isEqualByComparingTo("30");

        var openStart = reports.periodCut(company, null, LocalDate.of(2026, 12, 1));
        assertThat(total(openStart, MXN).totalAmount())
                .as("no from is an open start, so the sale of the day before is inside it too")
                .isEqualByComparingTo("50");

        var openEnd = reports.periodCut(company, LocalDate.of(2026, 12, 7), null);
        assertThat(total(openEnd, MXN).totalAmount())
                .as("no to is an open end, so the sale of the day after is inside it too")
                .isEqualByComparingTo("100");
    }

    @Test
    @DisplayName("S3: a range that ends before it starts is a 400 naming both values, on the endpoint and in "
            + "the service")
    void anInvertedRangeIsRefusedNamingBothValues() throws Exception {
        openBook("S3-RANGE");

        assertThatThrownBy(() -> reports.periodCut(company, LocalDate.of(2026, 12, 31), DEC_FIRST))
                .isInstanceOf(InvalidSalesReportRangeException.class)
                .as("an IllegalArgumentException, which is the category GlobalExceptionHandler answers with 400")
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("2026-12-31")
                .hasMessageContaining("2026-12-01");

        mockMvc.perform(get(BASE_URL, company)
                        .param("from", "2026-12-31")
                        .param("to", "2026-12-01")
                        .with(caller(new String[] {"lc-sales"}, "company_id", company.toString())))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("2026-12-31")))
                .andExpect(jsonPath("$.message").value(containsString("2026-12-01")));
    }

    @Test
    @DisplayName("S3/S5: an empty range is a 200 with no bucket at all, so no average ticket is printed as zero")
    void anEmptyRangeStatesNoBucketAndThereforeNoAverageTicket() {
        openBook("S3-EMPTY");

        var response = reports.periodCut(company, LocalDate.of(2026, 1, 1), LocalDate.of(2026, 1, 31));

        assertThat(response.companyId()).isEqualTo(company);
        assertThat(response.buckets())
                .as("S3: an empty result is a 200 with no buckets, never a 404 and never a zero bucket")
                .isEmpty();
        assertThat(response.totals())
                .as("S5: averageTicket is null when orderCount is 0 — and with no currency to total there is "
                        + "no field that could print 0.0000 and read as a real empty ticket")
                .isEmpty();
        assertThat(response.ordersNotCompleted())
                .as("S4: nothing happened, so no state has a count")
                .isEmpty();
        assertThat(response.paymentsWithoutCompletedOrder())
                .as("S7: and no payment is unplaced")
                .isEmpty();
    }

    // ──────────────────────────────────────
    // S4 — only COMPLETED contributes money
    // ──────────────────────────────────────

    @Test
    @DisplayName("S4: only COMPLETED contributes money, and every other state is counted beside the totals so "
            + "'0 sales' and '5 orders waiting' never print the same report")
    void onlyCompletedContributesMoneyAndEveryOtherStateIsCountedBesideIt() {
        var book = openBook("S4");
        completed(book.store(), "2026-12-02 10:00:00", MXN, "100", "0", "0", "0", "100");
        order(book.store(), "2026-12-02 11:00:00", "PENDING", MXN, "500", "0", "0", "0", "500", true);
        order(book.store(), "2026-12-02 12:00:00", "PENDING", MXN, "500", "0", "0", "0", "500", true);
        order(book.store(), "2026-12-02 13:00:00", "PENDING", MXN, "500", "0", "0", "0", "500", true);
        order(book.store(), "2026-12-03 10:00:00", "CANCELLED", MXN, "700", "0", "0", "0", "700", true);
        order(book.store(), "2026-12-03 11:00:00", "DRAFT", MXN, "300", "0", "0", "0", "300", true);
        order(book.store(), "2026-12-03 12:00:00", "ACTIVE", MXN, "200", "0", "0", "0", "200", true);

        var response = reports.periodCut(company, DEC_FIRST, DEC_SEVENTH);

        assertThat(total(response, MXN).totalAmount())
                .as("a PENDING ticket's money is not in the totals")
                .isEqualByComparingTo("100");
        assertThat(total(response, MXN).orderCount()).isEqualTo(1);
        assertThat(bucket(response, MXN, book.store()).totalAmount()).isEqualByComparingTo("100");
        assertThat(response.ordersNotCompleted())
                .as("counted per state over the range, COMPLETED excluded because it is the money")
                .extracting(SalesPeriodCutStateCountResponse::status, SalesPeriodCutStateCountResponse::count)
                .containsExactly(tuple("ACTIVE", 1L), tuple("CANCELLED", 1L), tuple("DRAFT", 1L), tuple("PENDING", 3L));
    }

    // ──────────────────────────────────────
    // S5 — the money is the document's own parts
    // ──────────────────────────────────────

    @Test
    @DisplayName("S5: the money is read as the document stored it — never recomputed from lines or from payments "
            + "— and averageTicket is totalAmount / orderCount")
    void theMoneyIsTheDocumentsOwnPartsAndTheAverageTicketDividesByTheCount() {
        var book = openBook("S5");
        var card = paymentMethod("SR S5 card");
        // Neither document has a line: a report that recomputed the subtotal from the lines would print 0.
        var first = completed(book.store(), "2026-12-02 10:00:00", MXN, "100", "10", "14.4", "0.6", "105");
        completed(book.store(), "2026-12-03 10:00:00", MXN, "50", "0", "8", "0", "58");
        // One payment of 100 against a 163 of documents: a report that summed payments would print 100.
        payment(first, card, "CHARGE", "100", null, null, "2026-12-02 10:05:00");

        var bucket = bucket(reports.periodCut(company, DEC_FIRST, DEC_SEVENTH), MXN, book.store());

        assertThat(bucket.subtotal()).isEqualByComparingTo("150");
        assertThat(bucket.discountTotal()).isEqualByComparingTo("10");
        assertThat(bucket.taxTotal()).isEqualByComparingTo("22.4");
        assertThat(bucket.roundingAdjustment()).isEqualByComparingTo("0.6");
        assertThat(bucket.totalAmount()).isEqualByComparingTo("163");
        assertThat(bucket.orderCount()).isEqualTo(2);
        assertThat(bucket.averageTicket())
                .as("totalAmount / orderCount at the schema's scale, not a payment total over a count")
                .isEqualByComparingTo("81.5");
    }

    // ──────────────────────────────────────
    // S6 — payments by method and direction, and the void rule
    // ──────────────────────────────────────

    @Test
    @DisplayName("S6: payments are grouped by method and direction with their tender and change, a voided "
            + "payment is excluded and not subtracted, and a refund is its own direction")
    void paymentsAreGroupedPerMethodAndDirectionAndAVoidIsNotMoney() {
        var book = openBook("S6");
        var cash = paymentMethod("SR S6 cash");
        var card = paymentMethod("SR S6 card");
        var order = completed(book.store(), "2026-12-02 10:00:00", MXN, "200", "0", "0", "0", "200");
        payment(order, cash, "CHARGE", "120", "150", "30", "2026-12-02 10:05:00");
        payment(order, card, "CHARGE", "80", null, null, "2026-12-02 10:06:00");
        var voided = payment(order, cash, "CHARGE", "50", "50", "0", "2026-12-02 10:07:00");
        voidPayment(voided);
        payment(order, cash, "REFUND", "20", null, null, "2026-12-02 11:00:00");

        var bucket = bucket(reports.periodCut(company, DEC_FIRST, DEC_SEVENTH), MXN, book.store());

        assertThat(bucket.payments())
                .as("the voided row is not money at all, so it is absent instead of netted")
                .hasSize(3);

        var cashCharge = group(bucket, cash, "CHARGE");
        assertThat(cashCharge.methodName()).isEqualTo("SR S6 cash");
        assertThat(cashCharge.paymentCount())
                .as("one charge: the voided 50 is excluded, and 120 is not reduced to 70")
                .isEqualTo(1);
        assertThat(cashCharge.amount()).isEqualByComparingTo("120");
        assertThat(cashCharge.tenderedAmount()).isEqualByComparingTo("150");
        assertThat(cashCharge.changeAmount()).isEqualByComparingTo("30");

        var cardCharge = group(bucket, card, "CHARGE");
        assertThat(cardCharge.paymentCount()).isEqualTo(1);
        assertThat(cardCharge.tenderedAmount())
                .as("no cash was counted, so there is no tender — never a zero")
                .isNull();

        var refund = group(bucket, cash, "REFUND");
        assertThat(refund.paymentCount())
                .as("a refund is grouped and labelled as its own direction, never folded into the charges")
                .isEqualTo(1);
        assertThat(refund.amount()).isEqualByComparingTo("20");
    }

    // ──────────────────────────────────────
    // S7 — a payment whose order is not COMPLETED
    // ──────────────────────────────────────

    @Test
    @DisplayName("S7: a payment whose order is not COMPLETED is surfaced per currency, outside every bucket")
    void aPaymentOnANonCompletedOrderIsSurfacedAndNeverFoldedIntoABucket() {
        var book = openBook("S7");
        var cash = paymentMethod("SR S7 cash");
        var completed = completed(book.store(), "2026-12-02 10:00:00", MXN, "100", "0", "0", "0", "100");
        payment(completed, cash, "CHARGE", "100", null, null, "2026-12-02 10:05:00");

        var pending = order(book.store(), "2026-12-03 10:00:00", "PENDING", MXN, "500", "0", "0", "0", "500", true);
        payment(pending, cash, "CHARGE", "300", null, null, "2026-12-03 10:05:00");

        var cancelled = order(book.store(), "2026-12-04 10:00:00", "CANCELLED", MXN, "200", "0", "0", "0", "200", true);
        payment(cancelled, cash, "CHARGE", "150", null, null, "2026-12-04 10:05:00");
        var voided = payment(cancelled, cash, "CHARGE", "25", null, null, "2026-12-04 10:06:00");
        voidPayment(voided);

        var response = reports.periodCut(company, DEC_FIRST, DEC_SEVENTH);

        assertThat(bucket(response, MXN, book.store()).payments())
                .as("only the completed order's money is in the bucket")
                .singleElement()
                .satisfies(kept -> assertThat(kept.amount()).isEqualByComparingTo("100"));

        assertThat(response.paymentsWithoutCompletedOrder())
                .as("neither folded into the totals nor dropped: a cancelled order that recorded money is a fact")
                .singleElement()
                .satisfies(unplaced -> {
                    assertThat(unplaced.currency()).isEqualTo(MXN);
                    assertThat(unplaced.paymentCount())
                            .as("the voided 25 is not money, so two rows count")
                            .isEqualTo(2);
                    assertThat(unplaced.amount()).isEqualByComparingTo("450");
                });
    }

    // ──────────────────────────────────────
    // S8 — a completed order that was logically deleted
    // ──────────────────────────────────────

    @Test
    @DisplayName("S8: a completed order that was logically deleted still counts, inside the money and counted "
            + "in deletedOrderCount")
    void aDeletedCompletedOrderStillCountsAndTheBucketSaysHowMany() {
        var book = openBook("S8");
        completed(book.store(), "2026-12-02 10:00:00", MXN, "100", "0", "0", "0", "100");
        completed(book.store(), "2026-12-03 10:00:00", MXN, "50", "0", "0", "0", "50", false);

        var response = reports.periodCut(company, DEC_FIRST, DEC_SEVENTH);
        var bucket = bucket(response, MXN, book.store());

        assertThat(bucket.orderCount()).isEqualTo(2);
        assertThat(bucket.deletedOrderCount())
                .as("a drawer report that loses a row without saying so cannot be reconciled")
                .isEqualTo(1);
        assertThat(bucket.totalAmount())
                .as("a deleted order did not un-take its money")
                .isEqualByComparingTo("150");
        assertThat(total(response, MXN).deletedOrderCount()).isEqualTo(1);
        assertThat(total(response, MXN).totalAmount()).isEqualByComparingTo("150");
    }

    // ────────────────────────────
    // Risk 2 — the report's own boundary, and the tenant it must not read
    // ────────────────────────────

    /**
     * The service's own transaction is what puts the row-level security in force — and this is the only case that
     * can observe it.
     *
     * <p><b>Why it has to run outside the test's transaction.</b> Every other case is {@code @Transactional} and
     * states its tenant with {@link TenantFixtures#stateTenantWithinTheOpenTransaction}, and the service's
     * {@code PROPAGATION_REQUIRED} joins that transaction: delete {@code @Transactional(readOnly = true)} from
     * {@link SalesReportService} and the statement still runs on the connection the fixture already scoped, so
     * every other case stays green. Here there is no ambient transaction
     * ({@code @Transactional(propagation = NOT_SUPPORTED)}), nothing states a session setting by hand, and the
     * only thing carrying the tenant is the thread-local the application's own {@code TenantScopeFilter} sets per
     * request. The rows are committed, so a fresh connection is the only way to see them: the read is non-empty
     * <b>iff</b> {@code TenantScopeJpaTransactionManager#doBegin} called {@code set_tenant_scope} on the
     * transaction's own connection. Without the annotation the pooled connection carries no scope, the policy
     * filters every row, and the report comes back empty and looks clean — the exact failure the record's risk
     * item 2 names.</p>
     *
     * <p><b>Why a committed fixture is the price.</b> An uncommitted row is invisible to another transaction, so a
     * case that asserts the boundary cannot also rely on the rollback the rest of the class uses. The tenant is
     * committed through {@link TenantFixtures#inTenant} — the same entry point, the same {@code REQUIRES_NEW}
     * boundary and the same scope-first order the fixtures already teach — and removed by
     * {@link #deleteTheTenantThisCaseCommitted()} through the container's login, because an append-only table and
     * an armed one cannot be cleaned up through the application role.</p>
     */
    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    @DisplayName("Risk 2: outside an ambient transaction the service's own transaction installs the tenant scope, "
            + "so the money is read instead of filtered away")
    void theServicesOwnTransactionIsWhatInstallsTheTenantScope() {
        var book = commitABook("SCOPE");

        // Only the holder the request filter states. No `set_tenant_scope`, no fixture-stated session, no
        // ambient transaction: whatever makes these rows visible has to be the service's own boundary.
        TenantScope.set(company, null);
        try {
            var response = reports.periodCut(company, DEC_FIRST, DEC_SEVENTH);

            assertThat(response.buckets())
                    .as("a report read with no scope comes back empty and looks like a clean period (ADR-0008 "
                            + "decision 9), so a non-empty answer is the proof that doBegin installed the tenant")
                    .extracting(SalesPeriodCutBucketResponse::storeId)
                    .containsExactly(book.store(), book.otherStore());
            assertThat(bucket(response, MXN, book.store()).totalAmount()).isEqualByComparingTo("116");
            assertThat(bucket(response, MXN, book.otherStore()).totalAmount()).isEqualByComparingTo("40");
            assertThat(total(response, MXN).orderCount()).isEqualTo(2);
            assertThat(total(response, MXN).totalAmount()).isEqualByComparingTo("156");
        } finally {
            TenantScope.clear();
        }
    }

    /**
     * Another tenant's money appears nowhere in this company's cut, in either direction.
     *
     * <p><b>What is asserted, and what it would catch.</b> The two tenants are seeded in one transaction, each with
     * a completed order and its payment, and the second one also with an unplaced payment, so its money is
     * reachable through every list of the response. The cut of the first is then asserted to hold only its own
     * store, one order and its own 116 — never the other tenant's 2000, its 700, or its store — and the unplaced
     * list and the state counts are asserted empty for it. The second direction asks for the first tenant while
     * the transaction states the second, and requires nothing: that is the case in which the row policy and the
     * {@code company_id} predicate are each the only thing standing between the caller and the other tenant's
     * money, so a regression in either is visible as a row that should not be there.</p>
     *
     * <p>The two tenants are written by the same fixtures as every other case — the field this class's fixtures
     * read ({@link #company}) is switched together with the transaction's scope, so no statement is written under
     * a tenant it does not name.</p>
     */
    @Test
    @DisplayName("Risk 2: another tenant's orders, payments and store appear nowhere in this company's cut — not in "
            + "a bucket, not in a total, not in the unplaced payments")
    void anotherTenantsMoneyAppearsNowhereInThisCompanysCut() {
        var mine = openBook("TENANT-MINE");
        var mineCompany = company;
        var mineCash = paymentMethod("SR TENANT-MINE cash");
        var mineOrder = completed(mine.store(), "2026-12-02 10:00:00", MXN, "100", "0", "16", "0", "116");
        payment(mineOrder, mineCash, "CHARGE", "116", null, null, "2026-12-02 10:05:00");

        var theirs = openBook("TENANT-THEIRS");
        var theirsCompany = company;
        var theirsCash = paymentMethod("SR TENANT-THEIRS cash");
        var theirsOrder = completed(theirs.store(), "2026-12-03 10:00:00", MXN, "2000", "0", "0", "0", "2000");
        payment(theirsOrder, theirsCash, "CHARGE", "2000", null, null, "2026-12-03 10:05:00");
        // A payment with no completed order of the other tenant, so its money is reachable through the one list
        // that is outside every bucket.
        var theirsPending =
                order(theirs.store(), "2026-12-04 10:00:00", "PENDING", MXN, "700", "0", "0", "0", "700", true);
        payment(theirsPending, theirsCash, "CHARGE", "700", null, null, "2026-12-04 10:05:00");

        TenantFixtures.stateTenantWithinTheOpenTransaction(mineCompany, jdbc);
        company = mineCompany;

        var response = reports.periodCut(mineCompany, DEC_FIRST, DEC_SEVENTH);

        assertThat(response.buckets())
                .as("the other tenant's store is not a bucket of this company's cut")
                .extracting(SalesPeriodCutBucketResponse::storeId)
                .containsExactly(mine.store())
                .doesNotContain(theirs.store());
        assertThat(bucket(response, MXN, mine.store()).orderCount()).isEqualTo(1);
        assertThat(response.buckets()).allSatisfy(bucket -> {
            assertThat(bucket.totalAmount()).isNotEqualByComparingTo("2000");
            assertThat(bucket.payments())
                    .as("the other tenant's payment method is not a group of this company's bucket")
                    .extracting(SalesPeriodCutPaymentResponse::methodId)
                    .containsExactly(mineCash)
                    .doesNotContain(theirsCash);
        });
        assertThat(response.totals())
                .extracting(SalesPeriodCutTotalsResponse::currency)
                .containsExactly(MXN);
        assertThat(total(response, MXN).orderCount()).isEqualTo(1);
        assertThat(total(response, MXN).totalAmount()).isEqualByComparingTo("116");
        assertThat(response.totals())
                .allSatisfy(total -> assertThat(total.totalAmount()).isNotEqualByComparingTo("2000"));
        assertThat(response.paymentsWithoutCompletedOrder())
                .as("the other tenant's 700 on a pending order is not this company's unplaced payment")
                .isEmpty();
        assertThat(response.ordersNotCompleted())
                .as("and its pending document is not one of this company's state counts")
                .isEmpty();

        // The other direction: ask for this company while the transaction states the other one. Zero rows is the
        // only acceptable answer, because both the policy and the predicate have to exclude what neither names.
        TenantFixtures.stateTenantWithinTheOpenTransaction(theirsCompany, jdbc);
        company = theirsCompany;
        var forMineUnderTheirScope = reports.periodCut(mineCompany, DEC_FIRST, DEC_SEVENTH);
        assertThat(forMineUnderTheirScope.buckets()).isEmpty();
        assertThat(forMineUnderTheirScope.totals()).isEmpty();
        assertThat(forMineUnderTheirScope.paymentsWithoutCompletedOrder()).isEmpty();
        assertThat(forMineUnderTheirScope.ordersNotCompleted()).isEmpty();
    }

    // ──────────────────────────────────────
    // fixtures: the caller
    // ──────────────────────────────────────

    /** States a caller carrying {@code lc-admin}, which reads every company. */
    private void authenticateAsAdmin() {
        RequestContextHolder.resetRequestAttributes();
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(new MockHttpServletRequest()));
        var identity = Jwt.withTokenValue("sales-report-token")
                .header("alg", "none")
                .subject("suite:sales-report")
                .claim("preferred_username", "suite:sales-report")
                .claim("company_id", List.of(UUID.randomUUID().toString()))
                .build();
        SecurityContextHolder.getContext()
                .setAuthentication(
                        new JwtAuthenticationToken(identity, List.of(new SimpleGrantedAuthority("ROLE_lc-admin"))));
    }

    /** A caller with the given roles and claim pairs, as a real JWT in the security context. */
    private RequestPostProcessor caller(String[] roles, Object... claimPairs) {
        var token = Jwt.withTokenValue("sales-report-http-token")
                .header("alg", "RS256")
                .subject("suite:sales-report");
        for (var index = 0; index < claimPairs.length; index += 2) {
            token = token.claim((String) claimPairs[index], claimPairs[index + 1]);
        }
        var authorities = Arrays.stream(roles)
                .map(role -> new SimpleGrantedAuthority("ROLE_" + role))
                .toArray(SimpleGrantedAuthority[]::new);
        return jwt().jwt(token.build()).authorities(authorities);
    }

    // ──────────────────────────────────────
    // fixtures: the tenant and its stores
    // ──────────────────────────────────────

    /** The two stores a case can trade in; a bucket is per store, so one is not enough to prove a grouping. */
    private record Book(UUID store, UUID otherStore) {}

    private Book openBook(String tag) {
        company = UUID.randomUUID();
        TenantFixtures.stateTenantWithinTheOpenTransaction(company, jdbc);
        jdbc.update(
                "INSERT INTO companies (id, company_key, company_name, rfc, currency) VALUES (?, ?, ?, ?, ?)",
                company,
                "SR-" + tag + "-" + company.toString().substring(0, 8),
                "SR Company " + tag,
                "SR" + company.toString().replace("-", "").substring(0, 10).toUpperCase(),
                MXN);
        starterCatalog.applyTo(company);
        seedHierarchy();
        return new Book(newStore(tag), newStore(tag + " B"));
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
                VALUES (?, ?, ?, ?, 'SR Region')
                """, region, company, companyCountry, region.toString().substring(0, 6));
        var zone = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO company_zones (id, company_id, company_region_id, zone_code, zone_name)
                VALUES (?, ?, ?, ?, 'SR Zone')
                """, zone, company, region, zone.toString().substring(0, 6));
    }

    private UUID newStore(String tag) {
        var store = UUID.randomUUID();
        var companyZone = jdbc.queryForObject("SELECT id FROM company_zones WHERE company_id = ?", UUID.class, company);
        jdbc.update(
                "INSERT INTO company_stores (id, company_id, company_zone_id, store_name, enabled)"
                        + " VALUES (?, ?, ?, ?, true)",
                store,
                company,
                companyZone,
                "SR Store " + tag);
        return store;
    }

    /** One currency of the platform catalog, so a document in it is a row the schema accepts. */
    private void addCurrency(String code) {
        jdbc.update(
                "INSERT INTO currency (code, minor_units, symbol, enabled) VALUES (?, 2, '$', true)"
                        + " ON CONFLICT (code) DO NOTHING",
                code);
    }

    private UUID paymentMethod(String name) {
        return jdbc.queryForObject("""
                INSERT INTO payment_methods (id, payment_method_name, payment_method_short_name)
                VALUES (gen_random_uuid(), ?, ?) RETURNING id
                """, UUID.class, name, name.substring(0, Math.min(name.length(), 20)));
    }

    /**
     * Writes a whole tenant and <b>commits it</b>, for the one case that must read it from its own transaction.
     *
     * <p>The commit is the point and not a convenience: an uncommitted row is invisible to any other transaction,
     * so a case asserting that the service's boundary installs the scope cannot share the class's rollback. The
     * write goes through {@link TenantFixtures#inTenant}, which opens the {@code REQUIRES_NEW} boundary the
     * fixtures already teach and states the scope <b>before</b> it, so every statement here meets the policies with
     * the tenant it names. What it creates is removed again by {@link #deleteTheTenantThisCaseCommitted()}.</p>
     *
     * <p>The row set is the same the other cases write — a company with its book from the production applier, the
     * store tree, two completed sales — and never a total the schema would refuse: {@code ck_order_total} holds
     * here exactly as it does in the rolled-back fixtures.</p>
     */
    private Book commitABook(String tag) {
        var tenant = UUID.randomUUID();
        company = tenant;
        committedCompany = tenant;
        return TenantFixtures.inTenant(tenant, () -> {
            jdbc.update(
                    "INSERT INTO companies (id, company_key, company_name, rfc, currency) VALUES (?, ?, ?, ?, ?)",
                    tenant,
                    "SR-" + tag + "-" + tenant.toString().substring(0, 8),
                    "SR Company " + tag,
                    "SR" + tenant.toString().replace("-", "").substring(0, 10).toUpperCase(),
                    MXN);
            starterCatalog.applyTo(tenant);
            seedHierarchy();
            var stores = new Book(newStore(tag), newStore(tag + " B"));
            completed(stores.store(), "2026-12-02 10:00:00", MXN, "100", "0", "16", "0", "116");
            completed(stores.otherStore(), "2026-12-03 10:00:00", MXN, "40", "0", "0", "0", "40");
            return stores;
        });
    }

    /**
     * Deletes everything {@link #commitABook} wrote, through the container's own login.
     *
     * <p><b>Why this login and this mechanism.</b> {@code account_entry} and {@code status_transition} are
     * append-only by trigger, {@code sales_orders} and {@code companies} are armed by ADR-0005, and
     * {@code lifecontrol_app} owns neither the tables nor the permission to bypass them. It is the same
     * one-transaction {@code SET LOCAL session_replication_role = replica} that
     * {@code AbstractPostgresIntegrationTest#deleteSalePayments} and {@code deleteStockLedger} document: the
     * setting dies at {@code COMMIT} on a connection only this helper uses, so no sibling suite can observe a
     * weaker rule. Leaf-first order is kept for readability even though the replica role suppresses the
     * referential checks for the length of this transaction.</p>
     *
     * <p><b>Why every table is named.</b> The list is every row {@link #commitABook} creates, and a table missing
     * from it leaves an orphan that fails the next suite's own cleanup — the failure mode the shared container
     * turns into somebody else's test.</p>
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
                        "DELETE FROM sale_payment_void WHERE company_id = ?",
                        "DELETE FROM sale_payment WHERE company_id = ?",
                        "DELETE FROM status_transition WHERE company_id = ?",
                        "DELETE FROM sales_orders WHERE company_id = ?",
                        "DELETE FROM customers WHERE company_id = ?",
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
    // fixtures: the documents and their money
    // ──────────────────────────────────────

    /** One completed sale, which is the only state whose money the report counts. */
    private UUID completed(
            UUID storeId,
            String orderDate,
            String currency,
            String subtotal,
            String discount,
            String tax,
            String rounding,
            String total) {
        return completed(storeId, orderDate, currency, subtotal, discount, tax, rounding, total, true);
    }

    /**
     * One completed sale, enabled or logically deleted.
     *
     * <p>The document is written in the order the application writes it: created in {@code PENDING} with its
     * history row, then moved to {@code COMPLETED} by a transition. {@code ck_order_total} is what holds the
     * four parts together, so a fixture that stated a total they do not add up to is refused by the schema
     * instead of by the rule under test.</p>
     */
    private UUID completed(
            UUID storeId,
            String orderDate,
            String currency,
            String subtotal,
            String discount,
            String tax,
            String rounding,
            String total,
            boolean enabled) {
        var order = order(storeId, orderDate, "PENDING", currency, subtotal, discount, tax, rounding, total, enabled);
        transition(order, "PENDING", "COMPLETED", orderDate);
        return order;
    }

    private UUID order(
            UUID storeId,
            String orderDate,
            String status,
            String currency,
            String subtotal,
            String discount,
            String tax,
            String rounding,
            String total,
            boolean enabled) {
        var id = UUID.randomUUID();
        var number = "SR-" + String.format("%06d", SEQ.incrementAndGet());
        jdbc.update(
                """
                INSERT INTO sales_orders
                    (id, order_number, customer_id, company_store_id, order_date, status, company_id, doc_type,
                     seq_period, seq_value, doc_number, currency, subtotal, discount_total, tax_total,
                     rounding_adjustment, total_amount, enabled)
                VALUES (?, ?, ?, ?, ?::timestamp, ?, ?, 'SALES_ORDER', '202612', ?, ?, ?::char(3), ?::numeric,
                        ?::numeric, ?::numeric, ?::numeric, ?::numeric, ?)
                """,
                id,
                number,
                customer(),
                storeId,
                orderDate,
                status,
                company,
                SEQ.incrementAndGet(),
                number,
                currency,
                subtotal,
                discount,
                tax,
                rounding,
                total,
                enabled);
        recordCreation(id, status, orderDate);
        return id;
    }

    private UUID payment(
            UUID orderId,
            UUID methodId,
            String direction,
            String amount,
            String tendered,
            String change,
            String paidAt) {
        return jdbc.queryForObject(
                """
                INSERT INTO sale_payment
                    (company_id, sales_order_id, method_id, direction, amount, tendered_amount, change_amount,
                     paid_at, actor)
                VALUES (?, ?, ?, ?, ?::numeric, ?::numeric, ?::numeric, ?::timestamptz, 'suite:actor')
                RETURNING id
                """, UUID.class, company, orderId, methodId, direction, amount, tendered, change, paidAt);
    }

    private void voidPayment(UUID paymentId) {
        jdbc.update("""
                INSERT INTO sale_payment_void (payment_id, company_id, actor, reason)
                VALUES (?, ?, 'suite:actor', 'suite: voided on purpose')
                """, paymentId, company);
    }

    private UUID customer() {
        var id = UUID.randomUUID();
        return TenantFixtures.insertCustomer(
                jdbc, company, id, "SR Customer " + id.toString().substring(0, 8));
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

    // ──────────────────────────────────────
    // assertions
    // ──────────────────────────────────────

    private static SalesPeriodCutBucketResponse bucket(SalesPeriodCutResponse response, String currency, UUID storeId) {
        var matching = response.buckets().stream()
                .filter(candidate -> candidate.currency().equals(currency)
                        && candidate.storeId().equals(storeId))
                .toList();
        assertThat(matching)
                .as("one bucket for (currency %s, store %s)", currency, storeId)
                .hasSize(1);
        return matching.get(0);
    }

    private static SalesPeriodCutTotalsResponse total(SalesPeriodCutResponse response, String currency) {
        var matching = response.totals().stream()
                .filter(candidate -> candidate.currency().equals(currency))
                .toList();
        assertThat(matching).as("one total for currency %s", currency).hasSize(1);
        return matching.get(0);
    }

    private static SalesPeriodCutPaymentResponse group(
            SalesPeriodCutBucketResponse bucket, UUID methodId, String direction) {
        var matching = bucket.payments().stream()
                .filter(candidate -> candidate.methodId().equals(methodId)
                        && candidate.direction().equals(direction))
                .toList();
        assertThat(matching)
                .as("one payment group for (method %s, direction %s)", methodId, direction)
                .hasSize(1);
        return matching.get(0);
    }
}
