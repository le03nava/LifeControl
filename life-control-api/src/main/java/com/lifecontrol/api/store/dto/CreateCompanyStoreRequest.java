package com.lifecontrol.api.store.dto;

import com.lifecontrol.api.common.address.dto.AddressRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record CreateCompanyStoreRequest(
        @NotBlank(message = "storeName is required") @Size(max = 255)
        String storeName,

        @Email @Size(max = 255) String email,
        @Size(max = 50) String phoneNumber,
        @Valid AddressRequest address,

        /**
         * The store's own place of issue — five digits — or {@code null} to fall back to the company's
         * fiscal postal code. A blank value is normalized to {@code null}; any other shape is refused here
         * with a 400 that names this field instead of reaching {@code ck_company_stores_fiscal_zip_code}.
         */
        @Pattern(regexp = "\\d{5}", message = "fiscalZipCode must be five digits (SAT postal code)")
        String fiscalZipCode) {

    public CreateCompanyStoreRequest {
        if (fiscalZipCode != null && fiscalZipCode.isBlank()) {
            fiscalZipCode = null;
        }
    }

    /** Backward-compatible construction without a fiscal zip code, equivalent to passing {@code null}. */
    public CreateCompanyStoreRequest(String storeName, String email, String phoneNumber, AddressRequest address) {
        this(storeName, email, phoneNumber, address, null);
    }
}
