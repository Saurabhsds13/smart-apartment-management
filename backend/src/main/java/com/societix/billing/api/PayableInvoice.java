package com.societix.billing.api;

import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.UUID;

/**
 * A locked invoice offered to the payments module for settlement (task 25.1; Req 9.1, 9.5).
 *
 * @param id            invoice id
 * @param flatId        the billed flat
 * @param billingPeriod the billed calendar month
 * @param total         the billed total (never changes after issue; Req 8.7)
 * @param status        the current lifecycle status
 */
public record PayableInvoice(UUID id, UUID flatId, YearMonth billingPeriod, BigDecimal total, InvoiceStatus status) {
}
