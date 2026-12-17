package com.lifecontrol.api.fiscal.service;

import com.lifecontrol.api.common.auth.CurrentUserContext;
import com.lifecontrol.api.company.model.Company;
import com.lifecontrol.api.company.repository.CompanyRepository;
import com.lifecontrol.api.customer.model.Customer;
import com.lifecontrol.api.customer.repository.CustomerRepository;
import com.lifecontrol.api.customer.service.CustomerService;
import com.lifecontrol.api.fiscal.FiscalPaymentForm;
import com.lifecontrol.api.fiscal.FiscalPaymentMethod;
import com.lifecontrol.api.fiscal.dto.FiscalDocumentDraft;
import com.lifecontrol.api.fiscal.dto.FiscalReceiverRequest;
import com.lifecontrol.api.fiscal.exception.FiscalAttemptConflictException;
import com.lifecontrol.api.fiscal.exception.FiscalAttemptKeyRequiredException;
import com.lifecontrol.api.fiscal.exception.FiscalIssuerProfileIncompleteException;
import com.lifecontrol.api.fiscal.exception.FiscalLineKeyMissingException;
import com.lifecontrol.api.fiscal.exception.FiscalPaymentFormNotStateableException;
import com.lifecontrol.api.fiscal.exception.FiscalReceiverContradictionException;
import com.lifecontrol.api.fiscal.exception.FiscalReceiverDivergenceException;
import com.lifecontrol.api.fiscal.exception.FiscalReceiverDomicileMismatchException;
import com.lifecontrol.api.fiscal.exception.FiscalReceiverProfileIncompleteException;
import com.lifecontrol.api.fiscal.exception.FiscalReceiverShapeInvalidException;
import com.lifecontrol.api.fiscal.exception.FiscalSaleNotCompletedException;
import com.lifecontrol.api.fiscal.exception.FiscalSaleNotFoundException;
import com.lifecontrol.api.fiscal.exception.FiscalTaxFactorUnsupportedException;
import com.lifecontrol.api.fiscal.exception.FiscalTaxMappingMissingException;
import com.lifecontrol.api.fiscal.model.FiscalDocument;
import com.lifecontrol.api.fiscal.model.FiscalDocumentLine;
import com.lifecontrol.api.fiscal.repository.FiscalDocumentLineRepository;
import com.lifecontrol.api.fiscal.repository.FiscalDocumentRepository;
import com.lifecontrol.api.measureunit.repository.MeasureUnitRepository;
import com.lifecontrol.api.paymentmethod.repository.PaymentMethodRepository;
import com.lifecontrol.api.product.model.Product;
import com.lifecontrol.api.product.model.ProductVariant;
import com.lifecontrol.api.product.repository.ProductRepository;
import com.lifecontrol.api.product.repository.ProductVariantRepository;
import com.lifecontrol.api.salesorder.model.SalesOrder;
import com.lifecontrol.api.salesorder.model.SalesOrderItem;
import com.lifecontrol.api.salesorder.model.SalesOrderState;
import com.lifecontrol.api.salesorder.repository.SalePaymentRepository;
import com.lifecontrol.api.salesorder.repository.SalesOrderItemRepository;
import com.lifecontrol.api.salesorder.repository.SalesOrderRepository;
import com.lifecontrol.api.store.model.CompanyStore;
import com.lifecontrol.api.store.repository.CompanyStoreRepository;
import com.lifecontrol.api.tax.repository.TaxCodeRepository;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

/**
 * Turns a completed sale into a {@code DRAFT} fiscal document with its frozen concepts — the first pull request
 * of {@code T6}, and the only place in this tree that reads a live catalog to state a fiscal fact
 * ({@code S9} and {@code S11} of {@code odd/tasks/cfdi-fiscal-document.md}, decisions {@code L12}(e),
 * {@code L12}(f) and {@code L12}(h) of the same record).
 *
 * <p><b>This is the seam, and it is the whole reason the class is a separate slice.</b> Everything a stamped
 * CFDI states is copied <b>here</b>: the issuer's and the receiver's fiscal identities, the two authority keys
 * of every concept, the description, the quantities and values, the tax object, the base, the tax, its factor
 * and its rate, and the money of the document. <b>After this method returns, no catalog is ever read again</b>
 * — a re-issue, a reprint and a cancellation read the document's own columns (S9) — so this is the one place
 * where {@code products}, {@code measure_units}, {@code tax_code}, {@code customers} and {@code companies} are
 * allowed to be the answer, and the reason its javadoc is longer than its body:</p>
 *
 * <ul>
 *   <li>the <b>receiver</b> comes from the sale's customer — {@code receptor_rfc}, the customer's
 *       <b>legal</b> name, regime, fiscal postal code and default use of the voucher — and a sale that names
 *       none takes the receiver the <b>issue request</b> states ({@code S4} of
 *       {@code odd/tasks/sale-receiver-at-issue.md}): an existing {@code customerId}, or the five inline fiscal
 *       facts, which also leave behind the {@code customers} row the next sale reuses;</li>
 *   <li>the <b>issuer</b> comes from the company — {@code emisor_rfc}, its legal name, its regime, and
 *       {@code lugar_expedicion} from the <b>effective place of issue</b>: the sale's store's declared
 *       {@code company_stores.fiscal_zip_code} when it has one, and {@code companies.fiscal_zip_code} when the
 *       store declares none (ADR-0009, {@code S1} + {@code S9}, {@code L6}(b));</li>
 *   <li>the <b>money</b> is the sale's four parts and its currency, with {@code tax_withheld} at zero because
 *       withholding is {@code T9}'s decision and not this slice's;</li>
 *   <li>each <b>line</b> is one enabled sale line: its own sale-line id, the product's fiscal key and the
 *       unit's key, the description, the quantity and values, and the tax the sale line already froze;</li>
 *   <li>{@code issued_by} is the caller, from {@link CurrentUserContext}.</li>
 * </ul>
 *
 * <p><b>Why the document and the lines are written in one transaction and why the document is a
 * {@code DRAFT}.</b> A stamp attempt that wrote a document without its lines would be a document that states
 * less than the sale, and {@code L9}(b) makes a draft the only mutable state precisely so a failed attempt
 * leaves something a later attempt can find rather than garbage nobody can delete — {@code V108} revokes
 * {@code DELETE} on all three tables. Nothing here stamps: the transition out of {@code DRAFT} is the second
 * pull request's.</p>
 *
 * <p><b>The total is the document's own arithmetic, not the sale's total.</b> The authority's document states
 * subtotal, discount and tax and <b>its total is their sum</b>; it has no rounding term ({@code L9}(g)). So
 * {@code total_amount} is computed from the parts, and the difference from the sale's total — bounded to one
 * minor unit by {@code ck_order_rounding_bounded} — is exactly the tolerance
 * {@code trg_fiscal_document_snapshot_matches_sale} grants at commit. Copying the sale's total would make
 * {@code ck_fiscal_document_total} refuse every sale that carries a rounding adjustment.</p>
 *
 * <p><b>The refusals, each by name and none of them a database error.</b> A sale that is not there (or is
 * another company's, which the policy makes the same answer), a sale that is not {@code COMPLETED}, a sale whose
 * document would be issued with the deferred payment method ({@code S13}), a receiver
 * that states no customer and no receiver either, an incomplete profile, a receiver the request states in neither
 * of its two shapes, in disagreement with the customer its RFC names, or in contradiction with the customer the sale
 * already names, an issuer that has not declared its regime,
 * its place of issue or its legal name, a product or unit with no authority key, a tax code with no mapping, a tax
 * code mapped to a quota, and a blank attempt key. Every one
 * of them is raised <b>before the first write</b>, so a refused attempt leaves nothing behind — {@code S11}:
 * «a failure leaves no stamped row», and a draft it did not mean to write is the same defect one state
 * earlier.</p>
 *
 * <p><b>The attempt is idempotent, and the schema is why.</b> An attempt that already wrote its document is
 * found by {@code (company, source, attempt)} — {@code uq_fiscal_document_attempt}, {@code V110} — and answered
 * with the document it wrote, writing nothing ({@code L12}(h)). The read is the fast path and the constraint is
 * the guarantee: two concurrent writers both miss the read, both insert, and the schema refuses the second,
 * which is translated into {@link FiscalAttemptConflictException} rather than leaking a
 * {@code DataIntegrityViolationException} whose message names a rule and no fact.</p>
 */
@Service
public class FiscalDocumentSnapshotWriter {

    private static final Logger logger = LoggerFactory.getLogger(FiscalDocumentSnapshotWriter.class);

    /** The only source kind this tree issues against: {@code ck_fiscal_document_source_type} closes the set. */
    public static final String SOURCE_TYPE_SALES_ORDER = "SALES_ORDER";

    /**
     * The tax code that means "not subject to the tax".
     *
     * <p>{@code V103} maps it to <b>no</b> authority coordinates on purpose: "not subject" is the absence of a
     * tax node and not a tax of zero ({@code L6}(d)), so a line carrying it states the object {@code 01} and asks
     * the catalog nothing.</p>
     */
    private static final String NOT_SUBJECT_TAX_CODE = "NA";

    /** {@code c_ObjetoImp} {@code 01}: not subject to the tax, so the builder emits no tax node (L12(e)). */
    private static final String TAX_OBJECT_NOT_SUBJECT = "01";

    /** {@code c_ObjetoImp} {@code 02}: subject, and the tax is broken out. Codes {@code 03}/{@code 04} are not written. */
    private static final String TAX_OBJECT_SUBJECT = "02";

    /** The authority's factor for a rate — which is the only one this tree can state with a number. */
    private static final String FACTOR_RATE = "Tasa";

    /** The authority's factor for a quota, which this tree holds no column for. Refused, never written. */
    private static final String FACTOR_QUOTA = "Cuota";

    /** The authority's factor for an exempt concept: a factor and no rate (L12(f)). */
    private static final String FACTOR_EXEMPT = "Exento";

    /**
     * The two generic receiver RFCs the authority defines — "público en general" and a foreign resident — whose
     * {@code DomicilioFiscalReceptor} must equal the place of issue ({@code S1} and {@code D1} of
     * {@code odd/tasks/generic-receiver-domicile.md}, issue {@code #1112}). This is the single owner of both
     * literals: a source-scan test fails if either appears elsewhere in {@code src/main/java}.
     */
    private static final Set<String> GENERIC_RECEIVER_RFCS = Set.of("XAXX010101000", "XEXX010101000");

    /** The two authority keys a concept cannot omit, named so a refusal names a column and not a rule. */
    private static final String PRODUCT_KEY_COLUMN = "products.sat_code";

    private static final String UNIT_KEY_COLUMN = "measure_units.sat_code";

    private final SalesOrderRepository salesOrderRepository;
    private final SalesOrderItemRepository salesOrderItemRepository;
    private final CustomerRepository customerRepository;
    private final CustomerService customerService;
    private final CompanyRepository companyRepository;
    private final CompanyStoreRepository companyStoreRepository;
    private final ProductVariantRepository productVariantRepository;
    private final ProductRepository productRepository;
    private final MeasureUnitRepository measureUnitRepository;
    private final TaxCodeRepository taxCodeRepository;
    private final FiscalDocumentRepository fiscalDocumentRepository;
    private final FiscalDocumentLineRepository fiscalDocumentLineRepository;
    private final SalePaymentRepository salePaymentRepository;
    private final PaymentMethodRepository paymentMethodRepository;
    private final CurrentUserContext currentUserContext;

    public FiscalDocumentSnapshotWriter(
            SalesOrderRepository salesOrderRepository,
            SalesOrderItemRepository salesOrderItemRepository,
            CustomerRepository customerRepository,
            CustomerService customerService,
            CompanyRepository companyRepository,
            CompanyStoreRepository companyStoreRepository,
            ProductVariantRepository productVariantRepository,
            ProductRepository productRepository,
            MeasureUnitRepository measureUnitRepository,
            TaxCodeRepository taxCodeRepository,
            FiscalDocumentRepository fiscalDocumentRepository,
            FiscalDocumentLineRepository fiscalDocumentLineRepository,
            SalePaymentRepository salePaymentRepository,
            PaymentMethodRepository paymentMethodRepository,
            CurrentUserContext currentUserContext) {
        this.salesOrderRepository = salesOrderRepository;
        this.salesOrderItemRepository = salesOrderItemRepository;
        this.customerRepository = customerRepository;
        this.customerService = customerService;
        this.companyRepository = companyRepository;
        this.companyStoreRepository = companyStoreRepository;
        this.productVariantRepository = productVariantRepository;
        this.productRepository = productRepository;
        this.measureUnitRepository = measureUnitRepository;
        this.taxCodeRepository = taxCodeRepository;
        this.fiscalDocumentRepository = fiscalDocumentRepository;
        this.fiscalDocumentLineRepository = fiscalDocumentLineRepository;
        this.salePaymentRepository = salePaymentRepository;
        this.paymentMethodRepository = paymentMethodRepository;
        this.currentUserContext = currentUserContext;
    }

    /**
     * Writes the {@code DRAFT} document and its concepts for one attempt of one sale, or answers with the
     * document that attempt already wrote.
     *
     * @param salesOrderId the completed sale the document derives from; the sale of another company is not
     *     visible under the caller's tenant and is therefore refused exactly like a sale that does not exist
     * @param attemptKey which stamp attempt this is; the same key for the same sale is the same attempt, and a
     *     replayed one writes nothing
     * @return the document the attempt names and how many concepts it states
     * @throws FiscalAttemptKeyRequiredException when the key is blank, because the key is what makes a replay a
     *     no-op
     * @throws FiscalSaleNotFoundException when the sale does not exist or belongs to another company
     * @throws FiscalSaleNotCompletedException when the sale has not reached {@code COMPLETED}
     * @throws FiscalReceiverProfileIncompleteException when the sale names no customer and the request states none
     *     either, when the customer is not this company's, when the customer's profile is incomplete, or when it has
     *     no RFC
     * @throws FiscalIssuerProfileIncompleteException when the company has not declared its regime, its place of
     *     issue or its legal name
     * @throws FiscalLineKeyMissingException when a product or a measure unit has no authority key
     * @throws FiscalTaxMappingMissingException when a line's tax code has no mapping onto the authority's
     *     coordinates
     * @throws FiscalTaxFactorUnsupportedException when that mapping states a quota, which this tree cannot
     *     express
     * @throws FiscalAttemptConflictException when another writer committed the same attempt first
     */
    @Transactional
    public FiscalDocumentDraft createDraft(UUID salesOrderId, String attemptKey) {
        return createDraft(salesOrderId, attemptKey, null);
    }

    /**
     * Writes the {@code DRAFT} document for one attempt of one sale, with the receiver the request states when the
     * sale states none of its own.
     *
     * <p><b>Why a {@code null} receiver is exactly the old behavior.</b> Every sale whose {@code customer_id} is
     * set keeps using that customer, and a counter sale with no receiver keeps being refused by the same sentence
     * it was refused with before («the sale names no customer»). {@code S4} adds an entrance to the fact the
     * document already stores; it does not change the rule that reads it.</p>
     *
     * <p><b>What a stated receiver is, when the sale already names one.</b> It is validated and it must not
     * contradict the sale's own: the document keeps stating the sale's customer either way, and a request that names
     * another receiver is a 400 rather than an instruction that is silently not applied.</p>
     *
     * @param salesOrderId the completed sale the document derives from
     * @param attemptKey which stamp attempt this is
     * @param receiver the receiver the request states: applied when the sale names no customer, and otherwise
     *     validated and required to be that same receiver; {@code null} means the request states none
     * @return the document the attempt names and how many concepts it states
     * @throws FiscalReceiverShapeInvalidException when the receiver states both shapes, neither, or a partial inline
     *     form — a 400 naming the shape and the missing fact
     * @throws FiscalReceiverContradictionException when the sale names a customer and the stated receiver is not that
     *     same one — a 400 naming both identities
     * @throws FiscalReceiverDomicileMismatchException when the receiver is one of the two generic RFCs and its fiscal
     *     postal code differs from the company's place of issue — a 400 naming both values and both columns
     * @throws FiscalReceiverDivergenceException when the inline facts disagree with the customer row the same
     *     company stores under that RFC — a 400 naming the facts that differ
     * @throws com.lifecontrol.api.customer.exception.InvalidReceiverRegimenFiscalException or
     *     {@code InvalidReceiverUsoCfdiException} when a newly created receiver states a code outside the
     *     authority's vocabulary
     */
    @Transactional
    public FiscalDocumentDraft createDraft(UUID salesOrderId, String attemptKey, FiscalReceiverRequest receiver) {
        return createDraft(salesOrderId, attemptKey, receiver, null);
    }

    /**
     * Writes the {@code DRAFT} document for one attempt, stating <b>who</b> issued it when the entry names an actor.
     *
     * <p><b>Why the actor is a parameter and not a second reading of the request.</b> {@code issued_by} is
     * {@code NOT NULL} ({@code V108}) and is the audit trail of who asked for the document, which an operator's own
     * claims answer. A printed ticket's claim has neither a {@code sub} nor a {@code preferred_username} — the caller
     * has no session at all — and inventing one would write a row nobody can stand behind. The entry that knows which
     * ticket it is therefore states the actor, and {@code null} keeps the previous answer byte for byte: the
     * request's {@code sub}, then its {@code preferred_username}, then the refusal that says neither arrived.</p>
     *
     * @param statedActor who issues, as the calling entry states it; {@code null} means "read it from the request",
     *     which is every caller that has one
     */
    @Transactional
    public FiscalDocumentDraft createDraft(
            UUID salesOrderId, String attemptKey, FiscalReceiverRequest receiver, String statedActor) {
        var key = requireAttemptKey(salesOrderId, attemptKey);
        var sale = salesOrderRepository
                .findById(salesOrderId)
                .orElseThrow(() -> new FiscalSaleNotFoundException(salesOrderId));

        requireCompleted(sale);
        requirePaidWhenItHappens(sale);

        // The replay is answered after the two facts the sale owns and before every catalog is read: a document
        // that exists already states the catalogs as they stood, and re-reading them to answer a replay would be
        // the one thing S9 forbids.
        var existing = fiscalDocumentRepository.findByCompanyIdAndSourceTypeAndSourceIdAndAttemptKey(
                sale.getCompanyId(), SOURCE_TYPE_SALES_ORDER, salesOrderId, key);
        if (existing.isPresent()) {
            logger.info(
                    "Fiscal snapshot attempt replay: sale={}, attempt={}, document={}",
                    salesOrderId,
                    key,
                    existing.get().getId());
            return describe(existing.get(), key, false);
        }

        var company = requireCompany(sale.getCompanyId());
        var documentReceiver = requireReceiver(sale, receiver);
        requireIssuer(company);
        // The effective place of issue is resolved once, after the issuer profile is known and before the first
        // write: the domicile refusal below and the frozen column have to be the same value (ADR-0009 P4), and a
        // store row it reads leaves nothing behind when a later refusal aborts the attempt.
        var lugarExpedicion = effectivePlaceOfIssue(sale, company);
        requireGenericReceiverDomicile(sale, documentReceiver, lugarExpedicion);
        var lines = snapshotLines(sale);
        // Resolved after the replay, because a document that already exists states the catalogs as they stood, and
        // before the first write, because this is the one catalog read whose absence makes the document
        // unstampable rather than merely incomplete (S3).
        var formaPago = requirePaymentForm(sale);

        var document = writeDocument(sale, company, documentReceiver, key, statedActor, formaPago, lugarExpedicion);
        writeLines(document, lines);

        logger.info(
                "Fiscal draft written: sale={}, attempt={}, document={}, lines={}",
                salesOrderId,
                key,
                document.getId(),
                lines.size());

        return describe(document, key, true);
    }

    // ─── the refusals ─────────────────────────────────────────────────────────────────────────────────

    private static String requireAttemptKey(UUID salesOrderId, String attemptKey) {
        if (!StringUtils.hasText(attemptKey)) {
            throw new FiscalAttemptKeyRequiredException(salesOrderId);
        }
        return attemptKey.trim();
    }

    private static void requireCompleted(SalesOrder sale) {
        if (sale.getStatus() != SalesOrderState.COMPLETED) {
            throw new FiscalSaleNotCompletedException(sale.getId(), String.valueOf(sale.getStatus()));
        }
    }

    /**
     * Refuses a sale whose document would be issued with the deferred payment method ({@code S13}).
     *
     * <p><b>Why here, and why before the replay.</b> This is the one place a sale becomes a document, so a rule
     * stated here cannot be skipped by a caller of the stamp, of a replay or of a future endpoint — the reason
     * {@code L15}(d) rejected the stamper (its refusal would run after the draft existed, in a table that
     * refuses {@code DELETE}) and the endpoint (which would leave the rule to whoever remembers to call it). It
     * is stated beside {@link #requireCompleted} because both are facts about the <b>sale</b> and not about the
     * attempt: a replay answers a document that already exists, and a sale that cannot be invoiced at all
     * cannot be invoiced twice either.</p>
     *
     * <p><b>What the method is read from, and why not from the sale.</b> {@code V109} declares
     * {@code metodo_pago VARCHAR(3) NOT NULL DEFAULT 'PUE'} and no code sets it, so what the document would
     * state is the schema's own default — there is no column of a sale to read it from, because {@code V87}
     * dropped {@code sales_orders.payment_method_id} and the charge refuses anything but an exact payment
     * ({@code SalesOrderService}). {@link #metodoPagoOf} is the one place that fact is stated, so the day a sale
     * can declare a deferred method the resolver changes and the refusal is already in the path — instead of a
     * rule that has to be added at the same time as the capability.</p>
     */
    private static void requirePaidWhenItHappens(SalesOrder sale) {
        FiscalPaymentMethod.requirePaidWhenItHappens(sale.getId(), metodoPagoOf(sale));
    }

    /**
     * The method the document of this sale would be issued with.
     *
     * <p>It is {@code PUE} for every sale that can reach this method, and that is a measured fact rather than a
     * default chosen here: the column carries the schema's default ({@code V109}), nothing in this tree writes
     * it, and a charge that deferred the money is refused before a sale can reach {@code COMPLETED}. The sale is
     * a parameter and not a constant's replacement because it is the <b>subject</b> of the rule — the day a sale
     * states its own method, this body reads it and no caller changes.</p>
     */
    private static String metodoPagoOf(SalesOrder sale) {
        return FiscalPaymentMethod.PUE;
    }

    /**
     * The {@code c_FormaPago} code the document of this sale states, read from the method it was paid with.
     *
     * <p><b>Why this is not {@link #metodoPagoOf}'s sibling in shape.</b> {@code MetodoPago} is a constant because no
     * column of a sale states it ({@code V109:125}'s default is the whole answer). {@code FormaPago} is the opposite:
     * the authority requires it on an {@code Ingreso}, nothing defaults it, and the only fact that can supply it is
     * the method the money arrived by — so it is <b>read</b>, from the sale's non-voided charges and then from the
     * catalog row they name. {@code FiscalPaymentForm} holds the two decisions, and this method holds the two reads
     * so that every refusal lands before {@code writeDocument} writes a row.</p>
     *
     * <p><b>Why the form is read from the method and not stored on the sale.</b> {@code forma_pago} is the form the money took and
     * {@code payment_methods} is the catalog the operator edits; joining them here instead of at the ABM means the
     * large catalog has one reader of the code that actually stamps, which is the only reader that exists
     * ({@code S1}).</p>
     *
     * @throws FiscalPaymentFormNotStateableException when the sale has no non-voided payment, when its payments name
     *     more than one distinct method, or when the single method declares no code
     */
    private String requirePaymentForm(SalesOrder sale) {
        var methodIds = salePaymentRepository.findDistinctChargedMethodIds(sale.getCompanyId(), sale.getId());
        var methodId = FiscalPaymentForm.requireOneMethod(sale.getId(), methodIds);
        var method = paymentMethodRepository
                .findById(methodId)
                .orElseThrow(() -> new IllegalStateException("Sale " + sale.getId() + " was paid with method "
                        + methodId + " and the catalog row is not visible, so the document has no payment form to"
                        + " state. sale_payment.method_id is a foreign key, so this is not a missing row."));
        return FiscalPaymentForm.requireCode(
                sale.getId(), methodId, method.getPaymentMethodName(), method.getSatPaymentFormCode());
    }

    private Company requireCompany(UUID companyId) {
        // Guaranteed by the sale's own key, and still never guessed: a document with no issuer is not a document.
        return companyRepository
                .findById(companyId)
                .orElseThrow(() -> new IllegalStateException("Sale of company " + companyId
                        + " is visible and the company is not: the document cannot state an issuer."));
    }

    /**
     * The place of issue the document of this sale states ({@code LugarExpedicion}) — ADR-0009's rule, in one
     * place.
     *
     * <p><b>The store that sold declares it, or the company does.</b> When the sale's store declares a non-blank
     * {@code company_stores.fiscal_zip_code} ({@code V119}), that zip is the effective place of issue; when the
     * store declares none — or the sale names no store — it is {@code companies.fiscal_zip_code}, exactly as it
     * was before ADR-0009. The value is resolved here so the frozen column and the generic-receiver refusal below
     * cannot disagree (ADR-0009 P4), and it is resolved after {@link #requireIssuer} so a company that cannot
     * issue at all keeps its own refusal and never looks at a store.</p>
     *
     * <p><b>Not the store's address.</b> {@code company_stores.address_id} is a free-form shipping address and
     * is deliberately not read; the fiscal postal code is its own column, the way companies and customers keep it
     * (ADR-0009, rejected alternatives).</p>
     */
    private String effectivePlaceOfIssue(SalesOrder sale, Company company) {
        if (sale.getCompanyStoreId() == null) {
            return company.getFiscalZipCode();
        }
        return companyStoreRepository
                .findById(sale.getCompanyStoreId())
                .map(CompanyStore::getFiscalZipCode)
                .filter(StringUtils::hasText)
                .orElseGet(company::getFiscalZipCode);
    }

    /**
     * The receiver as the document states it, or the refusal that names what is missing.
     *
     * <p><b>A receiver the request states is always validated, never changes the sale's own, and must not
     * contradict it.</b> {@code L7} of {@code odd/tasks/sale-receiver-at-issue.md} is "Sólo aplica a ventas sin
     * cliente", and the three clauses are what that sentence means when it is applied instead of quoted:</p>
     *
     * <ul>
     *   <li><b>always validated</b> — {@link #requireReceiverShape} runs first, whatever the sale says, so a body
     *       that states both shapes, neither, or a partial inline form is a 400 whether the sale names a customer or
     *       not. The shape is a rule about the request, not about the sale it happens to arrive with;</li>
     *   <li><b>never changes it</b> — a sale that names a customer keeps stating that customer. The request's
     *       receiver is applied only on the branch where the sale names nobody, which is why
     *       {@code sales_orders.customer_id} is never written here either;</li>
     *   <li><b>must not contradict it</b> — when the sale names a customer <b>and</b> the request states one, the two
     *       have to be the same receiver ({@link #requireSameReceiver}). An echo of the sale's own receiver is
     *       accepted, because that is what the sale screen sends; a different one is refused instead of being
     *       silently outranked, because a stamp cannot be undone ({@code V108}) and a caller that asked for another
     *       receiver would never learn the document stated a different one.</li>
     * </ul>
     *
     * <p><b>The four refusals the sale path already had are kept whole.</b> A sale that names nobody, a customer of
     * another company, an incomplete profile and a complete profile with no RFC each keep their own sentence, and the
     * two profile refusals are the ones an inline receiver that matches a stored row also receives — one rule, one
     * list of facts, whether the customer arrived by {@code customer_id} or by RFC.</p>
     *
     * <p>{@link Customer#fiscalProfileComplete()} is the rule ({@code L8}(f) left it for exactly this call), and
     * the RFC is asked <b>in addition</b>: S2 keeps it optional in the profile and {@code V109} makes
     * {@code receptor_rfc} required on the document, so a complete profile without one is a customer a sale
     * cannot be invoiced for. The list of missing facts is only built when the predicate said no — the rule is
     * still the predicate's answer, and this method does not restate it.</p>
     */
    private Customer requireReceiver(SalesOrder sale, FiscalReceiverRequest stated) {
        if (stated != null) {
            requireReceiverShape(sale, stated);
        }

        var customerId = sale.getCustomerId();
        if (customerId == null) {
            if (stated == null) {
                throw new FiscalReceiverProfileIncompleteException(
                        sale.getId(), "the sale names no customer (sales_orders.customer_id is null)");
            }
            // The only branch where the request's receiver becomes the document's: a sale that names nobody.
            return statedReceiver(sale, stated);
        }

        var receiver = requireCompleteReceiver(sale, customerOf(sale, customerId));
        if (stated != null) {
            requireSameReceiver(sale, receiver, stated);
        }
        return receiver;
    }

    /**
     * The shape rule the request's own body has to obey, whatever the sale says.
     *
     * <p><b>Why it runs before the sale's customer is read.</b> It is a rule about the <b>request</b>: a body that
     * states both forms cannot be applied even when the sale happens to name a customer, and a body that states a
     * partial inline form is a half profile the caller has to correct. Leaving it to bean validation, which is where
     * it would end up if this method only ran on the counter-sale branch, is also the wrong layer for the same reason
     * this tree states its other shape rules here: every caller of the writer gets the rule, not only bodies that
     * went through the binding layer.</p>
     */
    private static void requireReceiverShape(SalesOrder sale, FiscalReceiverRequest stated) {
        if (stated.statesCustomer() && stated.statesAnyInlineFact()) {
            throw FiscalReceiverShapeInvalidException.ofBothShapes(sale.getId());
        }
        if (stated.statesCustomer() || stated.statesInlineFacts()) {
            return;
        }
        var missing = stated.missingInlineFacts();
        // Nothing inline stated at all is not a partial form: the request stated neither shape, and the sentence
        // an operator needs is the one that says so.
        throw missing.size() == FiscalReceiverRequest.INLINE_FACTS.size()
                ? FiscalReceiverShapeInvalidException.ofNoShape(sale.getId())
                : FiscalReceiverShapeInvalidException.ofMissingFacts(sale.getId(), missing);
    }

    /** The customer a documented id names, or the refusal that says it is not a customer of this company. */
    private Customer customerOf(SalesOrder sale, UUID customerId) {
        return customerRepository
                .findByCompanyIdAndId(sale.getCompanyId(), customerId)
                .orElseThrow(() -> new FiscalReceiverProfileIncompleteException(
                        sale.getId(),
                        "customer " + customerId + " is not a customer of company " + sale.getCompanyId()));
    }

    /**
     * Refuses a receiver the request states that is not the receiver the sale already names.
     *
     * <p><b>Why an echo is accepted and a contradiction is not.</b> The same receiver stated twice is one fact and
     * the sale's own copy is what the document states, so a caller that sends back what it read from the sale keeps
     * working — that is the request the sale screen makes. Two different receivers are not a precedence question the
     * server can answer: the document states one of them, the authority witnesses it, and a stamp cannot be undone
     * ({@code V108}), so adopting either side silently writes a fiscal fact nobody decided.</p>
     *
     * <p><b>Why the inline form compares RFCs case-insensitively and the {@code customerId} shape compares ids.</b>
     * An id is an identity: only that row is the customer the sale names. The inline form carries no id, so the
     * identity it can be held to is the taxpayer's — an RFC, whose case is a spelling — and the four facts a
     * document states. The comparison of those four is {@link #differingFacts}, the same one the counter-sale path
     * uses against a stored row, so "is this the same receiver?" has one answer in both places.</p>
     */
    private static void requireSameReceiver(SalesOrder sale, Customer receiver, FiscalReceiverRequest stated) {
        if (stated.statesCustomer()) {
            if (!receiver.getId().equals(stated.customerId())) {
                throw FiscalReceiverContradictionException.ofAnotherCustomer(
                        sale.getId(), receiver.getId(), receiver.getRfc(), stated.customerId());
            }
            return;
        }

        var statedRfc = normalizedRfc(stated.rfc());
        var differing = differingFacts(receiver, stated);
        if (!receiver.getRfc().equalsIgnoreCase(statedRfc) || !differing.isEmpty()) {
            throw FiscalReceiverContradictionException.ofInlineFacts(
                    sale.getId(), receiver.getId(), receiver.getRfc(), statedRfc, differing);
        }
    }

    /**
     * The receiver an issue request states for a sale that names none, resolved to the customer the document will
     * state.
     *
     * <p>Reached only after {@link #requireReceiverShape} accepted the body, so this method resolves a shape that is
     * already known to be one of the two and complete.</p>
     */
    private Customer statedReceiver(SalesOrder sale, FiscalReceiverRequest stated) {
        if (stated.statesCustomer()) {
            return requireCompleteReceiver(sale, customerOf(sale, stated.customerId()));
        }
        return inlineReceiver(sale, stated);
    }

    /**
     * The customer an inline receiver resolves to: the row this company already stores under that RFC, or the row
     * created for the sale that comes next.
     *
     * <p><b>Why the lookup is by {@code (company, RFC)}.</b> An RFC identifies a taxpayer, so two rows with one RFC
     * are one receiver stated twice. Reusing the stored row is what makes the second ticket of the same walk-in
     * customer cost nothing, and it is also the only way this tree avoids duplicating an operator's customer the day
     * they typed the same receiver into the form. The lookup is <b>scoped</b> by company and never unscoped, like
     * every other read of this repository: a foreign company's customer is not a receiver this sale can state.</p>
     *
     * <p><b>Why the profile is asked before the divergence.</b> A stored row that cannot be a receiver at all is
     * refused for <b>that</b> reason, naming the facts it is missing — the same sentence the {@code customer_id} path
     * gives, because it is the same question. Comparing facts with a row that is not a receiver would pick one of
     * two refusals arbitrarily.</p>
     *
     * <p><b>Why the disagreement is refused instead of preferred.</b> See
     * {@link FiscalReceiverDivergenceException}: the two statements are about one receiver and this code cannot tell
     * which one is newer, so a stamped document must not silently adopt either.</p>
     *
     * <p><b>What creating the row means, and what it does not.</b> The row is for the <b>next</b> sale:
     * {@code sales_orders.customer_id} is never written here, because a {@code COMPLETED} sale is terminal
     * ({@code SalesOrderService.java:343}) and the document already carries the snapshot ({@code V109}). The write
     * joins this transaction, so a refusal later in the same attempt leaves no half-created customer either.</p>
     */
    private Customer inlineReceiver(SalesOrder sale, FiscalReceiverRequest stated) {
        // An RFC identifies a taxpayer, and `customers.rfc` is stored as typed by the customer endpoint, so the same
        // taxpayer typed in another case would resolve to no row and be created a second time — the duplicate this
        // lookup exists to prevent. This path therefore normalises the stated RFC to upper case for BOTH the lookup
        // and the row it creates, and asks the repository case-insensitively, so a row an operator typed in lower
        // case is found as well. The customer endpoint keeps storing as typed: there the operator owns the spelling
        // of a row they typed, and rewriting it would be a correction nobody asked for.
        var rfc = normalizedRfc(stated.rfc());
        var stored =
                customerRepository.findByCompanyIdAndRfcIgnoringCaseOrderByCreatedAtAscIdAsc(sale.getCompanyId(), rfc);
        if (stored.isEmpty()) {
            logger.info("Fiscal inline receiver created: company={}, rfc={}", sale.getCompanyId(), rfc);
            return customerService.createInlineReceiver(
                    sale.getCompanyId(),
                    rfc,
                    stated.legalName(),
                    stated.regimenFiscal(),
                    stated.fiscalZipCode(),
                    stated.defaultUsoCfdi());
        }

        var receiver = requireCompleteReceiver(sale, stored.get(0));
        requireSameFacts(sale, receiver, stated);
        return receiver;
    }

    /**
     * Refuses an inline receiver whose facts disagree with the stored customer's, naming each fact that does.
     *
     * <p>The four compared are the ones the inline form states besides the RFC — the RFC is the key both sides
     * already agree on, or the lookup would not have found the row. {@code Objects.equals} and not a trimmed
     * comparison: a stored value and a stated value that differ by a space are two different fiscal names, and
     * normalizing one side here would hide exactly the typo the refusal exists to surface.</p>
     */
    private static void requireSameFacts(SalesOrder sale, Customer stored, FiscalReceiverRequest stated) {
        var differing = differingFacts(stored, stated);
        if (!differing.isEmpty()) {
            throw new FiscalReceiverDivergenceException(sale.getId(), stored.getId(), stored.getRfc(), differing);
        }
    }

    /**
     * The four inline facts that disagree with a customer's, in the order {@code FiscalReceiverRequest} declares
     * them.
     *
     * <p><b>One comparison and not two.</b> The counter-sale path compares the request's facts with the row its RFC
     * found, and the path where the sale already names a customer compares them with that customer. It is the same
     * question about the same four facts, so it is one function: a second implementation would be free to compare
     * three of them, or to normalize a side the other one does not.</p>
     */
    private static List<String> differingFacts(Customer stored, FiscalReceiverRequest stated) {
        List<String> differing = new ArrayList<>();
        if (!Objects.equals(stored.getLegalName(), stated.legalName())) {
            differing.add("legalName");
        }
        if (!Objects.equals(stored.getRegimenFiscal(), stated.regimenFiscal())) {
            differing.add("regimenFiscal");
        }
        if (!Objects.equals(stored.getFiscalZipCode(), stated.fiscalZipCode())) {
            differing.add("fiscalZipCode");
        }
        if (!Objects.equals(stored.getDefaultUsoCfdi(), stated.defaultUsoCfdi())) {
            differing.add("defaultUsoCfdi");
        }
        return differing;
    }

    /**
     * An RFC as this path compares and stores it: one taxpayer has one spelling, so case is normalized away and
     * never treated as a second receiver.
     */
    private static String normalizedRfc(String rfc) {
        return rfc.trim().toUpperCase(Locale.ROOT);
    }

    /**
     * Whether an RFC is one of the two generic receivers — "público en general" or a foreign resident
     * ({@code D1} of {@code odd/tasks/generic-receiver-domicile.md}, issue {@code #1112}).
     *
     * <p><b>Why it is public.</b> The pair has exactly one owner, {@link #GENERIC_RECEIVER_RFCS}, and
     * {@code FiscalReceiverDomicileSingleSourceTest} refuses either literal in any other production source: a
     * second copy is free to name one RFC and forget the other, which would let a rule and the authority disagree
     * about the same receiver. Exposing the <b>predicate</b> — and never the pair — is what lets the CFDI renderer
     * ask the same question when it decides whether a document states {@code cfdi:InformacionGlobal}
     * (issue {@code #1113}) without repeating a literal.</p>
     *
     * <p>Case-insensitive, because an RFC's case is a spelling, and null-safe, because a receiver with no RFC is
     * simply not generic: this answers the question and never throws.</p>
     */
    public static boolean isGenericReceiverRfc(String rfc) {
        return rfc != null && GENERIC_RECEIVER_RFCS.contains(normalizedRfc(rfc));
    }

    /**
     * The two issue-time checks no receiver passes without: a complete fiscal profile, and an RFC the document can
     * state.
     *
     * <p>Shared by both paths on purpose — the sale's own customer and the one an inline receiver resolves to — so
     * "the profile is complete and has an RFC" is one rule with one list of missing facts, whoever the customer
     * arrived as.</p>
     */
    private static Customer requireCompleteReceiver(SalesOrder sale, Customer customer) {
        if (!customer.fiscalProfileComplete()) {
            throw FiscalReceiverProfileIncompleteException.ofMissingFacts(sale.getId(), missingProfileFacts(customer));
        }
        if (!StringUtils.hasText(customer.getRfc())) {
            throw FiscalReceiverProfileIncompleteException.ofMissingFacts(sale.getId(), List.of("rfc"));
        }
        return customer;
    }

    /**
     * Which of the profile's four facts is absent, for the message of a refusal the predicate already decided.
     *
     * <p>It names facts and never re-decides: the rule — all four together or none — is
     * {@code Customer#fiscalProfileComplete()}'s, and this list is only ever built once that answer is "no", so
     * the two cannot disagree about whether a customer is complete. What it adds is the one thing the predicate
     * cannot say: <b>which</b> fact an operator has to fill in.</p>
     */
    private static List<String> missingProfileFacts(Customer customer) {
        List<String> missing = new ArrayList<>();
        if (!StringUtils.hasText(customer.getLegalName())) {
            missing.add("legal_name");
        }
        if (!StringUtils.hasText(customer.getRegimenFiscal())) {
            missing.add("regimen_fiscal");
        }
        if (!StringUtils.hasText(customer.getFiscalZipCode())) {
            missing.add("fiscal_zip_code");
        }
        if (!StringUtils.hasText(customer.getDefaultUsoCfdi())) {
            missing.add("default_uso_cfdi");
        }
        return missing;
    }

    /**
     * The issuer's three required facts, or the refusal that names the ones missing.
     *
     * <p>Regime and place of issue are S1's, nullable on the company because they are "required to issue and
     * neither required to sell" ({@code L6}(a)). The legal name joins them because a document states
     * {@code emisor_name} and {@code companies.razon_social} is a nullable column: a company without a legal name
     * is a company that cannot issue, and falling back to the trade name would put a guess on a document the
     * authority witnesses.</p>
     */
    private static void requireIssuer(Company company) {
        List<String> missing = new ArrayList<>();
        if (!StringUtils.hasText(company.getRegimenFiscal())) {
            missing.add("regimen_fiscal");
        }
        if (!StringUtils.hasText(company.getFiscalZipCode())) {
            missing.add("fiscal_zip_code");
        }
        if (!StringUtils.hasText(company.getRazonSocial())) {
            missing.add("razon_social");
        }
        if (!missing.isEmpty()) {
            throw new FiscalIssuerProfileIncompleteException(company.getId(), missing);
        }
    }

    /**
     * Refuses a generic receiver whose fiscal postal code differs from the <b>effective place of issue</b>
     * ({@code S1} and {@code D3} of {@code odd/tasks/generic-receiver-domicile.md}, issue {@code #1112};
     * ADR-0009 P4).
     *
     * <p><b>Why the effective place of issue and not the company's zip.</b> The authority's {@code CFDI40149}
     * requires {@code DomicilioFiscalReceptor} to equal {@code LugarExpedicion}, and since ADR-0009 the document's
     * {@code LugarExpedicion} is the sale store's zip when the store declares one. Comparing against
     * {@code companies.fiscal_zip_code} would let the two rules contradict — accepting a receiver the authority
     * refuses, or refusing one it accepts — so the comparison is handed the same value that is frozen into the
     * row.</p>
     *
     * <p><b>Why only the two generic RFCs.</b> The authority's {@code CFDI40149} requires
     * {@code DomicilioFiscalReceptor} to equal {@code LugarExpedicion} when the receiver is "público en general"
     * or a foreign resident, and a non-generic receiver keeps its own domicile ({@code S3}). The pair lives in
     * {@link #GENERIC_RECEIVER_RFCS} and the comparison is case-insensitive because an RFC's case is a spelling.</p>
     *
     * <p><b>Why here.</b> Both the receiver and the company are resolved, the issuer profile is complete (so the
     * place of issue is a value and not an omission), and no line or document has been written yet — a refused
     * attempt leaves nothing behind and never reaches the provider.</p>
     */
    private static void requireGenericReceiverDomicile(SalesOrder sale, Customer receiver, String lugarExpedicion) {
        if (!isGenericReceiverRfc(receiver.getRfc())) {
            return;
        }
        if (!Objects.equals(receiver.getFiscalZipCode(), lugarExpedicion)) {
            throw new FiscalReceiverDomicileMismatchException(
                    sale.getId(), receiver.getRfc(), receiver.getFiscalZipCode(), lugarExpedicion);
        }
    }

    // ─── the snapshot ─────────────────────────────────────────────────────────────────────────────────

    /**
     * One concept per <b>enabled</b> sale line, in the order the sale wrote them.
     *
     * <p>The order is {@code created_at} and then {@code id}, because the sale stores no ordinal and a document
     * whose line order depended on the planner's would be a document that reprints differently. The whole list
     * is built — and therefore every refusal is raised — before the first write.</p>
     */
    private List<FrozenLine> snapshotLines(SalesOrder sale) {
        return salesOrderItemRepository.findBySalesOrderIdAndEnabledTrue(sale.getId()).stream()
                .sorted(Comparator.comparing(
                                SalesOrderItem::getCreatedAt, Comparator.nullsFirst(Comparator.naturalOrder()))
                        .thenComparing(SalesOrderItem::getId))
                .map(this::freeze)
                .toList();
    }

    private FrozenLine freeze(SalesOrderItem item) {
        var variant = productVariantRepository
                .findById(item.getProductVariantId())
                .orElseThrow(() -> new IllegalStateException("Sale line " + item.getId() + " names variant "
                        + item.getProductVariantId() + ", which no longer exists: the concept's keys cannot be "
                        + "stated."));
        var product = productRepository
                .findByIdAndCompanyId(variant.getProductId(), variant.getCompanyId())
                .orElseThrow(() -> new IllegalStateException("Variant " + variant.getId() + " names product "
                        + variant.getProductId() + " of company " + variant.getCompanyId()
                        + ", which does not exist: the concept's key cannot be stated."));
        var unit = measureUnitRepository
                .findById(variant.getMeasureUnitId())
                .orElseThrow(() -> new IllegalStateException("Variant " + variant.getId() + " names measure unit "
                        + variant.getMeasureUnitId() + ", which no longer exists: the concept's key cannot be "
                        + "stated."));

        var productKey = requireKey(item.getId(), PRODUCT_KEY_COLUMN, product.getId(), product.getSatCode());
        var unitKey = requireKey(item.getId(), UNIT_KEY_COLUMN, unit.getId(), unit.getSatCode());
        var tax = freezeTax(item);

        return new FrozenLine(
                item.getId(),
                productKey,
                unitKey,
                describe(item, product, variant),
                item.getQuantity(),
                item.getListPrice(),
                item.getDiscountApplied(),
                item.getSubtotal(),
                item.getTaxCode(),
                tax,
                item.getTaxAmount());
    }

    private static String requireKey(UUID saleLine, String column, UUID holder, String key) {
        if (!StringUtils.hasText(key)) {
            throw new FiscalLineKeyMissingException(saleLine, column, holder);
        }
        return key;
    }

    /**
     * What the concept states of the tax: its object, its factor and its rate.
     *
     * <p>Three rules, all of them {@code L12}'s:</p>
     *
     * <ul>
     *   <li>{@code tax_object} is {@code 01} when the code is {@code NA} and {@code 02} otherwise (L12(e)); no
     *       code writes {@code 04}, which exists only in a secondary mirror.</li>
     *   <li>{@code tipo_factor} is the tax vocabulary's own mapping ({@code V103}); an {@code Exento} line states
     *       a factor and <b>no rate</b>, because a zero would be a rate and that is a different statement
     *       (L12(f)), and a not-subject line states <b>no factor either</b> ({@code V110}): the authority gives
     *       a concept with {@code ObjetoImp = 01} no {@code TipoFactor}, and borrowing {@code Exento} would
     *       say «subject and exempt» about an item that is neither.</li>
     *   <li>a code with no mapping is refused by name instead of guessed — that is the whole point of
     *       {@code V103}'s two nullable columns (S3, decision 11). {@code NA} is not such a code: it maps to no
     *       coordinates because "not subject" is the absence of a tax node.</li>
     * </ul>
     */
    private FrozenTax freezeTax(SalesOrderItem item) {
        var code = item.getTaxCode();
        var taxCode = taxCodeRepository
                .findById(code)
                .orElseThrow(() -> FiscalTaxMappingMissingException.ofUnknownCode(item.getId(), code));

        if (NOT_SUBJECT_TAX_CODE.equals(code)) {
            // Not subject to the tax is the absence of a tax node, and therefore the absence of a factor
            // (V110): `ObjetoImp = 01` states no `TipoFactor` in the authority's schema, and a frozen row that
            // borrowed `Exento` would say *subject and exempt* about an item that is neither.
            return new FrozenTax(TAX_OBJECT_NOT_SUBJECT, null, null);
        }

        List<String> missing = new ArrayList<>();
        if (!StringUtils.hasText(taxCode.getSatImpuesto())) {
            missing.add("sat_impuesto");
        }
        if (!StringUtils.hasText(taxCode.getSatTipoFactor())) {
            missing.add("sat_tipo_factor");
        }
        if (!missing.isEmpty()) {
            throw FiscalTaxMappingMissingException.ofMissingColumns(item.getId(), code, missing);
        }

        var factor = taxCode.getSatTipoFactor();
        if (FACTOR_QUOTA.equals(factor) || (!FACTOR_RATE.equals(factor) && !FACTOR_EXEMPT.equals(factor))) {
            throw new FiscalTaxFactorUnsupportedException(item.getId(), code, factor);
        }

        var rate = FACTOR_RATE.equals(factor) ? item.getTaxRate() : null;
        return new FrozenTax(TAX_OBJECT_SUBJECT, factor, rate);
    }

    /**
     * What the concept states the customer bought.
     *
     * <p>The sale line's two name snapshots are the answer when they exist, and they are the answer this document
     * prefers: a rename in the catalog must not restate an issued document. Since {@code T4} of
     * {@code odd/tasks/sales-line-item-name.md} the line writers state them, so a line written by
     * {@code SalesOrderService} carries both — <b>the short name is not used here on purpose</b>: the fiscal
     * description names the article, and a curated label is a display convenience a stamped document must not
     * degrade to. The catalogs stay as the fallback, because a row {@code V81} backfilled before the writers
     * existed, or one written by anything other than that service, still carries no snapshot, and a description
     * composed only from the snapshots would be empty for it. They are read here, once, by the only code allowed
     * to read them.</p>
     */
    private static String describe(SalesOrderItem item, Product product, ProductVariant variant) {
        var productName =
                StringUtils.hasText(item.getProductNameSnapshot()) ? item.getProductNameSnapshot() : product.getName();
        var variantName = StringUtils.hasText(item.getVariantNameSnapshot())
                ? item.getVariantNameSnapshot()
                : variant.getVariantName();
        return StringUtils.hasText(variantName) ? productName + " " + variantName : productName;
    }

    // ─── the write ────────────────────────────────────────────────────────────────────────────────────

    /**
     * The document header, with the money derived from the sale's parts.
     *
     * <p>{@code tax_withheld} is zero and not a decision: withholding is {@code T9}'s and the column exists so a
     * later slice can state it. The total is the parts' sum because the document has no rounding term
     * ({@code L9}(g)) — see the class javadoc.</p>
     */
    private FiscalDocument writeDocument(
            SalesOrder sale,
            Company company,
            Customer customer,
            String attemptKey,
            String statedActor,
            String formaPago,
            String lugarExpedicion) {
        var subtotal = sale.getSubtotal();
        var discount = sale.getDiscountTotal();
        var taxTransferred = sale.getTaxTotal();
        var taxWithheld = BigDecimal.ZERO;
        var total = subtotal.subtract(discount).add(taxTransferred).subtract(taxWithheld);

        var document = new FiscalDocument();
        document.setCompanyId(sale.getCompanyId());
        document.setSourceType(SOURCE_TYPE_SALES_ORDER);
        document.setSourceId(sale.getId());
        document.setStatus(FiscalDocument.STATUS_DRAFT);
        document.setAttemptKey(attemptKey);
        document.setIssuedBy(actorOf(statedActor));
        document.setReceptorRfc(customer.getRfc());
        document.setReceptorName(customer.getLegalName());
        document.setReceptorRegimen(customer.getRegimenFiscal());
        document.setReceptorZipCode(customer.getFiscalZipCode());
        document.setReceptorUsoCfdi(customer.getDefaultUsoCfdi());
        document.setEmisorRfc(company.getRfc());
        document.setEmisorName(company.getRazonSocial());
        document.setEmisorRegimen(company.getRegimenFiscal());
        document.setLugarExpedicion(lugarExpedicion);
        document.setCurrency(currencyOf(sale));
        // The one fact of the snapshot that Java writes instead of the schema: `V109` gives `forma_pago` no default,
        // because a default would be a code invented for a method nobody declared (`V117`).
        document.setFormaPago(formaPago);
        document.setSubtotal(subtotal);
        document.setDiscountTotal(discount);
        document.setTaxTransferred(taxTransferred);
        document.setTaxWithheld(taxWithheld);
        document.setTotalAmount(total);

        try {
            // The flush is what makes the id available to the lines below and what makes a lost race visible
            // here, where it can be named, instead of at the end of the transaction.
            return fiscalDocumentRepository.saveAndFlush(document);
        } catch (DataIntegrityViolationException refused) {
            if (mentionsAttemptKey(refused)) {
                throw new FiscalAttemptConflictException(sale.getId(), attemptKey);
            }
            throw refused;
        }
    }

    private void writeLines(FiscalDocument document, List<FrozenLine> frozen) {
        List<FiscalDocumentLine> lines = new ArrayList<>(frozen.size());
        for (var concept : frozen) {
            var line = new FiscalDocumentLine();
            line.setCompanyId(document.getCompanyId());
            line.setFiscalDocumentId(document.getId());
            line.setSalesOrderItemId(concept.salesOrderItemId());
            line.setClaveProdServ(concept.claveProdServ());
            line.setClaveUnidad(concept.claveUnidad());
            line.setDescription(concept.description());
            line.setQuantity(concept.quantity());
            line.setUnitValue(concept.unitValue());
            line.setDiscount(concept.discount());
            line.setBase(concept.base());
            line.setTaxCode(concept.taxCode());
            line.setTaxObject(concept.tax().taxObject());
            line.setTipoFactor(concept.tax().tipoFactor());
            line.setTasaOCuota(concept.tax().tasaOCuota());
            line.setTaxAmount(concept.taxAmount());
            lines.add(line);
        }
        fiscalDocumentLineRepository.saveAll(lines);
    }

    private FiscalDocumentDraft describe(FiscalDocument document, String attemptKey, boolean written) {
        var lineCount = fiscalDocumentLineRepository.countByFiscalDocumentId(document.getId());
        return new FiscalDocumentDraft(
                document.getId(),
                document.getCompanyId(),
                document.getSourceId(),
                attemptKey,
                document.getStatus(),
                Math.toIntExact(lineCount),
                written);
    }

    /**
     * The currency the document states: the sale's own.
     *
     * <p><b>Why a read and not a getter.</b> No entity maps {@code sales_orders.currency} — its one writer is
     * {@code V80}'s trigger, and mapping it would make it a field something could set — so the fiscal module
     * reads it through the query the sale's own repository already states for the same column. The document
     * freezes the sale's code and never re-derives it from the company: a document must not restate its own
     * money the day the company changes currency ({@code V109}).</p>
     */
    private String currencyOf(SalesOrder sale) {
        return salesOrderRepository
                .findCurrencyCode(sale.getId())
                .orElseThrow(() -> new IllegalStateException("Sale " + sale.getId()
                        + " was loaded and its currency cannot be read, so the document has no currency to state."));
    }

    /**
     * The actor the document attributes its issue to.
     *
     * <p>{@code issued_by} is {@code NOT NULL} and is not a fiscal fact, which is why it is the request's and not
     * the company's. A caller with no identity is refused here instead of writing a placeholder — the same
     * answer {@code StatusTransitionRecorder} gives for the same column shape, and for the same reason: an
     * actor nobody can stand behind is not an actor.</p>
     *
     * <p><b>Why it is shared with {@code FiscalDocumentCancellationService}.</b> A cancellation row states
     * {@code issued_by} for the same column and the same reason — cancelling is an act by a person and not a fact
     * about the company — so the rule lives in one place. Two copies would be two answers to "who asked for this"
     * the day one of them starts reading a different claim.</p>
     */
    static String requireActor(CurrentUserContext currentUserContext) {
        if (StringUtils.hasText(currentUserContext.getUserId())) {
            return currentUserContext.getUserId();
        }
        if (StringUtils.hasText(currentUserContext.getUsername())) {
            return currentUserContext.getUsername();
        }
        throw new IllegalStateException("A fiscal document states who issued it, and this request carries neither "
                + "a `sub` nor a `preferred_username` claim.");
    }

    /**
     * Who issued the document: the actor the calling entry stated, or the request's own claims.
     *
     * <p>The override is checked first and never merged with the claims: an entry that states an actor states it
     * <b>instead of</b> reading one, because the request it serves has none. A blank stated actor is treated as no
     * statement — an empty string is not an actor, the same way {@code FiscalReceiverRequest} treats a blank fact.
     * </p>
     */
    private String actorOf(String statedActor) {
        return StringUtils.hasText(statedActor) ? statedActor : requireActor(currentUserContext);
    }

    /** Whether a refusal is the attempt key's, read from the driver's message and never assumed. */
    private static boolean mentionsAttemptKey(DataIntegrityViolationException refused) {
        return refused.getMessage() != null && refused.getMessage().contains("uq_fiscal_document_attempt");
    }

    /** One concept as it was frozen, before the row exists: the shape that keeps the write one pass. */
    private record FrozenLine(
            UUID salesOrderItemId,
            String claveProdServ,
            String claveUnidad,
            String description,
            BigDecimal quantity,
            BigDecimal unitValue,
            BigDecimal discount,
            BigDecimal base,
            String taxCode,
            FrozenTax tax,
            BigDecimal taxAmount) {

        private FrozenLine {
            Objects.requireNonNull(salesOrderItemId, "a concept states the sale line it comes from");
        }
    }

    /** The three facts of a concept's tax, as the authority's vocabulary states them. */
    private record FrozenTax(String taxObject, String tipoFactor, BigDecimal tasaOCuota) {}
}
