package com.societix.payments.api;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.societix.common.api.PageResponse;

/**
 * Manual payment recording, receipts, account credit and their allocations for the signed-in user's
 * Society (tasks 25.1, 25.2; Req 9.1-9.6, 9.9, 9.10, BR3, BR4, BR7). The Society is always the
 * server-derived Tenant_Context; no method accepts a society id (Req 1.2, BR1).
 *
 * <h2>Manual only</h2>
 * Recording a payment is a bookkeeping act of an authorized user. Nothing here collects money or
 * simulates a payment flow, and no receipt is ever represented as verified by a bank or gateway
 * ({@link PaymentVerification#MANUAL}; Req 9.4, BR7).
 *
 * <h2>Allocation (Req 9.1, 9.5, BR4)</h2>
 * The amount is applied to the targeted invoices oldest billing period first; each invoice receives
 * {@code min(remaining, outstanding)} so no invoice balance ever drops below zero. Invoice status
 * becomes {@code partially_paid} or {@code paid}. Any excess over the targeted outstanding balance
 * is added to the paying flat's unallocated account credit in the same transaction (never
 * discarded; Req 9.5, BR4), so {@code allocatedAmount + creditedAmount == amount}.
 *
 * <h2>Credit allocation (Req 9.6)</h2>
 * An authorized actor later applies a flat's unallocated credit to its invoices with
 * {@link #allocateCredit}: the credit balance and the targeted invoice balances each fall by the
 * same amount, never driving either below zero.
 *
 * <h2>Authorization</h2>
 * Recording requires {@code PAYMENT_RECORD}; allocating credit requires {@code PAYMENT_ADJUST} (the
 * "record payment adjustments/credits/refunds" row of the matrix; Society_Admin, Accountant). Reads
 * require {@code DUES_VIEW}: society-scope roles see every receipt and every flat's credit,
 * flat-scope residents only those of flats they are actively associated with (others are not-found;
 * Req 1.7).
 */
public interface PaymentService {

    /**
     * Records a payment, creating the receipt, its payment and its allocations, updating invoice
     * statuses, crediting any overpayment excess to the flat and writing the
     * {@code PAYMENT_RECORDED} audit record in one transaction.
     *
     * @throws com.societix.common.api.ValidationException missing/blank reference or date, amount not
     *         positive or not a whole number of paisa, future date, unknown flat, invoice not found /
     *         of another flat / void (no receipt is created)
     * @throws com.societix.common.api.ConflictException the external reference already exists in this
     *         Society; the existing receipt and invoice balances are unchanged (Req 9.9)
     */
    ReceiptView recordPayment(RecordPaymentInput input);

    /** Receipts visible to the actor, newest first; every filter is optional. */
    PageResponse<ReceiptSummaryView> listReceipts(UUID flatId, LocalDate receivedFrom, LocalDate receivedTo,
            int page, int size);

    /** One receipt with its allocations. */
    ReceiptView getReceipt(UUID receiptId);

    /**
     * Applies a flat's unallocated account credit to its invoices (Req 9.6). Locks the flat's credit
     * row and the target invoices, allocates {@code min(remaining credit, invoice outstanding)}
     * oldest period first (or to the selected invoices), reduces the credit balance and each invoice
     * balance by the same amount (never below zero), updates invoice statuses, stores the
     * allocations and writes a {@code CREDIT_ALLOCATED} audit record, all in one transaction.
     *
     * @throws com.societix.common.api.ValidationException unknown flat, or an invoice not found / of
     *         another flat / void
     * @throws com.societix.common.api.ConflictException the flat has no credit / a zero balance, or
     *         the targeted invoices have nothing outstanding (nothing to allocate)
     */
    CreditAllocationResultView allocateCredit(AllocateCreditInput input);

    /** A flat's unallocated account-credit balance; zero (and a {@code null} id) when none exists. */
    CreditView getCredit(UUID flatId);

    /** Credit balances visible to the actor; a flat filter is optional. */
    PageResponse<CreditView> listCredits(UUID flatId, int page, int size);

    /**
     * Records an explicit, authorized adjustment to a flat's dues or credit (Req 9.8, BR12). Locks
     * the targeted invoice (when given) and the flat's credit row, applies a signed, whole-paisa
     * change as a {@code payment_ledger} entry, updates the invoice status or the credit balance,
     * and writes a {@code PAYMENT_ADJUSTED} audit record — all in one transaction. The invoice's
     * billed total and lines are never rewritten (Req 9.8, BR12); the change is a separate ledger
     * movement. An adjustment never drives an invoice below zero, above its billed total's
     * remaining, or the credit balance below zero. Requires {@code PAYMENT_ADJUST}.
     *
     * @throws com.societix.common.api.ValidationException missing/blank reason, zero or sub-paisa
     *         amount, unknown flat, or an invoice not found / of another flat / void
     * @throws com.societix.common.api.ConflictException the adjustment would overdraw the invoice
     *         outstanding or the flat's credit balance
     */
    AdjustmentResultView recordAdjustment(AdjustmentInput input);

    /**
     * Returns unallocated account credit to the payer (Req 9.7, BR4): reduces the flat's credit
     * balance (never below zero) and records a negative {@code refund} entry in the ledger, so an
     * overpayment is never silently discarded. Writes a {@code PAYMENT_REFUNDED} audit record in
     * the same transaction. Requires {@code PAYMENT_ADJUST}.
     *
     * @throws com.societix.common.api.ValidationException missing/blank reason, non-positive or
     *         sub-paisa amount, or unknown flat
     * @throws com.societix.common.api.ConflictException the flat has no credit, or the amount
     *         exceeds the unallocated balance
     */
    RefundResultView recordRefund(RefundInput input);

    /**
     * A flat's auditable payment ledger within an optional date window, chronological (oldest
     * first) — the flat's statement (Req 9.7). Scoped like receipts: society-scope roles see any
     * flat; flat-scope residents only their own flats (others are not-found, Req 1.7).
     *
     * @throws com.societix.common.api.NotFoundException the flat is not visible to the actor
     */
    List<LedgerEntryView> listLedger(UUID flatId, LocalDate from, LocalDate to);
}
