package com.lifecontrol.api.paymentmethod.model;

import com.lifecontrol.api.common.model.Auditable;
import jakarta.persistence.*;
import java.time.LocalDateTime;
import java.util.UUID;

@Entity
@Table(name = "payment_methods")
public class PaymentMethod extends Auditable {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "payment_method_name", length = 100, nullable = false, unique = true)
    private String paymentMethodName;

    @Column(name = "payment_method_short_name", length = 50, nullable = false)
    private String paymentMethodShortName;

    @Column(nullable = false)
    private Boolean enabled = true;

    /**
     * Whether this method is cash, which is what ADR-0002's M4 reads: change is returned only for a cash
     * method, never on a refund, and never beyond the tender (the arithmetic half is
     * {@code ck_payment_tender}).
     *
     * <p>A platform fact and not a tenant one: {@code payment_methods} is a global catalog with no
     * {@code company_id} ({@code V1:302-309}). {@code is_cash} lands in {@code V83} with its backfill by the
     * seed's exact name ({@code Efectivo}), because a method created after that deploy could never have been
     * cash without this field on the request.</p>
     */
    @Column(name = "is_cash", nullable = false)
    private Boolean isCash = false;

    /**
     * The authority's {@code c_FormaPago} code for this method — {@code 01} cash, {@code 03} transfer, {@code 04}
     * credit card, {@code 28} debit card — which is what an {@code Ingreso} CFDI states in {@code FormaPago}
     * ({@code S1} of {@code odd/tasks/cfdi-payment-form.md}).
     *
     * <p><b>Stored, never derived from {@link #paymentMethodName}.</b> The name is presentation and an operator
     * may rewrite it; the code is the value the authority reads, and reading it off the name would be the
     * recollection ADR-0007 decision 11 forbids. The whole reason this column exists is that the four seeded
     * rows ({@code V3:384-398}) carried nothing but display names.</p>
     *
     * <p><b>Nullable on purpose, and the refusal lives elsewhere.</b> {@code V117} gives it no default and no
     * {@code NOT NULL}: a method without a code stays possible, so the catalog edit of an operator who has not
     * looked the code up yet is not refused. What refuses is the stamp — a sale paid with this method is
     * refused <b>by name</b>, never sent with the attribute missing ({@code S3}).</p>
     */
    @Column(name = "sat_payment_form_code", length = 2)
    private String satPaymentFormCode;

    // Default constructor for JPA
    public PaymentMethod() {}

    // Getters
    public UUID getId() {
        return id;
    }

    public String getPaymentMethodName() {
        return paymentMethodName;
    }

    public String getPaymentMethodShortName() {
        return paymentMethodShortName;
    }

    public Boolean getEnabled() {
        return enabled;
    }

    public Boolean getIsCash() {
        return isCash;
    }

    public String getSatPaymentFormCode() {
        return satPaymentFormCode;
    }

    // Setters
    public void setId(UUID id) {
        this.id = id;
    }

    public void setPaymentMethodName(String paymentMethodName) {
        this.paymentMethodName = paymentMethodName;
    }

    public void setPaymentMethodShortName(String paymentMethodShortName) {
        this.paymentMethodShortName = paymentMethodShortName;
    }

    public void setEnabled(Boolean enabled) {
        this.enabled = enabled;
    }

    public void setIsCash(Boolean isCash) {
        this.isCash = isCash;
    }

    public void setSatPaymentFormCode(String satPaymentFormCode) {
        this.satPaymentFormCode = satPaymentFormCode;
    }

    // Builder pattern
    public static Builder builder() {
        return new Builder();
    }

    public static class Builder {
        private final PaymentMethod paymentMethod = new PaymentMethod();

        public Builder id(UUID id) {
            paymentMethod.id = id;
            return this;
        }

        public Builder paymentMethodName(String paymentMethodName) {
            paymentMethod.paymentMethodName = paymentMethodName;
            return this;
        }

        public Builder paymentMethodShortName(String paymentMethodShortName) {
            paymentMethod.paymentMethodShortName = paymentMethodShortName;
            return this;
        }

        public Builder enabled(Boolean enabled) {
            paymentMethod.enabled = enabled;
            return this;
        }

        public Builder isCash(Boolean isCash) {
            paymentMethod.isCash = isCash;
            return this;
        }

        public Builder satPaymentFormCode(String satPaymentFormCode) {
            paymentMethod.satPaymentFormCode = satPaymentFormCode;
            return this;
        }

        public Builder createdAt(LocalDateTime createdAt) {
            paymentMethod.setCreatedAt(createdAt);
            return this;
        }

        public Builder updatedAt(LocalDateTime updatedAt) {
            paymentMethod.setUpdatedAt(updatedAt);
            return this;
        }

        public PaymentMethod build() {
            return paymentMethod;
        }
    }
}
