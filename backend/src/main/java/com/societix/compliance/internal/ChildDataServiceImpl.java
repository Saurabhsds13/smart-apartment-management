package com.societix.compliance.internal;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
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
import com.societix.compliance.api.ChildDataHandling;
import com.societix.compliance.api.ChildDataService;
import com.societix.identity.api.SocietyMemberDirectory;
import com.societix.tenancy.api.TenantContext;
import com.societix.tenancy.api.TenantDataScope;

/** Default {@link ChildDataService} (task 36.2; Req 25.8). */
@Service
class ChildDataServiceImpl implements ChildDataService {

    static final String FLAGGED = "CHILD_DATA_FLAGGED";
    static final String UNFLAGGED = "CHILD_DATA_UNFLAGGED";
    private static final String NOT_FOUND = "The requested resource was not found.";

    private final ChildDataFlagRepository flags;
    private final SocietyMemberDirectory members;
    private final TenantDataScope tenantDataScope;
    private final TenantContext tenantContext;
    private final CurrentActor currentActor;
    private final AuthorizationService authorization;
    private final AuditService audit;
    private final Clock clock;

    ChildDataServiceImpl(ChildDataFlagRepository flags, SocietyMemberDirectory members,
                         TenantDataScope tenantDataScope, TenantContext tenantContext,
                         CurrentActor currentActor, AuthorizationService authorization,
                         AuditService audit, Clock clock) {
        this.flags = flags;
        this.members = members;
        this.tenantDataScope = tenantDataScope;
        this.tenantContext = tenantContext;
        this.currentActor = currentActor;
        this.authorization = authorization;
        this.audit = audit;
        this.clock = clock;
    }

    @Override
    @Transactional
    public ChildFlag flag(UUID subjectUserId, ChildDataHandling handling) {
        tenantDataScope.activate();
        Actor actor = currentActor.require();
        authorization.checkPermission(actor, Permission.PRIVACY_REQUEST_HANDLE);
        UUID societyId = tenantContext.currentSocietyId();
        if (handling == null) {
            throw new ValidationException("handling", "required", "Choose the handling to apply.");
        }
        // A user outside this Society looks the same as a missing one (Req 1.7).
        if (subjectUserId == null || !members.isActiveMember(societyId, subjectUserId)) {
            throw new NotFoundException(NOT_FOUND);
        }
        ChildDataFlag flag = flags.findBySocietyIdAndSubjectUserId(societyId, subjectUserId).orElse(null);
        if (flag == null) {
            flag = new ChildDataFlag(societyId, subjectUserId, handling, actor.userId(),
                    OffsetDateTime.now(clock));
        } else {
            flag.reconfigure(handling, actor.userId());
        }
        flags.saveAndFlush(flag);
        audit.record(AuditEntry.builder()
                .societyId(societyId)
                .actorUserId(actor.userId())
                .action(FLAGGED)
                .targetType("ChildDataFlag")
                .targetId(subjectUserId.toString())
                .afterSummary("{\"handling\":\"" + handling + "\"}")
                .build());
        return new ChildFlag(subjectUserId, handling);
    }

    @Override
    @Transactional
    public void unflag(UUID subjectUserId) {
        tenantDataScope.activate();
        Actor actor = currentActor.require();
        authorization.checkPermission(actor, Permission.PRIVACY_REQUEST_HANDLE);
        UUID societyId = tenantContext.currentSocietyId();
        ChildDataFlag flag = subjectUserId == null ? null
                : flags.findBySocietyIdAndSubjectUserId(societyId, subjectUserId).orElse(null);
        if (flag == null) {
            throw new NotFoundException(NOT_FOUND);
        }
        flags.delete(flag);
        flags.flush();
        audit.record(AuditEntry.builder()
                .societyId(societyId)
                .actorUserId(actor.userId())
                .action(UNFLAGGED)
                .targetType("ChildDataFlag")
                .targetId(subjectUserId.toString())
                .beforeSummary("{\"handling\":\"" + flag.getHandling() + "\"}")
                .build());
    }

    @Override
    @Transactional(readOnly = true)
    public List<ChildFlag> list() {
        tenantDataScope.activate();
        authorization.checkPermission(currentActor.require(), Permission.PRIVACY_REQUEST_HANDLE);
        return flags.findAllOf(tenantContext.currentSocietyId()).stream()
                .map(f -> new ChildFlag(f.getSubjectUserId(), f.getHandling())).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<ChildDataHandling> handlingFor(UUID subjectUserId) {
        tenantDataScope.activate();
        if (subjectUserId == null) {
            return Optional.empty();
        }
        return flags.findBySocietyIdAndSubjectUserId(tenantContext.currentSocietyId(), subjectUserId)
                .map(ChildDataFlag::getHandling);
    }
}