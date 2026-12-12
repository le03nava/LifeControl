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
import com.lifecontrol.api.salesreport.dto.SalesByItemBucketResponse;
import com.lifecontrol.api.salesreport.dto.SalesByItemResponse;
import com.lifecontrol.api.salesreport.dto.SalesByItemTotalsResponse;
import com.lifecontrol.api.salesreport.exception.InvalidSalesReportRangeException;
import com.lifecontrol.api.salesreport.service.SalesReportService;
import com.lifecontrol.api.support.AbstractPostgresIntegrationTest;
import com.lifecontrol.api.support.TenantFixtures;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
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
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * Verification of the read-only sales report by item of {@code odd/tasks/sales-report-by-item.md} —
 * {@code S1} to {@code S7} — against real PostgreSQL, with the migrations this API ships.
 *
 * <p><b>Why a database and why not a mock.</b> Three authorities are being read and none of them is arithmetic
 * this class could restate: the line's own money is derived by the schema ({@code V81}, {@code V90}) and held by
 * {@code ck_item_subtotal}, {@code ck_item_tax} and {@code ck_item_total}; the frozen cost is
 * {@code stock_allocation.unit_cost}, written by {@code allocate_stock_movement} from the layers it consumes; and
 * the cancelled remainder is a property of a writer that changes only {@code status}. A fixture that stated those
 * numbers by hand would prove nothing about what the tree can produce.</p>
 *
 * <p><b>What each clause observes.</b> {@code S1} by
 * {@link #bucketsGroupByCurrencyStoreAndVariant()} and
 * {@link #theEndpointAnswersTheWireContractForTheSalesRole()}; {@code S2} by
 * {@link #currenciesAreSplitAndNeverAddedTogether()}; {@code S3} by
 * {@link #theNamesAreTheSnapshotsAndNeverTheCatalog()} and
 * {@link #onlyCompletedContributesItsLines()}; {@code S4} by
 * {@link #aCancelledLineIsExcludedFromTheMoneyAndStatedBesideIt()}; {@code S5} by
 * {@link #theCostIsTheWeightedMeanOfTheAllocationsAndAnUnknownCostIsNull()} and
 * {@link #aLineWithNoAllocationHasNullCostAndIsCountedAsUncosted()}; {@code S6} by
 * {@link #theRangeIsTheDocumentsOwnDateAndBothEdgesBelongToIt()} and
 * {@link #anInvertedRangeIsRefusedNamingBothValues()}; {@code S7} by
 * {@link #theReconciliationWithThePeriodCutIsPinned()}; and the gate by
 * {@link #aCallerOutsideTheTwoRolesIsRefused()}.</p>
 *
 * <p><b>The scope is stated by hand, and the read joins the open transaction.</b> The pool logs in as
 * {@code lifecontrol_app}, so every statement meets ADR-0005's policies; the suite is {@code @Transactional} and
 * each case states its tenant with {@link TenantFixtures#stateTenantWithinTheOpenTransaction}, which is what lets
 * the service's own {@code @Transactional(readOnly = true)} join the connection whose session carries the scope.
 * {@code sales_order_items} participates through its parent: it carries no {@code company_id} and has no policy
 * of its own ({@code V68:33}), so the tenant of a line is the tenant of its order, and the report joins it
 * exactly as {@code AccountingReportService} already does.</p>
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@DisplayName("Sales report — by item (S1–S7)")
class SalesReportByItemIntegrationTest extends AbstractPostgresIntegrationTest {

    private static final String BASE_URL = "/api/companies/{companyId}/sales-reports/by-item";

    /** The currency the fixture companies trade in unless a case states otherwise. */
    private static final String MXN = "MXN";

    /** The second currency of the one case that proves two currencies are never added together. */
    private static final String USD = "USD";

    /** The first and last business day of the range every case works in unless it says otherwise. */
    private static final LocalDate DEC_FIRST = LocalDate.of(2026, 12, 1);

    private static final LocalDate DEC_SEVENTH = LocalDate.of(2026, 12, 7);

    /** The sixteenth of IVA, as a fraction, which is what {@code sales_order_items.tax_rate} holds. */
    private static final String IVA = "0.160000";

    /**
     * The document sequence this suite states, one value per document: {@code uq_sales_orders_doc_identity} is
     * unique over {@code (company_id, doc_type, seq_period, seq_value)}, so one number for every order would be
     * refused by the schema instead of by the rule under test.
     */
    private static final AtomicLong SEQ = new AtomicLong();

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

    @BeforeEach
    void authenticateAsAdmin() {
        RequestContextHolder.resetRequestAttributes();
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(new MockHttpServletRequest()));
        var identity = Jwt.withTokenValue("sales-by-item-token")
                .header("alg", "none")
                .subject("suite:sales-by-item")
                .claim("preferred_username", "suite:sales-by-item")
                .claim("company_id", List.of(UUID.randomUUID().toString()))
                .build();
        SecurityContextHolder.getContext()
                .setAuthentication(
                        new JwtAuthenticationToken(identity, List.of(new SimpleGrantedAuthority("ROLE_lc-admin"))));
    }

    // ──────────────────────────────────────
    // the buckets
    // ──────────────────────────────────────

    @Test
    @DisplayName("S1: one bucket per (currency, store, variant), carrying the line's own money")
    void bucketsGroupByCurrencyStoreAndVariant() {
        var store = openBook("S1");
        var first = variant("SR S1 first");
        var second = variant("SR S1 second");
        var order = completed(store, "2026-12-02 10:00:00", MXN, "100", "10", "14.4", "0", "104.4");
        line(order, first, "2", "30", "5", "2026-12-02 10:00:00");
        line(order, second, "3", "10", "0", "2026-12-02 10:00:00");

        var report = reports.byItem(company, DEC_FIRST, DEC_SEVENTH);

        assertThat(report.buckets())
                .as("two variants of one store are two buckets, ordered by currency, store and variant")
                .hasSize(2)
                .extracting(SalesByItemBucketResponse::currency, SalesByItemBucketResponse::storeId)
                .containsExactly(tuple(MXN, store), tuple(MXN, store));

        var firstBucket = bucket(report, MXN, store, first);
        assertThat(firstBucket.quantity())
                .as("quantity is the line's, summed over the bucket")
                .isEqualByComparingTo("2");
        assertThat(firstBucket.subtotal())
                .as("subtotal is list_price * quantity, derived by V81")
                .isEqualByComparingTo("60");
        assertThat(firstBucket.discountTotal()).isEqualByComparingTo("5");
        assertThat(firstBucket.taxTotal())
                .as("tax is the derived tax_amount, never a recomputation")
                .isEqualByComparingTo("8.8");
        assertThat(firstBucket.totalAmount())
                .as("the line's final_price: base - discount + tax")
                .isEqualByComparingTo("63.8");
        assertThat(firstBucket.lineCount()).isEqualTo(1);
        assertThat(firstBucket.orderCount()).isEqualTo(1);
        assertThat(firstBucket.productName()).isEqualTo("SRB product");
        assertThat(firstBucket.variantName()).isEqualTo("SRB variant");

        var secondBucket = bucket(report, MXN, store, second);
        assertThat(secondBucket.quantity()).isEqualByComparingTo("3");
        assertThat(secondBucket.discountTotal()).isEqualByComparingTo("0");
        assertThat(secondBucket.totalAmount()).isEqualByComparingTo("34.8");

        var total = total(report, MXN);
        assertThat(total.quantity()).as("two lines of two variants").isEqualByComparingTo("5");
        assertThat(total.lineCount()).isEqualTo(2);
        assertThat(total.subtotal()).isEqualByComparingTo("90");
        assertThat(total.taxTotal()).isEqualByComparingTo("13.6");
        assertThat(total.totalAmount()).isEqualByComparingTo("98.6");
    }

    @Test
    @DisplayName("S2: two currencies are two bucket sets and two totals, never one sum")
    void currenciesAreSplitAndNeverAddedTogether() {
        var store = openBook("S2");
        addCurrency(USD);
        var pesos = variant("SR S2 pesos");
        var dollars = variant("SR S2 dollars");
        var first = completed(store, "2026-12-02 10:00:00", MXN, "100", "0", "16", "0", "116");
        line(first, pesos, "1", "100", "0", "2026-12-02 10:00:00");
        operateIn(USD);
        var second = completed(store, "2026-12-03 10:00:00", USD, "50", "0", "8", "0", "58");
        line(second, dollars, "1", "50", "0", "2026-12-03 10:00:00");

        var report = reports.byItem(company, DEC_FIRST, DEC_SEVENTH);

        assertThat(report.buckets())
                .as("one store, two currencies: the currency is part of the bucket's identity")
                .hasSize(2)
                .extracting(SalesByItemBucketResponse::currency)
                .containsExactly(MXN, USD);
        assertThat(bucket(report, MXN, store, pesos).totalAmount()).isEqualByComparingTo("116");
        assertThat(bucket(report, USD, store, dollars).totalAmount()).isEqualByComparingTo("58");
        assertThat(report.totals())
                .as("one total per currency, and 116 MXN is never stated as 174")
                .hasSize(2)
                .extracting(SalesByItemTotalsResponse::currency)
                .containsExactly(MXN, USD);
        assertThat(total(report, MXN).totalAmount()).isEqualByComparingTo("116");
        assertThat(total(report, USD).totalAmount()).isEqualByComparingTo("58");
    }

    @Test
    @DisplayName("S4: a cancelled line is out of the money and stated beside it, never in both")
    void aCancelledLineIsExcludedFromTheMoneyAndStatedBesideIt() {
        var store = openBook("S4");
        var sold = variant("SR S4 sold");
        var abandoned = variant("SR S4 abandoned");
        var order = completed(store, "2026-12-02 10:00:00", MXN, "100", "10", "14.4", "0", "104.4");
        line(order, sold, "1", "60", "10", "2026-12-02 10:00:00");
        var cancelled = line(order, abandoned, "1", "40", "0", "2026-12-02 10:00:00");
        cancel(cancelled);

        var report = reports.byItem(company, DEC_FIRST, DEC_SEVENTH);

        var soldBucket = bucket(report, MXN, store, sold);
        assertThat(soldBucket.quantity()).isEqualByComparingTo("1");
        assertThat(soldBucket.subtotal()).isEqualByComparingTo("60");
        assertThat(soldBucket.discountTotal()).isEqualByComparingTo("10");
        assertThat(soldBucket.taxTotal()).isEqualByComparingTo("8");
        assertThat(soldBucket.totalAmount()).isEqualByComparingTo("58");
        assertThat(soldBucket.cancelledLines().count())
                .as("the sold variant has no cancelled line")
                .isZero();
        assertThat(soldBucket.cancelledLines().totalAmount()).isEqualByComparingTo("0");

        var cancelledBucket = bucket(report, MXN, store, abandoned);
        assertThat(cancelledBucket.quantity())
                .as("a cancelled line did not sell, so it contributes no quantity")
                .isEqualByComparingTo("0");
        assertThat(cancelledBucket.lineCount()).isZero();
        assertThat(cancelledBucket.totalAmount()).as("and no money").isEqualByComparingTo("0");
        assertThat(cancelledBucket.cancelledLines().count()).isEqualTo(1);
        assertThat(cancelledBucket.cancelledLines().subtotal()).isEqualByComparingTo("40");
        assertThat(cancelledBucket.cancelledLines().taxTotal()).isEqualByComparingTo("6.4");
        assertThat(cancelledBucket.cancelledLines().totalAmount())
                .as("the money it would have been worth, stated positive and in its own bucket")
                .isEqualByComparingTo("46.4");

        assertThat(total(report, MXN).totalAmount()).as("the sold money only").isEqualByComparingTo("58");
        assertThat(total(report, MXN).cancelledLines().totalAmount()).isEqualByComparingTo("46.4");
    }

    // ──────────────────────────────────────
    // the cost
    // ──────────────────────────────────────

    @Test
    @DisplayName("S5: the unit cost is the quantity-weighted mean of the drained layers")
    void theCostIsTheWeightedMeanOfTheAllocationsAndAnUnknownCostIsNull() {
        var store = openBook("S5");
        var variant = variant("SR S5 variant");
        var order = completed(store, "2026-12-02 10:00:00", MXN, "100", "0", "16", "0", "116");
        var sold = line(order, variant, "5", "20", "0", "2026-12-02 10:00:00");

        receipt(store, variant, "3", "10", "2026-11-01 09:00:00");
        receipt(store, variant, "4", "12", "2026-11-02 09:00:00");
        var movement = saleMovement(store, variant, "5", sold);
        assertThat(allocate(movement)).as("FIFO drains two layers for one line").isEqualTo(2);

        var bucket = bucket(reports.byItem(company, DEC_FIRST, DEC_SEVENTH), MXN, store, variant);

        assertThat(bucket.costedQuantity())
                .as("the allocations carried exactly what was sold")
                .isEqualByComparingTo("5");
        assertThat(bucket.uncostedQuantity()).isEqualByComparingTo("0");
        assertThat(bucket.costAmount()).as("3 at 10 plus 2 at 12").isEqualByComparingTo("54");
        assertThat(bucket.unitCost())
                .as("the weighted mean of the two layers, never the last one nor a plain average")
                .isEqualByComparingTo("10.8");
        assertThat(bucket.marginAmount())
                .as("base 100 minus discount 0 minus cost 54")
                .isEqualByComparingTo("46");
        assertThat(bucket.marginRate()).isEqualByComparingTo("0.46");
        assertThat(bucket.taxTotal())
                .as("tax is stated beside the total and never enters the margin")
                .isEqualByComparingTo("16");
    }

    @Test
    @DisplayName("S3/S5: a line the ledger never costed has a null cost and a count, never a zero")
    void aLineWithNoAllocationHasNullCostAndIsCountedAsUncosted() {
        var store = openBook("S5b");
        var variant = variant("SR S5b variant");
        var order = completed(store, "2026-12-02 10:00:00", MXN, "40", "0", "6.4", "0", "46.4");
        line(order, variant, "2", "20", "0", "2026-12-02 10:00:00");

        var bucket = bucket(reports.byItem(company, DEC_FIRST, DEC_SEVENTH), MXN, store, variant);

        assertThat(bucket.quantity()).isEqualByComparingTo("2");
        assertThat(bucket.costedQuantity()).isEqualByComparingTo("0");
        assertThat(bucket.uncostedQuantity())
                .as("the two units sold without a frozen cost")
                .isEqualByComparingTo("2");
        assertThat(bucket.costAmount()).isNull();
        assertThat(bucket.unitCost()).isNull();
        assertThat(bucket.marginAmount())
                .as("a zero cost would be a 100% margin nobody earned, so the margin is unknown")
                .isNull();
        assertThat(bucket.marginRate()).isNull();
    }

    // ──────────────────────────────────────
    // the scope of the read
    // ──────────────────────────────────────

    @Test
    @DisplayName("S3: only a completed document contributes, and a pending one contributes nothing at all")
    void onlyCompletedContributesItsLines() {
        var store = openBook("S3");
        var variant = variant("SR S3 variant");
        var pending = order(store, "2026-12-02 10:00:00", "PENDING", MXN, "40", "0", "6.4", "0", "46.4");
        line(pending, variant, "2", "20", "0", "2026-12-02 10:00:00");

        var report = reports.byItem(company, DEC_FIRST, DEC_SEVENTH);

        assertThat(report.buckets())
                .as("a document still waiting for confirmation sold nothing")
                .isEmpty();
        assertThat(report.totals()).isEmpty();
    }

    @Test
    @DisplayName("S3: the bucket is named by its snapshots, and its most recent one wins")
    void theNamesAreTheSnapshotsAndNeverTheCatalog() {
        var store = openBook("S3n");
        var variant = variant("SR S3n catalog name");
        var order = completed(store, "2026-12-02 10:00:00", MXN, "40", "0", "0", "0", "40");
        line(order, variant, "1", "20", "0", "2026-12-02 10:00:00", "SR S3n old product", "SR S3n old name");
        line(order, variant, "1", "20", "0", "2026-12-04 10:00:00", "SR S3n new product", "SR S3n new name");

        var bucket = bucket(reports.byItem(company, DEC_FIRST, DEC_SEVENTH), MXN, store, variant);

        assertThat(bucket.variantName())
                .as("the name of the most recent sale, never the catalog's current one")
                .isEqualTo("SR S3n new name");
        assertThat(bucket.productName()).isEqualTo("SR S3n new product");
    }

    @Test
    @DisplayName("S6: the range is the document's own date and both edges belong to it")
    void theRangeIsTheDocumentsOwnDateAndBothEdgesBelongToIt() {
        var store = openBook("S6");
        var variant = variant("SR S6 variant");
        var first = completed(store, "2026-12-01 00:00:00", MXN, "10", "0", "0", "0", "10");
        line(first, variant, "1", "10", "0", "2026-12-01 00:00:00");
        var last = completed(store, "2026-12-07 23:59:59", MXN, "10", "0", "0", "0", "10");
        line(last, variant, "1", "10", "0", "2026-12-07 23:59:59");
        var outside = completed(store, "2026-12-08 00:00:00", MXN, "999", "0", "0", "0", "999");
        line(outside, variant, "1", "999", "0", "2026-12-08 00:00:00");

        var bucket = bucket(reports.byItem(company, DEC_FIRST, DEC_SEVENTH), MXN, store, variant);

        assertThat(bucket.quantity())
                .as("both edges are inside, and the 8th is outside")
                .isEqualByComparingTo("2");
        assertThat(bucket.totalAmount()).isEqualByComparingTo("23.2");
    }

    @Test
    @DisplayName("S6: an inverted range is refused naming both values")
    void anInvertedRangeIsRefusedNamingBothValues() {
        var store = openBook("S6b");
        var variant = variant("SR S6b variant");
        var order = completed(store, "2026-12-02 10:00:00", MXN, "10", "0", "0", "0", "10");
        line(order, variant, "1", "10", "0", "2026-12-02 10:00:00");

        assertThatThrownBy(() -> reports.byItem(company, DEC_SEVENTH, DEC_FIRST))
                .isInstanceOf(InvalidSalesReportRangeException.class)
                .hasMessageContaining("2026-12-07")
                .hasMessageContaining("2026-12-01");
    }

    @Test
    @DisplayName("S6: an empty range is a 200 with no bucket, never a zero one")
    void anEmptyRangeStatesNoBucketAndNoTotal() {
        var store = openBook("S6c");
        var variant = variant("SR S6c variant");
        var order = completed(store, "2026-11-02 10:00:00", MXN, "10", "0", "0", "0", "10");
        line(order, variant, "1", "10", "0", "2026-11-02 10:00:00");

        var report = reports.byItem(company, DEC_FIRST, DEC_SEVENTH);

        assertThat(report.buckets()).isEmpty();
        assertThat(report.totals()).isEmpty();
        assertThat(report.from()).isEqualTo(DEC_FIRST);
        assertThat(report.to()).isEqualTo(DEC_SEVENTH);
    }

    // ──────────────────────────────────────
    // the wire contract and the gate
    // ──────────────────────────────────────

    @Test
    @DisplayName("S1: the endpoint answers the wire contract for the sales role")
    void theEndpointAnswersTheWireContractForTheSalesRole() throws Exception {
        var store = openBook("S1w");
        var variant = variant("SR S1w variant");
        var order = completed(store, "2026-12-02 10:00:00", MXN, "60", "0", "9.6", "0", "69.6");
        line(order, variant, "1", "60", "0", "2026-12-02 10:00:00");

        mockMvc.perform(get(BASE_URL, company)
                        .param("from", "2026-12-01")
                        .param("to", "2026-12-07")
                        .with(caller(new String[] {"lc-sales"}, "company_id", company.toString())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.companyId").value(company.toString()))
                .andExpect(jsonPath("$.buckets", org.hamcrest.Matchers.hasSize(1)))
                .andExpect(jsonPath("$.buckets[0].currency").value(MXN))
                .andExpect(jsonPath("$.buckets[0].totalAmount").value(69.6))
                .andExpect(jsonPath("$.buckets[0].cancelledLines.count").value(0))
                .andExpect(jsonPath("$.buckets[0].marginAmount").doesNotExist())
                .andExpect(jsonPath("$.totals[0].currency").value(MXN));
    }

    @Test
    @DisplayName("S1: a caller outside the two roles is refused, and an inverted range is a 400")
    void aCallerOutsideTheTwoRolesIsRefused() throws Exception {
        openBook("S1g");

        mockMvc.perform(get(BASE_URL, company).with(caller(new String[] {"lc-readonly"})))
                .andExpect(status().isForbidden());

        mockMvc.perform(get(BASE_URL, company)
                        .param("from", "2026-12-07")
                        .param("to", "2026-12-01")
                        .with(caller(new String[] {"lc-sales"}, "company_id", company.toString())))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", containsString("2026-12-07")));
    }

    // ──────────────────────────────────────
    // the reconciliation
    // ──────────────────────────────────────

    @Test
    @DisplayName("S7: the buckets plus the cancelled money plus the rounding are the period cut")
    void theReconciliationWithThePeriodCutIsPinned() {
        var store = openBook("S7");
        var sold = variant("SR S7 sold");
        var abandoned = variant("SR S7 abandoned");
        var order = completed(store, "2026-12-02 10:00:00", MXN, "100", "10", "14.4", "0", "104.4");
        line(order, sold, "1", "60", "10", "2026-12-02 10:00:00");
        var cancelled = line(order, abandoned, "1", "40", "0", "2026-12-02 10:00:00");
        cancel(cancelled);

        var byItem = reports.byItem(company, DEC_FIRST, DEC_SEVENTH);
        var cut = reports.periodCut(company, DEC_FIRST, DEC_SEVENTH);

        var cutBucket = cut.buckets().stream()
                .filter(candidate ->
                        candidate.currency().equals(MXN) && candidate.storeId().equals(store))
                .findFirst()
                .orElseThrow(() -> new AssertionError("the period cut states the store"));

        var byItemTotal = sum(byItem.buckets().stream()
                .map(SalesByItemBucketResponse::subtotal)
                .toList());
        var byItemCancelled = sum(byItem.buckets().stream()
                .map(bucket -> bucket.cancelledLines().subtotal())
                .toList());

        assertThat(byItemTotal.add(byItemCancelled))
                .as("the sold base plus the cancelled base is the document's subtotal")
                .isEqualByComparingTo(cutBucket.subtotal());
        assertThat(sum(byItem.buckets().stream()
                                .map(bucket -> bucket.totalAmount())
                                .toList())
                        .add(sum(byItem.buckets().stream()
                                .map(bucket -> bucket.cancelledLines().totalAmount())
                                .toList()))
                        .add(cutBucket.roundingAdjustment()))
                .as("and the money plus the rounding is the document's total")
                .isEqualByComparingTo(cutBucket.totalAmount());
    }

    // ──────────────────────────────────────
    // fixtures: the caller
    // ──────────────────────────────────────

    /** A caller with the given roles and claim pairs, as a real JWT in the security context. */
    private RequestPostProcessor caller(String[] roles, Object... claimPairs) {
        var token = Jwt.withTokenValue("sales-by-item-http-token")
                .header("alg", "RS256")
                .subject("suite:sales-by-item");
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

    /** A company with its book, its store tree and one store, whose location a ledger row needs. */
    private UUID openBook(String tag) {
        company = UUID.randomUUID();
        TenantFixtures.stateTenantWithinTheOpenTransaction(company, jdbc);
        jdbc.update(
                "INSERT INTO companies (id, company_key, company_name, rfc, currency) VALUES (?, ?, ?, ?, ?)",
                company,
                "SRB-" + tag + "-" + company.toString().substring(0, 8),
                "SRB Company " + tag,
                "SRB" + company.toString().replace("-", "").substring(0, 10).toUpperCase(),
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
                VALUES (?, ?, ?, ?, 'SRB Region')
                """, region, company, companyCountry, region.toString().substring(0, 6));
        var zone = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO company_zones (id, company_id, company_region_id, zone_code, zone_name)
                VALUES (?, ?, ?, ?, 'SRB Zone')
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
                "SRB Store " + tag);
        var area = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO store_areas (id, company_store_id, area_code, area_name, enabled)
                VALUES (?, ?, ?, 'SRB Area', true)
                """, area, store, area.toString().substring(0, 6));
        var zone = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO store_zones (id, store_area_id, company_store_id, zone_code, zone_name, enabled)
                VALUES (?, ?, ?, ?, 'SRB Store zone', true)
                """, zone, area, store, zone.toString().substring(0, 6));
        var location = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO store_locations (id, store_zone_id, company_store_id, location_code, location_name, enabled)
                VALUES (?, ?, ?, ?, 'SRB Location', true)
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
                "SRB-" + suffix,
                name + " product",
                company);
        var measureUnit = jdbc.queryForObject("SELECT id FROM measure_units WHERE sat_code = 'H87'", UUID.class);
        var variant = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO product_variants (id, product_id, bar_code, variant_name, measure_unit_id, company_id)
                VALUES (?, ?, ?, ?, ?, ?)
                """, variant, product, "SRB-BC-" + suffix, name, measureUnit, company);
        return variant;
    }

    /**
     * The company's operating currency, which {@code sales_order_currency_from_company} polices on every document:
     * the second document of the currency case is in {@code USD} only because its company traded in {@code USD}
     * when it was written. That is the shape {@code ADR-0002} decision 2 describes — the company's currency is
     * editable and the document freezes it — and it is what makes two currencies in one book a real state.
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

    /** One document in {@code PENDING}, which is the state a line may be written in. */
    private UUID order(
            UUID storeId,
            String orderDate,
            String status,
            String currency,
            String subtotal,
            String discount,
            String tax,
            String rounding,
            String total) {
        var id = UUID.randomUUID();
        var number = "SRB-" + String.format("%06d", SEQ.incrementAndGet());
        jdbc.update(
                """
                INSERT INTO sales_orders
                    (id, order_number, customer_id, company_store_id, order_date, status, company_id, doc_type,
                     seq_period, seq_value, doc_number, currency, subtotal, discount_total, tax_total,
                     rounding_adjustment, total_amount, enabled)
                VALUES (?, ?, ?, ?, ?::timestamp, ?, ?, 'SALES_ORDER', '202612', ?, ?, ?::char(3), ?::numeric,
                        ?::numeric, ?::numeric, ?::numeric, ?::numeric, true)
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
                total);
        recordCreation(id, status, orderDate);
        return id;
    }

    /**
     * One document moved to {@code COMPLETED} the way the application moves it: created in {@code PENDING} with its
     * history row, then transitioned. {@code ck_order_total} holds the parts together, so a total they do not add
     * up to is refused by the schema instead of by the rule under test.
     */
    private UUID completed(
            UUID storeId,
            String orderDate,
            String currency,
            String subtotal,
            String discount,
            String tax,
            String rounding,
            String total) {
        var order = order(storeId, orderDate, "PENDING", currency, subtotal, discount, tax, rounding, total);
        transition(order, "PENDING", "COMPLETED", orderDate);
        return order;
    }

    /**
     * One line, with the columns the schema needs and nothing derived: {@code subtotal}, {@code tax_amount} and
     * {@code final_price} are written by {@code V81} and {@code V90}, which is the whole point of reading them.
     */
    private UUID line(UUID orderId, UUID variantId, String quantity, String listPrice, String discount, String at) {
        return line(orderId, variantId, quantity, listPrice, discount, at, "SRB product", "SRB variant");
    }

    private UUID line(
            UUID orderId,
            UUID variantId,
            String quantity,
            String listPrice,
            String discount,
            String at,
            String productName,
            String variantName) {
        var id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO sales_order_items
                    (id, sales_order_id, product_variant_id, quantity, list_price, discount_applied, tax_rate,
                     tax_code, status, product_name_snapshot, variant_name_snapshot, created_at, updated_at)
                VALUES (?, ?, ?, ?::numeric, ?::numeric, ?::numeric, ?::numeric, 'IVA', 'PENDING', ?, ?,
                        ?::timestamp, ?::timestamp)
                """, id, orderId, variantId, quantity, listPrice, discount, IVA, productName, variantName, at, at);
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
    // fixtures: the ledger
    // ──────────────────────────────────────

    /** An inbound row: it adds quantity, so it states both what it cost and in which currency. */
    private UUID receipt(UUID storeId, UUID variantId, String quantity, String unitCost, String occurredAt) {
        return movement(storeId, variantId, "RECEIPT", quantity, unitCost, MXN, occurredAt, UUID.randomUUID());
    }

    /**
     * A sale outbound row in the shape {@code StockLedgerWriter.bookSale} writes it: no cost and no currency of
     * its own, because its cost lives in {@code stock_allocation}, and its {@code source_id} is the line it sold.
     */
    private UUID saleMovement(UUID storeId, UUID variantId, String quantity, UUID lineId) {
        return movement(storeId, variantId, "SALE", quantity, null, null, "2026-12-02 10:00:00", lineId);
    }

    private UUID movement(
            UUID storeId,
            UUID variantId,
            String movementType,
            String quantity,
            String unitCost,
            String currency,
            String occurredAt,
            UUID sourceId) {
        var location =
                jdbc.queryForObject("SELECT id FROM store_locations WHERE company_store_id = ?", UUID.class, storeId);
        var id = UUID.randomUUID();
        jdbc.update(
                """
                INSERT INTO stock_movement
                    (id, company_id, company_store_id, store_location_id, product_variant_id, movement_type,
                     quantity, unit_cost, currency, occurred_at, actor, source_type, source_id)
                VALUES (?, ?, ?, ?, ?, ?, ?::numeric, ?::numeric, ?, ?::timestamptz, 'suite:actor',
                        'SALES_ORDER_ITEM', ?)
                """,
                id,
                company,
                storeId,
                location,
                variantId,
                movementType,
                quantity,
                unitCost,
                currency,
                occurredAt,
                sourceId);
        return id;
    }

    /** The allocation writer, called the way the charge calls it. */
    private int allocate(UUID outMovementId) {
        return jdbc.queryForObject("SELECT allocate_stock_movement(?)", Integer.class, outMovementId);
    }

    // ──────────────────────────────────────
    // fixtures: the book-keeping the schema requires
    // ──────────────────────────────────────

    private UUID customer() {
        var id = UUID.randomUUID();
        return TenantFixtures.insertCustomer(
                jdbc, company, id, "SRB Customer " + id.toString().substring(0, 8));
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

    private static SalesByItemBucketResponse bucket(
            SalesByItemResponse response, String currency, UUID storeId, UUID variantId) {
        var matching = response.buckets().stream()
                .filter(candidate -> candidate.currency().equals(currency)
                        && candidate.storeId().equals(storeId)
                        && candidate.variantId().equals(variantId))
                .toList();
        assertThat(matching)
                .as("one bucket for (currency %s, store %s, variant %s)", currency, storeId, variantId)
                .hasSize(1);
        return matching.get(0);
    }

    private static SalesByItemTotalsResponse total(SalesByItemResponse response, String currency) {
        var matching = response.totals().stream()
                .filter(candidate -> candidate.currency().equals(currency))
                .toList();
        assertThat(matching).as("one total for currency %s", currency).hasSize(1);
        return matching.get(0);
    }

    private static java.math.BigDecimal sum(List<java.math.BigDecimal> values) {
        return values.stream()
                .filter(java.util.Objects::nonNull)
                .reduce(java.math.BigDecimal.ZERO, java.math.BigDecimal::add);
    }
}
