package com.societix.platformadmin.internal;

import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.societix.audit.api.AuditEntry;
import com.societix.audit.api.AuditService;
import com.societix.authorization.api.Actor;
import com.societix.authorization.api.AuthorizationService;
import com.societix.authorization.api.CurrentActor;
import com.societix.authorization.api.Permission;
import com.societix.common.api.NotFoundException;
import com.societix.common.api.ValidationException;
import com.societix.platformadmin.api.PlatformAdministrationService;
import com.societix.tenancy.api.PlatformMetrics;
import com.societix.tenancy.api.PlatformMetricsProvider;
import com.societix.tenancy.api.SocietyDirectory;
import com.societix.tenancy.api.SocietyProvisioning;
import com.societix.tenancy.api.SocietySummary;

/**
 * Default {@link PlatformAdministrationService} — society suspension/reactivation, audited
 * drill-down, and aggregate platform metrics (task 32.2; Req 1.14, 13.3-13.7, BR9).
 *
 * <p>Each state-changing or data-accessing operation runs in one {@link Transactional transaction}
 * so the change (or access) and its audit record commit atomically. The {@link AuditService} joins
 * this transaction with mandatory propagation (Req 13.5, 16.1): if the audit write fails, the whole
 * operation fails.
 *
 * <h2>Ordering for the drill-down (Req 13.7, 1.14)</h2>
 * The drill-down records its audit entry <em>before</em> loading the society snapshot, and the two
 * share a transaction. So the only way the access commits is with a committed audit record already
 * in front of it — there is no access without a preceding, durable audit record.
 */
@Service
class PlatformAdministrationServiceImpl implements PlatformAdministrationService {

    static final String ACTION_SUSPENDED = "SOCIETY_SUSPENDED";
    static final String ACTION_REACTIVATED = "SOCIETY_REACTIVATED";
    static final String ACTION_DRILLDOWN = "SOCIETY_DRILLDOWN_ACCESSED";
    static final String TARGET_TYPE = "Society";

    private final CurrentActor currentActor;
    private final AuthorizationService authorizationService;
    private final SocietyProvisioning societyProvisioning;
    private final SocietyDirectory societyDirectory;
    private final PlatformMetricsProvider metricsProvider;
    private final AuditService auditService;

    PlatformAdministrationServiceImpl(
            CurrentActor currentActor,
            AuthorizationService authorizationService,
            SocietyProvisioning societyProvisioning,
            SocietyDirectory societyDirectory,
            PlatformMetricsProvider metricsProvider,
            AuditService auditService) {
        this.currentActor = currentActor;
        this.authorizationService = authorizationService;
        this.societyProvisioning = societyProvisioning;
        this.societyDirectory = societyDirectory;
        this.metricsProvider = metricsProvider;
        this.auditService = auditService;
    }

    @Override
    @Transactional
    public void suspendSociety(UUID societyId, String reason) {
        Actor actor = currentActor.require();
        // Platform-scope authority to change a society's lifecycle (Req 13.3). A non-platform-admin
        // is denied before any state change or audit write.
        authorizationService.checkPermission(actor, Permission.SOCIETY_LIFECYCLE_MANAGE);
        String cleanReason = requireReason(reason);
        requireSociety(societyId);

        // Status flip: blocks sign-in, retains all data (BR9). Idempotent if already suspended.
        societyProvisioning.suspend(societyId);

        auditService.record(AuditEntry.builder()
                .societyId(societyId)
                .actorUserId(actor.userId())
                .action(ACTION_SUSPENDED)
                .targetType(TARGET_TYPE)
                .targetId(societyId.toString())
                .afterSummary(reasonSummary("suspended", cleanReason))
                .build());
    }

    @Override
    @Transactional
    public void reactivateSociety(UUID societyId, String reason) {
        Actor actor = currentActor.require();
        authorizationService.checkPermission(actor, Permission.SOCIETY_LIFECYCLE_MANAGE);
        String cleanReason = requireReason(reason);
        requireSociety(societyId);

        // Restore sign-in (Req 13.4). Idempotent if already active.
        societyProvisioning.reactivate(societyId);

        auditService.record(AuditEntry.builder()
                .societyId(societyId)
                .actorUserId(actor.userId())
                .action(ACTION_REACTIVATED)
                .targetType(TARGET_TYPE)
                .targetId(societyId.toString())
                .afterSummary(reasonSummary("active", cleanReason))
                .build());
    }

    @Override
    @Transactional
    public SocietySnapshot drillDownIntoSociety(UUID societyId, String reason) {
        Actor actor = currentActor.require();
        // Cross-society access is permitted only through this audited platform path (Req 1.14).
        authorizationService.checkPermission(actor, Permission.SOCIETY_LIFECYCLE_MANAGE);
        String cleanReason = requireReason(reason);
        if (societyId == null) {
            throw new NotFoundException("Society not found.");
        }

        // Req 13.7/1.14: the audit record is written BEFORE the data is read. Both share this
        // transaction, so a committed access is always preceded by a committed audit record.
        auditService.record(AuditEntry.builder()
                .societyId(societyId)
                .actorUserId(actor.userId())
                .action(ACTION_DRILLDOWN)
                .targetType(TARGET_TYPE)
                .targetId(societyId.toString())
                .afterSummary(reasonSummary("drill-down", cleanReason))
                .build());

        SocietySummary summary = societyDirectory.findById(societyId)
                .orElseThrow(() -> new NotFoundException("Society not found."));
        return new SocietySnapshot(summary.id(), summary.name(), summary.active());
    }

    @Override
    @Transactional(readOnly = true)
    public PlatformMetricsView platformMetrics() {
        Actor actor = currentActor.require();
        authorizationService.checkPermission(actor, Permission.PLATFORM_METRICS_VIEW);
        PlatformMetrics m = metricsProvider.societyMetrics();
        return new PlatformMetricsView(m.totalSocieties(), m.activeSocieties(), m.suspendedSocieties());
    }

    /** Validates the society exists, surfacing the generic not-found otherwise. */
    private void requireSociety(UUID societyId) {
        if (societyId == null || societyDirectory.findById(societyId).isEmpty()) {
            throw new NotFoundException("Society not found.");
        }
    }

    private static String requireReason(String reason) {
        String trimmed = reason == null ? "" : reason.trim();
        if (trimmed.isEmpty()) {
            throw new ValidationException("reason", "required",
                    "A reason is required for this platform-administration action.");
        }
        return trimmed;
    }

    /** Builds a compact-JSON summary with the resulting status and the operator's reason. */
    private static String reasonSummary(String status, String reason) {
        return "{\"status\":\"" + status + "\",\"reason\":\"" + escapeJson(reason) + "\"}";
    }

    /** Minimal JSON string escaping for the reason embedded in the audit summary. */
    private static String escapeJson(String value) {
        StringBuilder sb = new StringBuilder(value.length() + 8);
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> sb.append(c);
            }
        }
        return sb.toString();
    }
}
