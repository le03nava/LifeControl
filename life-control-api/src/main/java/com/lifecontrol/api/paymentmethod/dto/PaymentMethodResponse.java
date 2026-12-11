package com.lifecontrol.api.paymentmethod.dto;

import java.time.LocalDateTime;
import java.util.UUID;

public record PaymentMethodResponse(
        UUID id,
        String paymentMethodName,
        String paymentMethodShortName,
        Boolean enabled,
        Boolean isCash,
        LocalDateTime createdAt,
        LocalDateTime updatedAt,
        /**
         * The authority's {@code c_FormaPago} code this method stamps ({@code S1} of
         * {@code odd/tasks/cfdi-payment-form.md}), or {@code null} when the catalog row declares none — which is a
         * state, not an error: a sale paid with such a method is refused by name at stamp time.
         */
        String satPaymentFormCode) {}
