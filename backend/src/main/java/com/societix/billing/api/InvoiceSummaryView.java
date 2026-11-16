package com.societix.billing.api;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.UUID;

/** An invoice as listed (without lines and snapshot). {@code billingPeriod} is {@code YYYY-MM}. */
public record InvoiceSummaryView(
        UUID id,
        UUID flatId,
        String flatIdentifier,
        String buildingName,
        String billingPeriod,
        BigDecimal total,
        InvoiceStatus status,
        OffsetDateTime createdAt) {
}
