package com.societix.visitor.api;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * Service-provider interface through which the retention subsystem (task 35.1; Req 18.4, 25.5,
 * BR14) asks the visitor module to purge expired visitor records of one Society.
 *
 * <p><b>Why an SPI (module boundaries):</b> per design "Module Responsibilities" the retention
 * module orchestrates category-specific retention but must not reach into another module's tables
 * — {@code visitor_records} is owned by the visitor module. Visitor therefore exposes this
 * tenant-scoped purge operation, mirroring the {@link com.societix.billing.api.PaidAmountProvider}
 * pattern, and the retention job calls it. The retention job has already armed the single-society
 * tenant scope (Hibernate filter + RLS GUC) for {@code societyId} before calling, so this operation
 * can only ever touch that one Society's rows (Req 1.10).
 *
 * <p><b>Preservation (Req 18.4, 25.5, design "Data Retention"):</b> only visitor records that have
 * already <em>exited</em> and whose entry is older than the cutoff are removed. A visitor still
 * inside the premises is operational, not expired, and is never removed. Financial, audit, and
 * legal-hold records are not visitor records and are untouched by this operation.
 */
public interface VisitorRetention {

    /**
     * Permanently removes this Society's EXITED visitor records whose entry time is strictly before
     * {@code cutoff}, and returns how many were removed. Records still inside are preserved.
     *
     * <p>The caller must have armed the tenant scope for {@code societyId} (the retention job does
     * this via {@code TenantJobScope}); the {@code societyId} is also bound into the delete predicate
     * as defence in depth, so the operation cannot remove another society's rows.
     *
     * @param societyId the single owning Society whose records are being purged (never {@code null})
     * @param cutoff    the retention cutoff; records that entered before this instant are expired
     * @return the number of visitor records removed
     */
    int purgeExitedVisitorsEnteredBefore(UUID societyId, OffsetDateTime cutoff);
}
