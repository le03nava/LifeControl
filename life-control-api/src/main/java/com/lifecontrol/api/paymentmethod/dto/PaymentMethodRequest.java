package com.lifecontrol.api.paymentmethod.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record PaymentMethodRequest(
        @NotBlank(message = "paymentMethodName is required") @Size(max = 100)
        String paymentMethodName,

        @NotBlank(message = "paymentMethodShortName is required") @Size(max = 50)
        String paymentMethodShortName,

        Boolean enabled,

        Boolean isCash,

        /**
         * The authority's {@code c_FormaPago} code, or {@code null} for "this method declares none yet".
         *
         * <p><b>Optional, and the shape is validated instead of the vocabulary.</b> The two digits are the one
         * property this tree can state without pinning a catalog value from memory ({@code V117} carries the
         * reasoning at length): a code that is not exactly two digits never reaches the column, while which two
         * digits it is stays the authority's catalog. A blank value is normalized to {@code null} by the compact
         * constructor below, so clearing a code is a legal edit rather than a 400.</p>
         *
         * <p><b>A {@code PUT} states the whole method, this field included.</b> There is no PATCH-merge in this
         * endpoint — the same contract {@link #isCash} has, where leaving it out of the edit would silently turn a
         * cash method into a non-cash one. The consequence is named instead of hidden: a caller that omits this
         * component clears the stored code, and every sale paid with that method is then refused by name at stamp
         * time until the code is set again ({@code D4} of {@code odd/tasks/cfdi-payment-form.md}).</p>
         */
        @Pattern(regexp = "[0-9]{2}", message = "satPaymentFormCode must be the two-digit c_FormaPago code")
        String satPaymentFormCode) {

    public PaymentMethodRequest {
        if (enabled == null) {
            enabled = true;
        }
        // Defaults to the column's own default (`is_cash BOOLEAN NOT NULL DEFAULT false`, V83): a request
        // that does not mention cash creates a method that is not cash, which is the safe direction.
        if (isCash == null) {
            isCash = false;
        }
        // Blank means "no code", which `V117` admits and the writer refuses by name: a form that clears the
        // input sends an empty string, and a 400 there would leave the operator no way to unset a code.
        if (satPaymentFormCode != null && satPaymentFormCode.isBlank()) {
            satPaymentFormCode = null;
        }
    }
}
