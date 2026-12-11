package com.societix.maintenance.internal;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Stream;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.societix.audit.api.AuditEntry;
import com.societix.audit.api.AuditService;
import com.societix.authorization.api.Actor;
import com.societix.authorization.api.AuthorizationException;
import com.societix.authorization.api.AuthorizationService;
import com.societix.authorization.api.CurrentActor;
import com.societix.authorization.api.Permission;
import com.societix.authorization.api.PermissionMatrix;
import com.societix.authorization.api.PermissionScope;
import com.societix.common.api.ApiFieldError;
import com.societix.common.api.ConflictException;
import com.societix.common.api.NotFoundException;
import com.societix.common.api.PageQuery;
import com.societix.common.api.PageResponse;
import com.societix.common.api.ValidationException;
import com.societix.identity.api.MembershipRole;
import com.societix.identity.api.SocietyMemberDirectory;
import com.societix.identity.api.SocietyMemberDirectory.MemberSummary;
import com.societix.filestorage.api.FileDownloadLink;
import com.societix.filestorage.api.FileService;
import com.societix.filestorage.api.FileView;
import com.societix.maintenance.api.MaintenanceAttachmentView;
import com.societix.maintenance.api.MaintenanceRequestService;
import com.societix.maintenance.api.MaintenanceRequestView;
import com.societix.maintenance.api.MaintenanceStatus;
import com.societix.notification.api.NotificationPayload;
import com.societix.notification.api.NotificationService;
import com.societix.resident.api.FlatAssociationCheck;
import com.societix.societyproperty.api.FlatView;
import com.societix.societyproperty.api.PropertyStructureService;
import com.societix.tenancy.api.TenantContext;
import com.societix.tenancy.api.TenantDataScope;

/**
 * Default {@link MaintenanceRequestService} (task 20.1; Req 7.1-7.7).
 *
 * <p>Order of operations in every method: arm tenant isolation ({@link TenantDataScope}), resolve
 * the actor and authorize at the function level, then touch data (object-level checks follow the
 * lookups). Writes record an audit entry in the same transaction (Req 16.3); resolving also creates
 * the requester's in-app notification in that transaction (Req 7.6, 15.1). Requests are always
 * looked up with the server-derived society id, so another Society's request is not-found (Req 7.7).
 *
 * <p>"Manager" below means an actor holding {@link Permission#MAINTENANCE_REQUEST_ASSIGN} at
 * SOCIETY scope (Society_Admin, Facility_Manager): they see and act on every request of the
 * Society. Maintenance_Staff hold that grant only at ASSIGNED scope, so they act only on requests
 * assigned to them and never assign.
 */
@Service
class MaintenanceRequestServiceImpl implements MaintenanceRequestService {

    private static final String NOT_FOUND = "The requested resource was not found.";
    static final String RESOLVED_NOTIFICATION = "MAINTENANCE_REQUEST_RESOLVED";

    private final MaintenanceRequestRepository requests;
    private final MaintenanceAttachmentRepository attachments;
    private final FileService fileService;
    private final PropertyStructureService properties;
    private final FlatAssociationCheck flatAssociations;
    private final SocietyMemberDirectory members;
    private final NotificationService notifications;
    private final TenantDataScope tenantDataScope;
    private final TenantContext tenantContext;
    private final CurrentActor currentActor;
    private final AuthorizationService authorization;
    private final AuditService audit;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    MaintenanceRequestServiceImpl(
            MaintenanceRequestRepository requests,
            MaintenanceAttachmentRepository attachments,
            FileService fileService,
            PropertyStructureService properties,
            FlatAssociationCheck flatAssociations,
            SocietyMemberDirectory members,
            NotificationService notifications,
            TenantDataScope tenantDataScope,
            TenantContext tenantContext,
            CurrentActor currentActor,
            AuthorizationService authorization,
            AuditService audit,
            ObjectMapper objectMapper,
            Clock clock) {
        this.requests = requests;
        this.attachments = attachments;
        this.fileService = fileService;
        this.properties = properties;
        this.flatAssociations = flatAssociations;
        this.members = members;
        this.notifications = notifications;
        this.tenantDataScope = tenantDataScope;
        this.tenantContext = tenantContext;
        this.currentActor = currentActor;
        this.authorization = authorization;
        this.audit = audit;
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    // ------------------------------------------------------------------ writes

    @Override
    @Transactional
    public MaintenanceRequestView submit(UUID flatId, boolean commonArea, String description) {
        tenantDataScope.activate();
        Actor actor = currentActor.require();
        authorization.checkPermission(actor, Permission.MAINTENANCE_REQUEST_RAISE);
        UUID societyId = tenantContext.currentSocietyId();

        List<ApiFieldError> errors = new ArrayList<>();
        String text = description == null ? "" : description.strip();
        if (text.isEmpty()) {
            errors.add(new ApiFieldError(
                    "description", "required", "Describe the issue."));
        } else if (text.length() > MAX_DESCRIPTION) {
            errors.add(new ApiFieldError(
                    "description", "too-long", "Use at most " + MAX_DESCRIPTION + " characters."));
        }

        FlatView flat = null;
        if (commonArea && flatId != null) {
            errors.add(new ApiFieldError(
                    "flatId", "ambiguous", "Choose either a flat or a common area, not both."));
        } else if (!commonArea && flatId == null) {
            errors.add(new ApiFieldError(
                    "flatId", "required", "Choose your flat or a common area."));
        } else if (flatId != null) {
            // A flat of another Society, a missing flat, and a flat the resident does not occupy
            // all produce the same error, so nothing about other flats is disclosed (Req 7.2, 1.7).
            boolean manager = isManager(actor);
            flat = properties.findFlat(flatId)
                    .filter(f -> manager || flatAssociations.isActivelyAssociated(f.id(), actor.userId()))
                    .orElse(null);
            if (flat == null) {
                errors.add(new ApiFieldError(
                        "flatId", "not-associated", "You can only raise requests for a flat you are associated with."));
            }
        }
        if (!errors.isEmpty()) {
            throw new ValidationException("The maintenance request is invalid.", errors);
        }

        MaintenanceRequest r = new MaintenanceRequest(
                societyId, flat == null ? null : flat.id(), actor.userId(), text, OffsetDateTime.now(clock));
        requests.saveAndFlush(r);
        record(actor, societyId, "MAINTENANCE_REQUEST_SUBMITTED", r.getId(), null, summary(r));
        return toView(r, flat, people(societyId, r), List.of());
    }

    @Override
    @Transactional
    public MaintenanceRequestView assign(UUID requestId, UUID assigneeUserId) {
        tenantDataScope.activate();
        Actor actor = currentActor.require();
        authorization.checkPermission(actor, Permission.MAINTENANCE_REQUEST_ASSIGN);
        if (!isManager(actor)) {
            throw new AuthorizationException(); // staff update status; they never assign
        }
        UUID societyId = tenantContext.currentSocietyId();
        MaintenanceRequest r = requireRequest(societyId, requestId);

        if (assigneeUserId == null) {
            throw new ValidationException("assigneeUserId", "required", "Choose the maintenance staff member.");
        }
        if (!members.isActiveMember(societyId, assigneeUserId)) {
            // Req 7.4: an account outside the request's Tenant_Context is rejected; nothing changes.
            throw new AuthorizationException();
        }
        if (!members.hasActiveRole(societyId, assigneeUserId, MembershipRole.MAINTENANCE_STAFF)) {
            throw new ValidationException("assigneeUserId", "not-maintenance-staff",
                    "Requests can only be assigned to maintenance staff.");
        }
        if (!r.getStatus().isAssignable()) {
            throw new ConflictException("A resolved request cannot be assigned.");
        }
        if (r.getStatus() == MaintenanceStatus.ASSIGNED && assigneeUserId.equals(r.getAssigneeUserId())) {
            return toView(r, flatOf(r), people(societyId, r), attachmentsOf(societyId, r)); // already assigned to them
        }

        Map<String, Object> before = summary(r);
        r.assign(assigneeUserId, OffsetDateTime.now(clock));
        save(r);
        record(actor, societyId, "MAINTENANCE_REQUEST_ASSIGNED", r.getId(), before, summary(r));
        return toView(r, flatOf(r), people(societyId, r), attachmentsOf(societyId, r));
    }

    @Override
    @Transactional
    public MaintenanceRequestView updateStatus(UUID requestId, MaintenanceStatus next) {
        tenantDataScope.activate();
        Actor actor = currentActor.require();
        authorization.checkPermission(actor, Permission.MAINTENANCE_REQUEST_UPDATE_STATUS);
        UUID societyId = tenantContext.currentSocietyId();
        MaintenanceRequest r = requireRequest(societyId, requestId);
        if (!isManager(actor) && !actor.userId().equals(r.getAssigneeUserId())) {
            throw new NotFoundException(NOT_FOUND); // staff act only on their own assignments
        }
        if (next == null) {
            throw new ValidationException("status", "required", "Choose the new status.");
        }
        if (next == MaintenanceStatus.OPEN || next == MaintenanceStatus.ASSIGNED) {
            throw new ValidationException("status", "not-permitted",
                    "Status can only be moved to in progress or resolved.");
        }
        if (!r.getStatus().canTransitionTo(next)) {
            throw new ConflictException("This status change is not permitted from the request's current status.");
        }

        Map<String, Object> before = summary(r);
        r.moveTo(next, OffsetDateTime.now(clock));
        save(r);
        record(actor, societyId, "MAINTENANCE_REQUEST_STATUS_CHANGED", r.getId(), before, summary(r));
        if (next == MaintenanceStatus.RESOLVED) {
            notifications.createInApp(r.getRequestedByUserId(), societyId, new NotificationPayload(
                    RESOLVED_NOTIFICATION,
                    "Your maintenance request was resolved",
                    abbreviate(r.getDescription(), 200),
                    Map.of("maintenanceRequestId", r.getId().toString())));
        }
        return toView(r, flatOf(r), people(societyId, r), attachmentsOf(societyId, r));
    }

    // ------------------------------------------------------------------ attachments

    @Override
    @Transactional
    public MaintenanceRequestView addAttachment(UUID requestId, UUID fileId) {
        tenantDataScope.activate();
        Actor actor = currentActor.require();
        requireViewPermission(actor);
        UUID societyId = tenantContext.currentSocietyId();
        MaintenanceRequest r = requireVisible(actor, societyId, requestId);

        if (fileId == null) {
            throw new ValidationException("fileId", "required", "Choose a file to attach.");
        }
        // FileService limits access to the uploader and Society_Admins of the same Society.
        FileView file;
        try {
            file = fileService.get(fileId);
        } catch (NotFoundException e) {
            throw new ValidationException("fileId", "not-found", "The file could not be found. Upload it again.");
        }
        if (attachments.existsBySocietyIdAndRequestIdAndFileId(societyId, r.getId(), fileId)) {
            throw new ValidationException("fileId", "duplicate", "This file is already attached.");
        }
        if (file.attached()) {
            throw new ValidationException("fileId", "already-attached", "This file is already in use. Upload it again.");
        }
        if (attachments.countBySocietyIdAndRequestId(societyId, r.getId()) >= MAX_ATTACHMENTS) {
            throw new ValidationException("fileId", "limit-reached",
                    "A request can have at most " + MAX_ATTACHMENTS + " attachments.");
        }

        MaintenanceAttachment a = new MaintenanceAttachment(
                societyId, r.getId(), fileId, actor.userId(), OffsetDateTime.now(clock));
        attachments.saveAndFlush(a);
        fileService.markAttached(fileId);
        record(actor, societyId, "MAINTENANCE_ATTACHMENT_ADDED", r.getId(), null, attachmentSummary(a));
        return toView(r, flatOf(r), people(societyId, r), attachmentsOf(societyId, r));
    }

    @Override
    @Transactional
    public MaintenanceRequestView removeAttachment(UUID requestId, UUID attachmentId) {
        tenantDataScope.activate();
        Actor actor = currentActor.require();
        requireViewPermission(actor);
        UUID societyId = tenantContext.currentSocietyId();
        MaintenanceRequest r = requireVisible(actor, societyId, requestId);
        MaintenanceAttachment a = requireAttachment(societyId, r, attachmentId);
        if (!isManager(actor) && !actor.userId().equals(a.getAddedBy())) {
            throw new AuthorizationException();
        }
        attachments.delete(a);
        attachments.flush();
        record(actor, societyId, "MAINTENANCE_ATTACHMENT_REMOVED", r.getId(), attachmentSummary(a), null);
        return toView(r, flatOf(r), people(societyId, r), attachmentsOf(societyId, r));
    }

    @Override
    @Transactional(readOnly = true)
    public FileDownloadLink attachmentDownloadLink(UUID requestId, UUID attachmentId) {
        tenantDataScope.activate();
        Actor actor = currentActor.require();
        requireViewPermission(actor);
        UUID societyId = tenantContext.currentSocietyId();
        MaintenanceRequest r = requireVisible(actor, societyId, requestId);
        MaintenanceAttachment a = requireAttachment(societyId, r, attachmentId);
        return fileService.createAttachedDownloadLink(a.getFileId());
    }

    // ------------------------------------------------------------------ reads

    @Override
    @Transactional(readOnly = true)
    public MaintenanceRequestView get(UUID requestId) {
        tenantDataScope.activate();
        Actor actor = currentActor.require();
        requireViewPermission(actor);
        UUID societyId = tenantContext.currentSocietyId();
        MaintenanceRequest r = requireVisible(actor, societyId, requestId);
        return toView(r, flatOf(r), people(societyId, r), attachmentsOf(societyId, r));
    }

    @Override
    @Transactional(readOnly = true)
    public PageResponse<MaintenanceRequestView> list(MaintenanceStatus status, int page, int size) {
        tenantDataScope.activate();
        Actor actor = currentActor.require();
        requireViewPermission(actor);
        UUID societyId = tenantContext.currentSocietyId();
        PageRequest pageable = PageRequest.of(PageQuery.normalizePage(page), PageQuery.clampSize(size),
                Sort.by("createdAt").descending().and(Sort.by("id")));
        Page<MaintenanceRequest> result;
        if (isManager(actor)) {
            result = status == null
                    ? requests.findBySocietyId(societyId, pageable)
                    : requests.findBySocietyIdAndStatus(societyId, status, pageable);
        } else {
            result = status == null
                    ? requests.findInvolving(societyId, actor.userId(), pageable)
                    : requests.findInvolvingWithStatus(societyId, actor.userId(), status, pageable);
        }
        List<MaintenanceRequest> rows = result.getContent();
        List<UUID> userIds = rows.stream()
                .flatMap(r -> Stream.of(r.getRequestedByUserId(), r.getAssigneeUserId()))
                .filter(Objects::nonNull).distinct().toList();
        Map<UUID, MemberSummary> people = members.summaries(societyId, userIds);
        Map<UUID, FlatView> flats = new HashMap<>();
        for (MaintenanceRequest r : rows) {
            if (r.getFlatId() != null) {
                flats.computeIfAbsent(r.getFlatId(), id -> properties.findFlat(id).orElse(null));
            }
        }
        List<MaintenanceRequestView> views = rows.stream()
                .map(r -> toView(r, r.getFlatId() == null ? null : flats.get(r.getFlatId()), people, List.of()))
                .toList();
        return PageResponse.of(views, result.getNumber(), result.getSize(), result.getTotalElements());
    }

    // ------------------------------------------------------------------ helpers

    /** Whether the actor holds the assign grant at SOCIETY scope (Society_Admin, Facility_Manager). */
    private static boolean isManager(Actor actor) {
        return actor.societyId().isPresent() && actor.roles().stream().anyMatch(role ->
                PermissionMatrix.scopeFor(role, Permission.MAINTENANCE_REQUEST_ASSIGN) == PermissionScope.SOCIETY);
    }

    /** Anyone who may raise, assign, or work on requests may view the ones visible to them. */
    private void requireViewPermission(Actor actor) {
        for (Permission p : List.of(Permission.MAINTENANCE_REQUEST_RAISE,
                Permission.MAINTENANCE_REQUEST_ASSIGN, Permission.MAINTENANCE_REQUEST_UPDATE_STATUS)) {
            try {
                authorization.checkPermission(actor, p);
                return;
            } catch (AuthorizationException denied) {
                // try the next grant
            }
        }
        throw new AuthorizationException();
    }

    private static boolean involves(MaintenanceRequest r, UUID userId) {
        return userId.equals(r.getRequestedByUserId()) || userId.equals(r.getAssigneeUserId());
    }

    /** A request the actor may view (manager, requester, or assignee); anything else is not-found. */
    private MaintenanceRequest requireVisible(Actor actor, UUID societyId, UUID requestId) {
        MaintenanceRequest r = requireRequest(societyId, requestId);
        if (!isManager(actor) && !involves(r, actor.userId())) {
            throw new NotFoundException(NOT_FOUND);
        }
        return r;
    }

    private MaintenanceAttachment requireAttachment(UUID societyId, MaintenanceRequest r, UUID attachmentId) {
        if (attachmentId == null) {
            throw new NotFoundException(NOT_FOUND);
        }
        return attachments.findBySocietyIdAndRequestIdAndId(societyId, r.getId(), attachmentId)
                .orElseThrow(() -> new NotFoundException(NOT_FOUND));
    }

    private List<MaintenanceAttachmentView> attachmentsOf(UUID societyId, MaintenanceRequest r) {
        List<MaintenanceAttachmentView> out = new ArrayList<>();
        for (MaintenanceAttachment a : attachments.findBySocietyIdAndRequestIdOrderByCreatedAtAscIdAsc(societyId, r.getId())) {
            FileView f = fileService.getAttached(a.getFileId());
            out.add(new MaintenanceAttachmentView(
                    a.getId(), a.getFileId(), f.originalName(), f.contentType(), f.sizeBytes(), a.getAddedBy()));
        }
        return out;
    }

    /** Audit summary for attachments: ids only, never file names. */
    private static Map<String, Object> attachmentSummary(MaintenanceAttachment a) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("attachmentId", a.getId());
        m.put("fileId", a.getFileId());
        return m;
    }

    private MaintenanceRequest requireRequest(UUID societyId, UUID requestId) {
        if (requestId == null) {
            throw new NotFoundException(NOT_FOUND);
        }
        return requests.findBySocietyIdAndId(societyId, requestId)
                .orElseThrow(() -> new NotFoundException(NOT_FOUND));
    }

    private void save(MaintenanceRequest r) {
        try {
            requests.saveAndFlush(r);
        } catch (ObjectOptimisticLockingFailureException race) {
            throw new ConflictException("The request was changed by someone else. Reload and try again.");
        }
    }

    private FlatView flatOf(MaintenanceRequest r) {
        return r.getFlatId() == null ? null : properties.findFlat(r.getFlatId()).orElse(null);
    }

    private Map<UUID, MemberSummary> people(UUID societyId, MaintenanceRequest r) {
        List<UUID> ids = r.getAssigneeUserId() == null
                ? List.of(r.getRequestedByUserId())
                : List.of(r.getRequestedByUserId(), r.getAssigneeUserId()).stream().distinct().toList();
        return members.summaries(societyId, ids);
    }

    private static MaintenanceRequestView toView(MaintenanceRequest r, FlatView flat, Map<UUID, MemberSummary> people,
                                                 List<MaintenanceAttachmentView> files) {
        MemberSummary requester = people.get(r.getRequestedByUserId());
        MemberSummary assignee = r.getAssigneeUserId() == null ? null : people.get(r.getAssigneeUserId());
        return new MaintenanceRequestView(
                r.getId(),
                r.getFlatId(),
                flat == null ? null : flat.identifier(),
                flat == null ? null : flat.buildingName(),
                r.isCommonArea(),
                r.getRequestedByUserId(),
                requester == null ? null : requester.fullName(),
                r.getDescription(),
                r.getStatus(),
                r.getAssigneeUserId(),
                assignee == null ? null : assignee.fullName(),
                r.getCreatedAt(),
                r.getStatusUpdatedAt(),
                r.getResolvedAt(),
                r.getVersion(),
                files);
    }

    private static String abbreviate(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max - 3) + "...";
    }

    /** Audit summary: references and state only, never the free-text description. */
    private static Map<String, Object> summary(MaintenanceRequest r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("flatId", r.getFlatId());
        m.put("commonArea", r.isCommonArea());
        m.put("requestedByUserId", r.getRequestedByUserId());
        m.put("status", r.getStatus().name());
        m.put("assigneeUserId", r.getAssigneeUserId());
        m.put("resolvedAt", r.getResolvedAt() == null ? null : r.getResolvedAt().toString());
        return m;
    }

    private void record(Actor actor, UUID societyId, String action, UUID targetId,
                        Map<String, Object> before, Map<String, Object> after) {
        audit.record(AuditEntry.builder()
                .societyId(societyId)
                .actorUserId(actor.userId())
                .action(action)
                .targetType("MaintenanceRequest")
                .targetId(targetId.toString())
                .beforeSummary(json(before))
                .afterSummary(json(after))
                .build());
    }

    private String json(Map<String, Object> value) {
        if (value == null) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Could not serialize audit summary", e);
        }
    }
}
