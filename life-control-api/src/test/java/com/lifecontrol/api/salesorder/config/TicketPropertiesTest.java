package com.lifecontrol.api.salesorder.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The URL shape the printed ticket's QR encodes, which is the half of {@code T8} two surfaces have to agree on.
 *
 * <p><b>Why this exists next to the HTTP cases.</b> The endpoint's suite pins that the rendering is a QR and that it
 * is a function of the sale, because reading the payload back out of the image would need a second decoder. That
 * leaves the path itself unproven: an endpoint that encoded {@code /ticket/{token}} would satisfy every one of those
 * cases. The shape is the one thing the record calls a printed fact — changing it invalidates every ticket already
 * handed over — so it is asserted here, as an exact string, in the single place that builds it.</p>
 */
@DisplayName("TicketProperties — the printed ticket's public page")
class TicketPropertiesTest {

    /** A company id, fixed so the expected string is literally readable in the assertion below. */
    private static final UUID COMPANY_ID = UUID.fromString("6f1a4f5e-2f7e-4b6c-8f2a-1d3b5c7e9a0f");

    /** A token of the width {@code V116} states; its value is irrelevant to the shape. */
    private static final String CLAIM_TOKEN = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";

    @Test
    @DisplayName("should render the base URL followed by /factura/{companyId}/{claimToken}")
    void claimUrlOf_IsTheBaseUrlPlusTheClaimPath() {
        var properties = new TicketProperties("https://factura.example.test");

        assertThat(properties.claimUrlOf(COMPANY_ID, CLAIM_TOKEN))
                .as("the path is the contract the customer's browser opens, so it is asserted verbatim")
                .isEqualTo("https://factura.example.test/factura/6f1a4f5e-2f7e-4b6c-8f2a-1d3b5c7e9a0f/"
                        + "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa");
    }

    @Test
    @DisplayName("should not double the slash of a base URL configured with its own")
    void claimUrlOf_DoesNotDoubleTheSlash() {
        var withSlash = new TicketProperties("https://factura.example.test/");

        assertThat(withSlash.claimUrlOf(COMPANY_ID, CLAIM_TOKEN))
                .as("a doubled slash resolves to a different path than the one the operator published")
                .isEqualTo(new TicketProperties("https://factura.example.test").claimUrlOf(COMPANY_ID, CLAIM_TOKEN));
    }

    @Test
    @DisplayName("should read an absent, empty or blank base URL as no public page")
    void isPresent_IsFalseWithoutABaseUrl() {
        assertThat(new TicketProperties(null).isPresent())
                .as("a properties file with no such line is not a deployment with a public page")
                .isFalse();
        assertThat(new TicketProperties("").isPresent())
                .as("the shipped default is the empty string")
                .isFalse();
        assertThat(new TicketProperties("   ").isPresent())
                .as("whitespace is a typo, and a QR pointing at nothing is the failure this answers")
                .isFalse();
    }

    @Test
    @DisplayName("should read a configured base URL as a public page")
    void isPresent_IsTrueWhenConfigured() {
        assertThat(new TicketProperties(" https://factura.example.test ").isPresent())
                .as("surrounding whitespace is not a reason to withhold a ticket's claim block")
                .isTrue();
    }
}
