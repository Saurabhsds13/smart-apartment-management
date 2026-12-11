package com.societix.compliance.internal;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.EnumSet;
import java.util.List;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.societix.audit.api.AuditEntry;
import com.societix.audit.api.AuditService;
import com.societix.authorization.api.Actor;
import com.societix.authorization.api.AuthorizationService;
import com.societix.authorization.api.CurrentActor;
import com.societix.authorization.api.Permission;
import com.societix.common.api.ConflictException;
import com.societix.common.api.NotFoundException;
import com.societix.common.api.PageQuery;
import com.societix.common.api.PageResponse;
import com.societix.common.api.ValidationException;
import com.societix.compliance.api.GrievanceService;
import com.societix.compliance.api.GrievanceStatus;
import com.societix.compliance.api.GrievanceView;
import com.societix.tenancy.api.TenantContext;
import com.societix.tenancy.api.TenantDataScope;

/**
 * Default {@link GrievanceService} (task 36.2; Req 25.4). Arms tenant isolation, authorizes
 * server-side, and records an audit entry in the same transaction as each change. The society is
 * always the session's, and a grievance of another Society is not-found.
 */
@Service
class GrievanceServiceImpl implements GrievanceService {

    static final int MAX_DETAILS = 2000;
    static final int MAX_NOTE = 2000;
    static final String RAISED = "GRIEVANCE_RAISED";
    static final String STATUS_CHANGED = "GRIEVANCE_STATUS_CHANGED";
    private static final String NOT_FOUND = "The requested resource was not found.";

    private final GrievanceRepository grievances;
    private final TenantDataScope tenantDataScope;
    private final TenantContext tenantContext;
    private final CurrentActor currentActor;
    private final AuthorizationService authorization;
    private final AuditService audit;
    private final Clock clock;

    GrievanceServiceImpl(GrievanceRepository grievances, TenantDataScope tenantDataScope,
                         TenantContext tenantContext, CurrentActor currentActor,
                         AuthorizationService authorization, AuditService audit, Clock clock) {
        this.grievances = grievances;
        this.tenantDataScope = tenantDataScope;
        this.tenantContext = tenantContext;
        this.currentActor = currentActor;
        this.authorization = authorization;
        this.audit = audit;
        this.clock = clock;
    }

    @Override
    @Transactional
    public GrievanceView raise(String details) {
        tenantDataScope.activate();
        Actor actor = currentActor.require();
        UUID societyId = tenantContext.currentSocietyId();
        String text = details == null ? "" : details.strip();
        if (text.isEmpty()) {
            throw new ValidationException("details", "required", "Describe your concern.");
        }
        if (text.length() > MAX_DETAILS) {
            throw new ValidationException("details", "too-long",
                    "Use at most " + MAX_DETAILS + " characters.");
        }
        Grievance saved = grievances.saveAndFlush(
                new Grievance(societyId, actor.userId(), text, OffsetDateTime.now(clock)));
        // The grievance text is personal data: the audit summary carries ids and status only.
        audit.record(AuditEntry.builder()
                .societyId(societyId)
                .actorUserId(actor.userId())
                .action(RAISED)
                .targetType("Grievance")
                .targetId(saved.getId().toString())
                .afterSummary("{\"status\":\"OPEN\"}")
                .build());
        return toView(saved);
    }

    @Override
    @Transactional(readOnly = true)
    public PageResponse<GrievanceView> mine(int page, int size) {
        tenantDataScope.activate();
        Actor actor = currentActor.require();
        UUID societyId = tenantContext.currentSocietyId();
        Page<Grievance> result = grievances.findRaisedBy(societyId, actor.userId(), pageable(page, size));
        return toPage(result);
    }

    @Override
    @Transactional(readOnly = true)
    public PageResponse<GrievanceView> list(GrievanceStatus status, int page, int size) {
        tenantDataScope.activate();
        authorization.checkPermission(currentActor.require(), Permission.PRIVACY_REQUEST_HANDLE);
        UUID societyId = tenantContext.currentSocietyId();
        var statuses = status == null ? EnumSet.allOf(GrievanceStatus.class) : EnumSet.of(status);
        return toPage(grievances.findByStatuses(societyId, statuses, pageable(page, size)));
    }

    @Override
    @Transactional(readOnly = true)
    public GrievanceView get(UUID id) {
        tenantDataScope.activate();
        authorization.checkPermission(currentActor.require(), Permission.PRIVACY_REQUEST_HANDLE);
        return toView(find(id));
    }

    @Override
    @Transactional
    public GrievanceView updateStatus(UUID id, GrievanceStatus next, String resolutionNote) {
        tenantDataScope.activate();
        Actor actor = currentActor.require();
        authorization.checkPermission(actor, Permission.PRIVACY_REQUEST_HANDLE);
        if (next == null) {
            throw new ValidationException("status", "required", "Choose a status.");
        }
        String note = resolutionNote == null || resolutionNote.isBlank() ? null : resolutionNote.strip();
        if (note != null && note.length() > MAX_NOTE) {
            throw new ValidationException("resolutionNote", "too-long",
                    "Use at most " + MAX_NOTE + " characters.");
        }
        Grievance grievance = find(id);
        GrievanceStatus before = grievance.getStatus();
        if (!before.canMoveTo(next)) {
            throw new ConflictException("A grievance that is " + before + " cannot move to " + next + ".");
        }
        grievance.moveTo(next, note != null ? note : grievance.getResolutionNote(),
                actor.userId(), OffsetDateTime.now(clock));
        try {
            grievances.saveAndFlush(grievance);
        } catch (ObjectOptimisticLockingFailureException e) {
            throw new ConflictException("The grievance was changed by someone else. Reload and try again.");
        }
        audit.record(AuditEntry.builder()
                .societyId(grievance.getSocietyId())
                .actorUserId(actor.userId())
                .action(STATUS_CHANGED)
                .targetType("Grievance")
                .targetId(id.toString())
                .beforeSummary("{\"status\":\"" + before + "\"}")
                .afterSummary("{\"status\":\"" + next + "\"}")
                .build());
        return toView(grievance);
    }

    private Grievance find(UUID id) {
        if (id == null) {
            throw new NotFoundException(NOT_FOUND);
        }
        return grievances.findBySocietyIdAndId(tenantContext.currentSocietyId(), id)
                .orElseThrow(() -> new NotFoundException(NOT_FOUND));
    }

    private static PageRequest pageable(int page, int size) {
        return PageRequest.of(PageQuery.normalizePage(page), PageQuery.clampSize(size),
                Sort.by(Sort.Direction.DESC, "createdAt"));
    }

    private static PageResponse<GrievanceView> toPage(Page<Grievance> page) {
        List<GrievanceView> content = page.getContent().stream().map(GrievanceServiceImpl::toView).toList();
        return PageResponse.of(content, page.getNumber(), page.getSize(), page.getTotalElements());
    }

    static GrievanceView toView(Grievance g) {
        return new GrievanceView(g.getId(), g.getRaisedByUserId(), g.getDetails(), g.getStatus(),
                g.getResolutionNote(), g.getHandledByUserId(), g.getHandledAt(), g.getCreatedAt());
    }
}