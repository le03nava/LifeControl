package com.lifecontrol.api.customer.exception;

import com.lifecontrol.api.exception.FieldViolationException;
import com.lifecontrol.api.fiscal.model.PersonaFiscal;
import com.lifecontrol.api.fiscal.model.RegimenFiscal;

/**
 * Thrown when a customer states a fiscal regime the SAT catalog — as this tree declares it — does not contain, or a
 * regime that does not apply to the person type the customer's RFC declares (S2 of
 * {@code odd/tasks/cfdi-fiscal-document.md}, S3 of {@code odd/tasks/fiscal-regimen-person-type.md},
 * {@code V107__customer_fiscal_profile.sql}).
 *
 * <p><b>Why a 400 that names the field, and not a constraint violation.</b> The column carries a named
 * {@code CHECK} over {@link RegimenFiscal#codes()}, so an unknown code is refused by the database either way —
 * with SQLSTATE {@code 23514} and a message that names the constraint, after the row was built, which is a 500 a
 * client cannot act on. This refusal happens <b>before</b> the write and carries
 * {@code errors: {regimenFiscal: <message>}} beside the same sentence in {@code message}, so a screen can mark the
 * regime control without matching this wording.</p>
 *
 * <p><b>Why the receiver has its own class instead of the issuer's.</b> The family is one subclass per rule, and
 * the sentence differs because the rule does: for the issuer the regime is required to issue, while for the
 * receiver it is one of the four facts that are stated together or not at all. The vocabulary is shared — the
 * same {@link RegimenFiscal} enum, moved to the {@code fiscal} package by L8(a) precisely because this column is
 * its second user.</p>
 *
 * <p><b>Why the pair has a factory and not a second class.</b> The field is the same ({@code regimenFiscal}) and so
 * is the envelope; only the sentence differs, because the two refusals answer two different questions — "this code
 * does not exist" and "this code exists and does not apply to this taxpayer". A second class would be a second place
 * the field name could drift, so the field and the two sentences live here and the service picks the factory
 * ({@code D4} of {@code odd/tasks/fiscal-regimen-person-type.md}).</p>
 */
public class InvalidReceiverRegimenFiscalException extends FieldViolationException {

    private InvalidReceiverRegimenFiscalException(String message) {
        super("regimenFiscal", message);
    }

    /**
     * The refusal for a code the SAT catalog does not contain.
     *
     * @param code the code the request stated, echoed so an operator sees the value and not only the rule
     */
    public static InvalidReceiverRegimenFiscalException unknownCode(String code) {
        return new InvalidReceiverRegimenFiscalException("regimenFiscal '" + code
                + "' is not in the SAT regime catalog (" + String.join(", ", RegimenFiscal.codes())
                + "). It is one of the four facts the customer's fiscal profile states together, and a "
                + "customer with no fiscal profile leaves all four absent instead.");
    }

    /**
     * The refusal for a code the catalog contains but that does not apply to the person type the RFC declares.
     *
     * <p><b>Why the sentence names both facts.</b> The stamping authority's refusal names the code and the type it
     * contradicts ({@code #CFDI40141}), and an operator has to be able to decide which of the two is wrong without
     * opening the catalogue. The RFC stays as the taxpayer stated it — the person type is derived from its length
     * ({@code S2}) — so the message says what the profile declares instead of proposing a value.</p>
     *
     * @param code the code that does not apply, echoed so an operator sees the value
     * @param personType the type the customer's RFC declares
     */
    public static InvalidReceiverRegimenFiscalException forPersonType(String code, PersonaFiscal personType) {
        // The regime is FISICA-only or MORAL-only here: an AMBAS code applies to both, so the guard never refuses
        // it and this factory never answers for it.
        var appliesTo = personType == PersonaFiscal.FISICA ? PersonaFiscal.MORAL : PersonaFiscal.FISICA;
        return new InvalidReceiverRegimenFiscalException("regimenFiscal '" + code
                + "' does not apply to the person type this customer's rfc declares: it applies only to "
                + appliesTo.labelPlural() + ", and the rfc declares a " + personType.label()
                + ". The stamping authority refuses a CFDI whose regime does not correspond to the receiver's person "
                + "type (#CFDI40141), so the pair is refused here, before the row is written, instead of when the "
                + "first draft is stamped.");
    }
}
