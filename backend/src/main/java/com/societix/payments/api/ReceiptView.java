package com.societix.payments.api;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/**
 * One receipt with its allocations (task 25.1; Req 9.1, 9.5).
 *
 * <p>{@code verification} is always {@link PaymentVerification#MANUAL}: the payment was entered by
 * hand and is never represented as verified by a bank or Payment_Gateway (Req 9.4, BR7).
 * {@code unallocatedAmount = amount - allocatedAmount} is the excess over the targeted invoices'
 * outstanding balance. As of task 25.2 that excess is never left idle: it is added to the paying
 * flat's account credit in the same transaction, so {@code creditedAmount == unallocatedAmount}
 * (the field is retained for clarity and future adjustment flows). Money is conserved:
 * {@code allocatedAmount + creditedAmount == amount}.
 */
public record ReceiptView(
        UUID id,
        UUID flatId,
        String flatIdentifier,
        String buildingName,
        String externalReference,
        BigDecimal amount,
        LocalDate receivedOn,
        PaymentMethod method,
        PaymentVerification verification,
        String notes,
        List<ReceiptAllocationView> allocations,
        BigDecimal allocatedAmount,
        BigDecimal unallocatedAmount,
        BigDecimal creditedAmount,
        UUID recordedByUserId,
        OffsetDateTime createdAt) {
}
