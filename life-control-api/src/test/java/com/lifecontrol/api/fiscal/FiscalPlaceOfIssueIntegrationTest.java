package com.lifecontrol.api.fiscal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.lifecontrol.api.accounting.catalog.StarterAccountingCatalogApplier;
import com.lifecontrol.api.fiscal.exception.FiscalReceiverDomicileMismatchException;
import com.lifecontrol.api.fiscal.model.FiscalDocument;
import com.lifecontrol.api.fiscal.model.FiscalDocumentLine;
import com.lifecontrol.api.fiscal.model.IssuerSeal;
import com.lifecontrol.api.fiscal.repository.FiscalDocumentLineRepository;
import com.lifecontrol.api.fiscal.repository.FiscalDocumentRepository;
import com.lifecontrol.api.fiscal.service.FiscalDocumentSnapshotWriter;
import com.lifecontrol.api.support.AbstractPostgresIntegrationTest;
import jakarta.persistence.EntityManager;
import java.io.StringReader;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import javax.xml.parsers.DocumentBuilderFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.annotation.Transactional;
import org.w3c.dom.Document;
import org.xml.sax.InputSource;

/**
 * The store's own place of issue — ADR-0009, invariants {@code P2}, {@code P3} and {@code P4} (issue {@code #1114}).
 *
 * <p><b>What each case pins.</b> {@code P2}: a document whose sale's store declares a fiscal postal code states
 * <b>that</b> code as {@code LugarExpedicion}, in the frozen row and in the rendered XML. {@code P4}: the generic
 * receiver's domicile refusal compares {@code DomicilioFiscalReceptor} against the effective place of issue, so a
 * receiver whose code equals the store's is accepted and one whose code equals the company's but not the store's
 * is refused. {@code P3} — a store that declares none keeps producing the company's zip — stays pinned by the two
 * sibling suites ({@code FiscalDocumentSnapshotWriterIntegrationTest} and
 * {@code FiscalCfdiXmlBuilderIntegrationTest}), whose seeded store declares no zip and whose documents keep
 * stating {@code ISSUER_ZIP}; those cases are the fallback half and are deliberately not restated here.</p>
 *
 * <p><b>Why the document comes from the real writer over the real sale.</b> The subject is the snapshot: a
 * hand-set {@code lugar_expedicion} would be a second account of the rule instead of the rule. The draft is
 * written by {@link FiscalDocumentSnapshotWriter} over the {@link FiscalDocumentSeed}'s completed sale and read
 * back from {@code fiscal_document}, and the XML is rendered from the frozen rows the way the stamper reads
 * them.</p>
 */
@SpringBootTest
@Transactional
@DisplayName("The store declares the place of issue (ADR-0009 P2-P4, issue #1114)")
class FiscalPlaceOfIssueIntegrationTest extends AbstractPostgresIntegrationTest {

    /** A frontier postal code: five digits, and deliberately not the {@link FiscalDocumentSeed#ISSUER_ZIP}. */
    private static final String STORE_ZIP = "22000";

    /** A generic receiver RFC — the case the authority's CFDI40149 rule is about. */
    private static final String GENERIC_RFC = "XAXX010101000";

    /** The instant the rendering states, fixed so nothing in the XML is asserted against a moving value. */
    private static final LocalDateTime FECHA = LocalDateTime.of(2026, 12, 15, 10, 15, 30);

    /** The seal is {@code T7}'s to produce, so the rendering receives a fixed one. */
    private static final IssuerSeal SEAL = new IssuerSeal("30001000000400002434", "MIIBc2VhbA==", "c2VsbG8tY2Zk");

    @Autowired
    private FiscalDocumentSnapshotWriter writer;

    @Autowired
    private FiscalDocumentRepository documentRepository;

    @Autowired
    private FiscalDocumentLineRepository lineRepository;

    @Autowired
    private JdbcTemplate jdbc;

    /**
     * The persistence context of this test's transaction: cleared before a writer call, because several cases
     * state a fact with a raw {@code UPDATE} — the store's zip and the customer's zip — and the writer reads those
     * rows through the repositories.
     */
    @Autowired
    private EntityManager entityManager;

    @Autowired
    private StarterAccountingCatalogApplier accountingCatalog;

    private FiscalDocumentSeed seed;

    @BeforeEach
    void seedACompletedSaleWithAFiscalProfile() {
        seed = new FiscalDocumentSeed(jdbc, accountingCatalog).aCompletedSaleWithAFiscalProfile();
    }

    @AfterEach
    void clearTheIdentity() {
        SecurityContextHolder.clearContext();
    }

    // ──────────────────────────────────────
    // P2 — the store's declared zip is the place of issue
    // ──────────────────────────────────────

    @Test
    @DisplayName(
            "P2: a sale whose store declares a fiscal zip freezes that zip as lugar_expedicion, not the " + "company's")
    void theStoreZipIsFrozenAsThePlaceOfIssue() {
        assertThat(STORE_ZIP).isNotEqualTo(FiscalDocumentSeed.ISSUER_ZIP);
        seed.declareStoreFiscalZipCode(STORE_ZIP);

        var draft = writer.createDraft(seed.sale(), "place-of-issue-row");
        entityManager.clear();

        assertThat(draft.written()).isTrue();
        var document = row(draft.id());
        assertThat(document.get("lugar_expedicion"))
                .as("the store declared its own place of issue, and the snapshot freezes it (ADR-0009 P2)")
                .isEqualTo(STORE_ZIP);
        assertThat(document.get("company_id")).isEqualTo(seed.company());
        assertThat(document.get("source_id")).isEqualTo(seed.sale());
    }

    @Test
    @DisplayName("P2/S3: the rendered XML states the store-derived place of issue for a frontier store")
    void theXmlStatesTheStoreDerivedPlaceOfIssue() {
        assertThat(STORE_ZIP).isNotEqualTo(FiscalDocumentSeed.ISSUER_ZIP);
        seed.declareStoreFiscalZipCode(STORE_ZIP);
        entityManager.clear();

        var draft = writer.createDraft(seed.sale(), "place-of-issue-xml");
        var xml = renderDraft(draft.id());
        var document = parse(xml);

        assertThat(attribute(document.getDocumentElement(), "LugarExpedicion"))
                .as("Comprobante@LugarExpedicion is the frozen store zip the authority cross-checks against the "
                        + "8% stimulus (issue #1114)")
                .isEqualTo(STORE_ZIP);
    }

    // ──────────────────────────────────────
    // P4 — the generic receiver's domicile compares against the effective place of issue
    // ──────────────────────────────────────

    @Test
    @DisplayName("P4: a generic receiver whose fiscal zip equals the store's and differs from the company's is "
            + "accepted, and the document states the store zip as lugar_expedicion")
    void aGenericReceiverMatchingTheStoreZipIsAccepted() {
        seed.declareStoreFiscalZipCode(STORE_ZIP);
        jdbc.update(
                "UPDATE customers SET rfc = ?, fiscal_zip_code = ? WHERE id = ?",
                GENERIC_RFC,
                STORE_ZIP,
                seed.customer());
        entityManager.clear();

        var draft = writer.createDraft(seed.sale(), "place-of-issue-generic-accepted");
        entityManager.clear();

        assertThat(draft.written())
                .as("the effective place of issue is the store's zip, so the generic receiver matches it")
                .isTrue();
        var document = row(draft.id());
        assertThat(document.get("receptor_rfc")).isEqualTo(GENERIC_RFC);
        assertThat(document.get("receptor_zip_code")).isEqualTo(STORE_ZIP);
        assertThat(document.get("lugar_expedicion")).isEqualTo(STORE_ZIP);
    }

    @Test
    @DisplayName("P4: a generic receiver whose fiscal zip matches the company's but not the store's is refused "
            + "naming the effective place of issue, and writes nothing")
    void aGenericReceiverMatchingTheCompanyButNotTheStoreIsRefused() {
        seed.declareStoreFiscalZipCode(STORE_ZIP);
        jdbc.update(
                "UPDATE customers SET rfc = ?, fiscal_zip_code = ? WHERE id = ?",
                GENERIC_RFC,
                FiscalDocumentSeed.ISSUER_ZIP,
                seed.customer());
        entityManager.clear();

        assertThatThrownBy(() -> writer.createDraft(seed.sale(), "place-of-issue-generic-refused"))
                .isInstanceOf(FiscalReceiverDomicileMismatchException.class)
                .hasMessageContaining(GENERIC_RFC)
                .hasMessageContaining(FiscalDocumentSeed.ISSUER_ZIP)
                .hasMessageContaining(STORE_ZIP);

        assertThat(documentCount())
                .as("a generic receiver whose zip contradicts the effective place of issue is refused before the "
                        + "first write")
                .isZero();
    }

    // ──────────────────────────────────────
    // the fixtures
    // ──────────────────────────────────────

    private Map<String, Object> row(java.util.UUID documentId) {
        return jdbc.queryForMap("SELECT * FROM fiscal_document WHERE id = ?", documentId);
    }

    private long documentCount() {
        return jdbc.queryForObject(
                "SELECT count(*) FROM fiscal_document WHERE company_id = ?", Long.class, seed.company());
    }

    /** Renders one draft from the rows as the database holds them, the way the attempt reads them. */
    private String renderDraft(java.util.UUID documentId) {
        FiscalDocument document = documentRepository.findById(documentId).orElseThrow();
        documentRepository.flush();
        entityManager.refresh(document);
        List<FiscalDocumentLine> lines =
                new ArrayList<>(lineRepository.findByFiscalDocumentIdOrderByCreatedAtAsc(documentId));
        return new CfdiXmlBuilder(2, Map.of("IVA", "002", "TASA_0", "002", "EXENTO", "002"))
                .build(document, lines, SEAL, FECHA);
    }

    private static Document parse(String xml) {
        try {
            var factory = DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(true);
            return factory.newDocumentBuilder().parse(new InputSource(new StringReader(xml)));
        } catch (Exception cannotParse) {
            throw new IllegalStateException("the builder's own output has to be well formed XML", cannotParse);
        }
    }

    private static String attribute(org.w3c.dom.Node node, String name) {
        return ((org.w3c.dom.Element) node).getAttribute(name);
    }
}
