package com.lifecontrol.api.salesreport.exception;

import java.time.LocalDate;

/**
 * 400 category for a report range whose end is before its start.
 *
 * <p>Extends {@link IllegalArgumentException}, which {@code GlobalExceptionHandler} answers with a 400 carrying
 * the message — the same mechanism {@code InvalidAccountingRangeException} uses, so this report needed no new
 * entry in the handler: the category that already exists covers a request that contradicts itself.</p>
 *
 * <p><b>Why the message names both dates.</b> "Invalid range" leaves the caller to guess which of the two
 * parameters it got wrong, and a date range has exactly two. The refusal is also the only way to tell a caller
 * apart from a legitimately empty period: {@code S3} makes an empty range a 200 with no buckets, so a refused
 * range has to be unambiguous.</p>
 */
public class InvalidSalesReportRangeException extends IllegalArgumentException {

    public InvalidSalesReportRangeException(LocalDate from, LocalDate to) {
        super("The end of the range must not be before its start: from " + from + " to " + to
                + ". Both bounds are inclusive business dates compared against the sale's own order date, and an"
                + " inverted range would silently report an empty period instead of refusing the request.");
    }
}
