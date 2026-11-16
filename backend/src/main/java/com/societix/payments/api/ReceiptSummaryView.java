package com.societix.payments.api;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.UUID;

/** A receipt in a list. {@code verification} is always {@link PaymentVerification#MANUAL}. */
public record ReceiptSummaryView(
        UUID id,
        UUID flatId,
        String flatIdentifier,
        String buildingName,
        String externalReference,
        BigDecimal amount,
        LocalDate receivedOn,
        PaymentMethod method,
        PaymentVerification verification,
        OffsetDateTime createdAt) {
}
