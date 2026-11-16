package com.societix.visitor.internal;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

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
import com.societix.notification.api.NotificationPayload;
import com.societix.notification.api.NotificationService;
import com.societix.resident.api.FlatAssociationCheck;
import com.societix.resident.api.ResidentAudience;
import com.societix.societyproperty.api.FlatView;
import com.societix.societyproperty.api.PropertyStructureService;
import com.societix.tenancy.api.TenantContext;
import com.societix.tenancy.api.TenantDataScope;
import com.societix.visitor.api.VisitDecision;
import com.societix.visitor.api.VisitorLogFilter;
import com.societix.visitor.api.VisitorRecordView;
import com.societix.visitor.api.VisitorService;
import com.societix.visitor.api.VisitorStatus;

/**
 * Default {@link VisitorService} (task 27.1; Req 10.1-10.7, Edge-VisitorExitWithoutEntry).
 *
 * <p>Order of operations in every method: arm tenant isolation ({@link TenantDataScope}), resolve
 * the actor and authorize at the function level, then touch data. Records are always looked up
 * with the server-derived society id, so another Society's record is not-found (Req 10.6, 1.7).
 * Writes record an audit entry in the same transaction (Req 10.7). Times come from the injected
 * {@link Clock}, never from the caller (Req 10.1, 10.4).
 *
 * <p>Log visibility follows the {@link Permission#VISITOR_LOG_VIEW} scope: SOCIETY-scope roles
 * (Society_Admin, Facility_Manager, Security_Guard) see the whole Society; FLAT-scope grants see
 * the actor's actively associated flats; an ASSIGNED-only grant (Auditor) sees nothing until an
 * assignment model exists (fail closed, as for invoices). Residents, who hold
 * {@link Permission#VISIT_DECIDE} but not the log grant, may {@link #get} only records of flats
 * they are actively associated with, so they can review a visit before deciding it.
 *
 * <p><strong>Approval coordination (task 27.2; Req 11.1-11.4).</strong> A flat-linked entry
 * fans out one in-app notification ({@value #ARRIVED_NOTIFICATION}) per distinct active resident
 * of the flat, in the entry's transaction: the notifications commit with the record and are
 * readable immediately afterwards, which is how the 5-second bound of Req 11.1 is met. The payload
 * carries the flat and the visitor's name (what a resident needs to decide) and the record id;
 * never the visitor's contact. A decision is final and recorded once: an existing decision is a
 * conflict, and a concurrent decision loses the optimistic-lock race (409), so two simultaneous
 * decisions record exactly one. The design does not say whether a visit can be decided after the
 * visitor has left; deciding is allowed only while the visitor is INSIDE, since the decision
 * coordinates admission. The guard who recorded the entry is notified of the decision
 * ({@value #DECIDED_NOTIFICATION}).
 */
@Service
class VisitorServiceImpl implements VisitorService {

    static final String ENTRY_RECORDED = "VISITOR_ENTRY_RECORDED";
    static final String EXIT_RECORDED = "VISITOR_EXIT_RECORDED";
    static final String DECISION_RECORDED = "VISITOR_DECISION_RECORDED";

    static final String ARRIVED_NOTIFICATION = "VISITOR_ARRIVED";
    static final String DECIDED_NOTIFICATION = "VISITOR_DECISION_RECORDED";

    private static final String NOT_FOUND = "The requested resource was not found.";
    static final String NO_OPEN_ENTRY = "This visitor has no matching open entry; the exit was not recorded.";
    static final String ALREADY_DECIDED = "A decision is already recorded for this visit; the original decision stands.";
    static final String ALREADY_EXITED = "This visitor has already left; the visit can no longer be approved or denied.";
    private static final String CONCURRENT_CHANGE = "The visitor record was changed by someone else. Reload and try again.";

    /** Open-ended log window bounds (inclusive start, exclusive end), well inside timestamptz range. */
    private static final OffsetDateTime LOG_START = OffsetDateTime.of(1970, 1, 1, 0, 0, 0, 0, ZoneOffset.UTC);
    private static final OffsetDateTime LOG_END = OffsetDateTime.of(9999, 12, 31, 0, 0, 0, 0, ZoneOffset.UTC);
    /** Bound placeholder for the flat list when the query is not restricted to flats. */
    private static final Set<UUID> NO_FLATS_PLACEHOLDER = Set.of(new UUID(0L, 0L));

    private final VisitorRecordRepository records;
    private final PropertyStructureService properties;
    private final ResidentAudience residents;
    private final FlatAssociationCheck flatAssociations;
    private final NotificationService notifications;
    private final TenantDataScope tenantDataScope;
    private final TenantContext tenantContext;
    private final CurrentActor currentActor;
    private final AuthorizationService authorization;
    private final AuditService audit;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    VisitorServiceImpl(
            VisitorRecordRepository records,
            PropertyStructureService properties,
            ResidentAudience residents,
            FlatAssociationCheck flatAssociations,
            NotificationService notifications,
            TenantDataScope tenantDataScope,
            TenantContext tenantContext,
            CurrentActor currentActor,
            AuthorizationService authorization,
            AuditService audit,
            ObjectMapper objectMapper,
            Clock clock) {
        this.records = records;
        this.properties = properties;
        this.residents = residents;
        this.flatAssociations = flatAssociations;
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
    public VisitorRecordView recordEntry(String visitorName, String contact, UUID flatId) {
        tenantDataScope.activate();
        Actor actor = currentActor.require();
        authorization.checkPermission(actor, Permission.VISITOR_RECORD);
        UUID societyId = tenantContext.currentSocietyId();

        List<ApiFieldError> errors = new ArrayList<>();
        String name = visitorName == null ? "" : visitorName.strip();
        if (name.isEmpty()) {
            errors.add(new ApiFieldError("visitorName", "required", "Enter the visitor's name."));
        } else if (length(name) > MAX_NAME) {
            errors.add(new ApiFieldError("visitorName", "too-long",
                    "Use at most " + MAX_NAME + " characters."));
        }
        String phone = contact == null || contact.isBlank() ? null : contact.strip();
        if (phone != null && length(phone) > MAX_CONTACT) {
            errors.add(new ApiFieldError("contact", "too-long",
                    "Use at most " + MAX_CONTACT + " characters."));
        }
        FlatView flat = null;
        if (flatId != null) {
            // A missing flat and a flat of another Society look the same (Req 10.3, 1.7).
            flat = properties.findFlat(flatId).orElse(null);
            if (flat == null) {
                errors.add(new ApiFieldError("flatId", "not-found", "Choose a flat of this society."));
            }
        }
        if (!errors.isEmpty()) {
            throw new ValidationException("The visitor entry is invalid.", errors);
        }

        VisitorRecord r = new VisitorRecord(societyId, flat == null ? null : flat.id(), name, phone,
                actor.userId(), OffsetDateTime.now(clock));
        records.saveAndFlush(r);
        record(actor, societyId, ENTRY_RECORDED, r.getId(), null, summary(r));
        if (flat != null) {
            notifyResidents(societyId, r, flat);
        }
        return toView(r, flat);
    }

    @Override
    @Transactional
    public VisitorRecordView decide(UUID visitorRecordId, VisitDecision decision) {
        tenantDataScope.activate();
        Actor actor = currentActor.require();
        authorization.checkPermission(actor, Permission.VISIT_DECIDE);
        UUID societyId = tenantContext.currentSocietyId();

        VisitorRecord r = requireRecord(societyId, visitorRecordId);
        // Req 11.4: only an actor actively associated with the targeted flat may decide. A visit
        // not linked to a flat targets no flat, so no actor is associated with it.
        if (r.getFlatId() == null || !flatAssociations.isActivelyAssociated(r.getFlatId(), actor.userId())) {
            throw new AuthorizationException();
        }
        if (decision == null) {
            throw new ValidationException("decision", "required", "Choose approve or deny.");
        }
        if (r.hasDecision()) {
            throw new ConflictException(ALREADY_DECIDED); // Req 11.3: the original decision stands
        }
        if (!r.isInside()) {
            throw new ConflictException(ALREADY_EXITED);
        }

        Map<String, Object> before = summary(r);
        r.recordDecision(decision, actor.userId(), OffsetDateTime.now(clock));
        try {
            records.saveAndFlush(r);
        } catch (ObjectOptimisticLockingFailureException race) {
            // A concurrent decision (or exit) won; this one records nothing (Req 11.3).
            throw new ConflictException(CONCURRENT_CHANGE);
        }
        record(actor, societyId, DECISION_RECORDED, r.getId(), before, summary(r));

        FlatView flat = flatOf(r);
        notifications.createInApp(r.getEntryRecordedByUserId(), societyId, new NotificationPayload(
                DECIDED_NOTIFICATION,
                (decision == VisitDecision.APPROVED ? "Visit approved" : "Visit denied") + flatSuffix(flat),
                r.getVisitorName(),
                Map.of("visitorRecordId", r.getId().toString(), "decision", decision.name())));
        return toView(r, flat);
    }

    @Override
    @Transactional
    public VisitorRecordView recordExit(UUID visitorRecordId) {
        tenantDataScope.activate();
        Actor actor = currentActor.require();
        authorization.checkPermission(actor, Permission.VISITOR_RECORD);
        UUID societyId = tenantContext.currentSocietyId();

        // Missing or another Society's record: not-found; nothing is created (Req 10.5, Edge).
        VisitorRecord r = requireRecord(societyId, visitorRecordId);
        if (!r.isInside()) {
            throw new ConflictException(NO_OPEN_ENTRY);
        }
        Map<String, Object> before = summary(r);
        r.recordExit(actor.userId(), OffsetDateTime.now(clock));
        try {
            records.saveAndFlush(r);
        } catch (ObjectOptimisticLockingFailureException race) {
            // A concurrent exit (or decision) won; this one changes nothing.
            throw new ConflictException(CONCURRENT_CHANGE);
        }
        record(actor, societyId, EXIT_RECORDED, r.getId(), before, summary(r));
        return toView(r, flatOf(r));
    }

    // ------------------------------------------------------------------ reads

    @Override
    @Transactional(readOnly = true)
    public VisitorRecordView get(UUID visitorRecordId) {
        LogScope scope = enterRecordView();
        UUID societyId = tenantContext.currentSocietyId();
        VisitorRecord r = requireRecord(societyId, visitorRecordId);
        if (!scope.wholeSociety() && (r.getFlatId() == null || !scope.flatIds().contains(r.getFlatId()))) {
            throw new NotFoundException(NOT_FOUND);
        }
        return toView(r, flatOf(r));
    }

    @Override
    @Transactional(readOnly = true)
    public PageResponse<VisitorRecordView> log(VisitorLogFilter filter, int page, int size) {
        LogScope scope = enterView();
        UUID societyId = tenantContext.currentSocietyId();
        VisitorLogFilter f = filter == null ? VisitorLogFilter.none() : filter;
        OffsetDateTime from = f.enteredFrom() == null ? LOG_START : f.enteredFrom();
        OffsetDateTime to = f.enteredTo() == null ? LOG_END : f.enteredTo();
        if (from.isAfter(to)) {
            throw new ValidationException("to", "before-from", "The end of the range must not precede its start.");
        }
        int clampedSize = PageQuery.clampSize(size);

        boolean restrict;
        Set<UUID> flatIds;
        if (f.flatId() != null) {
            if (!scope.wholeSociety() && !scope.flatIds().contains(f.flatId())) {
                return PageResponse.empty(clampedSize);
            }
            restrict = true;
            flatIds = Set.of(f.flatId());
        } else if (scope.wholeSociety()) {
            restrict = false;
            flatIds = NO_FLATS_PLACEHOLDER;
        } else {
            if (scope.flatIds().isEmpty()) {
                return PageResponse.empty(clampedSize);
            }
            restrict = true;
            flatIds = scope.flatIds();
        }
        Set<VisitorStatus> statuses = f.status() == null ? EnumSet.allOf(VisitorStatus.class) : EnumSet.of(f.status());

        PageRequest pageable = PageRequest.of(PageQuery.normalizePage(page), clampedSize,
                Sort.by("entryAt").descending().and(Sort.by("id").descending()));
        Page<VisitorRecord> result = records.findLog(societyId, statuses, from, to, restrict, flatIds, pageable);

        Map<UUID, FlatView> flats = new HashMap<>();
        for (VisitorRecord r : result.getContent()) {
            if (r.getFlatId() != null) {
                flats.computeIfAbsent(r.getFlatId(), id -> properties.findFlat(id).orElse(null));
            }
        }
        List<VisitorRecordView> views = result.getContent().stream()
                .map(r -> toView(r, r.getFlatId() == null ? null : flats.get(r.getFlatId())))
                .toList();
        return PageResponse.of(views, result.getNumber(), result.getSize(), result.getTotalElements());
    }

    // ------------------------------------------------------------------ helpers

    /** Which records the actor may see: the whole Society, or only the given flats. */
    private record LogScope(boolean wholeSociety, Set<UUID> flatIds) {
    }

    private LogScope enterView() {
        tenantDataScope.activate();
        Actor actor = currentActor.require();
        authorization.checkPermission(actor, Permission.VISITOR_LOG_VIEW);
        if (hasScope(actor, PermissionScope.SOCIETY)) {
            return new LogScope(true, Set.of());
        }
        return new LogScope(false, hasScope(actor, PermissionScope.FLAT)
                ? Set.copyOf(residents.activeFlatIdsOf(actor.userId()))
                : Set.of());
    }

    /**
     * Scope for viewing ONE record: the log scope for actors with the log grant; otherwise, for
     * actors who may decide visits (residents), the flats they are actively associated with.
     */
    private LogScope enterRecordView() {
        tenantDataScope.activate();
        Actor actor = currentActor.require();
        boolean logViewer = actor.roles().stream()
                .anyMatch(role -> PermissionMatrix.isPermitted(role, Permission.VISITOR_LOG_VIEW));
        if (logViewer || !actor.roles().stream()
                .anyMatch(role -> PermissionMatrix.isPermitted(role, Permission.VISIT_DECIDE))) {
            return enterView();
        }
        authorization.checkPermission(actor, Permission.VISIT_DECIDE);
        return new LogScope(false, hasScope(actor, Permission.VISIT_DECIDE, PermissionScope.FLAT)
                ? Set.copyOf(residents.activeFlatIdsOf(actor.userId()))
                : Set.of());
    }

    private static boolean hasScope(Actor actor, PermissionScope scope) {
        return hasScope(actor, Permission.VISITOR_LOG_VIEW, scope);
    }

    private static boolean hasScope(Actor actor, Permission permission, PermissionScope scope) {
        return actor.societyId().isPresent() && actor.roles().stream()
                .anyMatch(role -> PermissionMatrix.scopeFor(role, permission) == scope);
    }

    /**
     * Req 11.1: one in-app notification per distinct active resident of the visited flat, in the
     * entry's transaction (visible at commit). The contact number is deliberately left out.
     */
    private void notifyResidents(UUID societyId, VisitorRecord r, FlatView flat) {
        Set<UUID> recipients = residents.activeResidentUserIds(Set.of(flat.id()));
        if (recipients.isEmpty()) {
            return;
        }
        NotificationPayload payload = new NotificationPayload(
                ARRIVED_NOTIFICATION,
                "A visitor has arrived" + flatSuffix(flat),
                r.getVisitorName() + " is at the gate. Approve or deny the visit.",
                Map.of("visitorRecordId", r.getId().toString(), "flatId", flat.id().toString()));
        // A Set: each resident is notified exactly once.
        for (UUID recipient : recipients) {
            notifications.createInApp(recipient, societyId, payload);
        }
    }

    private static String flatSuffix(FlatView flat) {
        return flat == null || flat.identifier() == null ? "" : " for " + flat.identifier();
    }

    /** Length in characters (code points), matching PostgreSQL's length() (Req 10.1). */
    private static int length(String s) {
        return s.codePointCount(0, s.length());
    }

    private VisitorRecord requireRecord(UUID societyId, UUID id) {
        if (id == null) {
            throw new NotFoundException(NOT_FOUND);
        }
        return records.findBySocietyIdAndId(societyId, id).orElseThrow(() -> new NotFoundException(NOT_FOUND));
    }

    private FlatView flatOf(VisitorRecord r) {
        return r.getFlatId() == null ? null : properties.findFlat(r.getFlatId()).orElse(null);
    }

    private static VisitorRecordView toView(VisitorRecord r, FlatView flat) {
        return new VisitorRecordView(
                r.getId(),
                r.getFlatId(),
                flat == null ? null : flat.identifier(),
                flat == null ? null : flat.buildingName(),
                r.getVisitorName(),
                r.getContact(),
                r.getStatus(),
                r.getEntryAt(),
                r.getEntryRecordedByUserId(),
                r.getExitAt(),
                r.getExitRecordedByUserId(),
                r.getDecision(),
                r.getDecisionAt(),
                r.getVersion());
    }

    /** Audit summary: references, state, and times only; the visitor's name and contact stay out. */
    private static Map<String, Object> summary(VisitorRecord r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("flatId", r.getFlatId());
        m.put("status", r.getStatus().name());
        m.put("entryAt", r.getEntryAt().toString());
        m.put("exitAt", r.getExitAt() == null ? null : r.getExitAt().toString());
        m.put("hasContact", r.getContact() != null);
        m.put("decision", r.getDecision() == null ? null : r.getDecision().name());
        m.put("decisionAt", r.getDecisionAt() == null ? null : r.getDecisionAt().toString());
        m.put("decidedByUserId", r.getDecidedByUserId());
        return m;
    }

    private void record(Actor actor, UUID societyId, String action, UUID targetId,
                        Map<String, Object> before, Map<String, Object> after) {
        audit.record(AuditEntry.builder()
                .societyId(societyId)
                .actorUserId(actor.userId())
                .action(action)
                .targetType("VisitorRecord")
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
