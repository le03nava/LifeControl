package com.lifecontrol.api.salesorder.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.lifecontrol.api.salesorder.config.TicketProperties;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The image and the URL, read back from each other: what {@code ClaimQrSvg} renders is what a reader gets.
 *
 * <p><b>Why the payload is decoded and not compared as bytes.</b> The endpoint's HTTP suite pins the module grid and
 * that the image is a function of the sale, but neither of those can tell one payload from another: the same grid
 * with the company id replaced by the sale's id is the same shape, the same size and just as deterministic. The one
 * thing that separates them is what a reader answers, so this class asks the reader — {@code zxing}'s own — and
 * compares the string with the one {@link TicketProperties#claimUrlOf} builds.</p>
 *
 * <p><b>What a failure here means.</b> The two halves of {@code T8} that have to agree are the image and the path the
 * customer's browser opens. A QR that decodes to something else is a ticket printed with a code that opens the wrong
 * page — the failure the record calls a printed fact, and the reason this is asserted verbatim rather than by shape.
 * The endpoint's own suite makes the same read of the bytes it served, so a controller wired to the wrong identifier
 * fails there; this class fails when the renderer itself stops being faithful to its payload.</p>
 */
@DisplayName("ClaimQrSvg — the image a reader gets back")
class ClaimQrSvgTest {

    /** A company id, fixed so the expected URL is literally readable in the assertion below. */
    private static final UUID COMPANY_ID = UUID.fromString("6f1a4f5e-2f7e-4b6c-8f2a-1d3b5c7e9a0f");

    /** A token of the width {@code V116} states; its value is irrelevant to the shape and to the decode. */
    private static final String CLAIM_TOKEN = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";

    /** The deployment's public page, as a host reserved for examples (RFC 2606). */
    private static final String BASE_URL = "https://factura.example.test";

    @Test
    @DisplayName("should render a QR that decodes to the claim URL the contract names, company id included")
    void render_DecodesToTheClaimUrl() {
        var properties = new TicketProperties(BASE_URL);
        var payload = properties.claimUrlOf(COMPANY_ID, CLAIM_TOKEN);

        var decoded = ClaimQrProbe.payloadOf(ClaimQrSvg.render(payload));

        assertThat(decoded)
                .as("the QR's payload is the URL the contract names, character for character")
                .isEqualTo("https://factura.example.test/factura/6f1a4f5e-2f7e-4b6c-8f2a-1d3b5c7e9a0f/"
                        + "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa");
        assertThat(decoded)
                .as("the company id is in the path, so a reader can only claim this sale inside its tenant")
                .contains("/factura/" + COMPANY_ID + "/");
    }
}
