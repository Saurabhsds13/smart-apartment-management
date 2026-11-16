package com.societix.billing.internal;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * One aggregate row of the collection-status query (task 24.1): the count and exact sum of a flat's
 * invoices in one status. {@code status} is the stored code (e.g. {@code void}); the service, not
 * the query, decides which statuses count as invoiced.
 */
public record FlatInvoiceTotal(UUID flatId, String status, Long invoiceCount, BigDecimal total) {
}
