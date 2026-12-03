package com.lifecontrol.api.salesorder.controller;

import static com.lifecontrol.api.common.security.Roles.ADMIN;
import static com.lifecontrol.api.common.security.Roles.SALES;

import com.lifecontrol.api.salesorder.config.TicketProperties;
import com.lifecontrol.api.salesorder.dto.ChargeSalesOrderRequest;
import com.lifecontrol.api.salesorder.dto.SalesOrderItemRequest;
import com.lifecontrol.api.salesorder.dto.SalesOrderItemResponse;
import com.lifecontrol.api.salesorder.dto.SalesOrderRequest;
import com.lifecontrol.api.salesorder.dto.SalesOrderResponse;
import com.lifecontrol.api.salesorder.dto.UpdateSalesOrderStatusRequest;
import com.lifecontrol.api.salesorder.service.ClaimQrSvg;
import com.lifecontrol.api.salesorder.service.SalesOrderService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/sales-orders")
@Tag(name = "Sales Orders", description = "API for managing sales orders and their line items")
public class SalesOrderController {

    /**
     * The media type of the ticket's QR, stated as a string because {@code produces} takes one and the response
     * has to state the same value: two literals would let the declared and the answered type drift apart.
     */
    private static final String CLAIM_QR_CONTENT_TYPE = "image/svg+xml";

    private final SalesOrderService salesOrderService;
    private final TicketProperties ticketProperties;

    public SalesOrderController(SalesOrderService salesOrderService, TicketProperties ticketProperties) {
        this.salesOrderService = salesOrderService;
        this.ticketProperties = ticketProperties;
    }

    // ─── Sales Order CRUD ────────────────────────────────────────────────

    @GetMapping
    @PreAuthorize("hasAnyRole('" + ADMIN + "','" + SALES + "')")
    @Operation(
            summary = "Get all sales orders",
            description = "Returns a paginated list, optionally filtered by search term on order number")
    @ApiResponses({@ApiResponse(responseCode = "200", description = "Paginated list of sales orders")})
    public ResponseEntity<Page<SalesOrderResponse>> getAllSalesOrders(
            @PageableDefault(size = 12) Pageable pageable, @RequestParam(required = false) String search) {
        return ResponseEntity.ok(salesOrderService.getAllSalesOrders(pageable, search));
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAnyRole('" + ADMIN + "','" + SALES + "')")
    @Operation(summary = "Get sales order by ID", description = "Returns a single sales order with its items")
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "Sales order found"),
        @ApiResponse(responseCode = "404", description = "Sales order not found")
    })
    public ResponseEntity<SalesOrderResponse> getSalesOrderById(@PathVariable UUID id) {
        return ResponseEntity.ok(salesOrderService.getSalesOrderById(id));
    }

    /**
     * The QR the printed ticket carries, so the customer can open the sale and claim the invoice online (S5, T8).
     *
     * <p><b>Why the API renders it.</b> The URL the code encodes is the server's to choose — the deployment's
     * {@code app.ticket.public-base-url} plus this sale's company and claim token — so a client that rendered its
     * own could point a printed ticket anywhere. The answer is an SVG because a ticket is printed: the vector scales
     * to the printer's resolution instead of resampling a fixed-size bitmap.</p>
     *
     * <p><b>Why every cause of "no claim block" answers the same {@code 404}.</b> The screen fetches this image and
     * prints the receipt with or without it, so the endpoint has exactly two outcomes: an image, or "this ticket has no
     * claim block". The causes — the sale carries no token (it was created before {@code T4a}), the sale is not
     * {@code COMPLETED} (the token exists from creation, and {@code T8}'s contract prints a ticket only for a charged
     * sale) and this deployment has no public page ({@code app.ticket.public-base-url} is blank) — are not
     * distinguished on purpose: a blank base URL is a deployment state rather than a fault, and the other two are the
     * sale saying it has nothing to hand over. None of them is a {@code 500} and none of them is an empty image,
     * because both of those are read by a person holding paper.</p>
     *
     * <p><b>Where the authorization comes from.</b> The role gate is the same annotation every other mapping on this
     * controller carries, and the store and company scoping is {@link SalesOrderService#claimTicketOf}, which runs the
     * same two steps as every id-addressed read here. A sale of another store therefore answers the {@code 403} the
     * read, the edit, the charge and the delete of this controller already answer: one guard, one answer. An earlier
     * draft answered {@code 404} here to hide the document's existence, and it was reversed — a second shape for one
     * denial hides nothing, because the sibling {@code GET /{id}} names the same sale to the same caller with
     * {@code 403}. The public surface ({@code T4b}) is the one that must not distinguish, because there the caller has
     * no other door.</p>
     *
     * @param id the sale whose ticket is being printed
     * @return the SVG, or {@code 404} when there is no claim block to print for this sale or this deployment
     */
    @GetMapping(value = "/{id}/claim-qr", produces = CLAIM_QR_CONTENT_TYPE)
    @PreAuthorize("hasAnyRole('" + ADMIN + "','" + SALES + "')")
    @Operation(
            summary = "Render the claim QR of a printed ticket",
            description =
                    "Returns the QR a printed ticket carries, as an SVG document whose payload is this deployment's app.ticket.public-base-url followed by /factura/{companyId}/{claimToken}. The caller never states that URL, so a printed ticket cannot point somewhere the server did not choose. A sale that is not Completed, a sale created before the claim token existed and a deployment whose public base URL is blank answer 404: the ticket is printed without the claim block instead of with a link that opens nothing. A sale of another store answers what every other id-addressed path of this controller answers — 403 — because one guard has one answer here, and a second shape would name the same denial two ways.")
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "The claim QR as an SVG document"),
        @ApiResponse(
                responseCode = "403",
                description = "The caller holds neither role, or the sale is another store's"),
        @ApiResponse(
                responseCode = "404",
                description =
                        "The sale is not Completed, the sale has no claim token, or this deployment states no public base URL")
    })
    public ResponseEntity<String> getClaimQr(@PathVariable UUID id) {
        var ticket = salesOrderService.claimTicketOf(id);

        if (!ticket.isClaimable() || !ticketProperties.isPresent()) {
            return ResponseEntity.notFound().build();
        }

        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(CLAIM_QR_CONTENT_TYPE))
                .body(ClaimQrSvg.render(ticketProperties.claimUrlOf(ticket.companyId(), ticket.claimToken())));
    }

    @PostMapping
    @PreAuthorize("hasAnyRole('" + ADMIN + "','" + SALES + "')")
    @Operation(
            summary = "Create a sales order",
            description = "Creates a new sales order with Draft status. Items can be added via the nested endpoint.")
    @ApiResponses({
        @ApiResponse(responseCode = "201", description = "Sales order created"),
        @ApiResponse(responseCode = "400", description = "Validation error"),
        @ApiResponse(responseCode = "404", description = "Referenced entity not found")
    })
    public ResponseEntity<SalesOrderResponse> createSalesOrder(@Valid @RequestBody SalesOrderRequest request) {
        var response = salesOrderService.createSalesOrder(request);
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAnyRole('" + ADMIN + "','" + SALES + "')")
    @Operation(
            summary = "Update a sales order",
            description =
                    "Updates an existing sales order header. Optionally accepts an inline items array to atomically add, update, or delete line items.")
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "Sales order updated"),
        @ApiResponse(responseCode = "400", description = "Validation error"),
        @ApiResponse(responseCode = "404", description = "Sales order or FK entity not found"),
        @ApiResponse(
                responseCode = "409",
                description =
                        "Sales order has reached a terminal status (Completed or Cancelled), or the store cannot be reassigned while the order still holds items")
    })
    public ResponseEntity<SalesOrderResponse> updateSalesOrder(
            @PathVariable UUID id, @Valid @RequestBody SalesOrderRequest request) {
        return ResponseEntity.ok(salesOrderService.updateSalesOrder(id, request));
    }

    @PatchMapping("/{id}/enable")
    @PreAuthorize("hasAnyRole('" + ADMIN + "','" + SALES + "')")
    @Operation(summary = "Re-enable a sales order", description = "Re-enables a soft-deleted sales order")
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "Sales order re-enabled"),
        @ApiResponse(responseCode = "404", description = "Sales order not found")
    })
    public ResponseEntity<SalesOrderResponse> enableSalesOrder(@PathVariable UUID id) {
        return ResponseEntity.ok(salesOrderService.enableSalesOrder(id));
    }

    @PatchMapping("/{id}/status")
    @PreAuthorize("hasAnyRole('" + ADMIN + "','" + SALES + "')")
    @Operation(
            summary = "Update sales order status",
            description =
                    "Updates the status of a sales order. Validates status type and allowed transitions (Draft → Active → Pending → Completed/Cancelled).")
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "Status updated"),
        @ApiResponse(responseCode = "400", description = "Wrong status type"),
        @ApiResponse(responseCode = "404", description = "Sales order or status not found"),
        @ApiResponse(responseCode = "409", description = "Invalid status transition")
    })
    public ResponseEntity<SalesOrderResponse> updateSalesOrderStatus(
            @PathVariable UUID id, @Valid @RequestBody UpdateSalesOrderStatusRequest request) {
        return ResponseEntity.ok(salesOrderService.updateSalesOrderStatus(id, request));
    }

    @PatchMapping("/{id}/charge")
    @PreAuthorize("hasAnyRole('" + ADMIN + "','" + SALES + "')")
    @Operation(
            summary = "Charge a sales order",
            description =
                    "Transitions an Active or Pending order to Completed, books its stock through the inventory ledger, moves all non-Cancelled items to Added, and appends one CHARGE payment per payment the body states. Active orders auto-promote to Pending first. This is the moment the stock moves: a document created or edited before it holds none. The payments add up to the document's total exactly, and a tender is stated only for a cash method.")
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "Sales order charged successfully"),
        @ApiResponse(
                responseCode = "400",
                description =
                        "Order is not in Pending or Active status, or a payment's tender does not hold tendered >= amount and change = tendered - amount, or a tender is stated with only one of its two sides"),
        @ApiResponse(responseCode = "404", description = "Sales order or payment method not found"),
        @ApiResponse(
                responseCode = "409",
                description =
                        "Insufficient stock for one of the order's items, including a variant the order's store does not stock; or the payments do not add up to the document's total; or a payment states a tender on a method that is not cash")
    })
    public ResponseEntity<SalesOrderResponse> chargeSalesOrder(
            @PathVariable UUID id, @Valid @RequestBody ChargeSalesOrderRequest request) {
        return ResponseEntity.ok(salesOrderService.chargeSalesOrder(id, request));
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasAnyRole('" + ADMIN + "','" + SALES + "')")
    @Operation(summary = "Delete a sales order", description = "Soft-deletes a sales order and all its items")
    @ApiResponses({
        @ApiResponse(responseCode = "204", description = "Sales order deleted"),
        @ApiResponse(responseCode = "404", description = "Sales order not found")
    })
    public ResponseEntity<Void> deleteSalesOrder(@PathVariable UUID id) {
        salesOrderService.deleteSalesOrder(id);
        return ResponseEntity.noContent().build();
    }

    // ─── Item Nested Endpoints ────────────────────────────────────────

    @GetMapping("/{id}/items")
    @PreAuthorize("hasAnyRole('" + ADMIN + "','" + SALES + "')")
    @Operation(summary = "Get sales order items", description = "Returns all items for a sales order")
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "List of items"),
        @ApiResponse(responseCode = "404", description = "Sales order not found")
    })
    public ResponseEntity<List<SalesOrderItemResponse>> getSalesOrderItems(@PathVariable UUID id) {
        return ResponseEntity.ok(salesOrderService.getSalesOrderItems(id));
    }

    @PostMapping("/{id}/items")
    @PreAuthorize("hasAnyRole('" + ADMIN + "','" + SALES + "')")
    @Operation(
            summary = "Add an item to a sales order",
            description =
                    "Adds a line item. finalPrice is the line total the schema derives: round(listPrice * quantity, 4) - discountApplied + taxAmount (ADR-0002 decision 3, V85), reported from the stored row and never from the request. Auto-transitions Draft → Active on the first item, and only from Draft. Allowed while the order has not reached a terminal status (Completed or Cancelled).")
    @ApiResponses({
        @ApiResponse(responseCode = "201", description = "Item created"),
        @ApiResponse(responseCode = "400", description = "Validation error"),
        @ApiResponse(responseCode = "404", description = "Sales order or product variant not found"),
        @ApiResponse(
                responseCode = "409",
                description = "Sales order has reached a terminal status (Completed or Cancelled)")
    })
    public ResponseEntity<SalesOrderItemResponse> addItem(
            @PathVariable UUID id, @Valid @RequestBody SalesOrderItemRequest request) {
        var response = salesOrderService.addSalesOrderItem(id, request);
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @PutMapping("/{id}/items/{itemId}")
    @PreAuthorize("hasAnyRole('" + ADMIN + "','" + SALES + "')")
    @Operation(
            summary = "Update an item",
            description =
                    "Updates a sales order item. Allowed while the order has not reached a terminal status (Completed or Cancelled), and only for a live line (not Cancelled and not already soft-deleted). Books no stock: the charge does.")
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "Item updated"),
        @ApiResponse(responseCode = "400", description = "Validation error"),
        @ApiResponse(responseCode = "404", description = "Sales order or item not found"),
        @ApiResponse(
                responseCode = "409",
                description =
                        "Sales order has reached a terminal status (Completed or Cancelled), or the line is Cancelled or already soft-deleted")
    })
    public ResponseEntity<SalesOrderItemResponse> updateItem(
            @PathVariable UUID id, @PathVariable UUID itemId, @Valid @RequestBody SalesOrderItemRequest request) {
        return ResponseEntity.ok(salesOrderService.updateSalesOrderItem(id, itemId, request));
    }

    @DeleteMapping("/{id}/items/{itemId}")
    @PreAuthorize("hasAnyRole('" + ADMIN + "','" + SALES + "')")
    @Operation(
            summary = "Delete an item",
            description =
                    "Soft-deletes a sales order item. Allowed while the order has not reached a terminal status (Completed or Cancelled), and only for a live line (not Cancelled and not already soft-deleted); a settled line is removed through the order's PUT.")
    @ApiResponses({
        @ApiResponse(responseCode = "204", description = "Item deleted"),
        @ApiResponse(responseCode = "404", description = "Sales order or item not found"),
        @ApiResponse(
                responseCode = "409",
                description =
                        "Sales order has reached a terminal status (Completed or Cancelled), or the line is Cancelled or already soft-deleted")
    })
    public ResponseEntity<Void> deleteItem(@PathVariable UUID id, @PathVariable UUID itemId) {
        salesOrderService.deleteSalesOrderItem(id, itemId);
        return ResponseEntity.noContent().build();
    }

    @PatchMapping("/{id}/items/{itemId}/status")
    @PreAuthorize("hasAnyRole('" + ADMIN + "','" + SALES + "')")
    @Operation(
            summary = "Update item status",
            description =
                    "Updates the status of a sales order item. Validates status type and allowed transitions (Pending → Added/Cancelled).")
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "Item status updated"),
        @ApiResponse(responseCode = "400", description = "Wrong status type"),
        @ApiResponse(responseCode = "404", description = "Sales order, item, or status not found"),
        @ApiResponse(responseCode = "409", description = "Invalid status transition")
    })
    public ResponseEntity<SalesOrderItemResponse> updateItemStatus(
            @PathVariable UUID id,
            @PathVariable UUID itemId,
            @Valid @RequestBody UpdateSalesOrderStatusRequest request) {
        return ResponseEntity.ok(salesOrderService.updateSalesOrderItemStatus(id, itemId, request));
    }
}
