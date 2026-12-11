package com.lifecontrol.api.fiscal.exception;

import java.util.UUID;

/**
 * Refuses a sale whose document cannot state a {@code FormaPago}, instead of sending the attribute missing.
 *
 * <p><b>Why this exists at all.</b> {@code CfdiXmlBuilder} writes {@code FormaPago} only when the document carries
 * one, so a {@code null} dropped the attribute silently — and the authority answers that with {@code 301 Error de
 * validaciones adicionales [Error #CFDI40999] La forma de pago es requerida para el tipo de comprobante Ingreso}.
 * A silent omission is therefore not a neutral state: it is a stamp that cannot succeed, discovered by the PAC
 * after the draft exists. This exception is what makes the three states that cannot yield a code visible where the
 * document is written ({@code S3} of {@code odd/tasks/cfdi-payment-form.md}).</p>
 *
 * <p><b>It extends {@link IllegalArgumentException} for the same reason the {@code PUE} refusal does</b> — the
 * application's handler answers it {@code 400} with the message as the body ({@code GlobalExceptionHandler}), which
 * is what the operator reads: the refusal names the sale and the fact that is missing, never a generic sentence.</p>
 */
public class FiscalPaymentFormNotStateableException extends IllegalArgumentException {

    private FiscalPaymentFormNotStateableException(String message) {
        super(message);
    }

    /**
     * No non-voided payment is left on the sale, so there is no method to read a form from.
     *
     * <p>A completed sale always has payments — the charge refuses to complete one without them and
     * {@code V83} appends voids as rows — so this state means every payment it had was voided after it completed.
     * Naming it beats picking a form nobody paid with.</p>
     */
    public static FiscalPaymentFormNotStateableException ofNoPayment(UUID salesOrderId) {
        return new FiscalPaymentFormNotStateableException("Sales order " + salesOrderId
                + " has no non-voided payment, so its document has no payment form ("
                + "cfdi:Comprobante/@FormaPago) to state; the authority requires one on an Ingreso.");
    }

    /**
     * The sale was paid with more than one method (mixed tender), and an {@code Ingreso} document states one form.
     *
     * <p><b>Distinct methods, not rows.</b> Two payments with the same method are one method — paying in two notes is
     * not mixed tender — and a voided payment is not a second method. {@code FiscalPaymentForm} is where that is
     * decided, so this message only states what the reader observed.</p>
     */
    public static FiscalPaymentFormNotStateableException ofMixedTender(UUID salesOrderId, int distinctMethods) {
        return new FiscalPaymentFormNotStateableException("Sales order " + salesOrderId + " was paid with "
                + distinctMethods + " distinct payment methods, and an Ingreso document states exactly one "
                + "payment form (cfdi:Comprobante/@FormaPago); mixed tender has no rule in this tree yet, so this "
                + "sale is refused instead of picking one of them.");
    }

    /**
     * The single method the sale was paid with declares no {@code c_FormaPago} code.
     *
     * <p>The message names the catalog row and its id, because the fix is an edit an operator makes — the code is
     * stored rather than derived ({@code D4} of {@code odd/tasks/cfdi-payment-form.md}), so there is nothing to
     * infer and nowhere else to set it.</p>
     */
    public static FiscalPaymentFormNotStateableException ofMissingCode(
            UUID salesOrderId, UUID paymentMethodId, String paymentMethodName) {
        return new FiscalPaymentFormNotStateableException("Sales order " + salesOrderId + " was paid with the "
                + "payment method '" + paymentMethodName + "' (" + paymentMethodId
                + "), which declares no c_FormaPago code: payment_methods.sat_payment_form_code is null for it. "
                + "An Ingreso document requires cfdi:Comprobante/@FormaPago, so the sale is refused instead of "
                + "being stamped without it; set the code on that catalog row and stamp again.");
    }
}
