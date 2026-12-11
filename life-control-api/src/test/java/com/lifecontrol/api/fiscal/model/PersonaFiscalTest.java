package com.lifecontrol.api.fiscal.model;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The person type an RFC declares — S2 of {@code odd/tasks/fiscal-regimen-person-type.md} and its decision D2.
 *
 * <p><b>Why the length is the whole rule.</b> The stamping authority's applicability is a count: a twelve-character
 * RFC is a persona moral and a thirteen-character one is a persona física. The two generic RFCs
 * ({@code XAXX010101000}, {@code XEXX010101000}) are thirteen characters, so "público en general" falls out of the
 * same rule without a branch — asserting them here is what keeps somebody from adding that branch later. A length
 * that states no type derives nothing, because a malformed RFC is its own defect: {@code @ValidRFC} refuses it at
 * the boundary, and deriving a type from a length nobody defined would refuse profiles that save today (S4).</p>
 */
@DisplayName("The person type an RFC declares is its length")
class PersonaFiscalTest {

    /** A twelve-character RFC: three letters, six digits, three of homoclave. */
    private static final String MORAL_RFC = "CFI010101AB1";

    /** A thirteen-character RFC: four letters, six digits, three of homoclave. */
    private static final String PHYSICAL_RFC = "CFIS010101AB1";

    @Test
    @DisplayName("twelve characters is a persona moral and thirteen is a persona física")
    void theLengthStatesThePersonType() {
        assertThat(PersonaFiscal.ofRfc(MORAL_RFC))
                .as("three letters of first block are a moral person's RFC")
                .contains(PersonaFiscal.MORAL);
        assertThat(PersonaFiscal.ofRfc(PHYSICAL_RFC))
                .as("four letters of first block are a physical person's RFC")
                .contains(PersonaFiscal.FISICA);

        assertThat(PersonaFiscal.FISICA.rfcLength())
                .as("the count the authority applies is declared beside the type it names, so the rule has one copy")
                .isEqualTo(13);
        assertThat(PersonaFiscal.MORAL.rfcLength()).isEqualTo(12);
    }

    @Test
    @DisplayName("the two generic RFCs are physical persons because they are thirteen characters, with no branch")
    void theGenericRfcsDeriveTheirTypeFromTheSameRule() {
        assertThat(PersonaFiscal.ofRfc("XAXX010101000"))
                .as("the generic RFC a stamp states for the public in general is a physical person by length, so "
                        + "the catalogue's 616 rule and the authority's length rule agree without a special case")
                .contains(PersonaFiscal.FISICA);
        assertThat(PersonaFiscal.ofRfc("XEXX010101000"))
                .as("the foreign generic RFC is thirteen characters too")
                .contains(PersonaFiscal.FISICA);
    }

    @Test
    @DisplayName("a length that states no type derives nothing instead of acquiring a refusal")
    void aLengthThatStatesNoTypeDerivesNothing() {
        assertThat(PersonaFiscal.ofRfc(null))
                .as("a customer with no fiscal profile has no RFC at all")
                .isEmpty();
        assertThat(PersonaFiscal.ofRfc(""))
                .as("an empty value is not a length of twelve or thirteen")
                .isEmpty();
        assertThat(PersonaFiscal.ofRfc("   "))
                .as("blank is not a type either, and the boundary collapses it to null before this question")
                .isEmpty();
        assertThat(PersonaFiscal.ofRfc(MORAL_RFC.substring(0, 11)))
                .as("eleven characters state no type: deriving one would refuse profiles that save today (S4)")
                .isEmpty();
        assertThat(PersonaFiscal.ofRfc(PHYSICAL_RFC + "9"))
                .as("fourteen characters state no type for the same reason")
                .isEmpty();
    }
}
