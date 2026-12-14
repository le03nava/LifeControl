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
import com.lifecontrol.api.salesreport.dto.SalesByCustomerBucketResponse;
import com.lifecontrol.api.salesreport.dto.SalesByCustomerResponse;
import com.lifecontrol.api.salesreport.dto.SalesByCustomerTotalsResponse;
import com.lifecontrol.api.salesreport.dto.SalesPeriodCutTotalsResponse;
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
 * Verification of the read-only sales report by customer of {@code odd/tasks/sales-report-by-customer.md} —
 * {@code S1} to {@code S8} — against real PostgreSQL, with the migrations this API ships.
 *
 * <p><b>Why a database, and why not a mock.</b> The report groups the document's own money under the tenant's
 * row-level security, joins the customer name through {@code V106}'s composite pointer and reads
 * {@code sales_orders.order_date} as a business date. None of that is arithmetic this class could restate: the
 * fixture writes {@code sales_orders} rows the way production does — created in {@code PENDING} with their
 * history row, then moved to {@code COMPLETED} — so {@code ck_order_total} and the policies are the ones a real
 * write meets, and every figure is read back through {@code jdbc} or compared with the sibling report instead of
 * being computed here.</p>
 *
 * <p><b>What each case observes.</b> {@code S1} by
 * {@link #theEndpointAnswersTheWireContractForTheSalesRoleAndRefusesAnyOtherCaller()} (the path, its gate, its
 * JSON) and by {@link #twoCurrenciesAreTwoBucketSetsAndNeverOneTotal()}; {@code S2} by
 * {@link #onlyCompletedContributesMoneyAndADeletedOneStillCounts()}; {@code S3} by
 * {@link #newVersusReturningIsMeasuredAgainstTheRangeBoundary()},
 * {@link #theTwoEdgesOfTheRangeBelongToThePeriodAndAnInvertedRangeIsRefused()} and
 * {@link #anEmptyRangeIsA200WithEmptyLists()}; {@code S4} by
 * {@link #aCounterSaleIsItsOwnBucketAndNeverInsideACustomerBucket()} and
 * {@link #aDisabledCustomerStillResolvesTheirName()}; {@code S7} by
 * {@link #theBucketsAndCounterSalesReconcileWithTheOwnTotalsAndWithThePeriodCut()}; {@code S8} by
 * {@link #thePurchaseDatesAreLifetimeFactsNotTheRange()}; and the risk's tenant boundary by
 * {@link #anotherTenantsCustomersAndOrdersAppearNowhere()} in both directions.</p>
 *
 * <p><b>And one case that observes the annotation itself, not a clause.</b> Every other case runs inside the
 * test's transaction with the scope stated by hand, so all of them would stay green if
 * {@code @Transactional(readOnly = true)} were deleted from {@link SalesReportService#byCustomer} — measured by
 * the family's earlier suites. {@link #theAnnotationIsWhatPutsTheTenantScopeInTheSession()} runs with
 * {@code @Transactional(propagation = NOT_SUPPORTED)} and a <b>committed</b> tenant, so the rows are visible
 * <b>iff</b> {@code TenantScopeJpaTransactionManager#doBegin} installed the scope on the service's own
 * transaction; both the positive and the negative are asserted.</p>
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@DisplayName("Sales report — by customer (S1–S8)")
class SalesReportByCustomerIntegrationTest extends AbstractPostgresIntegrationTest {

    private static final String BASE_URL = "/api/companies/{companyId}/sales-reports/by-customer";

    /** The currency the fixture companies trade in unless a case states otherwise. */
    private static final String MXN = "MXN";

    /** The second currency of the one case that proves two currencies are never added together. */
    private static final String USD = "USD";

    /** The first and last business day of the range every case works in unless it says otherwise. */
    private static final LocalDate DEC_FIRST = LocalDate.of(2026, 12, 1);

    private static final LocalDate DEC_SEVENTH = LocalDate.of(2026, 12, 7);

    /**
     * The document sequence this suite states, one value per document: {@code uq_sales_orders_doc_identity} is
     * unique over {@code (company_id, doc_type, seq_period, seq_value)}, so one number for every order would be
     * refused by the schema instead of by the rule under test.
     */
    private static final AtomicLong SEQ = new AtomicLong();

    /**
     * The container's own login, used by the one case that commits its fixtures.
     *
     * <p>One {@code static final} pool for the class, never one per test method, for the reason the base class
     * states: a pool per lifecycle method exhausted the shared container's connections for unrelated suites.</p>
     */
    private static final DataSource CLEANUP = containerSuperuserPool();

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private SalesReportService reports;

    /**
     * The tenant's book, seeded through the production applier: since {@code V100} a transition into
     * {@code COMPLETED} posts an accounting fact, and the poster refuses a tenant with no rule instead of writing
     * nothing, so the fixtures write documents the way production does and the book is the same one a real company
     * receives.
     */
    @Autowired
    private StarterAccountingCatalogApplier starterCatalog;

    /** The tenant the current case trades in. */
    private UUID company;

    /**
     * The tenant the committing case wrote, so the teardown deletes exactly that one and every other case's
     * fixtures keep being rolled back with the test transaction.
     */
    private UUID committedCompany;

    @BeforeEach
    void authenticateAsAdmin() {
        RequestContextHolder.resetRequestAttributes();
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(new MockHttpServletRequest()));
        var identity = Jwt.withTokenValue("sales-by-customer-token")
                .header("alg", "none")
                .subject("suite:sales-by-customer")
                .claim("preferred_username", "suite:sales-by-customer")
                .claim("company_id", List.of(UUID.randomUUID().toString()))
                .build();
        SecurityContextHolder.getContext()
                .setAuthentication(
                        new JwtAuthenticationToken(identity, List.of(new SimpleGrantedAuthority("ROLE_lc-admin"))));
    }

    @AfterEach
    void unbindTheRequest() {
        RequestContextHolder.resetRequestAttributes();
        SecurityContextHolder.clearContext();
        TenantScope.clear();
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
    // S1/S3 — the endpoint, its gate and its range
    // ──────────────────────────────────────

    @Test
    @DisplayName("S1: the by-customer path answers the wire contract for lc-sales, with the counter sale apart, "
            + "and refuses every other caller")
    void theEndpointAnswersTheWireContractForTheSalesRoleAndRefusesAnyOtherCaller() throws Exception {
        var store = openBook("WIRE");
        var customer = newCustomer("SRC Wire");
        completed(store, "2026-12-02 10:00:00", customer, "100");
        completed(store, "2026-12-03 10:00:00", null, "40");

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
                .andExpect(jsonPath("$.buckets[0].customerId").value(customer.toString()))
                .andExpect(jsonPath("$.buckets[0].customerName").value("SRC Wire"))
                .andExpect(jsonPath("$.buckets[0].orderCount").value(1))
                .andExpect(jsonPath("$.buckets[0].deletedOrderCount").value(0))
                .andExpect(jsonPath("$.buckets[0].totalAmount").value(100.0))
                .andExpect(jsonPath("$.buckets[0].averageTicket").value(100.0))
                .andExpect(jsonPath("$.buckets[0].firstPurchase").value("2026-12-02"))
                .andExpect(jsonPath("$.buckets[0].lastPurchase").value("2026-12-02"))
                .andExpect(jsonPath("$.buckets[0].returning").value(false))
                .andExpect(jsonPath("$.counterSales", hasSize(1)))
                .andExpect(jsonPath("$.counterSales[0].currency").value(MXN))
                .andExpect(jsonPath("$.counterSales[0].orderCount").value(1))
                .andExpect(jsonPath("$.counterSales[0].deletedOrderCount").value(0))
                .andExpect(jsonPath("$.counterSales[0].totalAmount").value(40.0))
                .andExpect(jsonPath("$.counterSales[0].averageTicket").value(40.0))
                .andExpect(jsonPath("$.counterSales[0].customerName").doesNotExist())
                .andExpect(jsonPath("$.counterSales[0].customerId").doesNotExist())
                .andExpect(jsonPath("$.totals", hasSize(1)))
                .andExpect(jsonPath("$.totals[0].currency").value(MXN))
                .andExpect(jsonPath("$.totals[0].orderCount").value(2))
                .andExpect(jsonPath("$.totals[0].deletedOrderCount").value(0))
                .andExpect(jsonPath("$.totals[0].totalAmount").value(140.0))
                .andExpect(jsonPath("$.totals[0].averageTicket").value(70.0));

        mockMvc.perform(get(BASE_URL, company)
                        .with(caller(new String[] {"lc-readonly"}, "company_id", company.toString())))
                .andExpect(status().isForbidden());

        mockMvc.perform(get(BASE_URL, company)
                        .with(caller(
                                new String[] {"lc-sales"},
                                "company_id",
                                UUID.randomUUID().toString())))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("S3/S8: a customer whose first purchase is inside the range is new, one whose first completed "
            + "purchase predates it is returning, and an unfinished earlier order does not make them returning")
    void newVersusReturningIsMeasuredAgainstTheRangeBoundary() {
        var store = openBook("NEW-RET");
        var fresh = newCustomer("SRC Fresh");
        var loyal = newCustomer("SRC Loyal");
        var unfinished = newCustomer("SRC Unfinished");

        // Exactly on the inclusive edge of the range: the first purchase is not before from, so the customer is new.
        completed(store, "2026-12-01 00:00:00", fresh, "100");
        completed(store, "2026-11-20 10:00:00", loyal, "50");
        completed(store, "2026-12-03 10:00:00", loyal, "200");
        order(store, "2026-11-25 10:00:00", "PENDING", unfinished, "999");
        order(store, "2026-11-26 10:00:00", "CANCELLED", unfinished, "888");
        completed(store, "2026-12-04 10:00:00", unfinished, "300");

        var response = reports.byCustomer(company, DEC_FIRST, DEC_SEVENTH);

        var freshBucket = bucket(response, MXN, fresh);
        assertThat(freshBucket.returning())
                .as("a first purchase on the inclusive edge of the range is not before it, so the customer is new")
                .isFalse();
        assertThat(freshBucket.firstPurchase()).isEqualTo(LocalDate.of(2026, 12, 1));
        assertThat(freshBucket.lastPurchase()).isEqualTo(LocalDate.of(2026, 12, 1));

        var loyalBucket = bucket(response, MXN, loyal);
        assertThat(loyalBucket.returning())
                .as("a completed purchase before the range makes them returning")
                .isTrue();
        assertThat(loyalBucket.firstPurchase()).isEqualTo(LocalDate.of(2026, 11, 20));
        assertThat(loyalBucket.lastPurchase())
                .as("the last purchase is the customer's lifetime last, not the range's")
                .isEqualTo(LocalDate.of(2026, 12, 3));
        assertThat(loyalBucket.orderCount())
                .as("only the range's order is money")
                .isEqualTo(1);
        assertThat(loyalBucket.totalAmount()).isEqualByComparingTo("200");

        var unfinishedBucket = bucket(response, MXN, unfinished);
        assertThat(unfinishedBucket.returning())
                .as("a PENDING and a CANCELLED order before the range are not completed purchases")
                .isFalse();
        assertThat(unfinishedBucket.firstPurchase()).isEqualTo(LocalDate.of(2026, 12, 4));
        assertThat(unfinishedBucket.lastPurchase()).isEqualTo(LocalDate.of(2026, 12, 4));
        assertThat(unfinishedBucket.totalAmount())
                .as("the unfinished orders contribute no money")
                .isEqualByComparingTo("300");

        var openStart = reports.byCustomer(company, null, DEC_SEVENTH);
        assertThat(openStart.buckets())
                .as("with an open from the range starts at the beginning, so nobody returns to it")
                .isNotEmpty()
                .allSatisfy(candidate -> assertThat(candidate.returning()).isFalse());
    }

    @Test
    @DisplayName("S3: both range edges are inclusive, an absent bound is an open end, and an inverted range is a "
            + "400 naming both dates")
    void theTwoEdgesOfTheRangeBelongToThePeriodAndAnInvertedRangeIsRefused() throws Exception {
        var store = openBook("EDGES");
        var customer = newCustomer("SRC Edges");
        completed(store, "2026-12-01 00:00:00", customer, "10");
        completed(store, "2026-12-07 23:59:59", customer, "20");
        completed(store, "2026-11-30 23:59:59", customer, "40");
        completed(store, "2026-12-08 00:00:00", customer, "80");

        var range = reports.byCustomer(company, DEC_FIRST, DEC_SEVENTH);
        var bucket = bucket(range, MXN, customer);
        assertThat(bucket.orderCount())
                .as("from is inclusive from the first instant of its day and to through the last")
                .isEqualTo(2);
        assertThat(bucket.totalAmount()).isEqualByComparingTo("30");
        assertThat(bucket.firstPurchase())
                .as("the lifetime dates span outside the range on both sides")
                .isEqualTo(LocalDate.of(2026, 11, 30));
        assertThat(bucket.lastPurchase()).isEqualTo(LocalDate.of(2026, 12, 8));

        var openStart = reports.byCustomer(company, null, DEC_FIRST);
        assertThat(bucket(openStart, MXN, customer).totalAmount())
                .as("no from is an open start, so the sale of the day before is inside it too")
                .isEqualByComparingTo("50");
        var openEnd = reports.byCustomer(company, DEC_SEVENTH, null);
        assertThat(bucket(openEnd, MXN, customer).totalAmount())
                .as("no to is an open end, so the sale of the day after is inside it too")
                .isEqualByComparingTo("100");

        assertThatThrownBy(() -> reports.byCustomer(company, LocalDate.of(2026, 12, 31), DEC_FIRST))
                .isInstanceOf(InvalidSalesReportRangeException.class)
                .as("an IllegalArgumentException, which is the category the global handler answers with 400")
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
    @DisplayName("S3: an empty range is a 200 with empty lists, never a zero bucket")
    void anEmptyRangeIsA200WithEmptyLists() throws Exception {
        var store = openBook("EMPTY");
        var customer = newCustomer("SRC Empty");
        completed(store, "2026-11-02 10:00:00", customer, "100");

        var response = reports.byCustomer(company, LocalDate.of(2026, 1, 1), LocalDate.of(2026, 1, 31));

        assertThat(response.companyId()).isEqualTo(company);
        assertThat(response.from()).isEqualTo(LocalDate.of(2026, 1, 1));
        assertThat(response.to()).isEqualTo(LocalDate.of(2026, 1, 31));
        assertThat(response.buckets())
                .as("a period with no completed order states no bucket, never a 404 and never a zero row")
                .isEmpty();
        assertThat(response.counterSales()).isEmpty();
        assertThat(response.totals()).isEmpty();

        mockMvc.perform(get(BASE_URL, company)
                        .param("from", "2026-01-01")
                        .param("to", "2026-01-31")
                        .with(caller(new String[] {"lc-sales"}, "company_id", company.toString())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.buckets", hasSize(0)))
                .andExpect(jsonPath("$.counterSales", hasSize(0)))
                .andExpect(jsonPath("$.totals", hasSize(0)));
    }

    // ──────────────────────────────────────
    // S4/S5 — the counter sale is its own bucket
    // ──────────────────────────────────────

    @Test
    @DisplayName("S4/S5: a counter sale is its own bucket, carries no name or id, and is never folded into a "
            + "customer row")
    void aCounterSaleIsItsOwnBucketAndNeverInsideACustomerBucket() {
        var store = openBook("COUNTER");
        var customer = newCustomer("SRC Counter Customer");
        completed(store, "2026-12-02 10:00:00", customer, "100");
        completed(store, "2026-12-03 10:00:00", null, "60");
        order(store, "2026-12-04 10:00:00", "PENDING", null, "500");

        var response = reports.byCustomer(company, DEC_FIRST, DEC_SEVENTH);

        assertThat(response.buckets())
                .as("one bucket for the named customer only; the counter sale is not a customer")
                .singleElement()
                .satisfies(bucket -> {
                    assertThat(bucket.customerId()).isEqualTo(customer);
                    assertThat(bucket.orderCount())
                            .as("the counter sale is not inside this row")
                            .isEqualTo(1);
                    assertThat(bucket.totalAmount()).isEqualByComparingTo("100");
                });
        assertThat(response.counterSales())
                .as("one counter-sale bucket per currency, never carrying a name")
                .singleElement()
                .satisfies(counter -> {
                    assertThat(counter.currency()).isEqualTo(MXN);
                    assertThat(counter.orderCount()).isEqualTo(1);
                    assertThat(counter.deletedOrderCount()).isZero();
                    assertThat(counter.totalAmount()).isEqualByComparingTo("60");
                    assertThat(counter.averageTicket()).isEqualByComparingTo("60");
                });
        assertThat(total(response, MXN).orderCount()).isEqualTo(2);
        assertThat(total(response, MXN).totalAmount()).isEqualByComparingTo("160");
        assertThat(total(response, MXN).averageTicket()).isEqualByComparingTo("80");
    }

    // ──────────────────────────────────────
    // S1/S2 — only COMPLETED contributes, and a deleted one still counts
    // ──────────────────────────────────────

    @Test
    @DisplayName("S1/S2: only COMPLETED contributes money, a deleted completed order stays inside the sums and is "
            + "counted, and no other state appears")
    void onlyCompletedContributesMoneyAndADeletedOneStillCounts() {
        var store = openBook("STATES");
        var customer = newCustomer("SRC States");
        completed(store, "2026-12-02 10:00:00", customer, "100");
        completed(store, "2026-12-03 10:00:00", MXN, customer, "50", false);
        order(store, "2026-12-03 11:00:00", "PENDING", customer, "500");
        order(store, "2026-12-03 12:00:00", "CANCELLED", customer, "700");
        order(store, "2026-12-03 13:00:00", "DRAFT", customer, "300");
        order(store, "2026-12-03 14:00:00", "ACTIVE", customer, "200");
        completed(store, "2026-12-04 10:00:00", null, "40");
        order(store, "2026-12-04 11:00:00", "PENDING", null, "800");

        var response = reports.byCustomer(company, DEC_FIRST, DEC_SEVENTH);

        var bucket = bucket(response, MXN, customer);
        assertThat(bucket.orderCount())
                .as("two completed orders; no other state counts")
                .isEqualTo(2);
        assertThat(bucket.deletedOrderCount())
                .as("the logically deleted one is counted, not hidden")
                .isEqualTo(1);
        assertThat(bucket.totalAmount())
                .as("a deleted order did not un-take its money")
                .isEqualByComparingTo("150");
        assertThat(bucket.averageTicket()).isEqualByComparingTo("75");
        assertThat(response.counterSales()).singleElement().satisfies(counter -> {
            assertThat(counter.orderCount()).isEqualTo(1);
            assertThat(counter.totalAmount()).isEqualByComparingTo("40");
        });
        assertThat(total(response, MXN).orderCount()).isEqualTo(3);
        assertThat(total(response, MXN).deletedOrderCount()).isEqualTo(1);
        assertThat(total(response, MXN).totalAmount()).isEqualByComparingTo("190");
    }

    // ──────────────────────────────────────
    // S1 — currencies, and the deterministic order of the buckets
    // ──────────────────────────────────────

    @Test
    @DisplayName("S1: two currencies are two bucket sets and two totals, one customer buying in both gets one "
            + "bucket per currency, and the order is deterministic")
    void twoCurrenciesAreTwoBucketSetsAndNeverOneTotal() {
        var store = openBook("CURRENCY");
        addCurrency(USD);
        var ana = newCustomer("SRC Ana");
        var beto = newCustomer("SRC Beto");
        var carla = newCustomer("SRC Carla");

        completed(store, "2026-12-02 10:00:00", ana, "100");
        completed(store, "2026-12-03 10:00:00", beto, "250");
        completed(store, "2026-12-04 10:00:00", carla, "250");
        operateIn(USD);
        completed(store, "2026-12-05 10:00:00", USD, ana, "200", true);
        completed(store, "2026-12-06 10:00:00", USD, null, "70", true);

        var response = reports.byCustomer(company, DEC_FIRST, DEC_SEVENTH);

        assertThat(response.buckets())
                .as("one bucket per (currency, customer), ordered by currency, total desc, name asc")
                .extracting(SalesByCustomerBucketResponse::currency, SalesByCustomerBucketResponse::customerId)
                .containsExactly(tuple(MXN, beto), tuple(MXN, carla), tuple(MXN, ana), tuple(USD, ana));
        assertThat(response.buckets().stream()
                        .filter(candidate -> candidate.customerId().equals(ana))
                        .toList())
                .as("the same customer buying in two currencies is one bucket per currency, never one merged row")
                .extracting(SalesByCustomerBucketResponse::currency)
                .containsExactly(MXN, USD);
        assertThat(response.totals())
                .extracting(SalesByCustomerTotalsResponse::currency)
                .containsExactly(MXN, USD);
        assertThat(total(response, MXN).totalAmount()).isEqualByComparingTo("600");
        assertThat(total(response, MXN).orderCount()).isEqualTo(3);
        assertThat(total(response, USD).totalAmount()).isEqualByComparingTo("270");
        assertThat(total(response, USD).orderCount()).isEqualTo(2);
        assertThat(response.totals())
                .as("no total adds two currencies together, because there is no exchange rate")
                .allSatisfy(total -> assertThat(total.totalAmount()).isNotEqualByComparingTo("870"));
        assertThat(response.counterSales()).singleElement().satisfies(counter -> {
            assertThat(counter.currency()).isEqualTo(USD);
            assertThat(counter.totalAmount()).isEqualByComparingTo("70");
        });
    }

    // ──────────────────────────────────────
    // S7 — the buckets reconcile with the totals, and the totals with the period cut
    // ──────────────────────────────────────

    @Test
    @DisplayName("S7: per currency the buckets plus the counter-sale bucket equal the report's own total, and "
            + "those totals equal the period cut's for the same range")
    void theBucketsAndCounterSalesReconcileWithTheOwnTotalsAndWithThePeriodCut() {
        var store = openBook("RECONCILE");
        addCurrency(USD);
        var ana = newCustomer("SRC Rec Ana");
        var beto = newCustomer("SRC Rec Beto");
        completed(store, "2026-12-02 10:00:00", ana, "100");
        completed(store, "2026-12-03 10:00:00", MXN, ana, "50", false);
        completed(store, "2026-12-03 11:00:00", beto, "75.5");
        completed(store, "2026-12-04 10:00:00", null, "60");
        completed(store, "2026-12-04 11:00:00", MXN, null, "25", false);
        // Non-completed orders must not move either report. They are written while the company still operates in
        // MXN, because the currency of a document is the company's at the moment it is written.
        order(store, "2026-12-04 12:00:00", "PENDING", MXN, null, "999");
        order(store, "2026-12-04 13:00:00", "CANCELLED", MXN, null, "888");
        operateIn(USD);
        completed(store, "2026-12-05 10:00:00", USD, ana, "200", true);
        completed(store, "2026-12-06 10:00:00", USD, null, "30", true);

        var byCustomer = reports.byCustomer(company, DEC_FIRST, DEC_SEVENTH);
        var periodCut = reports.periodCut(company, DEC_FIRST, DEC_SEVENTH);

        assertThat(byCustomer.totals())
                .extracting(SalesByCustomerTotalsResponse::currency)
                .containsExactly(MXN, USD);

        for (var currencyTotal : byCustomer.totals()) {
            var currency = currencyTotal.currency();
            var customerBuckets = byCustomer.buckets().stream()
                    .filter(candidate -> candidate.currency().equals(currency))
                    .toList();
            var counter = byCustomer.counterSales().stream()
                    .filter(candidate -> candidate.currency().equals(currency))
                    .toList();
            assertThat(counter)
                    .as("at most one counter-sale bucket per currency")
                    .hasSizeLessThanOrEqualTo(1);
            var counterAmount =
                    counter.isEmpty() ? BigDecimal.ZERO : counter.get(0).totalAmount();
            var counterCount = counter.isEmpty() ? 0L : counter.get(0).orderCount();
            var counterDeleted = counter.isEmpty() ? 0L : counter.get(0).deletedOrderCount();

            assertThat(sum(customerBuckets.stream()
                                    .map(SalesByCustomerBucketResponse::totalAmount)
                                    .toList())
                            .add(counterAmount))
                    .as("the buckets plus the counter-sale bucket of %s are its own total", currency)
                    .isEqualByComparingTo(currencyTotal.totalAmount());
            assertThat(customerBuckets.stream()
                                    .mapToLong(SalesByCustomerBucketResponse::orderCount)
                                    .sum()
                            + counterCount)
                    .isEqualTo(currencyTotal.orderCount());
            assertThat(customerBuckets.stream()
                                    .mapToLong(SalesByCustomerBucketResponse::deletedOrderCount)
                                    .sum()
                            + counterDeleted)
                    .isEqualTo(currencyTotal.deletedOrderCount());

            var cutTotals = periodCut.totals().stream()
                    .filter(candidate -> candidate.currency().equals(currency))
                    .toList();
            assertThat(cutTotals).as("the period cut has the same currency").hasSize(1);
            assertThat(currencyTotal.totalAmount())
                    .as("the two reports reconcile on the document's own money per currency")
                    .isEqualByComparingTo(cutTotals.get(0).totalAmount());
            assertThat(currencyTotal.orderCount()).isEqualTo(cutTotals.get(0).orderCount());
            assertThat(currencyTotal.deletedOrderCount())
                    .isEqualTo(cutTotals.get(0).deletedOrderCount());
        }

        assertThat(periodCut.totals())
                .extracting(SalesPeriodCutTotalsResponse::currency)
                .containsExactlyElementsOf(byCustomer.totals().stream()
                        .map(SalesByCustomerTotalsResponse::currency)
                        .toList());
        assertThat(total(byCustomer, MXN).totalAmount()).isEqualByComparingTo("310.5");
        assertThat(total(byCustomer, USD).totalAmount()).isEqualByComparingTo("230");
    }

    // ──────────────────────────────────────
    // S8/S4 — lifetime dates, and a disabled customer's name
    // ──────────────────────────────────────

    @Test
    @DisplayName("S8: firstPurchase and lastPurchase are the customer's lifetime facts across all their "
            + "completed orders, not the range's own min and max")
    void thePurchaseDatesAreLifetimeFactsNotTheRange() {
        var store = openBook("LIFETIME");
        var customer = newCustomer("SRC Lifetime");
        order(store, "2026-09-01 10:00:00", "PENDING", customer, "999");
        completed(store, "2026-10-05 10:00:00", customer, "10");
        completed(store, "2026-12-03 10:00:00", customer, "100");
        completed(store, "2026-12-20 10:00:00", customer, "20");

        var bucket = bucket(reports.byCustomer(company, DEC_FIRST, DEC_SEVENTH), MXN, customer);

        assertThat(bucket.orderCount())
                .as("only the range's completed order is money")
                .isEqualTo(1);
        assertThat(bucket.totalAmount()).isEqualByComparingTo("100");
        assertThat(bucket.firstPurchase())
                .as("a completed purchase before the range, never the pending one further back")
                .isEqualTo(LocalDate.of(2026, 10, 5));
        assertThat(bucket.lastPurchase())
                .as("a completed purchase after the range is still their last purchase")
                .isEqualTo(LocalDate.of(2026, 12, 20));
        assertThat(bucket.returning()).isTrue();
    }

    @Test
    @DisplayName("S4: a disabled customer still resolves their name rather than disappearing or turning null")
    void aDisabledCustomerStillResolvesTheirName() {
        var store = openBook("DISABLED");
        var customer = newCustomer("SRC Retired");
        completed(store, "2026-12-02 10:00:00", customer, "100");
        jdbc.update("UPDATE customers SET enabled = false WHERE id = ? AND company_id = ?", customer, company);

        var bucket = bucket(reports.byCustomer(company, DEC_FIRST, DEC_SEVENTH), MXN, customer);

        assertThat(bucket.customerName())
                .as("retiring a customer is not forgetting who bought")
                .isEqualTo("SRC Retired");
        assertThat(bucket.totalAmount()).isEqualByComparingTo("100");
    }

    // ──────────────────────────────────────
    // Risk 2 — the tenant boundary, in both directions
    // ──────────────────────────────────────

    @Test
    @DisplayName("Risk 2: another tenant's orders and customers appear nowhere, in either direction")
    void anotherTenantsCustomersAndOrdersAppearNowhere() {
        var mineStore = openBook("TENANT-MINE");
        var mineCompany = company;
        var mineCustomer = newCustomer("SRC Mine");
        completed(mineStore, "2026-12-02 10:00:00", mineCustomer, "100");

        var theirsStore = openBook("TENANT-THEIRS");
        var theirsCompany = company;
        var theirsCustomer = newCustomer("SRC Theirs");
        completed(theirsStore, "2026-12-03 10:00:00", theirsCustomer, "2000");
        completed(theirsStore, "2026-12-04 10:00:00", null, "700");

        TenantFixtures.stateTenantWithinTheOpenTransaction(mineCompany, jdbc);
        company = mineCompany;

        var response = reports.byCustomer(mineCompany, DEC_FIRST, DEC_SEVENTH);

        assertThat(response.buckets())
                .as("the other tenant's customer is not a bucket of this company's report")
                .extracting(SalesByCustomerBucketResponse::customerId, SalesByCustomerBucketResponse::customerName)
                .containsExactly(tuple(mineCustomer, "SRC Mine"))
                .doesNotContain(tuple(theirsCustomer, "SRC Theirs"));
        assertThat(response.counterSales())
                .as("the other tenant's counter sale is not this company's counter sale")
                .isEmpty();
        assertThat(response.totals()).singleElement().satisfies(total -> {
            assertThat(total.currency()).isEqualTo(MXN);
            assertThat(total.orderCount()).isEqualTo(1);
            assertThat(total.totalAmount()).isEqualByComparingTo("100");
        });

        // The other direction: ask for this company while the transaction states the other one. Zero rows is the
        // only acceptable answer, and the customers join is filtered by the same policy.
        TenantFixtures.stateTenantWithinTheOpenTransaction(theirsCompany, jdbc);
        company = theirsCompany;
        var forMineUnderTheirScope = reports.byCustomer(mineCompany, DEC_FIRST, DEC_SEVENTH);
        assertThat(forMineUnderTheirScope.buckets()).isEmpty();
        assertThat(forMineUnderTheirScope.counterSales()).isEmpty();
        assertThat(forMineUnderTheirScope.totals()).isEmpty();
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
     * {@link SalesReportService#byCustomer} and every other case still reads the connection the fixture already
     * scoped. Here there is no ambient transaction, nothing states a session setting by hand, and the only thing
     * carrying the tenant is the thread-local {@link TenantScope}. The rows are committed, so a fresh connection
     * is the only way to see them: the read is non-empty <b>iff</b>
     * {@code TenantScopeJpaTransactionManager#doBegin} called {@code set_tenant_scope} on the transaction's own
     * connection. Both directions are asserted: the same read with the scope set is non-empty, and with the scope
     * cleared it is three empty lists — a positive without the negative proves nothing.</p>
     */
    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    @DisplayName("S1/Risk 2: outside an ambient transaction the service's own read-only transaction installs the "
            + "tenant scope")
    void theAnnotationIsWhatPutsTheTenantScopeInTheSession() {
        var sale = commitAReport("SCOPE");
        var tenant = committedCompany;

        // Only the holder the request filter states. No fixture-stated session and no ambient transaction:
        // whatever makes these rows visible has to be the service's own boundary.
        TenantScope.set(tenant, null);
        try {
            var response = reports.byCustomer(tenant, DEC_FIRST, DEC_SEVENTH);

            assertThat(response.buckets())
                    .as("a report read with no scope comes back empty and looks like a period with no customers "
                            + "(ADR-0008 decision 9), so a non-empty answer proves doBegin installed the tenant")
                    .extracting(SalesByCustomerBucketResponse::customerId)
                    .containsExactly(sale.customerId());
            assertThat(response.totals())
                    .extracting(SalesByCustomerTotalsResponse::currency)
                    .containsExactly(MXN);
            assertThat(total(response, MXN).totalAmount()).isEqualByComparingTo("100");
        } finally {
            TenantScope.clear();
            var withoutTheScope = reports.byCustomer(tenant, DEC_FIRST, DEC_SEVENTH);
            assertThat(withoutTheScope.buckets())
                    .as("and with no scope stated anywhere the same report is empty: the two halves are the proof")
                    .isEmpty();
            assertThat(withoutTheScope.counterSales()).isEmpty();
            assertThat(withoutTheScope.totals()).isEmpty();
        }
    }

    // ──────────────────────────────────────
    // fixtures: the caller
    // ──────────────────────────────────────

    /** A caller with the given roles and claim pairs, as a real JWT in the security context. */
    private RequestPostProcessor caller(String[] roles, Object... claimPairs) {
        var token = Jwt.withTokenValue("sales-by-customer-http-token")
                .header("alg", "RS256")
                .subject("suite:sales-by-customer");
        for (var index = 0; index < claimPairs.length; index += 2) {
            token = token.claim((String) claimPairs[index], claimPairs[index + 1]);
        }
        var authorities = Arrays.stream(roles)
                .map(role -> new SimpleGrantedAuthority("ROLE_" + role))
                .toArray(SimpleGrantedAuthority[]::new);
        return jwt().jwt(token.build()).authorities(authorities);
    }

    // ──────────────────────────────────────
    // fixtures: the tenant, its store and its customers
    // ──────────────────────────────────────

    /** A company with its book, its store tree and one store. */
    private UUID openBook(String tag) {
        company = UUID.randomUUID();
        TenantFixtures.stateTenantWithinTheOpenTransaction(company, jdbc);
        jdbc.update(
                "INSERT INTO companies (id, company_key, company_name, rfc, currency) VALUES (?, ?, ?, ?, ?)",
                company,
                "SRC-" + tag + "-" + company.toString().substring(0, 8),
                "SRC Company " + tag,
                "SRC" + company.toString().replace("-", "").substring(0, 10).toUpperCase(),
                MXN);
        starterCatalog.applyTo(company);
        seedHierarchy();
        return newStore(tag);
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
                VALUES (?, ?, ?, ?, 'SRC Region')
                """, region, company, companyCountry, region.toString().substring(0, 6));
        var zone = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO company_zones (id, company_id, company_region_id, zone_code, zone_name)
                VALUES (?, ?, ?, ?, 'SRC Zone')
                """, zone, company, region, zone.toString().substring(0, 6));
    }

    /** One store of the company every document of the case names. */
    private UUID newStore(String tag) {
        var store = UUID.randomUUID();
        var companyZone = jdbc.queryForObject("SELECT id FROM company_zones WHERE company_id = ?", UUID.class, company);
        jdbc.update(
                "INSERT INTO company_stores (id, company_id, company_zone_id, store_name, enabled)"
                        + " VALUES (?, ?, ?, ?, true)",
                store,
                company,
                companyZone,
                "SRC Store " + tag);
        return store;
    }

    /** One customer of the company every document of the case names, through the one customer fixture. */
    private UUID newCustomer(String name) {
        var id = UUID.randomUUID();
        return TenantFixtures.insertCustomer(jdbc, company, id, name);
    }

    /**
     * The company's operating currency, which {@code sales_order_currency_from_company} polices on every document:
     * the USD document of the currency case is accepted only because its company traded in USD when it was
     * written.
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
    // fixtures: the documents
    // ──────────────────────────────────────

    /** One completed sale in the suite's currency, enabled. */
    private UUID completed(UUID storeId, String orderDate, UUID customerId, String total) {
        return completed(storeId, orderDate, MXN, customerId, total, true);
    }

    /** One completed sale in a stated currency, enabled or logically deleted. */
    private UUID completed(
            UUID storeId, String orderDate, String currency, UUID customerId, String total, boolean enabled) {
        var order = order(storeId, orderDate, "PENDING", currency, customerId, total, enabled);
        transition(order, "PENDING", "COMPLETED", orderDate);
        return order;
    }

    /** One document in any other state, in the suite's currency, enabled. */
    private UUID order(UUID storeId, String orderDate, String status, UUID customerId, String total) {
        return order(storeId, orderDate, status, MXN, customerId, total, true);
    }

    /** One document in any other state, in a stated currency, enabled. */
    private UUID order(UUID storeId, String orderDate, String status, String currency, UUID customerId, String total) {
        return order(storeId, orderDate, status, currency, customerId, total, true);
    }

    /**
     * One document in {@code PENDING} with its creation history row and its four parts stated so
     * {@code ck_order_total} holds: {@code subtotal = total} and no discount, tax or rounding, because this report
     * reads the document's own {@code total_amount} and never a line.
     */
    private UUID order(
            UUID storeId,
            String orderDate,
            String status,
            String currency,
            UUID customerId,
            String total,
            boolean enabled) {
        var id = UUID.randomUUID();
        var number = "SRC-" + String.format("%06d", SEQ.incrementAndGet());
        jdbc.update(
                """
                INSERT INTO sales_orders
                    (id, order_number, customer_id, company_store_id, order_date, status, company_id, doc_type,
                     seq_period, seq_value, doc_number, currency, subtotal, discount_total, tax_total,
                     rounding_adjustment, total_amount, enabled)
                VALUES (?, ?, ?, ?, ?::timestamp, ?, ?, 'SALES_ORDER', '202612', ?, ?, ?::char(3), ?::numeric,
                        0, 0, 0, ?::numeric, ?)
                """,
                id,
                number,
                customerId,
                storeId,
                orderDate,
                status,
                company,
                SEQ.incrementAndGet(),
                number,
                currency,
                total,
                total,
                enabled);
        recordCreation(id, status, orderDate);
        return id;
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

    /**
     * Writes one whole tenant with one shop, one customer and one completed sale, and <b>commits it</b>, for the
     * one case that must read it from its own transaction.
     */
    private CommittedSale commitAReport(String tag) {
        var tenant = UUID.randomUUID();
        company = tenant;
        committedCompany = tenant;
        return TenantFixtures.inTenant(tenant, () -> {
            jdbc.update(
                    "INSERT INTO companies (id, company_key, company_name, rfc, currency) VALUES (?, ?, ?, ?, ?)",
                    tenant,
                    "SRC-" + tag + "-" + tenant.toString().substring(0, 8),
                    "SRC Company " + tag,
                    "SRC" + tenant.toString().replace("-", "").substring(0, 10).toUpperCase(),
                    MXN);
            starterCatalog.applyTo(tenant);
            seedHierarchy();
            var store = newStore(tag);
            var customer = newCustomer("SRC " + tag);
            completed(store, "2026-12-02 10:00:00", customer, "100");
            return new CommittedSale(customer, store);
        });
    }

    /** The two rows the committing case needs back to assert them. */
    private record CommittedSale(UUID customerId, UUID store) {}

    /**
     * Deletes everything {@link #commitAReport} wrote, through the container's own login.
     *
     * <p>It is the same one-transaction {@code SET LOCAL session_replication_role = replica} that
     * {@code AbstractPostgresIntegrationTest#deleteSalePayments} documents: {@code status_transition} is
     * append-only by trigger, the armed tables are filtered by policies the application role cannot bypass, and
     * the setting dies at {@code COMMIT} on a connection only this helper uses.</p>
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
    // assertions
    // ──────────────────────────────────────

    private static SalesByCustomerBucketResponse bucket(
            SalesByCustomerResponse response, String currency, UUID customerId) {
        var matching = response.buckets().stream()
                .filter(candidate -> candidate.currency().equals(currency)
                        && candidate.customerId().equals(customerId))
                .toList();
        assertThat(matching)
                .as("one bucket for (currency %s, customer %s)", currency, customerId)
                .hasSize(1);
        return matching.get(0);
    }

    private static SalesByCustomerTotalsResponse total(SalesByCustomerResponse response, String currency) {
        var matching = response.totals().stream()
                .filter(candidate -> candidate.currency().equals(currency))
                .toList();
        assertThat(matching).as("one total for currency %s", currency).hasSize(1);
        return matching.get(0);
    }

    private static BigDecimal sum(List<BigDecimal> values) {
        return values.stream().filter(Objects::nonNull).reduce(BigDecimal.ZERO, BigDecimal::add);
    }
}
