package com.societix.platformadmin.api;

import java.util.UUID;

/**
 * Platform-administration operations a Platform_Admin performs across societies (task 32.2;
 * design.md "platform-admin"; Req 1.14, 13.3, 13.4, 13.5, 13.6, 13.7, BR9).
 *
 * <p>Every operation here is authorized against the Permission Matrix and runs in a single
 * transaction so the state change (or the data access, for a drill-down) and its audit record
 * commit atomically (Req 13.5).
 *
 * <h2>Suspension / reactivation (Req 13.3, 13.4, BR9)</h2>
 * {@link #suspendSociety(UUID, String)} and {@link #reactivateSociety(UUID, String)} require
 * {@code SOCIETY_LIFECYCLE_MANAGE} at platform scope. Suspension is a status flip that blocks
 * sign-in while retaining all tenant-owned data (BR9); reactivation restores sign-in. Both write a
 * {@code SOCIETY_SUSPENDED} / {@code SOCIETY_REACTIVATED} audit record naming the acting
 * Platform_Admin, the affected society, and the supplied reason, in the same transaction as the
 * flip (Req 13.5). Both are idempotent: suspending an already-suspended society (or reactivating an
 * already-active one) still records the administrative action and leaves the society in the
 * requested state, so the audit trail reflects that the operator took the action.
 *
 * <h2>Audited drill-down (Req 13.6, 13.7, 1.14)</h2>
 * {@link #drillDownIntoSociety(UUID, String)} is the single, audited path by which a Platform_Admin
 * may look into a specific society's data. The audit record is written <strong>before</strong> the
 * society data is returned (Req 13.7, 1.14 "before the access completes"): because the audit write
 * and the read share one transaction, there is no committed access that is not preceded by a
 * committed audit record. The drill-down intentionally exposes only a minimal {@link SocietySnapshot}
 * (identity, name, lifecycle status) rather than resident-facing records.
 *
 * <h2>Platform metrics (Req 13.6, 13.7)</h2>
 * {@link #platformMetrics()} requires {@code PLATFORM_METRICS_VIEW} at platform scope and returns
 * only aggregate society counts — never any single society's row — keeping the metrics path free of
 * cross-tenant row-level data.
 */
public interface PlatformAdministrationService {

    /**
     * A minimal, read-only view of a single society returned by an audited drill-down (Req 13.7).
     * Deliberately limited to non-sensitive identity/state so the drill-down does not become a
     * backdoor into resident-facing tenant data.
     *
     * @param societyId the society id
     * @param name      the society display name
     * @param active    {@code true} if active, {@code false} if suspended
     */
    record SocietySnapshot(UUID societyId, String name, boolean active) {
    }

    /**
     * Platform-wide aggregate counts returned by {@link #platformMetrics()} (Req 13.6, 13.7).
     * Carries only totals — no per-society data.
     *
     * @param totalSocieties     total number of societies
     * @param activeSocieties    number of active societies
     * @param suspendedSocieties number of suspended societies
     */
    record PlatformMetricsView(long totalSocieties, long activeSocieties, long suspendedSocieties) {
    }

    /**
     * Suspends {@code societyId}, blocking its users' sign-in while retaining all of its data
     * (Req 13.3, BR9), and records a {@code SOCIETY_SUSPENDED} audit entry in the same transaction
     * (Req 13.5).
     *
     * @param societyId the society to suspend
     * @param reason    a required, non-blank operator-supplied reason for the suspension
     * @throws com.societix.authorization.api.AuthorizationException if the caller is not a
     *     Platform_Admin with society-lifecycle authority
     * @throws com.societix.common.api.ValidationException if {@code reason} is missing/blank
     * @throws com.societix.common.api.NotFoundException if no such society exists
     */
    void suspendSociety(UUID societyId, String reason);

    /**
     * Reactivates a suspended {@code societyId}, restoring sign-in for its users (Req 13.4), and
     * records a {@code SOCIETY_REACTIVATED} audit entry in the same transaction (Req 13.5).
     *
     * @param societyId the society to reactivate
     * @param reason    a required, non-blank operator-supplied reason for the reactivation
     * @throws com.societix.authorization.api.AuthorizationException if the caller is not a
     *     Platform_Admin with society-lifecycle authority
     * @throws com.societix.common.api.ValidationException if {@code reason} is missing/blank
     * @throws com.societix.common.api.NotFoundException if no such society exists
     */
    void reactivateSociety(UUID societyId, String reason);

    /**
     * Performs an audited drill-down into {@code societyId}, recording a
     * {@code SOCIETY_DRILLDOWN_ACCESSED} audit entry <strong>before</strong> returning the society's
     * snapshot (Req 13.6, 13.7, 1.14). The audit write and the read share one transaction, so no
     * committed access occurs without a committed preceding audit record.
     *
     * @param societyId the society to drill into
     * @param reason    a required, non-blank operator-supplied reason for the access
     * @return a minimal snapshot of the society
     * @throws com.societix.authorization.api.AuthorizationException if the caller is not a
     *     Platform_Admin with society-lifecycle authority
     * @throws com.societix.common.api.ValidationException if {@code reason} is missing/blank
     * @throws com.societix.common.api.NotFoundException if no such society exists
     */
    SocietySnapshot drillDownIntoSociety(UUID societyId, String reason);

    /**
     * Returns platform-wide aggregate society counts (Req 13.6, 13.7). The result is aggregate-only
     * and contains no individual society's tenant-owned data.
     *
     * @return the aggregate platform metrics
     * @throws com.societix.authorization.api.AuthorizationException if the caller is not a
     *     Platform_Admin permitted to view platform metrics
     */
    PlatformMetricsView platformMetrics();
}
