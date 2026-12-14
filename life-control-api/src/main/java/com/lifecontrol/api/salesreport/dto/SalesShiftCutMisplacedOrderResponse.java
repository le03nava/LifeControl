package com.lifecontrol.api.salesreport.dto;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * One completed document of the range whose {@code shift_id} names a shift of a <b>different</b> store
 * ({@code S5} of {@code odd/tasks/sales-report-period-cut-by-shift.md}).
 *
 * <p><b>It is named, not dropped.</b> Such a document belongs to neither store's shift bucket — folding it into
 * its own store's bucket would attribute the money to a shift that store never ran, and folding it into the
 * shift's store would move another store's sale across stores. Left out silently it would be a remainder with
 * no explanation, so the answer names the document, both stores and its money, and the reader decides what to
 * do with the row ({@code S5}).</p>
 *
 * <p><b>{@code storeId} is the document's store and {@code shiftStoreId} the store the shift belongs to.</b>
 * {@code shiftStoreName} is {@code null} when the store row cannot be resolved, the same convention the buckets
 * use. {@code orderId} is the identifier a correction needs; {@code orderNumber} is the one a human reads.</p>
 */
public record SalesShiftCutMisplacedOrderResponse(
        UUID orderId,
        String orderNumber,
        UUID storeId,
        String storeName,
        UUID shiftId,
        UUID shiftStoreId,
        String shiftStoreName,
        String currency,
        BigDecimal totalAmount) {}
