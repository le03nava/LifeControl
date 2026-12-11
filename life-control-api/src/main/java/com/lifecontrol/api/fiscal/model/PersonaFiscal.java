package com.lifecontrol.api.fiscal.model;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * The type of person an RFC declares — the half of the pair the stamping authority validates that this tree can
 * state without asking anybody (S2 of {@code odd/tasks/fiscal-regimen-person-type.md}, decision D2).
 *
 * <p><b>Why this exists at all.</b> The authority refuses a CFDI whose {@code RegimenFiscal} does not correspond
 * to the RFC's person type ({@code 301 [Error #CFDI40141] La clave del campo RegimenFiscal debe corresponder con
 * el tipo de persona (fisica o moral)}, {@code L2} of that record). Until this enum existed the tree validated only
 * that the code was <b>in</b> the catalogue, never that it <b>applied</b>, so a mismatched profile saved and the
 * first detector was the PAC, after the draft already existed (issue #1109). The other half is
 * {@link RegimenFiscal.Aplica}, declared beside the code it belongs to.</p>
 *
 * <p><b>Why the RFC's length and nothing else.</b> The authority's rule is exactly a count: a twelve-character RFC
 * is a persona moral and a thirteen-character one is a persona física. That covers the two generic RFCs
 * ({@code XAXX010101000}, {@code XEXX010101000}) with no branch, because both are thirteen characters — and it
 * keeps this rule and the catalogue's own "public in general" regime ({@code 616}, physical persons only) in
 * agreement. A length that states no type derives nothing on purpose: a malformed RFC is its own defect and
 * {@code @ValidRFC} already refuses it at the boundary, so inventing a type here would refuse profiles that save
 * today ({@code S4}). The clearest illustration is a fixture of this very module,
 * {@code FiscalDocumentSeed}, whose issuer RFC is eleven characters: it states no type, this enum derives none,
 * and the pair rule stays silent — which is correct, because the authority would answer an eleven-character RFC
 * with a shape error, not with a regime mismatch.</p>
 *
 * <p><b>Why not {@code companies.tipo_persona_id}.</b> That column is a free {@code INTEGER} (1 to 5 by the
 * request's own bound) with no catalogue table and no rule connecting it to the RFC, so it is a second, unvalidated
 * answer to the same question. The RFC is the value a CFDI states and the value the authority counts, so the type
 * derived from it cannot disagree with the document it is validating.</p>
 */
public enum PersonaFiscal {

    /**
     * Thirteen characters: four letters, six digits and three of homoclave — a physical person's RFC.
     *
     * <p>The two generic RFCs are of this type by the same count, which is why no constant and no branch exists for
     * "público en general".</p>
     */
    FISICA("persona física", "personas físicas", 13),

    /** Twelve characters: three letters, six digits and three of homoclave — a moral person's RFC. */
    MORAL("persona moral", "personas morales", 12);

    /** One RFC length per type, so the count the authority applies lives beside the type it declares. */
    private static final Map<Integer, PersonaFiscal> BY_RFC_LENGTH = byRfcLength();

    private static Map<Integer, PersonaFiscal> byRfcLength() {
        var lengths = new LinkedHashMap<Integer, PersonaFiscal>();
        for (var type : values()) {
            lengths.put(type.rfcLength, type);
        }
        return Collections.unmodifiableMap(lengths);
    }

    private final String label;

    private final String labelPlural;

    private final int rfcLength;

    PersonaFiscal(String label, String labelPlural, int rfcLength) {
        this.label = label;
        this.labelPlural = labelPlural;
        this.rfcLength = rfcLength;
    }

    /**
     * The person type an RFC declares.
     *
     * <p><b>Exact length, nothing else.</b> No trimming, no case folding, no format check: the boundary validates
     * the shape with {@code @ValidRFC}, and this question is about the two counts the authority distinguishes. A
     * padded value is therefore not a twelve-character RFC, which matches the tree's refusal to normalize a stored
     * RFC into a second spelling.</p>
     *
     * @param rfc the RFC as the profile holds it, or {@code null}
     * @return the type the length declares, or empty when the length declares none
     */
    public static Optional<PersonaFiscal> ofRfc(String rfc) {
        if (rfc == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(BY_RFC_LENGTH.get(rfc.length()));
    }

    /**
     * The type as a refusal names it to a human — {@code persona física}, {@code persona moral}.
     *
     * <p>It lives here and not in the two exceptions because the sentence has to read the same from the issuer's
     * profile and from the receiver's, and two copies of one label is how a 400 starts disagreeing with itself.</p>
     */
    public String label() {
        return label;
    }

    /**
     * The type as a rule names the group it applies to — {@code personas físicas}, {@code personas morales}.
     *
     * <p>Used by the refusal to say what the regime <b>does</b> apply to, which is the other half of naming the
     * mismatch: "601 applies only to personas morales, and the RFC declares a persona física".</p>
     */
    public String labelPlural() {
        return labelPlural;
    }

    /**
     * The RFC length this type is declared by — twelve or thirteen.
     *
     * <p>Exposed because it is the rule and not an implementation detail: a test reads it, and a count written a
     * second time elsewhere could disagree with the one {@link #ofRfc(String)} applies.</p>
     */
    public int rfcLength() {
        return rfcLength;
    }
}
