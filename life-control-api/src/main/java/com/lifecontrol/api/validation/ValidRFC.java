package com.lifecontrol.api.validation;

import jakarta.validation.Constraint;
import jakarta.validation.Payload;
import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Custom Jakarta Validation constraint for Mexican RFC (Registro Federal de Contribuyentes).
 * <p>
 * Validates that the annotated string matches the Mexican RFC format:
 * <ul>
 *   <li>Personas físicas: 4 letters + 6 digits (YYMMDD) + 3 homoclave characters = 13 chars</li>
 *   <li>Personas morales: 3 letters + 6 digits (YYMMDD) + 3 homoclave characters = 12 chars</li>
 * </ul>
 * <p>
 * The homoclave's last character is a digit or the letter {@code A} — the authority refuses any other with
 * {@code CFDI40143} — and the two before it stay any letter or digit.
 * <p>
 * Accepts {@code null} values — use {@code @NotBlank} alongside if the field is required.
 */
@Documented
@Constraint(validatedBy = RFCValidator.class)
@Target({ElementType.FIELD, ElementType.PARAMETER, ElementType.RECORD_COMPONENT})
@Retention(RetentionPolicy.RUNTIME)
public @interface ValidRFC {

    String message() default
            "Invalid RFC. It must have a valid format: 3-4 letters followed by 6 digits and 3 homoclave characters, the last of which is a digit or A";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};
}
