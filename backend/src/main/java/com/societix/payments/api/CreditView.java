package com.societix.payments.api;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * A flat's unallocated account-credit balance (task 25.2; Req 9.5, 9.6). The {@code balance} is the
 * money available for authorized allocation to the flat's invoices or future refund; it is never
 * negative. A flat with no credit is reported with a zero balance and a {@code null}
 * {@code creditId}.
 */
public record CreditView(
        UUID creditId,
        UUID flatId,
        String flatIdentifier,
        String buildingName,
        BigDecimal balance,
        OffsetDateTime updatedAt) {
}
