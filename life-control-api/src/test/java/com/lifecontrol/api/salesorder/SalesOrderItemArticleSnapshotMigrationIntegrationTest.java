package com.lifecontrol.api.salesorder;

import static org.assertj.core.api.Assertions.assertThat;

import com.lifecontrol.api.support.AbstractPostgresIntegrationTest;
import com.lifecontrol.api.support.SaleFixtures;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * {@code V115__sales_order_item_article_snapshot.sql}: the two snapshot columns the ticket's display rule reads
 * (T1 and T6 of {@code odd/tasks/sales-line-item-name.md}).
 *
 * <p><b>Why a scratch database.</b> The fact this file is about is what the migration does to rows that already
 * exist: a line written at the head {@code V115} starts from — where neither column exists — is a line the
 * backfill has to reach. The shared test database boots straight to head, where every line a suite writes is
 * already shaped by the file, so a green run there would prove the columns exist and nothing about the history
 * the {@code UPDATE} had to rewrite. The pattern is the one {@code SalesMoneyBreakdownMigrationIntegrationTest}
 * establishes: migrate to the head before the file, seed, migrate to head, read the rows back with plain SQL.</p>
 *
 * <p><b>Why Flyway runs as {@code lifecontrol_owner}.</b> That is the role delivery migrates with, and it is not
 * a superuser: {@code V52} calls {@code ENABLE} <b>and {@code FORCE}</b> on every table it arms, so the policies
 * apply to the tables' owner too and a session without {@code app.company_id} reads zero catalog rows. The
 * backfill joins {@code products} and {@code product_variants}, so without the {@code NO FORCE} window at the top
 * of {@code V115} it would match nothing and report success. Two cases below pin both halves: the values it
 * copied, and the two tables it left {@code FORCE} after closing the window.</p>
 *
 * <p><b>Why the fixture seeds as the container's own user.</b> {@link SaleFixtures} builds the chain
 * (company, store, product, variant, sale, its two lines and one creation row per document) and it does so
 * through {@code Statements} without a tenant scope of its own — the fiscal suites it was written for hand it the
 * superuser login for the same reason this suite does: a superuser bypasses row security, so the only refusal a
 * seeded row can get is a constraint, and a fixture that failed on policy would name a rule the case is not
 * about. The migration and every assertion run as the owner, which is the reading that matters: what is asserted
 * here is what delivery's role observes.</p>
 *
 * <p><b>The short name is nullable on purpose, and the second seeded product proves the file agrees.</b>
 * {@code products.short_name} is nullable by design ({@code V1:188}) and a line without one falls back to the
 * full product name when displayed — a display rule, not a data defect. {@code V115}'s self-check counts the
 * <b>mode</b> and not the short name for exactly that reason, so the case that seeds a product with no short name
 * also proves the migration did not refuse it: {@code migrateToHead()} would throw instead of returning.</p>
 *
 * <p>No Spring context: this suite is JDBC against a scratch database, like the sibling schema suites.</p>
 */
@DisplayName("Sales order item article snapshot migration (V115)")
class SalesOrderItemArticleSnapshotMigrationIntegrationTest extends AbstractPostgresIntegrationTest {

    /** The head {@code V115} starts from: the first migration after it is the file under test. */
    private static final String PRE_UNIT_HEAD = "114";

    /** The two catalog tables {@code V115}'s window names, in the order the file opens it. */
    private static final String[] CATALOG_TABLES = {"products", "product_variants"};

    /** The role Flyway runs as in delivery: it owns the tables and the policies still apply to it. */
    private static final String OWNER = "lifecontrol_owner";

    /** A literal on a container that lives for one JVM on a random loopback port, never a secret. */
    private static final String OWNER_PASSWORD = "lifecontrol_owner";

    private String databaseName;

    private String jdbcUrl;

    /** The one sale fixture, shared with the fiscal suites: the chain both schemas have to satisfy. */
    private SaleFixtures fixtures;

    @BeforeEach
    void createScratchDatabase() throws Exception {
        databaseName =
                "scratch_sales_item_article_" + UUID.randomUUID().toString().replace("-", "");
        try (var connection =
                        DriverManager.getConnection(adminJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
                var statement = connection.createStatement()) {
            statement.execute("CREATE DATABASE " + databaseName + " OWNER " + OWNER);
        }
        jdbcUrl = jdbcUrlFor(databaseName);
        fixtures = new SaleFixtures(this::seedInOneTransaction, this::read);
    }

    @AfterEach
    void dropScratchDatabase() {
        if (databaseName == null) {
            return;
        }
        try (var connection =
                        DriverManager.getConnection(adminJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
                var statement = connection.createStatement()) {
            statement.execute("DROP DATABASE IF EXISTS " + databaseName + " WITH (FORCE)");
        } catch (Exception e) {
            throw new IllegalStateException("could not drop scratch database " + databaseName, e);
        } finally {
            databaseName = null;
        }
    }

    // --- the columns ---

    @Test
    @DisplayName("the two columns are nullable varchars, and neither exists at the head the file starts from")
    void addsTwoNullableVarchars() throws Exception {
        migrateTo(PRE_UNIT_HEAD);

        assertThat(count("SELECT count(*) FROM information_schema.columns"
                        + " WHERE table_schema = 'public' AND table_name = 'sales_order_items'"
                        + " AND column_name IN ('product_short_name_snapshot', 'variant_mode_snapshot')"))
                .as("the state V115 adds two columns to: a suite that read them on a database already at head "
                        + "would prove nothing about the two ADD COLUMNs, which is why the before is measured "
                        + "and not assumed")
                .isZero();

        migrateToHead();

        assertThat(read("SELECT string_agg(column_name || ':' || data_type || ':'"
                        + " || coalesce(character_maximum_length::text, '-') || ':' || is_nullable, ','"
                        + " ORDER BY column_name) FROM information_schema.columns"
                        + " WHERE table_schema = 'public' AND table_name = 'sales_order_items'"
                        + " AND column_name IN ('product_short_name_snapshot', 'variant_mode_snapshot')"))
                .as("the widths are the catalog's own — products.short_name is VARCHAR(100) (V1:188) and "
                        + "products.variant_mode is VARCHAR(6) (V54:37) — and both columns are nullable: the "
                        + "short name because products.short_name is, and the mode because a NOT NULL here would "
                        + "refuse the legacy rows of a database where the catalog read matched nothing, which is "
                        + "the failure the window below exists to prevent")
                .isEqualTo("product_short_name_snapshot:character varying:100:YES,"
                        + "variant_mode_snapshot:character varying:6:YES");
    }

    // --- the backfill ---

    @Test
    @DisplayName("the backfill copies the line's own product's short name and mode, and a NULL short name stays "
            + "NULL instead of refusing the migration")
    void backfillsTheShortNameAndTheModeFromTheLinesOwnProduct() throws Exception {
        migrateTo(PRE_UNIT_HEAD);

        // The catalog as this head carries it: a product with a curated short name and more than one variant.
        var named = fixtures.seedTree("V115-NAMED");
        var namedSale = fixtures.seedSale(named, 1);
        execute("UPDATE products SET short_name = 'Cemento 50 kg', variant_mode = 'MULTI'"
                + " WHERE id = (SELECT product_id FROM product_variants WHERE id = '" + named.variant() + "')");

        // And a product without a short name, whose mode is the catalog's own default. products.short_name is
        // nullable by design (V1:188), so this is a legitimate catalog row and not a defect to repair.
        var unnamed = fixtures.seedTree("V115-UNNAMED");
        var unnamedSale = fixtures.seedSale(unnamed, 2);

        // V115's backfill and its self-check run here. The check counts lines without a mode — and only that —
        // so a line whose product has no short name has to leave this call returning.
        migrateToHead();

        assertThat(read("SELECT product_short_name_snapshot || '|' || variant_mode_snapshot"
                        + " FROM sales_order_items WHERE id = '" + namedSale.firstLine() + "'"))
                .as("the line states the article as the catalog gave it: products.short_name and "
                        + "products.variant_mode, reached through the variant the line names "
                        + "(sales_order_items.product_variant_id, V1:499 → product_variants.product_id, V1:402)")
                .isEqualTo("Cemento 50 kg|MULTI");
        assertThat(read("SELECT coalesce(product_short_name_snapshot, '<null>') || '|' || variant_mode_snapshot"
                        + " FROM sales_order_items WHERE id = '" + unnamedSale.firstLine() + "'"))
                .as("a NULL short name stays NULL and is not a failure: products.short_name is nullable, "
                        + "products.variant_mode is not, and V115's self-check counts the mode alone so the "
                        + "catalog row above could not have aborted the deploy. The mode still lands, which is "
                        + "what proves the join ran for this line too")
                .isEqualTo("<null>|SIMPLE");
        assertThat(count("SELECT count(*) FROM sales_order_items WHERE variant_mode_snapshot IS NULL"))
                .as("the UPDATE reached every line — four of them, two per sale — so the two rows read above "
                        + "are not the only ones the backfill hit")
                .isZero();
    }

    // --- the window ---

    @Test
    @DisplayName("both catalog tables are forced before the file runs and forced after its window closes")
    void closesTheWindowItOpens() throws Exception {
        migrateTo(PRE_UNIT_HEAD);

        assertBothCatalogTablesAreForced("V52 arms this table and V54, V81 and V104 leave it FORCED, so the "
                + "policy applies to Flyway's own role: the no-force window at the top of V115 is what lets the "
                + "backfill read it, and without it that read matches no row and reports success");

        migrateToHead();

        assertBothCatalogTablesAreForced("V115 closes what it opened: a catalog left NO FORCE is readable "
                + "across companies by its owner with no error anywhere, which is the state ADR-0005 correction "
                + "3 refuses (V115's own last block aborts the migration before this assertion could pass)");
    }

    // --- migrations ---

    private void migrateTo(String target) {
        Flyway.configure()
                .dataSource(jdbcUrl, OWNER, OWNER_PASSWORD)
                .locations("classpath:db/migration")
                .baselineOnMigrate(true)
                // 0 and not 1: delivery baselines at 0 (#722), and a scratch database is empty anyway.
                .baselineVersion("0")
                .target(MigrationVersion.fromVersion(target))
                .load()
                .migrate();
    }

    private void migrateToHead() {
        Flyway.configure()
                .dataSource(jdbcUrl, OWNER, OWNER_PASSWORD)
                .locations("classpath:db/migration")
                .baselineOnMigrate(true)
                .baselineVersion("0")
                .load()
                .migrate();
    }

    // --- fixtures and reads ---

    /**
     * Runs {@link SaleFixtures}' statements as the container's own user, in <b>one</b> transaction.
     *
     * <p>One transaction because the fixture needs it: {@code V68}'s
     * {@code assert_document_transition_recorded} is {@code DEFERRABLE INITIALLY DEFERRED}, so a sale written in
     * autocommit with its creation row written after it is a commit refused for a reason that has nothing to do
     * with the case. The superuser because row security must not be what refuses a seeded row, and because the
     * fixture hands its statements a login without a tenant scope.</p>
     */
    private void seedInOneTransaction(String... statements) throws SQLException {
        try (Connection connection =
                DriverManager.getConnection(jdbcUrl, POSTGRES.getUsername(), POSTGRES.getPassword())) {
            connection.setAutoCommit(false);
            try (Statement statement = connection.createStatement()) {
                for (var sql : statements) {
                    statement.execute(sql);
                }
            }
            connection.commit();
        }
    }

    /**
     * One statement as the container's own user, for a catalog fact the shared fixture does not state: it seeds
     * a product with neither a short name nor a mode, and both are {@code products} columns.
     */
    private void execute(String sql) throws SQLException {
        try (Connection connection =
                        DriverManager.getConnection(jdbcUrl, POSTGRES.getUsername(), POSTGRES.getPassword());
                Statement statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    /** One column of one row, read as the owner — the role delivery reads with. */
    private String read(String sql) throws SQLException {
        try (Connection connection = DriverManager.getConnection(jdbcUrl, OWNER, OWNER_PASSWORD);
                Statement statement = connection.createStatement();
                var resultSet = statement.executeQuery(sql)) {
            if (!resultSet.next()) {
                throw new IllegalStateException("no row for: " + sql);
            }
            return resultSet.getString(1);
        }
    }

    private int count(String sql) throws SQLException {
        return Integer.parseInt(read(sql));
    }

    /**
     * Asserts {@code ENABLE} and {@code FORCE} on each catalog table the window names, one read per table so a
     * failure names the table instead of a set.
     */
    private void assertBothCatalogTablesAreForced(String why) throws SQLException {
        for (var table : CATALOG_TABLES) {
            assertThat(read("SELECT relrowsecurity::text || '/' || relforcerowsecurity::text FROM pg_class"
                            + " WHERE relkind = 'r' AND relname = '" + table + "'"))
                    .as(table + ": " + why)
                    .isEqualTo("true/true");
        }
    }

    // --- the scratch database's own administration ---

    private String adminJdbcUrl() {
        return POSTGRES.getJdbcUrl();
    }

    private String jdbcUrlFor(String name) {
        var base = POSTGRES.getJdbcUrl();
        var queryStart = base.indexOf('?');
        var withoutQuery = queryStart < 0 ? base : base.substring(0, queryStart);
        var suffix = queryStart < 0 ? "" : base.substring(queryStart);
        return withoutQuery.substring(0, withoutQuery.lastIndexOf('/') + 1) + name + suffix;
    }
}
