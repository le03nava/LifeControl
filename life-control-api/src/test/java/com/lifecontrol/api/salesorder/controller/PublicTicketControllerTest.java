package com.lifecontrol.api.salesorder.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.lifecontrol.api.exception.GlobalExceptionHandler;
import com.lifecontrol.api.salesorder.service.PublicTicketInvoicingService;
import com.lifecontrol.api.salesorder.service.PublicTicketService;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * The one boundary that binds {@code FiscalReceiverRequest} — {@code S2} of
 * {@code odd/tasks/rfc-homoclave-last-character.md}.
 *
 * <p><b>Why a standalone slice and not the Postgres suite.</b> The question is bean validation's: does a body whose
 * RFC ends in a letter other than {@code A} reach the handler at all. {@code @Valid} answers it before the service,
 * so the two collaborators are mocks and "no row was written" is stated as "the service was never asked" — the
 * strongest form the answer takes, because a row written later by this entry would first have to be asked for.
 * The Postgres entry ({@code PublicTicketInvoicingHttpIntegrationTest}) keeps proving what the sale and the
 * document do; this class proves only what the shape refuses.</p>
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("PublicTicketController Tests")
class PublicTicketControllerTest {

    private static final String BASE_URL = "/api/public/companies/{companyId}/tickets/{token}";

    private static final String TOKEN = "A".repeat(43);

    private MockMvc mockMvc;

    @Mock
    private PublicTicketService publicTicketService;

    @Mock
    private PublicTicketInvoicingService publicTicketInvoicingService;

    @InjectMocks
    private PublicTicketController publicTicketController;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(publicTicketController)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Nested
    @DisplayName("S2 — FiscalReceiverRequest refuses an RFC the authority refuses")
    class RfcRefusalTests {

        @Test
        @DisplayName("a receiver whose RFC ends in Z is a 400 that names rfc, and the entry is never asked")
        void aReceiverEndingInZIsRefusedByName() throws Exception {
            var receiver = "{\"rfc\":\"GOML850101XXZ\",\"legalName\":\"Gómez López Juan\","
                    + "\"regimenFiscal\":\"605\",\"fiscalZipCode\":\"01000\",\"defaultUsoCfdi\":\"G03\"}";

            mockMvc.perform(post(BASE_URL, UUID.randomUUID(), TOKEN)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(receiver))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.status").value(400))
                    .andExpect(jsonPath("$.message").value("Validation failed"))
                    .andExpect(jsonPath("$.errors.rfc").exists());

            verify(publicTicketInvoicingService, never()).invoiceTicket(any(), any(), any());
        }

        @Test
        @DisplayName("the same receiver ending in A reaches the entry, so the refusal is the last position alone")
        void aReceiverEndingInAReachesTheEntry() throws Exception {
            var receiver = "{\"rfc\":\"GOML850101XXA\",\"legalName\":\"Gómez López Juan\","
                    + "\"regimenFiscal\":\"605\",\"fiscalZipCode\":\"01000\",\"defaultUsoCfdi\":\"G03\"}";

            mockMvc.perform(post(BASE_URL, UUID.randomUUID(), TOKEN)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(receiver))
                    .andExpect(status().isNotFound());

            verify(publicTicketInvoicingService).invoiceTicket(any(), any(), any());
        }
    }
}
