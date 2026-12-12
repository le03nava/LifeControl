package com.lifecontrol.api.validation;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.validation.ConstraintValidatorContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/**
 * The shape {@code @ValidRFC} accepts, position by position — {@code S1} of
 * {@code odd/tasks/rfc-homoclave-last-character.md}.
 *
 * <p><b>Why every fixture here ends in a digit or {@code A}.</b> The authority refuses a CFDI whose RFC ends in
 * anything else ({@code CFDI40143}, "Un RFC solamente puede terminar con un dígito o la letra A"), so a fixture
 * that ended in another letter would be asserting that the boundary accepts a value the PAC rejects — the exact
 * gap this suite closes. The accept-set was rewritten rather than extended for that reason: a value is not a
 * valid RFC because this validator once said so.</p>
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("RFCValidator Tests")
class RFCValidatorTest {

    private RFCValidator validator;

    @Mock
    private ConstraintValidatorContext context;

    @BeforeEach
    void setUp() {
        validator = new RFCValidator();
    }

    @Nested
    @DisplayName("S1 — the last character is a digit or the letter A")
    class LastCharacterTests {

        /** Thirteen characters — a persona física — whose first two homoclave characters stay as they were. */
        private static final String THIRTEEN = "GOML850101XX";

        /** Twelve characters — a persona moral — with the same first two homoclave characters. */
        private static final String TWELVE = "ABC850101XX";

        @Test
        @DisplayName("a thirteen-character value ending in Z is invalid")
        void thirteenEndingInZIsInvalid() {
            assertThat(validator.isValid(THIRTEEN + "Z", context))
                    .as("the authority refuses %s with CFDI40143, so the boundary must refuse it first", THIRTEEN + "Z")
                    .isFalse();
        }

        @Test
        @DisplayName("the same value ending in A is valid")
        void thirteenEndingInAIsValid() {
            assertThat(validator.isValid(THIRTEEN + "A", context))
                    .as("A is the one letter the authority accepts in the last position")
                    .isTrue();
        }

        @Test
        @DisplayName("the same value ending in a digit is valid")
        void thirteenEndingInADigitIsValid() {
            assertThat(validator.isValid(THIRTEEN + "1", context))
                    .as("any digit is accepted in the last position")
                    .isTrue();
        }

        @Test
        @DisplayName("a twelve-character value ending in a digit is valid")
        void twelveEndingInADigitIsValid() {
            assertThat(validator.isValid(TWELVE + "7", context))
                    .as("a persona moral's RFC keeps the same last-position rule and no shorter length escapes it")
                    .isTrue();
        }

        @Test
        @DisplayName("a twelve-character value ending in a letter other than A is invalid")
        void twelveEndingInAnotherLetterIsInvalid() {
            assertThat(validator.isValid(TWELVE + "Z", context))
                    .as("the rule is the last position, not the length: the three-letter form is refused the same way")
                    .isFalse();
        }

        @Test
        @DisplayName("null is valid")
        void nullIsValid() {
            assertThat(validator.isValid(null, context))
                    .as("null keeps its Jakarta convention pass — @NotBlank is what makes a field required")
                    .isTrue();
        }

        @Test
        @DisplayName("the last position is the only one tightened")
        void theLettersRefusedAtTheEndStayLegalJustBeforeIt() {
            assertThat(validator.isValid("GOML850101XZ" + "A", context))
                    .as("Z is refused in the last position and stays legal in the second homoclave character, so "
                            + "the change is one position and not a narrower alphabet")
                    .isTrue();
            assertThat(validator.isValid("ZOML850101XX" + "A", context))
                    .as("and the first block was never touched")
                    .isTrue();
            assertThat(validator.isValid("GOML850101AZ" + "8", context))
                    .as("A next to the last position is ordinary homoclave, not the special letter")
                    .isTrue();
        }
    }

    @Nested
    @DisplayName("Valid RFCs")
    class ValidRfcTests {

        @ParameterizedTest
        @DisplayName("should accept valid persona física RFC (4 letters + 6 digits + 3 alphanumeric ending in a "
                + "digit or A)")
        @ValueSource(strings = {"GOML850101XXA", "HEPA880101ABA", "MOLA920101XYA", "JIML7501011A2", "PERE010101B3A"})
        void validPersonaFisica_ReturnsTrue(String rfc) {
            assertThat(validator.isValid(rfc, context)).isTrue();
        }

        @ParameterizedTest
        @DisplayName("should accept valid persona moral RFC (3 letters + 6 digits + 3 alphanumeric ending in a digit "
                + "or A)")
        @ValueSource(strings = {"ABC850101XXA", "XYZ880101ABA", "EMP920101XYA", "SERV7501011A2"})
        void validPersonaMoral_ReturnsTrue(String rfc) {
            assertThat(validator.isValid(rfc, context)).isTrue();
        }

        @ParameterizedTest
        @DisplayName("should accept RFCs with Ñ character")
        @ValueSource(strings = {"ÑAÑA850101XXA", "NUÑE920101ABA"})
        void validRfcWithSpecialChars_ReturnsTrue(String rfc) {
            assertThat(validator.isValid(rfc, context)).isTrue();
        }

        @Test
        @DisplayName("should accept RFC with & character")
        void validRfcWithAmpersand() {
            assertThat(validator.isValid("&A&L850101XXA", context)).isTrue();
        }

        @Test
        @DisplayName("should accept lowercase letters (validator normalizes to uppercase internally)")
        void lowercaseLetters_ReturnsTrue() {
            assertThat(validator.isValid("goml850101xxa", context)).isTrue();
        }
    }

    @Nested
    @DisplayName("Invalid RFCs")
    class InvalidRfcTests {

        @ParameterizedTest
        @DisplayName("should reject RFC with invalid format")
        @ValueSource(strings = {"", "INVALID123", "SHORT1", "1234567890123", "ABCD12345", "AAAAAA000000AAA"})
        void invalidFormat_ReturnsFalse(String rfc) {
            assertThat(validator.isValid(rfc, context)).isFalse();
        }

        @Test
        @DisplayName("should reject lowercase input whose last character is a refused letter")
        void lowercaseWithRefusedLastCharacter_ReturnsFalse() {
            assertThat(validator.isValid("goml850101xxz", context))
                    .as("the uppercase folding at the top of isValid must not buy a different last position")
                    .isFalse();
        }

        @Test
        @DisplayName("should reject RFC with special characters")
        void specialChars_ReturnsFalse() {
            assertThat(validator.isValid("GOML@50101XXA", context)).isFalse();
        }

        @Test
        @DisplayName("should reject RFC with spaces")
        void spaces_ReturnsFalse() {
            assertThat(validator.isValid("GOML 850101 XXA", context)).isFalse();
        }

        @Test
        @DisplayName("should reject RFC with fewer than 12 characters")
        void tooShort_ReturnsFalse() {
            assertThat(validator.isValid("ABC850101AB", context)).isFalse();
        }

        @Test
        @DisplayName("should reject RFC with more than 13 characters")
        void tooLong_ReturnsFalse() {
            assertThat(validator.isValid("GOML850101XXAA", context)).isFalse();
        }

        @Test
        @DisplayName("should reject RFC with non-numeric date portion")
        void nonNumericDate_ReturnsFalse() {
            assertThat(validator.isValid("GOMLABCD01XXA", context)).isFalse();
        }
    }
}
