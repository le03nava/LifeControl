package com.lifecontrol.api.fiscal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.lifecontrol.api.accounting.catalog.StarterAccountingCatalogApplier;
import com.lifecontrol.api.common.tenant.TenantScope;
import com.lifecontrol.api.support.AbstractPostgresIntegrationTest;
import com.lifecontrol.api.support.TenantFixtures;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The claim-scoped stamping entry: {@code POST /api/public/companies/{companyId}/tickets/{token}} turns a printed
 * ticket into a stamped document with no bearer token ({@code T2}, {@code S4} and {@code S6} of
 * {@code odd/tasks/public-invoicing-page.md}).
 *
 * <p><b>Why this class is not {@code @Transactional}.</b> The public entry has to open its own transaction:
 * {@code TenantScopeJpaTransactionManager#doBegin} reads the thread's scope when the boundary begins, and an
 * anonymous request carries none, so the service states the scope first and opens the boundary second — the shape
 * {@code PublicTicketService} already uses for the read. A test transaction would make the seeded sale invisible to
 * that boundary, so the fixture commits and each case seeds a company of its own.</p>
 *
 * <p><b>What the cases are for.</b> The token is the whole credential: an unknown token, another company's ticket and a
 * sale that is not {@code COMPLETED} are one {@code 404} that calls the authority zero times; a body that names a
 * customer — alone, or beside the five facts — is this entry's own {@code 400} and writes nothing; a second {@code
 * POST} of the same ticket answers the document it already stamped and calls the authority zero <b>further</b> times;
 * and a sale the counter already invoiced answers {@code 409} without a second call, because an authority's document
 * cannot be recomputed. The provider and the sealer are counted in those cases, so "answered" and "refused" are
 * statements about what was called and not only about how many rows were written.</p>
 *
 * <p><b>What the row must not hold.</b> The token is a bearer credential and the attempt key is a stored, logged
 * column, so the document is stamped under the token's digest: the case that reads {@code attempt_key} back asserts a
 * 43-character value that is <b>not</b> the ticket, and the replay case asserts the second {@code POST} still reads the
 * same key — one ticket, one key, one document.</p>
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(FiscalStampProviderTestConfiguration.class)
@DisplayName("Public ticket invoicing (T2 of public-invoicing-page)")
class PublicTicketInvoicingHttpIntegrationTest extends AbstractPostgresIntegrationTest {

    private static final String ISSUE_URL = "/api/fiscal-documents";

    private static final String COUNTER_ATTEMPT = "counter-2026-12-04-01";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private StarterAccountingCatalogApplier accountingCatalog;

    @Autowired
    private PlatformTransactionManager transactionManager;

    /**
     * The container's own login, built <b>once</b> for the JVM: it is a superuser, so the append-only triggers and
     * the referential checks can be suppressed for the one transaction the teardown opens. A pool per test method
     * is what exhausted the shared container's {@code max_connections} for unrelated suites, which is why
     * {@code AbstractPostgresIntegrationTest.containerSuperuserPool()} says to hold it in a {@code static final}
     * field.
     */
    private static final DataSource CLEANUP = containerSuperuserPool();

    /**
     * The primary tenant every case seeds, plus any second tenant a case asks for.
     *
     * <p>A list and not one field because one case needs a sale that belongs to a <b>different</b> company, and the
     * teardown owes every tenant it created the same removal — a second company left behind is the same pollution in a
     * different key.</p>
     */
    private final List<FiscalDocumentSeed> tenants = new ArrayList<>();

    private FiscalDocumentSeed seed;

    /**
     * Seeds inside a transaction that <b>commits</b>, and that is the whole reason this class is not
     * {@code @Transactional}.
     *
     * <p>The fixture states the tenant through {@code set_config(..., true)}, which is {@code SET LOCAL}: outside a
     * transaction block PostgreSQL discards it, so a seed with no boundary of its own cannot even state which
     * company it is writing ({@code TenantScope} refuses instead of silently installing nothing). And a boundary
     * that rolled back at the end of each case would leave a sale the public entry's own transaction cannot see, so
     * the fixture commits and every case seeds a company of its own.</p>
     *
     * <p><b>What committing costs, and why the teardown is not decoration.</b> Every other fiscal suite is
     * {@code @Transactional}: its document rolls back with the test, so the container never keeps one. This one
     * commits, and a committed document is <b>permanent unless this class removes it</b> — {@code V108} refuses
     * {@code DELETE} on {@code fiscal_document}, its lines and its artefacts by revoked privilege and by trigger
     * ({@code V108:114}, {@code V108:239-240}, {@code V108:293-294}), and {@code fiscal_document_line.
     * sales_order_item_id} is a {@code NOT NULL} foreign key into {@code sales_order_items} ({@code V108:173}),
     * a table sibling suites empty with {@code deleteAll()} ({@code SalesOrderIntegrationTest.java:261}). Left
     * behind, a single stamped document therefore breaks two separate things, both measured on a full run before
     * this teardown existed: {@code uq_fiscal_document_uuid_fiscal} is unique <b>table-wide</b>
     * ({@code V108:149}) while the double answers one fixed UUID
     * ({@code FiscalStampProviderTestConfiguration.InMemoryFiscalStampProvider.STAMPED_UUID}), so the second case
     * to stamp answered {@code 409} and 71 fiscal cases across five suites failed on {@code duplicate key value
     * violates unique constraint "uq_fiscal_document_uuid_fiscal"}; and the pinned sale line made 102 sales-order
     * cases fail on {@code fiscal_document_line_sales_order_item_id_fkey} while deleting {@code sales_order_items}.
     * {@link #deleteTheCompanyThisCaseCommitted()} removes the tree for that reason, and it is the whole reason
     * this class may commit at all.</p>
     */
    @BeforeEach
    void seedACompletedSaleWithAFiscalProfile() {
        FiscalStampProviderTestConfiguration.PROVIDER.reset();
        FiscalStampProviderTestConfiguration.SEALER.reset();
        seed = aTenant();
        tenants.add(seed);
        SecurityContextHolder.clearContext();
    }

    /**
     * Removes what this case committed, so the shared container is left the way it was found.
     *
     * <p><b>The three append-only tables go through the container's own login, and that is the mechanism this tree
     * already uses for the same problem.</b> {@code TenantFixtures.deleteBook} deletes {@code account_entry}, which
     * {@code V97} makes append-only in exactly the same two halves, and
     * {@code AbstractPostgresIntegrationTest.deleteStockLedger} deletes {@code stock_movement}: both open one
     * transaction on the container's superuser and state {@code SET LOCAL session_replication_role = replica},
     * which suppresses the append-only triggers and the referential checks for that session and dies at
     * {@code COMMIT}. {@code SET LOCAL} is the point and not a shortcut: a sibling suite cannot observe a weaker
     * rule, and a failure half-way leaves nothing switched off. That is what makes an irreversible row removable in
     * a teardown without weakening the invariant the row exists for — which is asserted where it belongs, in
     * {@code FiscalDocumentSchemaMigrationIntegrationTest}, and not by this fixture.
     *
     * <p><b>The order is the dependency order.</b> The documents and their children first, because they pin sale
     * lines the deletes below would remove; then the book, which {@code V100} refuses to leave a completed sale
     * without; then the fixture's own rows, leaf-first, the list
     * {@code FiscalProviderFailureLeavesNoRowIntegrationTest} uses for the same seed.
     */
    @AfterEach
    void deleteTheCompanyThisCaseCommitted() {
        SecurityContextHolder.clearContext();
        try {
            for (var tenant : tenants) {
                var company = tenant.company();
                deleteTheAppendOnlyRows(company);
                TenantFixtures.deleteBook(company);
                TenantFixtures.inTenant(
                        company, () -> deleteTheFixtureTree().forEach(statement -> jdbc.update(statement, company)));
            }
        } finally {
            TenantScope.clear();
            SecurityContextHolder.clearContext();
        }
    }

    /**
     * The rows this case committed to the append-only tables — the document tree and the payment the seed writes —
     * leaf-first, on the container's own login with the append-only triggers suppressed for one transaction. The
     * reason is in {@link #deleteTheCompanyThisCaseCommitted()}.
     *
     * <p><b>Why the payment is here and not in the fixture tree below.</b> {@code FiscalDocumentSeed} pays for the
     * sale it completes, because since {@code odd/tasks/cfdi-payment-form.md} a document states the form the money
     * arrived by and a sale with no payment is refused. {@code V83} makes {@code sale_payment} append-only in the
     * same two halves as the document, and its {@code fk_payment_order_same_company} is what refuses the
     * {@code sales_orders} delete below while the row exists, so it goes through the one mechanism that can remove
     * an irreversible row without weakening the invariant that makes it one.</p>
     */
    private static void deleteTheAppendOnlyRows(UUID companyId) {
        try (var connection = CLEANUP.getConnection()) {
            connection.setAutoCommit(false);
            try {
                try (var statement = connection.createStatement()) {
                    statement.execute("SET LOCAL session_replication_role = replica");
                }
                for (var sql : List.of(
                        "DELETE FROM fiscal_document_artifact WHERE company_id = ?",
                        "DELETE FROM fiscal_document_line WHERE company_id = ?",
                        "DELETE FROM fiscal_document WHERE company_id = ?",
                        "DELETE FROM sale_payment_void WHERE company_id = ?",
                        "DELETE FROM sale_payment WHERE company_id = ?")) {
                    try (var prepared = connection.prepareStatement(sql)) {
                        prepared.setObject(1, companyId);
                        prepared.executeUpdate();
                    }
                }
                connection.commit();
            } catch (SQLException failed) {
                connection.rollback();
                throw new IllegalStateException(
                        "could not delete the fiscal documents of company " + companyId, failed);
            } finally {
                connection.setAutoCommit(true);
            }
        } catch (SQLException failed) {
            throw new IllegalStateException("could not reach the container to delete the fiscal documents", failed);
        }
    }

    /**
     * The fixture's own rows, leaf-first, every statement scoped by {@code company_id}.
     *
     * <p>The list is the one {@code FiscalProviderFailureLeavesNoRowIntegrationTest} states for the same seed, and
     * the duplication is deliberate rather than avoidable: that suite is not this slice's to edit, and a fixture
     * copied into a second suite is the shape this tree already chose over a shared helper whose owner would be
     * neither suite.</p>
     */
    private static List<String> deleteTheFixtureTree() {
        var ordersOfThisCompany = "SELECT id FROM sales_orders WHERE company_id = ?";
        var countriesOfThisCompany = "SELECT id FROM company_countries WHERE company_id = ?";
        var regionsOfThisCompany =
                "SELECT id FROM company_regions WHERE company_country_id IN (" + countriesOfThisCompany + ")";
        return List.of(
                "DELETE FROM sales_order_items WHERE sales_order_id IN (" + ordersOfThisCompany + ")",
                "DELETE FROM sales_orders WHERE company_id = ?",
                "DELETE FROM customers WHERE company_id = ?",
                "DELETE FROM product_variants WHERE company_id = ?",
                "DELETE FROM products WHERE company_id = ?",
                "DELETE FROM company_stores WHERE company_id = ?",
                "DELETE FROM company_zones WHERE company_region_id IN (" + regionsOfThisCompany + ")",
                "DELETE FROM company_regions WHERE company_country_id IN (" + countriesOfThisCompany + ")",
                "DELETE FROM company_countries WHERE company_id = ?",
                "DELETE FROM companies WHERE id = ?");
    }

    @Test
    @DisplayName("T2: a printed ticket stamps with the five inline facts and no bearer token, and the document "
            + "states the ticket as its actor and the token's digest as its key")
    void aTicketStampsWithTheInlineReceiverAndNoToken() throws Exception {
        var counterSale = aCounterSale(seed);
        var token = printableTokenOf(seed, counterSale);

        mockMvc.perform(post(publicPath(seed.company(), token))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(INLINE_RECEIVER))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("STAMPED"))
                .andExpect(jsonPath("$.uuidFiscal").isNotEmpty())
                .andExpect(jsonPath("$.stampedByThisAttempt").value(true));

        var document = documentOf(counterSale);
        assertThat(document.get("issued_by"))
                .as("a claim carries no subject and no username, so the actor states which ticket issued it")
                .isEqualTo("ticket:" + counterSale);
        assertThat(document.get("attempt_key").toString())
                .as("the fiscal layer never receives the credential: the row states the token's digest")
                .isNotEqualTo(token)
                .hasSize(43)
                .isEqualTo(attemptKeyOf(token));
        assertThat(document.get("receptor_rfc"))
                .as("the inline facts the customer stated are the document's receiver")
                .isEqualTo(INLINE_RFC);
        assertThat(document.get("receptor_name")).isEqualTo(INLINE_NAME);
        assertThat(document.get("status")).isEqualTo("STAMPED");
        assertThat(providerInvocations())
                .as("one stamp, one call to the authority")
                .isEqualTo(1);
    }

    @Test
    @DisplayName("T2: the same ticket posted twice answers the document it stamped, derives the same key, and calls "
            + "nothing a second time")
    void aSecondPostAnswersTheDocumentInsteadOfStampingAgain() throws Exception {
        var counterSale = aCounterSale(seed);
        var token = printableTokenOf(seed, counterSale);

        mockMvc.perform(post(publicPath(seed.company(), token))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(INLINE_RECEIVER))
                .andExpect(status().isCreated());

        var first = documentOf(counterSale);

        mockMvc.perform(post(publicPath(seed.company(), token))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(INLINE_RECEIVER))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.stampedByThisAttempt").value(false))
                .andExpect(
                        jsonPath("$.uuidFiscal").value(first.get("uuid_fiscal").toString()));

        assertThat(documentOf(counterSale).get("attempt_key"))
                .as("the same ticket derives the same key, which is what makes the second POST a replay")
                .isEqualTo(first.get("attempt_key"));
        assertThat(documentsOf(seed.company()))
                .as("one sale has at most one stamped document, and a replay answers it instead of writing one")
                .isEqualTo(1L);
        assertThat(providerInvocations())
                .as("a replay answers the document and never reaches the authority again")
                .isEqualTo(1);
        assertThat(sealerInvocations())
                .as("and it never asks for a second seal, because there is nothing new to sign")
                .isEqualTo(1);
    }

    @Test
    @DisplayName("T2/S6: a body that names only a customerId is this entry's own 400, and nothing is written")
    void onlyACustomerIdIsRefusedByThisEntrysOwnRule() throws Exception {
        var counterSale = aCounterSale(seed);
        var token = printableTokenOf(seed, counterSale);

        mockMvc.perform(post(publicPath(seed.company(), token))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"customerId\":\"" + seed.customer() + "\"}"))
                .andExpect(status().isBadRequest())
                // "inline only" is this entry's sentence and is in no other refusal: the writer's shape rule says
                // "both shapes", "no shape" or which facts are missing. Pinning it is what makes this case fail when
                // the guard goes away, instead of passing on the writer's equivalent 400.
                .andExpect(jsonPath("$.message", containsString("inline only")));

        assertThat(documentsOf(seed.company()))
                .as("an anonymous holder of the paper may not invoice to a customer id they name or guess")
                .isZero();
        assertThat(providerInvocations()).isZero();
    }

    @Test
    @DisplayName("T2/S6: a customerId beside the five inline facts is refused the same way, so the inline shape "
            + "never rescues a name")
    void aCustomerIdBesideTheInlineFactsIsRefusedTheSameWay() throws Exception {
        var counterSale = aCounterSale(seed);
        var token = printableTokenOf(seed, counterSale);
        var receiver = "{\"customerId\":\"" + seed.customer() + "\"," + INLINE_FACTS + "}";

        mockMvc.perform(post(publicPath(seed.company(), token))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(receiver))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", containsString("inline only")));

        assertThat(documentsOf(seed.company()))
                .as("the refusal is the entry's, so it happens before the snapshot writer reads a catalog")
                .isZero();
    }

    @Test
    @DisplayName("T2: an unknown token answers 404, calls nothing and writes nothing")
    void anUnknownTokenAnswersNotFound() throws Exception {
        mockMvc.perform(post(publicPath(seed.company(), "A".repeat(43)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(INLINE_RECEIVER))
                .andExpect(status().isNotFound());

        assertThat(documentsOf(seed.company())).isZero();
        assertThat(providerInvocations()).isZero();
    }

    @Test
    @DisplayName("T2: another company's ticket answers the same 404 and writes nothing in either company")
    void anotherCompanysTicketAnswersNotFound() throws Exception {
        var otherTenant = aSecondTenant();
        var theirSale = aCounterSale(otherTenant);
        var theirToken = printableTokenOf(otherTenant, theirSale);

        mockMvc.perform(post(publicPath(seed.company(), theirToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(INLINE_RECEIVER))
                .andExpect(status().isNotFound());

        assertThat(providerInvocations()).isZero();
        assertThat(documentsOf(seed.company()))
                .as("the tenant in the path is the only scope the token is resolved in")
                .isZero();
        assertThat(documentsOf(otherTenant.company()))
                .as("and the company that owns the ticket is not written either, from a path that did not name it")
                .isZero();
    }

    @Test
    @DisplayName("T2: a ticket of a sale that is not Completed answers 404, calls nothing and writes nothing")
    void aTicketOfASaleThatIsNotCompletedAnswersNotFound() throws Exception {
        var counterSale = aCounterSale(seed);
        var token = printableTokenOf(seed, counterSale);
        leaveTheSalePending(counterSale);

        mockMvc.perform(post(publicPath(seed.company(), token))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(INLINE_RECEIVER))
                .andExpect(status().isNotFound());

        assertThat(providerInvocations())
                .as("a sale that is not a purchase yet is refused before the authority is anywhere in sight")
                .isZero();
        assertThat(sealerInvocations()).isZero();
        assertThat(documentsOf(seed.company())).isZero();
    }

    @Test
    @DisplayName("T2: a ticket of a sale the counter already invoiced answers 409, calls nothing and stamps no "
            + "second document")
    void aSaleAlreadyStampedAtTheCounterAnswersConflict() throws Exception {
        var counterSale = aCounterSale(seed);
        var token = printableTokenOf(seed, counterSale);

        // The counter path, untouched: its own attempt key, its own actor, its own store gate.
        mockMvc.perform(post(ISSUE_URL)
                        .with(token(seed.company()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"salesOrderId\":\"" + counterSale + "\",\"attemptKey\":\"" + COUNTER_ATTEMPT
                                + "\",\"receiver\":" + INLINE_RECEIVER + "}"))
                .andExpect(status().isCreated());

        assertThat(documentOf(counterSale).get("issued_by"))
                .as("the authenticated entry still states the operator, byte for byte")
                .isEqualTo(COUNTER_ACTOR);
        assertThat(providerInvocations())
                .as("the counter's own stamp is the only call")
                .isEqualTo(1);
        assertThat(sealerInvocations()).isEqualTo(1);

        mockMvc.perform(post(publicPath(seed.company(), token))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(INLINE_RECEIVER))
                .andExpect(status().isConflict())
                // The message names the sale, so the 409 is the guard's refusal before the authority is called and
                // not some constraint this case tripped (a data-integrity refusal answers a generic sentence).
                .andExpect(jsonPath("$.message", containsString(counterSale.toString())));

        assertThat(providerInvocations())
                .as("the guard runs before the draft and therefore before the authority, so no second call")
                .isEqualTo(1);
        assertThat(sealerInvocations()).isEqualTo(1);
        assertThat(documentsOf(seed.company()))
                .as("a second document for an invoiced sale is what the refusal exists to prevent")
                .isEqualTo(1L);
    }

    // ──────────────────────────────────────
    // the fixtures
    // ──────────────────────────────────────

    /** The inline shape, as the JSON a ticket holder states: the five facts and no {@code customerId}. */
    /**
     * The inline receiver of these cases: thirteen characters on purpose, because it is a persona física and
     * {@link FiscalDocumentSeed#RECEIVER_REGIME} applies only to that type.
     */
    private static final String INLINE_RFC = "PBKE020202AB1";

    private static final String INLINE_NAME = "Public Ticket Inline Receiver SA de CV";

    private static final String INLINE_FACTS = "\"rfc\":\"" + INLINE_RFC + "\",\"legalName\":\"" + INLINE_NAME
            + "\",\"regimenFiscal\":\"" + FiscalDocumentSeed.RECEIVER_REGIME + "\",\"fiscalZipCode\":\""
            + FiscalDocumentSeed.RECEIVER_ZIP + "\",\"defaultUsoCfdi\":\"" + FiscalDocumentSeed.RECEIVER_USE
            + "\"";

    private static final String INLINE_RECEIVER = "{" + INLINE_FACTS + "}";

    /** The actor the seeded operator token states, which the counter path must keep writing. */
    private static final String COUNTER_ACTOR = "suite:fiscal-issue";

    /** The public path the printed ticket's QR encodes, with the POST that invoices it. */
    private static String publicPath(UUID companyId, String token) {
        return "/api/public/companies/" + companyId + "/tickets/" + token;
    }

    /**
     * A company with its fiscal face, a store hierarchy, a product, a customer and a completed sale, committed.
     *
     * <p>The boundary is the fixture's own for the reason {@link #seedACompletedSaleWithAFiscalProfile()} states: the
     * seed states its tenant with {@code SET LOCAL}, which needs a transaction, and the test class has none to lend
     * it.</p>
     */
    private FiscalDocumentSeed aTenant() {
        return new TransactionTemplate(transactionManager)
                .execute(status -> new FiscalDocumentSeed(jdbc, accountingCatalog).aCompletedSaleWithAFiscalProfile());
    }

    /**
     * A second company, seeded the same way and registered with the teardown, for the case that needs a ticket of a
     * tenant the path does not name.
     */
    private FiscalDocumentSeed aSecondTenant() {
        var tenant = aTenant();
        tenants.add(tenant);
        return tenant;
    }

    /**
     * A completed sale of one tenant's store that names no customer, written inside a transaction of its own.
     *
     * <p>{@code sales_orders} is policy-armed ({@code V65}) and the fixture states its tenant with {@code SET
     * LOCAL}, so a counter sale written on the bare test thread would write nothing and answer nothing.</p>
     */
    private UUID aCounterSale(FiscalDocumentSeed tenant) {
        return TenantFixtures.inTenant(tenant.company(), tenant::aCounterSale);
    }

    /**
     * Gives the sale the token a printed ticket carries and answers it.
     *
     * <p>The fixture inserts sales without one, because a token belongs to the printed paper and not to the
     * domain's state; {@code V116} stores exactly 43 base64url characters, so the value derived from the sale's own
     * id is both that length and unique per sale.</p>
     */
    private String printableTokenOf(FiscalDocumentSeed tenant, UUID salesOrderId) {
        var token = (salesOrderId.toString().replace("-", "") + "AAAAAAAAAAA").substring(0, 43);
        TenantFixtures.inTenant(tenant.company(), () -> {
            jdbc.update("UPDATE sales_orders SET claim_token = ? WHERE id = ?", token, salesOrderId);
        });
        return token;
    }

    /**
     * Moves one sale out of {@code COMPLETED}, which the schema's transition guard refuses for an ordinary write.
     *
     * <p>{@code V68}'s {@code trg_sales_orders_transition_recorded} is a deferred constraint trigger that rejects a
     * state the sale's {@code status_transition} history does not explain ({@code V68:143-145}), so a plain
     * {@code UPDATE} of the column cannot produce the "not a purchase yet" sale this case needs. The write therefore
     * runs on the container's own login with the triggers suppressed for one transaction — the same {@code SET LOCAL
     * session_replication_role = replica} the teardown uses, which dies at {@code COMMIT} and is invisible to any
     * sibling suite. What it leaves is a sale whose history still says it was completed, which is this case's own
     * fixture and nobody else's: the sale is deleted in the teardown, and {@code V68}'s pair is {@code AFTER INSERT OR
     * UPDATE} only ({@code V68:144}), so the delete is not refused.</p>
     */
    private static void leaveTheSalePending(UUID salesOrderId) {
        try (var connection = CLEANUP.getConnection()) {
            connection.setAutoCommit(false);
            try {
                try (var statement = connection.createStatement()) {
                    statement.execute("SET LOCAL session_replication_role = replica");
                }
                try (var prepared =
                        connection.prepareStatement("UPDATE sales_orders SET status = 'PENDING' WHERE id = ?")) {
                    prepared.setObject(1, salesOrderId);
                    prepared.executeUpdate();
                }
                connection.commit();
            } catch (SQLException failed) {
                connection.rollback();
                throw new IllegalStateException("could not move sale " + salesOrderId + " out of COMPLETED", failed);
            } finally {
                connection.setAutoCommit(true);
            }
        } catch (SQLException failed) {
            throw new IllegalStateException("could not reach the container to move the sale", failed);
        }
    }

    /**
     * The attempt key the row has to hold, recomputed here and not read from the service, so the assertion pins the
     * algorithm rather than a call to the code under test.
     */
    private static String attemptKeyOf(String token) throws NoSuchAlgorithmException {
        return Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)));
    }

    /** How many times the stamp asked the authority, which is what "calls nothing" is measured by. */
    private static int providerInvocations() {
        return FiscalStampProviderTestConfiguration.PROVIDER.invocations();
    }

    /** How many times the stamp asked for a seal: the other half of "the authority is never reached". */
    private static int sealerInvocations() {
        return FiscalStampProviderTestConfiguration.SEALER.invocations();
    }

    private Map<String, Object> documentOf(UUID salesOrderId) {
        return TenantFixtures.inTenant(
                seed.company(),
                () -> jdbc.queryForMap(
                        "SELECT * FROM fiscal_document WHERE company_id = ? AND source_id = ?",
                        seed.company(),
                        salesOrderId));
    }

    /** How many documents one company has, which is what "wrote nothing" is measured by. */
    private long documentsOf(UUID companyId) {
        return TenantFixtures.inTenant(
                companyId,
                () -> jdbc.queryForObject(
                        "SELECT count(*) FROM fiscal_document WHERE company_id = ?", Long.class, companyId));
    }

    /**
     * The operator's token: the tenant, the store chain the sale belongs to, and the narrower of the two roles the
     * counter endpoint admits.
     */
    private RequestPostProcessor token(UUID company) {
        return jwt().authorities(new SimpleGrantedAuthority("ROLE_lc-sales"))
                .jwt(builder -> builder.subject(COUNTER_ACTOR)
                        .claim("company_id", company.toString())
                        .claim("company_country_id", seed.companyCountry().toString())
                        .claim("company_region_id", seed.region().toString())
                        .claim("company_zone_id", seed.zone().toString())
                        .claim("company_store_id", seed.store().toString()));
    }
}
