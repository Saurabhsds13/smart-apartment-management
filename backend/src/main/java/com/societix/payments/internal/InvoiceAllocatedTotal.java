package com.societix.payments.internal;

import java.math.BigDecimal;
import java.util.UUID;

/** Sum of receipt allocations per invoice (and the paying flat of their receipts). */
record InvoiceAllocatedTotal(UUID invoiceId, UUID flatId, BigDecimal total) {
}
