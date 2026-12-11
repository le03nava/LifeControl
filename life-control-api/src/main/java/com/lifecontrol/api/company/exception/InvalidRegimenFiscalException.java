package com.lifecontrol.api.company.exception;

import com.lifecontrol.api.exception.FieldViolationException;
import com.lifecontrol.api.fiscal.model.PersonaFiscal;
import com.lifecontrol.api.fiscal.model.RegimenFiscal;

/**
 * Thrown when a company states a fiscal regime the SAT catalog — as this tree declares it — does not contain, or a
 * regime that does not apply to the person type the company's RFC declares (S1 of
 * {@code odd/tasks/cfdi-fiscal-document.md}, S3 of {@code odd/tasks/fiscal-regimen-person-type.md},
 * {@code V102__company_fiscal_identity.sql}).
 *
 * <p><b>Why a 400 that names the field, and not a constraint violation.</b> The column carries a named
 * {@code CHECK} over {@link RegimenFiscal#codes()}, so an unknown code is refused by the database either
 * way — with SQLSTATE {@code 23514} and a message that names the constraint, after the row was built, which
 * is a 500 a client cannot act on. This refusal happens <b>before</b> the write and carries
 * {@code errors: {regimenFiscal: <message>}} next to the same sentence in {@code message}, so the company
 * screen can mark the regime control without matching this wording.</p>
 *
 * <p><b>Why it is not a "not found".</b> The catalog is a closed vocabulary compiled into this tree, not a
 * table with rows to look up: an unknown code is a value the request invented, so the answer is a bad
 * request and not a 404 on a resource nobody named. The field is one the caller can fix, which is exactly
 * the shape {@link FieldViolationException} exists for.</p>
 *
 * <p><b>Why the pair has a factory and not a second class.</b> The field is the same ({@code regimenFiscal}) and so
 * is the envelope; only the sentence differs, because the two refusals answer two different questions — "this code
 * does not exist" and "this code exists and does not apply to this taxpayer". A second class would be a second place
 * the field name could drift ({@code D4} of {@code odd/tasks/fiscal-regimen-person-type.md}).</p>
 */
public class InvalidRegimenFiscalException extends FieldViolationException {

    private InvalidRegimenFiscalException(String message) {
        super("regimenFiscal", message);
    }

    /**
     * The refusal for a code the SAT catalog does not contain.
     *
     * @param code the code the request stated, echoed so an operator sees the value and not only the rule
     */
    public static InvalidRegimenFiscalException unknownCode(String code) {
        return new InvalidRegimenFiscalException("regimenFiscal '" + code + "' is not in the SAT regime catalog ("
                + String.join(", ", RegimenFiscal.codes())
                + "). Companies.regimen_fiscal is required to issue a fiscal document and optional to "
                + "sell, so an issuer that has not declared its regime leaves the field null instead.");
    }

    /**
     * The refusal for a code the catalog contains but that does not apply to the person type the RFC declares.
     *
     * <p><b>Why the sentence names both facts.</b> The stamping authority's refusal names the code and the type it
     * contradicts ({@code #CFDI40141}), and an operator has to be able to decide which of the two is wrong without
     * opening the catalogue. The RFC stays as the company stated it — the person type is derived from its length
     * ({@code S2}) — so the message says what the profile declares instead of proposing a value.</p>
     *
     * @param code the code that does not apply, echoed so an operator sees the value
     * @param personType the type the company's RFC declares
     */
    public static InvalidRegimenFiscalException forPersonType(String code, PersonaFiscal personType) {
        // The regime is FISICA-only or MORAL-only here: an AMBAS code applies to both, so the guard never refuses
        // it and this factory never answers for it.
        var appliesTo = personType == PersonaFiscal.FISICA ? PersonaFiscal.MORAL : PersonaFiscal.FISICA;
        return new InvalidRegimenFiscalException("regimenFiscal '" + code
                + "' does not apply to the person type this company's rfc declares: it applies only to "
                + appliesTo.labelPlural() + ", and the rfc declares a " + personType.label()
                + ". The stamping authority refuses a CFDI whose regime does not correspond to the issuer's person "
                + "type (#CFDI40141), so the pair is refused here, before the row is written.");
    }
}
