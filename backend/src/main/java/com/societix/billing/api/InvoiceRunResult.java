package com.societix.billing.api;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/**
 * Outcome of an invoice run for one billing period (task 23.2; Req 8.5, 8.8).
 *
 * @param billingPeriod  the period, {@code YYYY-MM}
 * @param outcome        whether invoices were generated or no flat was applicable
 * @param flatCount      flats of the Society considered by the run
 * @param invoiceCount   invoices created (one per applicable flat; 0 when none is applicable)
 * @param totalAmount    sum of the created invoices' totals, scale 2
 * @param skippedFlats   flats considered but not invoiced, each with the reason (empty when every
 *                       flat was invoiced or the Society has no flats)
 */
public record InvoiceRunResult(
        String billingPeriod,
        Outcome outcome,
        int flatCount,
        int invoiceCount,
        BigDecimal totalAmount,
        List<SkippedFlat> skippedFlats) {

    public InvoiceRunResult {
        skippedFlats = skippedFlats == null ? List.of() : List.copyOf(skippedFlats);
    }

    /** Run outcome. A duplicate run is not an outcome: it is rejected with a conflict (Req 8.11). */
    public enum Outcome {
        /** One invoice was created per applicable flat. */
        GENERATED,
        /** The Society has no flats, or no charge rule applies in the period: nothing was created (Req 8.8). */
        NO_APPLICABLE_FLATS
    }

    /** Why a flat of the Society received no invoice in this run. */
    public enum SkipReason {
        /** No active charge rule has a version billable in the period, so the flat is not applicable. */
        NO_CHARGE_RULE_IN_EFFECT
    }

    /** A flat the run did not invoice, and why. */
    public record SkippedFlat(UUID flatId, String flatIdentifier, SkipReason reason) {
    }
}
