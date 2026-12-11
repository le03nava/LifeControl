package com.lifecontrol.api.customer.service;

import com.lifecontrol.api.common.tenant.TenantScope;
import com.lifecontrol.api.customer.dto.CustomerRequest;
import com.lifecontrol.api.customer.dto.CustomerResponse;
import com.lifecontrol.api.customer.exception.CustomerNotFoundException;
import com.lifecontrol.api.customer.exception.InvalidReceiverRegimenFiscalException;
import com.lifecontrol.api.customer.exception.InvalidReceiverUsoCfdiException;
import com.lifecontrol.api.customer.model.Customer;
import com.lifecontrol.api.customer.repository.CustomerRepository;
import com.lifecontrol.api.fiscal.model.PersonaFiscal;
import com.lifecontrol.api.fiscal.model.RegimenFiscal;
import com.lifecontrol.api.fiscal.model.UsoCfdi;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

/**
 * The customer endpoints, scoped to the caller's company (S4).
 *
 * <p><b>Where the company comes from, and why.</b> {@code /api/customers} names no company in its path, so
 * {@code TenantScopeFilter} states the operation's tenant from the caller's single {@code company_id} claim
 * — the same rule every company-less path that reads a tenant table follows
 * ({@code TenantScopeFilter.java:139}), and the reason a caller claiming several companies is refused before
 * a controller runs instead of reading a union. {@link TenantScope#current()} is therefore the operation's
 * tenant, already verified against the claims; reading the claim again here would be a second
 * implementation of the same decision.</p>
 *
 * <p><b>The three answers a tenantless operation gets.</b> A caller whose token claims no company has no
 * tenant to read under, so the list is empty, an id is a 404, and a create is a 403 — because a customer
 * with no company is a row the schema refuses, and turning that into a 500 would report a server fault for
 * a token that simply names no tenant.</p>
 *
 * <p><b>The fiscal profile's two halves.</b> The receiver's profile (S2 of
 * {@code odd/tasks/cfdi-fiscal-document.md}, decision L8 of the same record) is written here: the create path
 * copies all seven facts and the update path copies <b>only the ones the request states</b>, so a PUT that edits
 * a phone number cannot silently make a customer unable to be invoiced. The all-or-nothing rule — the four facts
 * a stamp consumes are stated together or not at all — is refused at the boundary by
 * {@code CustomerRequest}'s {@code @FiscalProfileComplete}, and the issue-time question is
 * {@link Customer#fiscalProfileComplete()}, which the document slice calls. Two vocabularies are resolved here
 * against the enums in {@code com.lifecontrol.api.fiscal.model}, because a {@code @Pattern} over their codes
 * would be a second copy of each catalog, free to drift.</p>
 */
@Service
public class CustomerService {

    private static final Logger logger = LoggerFactory.getLogger(CustomerService.class);

    /**
     * The sales channel an issue-time receiver is stored with.
     *
     * <p><b>This is a stated limit and not a business rule.</b> {@code TODOS} is the <b>only</b>
     * {@code sales_channel} value this tree seeds — {@code V3__seed_reference_data.sql:404}, the "Cliente General"
     * row {@code V105} later deleted — and <b>no code validates that vocabulary</b>: the column is a free
     * {@code VARCHAR(50)}, the endpoint takes whatever a caller states, and there is no catalog table behind it. A
     * receiver created from an inline fiscal fact set therefore has no channel an operator chose, and copying a
     * plausible-looking one from somewhere else would assert a segmentation nobody made. The day a vocabulary exists,
     * that migration is what this constant reads instead.</p>
     */
    private static final String GENERAL_SALES_CHANNEL = "TODOS";

    private final CustomerRepository customerRepository;

    public CustomerService(CustomerRepository customerRepository) {
        this.customerRepository = customerRepository;
    }

    @Transactional(readOnly = true)
    public Page<CustomerResponse> getAllCustomers(Pageable pageable, String search) {
        var companyId = currentCompanyId();

        if (companyId.isEmpty()) {
            // No tenant stated: the policy would answer no row, and saying so here is the same answer without
            // a query whose result depends on which pooled connection served it.
            return Page.empty(pageable);
        }

        var customers = StringUtils.hasText(search)
                ? customerRepository.findByCompanyIdAndSearchTerm(companyId.get(), search.trim(), pageable)
                : customerRepository.findByCompanyIdAndEnabledTrueOrderByCreatedAtDesc(companyId.get(), pageable);

        return customers.map(this::toResponse);
    }

    @Transactional(readOnly = true)
    public CustomerResponse getCustomerById(UUID id) {
        return toResponse(findScoped(id));
    }

    @Transactional
    public CustomerResponse createCustomer(CustomerRequest request) {
        var companyId = requireCompanyId();

        logger.info("Creating customer: name={}, salesChannel={}", request.name(), request.salesChannel());

        // The two fiscal vocabularies are resolved before the row is built, and so is the pair they form: an unknown
        // code and a regime that does not apply to the person type the rfc declares are both 400s that name the
        // field, and neither may reach the row (S3).
        var regimenFiscal = resolveRegimenFiscal(request.regimenFiscal());
        requireRegimeAppliesTo(request.rfc(), regimenFiscal);

        var customer = Customer.builder()
                // Stamped from the operation's scope and never from the request: a body that could name its
                // own company would let one caller write a row into another tenant.
                .companyId(companyId)
                .name(request.name())
                .email(request.email())
                .phone(request.phone())
                .rfc(request.rfc())
                .salesChannel(request.salesChannel())
                .enabled(request.enabled())
                // The profile is copied whole on a create: the boundary already refused every partial shape, so
                // what arrives here is either all four facts or none of them plus at most the optional half.
                .legalName(request.legalName())
                .regimenFiscal(regimenFiscal)
                .fiscalStreet(request.fiscalStreet())
                .fiscalZipCode(request.fiscalZipCode())
                .fiscalState(request.fiscalState())
                .fiscalCountryId(request.fiscalCountryId())
                .defaultUsoCfdi(resolveDefaultUsoCfdi(request.defaultUsoCfdi()))
                .build();

        var saved = saveNewCustomer(customer);
        logger.info("Customer created: id={}, name={}", saved.getId(), saved.getName());

        return toResponse(saved);
    }

    /**
     * Persists a <b>new</b> customer and answers the row itself, which is what a caller that is not the customer
     * endpoint needs.
     *
     * <p><b>Why this is a method and not a copy.</b> A customer is written from two entrances now: the endpoint
     * ({@link #createCustomer(CustomerRequest)}) and the fiscal issue, where an inline receiver becomes the row the
     * <b>next</b> sale reuses — the half a {@code COMPLETED} sale cannot state, because its {@code customer_id} is
     * already terminal ({@code odd/tasks/sale-receiver-at-issue.md}, {@code L7}). Both write the same table with the
     * same shape, so they share the one write; a second {@code save} would be a second place that could start
     * normalizing, logging or validating differently.</p>
     *
     * <p>It answers the entity and not a response, because the fiscal writer needs the row it just wrote in order to
     * state its five facts on the document.</p>
     *
     * @param customer a customer already built, with the company stated by its caller
     * @return the persisted row, with its generated id and audit columns
     */
    @Transactional
    public Customer saveNewCustomer(Customer customer) {
        return customerRepository.save(customer);
    }

    /**
     * The customer an issue request states <b>inline</b>, created so the next sale can name it.
     *
     * <p><b>Why the fiscal writer creates a customer at all.</b> {@code L7} of
     * {@code odd/tasks/sale-receiver-at-issue.md} is exactly this: "Se crea el cliente también". The document carries
     * its own snapshot ({@code V109}), so the row is not needed for <b>this</b> invoice — it is needed for the next
     * one, because a {@code COMPLETED} sale is terminal and its {@code customer_id} can never be written
     * ({@code SalesOrderService.java:343}). Without the row the operator would retype the same five facts for every
     * ticket of the same walk-in customer.</p>
     *
     * <p><b>What is copied and what is not.</b> The five facts a document states, and nothing else: no email, no
     * phone, no postal address. {@code name} is the <b>legal</b> name because the trade name of a receiver nobody
     * typed does not exist — {@code CustomerRequest} keeps the two columns apart for a customer an operator knows,
     * and inventing a second spelling here would be the same value stated twice. The two authority vocabularies are
     * resolved through the same methods the endpoint uses, so an unknown code is the same 400 naming the field
     * rather than a constraint violation from {@code ck_customers_regimen_fiscal}.</p>
     *
     * <p><b>Why the company is a parameter.</b> It is the <b>sale's</b> company, and the sale was read under the
     * caller's tenant — the policy hides another company's sale exactly like one that does not exist — so the two
     * can never disagree. Reading the claim again here would be a second answer to the same question, and
     * {@code TenantScope} is the endpoint's source, not this one's.</p>
     *
     * <p><b>What the row is not.</b> It is a complete fiscal profile by construction, so the customer is invoiceable
     * from the moment it exists; it is enabled, because a receiver a document just stated is not a deleted customer;
     * and it carries {@link #GENERAL_SALES_CHANNEL}, the only channel this tree can justify for it.</p>
     *
     * <p><b>The RFC arrives normalised, and that is not a second spelling of the same value.</b> The fiscal writer
     * upper-cases the RFC it was given before it looks one up, because an RFC identifies a taxpayer and two rows for
     * one taxpayer is the duplicate that lookup exists to prevent — so it hands the same value here and the row this
     * method writes carries it. {@link #createCustomer(CustomerRequest)} keeps storing {@code rfc} exactly as typed:
     * there the operator owns the spelling of a row they typed, and rewriting it would be a correction nobody asked
     * for.</p>
     *
     * @param companyId the sale's company, which is the row's tenant
     * @param rfc the receiver's RFC, upper-cased by the caller so one taxpayer is one row
     * @param legalName the receiver's legal name, stored as both {@code legal_name} and, for want of a trade name,
     *     {@code name}
     * @param regimenFiscal a {@code c_RegimenFiscal} code, or an unknown one that is refused by name
     * @param fiscalZipCode five digits, already validated as a shape by the request
     * @param defaultUsoCfdi a {@code c_UsoCFDI} code, or an unknown one that is refused by name
     * @return the row the next sale can name
     */
    @Transactional
    public Customer createInlineReceiver(
            UUID companyId,
            String rfc,
            String legalName,
            String regimenFiscal,
            String fiscalZipCode,
            String defaultUsoCfdi) {
        logger.info("Creating customer from an inline fiscal receiver: rfc={}, company={}", rfc, companyId);

        // The same two refusals the endpoint answers, for the same reason: a receiver a document is about to state
        // is a fiscal profile, so a code outside the catalogue and a code that does not apply to the person type
        // the rfc declares are refused here too (S3) instead of at stamp time.
        var regimen = resolveRegimenFiscal(regimenFiscal);
        requireRegimeAppliesTo(rfc, regimen);

        var customer = Customer.builder()
                // Stamped from the sale and never from the request: an inline receiver states no company, and the
                // sale's is the tenant the row belongs to.
                .companyId(companyId)
                .name(legalName)
                .rfc(rfc)
                .legalName(legalName)
                .regimenFiscal(regimen)
                .fiscalZipCode(fiscalZipCode)
                .defaultUsoCfdi(resolveDefaultUsoCfdi(defaultUsoCfdi))
                .salesChannel(GENERAL_SALES_CHANNEL)
                .enabled(true)
                .build();

        var saved = saveNewCustomer(customer);
        logger.info("Customer created from an inline fiscal receiver: id={}, rfc={}", saved.getId(), saved.getRfc());

        return saved;
    }

    @Transactional
    public CustomerResponse updateCustomer(UUID id, CustomerRequest request) {
        logger.info("Updating customer: id={}", id);

        var customer = findScoped(id);

        // The regime this write will leave behind: a stated one replaces the stored one and an omitted one keeps it.
        // Resolving it once, before any field is touched, is what lets the pair rule judge the row that will exist
        // and not the field that arrived (S3).
        var statedRegimen = resolveRegimenFiscal(request.regimenFiscal());
        // The rfc is not optional in the same sense: `setRfc` below always writes it, so an omitted rfc clears it and
        // the effective pair then has no rfc to judge — which is a profile this unit leaves alone (S4).
        requireRegimeAppliesTo(request.rfc(), statedRegimen != null ? statedRegimen : customer.getRegimenFiscal());

        customer.setName(request.name());
        customer.setEmail(request.email());
        customer.setPhone(request.phone());
        customer.setRfc(request.rfc());
        customer.setSalesChannel(request.salesChannel());
        customer.setEnabled(request.enabled());
        // The fiscal profile is copied one stated field at a time, the shape `CompanyService.updateCompany` uses
        // for the issuer's two: an omitted value means "leave what is stored" and never "clear it", so a PUT that
        // edits a phone number must not silently leave a declared profile behind. The all-or-nothing rule is the
        // request's, refused before this method runs, so a request that reaches here states all four or none.
        if (request.legalName() != null) {
            customer.setLegalName(request.legalName());
        }
        if (statedRegimen != null) {
            customer.setRegimenFiscal(statedRegimen);
        }
        if (request.fiscalStreet() != null) {
            customer.setFiscalStreet(request.fiscalStreet());
        }
        if (request.fiscalZipCode() != null) {
            customer.setFiscalZipCode(request.fiscalZipCode());
        }
        if (request.fiscalState() != null) {
            customer.setFiscalState(request.fiscalState());
        }
        if (request.fiscalCountryId() != null) {
            customer.setFiscalCountryId(request.fiscalCountryId());
        }
        if (request.defaultUsoCfdi() != null) {
            customer.setDefaultUsoCfdi(resolveDefaultUsoCfdi(request.defaultUsoCfdi()));
        }

        var updated = customerRepository.save(customer);
        logger.info("Customer updated: id={}", id);

        return toResponse(updated);
    }

    @Transactional
    public void deleteCustomer(UUID id) {
        logger.info("Soft-deleting customer: id={}", id);

        var customer = findScoped(id);

        customer.setEnabled(false);
        customerRepository.save(customer);
        logger.info("Customer soft-deleted: id={}", id);
    }

    @Transactional
    public CustomerResponse enableCustomer(UUID id) {
        logger.info("Re-enabling customer: id={}", id);

        var customer = findScoped(id);

        customer.setEnabled(true);
        var saved = customerRepository.save(customer);

        return toResponse(saved);
    }

    // ─── The tenant of this operation ────────────────────────────────────

    /**
     * The operation's company, or empty when the caller's token names none.
     *
     * <p>Empty is not an error on a read: it is a caller with nothing to see. It <b>is</b> an error on a
     * write, and {@link #requireCompanyId()} is where that becomes a refusal.</p>
     */
    private Optional<UUID> currentCompanyId() {
        return TenantScope.current().map(TenantScope.Scope::companyId).filter(companyId -> companyId != null);
    }

    /**
     * The operation's company, refusing when it has none.
     *
     * <p>{@code AccessDeniedException} and not a 404: there is no id here that could be absent, so the 404
     * convention S4 states for another company's customer does not apply. A write with no tenant is a caller
     * asking to write into no company, which is the same refusal {@code TenantScopeFilter} answers with when
     * the tenant cannot be determined.</p>
     */
    private UUID requireCompanyId() {
        return currentCompanyId()
                .orElseThrow(() -> new AccessDeniedException("The customer's company cannot be determined: "
                        + "this path names no company and the caller's token carries no company_id claim, so "
                        + "there is no tenant to write the customer into."));
    }

    /**
     * One customer of the operation's company.
     *
     * <p>A customer of <b>another</b> company is a {@link CustomerNotFoundException} — a 404 — and not a
     * refusal: in this company the row is not there, which is the tree's {@code ResourceNotFoundException}
     * convention (S4). The read names both columns, so the answer is the same with or without the policy.</p>
     */
    private Customer findScoped(UUID id) {
        var companyId = currentCompanyId().orElseThrow(() -> new CustomerNotFoundException(id));
        return customerRepository
                .findByCompanyIdAndId(companyId, id)
                .orElseThrow(() -> new CustomerNotFoundException(id));
    }

    // ─── Response Mapper ─────────────────────────────────────────────────

    private CustomerResponse toResponse(Customer customer) {
        return new CustomerResponse(
                customer.getId(),
                customer.getName(),
                customer.getEmail(),
                customer.getPhone(),
                customer.getRfc(),
                customer.getSalesChannel(),
                customer.getEnabled(),
                customer.getLegalName(),
                customer.getRegimenFiscal(),
                customer.getFiscalStreet(),
                customer.getFiscalZipCode(),
                customer.getFiscalState(),
                customer.getFiscalCountryId(),
                customer.getDefaultUsoCfdi(),
                customer.getCreatedAt(),
                customer.getUpdatedAt());
    }

    // ─── The two fiscal vocabularies ─────────────────────────────────────

    /**
     * Resolves the receiver's regime against the closed vocabulary this tree declares, or {@code null} when the
     * request states none.
     *
     * <p><b>Why the service and not bean validation.</b> The vocabulary is {@link RegimenFiscal}, and a
     * {@code @Pattern} over nineteen codes would be a second copy of it in an annotation, free to drift. The
     * refusal is an {@link InvalidReceiverRegimenFiscalException}, whose superclass is the tree's
     * {@code FieldViolationException}: a 400 with {@code errors: {regimenFiscal: …}} beside the same sentence in
     * {@code message}.</p>
     *
     * @param code the code the request states, already normalized from blank by {@code CustomerRequest}
     * @return the canonical code to store, or {@code null}
     */
    private static String resolveRegimenFiscal(String code) {
        if (code == null) {
            return null;
        }
        return RegimenFiscal.fromCode(code)
                .orElseThrow(() -> InvalidReceiverRegimenFiscalException.unknownCode(code))
                .code();
    }

    /**
     * Refuses a regime that does not apply to the person type the customer's rfc declares (S3).
     *
     * <p><b>Why the service and not the request record.</b> The rule reads two facts that do not arrive together: the
     * rfc's length states the person type ({@link PersonaFiscal#ofRfc(String)}) and the catalogue states what the
     * code applies to. On an update the request may state only one of them, and bean validation cannot see the
     * stored half at all.</p>
     *
     * <p><b>Why it stays silent when either fact is absent.</b> A regime is required to <b>issue</b> and not to sell
     * (S1 of {@code odd/tasks/cfdi-fiscal-document.md}, {@code D3} of this record), so a profile with no rfc or no
     * regime is a state this tree already accepts and this unit does not narrow. A length that states no person type
     * derives nothing ({@code D2}), which is why an eleven-character or padded rfc is silent here instead of
     * acquiring a refusal: the shape is {@code @ValidRFC}'s question, not this rule's.</p>
     *
     * <p><b>Why the caller passes the pair that will remain.</b> The repository's rule is to validate the state that
     * stays, not the field that arrived: a create states both facts, and an update states one of them while the other
     * is whatever the row already holds. Passing the effective pair is what makes an update that only replaces the rfc
     * refuse a regime it inherited.</p>
     *
     * @param rfc the rfc the profile will hold after this write, or {@code null}
     * @param regimenFiscal the resolved regime the profile will hold after this write, or {@code null}
     */
    private static void requireRegimeAppliesTo(String rfc, String regimenFiscal) {
        var personType = PersonaFiscal.ofRfc(rfc);
        var regime = RegimenFiscal.fromCode(regimenFiscal);
        if (personType.isEmpty() || regime.isEmpty()) {
            return;
        }
        if (regime.get().aplicaA(personType.get())) {
            return;
        }
        throw InvalidReceiverRegimenFiscalException.forPersonType(regime.get().code(), personType.get());
    }

    /**
     * Resolves the receiver's default use of the voucher against the closed vocabulary this tree declares, or
     * {@code null} when the request states none. The same shape as {@link #resolveRegimenFiscal(String)}, for the
     * same reason: a {@code @Pattern} over twenty-five codes would be a second copy of the catalog.
     *
     * @param code the code the request states, already normalized from blank by {@code CustomerRequest}
     * @return the canonical code to store, or {@code null}
     */
    private static String resolveDefaultUsoCfdi(String code) {
        if (code == null) {
            return null;
        }
        return UsoCfdi.fromCode(code)
                .orElseThrow(() -> new InvalidReceiverUsoCfdiException(code))
                .code();
    }
}
