package com.societix.payments.api;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Input of {@link PaymentService#recordRefund} (task 25.3; Req 9.7, 9.8, BR4).
 *
 * <p>A refund returns unallocated account credit to the payer: it reduces the flat's
 * {@code account_credits.balance} (never below zero) and is recorded explicitly as a negative
 * {@code refund} entry in the ledger, so an overpayment is never silently discarded (Req 9.7, BR4).
 *
 * @param flatId the flat whose unallocated credit is refunded (required)
 * @param amount the positive whole-paisa amount to refund; must not exceed the unallocated balance
 * @param reason the human justification (required, 1–500 chars)
 */
public record RefundInput(UUID flatId, BigDecimal amount, String reason) {
}
