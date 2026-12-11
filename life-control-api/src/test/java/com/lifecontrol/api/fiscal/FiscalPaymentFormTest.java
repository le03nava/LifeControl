package com.lifecontrol.api.fiscal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.lifecontrol.api.fiscal.exception.FiscalPaymentFormNotStateableException;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The two decisions of {@code S4}: how many methods a sale has, and whether the one it has states a code.
 *
 * <p>Both are pinned without a database, a sale or a catalog, because both are decisions about facts that arrive as
 * parameters. What the writer does with the answer — and the fact that it runs before the first write — is the
 * integration suite's half.</p>
 */
class FiscalPaymentFormTest {

    private static final UUID SALE = UUID.fromString("9c16959e-9e6d-450b-b42e-81ee0d29c9d6");
    private static final UUID CASH = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID CARD = UUID.fromString("22222222-2222-2222-2222-222222222222");

    @Test
    @DisplayName("a sale paid with one method states that method")
    void oneMethodIsTheAnswer() {
        assertThat(FiscalPaymentForm.requireOneMethod(SALE, List.of(CASH)))
                .as("the document's form comes from the only method that paid the sale")
                .isEqualTo(CASH);
    }

    @Test
    @DisplayName("two payments of the same method are one method, not mixed tender (D1)")
    void repeatedMethodIsNotMixedTender() {
        assertThat(FiscalPaymentForm.requireOneMethod(SALE, List.of(CASH, CASH)))
                .as("paying in two notes is two rows and one method, so it states one form")
                .isEqualTo(CASH);
    }

    @Test
    @DisplayName("no non-voided payment is refused by name")
    void noPaymentIsRefused() {
        assertThatThrownBy(() -> FiscalPaymentForm.requireOneMethod(SALE, List.of()))
                .as("a sale whose payments were all voided has no form to state, and naming it beats picking one")
                .isInstanceOf(FiscalPaymentFormNotStateableException.class)
                .hasMessageContaining("has no non-voided payment")
                .hasMessageContaining(SALE.toString());
    }

    @Test
    @DisplayName("two distinct methods are refused by name, never resolved by picking one (S4)")
    void mixedTenderIsRefused() {
        assertThatThrownBy(() -> FiscalPaymentForm.requireOneMethod(SALE, List.of(CASH, CARD)))
                .as("an Ingreso document states exactly one FormaPago, and mixed tender has no rule in this tree")
                .isInstanceOf(FiscalPaymentFormNotStateableException.class)
                .hasMessageContaining("2 distinct payment methods")
                .hasMessageContaining(SALE.toString());
    }

    @Test
    @DisplayName("a code the catalog states is the code the document states, unmodified")
    void statedCodeIsReturnedVerbatim() {
        assertThat(FiscalPaymentForm.requireCode(SALE, CASH, "Efectivo", "01"))
                .as("the value comes from the column and is never normalized, padded or mapped")
                .isEqualTo("01");
        assertThat(FiscalPaymentForm.requireCode(SALE, CASH, "Tarjeta Débito", "28"))
                .isEqualTo("28");
    }

    @Test
    @DisplayName("a catalog row with no code is refused by name, naming the row and the column (D4)")
    void missingCodeIsRefused() {
        assertThatThrownBy(() -> FiscalPaymentForm.requireCode(SALE, CASH, "Efectivo", null))
                .as("the issue's rule: a row with no code stays possible and refuses the stamp by name instead "
                        + "of being sent as a blank")
                .isInstanceOf(FiscalPaymentFormNotStateableException.class)
                .hasMessageContaining("'Efectivo'")
                .hasMessageContaining(CASH.toString())
                .hasMessageContaining("sat_payment_form_code is null");
    }

    @Test
    @DisplayName("an empty code is the same state as a null one, because FormaPago=\"\" is a stated value")
    void blankCodeIsRefusedLikeMissing() {
        assertThatThrownBy(() -> FiscalPaymentForm.requireCode(SALE, CASH, "Efectivo", "  "))
                .isInstanceOf(FiscalPaymentFormNotStateableException.class)
                .hasMessageContaining("sat_payment_form_code is null");
    }
}
