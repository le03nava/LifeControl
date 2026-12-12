package com.lifecontrol.api.validation;

import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import java.util.regex.Pattern;

/**
 * Validates that a string is a properly formatted Mexican RFC.
 * <p>
 * Accepted formats:
 * <ul>
 *   <li>Persona física (13 chars): 4 uppercase letters, 6 digits, 3 homoclave characters</li>
 *   <li>Persona moral (12 chars): 3 uppercase letters, 6 digits, 3 homoclave characters</li>
 * </ul>
 * <p>
 * The first block allows letters including Ñ and &amp;. The homoclave's first two characters may be any letter or
 * digit; its <b>last</b> character may be only a digit or the letter {@code A}.
 * <p>
 * {@code null} values pass validation — combine with {@code @NotBlank} for required fields.
 */
public class RFCValidator implements ConstraintValidator<ValidRFC, String> {

    /**
     * RFC pattern:
     * <ul>
     *   <li>{@code [A-ZÑ&]{3,4}} — 3 or 4 uppercase letters (Ñ and &amp; are valid RFC characters)</li>
     *   <li>{@code \d{6}} — exactly 6 digits (birth date YYMMDD for persons, foundation date for entities)</li>
     *   <li>{@code [A-Za-z0-9]{2}} — the homoclave's first two characters, any letter or digit</li>
     *   <li>{@code [0-9A]} — the last character: a digit or the letter {@code A}, and nothing else</li>
     * </ul>
     *
     * <p><b>Why the last position is narrower than the two before it.</b> The stamping authority refuses a CFDI
     * whose RFC ends in anything else — {@code [Error #CFDI40143]} <i>"Un RFC solamente puede terminar con un
     * dígito o la letra A"</i> ({@code S1} of {@code odd/tasks/rfc-homoclave-last-character.md}, issue #1111) — and
     * that refusal arrives at the PAC, after the document was prepared and the sale charged. Refusing it here is
     * what makes a value that passes this boundary one the authority can stamp: the alternative is a 400 the
     * operator cannot act on, because it names no position and arrives after the money moved.</p>
     *
     * <p><b>Why nothing else moved.</b> The first block, the six digits and the homoclave's first two characters
     * keep the latitude they had. The restriction is one character and not a rewritten rule: every value the
     * authority accepts for those positions still passes, and a tighter alphabet there would refuse RFCs the
     * authority stamps. The {@code módulo 11} verification digit is a different rule and deliberately absent
     * ({@code D1} of the same record): it refuses values the authority accepts whenever the check digit was
     * computed over a homoclave that later changed.</p>
     */
    private static final Pattern RFC_PATTERN = Pattern.compile("^[A-ZÑ&]{3,4}\\d{6}[A-Za-z0-9]{2}[0-9A]$");

    @Override
    public boolean isValid(String value, ConstraintValidatorContext context) {
        if (value == null) {
            return true;
        }
        return RFC_PATTERN.matcher(value.toUpperCase()).matches();
    }
}
