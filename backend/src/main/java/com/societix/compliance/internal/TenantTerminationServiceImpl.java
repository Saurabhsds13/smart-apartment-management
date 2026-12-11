package com.societix.compliance.internal;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Service;

import com.societix.audit.api.AuditEntry;
import com.societix.audit.api.AuditService;
import com.societix.authorization.api.Actor;
import com.societix.authorization.api.AuthorizationException;
import com.societix.authorization.api.AuthorizationService;
import com.societix.authorization.api.CurrentActor;
import com.societix.authorization.api.Permission;
import com.societix.common.api.ConflictException;
import com.societix.common.api.NotFoundException;
import com.societix.common.api.ValidationException;
import com.societix.compliance.api.SocietyDataContributor;
import com.societix.compliance.api.TenantTerminationService;
import com.societix.tenancy.api.SocietyDirectory;
import com.societix.tenancy.api.SocietySummary;
import com.societix.tenancy.api.TenantJobScope;

/**
 * Default {@link TenantTerminationService} (task 36.2; Req 25.9).
 *
 * <p>Platform_Admin only. The Society must already be suspended, i.e. its tenancy has ended; an
 * active Society is never exported or deleted here. Every contributor runs inside
 * {@link TenantJobScope#callInSociety}, which arms the Hibernate filter and RLS GUC for exactly
 * this Society in one transaction. The audit record is written inside that same transaction, so
 * a deletion that commits always has its audit entry, and a failed audit write rolls the deletion
 * back (Req 16.1). Audit records are append-only and are never deleted.
 */
@Service
class TenantTerminationServiceImpl implements TenantTerminationService {

    static final String EXPORTED = "TENANT_DATA_EXPORTED";
    static final String DELETED = "TENANT_DATA_DELETED";

    private final List<SocietyDataContributor> contributors;
    private final SocietyDirectory societies;
    private final TenantJobScope tenantJobScope;
    private final CurrentActor currentActor;
    private final AuthorizationService authorization;
    private final AuditService audit;
    private final Clock clock;

    TenantTerminationServiceImpl(List<SocietyDataContributor> contributors, SocietyDirectory societies,
                                 TenantJobScope tenantJobScope, CurrentActor currentActor,
                                 AuthorizationService authorization, AuditService audit, Clock clock) {
        this.contributors = List.copyOf(contributors);
        this.societies = societies;
        this.tenantJobScope = tenantJobScope;
        this.currentActor = currentActor;
        this.authorization = authorization;
        this.audit = audit;
        this.clock = clock;
    }

    @Override
    public TenantDataExport exportSocietyData(UUID societyId, String reason) {
        Actor actor = authorize();
        String cleanReason = requireReason(reason);
        requireTerminated(societyId);
        return tenantJobScope.callInSociety(societyId, () -> {
            Map<String, List<Map<String, Object>>> sections = new LinkedHashMap<>();
            for (SocietyDataContributor c : contributors) {
                sections.put(c.section(), c.exportData(societyId));
            }
            audit.record(AuditEntry.builder()
                    .societyId(societyId)
                    .actorUserId(actor.userId())
                    .action(EXPORTED)
                    .targetType("Society")
                    .targetId(societyId.toString())
                    .afterSummary("{\"reason\":\"" + escape(cleanReason) + "\"}")
                    .build());
            return new TenantDataExport(societyId, OffsetDateTime.now(clock), sections);
        });
    }

    @Override
    public DeletionResult deleteSocietyData(UUID societyId, String reason, boolean exportAcknowledged) {
        Actor actor = authorize();
        String cleanReason = requireReason(reason);
        requireTerminated(societyId);
        if (!exportAcknowledged) {
            throw new ValidationException("exportAcknowledged", "required",
                    "Confirm the Society's data has been exported before deleting it.");
        }
        return tenantJobScope.callInSociety(societyId, () -> {
            Map<String, Integer> deleted = new LinkedHashMap<>();
            for (SocietyDataContributor c : contributors) {
                deleted.put(c.section(), c.deleteData(societyId));
            }
            audit.record(AuditEntry.builder()
                    .societyId(societyId)
                    .actorUserId(actor.userId())
                    .action(DELETED)
                    .targetType("Society")
                    .targetId(societyId.toString())
                    .afterSummary("{\"reason\":\"" + escape(cleanReason) + "\"}")
                    .build());
            return new DeletionResult(societyId, deleted);
        });
    }

    private Actor authorize() {
        Actor actor = currentActor.require();
        authorization.checkPermission(actor, Permission.PRIVACY_REQUEST_HANDLE);
        if (!actor.platformAdmin()) {
            throw new AuthorizationException();
        }
        return actor;
    }

    private void requireTerminated(UUID societyId) {
        SocietySummary society = societyId == null ? null : societies.findById(societyId).orElse(null);
        if (society == null) {
            throw new NotFoundException("Society not found.");
        }
        if (society.active()) {
            throw new ConflictException(
                    "The Society's tenancy has not been terminated; suspend it before export or deletion.");
        }
    }

    private static String requireReason(String reason) {
        String trimmed = reason == null ? "" : reason.trim();
        if (trimmed.isEmpty()) {
            throw new ValidationException("reason", "required", "A reason is required for this action.");
        }
        return trimmed;
    }

    private static String escape(String value) {
        return value.replace("\\", "\\\\").replace("\"", "\\\"")
                .replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t");
    }
}