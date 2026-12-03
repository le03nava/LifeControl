package com.lifecontrol.api.salesorder.config;

import java.util.Objects;
import java.util.UUID;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * The printed ticket's configuration: the public page a claimed sale is opened at, and nothing else.
 *
 * <p>Prefix: {@code app.ticket}. Supplied by {@code application.properties} as
 * {@code app.ticket.public-base-url=${TICKET_PUBLIC_BASE_URL:}} — <b>blank by default</b>, the same shape
 * {@code app.fiscal.*} uses, with the default in the properties file and no Java-side fallback URL.</p>
 *
 * <p><b>Why blank is the default and not a placeholder.</b> A QR is a promise that the URL it encodes opens
 * something. A deployment that has no public claim page yet — every deployment today, since {@code T4b} of
 * {@code odd/tasks/sale-receiver-at-issue.md} is deferred — would otherwise print a code pointing at a host that
 * answers nothing, and nobody would report it: the ticket is handed over and the customer discovers it later.
 * Blank therefore means "this deployment has no public page", the QR endpoint answers {@code 404}, and the ticket
 * prints without the claim block. Silence is the honest answer where a dead link is the alternative.</p>
 *
 * <p><b>Why the URL shape lives here and not in the client.</b> The record's contract ({@code T8}) states it: the
 * caller never states the URL, so a QR can never point somewhere the server did not choose. {@link #claimUrlOf}
 * is the one place the base URL and the sale's two identifiers are joined, which is also what makes changing the
 * shape a change here and nowhere else.</p>
 *
 * <p><b>What this record does not promise.</b> It does not validate that the value is an absolute {@code http(s)}
 * URL: a typo produces a QR that opens nothing, and refusing the boot for it is a decision this slice does not
 * take. It also does not know whether the page behind the URL exists — nothing on this side can know that.</p>
 *
 * @param publicBaseUrl the public origin the ticket's QR opens, without a trailing slash; blank when this
 *     deployment serves no public page, which is the shipped default and the state the endpoint answers
 *     {@code 404} for
 */
@ConfigurationProperties(prefix = "app.ticket")
public record TicketProperties(String publicBaseUrl) {

    /** The path segment the public page is served at, stated once so the shape cannot drift between places. */
    private static final String CLAIM_PATH = "/factura";

    /**
     * Normalizes what the properties file supplied, so every read of this record sees one shape.
     *
     * <p>Three values arrive as the same answer: absent ({@code null}, a properties file with no line), empty (the
     * shipped {@code ${TICKET_PUBLIC_BASE_URL:}} default) and blank (whitespace, which is a typo and not a
     * configuration). All three become the empty string, which {@link #isPresent()} reads as "no public page".</p>
     *
     * <p>Trailing slashes are stripped, because the concatenation below states its own: a configured
     * {@code https://host/} would otherwise render {@code https://host//factura/…} — a URL that resolves
     * differently from the one the operator wrote, and that a QR reader would faithfully reproduce.</p>
     *
     * @param publicBaseUrl the value as bound, which may be null, empty or blank
     */
    public TicketProperties {
        publicBaseUrl = normalize(publicBaseUrl);
    }

    /** Whether this deployment serves a public claim page, and therefore whether a ticket carries a QR at all. */
    public boolean isPresent() {
        return !publicBaseUrl.isEmpty();
    }

    /**
     * The URL a ticket's QR encodes: this deployment's public base URL plus the sale's company and token.
     *
     * <p>It is derived from the sale and never from the caller, which is what makes the credential in the path the
     * only thing a reader needs. The company is in the path because {@code L9} of the record has the unauthenticated
     * claim resolve the token inside a tenant: a token alone would have to be searched across every company, and a
     * token that resolved anywhere would make the company decorative.</p>
     *
     * @param companyId the company that owns the sale, as the sale's row states it
     * @param claimToken the sale's claim token, {@code 43} characters of base64url
     * @return the absolute URL the QR encodes
     * @throws NullPointerException when either identifier is null: an absent company or token would render a URL
     *     that resolves to something else, so it is refused here instead of printed
     */
    public String claimUrlOf(UUID companyId, String claimToken) {
        return publicBaseUrl + CLAIM_PATH + "/" + Objects.requireNonNull(companyId, "companyId") + "/"
                + Objects.requireNonNull(claimToken, "claimToken");
    }

    private static String normalize(String raw) {
        if (raw == null) {
            return "";
        }
        var trimmed = raw.trim();
        var end = trimmed.length();
        while (end > 0 && trimmed.charAt(end - 1) == '/') {
            end--;
        }
        return trimmed.substring(0, end);
    }
}
