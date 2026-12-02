package com.lifecontrol.api.salesorder.service;

import java.security.SecureRandom;
import java.util.Base64;

/**
 * The credential a printed ticket carries, so a customer can claim the sale without a session
 * (S5 of {@code odd/tasks/sale-receiver-at-issue.md}, T4a).
 *
 * <p><b>Why this is a named helper and not one line in the service.</b> The value has one shape and it is stated in
 * three places that must agree — the column's width ({@code V116}: {@code VARCHAR(43)}), the alphabet a reader may
 * assume, and the generator. Keeping them in one class means a change of width is a change here and in a migration,
 * never two call sites that drifted apart.</p>
 *
 * <p><b>32 bytes, base64url, no padding.</b> 32 random bytes are 256 bits of entropy, and base64url renders them as
 * exactly {@code ceil(32 * 4 / 3) = 43} characters from {@code A-Z a-z 0-9 - _} — an alphabet that survives a URL
 * path segment, a QR code and a printed line without escaping. No padding, because {@code =} is the one character of
 * the encoding that a ticket does not need and a path segment would have to escape.</p>
 *
 * <p><b>What this class does not promise.</b> It generates a fresh value per call and nothing else: uniqueness
 * inside a company is the partial index's ({@code uq_sales_orders_company_claim_token}), because two transactions
 * can always generate the same value and only the database can refuse the second. And the value is <b>not</b> hashed
 * before it is stored — a reprinted ticket must show the same token (see {@code V116}'s header for that trade-off and
 * its limit).</p>
 */
public final class ClaimToken {

    /** 32 random bytes = 256 bits, which is what "non-guessable" means for a printed credential. */
    public static final int SECRET_BYTES = 32;

    /** The width of {@code sales_orders.claim_token}: what {@link #SECRET_BYTES} renders to, in characters. */
    public static final int LENGTH = 43;

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();

    private ClaimToken() {}

    /**
     * A fresh token: {@link #LENGTH} characters of base64url, from {@link #SECRET_BYTES} bytes no two calls share.
     *
     * <p>One {@link SecureRandom} for the JVM, which is thread-safe by contract — a generator per call would be the
     * same entropy through a second reseed, and a non-cryptographic one would be the defect this class exists to
     * avoid.</p>
     */
    public static String generate() {
        var secret = new byte[SECRET_BYTES];
        RANDOM.nextBytes(secret);
        return ENCODER.encodeToString(secret);
    }
}
