package com.lifecontrol.api.fiscal.model;

import static org.assertj.core.api.Assertions.assertThat;

import com.lifecontrol.api.fiscal.model.RegimenFiscal.Aplica;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The applicability of the nineteen {@code c_RegimenFiscal} codes — S1 of
 * {@code odd/tasks/fiscal-regimen-person-type.md} and its decision D1.
 *
 * <p><b>What is asserted, and why a table instead of nineteen assertions.</b> The stamping authority refuses a
 * CFDI whose {@code RegimenFiscal} does not correspond to the RFC's person type (issue #1109, {@code L2} of the
 * record), so every code declares what it applies to and all nineteen declarations have to be right. A table
 * copied cell for cell from {@code L3} is the only shape that can be checked against the record by reading it,
 * and it pins the <b>enumeration</b> against the <b>catalogue</b> in both directions: a code the table names and
 * the enum lost fails {@link #theTableAndTheEnumerationNameTheSameCodes()}, and a value the enum holds and the
 * table does not fails {@link #everyCodeAnswersBothPersonTypes()}.</p>
 *
 * <p><b>Why the two types are asked separately.</b> {@link Aplica} is a state, not two booleans (D1), so the
 * interesting assertion is not "601 is MORAL" but "601 answers no for física and yes for moral", which is exactly
 * the question the guard asks. Reading the state back ({@link RegimenFiscal#aplica()}) would pass while the
 * predicate answered backwards, so both are asserted.</p>
 */
@DisplayName("Every c_RegimenFiscal code states the person types it applies to")
class RegimenFiscalTest {

    /**
     * The catalogue's table, copied from {@code L3} of {@code odd/tasks/fiscal-regimen-person-type.md} in the
     * order the enumeration declares its constants: a row missing here or there is the drift this test exists to
     * catch.
     */
    private static final Map<String, Aplica> CATALOG = catalog();

    private static Map<String, Aplica> catalog() {
        var table = new LinkedHashMap<String, Aplica>();
        // Moral-only: the two regimes of personas morales, and the four that only a moral person can hold.
        table.put("601", Aplica.MORAL);
        table.put("603", Aplica.MORAL);
        // Física-only: eleven codes.
        table.put("605", Aplica.FISICA);
        table.put("606", Aplica.FISICA);
        table.put("607", Aplica.FISICA);
        table.put("608", Aplica.FISICA);
        // Both: the foreign resident without a permanent establishment and RESICO.
        table.put("610", Aplica.AMBAS);
        table.put("611", Aplica.FISICA);
        table.put("612", Aplica.FISICA);
        table.put("614", Aplica.FISICA);
        table.put("615", Aplica.FISICA);
        table.put("616", Aplica.FISICA);
        table.put("620", Aplica.MORAL);
        table.put("621", Aplica.FISICA);
        table.put("622", Aplica.MORAL);
        table.put("623", Aplica.MORAL);
        table.put("624", Aplica.MORAL);
        table.put("625", Aplica.FISICA);
        table.put("626", Aplica.AMBAS);
        // Insertion order is the enumeration's declaration order, and `Map.copyOf` would drop it.
        return Collections.unmodifiableMap(table);
    }

    @Test
    @DisplayName("the catalogue's table and the enumeration name the same nineteen codes")
    void theTableAndTheEnumerationNameTheSameCodes() {
        assertThat(CATALOG)
                .as("L3 of odd/tasks/fiscal-regimen-person-type.md states one applicability per code")
                .hasSize(19);
        assertThat(RegimenFiscal.values())
                .as("the enumeration that mirrors ck_companies_regimen_fiscal and ck_customers_regimen_fiscal "
                        + "carries the same number of codes")
                .hasSize(19);
        assertThat(RegimenFiscal.codes())
                .as("a code one of the two lists has and the other lost is the drift that refuses a legal profile")
                .containsExactlyElementsOf(CATALOG.keySet());
    }

    @Test
    @DisplayName("every code answers both person types exactly as the catalogue states")
    void everyCodeAnswersBothPersonTypes() {
        for (var regime : RegimenFiscal.values()) {
            var expected = CATALOG.get(regime.code());

            assertThat(regime.aplica())
                    .as("%s states the applicability L3 gives it", regime.code())
                    .isEqualTo(expected);

            assertThat(regime.aplicaA(PersonaFiscal.FISICA))
                    .as("%s (%s) applies to a persona física", regime.code(), expected)
                    .isEqualTo(expected != Aplica.MORAL);

            assertThat(regime.aplicaA(PersonaFiscal.MORAL))
                    .as("%s (%s) applies to a persona moral", regime.code(), expected)
                    .isEqualTo(expected != Aplica.FISICA);
        }
    }

    @Test
    @DisplayName("610 and 626 are the only codes of the catalogue that apply to both person types")
    void onlyTheTwoCodesApplyToBothPersonTypes() {
        var both = Arrays.stream(RegimenFiscal.values())
                .filter(regime -> regime.aplicaA(PersonaFiscal.FISICA) && regime.aplicaA(PersonaFiscal.MORAL))
                .toList();

        assertThat(both)
                .as("the whole catalogue was re-checked against both sources and exactly two codes apply to "
                        + "both: the foreign resident without a permanent establishment and RESICO")
                .extracting(RegimenFiscal::code)
                .containsExactly("610", "626");

        assertThat(both)
                .as("and both are the AMBAS state, which is why the applicability is one enum and not two flags")
                .extracting(RegimenFiscal::aplica)
                .containsOnly(Aplica.AMBAS);
    }
}
