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
import com.lifecontrol.api.salesreport.dto.SalesPeriodCutTotalsResponse;
import com.lifecontrol.api.salesreport.dto.SalesShiftCutBucketResponse;
import com.lifecontrol.api.salesreport.dto.SalesShiftCutMisplacedOrderResponse;
import com.lifecontrol.api.salesreport.dto.SalesShiftCutResponse;
import com.lifecontrol.api.salesreport.dto.SalesShiftCutUnassignedResponse;
import com.lifecontrol.api.salesreport.exception.InvalidSalesReportRangeException;
import com.lifecontrol.api.salesreport.service.SalesReportService;
import com.lifecontrol.api.support.AbstractPostgresIntegrationTest;
import com.lifecontrol.api.support.TenantFixtures;
import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalDateTime;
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
 * Verification of the period cut at the shift grain of {@code odd/tasks/sales-report-period-cut-by-shift.md} —
 * {@code S1} to {@code S9} — against real PostgreSQL, with the migrations this API ships.
 *
 * <p><b>Why a database, and why not a mock.</b> The report joins {@code sales_orders.shift_id} to
 * {@code shifts} through the document's own store — {@code shifts} carries no {@code company_id} and answers to no
 * row-level policy of its own ({@code V1:448-458}, {@code V53:108-144}) — and groups the document's own money
 * under the tenant's row-level security. None of that is arithmetic this class could restate: the fixture writes
 * documents the way production does and reads the numbers back through the sibling report instead of computing
 * them here.</p>
 *
 * <p><b>What each case observes.</b> {@code S1} and the gate by
 * {@link #theEndpointAnswersTheWireContractForTheSalesRoleAndRefusesAnyOtherCaller()}; {@code S2} by
 * {@link #aSaleInItsOwnStoresShiftLandsInThatShiftsBucketWithTheStoreBucketsMoney()}; {@code S3} by
 * {@link #theShiftIsItsIdAndOpenedAtAndWhoOpenedItIsNeverTheKey()}; {@code S4} by
 * {@link #aDocumentWithNoShiftIsCountedAndIsInNoBucket()}; {@code S5} by
 * {@link #aShiftOfAnotherStoreIsNamedAndInNeitherStoresBucket()}; {@code S6} by
 * {@link #theStoreCutIsUntouchedAndTheShiftGrainReconcilesWithIt()}; {@code S8} by
 * {@link #twoCurrenciesAreNeverSummedAndAnEmptyRangeIsA200WithNoBuckets()}; and the risk's tenant boundary by
 * {@link #anotherTenantsShiftsAndMoneyAppearNowhere()} in both directions.</p>
 *
 * <p><b>And one case that observes the annotation itself, not a clause.</b> Every other case runs inside the
 * test's transaction with the scope stated by hand, so all of them would stay green if
 * {@code @Transactional(readOnly = true)} were deleted from {@link SalesReportService#shiftCut} — measured by the
 * family's earlier suites. {@link #theAnnotationIsWhatPutsTheTenantScopeInTheSession()} runs with
 * {@code @Transactional(propagation = NOT_SUPPORTED)} and a <b>committed</b> tenant, so the rows are visible
 * <b>iff</b> {@code TenantScopeJpaTransactionManager#doBegin} installed the scope on the service's own
 * transaction.</p>
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@DisplayName("Sales period cut — by shift (S1–S9)")
class SalesReportShiftCutIntegrationTest extends AbstractPostgresIntegrationTest {

    private static final String BASE_URL = "/api/companies/{companyId}/sales-reports/period-cut-by-shift";

    private static final String STORE_CUT_URL = "/api/companies/{companyId}/sales-reports/period-cut";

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
     * nothing, so the fixtures write documents the way production does.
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
        var identity = Jwt.withTokenValue("sales-shift-cut-token")
                .header("alg", "none")
                .subject("suite:sales-shift-cut")
                .claim("preferred_username", "suite:sales-shift-cut")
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
    // S1/S7 — the endpoint, its gate and its range
    // ──────────────────────────────────────

    @Test
    @DisplayName("S1: the shift path answers the wire contract for lc-sales and refuses every other caller")
    void theEndpointAnswersTheWireContractForTheSalesRoleAndRefusesAnyOtherCaller() throws Exception {
        var store = openBook("WIRE");
        var shift = newShift(store, "2026-12-02 08:00:00", "OPEN", "suite:opener");
        completed(store, "2026-12-02 10:00:00", MXN, "100", "0", "16", "0", "116", shift);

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
                .andExpect(jsonPath("$.buckets[0].storeId").value(store.toString()))
                .andExpect(jsonPath("$.buckets[0].shiftId").value(shift.toString()))
                .andExpect(jsonPath("$.buckets[0].openedAt").value("2026-12-02T08:00:00"))
                .andExpect(jsonPath("$.buckets[0].orderCount").value(1))
                .andExpect(jsonPath("$.buckets[0].totalAmount").value(116.0))
                .andExpect(jsonPath("$.totals", hasSize(1)))
                .andExpect(jsonPath("$.totals[0].currency").value(MXN))
                .andExpect(jsonPath("$.totals[0].totalAmount").value(116.0))
                .andExpect(jsonPath("$.ordersWithoutShift", hasSize(0)))
                .andExpect(jsonPath("$.misplacedShiftOrders", hasSize(0)));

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

    @Test
    @DisplayName("S1: an inverted range is a 400 naming both dates, on the path and on the service")
    void anInvertedRangeIsA400ThatNamesBothValues() throws Exception {
        openBook("RANGE");

        assertThatThrownBy(() -> reports.shiftCut(company, LocalDate.of(2026, 12, 31), LocalDate.of(2026, 12, 1)))
                .isInstanceOf(InvalidSalesReportRangeException.class);

        mockMvc.perform(get(BASE_URL, company)
                        .param("from", "2026-12-31")
                        .param("to", "2026-12-01")
                        .with(caller(new String[] {"lc-admin"}, "company_id", company.toString())))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("2026-12-31")))
                .andExpect(jsonPath("$.message").value(containsString("2026-12-01")));
    }

    // ──────────────────────────────────────
    // S2 — the shift bucket and its money
    // ──────────────────────────────────────

    @Test
    @DisplayName("S2: a sale in its own store's shift lands in that shift's bucket with the same money the "
            + "store bucket carries for it")
    void aSaleInItsOwnStoresShiftLandsInThatShiftsBucketWithTheStoreBucketsMoney() {
        var store = openBook("MONEY");
        var shift = newShift(store, "2026-12-02 08:00:00", "CLOSED", "suite:opener");
        completed(store, "2026-12-02 10:00:00", MXN, "100", "10", "14.4", "0.6", "105", shift);
        completed(store, "2026-12-02 11:00:00", MXN, "50", "0", "8", "0", "58", shift);
        completedDeleted(store, "2026-12-02 12:00:00", shift);

        var shiftCut = reports.shiftCut(company, DEC_FIRST, DEC_SEVENTH);
        var storeCut = reports.periodCut(company, DEC_FIRST, DEC_SEVENTH);

        assertThat(shiftCut.buckets()).hasSize(1);
        var bucket = shiftCut.buckets().get(0);
        var storeBucket = storeCut.buckets().get(0);

        assertThat(bucket.shiftId()).isEqualTo(shift);
        assertThat(bucket.openedAt()).isEqualTo(LocalDateTime.of(2026, 12, 2, 8, 0));
        assertThat(bucket.currency()).isEqualTo(storeBucket.currency());
        assertThat(bucket.storeId()).isEqualTo(storeBucket.storeId());
        assertThat(bucket.orderCount()).isEqualTo(storeBucket.orderCount());
        assertThat(bucket.deletedOrderCount()).isEqualTo(storeBucket.deletedOrderCount());
        assertThat(bucket.subtotal()).isEqualByComparingTo(storeBucket.subtotal());
        assertThat(bucket.discountTotal()).isEqualByComparingTo(storeBucket.discountTotal());
        assertThat(bucket.taxTotal()).isEqualByComparingTo(storeBucket.taxTotal());
        assertThat(bucket.roundingAdjustment()).isEqualByComparingTo(storeBucket.roundingAdjustment());
        assertThat(bucket.totalAmount()).isEqualByComparingTo(storeBucket.totalAmount());
        assertThat(bucket.averageTicket()).isEqualByComparingTo(storeBucket.averageTicket());
        assertThat(bucket.totalAmount())
                .as("105 + 58 plus the logically deleted 25, which did not un-take its money")
                .isEqualByComparingTo("188");
    }

    // ──────────────────────────────────────
    // S3 — the shift identity
    // ──────────────────────────────────────

    @Test
    @DisplayName("S3: the shift is its id and opened_at; who opened it is never the key, and a closed shift still "
            + "reports its takings")
    void theShiftIsItsIdAndOpenedAtAndWhoOpenedItIsNeverTheKey() {
        var store = openBook("IDENTITY");
        var morning = newShift(store, "2026-12-02 08:00:00", "CLOSED", "suite:same-opener");
        var evening = newShift(store, "2026-12-02 16:00:00", "OPEN", "suite:same-opener");
        completed(store, "2026-12-02 09:00:00", MXN, "100", "0", "0", "0", "100", morning);
        completed(store, "2026-12-02 17:00:00", MXN, "40", "0", "0", "0", "40", evening);

        var response = reports.shiftCut(company, DEC_FIRST, DEC_SEVENTH);

        assertThat(response.buckets())
                .as("one bucket per shift of the store, even with one opener for both")
                .extracting(SalesShiftCutBucketResponse::shiftId)
                .containsExactly(morning, evening);
        assertThat(bucket(response, morning).openedAt()).isEqualTo(LocalDateTime.of(2026, 12, 2, 8, 0));
        assertThat(bucket(response, evening).openedAt()).isEqualTo(LocalDateTime.of(2026, 12, 2, 16, 0));
        assertThat(bucket(response, morning).totalAmount())
                .as("a closed shift is exactly the shift whose takings are being read, so it reports them")
                .isEqualByComparingTo("100");
        assertThat(bucket(response, evening).totalAmount()).isEqualByComparingTo("40");
    }

    // ──────────────────────────────────────
    // S4 — the document with no shift
    // ──────────────────────────────────────

    @Test
    @DisplayName("S4: a document with no shift is counted in ordersWithoutShift and is in no bucket at all")
    void aDocumentWithNoShiftIsCountedAndIsInNoBucket() {
        var store = openBook("UNSHIFTED");
        var shift = newShift(store, "2026-12-02 08:00:00", "OPEN", "suite:opener");
        completed(store, "2026-12-02 10:00:00", MXN, "100", "0", "0", "0", "100", shift);
        completed(store, "2026-12-03 10:00:00", MXN, "30", "0", "0", "0", "30", null);
        completed(store, "2026-12-03 11:00:00", MXN, "20", "0", "0", "0", "20", null);

        var response = reports.shiftCut(company, DEC_FIRST, DEC_SEVENTH);

        assertThat(response.buckets())
                .as("a bucket whose shift is null would read like a value, so there is none")
                .extracting(SalesShiftCutBucketResponse::shiftId)
                .containsExactly(shift);
        assertThat(response.buckets())
                .allSatisfy(bucket -> assertThat(bucket.shiftId()).isNotNull());
        assertThat(response.ordersWithoutShift()).hasSize(1);
        var unassigned = response.ordersWithoutShift().get(0);
        assertThat(unassigned.currency()).isEqualTo(MXN);
        assertThat(unassigned.storeId()).isEqualTo(store);
        assertThat(unassigned.orderCount()).isEqualTo(2);
        assertThat(unassigned.totalAmount()).isEqualByComparingTo("50");
        assertThat(response.misplacedShiftOrders()).isEmpty();
    }

    // ──────────────────────────────────────
    // S5 — the shift of another store
    // ──────────────────────────────────────

    @Test
    @DisplayName("S5: a document whose shift belongs to another store is named in misplacedShiftOrders and is in "
            + "neither store's shift bucket")
    void aShiftOfAnotherStoreIsNamedAndInNeitherStoresBucket() {
        var mine = openBook("OWN");
        var outer = newStore("OUTER");
        var theirShift = newShift(outer, "2026-12-02 08:00:00", "OPEN", "suite:opener");
        var myShift = newShift(mine, "2026-12-02 08:00:00", "OPEN", "suite:opener");
        completed(mine, "2026-12-02 10:00:00", MXN, "100", "0", "0", "0", "100", myShift);
        var misplacedOrder = completed(mine, "2026-12-02 11:00:00", MXN, "70", "0", "0", "0", "70", theirShift);
        completed(outer, "2026-12-02 12:00:00", MXN, "25", "0", "0", "0", "25", theirShift);

        var response = reports.shiftCut(company, DEC_FIRST, DEC_SEVENTH);

        assertThat(response.buckets())
                .as("only the shift of a document's own store is a bucket; the misattributed 70 is in none")
                .extracting(SalesShiftCutBucketResponse::storeId, SalesShiftCutBucketResponse::shiftId)
                .containsExactlyInAnyOrder(tuple(mine, myShift), tuple(outer, theirShift));
        assertThat(bucket(response, mine, myShift).totalAmount()).isEqualByComparingTo("100");
        assertThat(bucket(response, outer, theirShift).totalAmount()).isEqualByComparingTo("25");
        assertThat(response.misplacedShiftOrders()).hasSize(1);
        var named = response.misplacedShiftOrders().get(0);
        assertThat(named.orderId()).isEqualTo(misplacedOrder);
        assertThat(named.storeId()).isEqualTo(mine);
        assertThat(named.shiftId()).isEqualTo(theirShift);
        assertThat(named.shiftStoreId()).isEqualTo(outer);
        assertThat(named.currency()).isEqualTo(MXN);
        assertThat(named.totalAmount()).isEqualByComparingTo("70");
        assertThat(response.ordersWithoutShift()).isEmpty();
    }

    // ──────────────────────────────────────
    // S6/S2 — the sibling cut is untouched and the two grainings reconcile
    // ──────────────────────────────────────

    @Test
    @DisplayName("S6/S2: the store cut keeps its payload and its shape, the shift grain reconciles with it, and the "
            + "totals are their own statement")
    void theStoreCutIsUntouchedAndTheShiftGrainReconcilesWithIt() throws Exception {
        var store = openBook("RECONCILE");
        var outer = newStore("RECONCILE-OUT");
        var shift = newShift(store, "2026-12-02 08:00:00", "OPEN", "suite:opener");
        var theirShift = newShift(outer, "2026-12-02 08:00:00", "OPEN", "suite:opener");
        completed(store, "2026-12-02 10:00:00", MXN, "100", "0", "16", "0", "116", shift);
        completed(store, "2026-12-03 10:00:00", MXN, "30", "0", "0", "0", "30", null);
        completed(store, "2026-12-04 10:00:00", MXN, "70", "0", "0", "0", "70", theirShift);

        var shiftCut = reports.shiftCut(company, DEC_FIRST, DEC_SEVENTH);
        var storeCut = reports.periodCut(company, DEC_FIRST, DEC_SEVENTH);

        mockMvc.perform(get(STORE_CUT_URL, company)
                        .param("from", "2026-12-01")
                        .param("to", "2026-12-07")
                        .with(caller(new String[] {"lc-sales"}, "company_id", company.toString())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.buckets", hasSize(1)))
                .andExpect(jsonPath("$.buckets[0].storeId").value(store.toString()))
                .andExpect(jsonPath("$.buckets[0].orderCount").value(3))
                .andExpect(jsonPath("$.buckets[0].totalAmount").value(216.0))
                .andExpect(jsonPath("$.buckets[0].shiftId").doesNotExist())
                .andExpect(jsonPath("$.buckets[0].openedAt").doesNotExist())
                .andExpect(jsonPath("$.ordersWithoutShift").doesNotExist());

        assertThat(shiftCut.totals())
                .as("the totals are the cut's own statement over the same predicate, so they are the same numbers")
                .usingRecursiveComparison()
                .isEqualTo(storeCut.totals());
        assertThat(total(shiftCut, MXN).orderCount()).isEqualTo(3);
        assertThat(total(shiftCut, MXN).totalAmount()).isEqualByComparingTo("216");

        var fromBuckets = shiftCut.buckets().stream()
                .map(SalesShiftCutBucketResponse::totalAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        var fromUnassigned = shiftCut.ordersWithoutShift().stream()
                .map(SalesShiftCutUnassignedResponse::totalAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        var fromMisplaced = shiftCut.misplacedShiftOrders().stream()
                .map(SalesShiftCutMisplacedOrderResponse::totalAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        assertThat(fromBuckets.add(fromUnassigned).add(fromMisplaced))
                .as("every completed order of the range is in exactly one of the three lists")
                .isEqualByComparingTo(total(shiftCut, MXN).totalAmount());
    }

    // ──────────────────────────────────────
    // S8 — two currencies and an empty range
    // ──────────────────────────────────────

    @Test
    @DisplayName("S8: two currencies are two bucket sets never summed, and an empty range is a 200 with no buckets")
    void twoCurrenciesAreNeverSummedAndAnEmptyRangeIsA200WithNoBuckets() throws Exception {
        var store = openBook("CURRENCY");
        addCurrency(USD);
        var shift = newShift(store, "2026-12-02 08:00:00", "OPEN", "suite:opener");
        completed(store, "2026-12-02 10:00:00", MXN, "100", "0", "0", "0", "100", shift);
        operateIn(USD);
        completed(store, "2026-12-02 11:00:00", USD, "200", "0", "0", "0", "200", shift);

        var response = reports.shiftCut(company, DEC_FIRST, DEC_SEVENTH);

        assertThat(response.buckets())
                .as("one bucket per currency, never one sum of the two")
                .extracting(SalesShiftCutBucketResponse::currency)
                .containsExactly(MXN, USD);
        assertThat(bucket(response, MXN, store, shift).totalAmount()).isEqualByComparingTo("100");
        assertThat(bucket(response, USD, store, shift).totalAmount()).isEqualByComparingTo("200");
        assertThat(response.totals())
                .extracting(SalesPeriodCutTotalsResponse::currency)
                .containsExactly(MXN, USD);
        assertThat(total(response, MXN).totalAmount()).isEqualByComparingTo("100");
        assertThat(total(response, USD).totalAmount()).isEqualByComparingTo("200");

        mockMvc.perform(get(BASE_URL, company)
                        .param("from", "2027-01-01")
                        .param("to", "2027-01-31")
                        .with(caller(new String[] {"lc-sales"}, "company_id", company.toString())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.buckets", hasSize(0)))
                .andExpect(jsonPath("$.totals", hasSize(0)))
                .andExpect(jsonPath("$.ordersWithoutShift", hasSize(0)))
                .andExpect(jsonPath("$.misplacedShiftOrders", hasSize(0)));
    }

    // ──────────────────────────────────────
    // S7 — the annotation and the tenant boundary
    // ──────────────────────────────────────

    /**
     * The annotation is what makes the numbers true, and this case is the only one that can see it.
     *
     * <p><b>Why it has to run outside the test's transaction.</b> Every other case is {@code @Transactional} and
     * the service's {@code PROPAGATION_REQUIRED} joins that transaction, so the statement would inherit the scope
     * the fixture stated and stay green with the annotation deleted. This one runs with
     * {@code @Transactional(propagation = NOT_SUPPORTED)} and a <b>committed</b> tenant: the service opens its own
     * transaction, and the rows are visible <b>iff</b> {@code TenantScopeJpaTransactionManager#doBegin} installed
     * the scope. Measured: deleting {@code @Transactional(readOnly = true)} from
     * {@link SalesReportService#shiftCut} fails this case and no other in this class.</p>
     */
    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    @DisplayName("S7: outside an ambient transaction the service's own transaction installs the tenant scope, so "
            + "the shift buckets are read instead of filtered away")
    void theAnnotationIsWhatPutsTheTenantScopeInTheSession() {
        var book = commitABook("SCOPE");

        TenantScope.set(company, null);
        try {
            var response = reports.shiftCut(company, DEC_FIRST, DEC_SEVENTH);

            assertThat(response.buckets())
                    .as("a report read with no scope comes back empty and looks like a clean period (ADR-0008 "
                            + "decision 9), so a non-empty answer is the proof that doBegin installed the tenant")
                    .extracting(SalesShiftCutBucketResponse::shiftId)
                    .containsExactly(book.shift());
            assertThat(response.buckets().get(0).totalAmount()).isEqualByComparingTo("116");
            assertThat(total(response, MXN).orderCount()).isEqualTo(1);
        } finally {
            TenantScope.clear();
        }
    }

    @Test
    @DisplayName("S7: another tenant's shifts and money appear nowhere in this company's shift cut, in either "
            + "direction")
    void anotherTenantsShiftsAndMoneyAppearNowhere() {
        var mine = openBook("TENANT-MINE");
        var myShift = newShift(mine, "2026-12-02 08:00:00", "OPEN", "suite:opener");
        completed(mine, "2026-12-02 10:00:00", MXN, "100", "0", "0", "0", "100", myShift);
        var mineCompany = company;

        var theirs = openBook("TENANT-THEIRS");
        var theirShift = newShift(theirs, "2026-12-03 08:00:00", "OPEN", "suite:opener");
        completed(theirs, "2026-12-03 10:00:00", MXN, "2000", "0", "0", "0", "2000", theirShift);
        var theirsCompany = company;

        TenantFixtures.stateTenantWithinTheOpenTransaction(mineCompany, jdbc);
        company = mineCompany;

        var response = reports.shiftCut(mineCompany, DEC_FIRST, DEC_SEVENTH);

        assertThat(response.buckets())
                .as("the other tenant's shift is not a bucket of this company's cut")
                .extracting(SalesShiftCutBucketResponse::shiftId)
                .containsExactly(myShift)
                .doesNotContain(theirShift);
        assertThat(total(response, MXN).orderCount()).isEqualTo(1);
        assertThat(total(response, MXN).totalAmount()).isEqualByComparingTo("100");
        assertThat(response.ordersWithoutShift()).isEmpty();
        assertThat(response.misplacedShiftOrders()).isEmpty();

        TenantFixtures.stateTenantWithinTheOpenTransaction(theirsCompany, jdbc);
        company = theirsCompany;
        var forMineUnderTheirScope = reports.shiftCut(mineCompany, DEC_FIRST, DEC_SEVENTH);
        assertThat(forMineUnderTheirScope.buckets()).isEmpty();
        assertThat(forMineUnderTheirScope.totals()).isEmpty();
        assertThat(forMineUnderTheirScope.ordersWithoutShift()).isEmpty();
        assertThat(forMineUnderTheirScope.misplacedShiftOrders()).isEmpty();
    }

    // ──────────────────────────────────────
    // fixtures: the caller
    // ──────────────────────────────────────

    /** A caller with the given roles and claim pairs, as a real JWT in the security context. */
    private RequestPostProcessor caller(String[] roles, Object... claimPairs) {
        var token = Jwt.withTokenValue("sales-shift-cut-http-token")
                .header("alg", "RS256")
                .subject("suite:sales-shift-cut");
        for (var index = 0; index < claimPairs.length; index += 2) {
            token = token.claim((String) claimPairs[index], claimPairs[index + 1]);
        }
        var authorities = Arrays.stream(roles)
                .map(role -> new SimpleGrantedAuthority("ROLE_" + role))
                .toArray(SimpleGrantedAuthority[]::new);
        return jwt().jwt(token.build()).authorities(authorities);
    }

    // ──────────────────────────────────────
    // fixtures: the tenant, its stores and its shifts
    // ──────────────────────────────────────

    /** A company with its book, its store tree and one store. */
    private UUID openBook(String tag) {
        company = UUID.randomUUID();
        TenantFixtures.stateTenantWithinTheOpenTransaction(company, jdbc);
        jdbc.update(
                "INSERT INTO companies (id, company_key, company_name, rfc, currency) VALUES (?, ?, ?, ?, ?)",
                company,
                "SSC-" + tag + "-" + company.toString().substring(0, 8),
                "SSC Company " + tag,
                "SSC" + company.toString().replace("-", "").substring(0, 10).toUpperCase(),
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
                VALUES (?, ?, ?, ?, 'SSC Region')
                """, region, company, companyCountry, region.toString().substring(0, 6));
        var zone = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO company_zones (id, company_id, company_region_id, zone_code, zone_name)
                VALUES (?, ?, ?, ?, 'SSC Zone')
                """, zone, company, region, zone.toString().substring(0, 6));
    }

    /** One store of the company, through the schema's own composite pointer to its zone. */
    private UUID newStore(String tag) {
        var store = UUID.randomUUID();
        var companyZone = jdbc.queryForObject("SELECT id FROM company_zones WHERE company_id = ?", UUID.class, company);
        jdbc.update(
                "INSERT INTO company_stores (id, company_id, company_zone_id, store_name, enabled)"
                        + " VALUES (?, ?, ?, ?, true)",
                store,
                company,
                companyZone,
                "SSC Store " + tag);
        return store;
    }

    /**
     * One shift of a store.
     *
     * <p>{@code shifts} carries no {@code company_id} ({@code V1:448-458}): the store is its only pointer to the
     * tenant, which is why every query of this report joins it through {@code company_stores}.</p>
     */
    private UUID newShift(UUID storeId, String openedAt, String status, String userId) {
        var id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO shifts (id, company_store_id, user_id, opened_at, status, enabled)
                VALUES (?, ?, ?, ?::timestamp, ?, true)
                """, id, storeId, userId, openedAt, status);
        return id;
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

    /** One completed sale in the suite's currency, enabled, in a shift or with no shift at all. */
    private UUID completed(
            UUID storeId,
            String orderDate,
            String currency,
            String subtotal,
            String discount,
            String tax,
            String rounding,
            String total,
            UUID shiftId) {
        var order =
                order(storeId, orderDate, "PENDING", currency, subtotal, discount, tax, rounding, total, true, shiftId);
        transition(order, "PENDING", "COMPLETED", orderDate);
        return order;
    }

    /** One completed sale of 25 in the suite's currency that is logically deleted, inside a shift. */
    private UUID completedDeleted(UUID storeId, String orderDate, UUID shiftId) {
        var order = order(storeId, orderDate, "PENDING", MXN, "25", "0", "0", "0", "25", false, shiftId);
        transition(order, "PENDING", "COMPLETED", orderDate);
        return order;
    }

    /**
     * One document in {@code PENDING} with its creation history row and its four parts stated so
     * {@code ck_order_total} holds.
     */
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
            boolean enabled,
            UUID shiftId) {
        var id = UUID.randomUUID();
        var number = "SSC-" + String.format("%06d", SEQ.incrementAndGet());
        jdbc.update(
                """
                INSERT INTO sales_orders
                    (id, order_number, customer_id, company_store_id, order_date, status, company_id, doc_type,
                     seq_period, seq_value, doc_number, currency, subtotal, discount_total, tax_total,
                     rounding_adjustment, total_amount, enabled, shift_id)
                VALUES (?, ?, ?, ?, ?::timestamp, ?, ?, 'SALES_ORDER', '202612', ?, ?, ?::char(3), ?::numeric,
                        ?::numeric, ?::numeric, ?::numeric, ?::numeric, ?, ?)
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
                enabled,
                shiftId);
        recordCreation(id, status, orderDate);
        return id;
    }

    private UUID customer() {
        var id = UUID.randomUUID();
        return TenantFixtures.insertCustomer(
                jdbc, company, id, "SSC Customer " + id.toString().substring(0, 8));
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
     * Writes one whole tenant with one shop, one shift and one completed sale inside it, and <b>commits it</b>,
     * for the one case that must read it from its own transaction.
     */
    private CommittedShift commitABook(String tag) {
        var tenant = UUID.randomUUID();
        company = tenant;
        committedCompany = tenant;
        return TenantFixtures.inTenant(tenant, () -> {
            jdbc.update(
                    "INSERT INTO companies (id, company_key, company_name, rfc, currency) VALUES (?, ?, ?, ?, ?)",
                    tenant,
                    "SSC-" + tag + "-" + tenant.toString().substring(0, 8),
                    "SSC Company " + tag,
                    "SSC" + tenant.toString().replace("-", "").substring(0, 10).toUpperCase(),
                    MXN);
            starterCatalog.applyTo(tenant);
            seedHierarchy();
            var store = newStore(tag);
            var shift = newShift(store, "2026-12-02 08:00:00", "OPEN", "suite:opener");
            completed(store, "2026-12-02 10:00:00", MXN, "100", "0", "16", "0", "116", shift);
            return new CommittedShift(store, shift);
        });
    }

    /** The two rows the committing case needs back to assert them. */
    private record CommittedShift(UUID store, UUID shift) {}

    /**
     * Deletes everything {@link #commitABook} wrote, through the container's own login.
     *
     * <p>It is the same one-transaction {@code SET LOCAL session_replication_role = replica} that
     * {@code AbstractPostgresIntegrationTest#deleteSalePayments} documents: {@code status_transition} is
     * append-only by trigger, the armed tables are filtered by policies the application role cannot bypass, and
     * the setting dies at {@code COMMIT} on a connection only this helper uses. {@code shifts} carries no
     * {@code company_id}, so its rows go through the stores they point at.</p>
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
                        "DELETE FROM shifts WHERE company_store_id IN"
                                + " (SELECT id FROM company_stores WHERE company_id = ?)",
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

    private static SalesShiftCutBucketResponse bucket(SalesShiftCutResponse response, UUID shiftId) {
        var matching = response.buckets().stream()
                .filter(candidate -> Objects.equals(candidate.shiftId(), shiftId))
                .toList();
        assertThat(matching).as("one bucket for shift %s", shiftId).hasSize(1);
        return matching.get(0);
    }

    private static SalesShiftCutBucketResponse bucket(SalesShiftCutResponse response, UUID storeId, UUID shiftId) {
        var matching = response.buckets().stream()
                .filter(candidate ->
                        Objects.equals(candidate.storeId(), storeId) && Objects.equals(candidate.shiftId(), shiftId))
                .toList();
        assertThat(matching)
                .as("one bucket for (store %s, shift %s)", storeId, shiftId)
                .hasSize(1);
        return matching.get(0);
    }

    private static SalesShiftCutBucketResponse bucket(
            SalesShiftCutResponse response, String currency, UUID storeId, UUID shiftId) {
        var matching = response.buckets().stream()
                .filter(candidate -> candidate.currency().equals(currency)
                        && Objects.equals(candidate.storeId(), storeId)
                        && Objects.equals(candidate.shiftId(), shiftId))
                .toList();
        assertThat(matching)
                .as("one bucket for (currency %s, store %s, shift %s)", currency, storeId, shiftId)
                .hasSize(1);
        return matching.get(0);
    }

    private static SalesPeriodCutTotalsResponse total(SalesShiftCutResponse response, String currency) {
        var matching = response.totals().stream()
                .filter(candidate -> candidate.currency().equals(currency))
                .toList();
        assertThat(matching).as("one total for currency %s", currency).hasSize(1);
        return matching.get(0);
    }
}
