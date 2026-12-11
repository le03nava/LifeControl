package com.lifecontrol.api.fiscal.model;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;

/**
 * The closed vocabulary of the issuer's fiscal regime — SAT's {@code c_RegimenFiscal} catalog, as the one
 * fact {@code companies.regimen_fiscal} may hold (S1 of {@code odd/tasks/cfdi-fiscal-document.md},
 * {@code V102__company_fiscal_identity.sql}).
 *
 * <p><b>Why this vocabulary is not the issuer's.</b> It was {@code com.lifecontrol.api.company.model} while the
 * issuer was its only user. {@code odd/tasks/cfdi-fiscal-document.md} decision L8(a) moved it here, to
 * {@code com.lifecontrol.api.fiscal.model}, because the receiver's fiscal profile
 * ({@code customers.regimen_fiscal}, {@code V107}) reads <b>the same</b> catalog: two copies, one for the issuer
 * and one for the receiver, would be two copies free to drift, and a customer importing
 * {@code company.model} would say the vocabulary belongs to the issuer. The SAT catalog is a fact of the fiscal
 * document, not of a company.</p>
 *
 * <p><b>Why the column stores the code and not this constant's name.</b> {@code companies.regimen_fiscal}
 * is a {@code VARCHAR(3)} holding {@code '601'} — the same shape {@code companies.currency} has, a code
 * string validated against a vocabulary, and deliberately not the {@code @Enumerated} mapping
 * {@link com.lifecontrol.api.product.attribute.model.ProductAttributeKind} uses. The codes are digits, so
 * no Java constant could equal one, and the value an auditor reads in a CFDI is the digit string, not the
 * constant this tree happens to name it by: {@link #code()} is the only spelling that survives the
 * boundary.</p>
 *
 * <p><b>Why the mirror lives in two places and neither may drift.</b> {@code V102} declares a named
 * {@code CHECK} over the same list and this enum states it again, exactly as
 * {@code ProductAttributeKind} mirrors {@code ck_product_attribute_definitions_kind}: the database is the
 * authority for every writer that bypasses the API, and the enum is what lets the API refuse an unknown
 * code with a 400 that names the field instead of a constraint violation that names only the rule.
 * {@code CompanyFiscalIdentityHttpIntegrationTest} pins the two together for the issuer and
 * {@code CustomerFiscalProfileHttpIntegrationTest} for the receiver, each by reading the constraint back.</p>
 *
 * <p><b>Why the codes are not derived from the ADR.</b> Decision 11 of
 * {@code docs/adr/0007-fiscal-document-is-separate.md} refuses to pin catalog values in the ADR: they
 * belong to the authority, and a reissue is a migration plus a constant, never a silent acceptance. The
 * list below is the catalog in force when {@code V102} was written; adding a code is a reviewed migration
 * that touches this enum, the {@code CHECK} and nothing else.</p>
 *
 * <p><b>What this vocabulary deliberately does not contain.</b> The {@code RENAPO}-era codes
 * ({@code 600}/{@code 602}/{@code 604}/{@code 609}/{@code 613}) were retired by the authority and are not
 * re-admitted here, and no code outside the catalog is invented to represent "not declared": the column is
 * <b>nullable</b>, and {@code NULL} is the honest way to say an issuer has not declared its regime yet
 * (S1: required to issue, not to sell).</p>
 *
 * <p><b>Why each code also states the person types it applies to.</b> The authority does not stop at "is this code
 * in the catalog": it refuses a CFDI whose regime does not correspond to the RFC's person type
 * ({@code 301 [Error #CFDI40141] …}, S1 of {@code odd/tasks/fiscal-regimen-person-type.md}). This enum is where the
 * catalog is declared — its {@code CHECK} mirror is {@code V102}/{@code V107} — so it is also where the
 * applicability is declared, beside the code it belongs to, and never derived from a description or from a
 * constant's name. The values are the catalog's, copied from {@code L3} of that record and pinned in both
 * directions by {@code RegimenFiscalTest}. {@link Aplica#AMBAS} exists because two codes ({@code 610} and
 * {@code 626}) apply to both types: "both" is a state, and two booleans would be two facts free to contradict
 * each other.</p>
 *
 * <p><b>What the applicability is not for.</b> It says nothing about issuing: a regime with no RFC on the profile
 * is still a valid state, because the regime is required to issue and not to sell, and the pair is only judged when
 * both facts are present. A writer that bypasses the API is not caught here either — the {@code CHECK} enforces the
 * vocabulary, and the mismatch is an API rule the authority answers at stamp time.</p>
 */
public enum RegimenFiscal {

    /** {@code 601} — General de Ley Personas Morales. */
    GENERAL_DE_LEY_PERSONAS_MORALES("601", Aplica.MORAL),

    /** {@code 603} — Personas Morales con Fines no Lucrativos. */
    PERSONAS_MORALES_CON_FINES_NO_LUCRATIVOS("603", Aplica.MORAL),

    /** {@code 605} — Sueldos y Salarios e Ingresos Asimilados a Salarios. */
    SUELDOS_Y_SALARIOS_E_INGRESOS_ASIMILADOS("605", Aplica.FISICA),

    /** {@code 606} — Arrendamiento. */
    ARRENDAMIENTO("606", Aplica.FISICA),

    /** {@code 607} — Régimen de Enajenación o Adquisición de Bienes. */
    ENAJENACION_O_ADQUISICION_DE_BIENES("607", Aplica.FISICA),

    /** {@code 608} — Demás ingresos. */
    DEMAS_INGRESOS("608", Aplica.FISICA),

    /** {@code 610} — Residentes en el Extranjero sin Establecimiento Permanente en México. */
    RESIDENTES_EN_EL_EXTRANJERO_SIN_ESTABLECIMIENTO_PERMANENTE("610", Aplica.AMBAS),

    /** {@code 611} — Ingresos por Dividendos (socios y accionistas). */
    INGRESOS_POR_DIVIDENDOS("611", Aplica.FISICA),

    /** {@code 612} — Personas Físicas con Actividades Empresariales y Profesionales. */
    PERSONAS_FISICAS_CON_ACTIVIDADES_EMPRESARIALES_Y_PROFESIONALES("612", Aplica.FISICA),

    /** {@code 614} — Ingresos por intereses. */
    INGRESOS_POR_INTERESES("614", Aplica.FISICA),

    /** {@code 615} — Régimen de los ingresos por obtención de premios. */
    INGRESOS_POR_OBTENCION_DE_PREMIOS("615", Aplica.FISICA),

    /** {@code 616} — Sin obligaciones fiscales. */
    SIN_OBLIGACIONES_FISCALES("616", Aplica.FISICA),

    /** {@code 620} — Sociedades Cooperativas de Producción que optan por diferir sus ingresos. */
    SOCIEDADES_COOPERATIVAS_DE_PRODUCCION("620", Aplica.MORAL),

    /** {@code 621} — Incorporación Fiscal. */
    INCORPORACION_FISCAL("621", Aplica.FISICA),

    /** {@code 622} — Actividades Agrícolas, Ganaderas, Silvícolas y Pesqueras. */
    ACTIVIDADES_AGRICOLAS_GANADERAS_SILVICOLAS_Y_PESQUERAS("622", Aplica.MORAL),

    /** {@code 623} — Opcional para Grupos de Sociedades. */
    OPCIONAL_PARA_GRUPOS_DE_SOCIEDADES("623", Aplica.MORAL),

    /** {@code 624} — Coordinados. */
    COORDINADOS("624", Aplica.MORAL),

    /** {@code 625} — Actividades Empresariales con ingresos a través de Plataformas Tecnológicas. */
    ACTIVIDADES_EMPRESARIALES_POR_PLATAFORMAS_TECNOLOGICAS("625", Aplica.FISICA),

    /** {@code 626} — Régimen Simplificado de Confianza (RESICO). */
    REGIMEN_SIMPLIFICADO_DE_CONFIANZA("626", Aplica.AMBAS);

    /**
     * The person types a regime applies to, as the catalog states them: one type or both.
     *
     * <p>A nested state instead of two booleans (decision D1): {@code 610} and {@code 626} apply to both, and
     * "both" is one fact a reviewer can check against the catalog, while two independent flags would be two facts
     * that can disagree.</p>
     */
    public enum Aplica {
        /** Only a persona física may declare it. */
        FISICA,

        /** Only a persona moral may declare it. */
        MORAL,

        /** Either type may declare it. */
        AMBAS
    }

    private final String code;

    private final Aplica aplica;

    RegimenFiscal(String code, Aplica aplica) {
        this.code = code;
        this.aplica = aplica;
    }

    /**
     * The SAT code this regime is declared by — the value {@code companies.regimen_fiscal} and
     * {@code customers.regimen_fiscal} store and a CFDI states.
     */
    public String code() {
        return code;
    }

    /** The person types this regime applies to, as the catalog states them. */
    public Aplica aplica() {
        return aplica;
    }

    /**
     * Whether this regime may be declared by the person type an RFC states — the question the stamping authority
     * answers with {@code CFDI40141}, asked before the profile is written instead of after a draft exists.
     *
     * <p>The caller always states a type: {@link PersonaFiscal#ofRfc(String)} answers it as an {@code Optional}, so
     * "no type declared" never reaches this predicate and is handled one level up, where the pair rule lives.</p>
     *
     * @param personaFiscal the type the RFC declares
     * @return {@code true} when the regime applies to that type
     */
    public boolean aplicaA(PersonaFiscal personaFiscal) {
        return switch (aplica) {
            case AMBAS -> true;
            case FISICA -> personaFiscal == PersonaFiscal.FISICA;
            case MORAL -> personaFiscal == PersonaFiscal.MORAL;
        };
    }

    /**
     * Resolves a stored or requested code to its constant.
     *
     * <p><b>Exact match, no trimming.</b> A padded {@code "601 "} is not the code the authority issues, and
     * the {@code CHECK} on the column refuses it; accepting it here would make the API the only writer that
     * can store a form the schema refuses, which is the divergence the mirror exists to prevent. Callers
     * normalize blank to {@code null} <b>before</b> asking, because {@code null} is the absent value and an
     * empty string is not a regime.</p>
     *
     * @param code the code a caller stated; {@code null} yields an empty result, since the column admits
     *     {@code NULL}
     * @return the matching constant, or empty when the code is not in the catalog
     */
    public static Optional<RegimenFiscal> fromCode(String code) {
        if (code == null) {
            return Optional.empty();
        }
        return Arrays.stream(values())
                .filter(regime -> regime.code.equals(code))
                .findFirst();
    }

    /**
     * The vocabulary, in declaration order: what a refusal names and what {@code V102}'s {@code CHECK}
     * states, in one place.
     */
    public static List<String> codes() {
        return Arrays.stream(values()).map(RegimenFiscal::code).toList();
    }
}
