package com.lifecontrol.api.fiscal;

import com.lifecontrol.api.accounting.catalog.StarterAccountingCatalogApplier;
import com.lifecontrol.api.support.SaleFixtures;
import com.lifecontrol.api.support.TenantFixtures;
import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * One completed sale with the fiscal profile a document needs, for the two suites of {@code T6}'s second pull
 * request: the CFDI builder and the stamp attempt.
 *
 * <p><b>Why it is the chain {@code SaleFixtures} describes and not a second copy of it.</b> The sale, its two
 * lines, the creation rows {@code V68} requires and the derived amounts ({@code V81}, {@code V84}, {@code V90})
 * come from the shared fixture, because a document whose numbers were fabricated beside the sale it names would
 * be comparing itself with constants. What this class adds is what {@code SaleFixtures} predates and a fiscal
 * document needs: the issuer's regime and place of issue ({@code V102}), the legal name the document freezes,
 * the receiver's whole fiscal profile ({@code V107}) and the book a completion posts to ({@code V100}).</p>
 *
 * <p><b>Why the tenant is stated through {@link TenantFixtures}.</b> The pool logs in as {@code lifecontrol_app}
 * and every table of this document is {@code FORCE}d, so a raw write with no scope is refused by the policy. The
 * fixtures state the company on the open transaction once, before the first insert, exactly as the sibling
 * writer suite does — and the scope then stays for everything the case writes.</p>
 *
 * <p><b>Why the actor is part of the seed.</b> {@code issued_by} is {@code NOT NULL} and is the request's, not a
 * fiscal fact ({@code FiscalDocumentSnapshotWriter#requireActor}), so a case that reached the writer without an
 * identity would fail for a reason that has nothing to do with what it asserts.</p>
 */
final class FiscalDocumentSeed {

    /** The actor the request carries, frozen in {@code issued_by}. */
    static final String ACTOR = "suite:fiscal-stamp";

    /** The issuer's regime and place of issue ({@code V102}), required to issue and never to sell (S1). */
    static final String ISSUER_REGIME = "601";

    static final String ISSUER_ZIP = "06700";

    static final String ISSUER_NAME = "Fiscal Stamp Issuer SA de CV";

    /** The receiver's profile ({@code V107}), stated whole because the writer refuses a partial one. */
    static final String RECEIVER_REGIME = "612";

    static final String RECEIVER_ZIP = "44100";

    static final String RECEIVER_USE = "G03";

    static final String RECEIVER_RFC = "RECE010101AB1";

    static final String RECEIVER_NAME = "Fiscal Stamp Receiver SA de CV";

    /** The product's and the unit's authority keys, copied onto every line (S9). */
    static final String PRODUCT_KEY = "01010101";

    static final String UNIT_KEY = "H87";

    /**
     * The {@code c_FormaPago} code the method this seed pays its sales with declares ({@code S1} of
     * {@code odd/tasks/cfdi-payment-form.md}), and the value every document derived from it states.
     *
     * <p>Stated as the code the catalog row carries and not as a literal the writer is expected to produce: the
     * document copies the column ({@code S2}), so a fixture that asserted a constant the row did not hold would
     * be proving a mapping between a name and a code that the tree deliberately does not have.</p>
     */
    static final String PAYMENT_FORM_CODE = "01";

    private final JdbcTemplate jdbc;
    private final StarterAccountingCatalogApplier accountingCatalog;
    private final SaleFixtures fixtures;

    private UUID company;
    private UUID companyCountry;
    private UUID region;
    private UUID zone;
    private UUID store;
    private UUID otherStore;
    private UUID variant;
    private UUID product;
    private UUID customer;
    private UUID sale;
    private UUID firstLine;
    private UUID secondLine;
    private UUID paymentMethod;

    /**
     * The company's id in a handful of characters, so the platform catalog row this seed creates cannot collide
     * with another seed's by name: {@code payment_methods.payment_method_name} is {@code UNIQUE} across tenants,
     * because the catalog has no tenant at all.
     */
    private String companySuffix;

    FiscalDocumentSeed(JdbcTemplate jdbc, StarterAccountingCatalogApplier accountingCatalog) {
        this.jdbc = jdbc;
        this.accountingCatalog = accountingCatalog;
        this.fixtures = new SaleFixtures(
                statements -> {
                    for (var statement : statements) {
                        jdbc.update(statement);
                    }
                },
                sql -> jdbc.queryForObject(sql, String.class));
    }

    /** Seeds a company with its fiscal face, a store hierarchy, a product, a customer and a completed sale. */
    FiscalDocumentSeed aCompletedSaleWithAFiscalProfile() {
        company = newCompany();
        seedTree();
        customer = newCustomer();
        sale = newSale(store, 1L);
        authenticate();
        return this;
    }

    /**
     * A second completed sale of the <b>same</b> company, for the cases that need two documents of one tenant —
     * the substitution, whose {@code replaces_fiscal_document_id} points at another document of the company it
     * cancels.
     *
     * <p><b>Why a second sale and not a second company.</b> A folio of another company is a refusal, so the only
     * way to prove that a resolved folio is written is for the two documents to share a tenant. The sequence
     * argument is what keeps the two {@code order_number}s distinct: the shared fixture derives the number from
     * it plus the sale's own id prefix, and two sales with the same sequence would collide one time in sixty-five
     * thousand runs.</p>
     *
     * <p>It reuses the company's store, product, variant and customer, and it does not touch {@link #sale()}:
     * the caller keeps the first sale and asks this one for the id it needs.</p>
     *
     * @return the id of the second sale, already {@code COMPLETED} and with its own two lines
     */
    UUID anotherCompletedSale() {
        return newSale(store, 2L);
    }

    /**
     * A second store of the <b>same</b> company, so a store refusal and a tenant refusal cannot be confused: the row
     * level security admits both stores to both callers, and only the store guard can refuse a request between them.
     *
     * <p>It lives in the same zone on purpose. The guard verifies the whole company &rarr; country &rarr; region
     * &rarr; zone &rarr; store claim path, so a caller scoped to either store states the same four parents and the
     * two tokens differ in exactly one claim — the one the case is about.</p>
     *
     * @return the id of the second store, created once per seed
     */
    UUID anotherStore() {
        if (otherStore == null) {
            otherStore = UUID.randomUUID();
            jdbc.update(
                    "INSERT INTO company_stores (id, company_id, company_zone_id, store_name, enabled)"
                            + " VALUES (?, ?, ?, ?, true)",
                    otherStore,
                    company,
                    zone,
                    "Fiscal Stamp Other Store");
        }
        return otherStore;
    }

    /**
     * A completed sale of the second store, for the cases where the document belongs to a store the caller does not
     * hold.
     *
     * <p><b>Why it does not touch {@link #sale()}.</b> The first sale's lines are the ones the sibling suites keep
     * asking for, and a fixture that answered "the sale" with whichever store it seeded last would make every case
     * depend on the order the cases ran in. This one returns its id and leaves the fields alone.</p>
     *
     * @return the id of a completed sale whose store is {@link #anotherStore()}
     */
    UUID aSaleInAnotherStore() {
        return newSale(anotherStore(), 3L + otherSales++);
    }

    /** How many sales the second store has been asked for, so their {@code order_number}s never collide. */
    private int otherSales;

    /**
     * A completed sale of the seeded store that names <b>no</b> customer — the counter sale {@code S4} decouples
     * from the invoice.
     *
     * <p>Its {@code order_number} sequence is stated well above the ones the other helpers use, so the shared
     * fixture's derivation cannot collide when a case asks for more than one of them.</p>
     *
     * @return the id of a completed sale whose {@code customer_id} is {@code null}
     */
    UUID aCounterSale() {
        var id = newSale(store, 100L + counterSales++);
        jdbc.update("UPDATE sales_orders SET customer_id = NULL WHERE id = ?", id);
        return id;
    }

    /** How many counter sales have been asked for, so their {@code order_number}s never collide. */
    private int counterSales;

    UUID company() {
        return company;
    }

    UUID companyCountry() {
        return companyCountry;
    }

    UUID region() {
        return region;
    }

    UUID zone() {
        return zone;
    }

    UUID store() {
        return store;
    }

    /**
     * Makes the seeded store declare its own fiscal postal code ({@code V119}, ADR-0009), so a case can observe
     * the document stating the store's place of issue instead of the company's.
     *
     * <p>It is an {@code UPDATE} and not a column of the insert because {@code NULL} is the state every store
     * starts in and the one the fallback cases depend on: a fixture that always wrote a value could not state
     * "this store declares none".</p>
     *
     * @param fiscalZipCode the five-digit postal code the store declares; {@code null} clears it again
     * @return the id of the seeded store
     */
    UUID declareStoreFiscalZipCode(String fiscalZipCode) {
        jdbc.update("UPDATE company_stores SET fiscal_zip_code = ? WHERE id = ?", fiscalZipCode, store);
        return store;
    }

    UUID product() {
        return product;
    }

    UUID variant() {
        return variant;
    }

    UUID customer() {
        return customer;
    }

    UUID sale() {
        return sale;
    }

    UUID firstLine() {
        return firstLine;
    }

    UUID secondLine() {
        return secondLine;
    }

    /**
     * A company whose fiscal face is complete: regime, place of issue, RFC and legal name, which are the three
     * facts the writer refuses a document for when they are absent.
     */
    private UUID newCompany() {
        var id = UUID.randomUUID();
        var suffix = id.toString().replace("-", "").substring(0, 8).toUpperCase();
        companySuffix = suffix;
        TenantFixtures.stateTenantWithinTheOpenTransaction(id, jdbc);
        jdbc.update(
                "INSERT INTO companies (id, company_key, company_name, razon_social, rfc, currency, regimen_fiscal,"
                        + " fiscal_zip_code) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                id,
                "FS-" + suffix,
                "Fiscal Stamp Company",
                ISSUER_NAME,
                "RFC" + suffix,
                SaleFixtures.CURRENCY,
                ISSUER_REGIME,
                ISSUER_ZIP);
        // A company arrives with its book in production, and V100 refuses a completion that has no posting rule,
        // so a fixture that marks a sale COMPLETED needs one. applyTo is idempotent and joins this transaction.
        accountingCatalog.applyTo(id);
        return id;
    }

    private void seedTree() {
        var suffix = company.toString().replace("-", "").substring(0, 8);
        var country = jdbc.queryForObject("SELECT id FROM countries WHERE country_code = 'MX'", UUID.class);
        companyCountry = UUID.randomUUID();
        region = UUID.randomUUID();
        zone = UUID.randomUUID();
        store = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO company_countries (id, company_id, country_id) VALUES (?, ?, ?)",
                companyCountry,
                company,
                country);
        jdbc.update(
                "INSERT INTO company_regions (id, company_id, company_country_id, region_code, region_name)"
                        + " VALUES (?, ?, ?, ?, ?)",
                region,
                company,
                companyCountry,
                "R" + suffix.substring(0, 4),
                "Fiscal Stamp Region");
        jdbc.update(
                "INSERT INTO company_zones (id, company_id, company_region_id, zone_code, zone_name)"
                        + " VALUES (?, ?, ?, ?, ?)",
                zone,
                company,
                region,
                "Z" + suffix.substring(0, 4),
                "Fiscal Stamp Zone");
        jdbc.update(
                "INSERT INTO company_stores (id, company_id, company_zone_id, store_name, enabled)"
                        + " VALUES (?, ?, ?, ?, true)",
                store,
                company,
                zone,
                "Fiscal Stamp Store");

        product = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO products (id, sku, name, company_id, sat_code) VALUES (?, ?, ?, ?, ?)",
                product,
                "FS-" + suffix,
                "Fiscal Stamp Product",
                company,
                PRODUCT_KEY);

        variant = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO product_variants (id, product_id, bar_code, variant_name, measure_unit_id, company_id)"
                        + " VALUES (?, ?, ?, ?, ?, ?)",
                variant,
                product,
                "FS-BC-" + suffix,
                "unica",
                jdbc.queryForObject("SELECT id FROM measure_units WHERE sat_code = ?", UUID.class, UNIT_KEY),
                company);
    }

    private UUID newCustomer() {
        return insertCustomer("Fiscal Stamp Receiver trade name", RECEIVER_RFC, RECEIVER_NAME);
    }

    /**
     * A second customer of the seeded company, for the cases where a request states one receiver and the sale names
     * another: the refusal that names <b>both</b> identities needs two rows to name, and a fixture that reused the
     * seeded customer for both sides would assert nothing.
     *
     * @param rfc the second customer's RFC, which is what the request names it by
     * @param legalName its legal name, which is what the document would state
     * @return the id of a second, complete customer of the same company
     */
    UUID anotherCustomer(String rfc, String legalName) {
        return insertCustomer(legalName + " trade name", rfc, legalName);
    }

    private UUID insertCustomer(String name, String rfc, String legalName) {
        var id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO customers (id, company_id, name, sales_channel, rfc, legal_name, regimen_fiscal,"
                        + " fiscal_zip_code, default_uso_cfdi) VALUES (?, ?, ?, 'STORE', ?, ?, ?, ?, ?)",
                id,
                company,
                name,
                rfc,
                legalName,
                RECEIVER_REGIME,
                RECEIVER_ZIP,
                RECEIVER_USE);
        return id;
    }

    private UUID newSale(UUID atStore, long sequence) {
        var id = UUID.randomUUID();
        var lineOne = UUID.randomUUID();
        var lineTwo = UUID.randomUUID();
        var tree = new SaleFixtures.Tree(company, atStore, variant);
        for (var statement : fixtures.saleStatements(tree, id, lineOne, lineTwo, sequence)) {
            jdbc.update(statement);
        }
        firstLine = lineOne;
        secondLine = lineTwo;
        jdbc.update("UPDATE sales_orders SET customer_id = ? WHERE id = ?", customer, id);
        jdbc.update("UPDATE sales_orders SET status = 'COMPLETED' WHERE id = ?", id);
        jdbc.update(
                "INSERT INTO status_transition (company_id, document_type, document_id, from_status, to_status,"
                        + " actor, occurred_at) VALUES (?, 'SALES_ORDER', ?, 'PENDING', 'COMPLETED', ?, now())",
                company,
                id,
                ACTOR);
        // A completed sale is one money was taken for, and its document states the form that money arrived by
        // (S2): a fixture that completed a sale with no payment row would be asserting against a sale the charge
        // endpoint cannot produce, and since this unit the writer refuses it by name (S3).
        payInFull(id);
        return id;
    }

    /**
     * The catalog row every sale of this seed was paid with, created once per seed.
     *
     * <p><b>Why the seed creates a method instead of using one {@code V3} seeded.</b> The four seeded rows are a
     * deployment's data, keyed by name and renamable by an operator; a fixture that depended on them would be
     * answering "the code is 01" from a row this test did not write. The one thing taken from {@code V117} here is
     * the shape the backfill leaves behind — a catalog row whose {@code sat_payment_form_code} is two digits — and
     * the code itself is the fixture's own value, which is what makes the document's {@code FormaPago} an assertion
     * about a copy rather than about a constant.</p>
     *
     * <p>{@code payment_methods} is a global catalog with no policy ({@code V1:302-309}), so this row states no
     * tenant; its name carries the company's suffix only because {@code payment_method_name} is {@code UNIQUE}
     * across tenants.</p>
     */
    private UUID paymentMethod() {
        if (paymentMethod == null) {
            paymentMethod = UUID.randomUUID();
            jdbc.update(
                    "INSERT INTO payment_methods (id, payment_method_name, payment_method_short_name, enabled,"
                            + " sat_payment_form_code) VALUES (?, ?, ?, true, ?)",
                    paymentMethod,
                    "Fiscal Stamp Cash " + companySuffix,
                    "FISCAL",
                    PAYMENT_FORM_CODE);
        }
        return paymentMethod;
    }

    /**
     * One non-voided {@code CHARGE} of the sale's whole total through {@link #paymentMethod()}.
     *
     * <p>The sale's total and not a number of the fixture's: {@code sale_payment.amount} carries {@code CHECK
     * (amount > 0)} and nothing else, but a payment that did not cover the sale would be a row the charge endpoint
     * refuses ({@code netPaid} is compared with the total before a sale completes). The tender pair is left null,
     * which {@code ck_payment_tender} admits for a {@code CHARGE}: no cash was counted, so no change was given.</p>
     */
    private void payInFull(UUID saleId) {
        jdbc.update(
                "INSERT INTO sale_payment (id, company_id, sales_order_id, method_id, direction, amount, paid_at,"
                        + " actor) VALUES (?, ?, ?, ?, 'CHARGE', ?, now(), ?)",
                UUID.randomUUID(),
                company,
                saleId,
                paymentMethod(),
                new BigDecimal(SaleFixtures.SALE_TOTAL),
                ACTOR);
    }

    private void authenticate() {
        authenticateAs(store);
    }

    /**
     * States the tenant and a caller scoped to one or more stores as the current identity.
     *
     * <p><b>Why the identity carries the whole chain and a role.</b> A fiscal document is reachable only through the
     * sale's store, and the services resolve that store through {@code CurrentUserContext#verifyCompanyStoreAccess},
     * which asks the token for the company &rarr; country &rarr; region &rarr; zone &rarr; store path and refuses a
     * caller whose token states none of it. A company-only identity — which this seed used to set — is therefore not
     * "a caller with no store scope": it is a token that does not say which store it may touch, and the honest
     * fixture states the one it seeded. {@code ROLE_lc-sales} is the role the two endpoints require, and it is the
     * store-scoped one, so the guard receives a real scope instead of short-circuiting on {@code lc-admin}.</p>
     *
     * <p><b>Why it takes a list.</b> {@code CurrentUserContext} is request scoped and caches the claim path of the
     * scope it resolved in, so a case that stamped one store and then another by switching identities twice would
     * be read as the first one. A fixture that needs to act on two stores therefore states <b>one</b> caller holding
     * both, which is what the claim accepts (a comma-separated list) and what a real multi-store operator receives.</p>
     *
     * <p><b>Why it also opens a request scope.</b> The cache above lives on the bean instance the scope resolves, and
     * a case runs inside exactly one such scope (the test framework binds one request per method), so stating a new
     * identity without stating a new scope leaves the previous caller's claims cached. The cases that need two
     * <em>companies</em> in one method — the ones that stamp a document of another company and then go back to the
     * caller — would be refused by the store guard with the first caller's company for a reason that belongs to the
     * fixture, not to the code under test. Opening the scope here makes "this is the caller" true for the next
     * resolution; the framework's own teardown still owns the last word at the end of the method.</p>
     *
     * @param scopedTo the stores the caller may act on; the direct-service suites pass the one they seeded
     */
    void authenticateAs(UUID... scopedTo) {
        var stores = Arrays.stream(scopedTo).map(UUID::toString).collect(Collectors.joining(","));
        var jwt = Jwt.withTokenValue("fiscal-stamp")
                .header("alg", "RS256")
                .subject(ACTOR)
                .claim("company_id", company.toString())
                .claim("company_country_id", companyCountry.toString())
                .claim("company_region_id", region.toString())
                .claim("company_zone_id", zone.toString())
                .claim("company_store_id", stores)
                .build();
        SecurityContextHolder.getContext()
                .setAuthentication(
                        new JwtAuthenticationToken(jwt, List.of(new SimpleGrantedAuthority("ROLE_lc-sales"))));
        // A new caller is also a new request: the claims above are read by a request-scoped bean that caches them
        // for as long as its scope lives, so an identity stated without a scope of its own would be read through
        // the previous one's claims.
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(new MockHttpServletRequest()));
    }
}
