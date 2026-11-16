package com.societix.payments.api;

import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.UUID;

/** The part of a receipt applied to one invoice (Req 9.1). */
public record ReceiptAllocationView(UUID invoiceId, YearMonth billingPeriod, BigDecimal amount) {
}
