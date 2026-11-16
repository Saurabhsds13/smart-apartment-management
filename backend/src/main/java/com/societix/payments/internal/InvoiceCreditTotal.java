package com.societix.payments.internal;

import java.math.BigDecimal;
import java.util.UUID;

/** Sum of credit allocations applied to one invoice (task 25.2). */
record InvoiceCreditTotal(UUID invoiceId, BigDecimal total) {
}
