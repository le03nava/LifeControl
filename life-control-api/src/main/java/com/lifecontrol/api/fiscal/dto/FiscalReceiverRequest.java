package com.lifecontrol.api.fiscal.dto;

import com.lifecontrol.api.validation.ValidRFC;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * The receiver an <b>issue</b> request states, for the one sale that cannot state one of its own: the counter sale
 * whose {@code sales_orders.customer_id} is {@code null} ({@code S1}, {@code S4} and decision {@code L7} of
 * {@code odd/tasks/sale-receiver-at-issue.md}).
 *
 * <p><b>Why the receiver travels here at all.</b> The document already stores the receiver independently of
 * {@code customers} ({@code V109} — five {@code NOT NULL} text columns and no foreign key), so the fact a stamp
 * needs is the receiver's <b>snapshot</b>, not a customer row. Until this record existed the only way to state one
 * was {@code sales_orders.customer_id}, and a {@code COMPLETED} sale is terminal
 * ({@code SalesOrderService.java:343}): a counter sale could never become invoiceable, which is the defect
 * {@code S1} reports. The request is therefore the second entrance to the same fact.</p>
 *
 * <p><b>The two shapes, and exactly two.</b> Either the caller names a customer the company already has
 * ({@link #customerId}), or it states the five fiscal facts inline ({@link #rfc}, {@link #legalName},
 * {@link #regimenFiscal}, {@link #fiscalZipCode}, {@link #defaultUsoCfdi}) — all five, because a document states
 * all five and a partial form would be a half profile waiting for the writer to refuse it, the shape
 * {@code @FiscalProfileComplete} already refuses on {@code CustomerRequest}. Both, neither and partial are
 * <b>400s</b> that name which shape the request stated and which fact is missing; that decision is the writer's
 * ({@code FiscalDocumentSnapshotWriter#requireReceiver}), not this record's, so the refusal carries the sale id a
 * bean-validation message could not.</p>
 *
 * <p><b>Why blank becomes {@code null}.</b> Same reason {@code CustomerRequest} normalizes: an empty string is not
 * an RFC, a name, a regime, a postal code or a use, and "stated or absent" is the only question the shape rule can
 * answer. A blank field therefore counts as <b>absent</b>, which is what makes a JSON body with
 * {@code "legalName": ""} a partial form instead of an inline one carrying an empty name.</p>
 *
 * <p><b>What the request does <i>not</i> carry.</b> No {@code salesChannel}, no {@code enabled}, no company: a
 * receiver stated here is an <b>existing</b> customer or the row the next sale reuses, and neither of those two
 * columns is a fiscal fact a document states. The company is the sale's, and the sale is only visible under the
 * caller's tenant.</p>
 *
 * @param customerId an existing customer of the sale's company, or {@code null} when the five facts are stated
 *     inline; a named customer is snapshotted and never created
 * @param rfc the receiver's fiscal identifier, the fact that finds-or-creates the row (S2);
 *     {@code @ValidRFC} is the tree's one shape validator, not a second regex
 * @param legalName the receiver's legal name as the document states it — the same separation from the trade name
 *     {@code CustomerRequest} keeps
 * @param regimenFiscal a {@code c_RegimenFiscal} code, resolved against {@code RegimenFiscal} by
 *     {@code CustomerService} like every other write of that column
 * @param fiscalZipCode five digits, the same rule {@code ck_customers_fiscal_zip_code} enforces
 * @param defaultUsoCfdi a {@code c_UsoCFDI} code, resolved against {@code UsoCfdi} by {@code CustomerService}
 */
public record FiscalReceiverRequest(
        UUID customerId,

        @ValidRFC String rfc,

        @Size(max = 255, message = "legalName must not exceed 255 characters")
        String legalName,

        String regimenFiscal,

        @Pattern(regexp = "\\d{5}", message = "fiscalZipCode must be five digits (SAT postal code)")
        String fiscalZipCode,

        String defaultUsoCfdi) {

    /**
     * The five facts the inline shape states, in the order a refusal names them.
     *
     * <p>One list and not a condition repeated in two places: "is this form complete" and "which fact is missing"
     * are the same question, and a second enumeration would be free to disagree with the first about what an
     * inline receiver is.</p>
     */
    public static final List<String> INLINE_FACTS =
            List.of("rfc", "legalName", "regimenFiscal", "fiscalZipCode", "defaultUsoCfdi");

    public FiscalReceiverRequest {
        rfc = blankToNull(rfc);
        legalName = blankToNull(legalName);
        regimenFiscal = blankToNull(regimenFiscal);
        fiscalZipCode = blankToNull(fiscalZipCode);
        defaultUsoCfdi = blankToNull(defaultUsoCfdi);
    }

    /** Whether the request names an existing customer — one of the two shapes. */
    public boolean statesCustomer() {
        return customerId != null;
    }

    /** Whether the request states <b>any</b> of the five inline facts, which is all a "both shapes" refusal needs. */
    public boolean statesAnyInlineFact() {
        return rfc != null
                || legalName != null
                || regimenFiscal != null
                || fiscalZipCode != null
                || defaultUsoCfdi != null;
    }

    /** The inline facts this request does <b>not</b> state: empty means the inline shape is complete. */
    public List<String> missingInlineFacts() {
        List<String> missing = new ArrayList<>();
        if (rfc == null) {
            missing.add("rfc");
        }
        if (legalName == null) {
            missing.add("legalName");
        }
        if (regimenFiscal == null) {
            missing.add("regimenFiscal");
        }
        if (fiscalZipCode == null) {
            missing.add("fiscalZipCode");
        }
        if (defaultUsoCfdi == null) {
            missing.add("defaultUsoCfdi");
        }
        return missing;
    }

    /** Whether the request states the inline shape completely — the only inline form the writer accepts. */
    public boolean statesInlineFacts() {
        return missingInlineFacts().isEmpty();
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
