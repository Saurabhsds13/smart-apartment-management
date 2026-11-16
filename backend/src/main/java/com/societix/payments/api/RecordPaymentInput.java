package com.societix.payments.api;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Input of {@link PaymentService#recordPayment} (task 25.1; Req 9.1).
 *
 * @param flatId            the paying flat
 * @param externalReference the payment reference (cheque no., transfer id, ...), 1-100 characters
 *                          after trimming; unique per Society, case-insensitively (Req 9.9)
 * @param amount            a positive whole number of paisa (Req 9.2)
 * @param receivedOn        the date the money was received (not in the future)
 * @param method            how the money was handed over (always a manual entry)
 * @param invoiceIds        optional: the invoices to pay, settled oldest billing period first; when
 *                          empty or {@code null} every open invoice of the flat is a target
 * @param notes             optional free text, up to 500 characters
 */
public record RecordPaymentInput(
        UUID flatId,
        String externalReference,
        BigDecimal amount,
        LocalDate receivedOn,
        PaymentMethod method,
        List<UUID> invoiceIds,
        String notes) {
}
