package com.lifecontrol.api.fiscal;

import com.lifecontrol.api.fiscal.exception.FiscalPaymentFormNotStateableException;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.util.StringUtils;

/**
 * The two rules that decide what {@code cfdi:Comprobante/@FormaPago} an {@code Ingreso} document states, and the one
 * thing this tree knows about mixed tender ({@code S3} and {@code S4} of {@code odd/tasks/cfdi-payment-form.md}).
 *
 * <p><b>Why a rule class and not two {@code if}s in the writer.</b> Both rules are decisions about facts that arrive
 * as parameters — how many methods paid the sale, and whether the catalog row carries a code — with no dependency on
 * a repository, a sale entity or a schema. Stated here, a test pins them without inventing rows a production path
 * cannot write, which is the same split {@link FiscalPaymentMethod} documents for the {@code PUE} refusal: the
 * column is the schema's, the refusal is the domain's.</p>
 *
 * <p><b>The code itself is never produced here.</b> It is read from {@code payment_methods.sat_payment_form_code},
 * a value an operator can see and edit. Nothing in this class maps {@code Efectivo} to {@code 01} or a name to a
 * code: that mapping is exactly the recollection ADR-0007 decision 11 forbids, and it would be wrong the first time
 * a catalog row is renamed.</p>
 */
public final class FiscalPaymentForm {

    private FiscalPaymentForm() {}

    /**
     * The single method a sale was paid with, or the refusal that names why it has none.
     *
     * <p><b>{@code methodIds} is deduplicated here rather than trusted to the reader.</b> The decision {@code D1}
     * turns on is "distinct methods", and a caller that passes the same id twice because it read rows instead of a
     * {@code DISTINCT} query must not be reported as mixed tender. A voided payment is the reader's problem and not
     * this method's — it never sees them, because a void is an appended row in this schema ({@code V83}).</p>
     *
     * @param salesOrderId the sale the document derives from, named in the refusal
     * @param methodIds the methods the sale's non-voided charges name; order is irrelevant and repeats are ignored
     * @return the one method id the document's form comes from
     * @throws FiscalPaymentFormNotStateableException when no method paid the sale, or more than one did
     */
    public static UUID requireOneMethod(UUID salesOrderId, List<UUID> methodIds) {
        Objects.requireNonNull(salesOrderId, "a refusal about the payment form names the sale it is about");
        Objects.requireNonNull(methodIds, "the methods a sale was paid with are a list, empty at worst");

        var distinct = new LinkedHashSet<>(methodIds);
        if (distinct.isEmpty()) {
            throw FiscalPaymentFormNotStateableException.ofNoPayment(salesOrderId);
        }
        if (distinct.size() > 1) {
            throw FiscalPaymentFormNotStateableException.ofMixedTender(salesOrderId, distinct.size());
        }
        return distinct.iterator().next();
    }

    /**
     * The code that method states, or the refusal that names the catalog row to edit.
     *
     * <p>Blank and {@code null} are the same state here — a row that declares nothing — because the column is
     * {@code VARCHAR(2)} and an empty string would serialize as {@code FormaPago=""}, which the authority reads as a
     * stated value and refuses. <b>Nothing is substituted</b>: no {@code "01"}, no "por definir".</p>
     *
     * @param salesOrderId the sale the document derives from, named in the refusal
     * @param paymentMethodId the catalog row, named so the operator knows which one to edit
     * @param paymentMethodName the row's name, because an id is not what a person searches the catalog by
     * @param code what {@code payment_methods.sat_payment_form_code} holds, which may be null
     * @return the code the document states
     * @throws FiscalPaymentFormNotStateableException when the row declares no code
     */
    public static String requireCode(UUID salesOrderId, UUID paymentMethodId, String paymentMethodName, String code) {
        Objects.requireNonNull(salesOrderId, "a refusal about the payment form names the sale it is about");
        if (!StringUtils.hasText(code)) {
            throw FiscalPaymentFormNotStateableException.ofMissingCode(
                    salesOrderId, paymentMethodId, paymentMethodName);
        }
        return code;
    }
}
