package com.societix.billing.api;

import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Service-provider interface through which the collection-status read model (task 24.1; Req 8.12)
 * learns how much of each flat's invoiced amount has been paid.
 *
 * <p><b>Why an SPI:</b> per design "Module Responsibilities" {@code payments} depends on
 * {@code billing}, never the reverse. Billing therefore declares this interface and the payments
 * module (milestone M6, tasks 25.x) implements it as a Spring bean. Billing looks it up optionally
 * ({@code ObjectProvider}); until a bean exists every flat's paid amount is
 * {@link com.societix.common.api.Money#ZERO}, so collection status shows the full invoiced amount as
 * outstanding. No module cycle is introduced.
 *
 * <p><b>Contract for implementations</b> (design "Payments, credits, allocations"):
 * <ul>
 *   <li>"Paid" of a flat is the sum of {@code receipt_allocations} plus {@code credit_allocations}
 *       applied to that flat's <em>non-void</em> invoices of {@code period} (all periods when
 *       {@code period} is {@code null}). Unallocated account credit (overpayment, Req 9.5, BR4) is
 *       NOT paid against an invoice and must not be included.</li>
 *   <li>Every value is a non-negative whole number of paisa at scale 2. Because an allocation never
 *       drives an invoice balance below zero (Req 9.5, 9.6), a flat's paid amount never exceeds its
 *       invoiced amount.</li>
 *   <li>Scoped to {@code societyId} (Req 1.1, BR1); flats outside {@code flatIds} may be omitted and
 *       a missing flat means zero paid. The caller has already authorized the read, so the
 *       implementation performs no permission check of its own.</li>
 * </ul>
 */
public interface PaidAmountProvider {

    /**
     * @param societyId the current Society (Tenant_Context)
     * @param period    the billing period, or {@code null} for all periods
     * @param flatIds   the flats the caller is interested in (never {@code null}, may be empty)
     * @return paid amount per flat id; absent flats are treated as zero paid
     */
    Map<UUID, BigDecimal> paidByFlat(UUID societyId, YearMonth period, Set<UUID> flatIds);
}
