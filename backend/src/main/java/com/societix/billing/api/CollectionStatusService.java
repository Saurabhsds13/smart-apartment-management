package com.societix.billing.api;

import java.time.YearMonth;

/**
 * Per-flat collection status read model (task 24.1; Req 8.12, G3): for each flat of the current
 * Society, the invoiced amount, amount paid and outstanding balance within the Tenant_Context.
 *
 * <p>Requires {@code DUES_VIEW}. SOCIETY-scope roles (Society_Admin, Accountant) see every flat,
 * including flats with no invoices (zero rows); FLAT-scope roles (Owner, Tenant_Resident) see only
 * their actively associated flats; an ASSIGNED-only grant (Auditor) sees nothing (fail closed).
 * Void invoices are never counted as invoiced.
 */
public interface CollectionStatusService {

    /**
     * @param period billing period, or {@code null} for all periods
     * @param query  optional case-insensitive filter on flat identifier or building name
     * @param page   zero-based page index (normalized)
     * @param size   page size (clamped to the platform maximum)
     */
    CollectionStatusView collectionStatus(YearMonth period, String query, int page, int size);
}
