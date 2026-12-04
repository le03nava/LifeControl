package com.lifecontrol.api.fiscal.service;

import com.lifecontrol.api.currency.model.Currency;
import com.lifecontrol.api.currency.repository.CurrencyRepository;
import com.lifecontrol.api.fiscal.CfdiXmlBuilder;
import com.lifecontrol.api.fiscal.FiscalStampProvider;
import com.lifecontrol.api.fiscal.FiscalStampRequest;
import com.lifecontrol.api.fiscal.FiscalStampResult;
import com.lifecontrol.api.fiscal.dto.FiscalDocumentDraft;
import com.lifecontrol.api.fiscal.dto.FiscalDocumentStamp;
import com.lifecontrol.api.fiscal.dto.FiscalReceiverRequest;
import com.lifecontrol.api.fiscal.exception.FiscalSaleAlreadyStampedException;
import com.lifecontrol.api.fiscal.exception.FiscalSaleNotFoundException;
import com.lifecontrol.api.fiscal.exception.FiscalSealNotConfiguredException;
import com.lifecontrol.api.fiscal.exception.FiscalStampProviderNotConfiguredException;
import com.lifecontrol.api.fiscal.exception.FiscalStampRejectedException;
import com.lifecontrol.api.fiscal.exception.FiscalTaxMappingMissingException;
import com.lifecontrol.api.fiscal.model.FiscalDocument;
import com.lifecontrol.api.fiscal.model.FiscalDocumentArtifact;
import com.lifecontrol.api.fiscal.model.FiscalDocumentLine;
import com.lifecontrol.api.fiscal.model.IssuerCertificate;
import com.lifecontrol.api.fiscal.model.IssuerSeal;
import com.lifecontrol.api.fiscal.repository.FiscalDocumentArtifactRepository;
import com.lifecontrol.api.fiscal.repository.FiscalDocumentLineRepository;
import com.lifecontrol.api.fiscal.repository.FiscalDocumentRepository;
import com.lifecontrol.api.fiscal.seal.CfdiSealer;
import com.lifecontrol.api.salesorder.model.SalesOrder;
import com.lifecontrol.api.salesorder.repository.SalesOrderRepository;
import com.lifecontrol.api.tax.repository.TaxCodeRepository;
import jakarta.persistence.EntityManager;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

/**
 * The idempotent stamp attempt: one sale, one attempt key, one call to the authority, and one artefact that is
 * exactly the bytes the authority returned ({@code S10} and {@code S11} of
 * {@code odd/tasks/cfdi-fiscal-document.md}), the second half of {@code T6}.
 *
 * <p><b>The order of the four steps is the design, and each one exists because the previous one cannot say what
 * it says.</b></p>
 *
 * <ol>
 *   <li><b>The replay comes first, and it costs nothing.</b> A document for this {@code (company, sale, attempt)}
 *       that is already {@code STAMPED} is returned as it stands and the provider is <b>never called</b>. The
 *       attempt key is unique per sale by {@code uq_fiscal_document_attempt} ({@code V110}), so the read answers
 *       at most one row even when two writers raced — the loser reads the winner's document
 *       ({@code L12}(h)).</li>
 *   <li><b>A sale that already carries a stamped document is refused <i>before</i> the network call.</b>
 *       {@code uq_fiscal_document_one_stamped} ({@code V108}) would refuse the second stamped row anyway, but by
 *       then the authority had stamped a document this transaction is about to lose. A stamp is the one thing
 *       that cannot be recomputed, so the guard is here and not in the constraint alone
 *       ({@link FiscalSaleAlreadyStampedException}).</li>
 *   <li><b>The draft comes from {@link FiscalDocumentSnapshotWriter} and is never re-derived here.</b> That
 *       class is the one place a live catalog is read and frozen ({@code S9}); duplicating any of its rules
 *       — the completed-sale check, the two fiscal profiles, the product and unit keys, the tax mapping — would
 *       be a second copy of the only code allowed to decide what a document states. A fresh attempt writes the
 *       draft; a replayed key returns the one it already wrote.</li>
 *   <li><b>The provider is called once, and both answers are terminal for what was written.</b> A stamped answer
 *       writes the artefact and transitions the document to {@code STAMPED} <b>in the same transaction</b>, so a
 *       committed {@code STAMPED} row always has its XML and a failed attempt leaves neither. A rejection raises
 *       {@link FiscalStampRejectedException} carrying the provider's codes and leaves the draft — the only
 *       mutable state ({@code L9}(b)) — exactly as it was.</li>
 * </ol>
 *
 * <p><b>Why this class renders twice, and why it takes no seal from its caller ({@code T7b}).</b> The CFDI's
 * {@code Sello} is a signature <b>over</b> the document, so it cannot be computed from a document that already
 * states it: the bytes the signature covers state {@code NoCertificado} and {@code Certificado} and no seal at all
 * (decision {@code L18}(d) of {@code odd/tasks/cfdi-fiscal-document.md)). So the attempt renders the row set
 * <b>without</b> a seal, hands those bytes to the sealer, and renders again with the seal the sealer answered —
 * both from <b>one</b> {@link LocalDateTime} captured before the first of them, so the two renderings differ in
 * {@code Sello} alone. That instant is read through the {@link Clock} bean and never through a fresh
 * {@code now()} per rendering: {@code Fecha} has second precision, so a second read inside the same second would
 * render the same string while signing a document the provider never received, and a clock the suite can advance is
 * what makes the difference observable instead of argued. The consequence for the signature is deliberate: a caller
 * cannot know the bytes this class just built, so a caller cannot supply the seal. The one thing a caller could
 * still do — patch a seal into a rendered string — would be a signature over bytes nobody kept.</p>
 *
 * <p><b>Why the two catalog facts this class reads are read here and not by the builder.</b> The frozen row set
 * carries the tree's tax code and the document's currency, not the authority's {@code Impuesto} and not the
 * currency's scale; {@link CfdiXmlBuilder} is pure and receives both, so this class resolves them <b>once</b> per
 * stamp and the builder stays a function of the document. The reads are bounded to the codes the document's own
 * lines name, and the document's currency row, which is a catalog and not a tenant table.
 *
 * <p><b>Nothing here is exposed over HTTP.</b> The endpoint, the credentials and the provider adapter are
 * {@code T7}'s; this class is the transaction T7 will call.</p>
 */
@Service
public class FiscalDocumentStamper {

    private static final Logger logger = LoggerFactory.getLogger(FiscalDocumentStamper.class);

    /** The only source kind this tree issues against ({@code ck_fiscal_document_source_type}, {@code V108}). */
    private static final String SOURCE_TYPE = FiscalDocumentSnapshotWriter.SOURCE_TYPE_SALES_ORDER;

    /** {@code c_ObjetoImp} {@code 01}: not subject, so the concept states no tax node and needs no mapping. */
    private static final String TAX_OBJECT_NOT_SUBJECT = "01";

    /** The prefix a claim's actor carries, so {@code issued_by} names the ticket and not a username it lacks. */
    private static final String CLAIM_ACTOR_PREFIX = "ticket:";

    /** The builder's column name in a refusal, so the message names the column and not a rule. */
    private static final String SAT_IMPUESTO_COLUMN = "sat_impuesto";

    private final SalesOrderRepository salesOrderRepository;
    private final FiscalDocumentRepository fiscalDocumentRepository;
    private final FiscalDocumentLineRepository fiscalDocumentLineRepository;
    private final FiscalDocumentArtifactRepository fiscalDocumentArtifactRepository;
    private final CurrencyRepository currencyRepository;
    private final TaxCodeRepository taxCodeRepository;
    private final FiscalDocumentSnapshotWriter snapshotWriter;

    /**
     * The port, asked for at call time and not at construction.
     *
     * <p>{@code T7} registers the vendor's adapter; until then no bean implements the port, and injecting it
     * directly would make every context of this API fail to start for a dependency the deployment has not
     * configured. Asking when a stamp is attempted turns that into one named refusal
     * ({@link FiscalStampProviderNotConfiguredException}) instead of an undeployable service.</p>
     */
    private final ObjectProvider<FiscalStampProvider> stampProvider;

    /**
     * The sealer, asked for at call time exactly as the provider is.
     *
     * <p>Same reason, one class of failure further in: a required bean would stop the API from starting for a
     * capability a deployment may not have configured, so the absence becomes one named refusal
     * ({@link FiscalSealNotConfiguredException}) instead of an undeployable service. Both halves of one capability
     * are resolved together, right before the network call, because a document that cannot be sealed is never
     * sent.</p>
     */
    private final ObjectProvider<CfdiSealer> cfdiSealer;

    /**
     * The clock the document's {@code Fecha} is rendered from ({@code L18}(d), {@code L12}(c), {@code FiscalConfig}).
     *
     * <p>It is a {@link Clock} and not a {@code ZoneId} read through {@code LocalDateTime.now(zone)} for the reason
     * the instant is captured once at all: "the two renderings come from one instant" is a claim about one
     * <b>read</b>, and a clock this class receives is the seam that makes a second read observable. {@code Fecha}
     * has second precision, so two reads inside the same second would render the same string while still signing a
     * document the provider never received — the kind of regression a test can only catch if it can move the
     * clock.</p>
     */
    private final Clock fiscalClock;

    /**
     * Reads back the four header columns the schema states and this entity cannot write.
     *
     * <p>{@code tipo_comprobante}, {@code metodo_pago}, {@code forma_pago} and {@code exportacion} are
     * {@code insertable = false, updatable = false} — the schema's defaults write them ({@code V109}) — so the
     * instance the writer just inserted carries {@code null} in all four until something reads the row again.
     * Hibernate does not re-read a non-insertable column after an insert; the builder needs the database's values,
     * so this is the same {@code flush()} + {@code refresh()} the purchase order's derived money uses for the
     * same reason.</p>
     */
    private final EntityManager entityManager;

    private final FiscalDocumentStoreScope storeScope;

    public FiscalDocumentStamper(
            SalesOrderRepository salesOrderRepository,
            FiscalDocumentRepository fiscalDocumentRepository,
            FiscalDocumentLineRepository fiscalDocumentLineRepository,
            FiscalDocumentArtifactRepository fiscalDocumentArtifactRepository,
            CurrencyRepository currencyRepository,
            TaxCodeRepository taxCodeRepository,
            FiscalDocumentSnapshotWriter snapshotWriter,
            ObjectProvider<FiscalStampProvider> stampProvider,
            ObjectProvider<CfdiSealer> cfdiSealer,
            Clock fiscalClock,
            EntityManager entityManager,
            FiscalDocumentStoreScope storeScope) {
        this.salesOrderRepository = salesOrderRepository;
        this.fiscalDocumentRepository = fiscalDocumentRepository;
        this.fiscalDocumentLineRepository = fiscalDocumentLineRepository;
        this.fiscalDocumentArtifactRepository = fiscalDocumentArtifactRepository;
        this.currencyRepository = currencyRepository;
        this.taxCodeRepository = taxCodeRepository;
        this.snapshotWriter = snapshotWriter;
        this.stampProvider = stampProvider;
        this.cfdiSealer = cfdiSealer;
        this.fiscalClock = fiscalClock;
        this.entityManager = entityManager;
        this.storeScope = storeScope;
    }

    /**
     * Stamps one attempt of one sale, or answers with the document that attempt already stamped.
     *
     * @param salesOrderId the completed sale the document derives from; a sale of another company is not visible
     *     under the caller's tenant and is refused exactly like a sale that does not exist
     * @param attemptKey which stamp attempt this is; the same key for the same sale is the same attempt and never
     *     calls the authority twice
     * @return the stamped document and the bytes the provider returned
     * @throws com.lifecontrol.api.fiscal.exception.FiscalAttemptKeyRequiredException when the key is blank
     * @throws FiscalSaleNotFoundException when the sale does not exist or belongs to another company
     * @throws FiscalSaleAlreadyStampedException when the sale already has a live stamped document under another
     *     attempt key, raised before the provider is called
     * @throws FiscalStampRejectedException when the authority refused the document, leaving it {@code DRAFT}
     * @throws FiscalStampProviderNotConfiguredException when nothing implements the port in this deployment
     * @throws FiscalSealNotConfiguredException when nothing seals documents in this deployment
     * @throws FiscalTaxMappingMissingException when a subject concept's tax code has no authority mapping
     */
    @Transactional
    public FiscalDocumentStamp stamp(UUID salesOrderId, String attemptKey) {
        return stamp(salesOrderId, attemptKey, null);
    }

    /**
     * Stamps one attempt of one sale, with the receiver the request states for a sale that names no customer.
     *
     * <p><b>Why the receiver travels through here and stops at the writer.</b> The document's receiver is the
     * snapshot writer's fact ({@code S9}: it is the one place a live catalog is read and frozen), so this class only
     * carries the request's receiver to it and states nothing of its own about it. The one thing it <b>does</b> keep
     * is the order: the replay is answered before the draft is asked for, so a replayed attempt never consults the
     * receiver — a document that already exists already states one, and restating it is the same defect as
     * restamping it.</p>
     *
     * <p>What the writer does with it is the rule, not this class's: a stated receiver is <b>validated</b> always,
     * <b>applied</b> only when the sale names no customer, and <b>refused</b> when it contradicts the sale's own.</p>
     *
     * @param salesOrderId the completed sale the document derives from
     * @param attemptKey which stamp attempt this is
     * @param receiver the receiver the request states: applied when the sale names no customer, validated and
     *     required not to contradict it otherwise; {@code null} states none
     * @return the stamped document and the bytes the provider returned
     */
    @Transactional
    public FiscalDocumentStamp stamp(UUID salesOrderId, String attemptKey, FiscalReceiverRequest receiver) {
        var sale = salesOrderRepository
                .findById(salesOrderId)
                .orElseThrow(() -> new FiscalSaleNotFoundException(salesOrderId));

        // The store the sale belongs to decides, before the replay read: a caller of store A receives a 403 for
        // store B's sale and learns neither that a document exists nor which attempt stamped it, and nothing is
        // written or sent to the authority on that path (S4 of odd/tasks/fiscal-document-cross-store-authz.md).
        storeScope.verifyAccessOfSale(sale);

        return stampOf(sale, attemptKey, receiver, null);
    }

    /**
     * Stamps one attempt of one sale <b>on behalf of the printed ticket that carries it</b> ({@code T2}, {@code S4}
     * and {@code S6} of {@code odd/tasks/public-invoicing-page.md}).
     *
     * <p><b>Why this entry has no store gate, and why that is not an exemption.</b> The gate answers "may this
     * caller act on this store", and the caller of a printed ticket is nobody: there is no session, no store claim
     * and no operator to authorize. What it holds is a 256-bit bearer secret that names exactly one sale inside one
     * stated company, so the credential itself is the whole entitlement, and the entry that verifies it — the public
     * service, which resolves the sale <b>by that token under that company</b> — is what stands in the gate's place.
     * The bound is the lazy one, not the tight one: a caller who cannot name a sale cannot reach this method with
     * one, because the sale id never arrives from the request, only from the row the token resolved.</p>
     *
     * <p><b>Everything else is the same path.</b> The replay read, the single-stamped-document guard, the draft the
     * snapshot writer owns and the provider call are {@link #stampOf}'s body, shared with the counter entry, so
     * "a second POST answers the document" and "an invoiced sale is never stamped twice" are one implementation and
     * not two that could drift. The one thing this entry states of its own is the actor: a claim has no subject, so
     * the document records {@code ticket:<salesOrderId>} — which ticket asked — instead of inventing a username.
     * </p>
     *
     * @param salesOrderId the sale the resolving entry read <b>through the token</b>, never one the request names
     * @param attemptKey the attempt this stamp answers under, derived by the resolving entry from the ticket it
     *     verified — a digest, never the credential itself, so a second request for the same paper answers the same
     *     key and a double click, a retried request or a refreshed page finds the document instead of stamping a
     *     second one
     * @param receiver the receiver the ticket holder states, which the writer validates, applies only to a sale that
     *     names no customer, and refuses when it contradicts the sale's own
     * @return the stamped document and the bytes the provider returned
     */
    @Transactional
    public FiscalDocumentStamp stampOnBehalfOfTicket(
            UUID salesOrderId, String attemptKey, FiscalReceiverRequest receiver) {
        var sale = salesOrderRepository
                .findById(salesOrderId)
                .orElseThrow(() -> new FiscalSaleNotFoundException(salesOrderId));

        return stampOf(sale, attemptKey, receiver, claimActorOf(sale));
    }

    /**
     * One attempt of one sale, from the loaded row to the provider call — the body both entries share.
     *
     * <p><b>The order is the rule.</b> The replay is answered before the single-stamped-document guard and before
     * every catalog is read; the guard runs before the draft is asked for and therefore before the authority is
     * called; and {@code statedActor} only reaches the row, never a decision. Moving any of those three is what this
     * method exists to keep in one place.</p>
     */
    private FiscalDocumentStamp stampOf(
            SalesOrder sale, String attemptKey, FiscalReceiverRequest receiver, String statedActor) {
        // Normalized the same way the snapshot writer normalizes it before writing, because the replay is a read
        // of that written value: a padded key that the writer trimmed would otherwise look like a second attempt
        // of the sale and be refused as one, which is the idempotency inverted.
        var key = attemptKey == null ? null : attemptKey.trim();
        var recorded = fiscalDocumentRepository.findByCompanyIdAndSourceTypeAndSourceIdAndAttemptKey(
                sale.getCompanyId(), SOURCE_TYPE, sale.getId(), key);
        if (recorded.isPresent()
                && FiscalDocument.STATUS_STAMPED.equals(recorded.get().getStatus())) {
            return replay(recorded.get());
        }

        requireNoOtherStamp(sale);

        // The draft is the writer's, never a second set of its rules: a fresh key writes one and a replayed key
        // answers with the draft it wrote before, so this call is where S11's "the same attempt never stamps
        // twice" is enforced one state before the stamp itself.
        var draft = snapshotWriter.createDraft(sale.getId(), key, receiver, statedActor);
        return stampDraft(sale, draft);
    }

    /**
     * The actor a claim states: <b>which ticket</b> asked, because the caller is nobody the claims can name.
     *
     * <p>{@code fiscal_document.issued_by} is {@code NOT NULL} ({@code V108}) and it is the audit trail of who asked
     * for the document, so the value has to answer that question even here. It does not answer "which username",
     * because there is none; it answers "this sale's printed ticket", which is exactly the caller and is resolvable
     * back to the sale. A second column would be a second place where one fact lives, so the prefix is the whole
     * mechanism.</p>
     */
    static String claimActorOf(SalesOrder sale) {
        return CLAIM_ACTOR_PREFIX + sale.getId();
    }

    // ─── the stamp ─────────────────────────────────────────────────────────────────────────────────────

    private FiscalDocumentStamp stampDraft(SalesOrder sale, FiscalDocumentDraft draft) {
        var document = fiscalDocumentRepository
                .findById(draft.id())
                .orElseThrow(() -> new IllegalStateException("Attempt " + draft.attemptKey() + " of sale "
                        + sale.getId() + " answered document " + draft.id() + " and it cannot be read back."));
        refreshStatementFacts(document);
        var lines = fiscalDocumentLineRepository.findByFiscalDocumentIdOrderByCreatedAtAsc(document.getId());
        if (lines.isEmpty()) {
            throw new IllegalStateException("Fiscal document " + document.getId() + " states no concept, and a "
                    + "CFDI without concepts is a document the authority refuses. The snapshot writer reads the "
                    + "sale's enabled lines, so a sale with none has nothing to invoice.");
        }

        var provider = stampProvider.getIfAvailable();
        if (provider == null) {
            throw new FiscalStampProviderNotConfiguredException(document.getId());
        }
        // The other half of the same capability, resolved here for the same reason: a document nothing can seal is
        // never sent (L18(d)).
        var sealer = cfdiSealer.getIfAvailable();
        if (sealer == null) {
            throw new FiscalSealNotConfiguredException(document.getId());
        }

        // One instant for the two renderings, captured before the first of them: it is what makes "they differ in
        // Sello alone" true instead of likely, because a second read of the clock would move `Fecha` by a second
        // and the seal would cover a document the provider never received (L18(d)).
        var fecha = LocalDateTime.now(fiscalClock);
        var certificate = sealer.certificate();
        var builder = builderFor(document.getCurrency(), lines);
        var unsigned = builder.build(document, lines, certificate, fecha);
        var sealedXml = builder.build(document, lines, issuerSealOf(certificate, sealer.seal(unsigned)), fecha);

        var answer = provider.stamp(new FiscalStampRequest(sealedXml, document.getEmisorRfc()));
        if (answer instanceof FiscalStampResult.Rejected rejected) {
            // Nothing was written: the artefact and the transition below are the only writes of this transaction,
            // so a rejection leaves the draft exactly as the attempt found it (S11).
            logger.warn(
                    "Fiscal stamp rejected: document={}, sale={}, attempt={}, issues={}",
                    document.getId(),
                    sale.getId(),
                    draft.attemptKey(),
                    rejected.issues().size());
            throw new FiscalStampRejectedException(document.getId(), sale.getId(), rejected.issues());
        }

        var stamped = (FiscalStampResult.Stamped) answer;
        keep(document, stamped);
        logger.info(
                "Fiscal document stamped: document={}, sale={}, attempt={}, uuid={}",
                document.getId(),
                sale.getId(),
                draft.attemptKey(),
                stamped.uuid());
        return describe(document, stamped.xml(), true);
    }

    /** The three attributes a sealed document states, from the certificate the sealer holds and the seal it made. */
    private static IssuerSeal issuerSealOf(IssuerCertificate certificate, String sello) {
        return new IssuerSeal(certificate.noCertificado(), certificate.certificado(), sello);
    }

    /** Reads the four schema-stated header columns back onto the instance, which the insert could not set. */
    private void refreshStatementFacts(FiscalDocument document) {
        fiscalDocumentRepository.flush();
        entityManager.refresh(document);
    }

    /**
     * Keeps the provider's bytes and moves the document out of {@code DRAFT}, in this transaction.
     *
     * <p>The artefact is written first so the row set never contains a {@code STAMPED} document whose XML was
     * not kept, and the transition is the <b>one</b> legitimate {@code UPDATE} of {@code fiscal_document}
     * ({@code V108}, {@code L9}(b)). The trigger still protects a stamped row — any later update or delete of it
     * raises — so what this method opens is the transition and nothing else.</p>
     */
    private void keep(FiscalDocument document, FiscalStampResult.Stamped stamped) {
        fiscalDocumentArtifactRepository.save(
                new FiscalDocumentArtifact(document.getId(), document.getCompanyId(), stamped.xml()));
        document.setStatus(FiscalDocument.STATUS_STAMPED);
        document.setUuidFiscal(stamped.uuid());
        document.setStampedAt(stamped.stampedAt());
        fiscalDocumentRepository.saveAndFlush(document);
    }

    // ─── the replay and the guard ──────────────────────────────────────────────────────────────────────

    /**
     * The answer for an attempt that already stamped: the row and the artefact, and no provider call.
     *
     * <p>{@code xml} is {@code null} when the stamped row kept no artefact. The schema does not forbid that state
     * ({@code L9}(d) is a reading of the primary key, not a constraint), so a replay does not invent one, does
     * not re-stamp and does not fail: {@code S10} makes the <b>artefact</b> the authority of a reprint, and a
     * document without one is a defect the reprint path ({@code T8}) is where to answer.</p>
     */
    private FiscalDocumentStamp replay(FiscalDocument document) {
        var xml = fiscalDocumentArtifactRepository
                .findByCompanyIdAndFiscalDocumentId(document.getCompanyId(), document.getId())
                .map(FiscalDocumentArtifact::getXml)
                .orElse(null);
        logger.info(
                "Fiscal stamp replay: document={}, attempt={}, artefact={}",
                document.getId(),
                document.getAttemptKey(),
                xml != null);
        return describe(document, xml, false);
    }

    /**
     * Refuses a second, differently keyed attempt at a sale that is already invoiced, before calling anyone.
     *
     * <p>The replay above has already returned for its own key, so every stamped document found here belongs to
     * another attempt and cannot be this one.</p>
     */
    private void requireNoOtherStamp(SalesOrder sale) {
        fiscalDocumentRepository
                .findByCompanyIdAndSourceTypeAndSourceIdOrderByCreatedAtAsc(
                        sale.getCompanyId(), SOURCE_TYPE, sale.getId())
                .stream()
                .filter(candidate -> FiscalDocument.STATUS_STAMPED.equals(candidate.getStatus()))
                .findFirst()
                .ifPresent(stamped -> {
                    throw new FiscalSaleAlreadyStampedException(sale.getId(), stamped.getId(), stamped.getUuidFiscal());
                });
    }

    // ─── the builder's two inputs, read once ───────────────────────────────────────────────────────────

    /**
     * The builder for this document: the currency's decimals and the authority's {@code Impuesto} per code.
     *
     * <p>Both are read here, once, and handed to the pure builder — the reason is in its javadoc. The currency
     * row is guaranteed by {@code fiscal_document.currency}'s foreign key; a missing one is a broken schema and
     * not a caller's mistake, so it is an {@code IllegalStateException} and not a named refusal.</p>
     */
    private CfdiXmlBuilder builderFor(String currencyCode, List<FiscalDocumentLine> lines) {
        var minorUnits = currencyRepository
                .findById(currencyCode)
                .map(Currency::getMinorUnits)
                .orElseThrow(() -> new IllegalStateException("Fiscal document states currency " + currencyCode
                        + " and the currency catalog does not carry it, so its amounts have no scale to be "
                        + "rendered at."));
        return new CfdiXmlBuilder(minorUnits, satImpuestoByTaxCode(lines));
    }

    /**
     * The authority's {@code Impuesto} for each tax code the concepts actually name.
     *
     * <p>A not-subject concept is skipped because it states no tax node at all ({@code V110}); every other one
     * has to resolve, and a code the catalog does not carry or has not mapped is refused by name instead of
     * written as a guess ({@code S3}, ADR-0007 decision 11). The code's absence from the returned map is what
     * the builder refuses, so the column is named in exactly one place.</p>
     */
    private Map<String, String> satImpuestoByTaxCode(List<FiscalDocumentLine> lines) {
        Map<String, String> byCode = new LinkedHashMap<>();
        for (var line : lines) {
            if (TAX_OBJECT_NOT_SUBJECT.equals(line.getTaxObject()) || byCode.containsKey(line.getTaxCode())) {
                continue;
            }
            var taxCode = taxCodeRepository
                    .findById(line.getTaxCode())
                    .orElseThrow(() -> FiscalTaxMappingMissingException.ofUnknownCode(
                            line.getSalesOrderItemId(), line.getTaxCode()));
            if (StringUtils.hasText(taxCode.getSatImpuesto())) {
                byCode.put(taxCode.getCode(), taxCode.getSatImpuesto());
            }
        }
        return byCode;
    }

    // ─── the answer ───────────────────────────────────────────────────────────────────────────────────

    private FiscalDocumentStamp describe(FiscalDocument document, String xml, boolean now) {
        return new FiscalDocumentStamp(
                document.getId(),
                document.getCompanyId(),
                document.getSourceId(),
                document.getAttemptKey(),
                document.getStatus(),
                document.getUuidFiscal(),
                document.getStampedAt(),
                xml,
                now);
    }
}
