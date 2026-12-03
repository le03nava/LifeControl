package com.lifecontrol.api.salesorder.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.lifecontrol.api.common.state.InvalidStatusTransitionException;
import com.lifecontrol.api.exception.GlobalExceptionHandler;
import com.lifecontrol.api.inventory.exception.InsufficientStockException;
import com.lifecontrol.api.paymentmethod.exception.PaymentMethodNotFoundException;
import com.lifecontrol.api.salesorder.config.TicketProperties;
import com.lifecontrol.api.salesorder.dto.ChargeSalesOrderRequest;
import com.lifecontrol.api.salesorder.dto.SalePaymentRequest;
import com.lifecontrol.api.salesorder.dto.SalePaymentResponse;
import com.lifecontrol.api.salesorder.dto.SalesOrderItemRequest;
import com.lifecontrol.api.salesorder.dto.SalesOrderItemResponse;
import com.lifecontrol.api.salesorder.dto.SalesOrderRequest;
import com.lifecontrol.api.salesorder.dto.SalesOrderResponse;
import com.lifecontrol.api.salesorder.dto.UpdateSalesOrderStatusRequest;
import com.lifecontrol.api.salesorder.exception.InvalidSalesOrderChargeException;
import com.lifecontrol.api.salesorder.exception.SalesOrderAlreadyFinalizedException;
import com.lifecontrol.api.salesorder.exception.SalesOrderItemNotFoundException;
import com.lifecontrol.api.salesorder.exception.SalesOrderNotFoundException;
import com.lifecontrol.api.salesorder.service.SalesOrderService;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableHandlerMethodArgumentResolver;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

@ExtendWith(MockitoExtension.class)
@DisplayName("SalesOrderController Tests")
class SalesOrderControllerTest {

    /**
     * A canned token of the width {@code V116} states (43 characters of base64url). The generator's own shape is
     * proved against a database by {@code SalesOrderIntegrationTest}'s claim-token cases; this slice only maps a
     * response, so a constant is the honest fixture.
     */
    private static final String TEST_CLAIM_TOKEN = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";

    private MockMvc mockMvc;
    private ObjectMapper objectMapper;

    @Mock
    private SalesOrderService salesOrderService;

    /**
     * Built by hand instead of injected, because the second collaborator is a <b>record</b>.
     *
     * <p>{@code TicketProperties} is two fields and a concatenation; a mock of it would make this slice prove a
     * stubbed URL rather than the one the endpoint assembles. Constructing the controller here keeps the real
     * record in the path — with a base URL stated, since a slice that answers {@code 404} for every claim QR request
     * (the blank default) would prove nothing about the mapping.</p>
     */
    private SalesOrderController salesOrderController;

    private SalesOrderResponse testOrderResponse;
    private SalesOrderRequest testOrderRequest;
    private SalesOrderItemResponse testItemResponse;
    private SalesOrderItemRequest testItemRequest;
    private UpdateSalesOrderStatusRequest testStatusRequest;
    private UUID testOrderId;
    private UUID testItemId;
    private UUID testStatusId;
    private UUID testCustomerId;

    @BeforeEach
    void setUp() {
        salesOrderController =
                new SalesOrderController(salesOrderService, new TicketProperties("https://factura.example.test"));
        mockMvc = MockMvcBuilders.standaloneSetup(salesOrderController)
                .setControllerAdvice(new GlobalExceptionHandler())
                .setCustomArgumentResolvers(new PageableHandlerMethodArgumentResolver())
                .build();
        objectMapper = JsonMapper.builder().build();

        testOrderId = UUID.randomUUID();
        testItemId = UUID.randomUUID();
        testStatusId = UUID.randomUUID();
        testCustomerId = UUID.randomUUID();
        var now = LocalDateTime.now();

        testItemResponse = new SalesOrderItemResponse(
                testItemId,
                testOrderId,
                UUID.randomUUID(),
                new BigDecimal("2.00"),
                new BigDecimal("100.00"),
                new BigDecimal("10.00"),
                new BigDecimal("200.00"),
                "NA",
                BigDecimal.ZERO,
                BigDecimal.ZERO,
                new BigDecimal("190.00"),
                "Test Product",
                "Variant-1",
                "Test Product · Variant-1",
                null,
                "MULTI",
                null,
                UUID.randomUUID(),
                "Pending",
                "PENDING",
                now,
                now);

        testOrderResponse = new SalesOrderResponse(
                testOrderId,
                "SO-20260610-00001",
                testCustomerId,
                // 43 characters, the width `V116` states: this slice is a canned response, so the token is a
                // constant and the generator's own shape is proved against a database by the integration suite.
                TEST_CLAIM_TOKEN,
                UUID.randomUUID(),
                UUID.randomUUID(),
                "user123",
                now,
                testStatusId,
                "Draft",
                "DRAFT",
                "MXN",
                BigDecimal.ZERO,
                BigDecimal.ZERO,
                BigDecimal.ZERO,
                BigDecimal.ZERO,
                BigDecimal.ZERO,
                true,
                now,
                now,
                List.of(),
                List.of());

        testOrderRequest = new SalesOrderRequest(testCustomerId, UUID.randomUUID(), UUID.randomUUID(), "user123", null);

        testItemRequest = new SalesOrderItemRequest(
                null,
                UUID.randomUUID(),
                new BigDecimal("2.00"),
                new BigDecimal("100.00"),
                new BigDecimal("10.00"),
                null);

        testStatusRequest = new UpdateSalesOrderStatusRequest(testStatusId);
    }

    // ─────────────────────────────────────────────
    // GET /api/sales-orders
    // ─────────────────────────────────────────────
    @Nested
    @DisplayName("GET /api/sales-orders")
    class GetAllSalesOrdersTests {

        @Test
        @DisplayName("should return 200 with paginated sales orders without search")
        void getAllSalesOrders_Paginated() throws Exception {
            var pageable = PageRequest.of(0, 12);
            var orders = List.of(testOrderResponse);
            var page = new PageImpl<>(orders, pageable, 1);

            when(salesOrderService.getAllSalesOrders(any(Pageable.class), eq(null)))
                    .thenReturn(page);

            mockMvc.perform(get("/api/sales-orders").param("page", "0").param("size", "12"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.content").isArray())
                    .andExpect(jsonPath("$.content[0].id").value(testOrderId.toString()))
                    .andExpect(jsonPath("$.content[0].orderNumber").value("SO-20260610-00001"))
                    .andExpect(jsonPath("$.content[0].statusName").value("Draft"))
                    .andExpect(jsonPath("$.content[0].totalAmount").value(0))
                    .andExpect(jsonPath("$.content[0].enabled").value(true))
                    .andExpect(jsonPath("$.totalElements").value(1))
                    .andExpect(jsonPath("$.totalPages").value(1))
                    .andExpect(jsonPath("$.number").value(0))
                    .andExpect(jsonPath("$.size").value(12));
        }

        @Test
        @DisplayName("should return 200 and filter by search term on orderNumber")
        void getAllSalesOrders_WithSearch() throws Exception {
            var pageable = PageRequest.of(0, 12);
            var orders = List.of(testOrderResponse);
            var page = new PageImpl<>(orders, pageable, 1);

            when(salesOrderService.getAllSalesOrders(any(Pageable.class), eq("SO-20260610")))
                    .thenReturn(page);

            mockMvc.perform(get("/api/sales-orders")
                            .param("page", "0")
                            .param("size", "12")
                            .param("search", "SO-20260610"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.content[0].orderNumber").value("SO-20260610-00001"))
                    .andExpect(jsonPath("$.totalElements").value(1));
        }

        @Test
        @DisplayName("should return 200 with empty page when no sales orders match")
        void getAllSalesOrders_EmptyPage() throws Exception {
            var pageable = PageRequest.of(0, 12);
            var page = new PageImpl<SalesOrderResponse>(List.of(), pageable, 0);

            when(salesOrderService.getAllSalesOrders(any(Pageable.class), eq(null)))
                    .thenReturn(page);

            mockMvc.perform(get("/api/sales-orders").param("page", "0").param("size", "12"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.content").isEmpty())
                    .andExpect(jsonPath("$.totalElements").value(0))
                    .andExpect(jsonPath("$.totalPages").value(0));
        }
    }

    // ─────────────────────────────────────────────
    // GET /api/sales-orders/{id}
    // ─────────────────────────────────────────────
    @Nested
    @DisplayName("GET /api/sales-orders/{id}")
    class GetSalesOrderByIdTests {

        @Test
        @DisplayName("should return 200 with sales order when found")
        void getSalesOrderById_Found_Returns200() throws Exception {
            var responseWithItems = new SalesOrderResponse(
                    testOrderId,
                    "SO-20260610-00001",
                    testOrderResponse.customerId(),
                    testOrderResponse.claimToken(),
                    testOrderResponse.companyStoreId(),
                    testOrderResponse.shiftId(),
                    "user123",
                    testOrderResponse.orderDate(),
                    testStatusId,
                    "Draft",
                    "DRAFT",
                    "MXN",
                    new BigDecimal("180.00"),
                    BigDecimal.ZERO,
                    BigDecimal.ZERO,
                    BigDecimal.ZERO,
                    new BigDecimal("180.00"),
                    true,
                    testOrderResponse.createdAt(),
                    testOrderResponse.updatedAt(),
                    List.of(testItemResponse),
                    List.of());

            when(salesOrderService.getSalesOrderById(testOrderId)).thenReturn(responseWithItems);

            mockMvc.perform(get("/api/sales-orders/{id}", testOrderId))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.id").value(testOrderId.toString()))
                    .andExpect(jsonPath("$.orderNumber").value("SO-20260610-00001"))
                    .andExpect(jsonPath("$.statusName").value("Draft"))
                    .andExpect(jsonPath("$.currency").value("MXN"))
                    .andExpect(jsonPath("$.subtotal").value(180.00))
                    .andExpect(jsonPath("$.discountTotal").value(0.00))
                    .andExpect(jsonPath("$.taxTotal").value(0.00))
                    .andExpect(jsonPath("$.roundingAdjustment").value(0.00))
                    .andExpect(jsonPath("$.totalAmount").value(180.00))
                    .andExpect(jsonPath("$.payments").isArray())
                    .andExpect(jsonPath("$.payments.length()").value(0))
                    .andExpect(jsonPath("$.items").isArray())
                    .andExpect(jsonPath("$.items.length()").value(1))
                    .andExpect(jsonPath("$.items[0].id").value(testItemId.toString()))
                    .andExpect(jsonPath("$.items[0].subtotal").value(200.00))
                    .andExpect(jsonPath("$.items[0].taxCode").value("NA"))
                    .andExpect(jsonPath("$.items[0].taxAmount").value(0.00))
                    .andExpect(jsonPath("$.items[0].finalPrice").value(190.00))
                    .andExpect(jsonPath("$.items[0].productNameSnapshot").value("Test Product"))
                    .andExpect(jsonPath("$.items[0].variantNameSnapshot").value("Variant-1"))
                    .andExpect(jsonPath("$.items[0].statusName").value("Pending"));
        }

        @Test
        @DisplayName("should return 404 when sales order not found")
        void getSalesOrderById_NotFound_Returns404() throws Exception {
            when(salesOrderService.getSalesOrderById(testOrderId))
                    .thenThrow(new SalesOrderNotFoundException(testOrderId));

            mockMvc.perform(get("/api/sales-orders/{id}", testOrderId))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.status").value(404))
                    .andExpect(jsonPath("$.message").value("Sales order not found with id: " + testOrderId))
                    .andExpect(jsonPath("$.timestamp").exists());
        }
    }

    // ─────────────────────────────────────────────
    // POST /api/sales-orders
    // ─────────────────────────────────────────────
    @Nested
    @DisplayName("POST /api/sales-orders")
    class CreateSalesOrderTests {

        @Test
        @DisplayName("should return 201 with created sales order when valid request")
        void createSalesOrder_ValidRequest_Returns201() throws Exception {
            when(salesOrderService.createSalesOrder(any(SalesOrderRequest.class)))
                    .thenReturn(testOrderResponse);

            mockMvc.perform(post("/api/sales-orders")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(testOrderRequest)))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.id").value(testOrderId.toString()))
                    .andExpect(jsonPath("$.orderNumber").value("SO-20260610-00001"))
                    .andExpect(jsonPath("$.statusName").value("Draft"))
                    .andExpect(jsonPath("$.totalAmount").value(0))
                    .andExpect(jsonPath("$.enabled").value(true));
        }

        @Test
        @DisplayName("a body with no customerId reaches the service with a null customer (counter sale)")
        void createSalesOrder_WithoutACustomer_ReachesTheServiceWithNull() throws Exception {
            when(salesOrderService.createSalesOrder(any(SalesOrderRequest.class)))
                    .thenReturn(testOrderResponse);
            var captured = org.mockito.ArgumentCaptor.forClass(SalesOrderRequest.class);

            mockMvc.perform(post("/api/sales-orders")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {"companyStoreId": "11111111-2222-3333-4444-555555555555", "userId": "user123"}
                                    """))
                    .andExpect(status().isCreated());

            org.mockito.Mockito.verify(salesOrderService).createSalesOrder(captured.capture());
            assertThat(captured.getValue().customerId())
                    .as("null means a counter sale: the seeded 'Cliente General' default is gone, and V105 "
                            + "deleted the row it named")
                    .isNull();
        }

        @Test
        @DisplayName("should return 400 when required companyStoreId is missing")
        void createSalesOrder_MissingRequiredFields_Returns400() throws Exception {
            var invalidRequest = new SalesOrderRequest(null, null, null, null, null);

            mockMvc.perform(post("/api/sales-orders")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(invalidRequest)))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.status").value(400))
                    .andExpect(jsonPath("$.message").value("Validation failed"))
                    .andExpect(jsonPath("$.errors.companyStoreId").exists())
                    .andExpect(jsonPath("$.timestamp").exists());
        }

        @Test
        @DisplayName("should return 404 when referenced FK entity not found")
        void createSalesOrder_FkNotFound_Returns404() throws Exception {
            when(salesOrderService.createSalesOrder(any(SalesOrderRequest.class)))
                    .thenThrow(new SalesOrderNotFoundException(testOrderId));

            mockMvc.perform(post("/api/sales-orders")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(testOrderRequest)))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.status").value(404))
                    .andExpect(jsonPath("$.message").value("Sales order not found with id: " + testOrderId))
                    .andExpect(jsonPath("$.timestamp").exists());
        }
    }

    // ─────────────────────────────────────────────
    // PUT /api/sales-orders/{id}
    // ─────────────────────────────────────────────
    @Nested
    @DisplayName("PUT /api/sales-orders/{id}")
    class UpdateSalesOrderTests {

        @Test
        @DisplayName("should return 200 with updated sales order")
        void updateSalesOrder_Success_Returns200() throws Exception {
            when(salesOrderService.updateSalesOrder(eq(testOrderId), any(SalesOrderRequest.class)))
                    .thenReturn(testOrderResponse);

            mockMvc.perform(put("/api/sales-orders/{id}", testOrderId)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(testOrderRequest)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.id").value(testOrderId.toString()))
                    .andExpect(jsonPath("$.orderNumber").value("SO-20260610-00001"))
                    .andExpect(jsonPath("$.statusName").value("Draft"));
        }

        @Test
        @DisplayName("should return 404 when sales order not found")
        void updateSalesOrder_NotFound_Returns404() throws Exception {
            when(salesOrderService.updateSalesOrder(eq(testOrderId), any(SalesOrderRequest.class)))
                    .thenThrow(new SalesOrderNotFoundException(testOrderId));

            mockMvc.perform(put("/api/sales-orders/{id}", testOrderId)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(testOrderRequest)))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.status").value(404))
                    .andExpect(jsonPath("$.message").value("Sales order not found with id: " + testOrderId))
                    .andExpect(jsonPath("$.timestamp").exists());
        }
    }

    // ─────────────────────────────────────────────
    // PATCH /api/sales-orders/{id}/enable
    // ─────────────────────────────────────────────
    @Nested
    @DisplayName("PATCH /api/sales-orders/{id}/enable")
    class EnableSalesOrderTests {

        @Test
        @DisplayName("should return 200 with re-enabled sales order")
        void enableSalesOrder_Success_Returns200() throws Exception {
            when(salesOrderService.enableSalesOrder(testOrderId)).thenReturn(testOrderResponse);

            mockMvc.perform(patch("/api/sales-orders/{id}/enable", testOrderId))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.id").value(testOrderId.toString()))
                    .andExpect(jsonPath("$.enabled").value(true));
        }
    }

    // ─────────────────────────────────────────────
    // PATCH /api/sales-orders/{id}/status
    // ─────────────────────────────────────────────
    @Nested
    @DisplayName("PATCH /api/sales-orders/{id}/status (Draft → Active → Pending → Completed/Cancelled)")
    class UpdateSalesOrderStatusTests {

        @Test
        @DisplayName("should return 200 on valid status transition")
        void updateStatus_ValidTransition_Returns200() throws Exception {
            var updatedResponse = new SalesOrderResponse(
                    testOrderId,
                    "SO-20260610-00001",
                    testOrderResponse.customerId(),
                    testOrderResponse.claimToken(),
                    testOrderResponse.companyStoreId(),
                    testOrderResponse.shiftId(),
                    "user123",
                    testOrderResponse.orderDate(),
                    testStatusId,
                    "Pending",
                    "PENDING",
                    "MXN",
                    new BigDecimal("180.00"),
                    BigDecimal.ZERO,
                    BigDecimal.ZERO,
                    BigDecimal.ZERO,
                    new BigDecimal("180.00"),
                    true,
                    testOrderResponse.createdAt(),
                    testOrderResponse.updatedAt(),
                    List.of(),
                    List.of());

            when(salesOrderService.updateSalesOrderStatus(eq(testOrderId), any(UpdateSalesOrderStatusRequest.class)))
                    .thenReturn(updatedResponse);

            mockMvc.perform(patch("/api/sales-orders/{id}/status", testOrderId)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(testStatusRequest)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.id").value(testOrderId.toString()))
                    .andExpect(jsonPath("$.statusName").value("Pending"));
        }

        @Test
        @DisplayName("should return 409 on invalid status transition")
        void updateStatus_InvalidTransition_Returns409() throws Exception {
            when(salesOrderService.updateSalesOrderStatus(eq(testOrderId), any(UpdateSalesOrderStatusRequest.class)))
                    .thenThrow(new InvalidStatusTransitionException("Completed", "Draft"));

            mockMvc.perform(patch("/api/sales-orders/{id}/status", testOrderId)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(testStatusRequest)))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.status").value(409))
                    .andExpect(jsonPath("$.message").value("Invalid status transition: Completed → Draft"))
                    .andExpect(jsonPath("$.timestamp").exists());
        }
    }

    // ─────────────────────────────────────────────
    // PATCH /api/sales-orders/{id}/charge
    // ─────────────────────────────────────────────
    @Nested
    @DisplayName("PATCH /{id}/charge (Active auto-promotes to Pending)")
    class ChargeSalesOrderTests {

        private ChargeSalesOrderRequest chargeRequest;
        private UUID paymentMethodId;

        @BeforeEach
        void setUpCharge() {
            paymentMethodId = UUID.randomUUID();
            // The body a till sends: one payment for the document's total, on one method. The service is mocked
            // here, so what this suite proves is the envelope — the request's shape and the status the service's
            // own refusals answer with.
            chargeRequest = new ChargeSalesOrderRequest(
                    List.of(new SalePaymentRequest(paymentMethodId, new BigDecimal("180.00"), null, null)));
        }

        @Test
        @DisplayName("should return 200 when charge is successful")
        void chargeSalesOrder_Success_Returns200() throws Exception {
            var chargedResponse = new SalesOrderResponse(
                    testOrderId,
                    "SO-20260610-00001",
                    testOrderResponse.customerId(),
                    testOrderResponse.claimToken(),
                    testOrderResponse.companyStoreId(),
                    testOrderResponse.shiftId(),
                    "user123",
                    testOrderResponse.orderDate(),
                    testStatusId,
                    "Completed",
                    "COMPLETED",
                    "MXN",
                    new BigDecimal("180.00"),
                    BigDecimal.ZERO,
                    BigDecimal.ZERO,
                    BigDecimal.ZERO,
                    new BigDecimal("180.00"),
                    true,
                    testOrderResponse.createdAt(),
                    testOrderResponse.updatedAt(),
                    List.of(),
                    List.of(chargePaymentOf(paymentMethodId, new BigDecimal("180.00"))));

            when(salesOrderService.chargeSalesOrder(eq(testOrderId), any(ChargeSalesOrderRequest.class)))
                    .thenReturn(chargedResponse);

            mockMvc.perform(patch("/api/sales-orders/{id}/charge", testOrderId)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(chargeRequest)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.id").value(testOrderId.toString()))
                    .andExpect(jsonPath("$.statusName").value("Completed"))
                    .andExpect(jsonPath("$.paymentMethodId").doesNotExist())
                    .andExpect(jsonPath("$.payments.length()").value(1))
                    .andExpect(jsonPath("$.payments[0].direction").value("CHARGE"))
                    .andExpect(jsonPath("$.payments[0].methodId").value(paymentMethodId.toString()))
                    .andExpect(jsonPath("$.payments[0].amount").value(180.00))
                    .andExpect(jsonPath("$.payments[0].tenderedAmount").doesNotExist());
        }

        @Test
        @DisplayName("should return 200 when charging an Active order (auto-promotes to Pending)")
        void chargeSalesOrder_ActiveOrder_Returns200() throws Exception {
            var chargedResponse = new SalesOrderResponse(
                    testOrderId,
                    "SO-20260610-00001",
                    testOrderResponse.customerId(),
                    testOrderResponse.claimToken(),
                    testOrderResponse.companyStoreId(),
                    testOrderResponse.shiftId(),
                    "user123",
                    testOrderResponse.orderDate(),
                    testStatusId,
                    "Completed",
                    "COMPLETED",
                    "MXN",
                    new BigDecimal("180.00"),
                    BigDecimal.ZERO,
                    BigDecimal.ZERO,
                    BigDecimal.ZERO,
                    new BigDecimal("180.00"),
                    true,
                    testOrderResponse.createdAt(),
                    testOrderResponse.updatedAt(),
                    List.of(),
                    List.of(chargePaymentOf(paymentMethodId, new BigDecimal("180.00"))));

            when(salesOrderService.chargeSalesOrder(eq(testOrderId), any(ChargeSalesOrderRequest.class)))
                    .thenReturn(chargedResponse);

            mockMvc.perform(patch("/api/sales-orders/{id}/charge", testOrderId)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(chargeRequest)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.id").value(testOrderId.toString()))
                    .andExpect(jsonPath("$.statusName").value("Completed"))
                    .andExpect(jsonPath("$.paymentMethodId").doesNotExist())
                    .andExpect(jsonPath("$.payments.length()").value(1));
        }

        /**
         * The one payment row the charge appends, as the response answers it.
         *
         * <p>The tender pair is {@code null} on purpose: this slice's charge states the total and no cash in hand,
         * so a fixture that invented a tender would be asserting a number the server never produces (ADR-0002
         * decision 5, and the mixed-tender surface is T7b's).</p>
         */
        private SalePaymentResponse chargePaymentOf(UUID methodId, BigDecimal amount) {
            return new SalePaymentResponse(
                    UUID.randomUUID(), methodId, "CHARGE", amount, null, null, null, OffsetDateTime.now(), "seller");
        }

        @Test
        @DisplayName("should return 400 when order is not in Pending or Active status")
        void chargeSalesOrder_NotPendingOrActive_Returns400() throws Exception {
            when(salesOrderService.chargeSalesOrder(eq(testOrderId), any(ChargeSalesOrderRequest.class)))
                    .thenThrow(new InvalidSalesOrderChargeException(testOrderId, "Draft"));

            mockMvc.perform(patch("/api/sales-orders/{id}/charge", testOrderId)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(chargeRequest)))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.status").value(400))
                    .andExpect(jsonPath("$.message")
                            .value("Cannot charge sales order " + testOrderId
                                    + ": current status is Draft, expected Pending"))
                    .andExpect(jsonPath("$.timestamp").exists());
        }

        @Test
        @DisplayName("should return 404 when payment method is not found")
        void chargeSalesOrder_InvalidPaymentMethod_Returns404() throws Exception {
            when(salesOrderService.chargeSalesOrder(eq(testOrderId), any(ChargeSalesOrderRequest.class)))
                    .thenThrow(new PaymentMethodNotFoundException(paymentMethodId));

            mockMvc.perform(patch("/api/sales-orders/{id}/charge", testOrderId)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(chargeRequest)))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.status").value(404))
                    .andExpect(jsonPath("$.message").value("Payment method not found with id: " + paymentMethodId))
                    .andExpect(jsonPath("$.timestamp").exists());
        }

        /**
         * The shape the columns carry, refused before the service sees it (ADR-0002 S6, T7b).
         *
         * <p><b>Why a charge with no payment at all is a 400.</b> {@code sale_payment} states one row per payment
         * and {@code amount > 0}, so an empty list is not a charge of zero — it is a request that says nothing, and
         * the service has no total to compare against. The refusal names the field, and the service is never called:
         * a validation that ran after the write would be a promise about a row that had already landed.</p>
         */
        @Test
        @DisplayName("should return 400 and name the field when the charge states no payment")
        void chargeSalesOrder_NoPayments_Returns400() throws Exception {
            mockMvc.perform(patch("/api/sales-orders/{id}/charge", testOrderId)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(new ChargeSalesOrderRequest(List.of()))))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.message").value("Validation failed"))
                    .andExpect(jsonPath("$.errors.payments").exists());

            verify(salesOrderService, never()).chargeSalesOrder(any(), any());
        }

        /**
         * The scale is the column's: {@code NUMERIC(19,4)} refuses a fifth decimal, so the request does too.
         *
         * <p><b>Why this is not pedantry about formatting.</b> A payment of {@code 180.00001} reaches PostgreSQL as a
         * rounded 180.0000 and stops matching the total the document states — a charge refused by M3 for a number
         * the client never sent. {@code @Digits(integer = 15, fraction = 4)} makes the refusal name the field
         * instead, and the nested path is what tells a form which payment it is.</p>
         */
        @Test
        @DisplayName("should return 400 when a payment carries more decimals than the column holds")
        void chargeSalesOrder_PaymentBeyondFourDecimals_Returns400() throws Exception {
            var tooPrecise = new ChargeSalesOrderRequest(
                    List.of(new SalePaymentRequest(paymentMethodId, new BigDecimal("180.00001"), null, null)));

            mockMvc.perform(patch("/api/sales-orders/{id}/charge", testOrderId)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(tooPrecise)))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errors['payments[0].amount']").exists());

            verify(salesOrderService, never()).chargeSalesOrder(any(), any());
        }
    }

    // ─────────────────────────────────────────────
    // DELETE /api/sales-orders/{id}
    // ─────────────────────────────────────────────
    @Nested
    @DisplayName("DELETE /api/sales-orders/{id}")
    class DeleteSalesOrderTests {

        @Test
        @DisplayName("should return 204 on successful soft delete")
        void deleteSalesOrder_Success_Returns204() throws Exception {
            doNothing().when(salesOrderService).deleteSalesOrder(testOrderId);

            mockMvc.perform(delete("/api/sales-orders/{id}", testOrderId)).andExpect(status().isNoContent());
            verify(salesOrderService).deleteSalesOrder(testOrderId);
        }

        @Test
        @DisplayName("should return 404 when sales order not found")
        void deleteSalesOrder_NotFound_Returns404() throws Exception {
            doThrow(new SalesOrderNotFoundException(testOrderId))
                    .when(salesOrderService)
                    .deleteSalesOrder(testOrderId);

            mockMvc.perform(delete("/api/sales-orders/{id}", testOrderId))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.status").value(404))
                    .andExpect(jsonPath("$.message").value("Sales order not found with id: " + testOrderId))
                    .andExpect(jsonPath("$.timestamp").exists());
        }
    }

    // ─────────────────────────────────────────────
    // GET /api/sales-orders/{id}/items
    // ─────────────────────────────────────────────
    @Nested
    @DisplayName("GET /api/sales-orders/{id}/items")
    class GetSalesOrderItemsTests {

        @Test
        @DisplayName("should return 200 with items list")
        void getSalesOrderItems_Returns200() throws Exception {
            var items = List.of(testItemResponse);
            when(salesOrderService.getSalesOrderItems(testOrderId)).thenReturn(items);

            mockMvc.perform(get("/api/sales-orders/{id}/items", testOrderId))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$").isArray())
                    .andExpect(jsonPath("$[0].id").value(testItemId.toString()))
                    .andExpect(jsonPath("$[0].subtotal").value(200.00))
                    .andExpect(jsonPath("$[0].taxAmount").value(0.00))
                    .andExpect(jsonPath("$[0].finalPrice").value(190.00))
                    .andExpect(jsonPath("$[0].quantity").value(2.00))
                    .andExpect(jsonPath("$[0].statusName").value("Pending"));
        }

        @Test
        @DisplayName("should return 404 when sales order not found")
        void getSalesOrderItems_OrderNotFound_Returns404() throws Exception {
            when(salesOrderService.getSalesOrderItems(testOrderId))
                    .thenThrow(new SalesOrderNotFoundException(testOrderId));

            mockMvc.perform(get("/api/sales-orders/{id}/items", testOrderId))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.status").value(404))
                    .andExpect(jsonPath("$.message").value("Sales order not found with id: " + testOrderId))
                    .andExpect(jsonPath("$.timestamp").exists());
        }
    }

    // ─────────────────────────────────────────────
    // POST /api/sales-orders/{id}/items
    // ─────────────────────────────────────────────
    @Nested
    @DisplayName("POST /api/sales-orders/{id}/items (allowed while the order is not terminal)")
    class AddSalesOrderItemTests {

        @Test
        @DisplayName("should return 201 with created item when valid request")
        void addItem_ValidRequest_Returns201() throws Exception {
            when(salesOrderService.addSalesOrderItem(eq(testOrderId), any(SalesOrderItemRequest.class)))
                    .thenReturn(testItemResponse);

            mockMvc.perform(post("/api/sales-orders/{id}/items", testOrderId)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(testItemRequest)))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.id").value(testItemId.toString()))
                    .andExpect(jsonPath("$.subtotal").value(200.00))
                    .andExpect(jsonPath("$.finalPrice").value(190.00))
                    .andExpect(jsonPath("$.quantity").value(2.00))
                    .andExpect(jsonPath("$.statusName").value("Pending"));
        }

        @Test
        @DisplayName("should return 400 when required fields are missing")
        void addItem_MissingRequiredFields_Returns400() throws Exception {
            var invalidRequest = new SalesOrderItemRequest(null, null, null, null, null, null);

            mockMvc.perform(post("/api/sales-orders/{id}/items", testOrderId)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(invalidRequest)))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.status").value(400))
                    .andExpect(jsonPath("$.message").value("Validation failed"))
                    .andExpect(jsonPath("$.errors.productVariantId").exists())
                    .andExpect(jsonPath("$.errors.quantity").exists())
                    .andExpect(jsonPath("$.errors.listPrice").exists())
                    .andExpect(jsonPath("$.timestamp").exists());
        }

        @Test
        @DisplayName("should return 404 when sales order not found")
        void addItem_OrderNotFound_Returns404() throws Exception {
            when(salesOrderService.addSalesOrderItem(eq(testOrderId), any(SalesOrderItemRequest.class)))
                    .thenThrow(new SalesOrderNotFoundException(testOrderId));

            mockMvc.perform(post("/api/sales-orders/{id}/items", testOrderId)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(testItemRequest)))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.status").value(404))
                    .andExpect(jsonPath("$.message").value("Sales order not found with id: " + testOrderId))
                    .andExpect(jsonPath("$.timestamp").exists());
        }

        @Test
        @DisplayName("should return 409 when the sales order has reached a terminal status")
        void addItem_NotDraftOrActive_Returns409() throws Exception {
            when(salesOrderService.addSalesOrderItem(eq(testOrderId), any(SalesOrderItemRequest.class)))
                    .thenThrow(new SalesOrderAlreadyFinalizedException(testOrderId, "Completed"));

            mockMvc.perform(post("/api/sales-orders/{id}/items", testOrderId)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(testItemRequest)))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.status").value(409))
                    .andExpect(jsonPath("$.message")
                            .value("Sales order " + testOrderId + " is already Completed and cannot be modified"))
                    .andExpect(jsonPath("$.timestamp").exists());
        }

        @Test
        @DisplayName("should return 409 when product variant has insufficient stock")
        void addItem_InsufficientStock_Returns409() throws Exception {
            var variantId = UUID.randomUUID();
            var requested = new BigDecimal("5.00");
            var available = new BigDecimal("3.00");

            when(salesOrderService.addSalesOrderItem(eq(testOrderId), any(SalesOrderItemRequest.class)))
                    .thenThrow(new InsufficientStockException(variantId, requested, available));

            mockMvc.perform(post("/api/sales-orders/{id}/items", testOrderId)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(testItemRequest)))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.status").value(409))
                    .andExpect(jsonPath("$.message")
                            .value("Insufficient stock for variant %s: requested 5.00, available 3.00"
                                    .formatted(variantId)))
                    .andExpect(jsonPath("$.timestamp").exists());
        }
    }

    // ─────────────────────────────────────────────
    // PUT /api/sales-orders/{id}/items/{itemId}
    // ─────────────────────────────────────────────
    @Nested
    @DisplayName("PUT /api/sales-orders/{id}/items/{itemId} (allowed while the order is not terminal)")
    class UpdateSalesOrderItemTests {

        @Test
        @DisplayName("should return 200 with updated item")
        void updateItem_Success_Returns200() throws Exception {
            var updatedItem = new SalesOrderItemResponse(
                    testItemId,
                    testOrderId,
                    testItemResponse.productVariantId(),
                    new BigDecimal("5.00"),
                    new BigDecimal("100.00"),
                    BigDecimal.ZERO,
                    new BigDecimal("500.00"),
                    "NA",
                    BigDecimal.ZERO,
                    BigDecimal.ZERO,
                    new BigDecimal("500.00"),
                    "Test Product",
                    "Variant-1",
                    "Test Product · Variant-1",
                    null,
                    "MULTI",
                    null,
                    testItemResponse.statusId(),
                    "Pending",
                    "PENDING",
                    testItemResponse.createdAt(),
                    LocalDateTime.now());

            when(salesOrderService.updateSalesOrderItem(
                            eq(testOrderId), eq(testItemId), any(SalesOrderItemRequest.class)))
                    .thenReturn(updatedItem);

            mockMvc.perform(put("/api/sales-orders/{id}/items/{itemId}", testOrderId, testItemId)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(testItemRequest)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.id").value(testItemId.toString()))
                    .andExpect(jsonPath("$.subtotal").value(500.00))
                    .andExpect(jsonPath("$.finalPrice").value(500.00))
                    .andExpect(jsonPath("$.quantity").value(5.00));
        }

        @Test
        @DisplayName("should return 404 when item not found")
        void updateItem_NotFound_Returns404() throws Exception {
            when(salesOrderService.updateSalesOrderItem(
                            eq(testOrderId), eq(testItemId), any(SalesOrderItemRequest.class)))
                    .thenThrow(new SalesOrderItemNotFoundException(testItemId));

            mockMvc.perform(put("/api/sales-orders/{id}/items/{itemId}", testOrderId, testItemId)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(testItemRequest)))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.status").value(404))
                    .andExpect(jsonPath("$.message").value("Sales order item not found with id: " + testItemId))
                    .andExpect(jsonPath("$.timestamp").exists());
        }
    }

    // ─────────────────────────────────────────────
    // DELETE /api/sales-orders/{id}/items/{itemId}
    // ─────────────────────────────────────────────
    @Nested
    @DisplayName("DELETE /api/sales-orders/{id}/items/{itemId} (allowed while the order is not terminal)")
    class DeleteSalesOrderItemTests {

        @Test
        @DisplayName("should return 204 on successful soft delete")
        void deleteItem_Success_Returns204() throws Exception {
            doNothing().when(salesOrderService).deleteSalesOrderItem(testOrderId, testItemId);

            mockMvc.perform(delete("/api/sales-orders/{id}/items/{itemId}", testOrderId, testItemId))
                    .andExpect(status().isNoContent());
            verify(salesOrderService).deleteSalesOrderItem(testOrderId, testItemId);
        }

        @Test
        @DisplayName("should return 404 when item not found")
        void deleteItem_NotFound_Returns404() throws Exception {
            doThrow(new SalesOrderItemNotFoundException(testItemId))
                    .when(salesOrderService)
                    .deleteSalesOrderItem(testOrderId, testItemId);

            mockMvc.perform(delete("/api/sales-orders/{id}/items/{itemId}", testOrderId, testItemId))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.status").value(404))
                    .andExpect(jsonPath("$.message").value("Sales order item not found with id: " + testItemId))
                    .andExpect(jsonPath("$.timestamp").exists());
        }
    }

    // ─────────────────────────────────────────────
    // PATCH /api/sales-orders/{id}/items/{itemId}/status
    // ─────────────────────────────────────────────
    @Nested
    @DisplayName("PATCH /api/sales-orders/{id}/items/{itemId}/status")
    class UpdateSalesOrderItemStatusTests {

        @Test
        @DisplayName("should return 200 on valid status transition")
        void updateItemStatus_ValidTransition_Returns200() throws Exception {
            var updatedItem = new SalesOrderItemResponse(
                    testItemId,
                    testOrderId,
                    testItemResponse.productVariantId(),
                    testItemResponse.quantity(),
                    testItemResponse.listPrice(),
                    testItemResponse.discountApplied(),
                    testItemResponse.subtotal(),
                    testItemResponse.taxCode(),
                    testItemResponse.taxRate(),
                    testItemResponse.taxAmount(),
                    testItemResponse.finalPrice(),
                    testItemResponse.productNameSnapshot(),
                    testItemResponse.variantNameSnapshot(),
                    testItemResponse.productVariantName(),
                    testItemResponse.productShortNameSnapshot(),
                    testItemResponse.variantModeSnapshot(),
                    null,
                    UUID.randomUUID(),
                    "Added",
                    "ADDED",
                    testItemResponse.createdAt(),
                    LocalDateTime.now());

            when(salesOrderService.updateSalesOrderItemStatus(
                            eq(testOrderId), eq(testItemId), any(UpdateSalesOrderStatusRequest.class)))
                    .thenReturn(updatedItem);

            mockMvc.perform(patch("/api/sales-orders/{id}/items/{itemId}/status", testOrderId, testItemId)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(testStatusRequest)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.id").value(testItemId.toString()))
                    .andExpect(jsonPath("$.statusName").value("Added"));
        }

        @Test
        @DisplayName("should return 409 on invalid status transition")
        void updateItemStatus_InvalidTransition_Returns409() throws Exception {
            when(salesOrderService.updateSalesOrderItemStatus(
                            eq(testOrderId), eq(testItemId), any(UpdateSalesOrderStatusRequest.class)))
                    .thenThrow(new InvalidStatusTransitionException("Cancelled", "Pending"));

            mockMvc.perform(patch("/api/sales-orders/{id}/items/{itemId}/status", testOrderId, testItemId)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(testStatusRequest)))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.status").value(409))
                    .andExpect(jsonPath("$.message").value("Invalid status transition: Cancelled → Pending"))
                    .andExpect(jsonPath("$.timestamp").exists());
        }
    }
}
