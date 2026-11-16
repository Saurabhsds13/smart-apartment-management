package com.societix.payments.api;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Input of {@link PaymentService#recordAdjustment} (task 25.3; Req 9.8, BR12).
 *
 * <p>An adjustment is an authorized, explicit, audited change to a flat's dues or credit — a waiver
 * or correction. It is recorded as a signed {@code payment_ledger} entry and NEVER rewrites an
 * issued invoice's billed total or lines (Req 9.8, BR12).
 *
 * @param flatId    the flat whose dues/credit is adjusted (required)
 * @param invoiceId the invoice whose outstanding is waived/corrected, or {@code null} for a
 *                  flat-level credit adjustment
 * @param amount    the signed whole-paisa amount: POSITIVE reduces the invoice's outstanding (a
 *                  waiver) or adds account credit; NEGATIVE increases outstanding (a correction) or
 *                  removes account credit. The service never drives an invoice below zero, above its
 *                  billed total's remaining, or the credit balance below zero
 * @param reason    the human justification (required, 1–500 chars)
 */
public record AdjustmentInput(UUID flatId, UUID invoiceId, BigDecimal amount, String reason) {
}
