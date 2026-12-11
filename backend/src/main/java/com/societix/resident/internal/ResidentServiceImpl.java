package com.societix.resident.internal;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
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
import com.societix.common.api.NotFoundException;
import com.societix.common.api.PageQuery;
import com.societix.common.api.PageResponse;
import com.societix.common.api.ValidationException;
import com.societix.identity.api.SocietyMemberDirectory;
import com.societix.identity.api.SocietyMemberDirectory.MemberSummary;
import com.societix.resident.api.ResidentRelation;
import com.societix.resident.api.ResidentService;
import com.societix.resident.api.ResidentView;
import com.societix.societyproperty.api.FlatView;
import com.societix.societyproperty.api.PropertyStructureService;
import com.societix.tenancy.api.TenantContext;
import com.societix.tenancy.api.TenantDataScope;

/**
 * Default {@link ResidentService} (task 16.1; Req 5.1-5.7, 4.8, BR8, 16.3).
 *
 * <p>Order of operations in every method: arm tenant isolation ({@link TenantDataScope}), resolve
 * the actor and authorize at the function level, then touch data (object-level checks follow the
 * lookups). Writes record an audit entry in the same transaction (Req 16.3, 16.6). Flats are
 * resolved through {@link PropertyStructureService#findFlat}, which is tenant-scoped, so a flat of
 * another Society is indistinguishable from a missing one and nothing is written (Req 5.4, 1.7).
 */
@Service
class ResidentServiceImpl implements ResidentService {

    private static final String NOT_FOUND = "The requested resource was not found.";
    /** Upper bound on member ids matched by a directory search before paging. */
    private static final int SEARCH_LIMIT = 500;

    private final ResidentAssociationRepository associations;
    private final PropertyStructureService properties;
    private final SocietyMemberDirectory members;
    private final TenantDataScope tenantDataScope;
    private final TenantContext tenantContext;
    private final CurrentActor currentActor;
    private final AuthorizationService authorization;
    private final AuditService audit;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    ResidentServiceImpl(
            ResidentAssociationRepository associations,
            PropertyStructureService properties,
            SocietyMemberDirectory members,
            TenantDataScope tenantDataScope,
            TenantContext tenantContext,
            CurrentActor currentActor,
            AuthorizationService authorization,
            AuditService audit,
            ObjectMapper objectMapper,
            Clock clock) {
        this.associations = associations;
        this.properties = properties;
        this.members = members;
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
    public ResidentView addResident(UUID flatId, UUID userId, ResidentRelation relation, UUID parentAssociationId) {
        tenantDataScope.activate();
        Actor actor = currentActor.require();
        if (relation == null) {
            // Authorize before reporting input problems so an unpermitted caller learns nothing.
            requireAnyPermission(actor, Permission.RESIDENT_MANAGE, Permission.FAMILY_MEMBER_MANAGE);
            throw new ValidationException("relation", "required", "Choose owner, tenant, or family member.");
        }
        boolean manager = relation == ResidentRelation.FAMILY
                ? requireAnyPermission(actor, Permission.RESIDENT_MANAGE, Permission.FAMILY_MEMBER_MANAGE)
                : requirePermission(actor, Permission.RESIDENT_MANAGE);
        UUID societyId = tenantContext.currentSocietyId();
        FlatView flat = requireFlat(flatId);

        UUID parentId = null;
        if (relation == ResidentRelation.FAMILY) {
            parentId = manager
                    ? requireParentForManager(societyId, flat.id(), parentAssociationId).getId()
                    : requireOwnHousehold(societyId, flat.id(), actor, parentAssociationId).getId();
        }

        if (userId == null) {
            throw new ValidationException("userId", "required", "Choose the person to add.");
        }
        if (!members.isActiveMember(societyId, userId)) {
            throw new ValidationException("userId", "not-a-member", "This person is not a member of this society.");
        }
        if (associations.existsBySocietyIdAndFlatIdAndUserIdAndEndAtIsNull(societyId, flat.id(), userId)) {
            throw alreadyAssociated();
        }
        if (relation == ResidentRelation.TENANT
                && associations.existsBySocietyIdAndFlatIdAndRelationAndEndAtIsNull(
                        societyId, flat.id(), ResidentRelation.TENANT)) {
            throw activeTenantExists();
        }

        ResidentAssociation a = new ResidentAssociation(
                societyId, flat.id(), userId, relation, parentId, OffsetDateTime.now(clock));
        try {
            associations.saveAndFlush(a);
        } catch (DataIntegrityViolationException race) {
            // A concurrent insert hit ux_resident_associations_active_tenant / _active_user_flat.
            throw relation == ResidentRelation.TENANT ? activeTenantExists() : alreadyAssociated();
        }
        record(actor, societyId, "RESIDENT_ASSOCIATED", a.getId(), null, summary(a));
        return toView(a, flat, members.summaries(societyId, List.of(userId)).get(userId));
    }

    @Override
    @Transactional
    public ResidentView endAssociation(UUID flatId, UUID associationId) {
        tenantDataScope.activate();
        Actor actor = currentActor.require();
        boolean manager = requireAnyPermission(actor, Permission.RESIDENT_MANAGE, Permission.FAMILY_MEMBER_MANAGE);
        UUID societyId = tenantContext.currentSocietyId();
        FlatView flat = requireFlat(flatId);
        ResidentAssociation a = Optional.ofNullable(associationId)
                .flatMap(id -> associations.findBySocietyIdAndId(societyId, id))
                .filter(x -> x.getFlatId().equals(flat.id()))
                .orElseThrow(() -> new NotFoundException(NOT_FOUND));

        if (!manager) {
            // A resident may only end family members under their own active household association.
            ResidentAssociation own = requireOwnHousehold(societyId, flat.id(), actor, null);
            if (a.getRelation() != ResidentRelation.FAMILY || !own.getId().equals(a.getParentAssociationId())) {
                throw new AuthorizationException();
            }
        }
        if (!a.isActive()) {
            throw new ValidationException("associationId", "already-ended", "This association has already ended.");
        }

        OffsetDateTime now = OffsetDateTime.now(clock);
        endAndAudit(actor, societyId, a, now);
        if (a.isHousehold()) {
            // Family members belong to the household; they leave with it (history kept).
            for (ResidentAssociation child
                    : associations.findBySocietyIdAndParentAssociationIdAndEndAtIsNull(societyId, a.getId())) {
                endAndAudit(actor, societyId, child, now);
            }
        }
        return toView(a, flat, members.summaries(societyId, List.of(a.getUserId())).get(a.getUserId()));
    }

    // ------------------------------------------------------------------ reads

    @Override
    @Transactional(readOnly = true)
    public List<ResidentView> listFlatResidents(UUID flatId, boolean includeEnded) {
        tenantDataScope.activate();
        Actor actor = currentActor.require();
        if (actor.societyId().isEmpty()) {
            throw new AuthorizationException();
        }
        boolean manager = permits(actor, Permission.RESIDENT_MANAGE);
        UUID societyId = tenantContext.currentSocietyId();
        FlatView flat = requireFlat(flatId);
        if (!manager && !associations.existsBySocietyIdAndFlatIdAndUserIdAndEndAtIsNull(
                societyId, flat.id(), actor.userId())) {
            throw new NotFoundException(NOT_FOUND); // not the actor's flat (Req 1.7)
        }
        List<ResidentAssociation> rows = includeEnded
                ? associations.findBySocietyIdAndFlatId(societyId, flat.id())
                : associations.findBySocietyIdAndFlatIdAndEndAtIsNull(societyId, flat.id());
        Map<UUID, MemberSummary> people = members.summaries(
                societyId, rows.stream().map(ResidentAssociation::getUserId).distinct().toList());
        return rows.stream()
                .sorted(Comparator.comparing((ResidentAssociation r) -> !r.isActive())
                        .thenComparing(r -> r.getRelation().ordinal())
                        .thenComparing(ResidentAssociation::getStartAt))
                .map(r -> toView(r, flat, people.get(r.getUserId())))
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public List<ResidentView> listMine() {
        tenantDataScope.activate();
        Actor actor = currentActor.require();
        if (actor.societyId().isEmpty()) {
            throw new AuthorizationException();
        }
        UUID societyId = tenantContext.currentSocietyId();
        List<ResidentAssociation> rows =
                associations.findBySocietyIdAndUserIdAndEndAtIsNull(societyId, actor.userId());
        Map<UUID, MemberSummary> people = members.summaries(societyId, List.of(actor.userId()));
        return rows.stream()
                .sorted(Comparator.comparing((ResidentAssociation r) -> r.getRelation().ordinal())
                        .thenComparing(ResidentAssociation::getStartAt))
                .map(r -> toView(r, properties.findFlat(r.getFlatId()).orElse(null), people.get(actor.userId())))
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public PageResponse<ResidentView> directory(String query, int page, int size) {
        tenantDataScope.activate();
        Actor actor = currentActor.require();
        requirePermission(actor, Permission.RESIDENT_MANAGE);
        UUID societyId = tenantContext.currentSocietyId();
        PageRequest pageable = PageRequest.of(PageQuery.normalizePage(page), PageQuery.clampSize(size),
                Sort.by("startAt").descending().and(Sort.by("id")));
        String q = query == null || query.isBlank() ? null : query.trim();
        Page<ResidentAssociation> result;
        if (q == null) {
            result = associations.findBySocietyIdAndEndAtIsNull(societyId, pageable);
        } else {
            Set<UUID> matches = members.searchActiveMembers(societyId, q, SEARCH_LIMIT);
            if (matches.isEmpty()) {
                return PageResponse.of(List.of(), pageable.getPageNumber(), pageable.getPageSize(), 0);
            }
            result = associations.findBySocietyIdAndEndAtIsNullAndUserIdIn(societyId, matches, pageable);
        }
        List<ResidentAssociation> rows = result.getContent();
        Map<UUID, MemberSummary> people = members.summaries(
                societyId, rows.stream().map(ResidentAssociation::getUserId).distinct().toList());
        Map<UUID, FlatView> flats = new HashMap<>();
        for (ResidentAssociation r : rows) {
            flats.computeIfAbsent(r.getFlatId(), id -> properties.findFlat(id).orElse(null));
        }
        List<ResidentView> views = rows.stream()
                .map(r -> toView(r, flats.get(r.getFlatId()), people.get(r.getUserId())))
                .toList();
        return PageResponse.of(views, result.getNumber(), result.getSize(), result.getTotalElements());
    }

    // ------------------------------------------------------------------ helpers

    /** @return {@code true} (the caller is a resident manager) or throws. */
    private boolean requirePermission(Actor actor, Permission permission) {
        authorization.checkPermission(actor, permission);
        return true;
    }

    /**
     * Requires {@code manage} or {@code fallback}.
     *
     * @return {@code true} when the actor holds {@code manage}, {@code false} when only {@code fallback}
     */
    private boolean requireAnyPermission(Actor actor, Permission manage, Permission fallback) {
        if (permits(actor, manage)) {
            return true;
        }
        authorization.checkPermission(actor, fallback);
        return false;
    }

    private boolean permits(Actor actor, Permission permission) {
        try {
            authorization.checkPermission(actor, permission);
            return true;
        } catch (AuthorizationException denied) {
            return false;
        }
    }

    private FlatView requireFlat(UUID flatId) {
        if (flatId == null) {
            throw new NotFoundException(NOT_FOUND);
        }
        return properties.findFlat(flatId).orElseThrow(() -> new NotFoundException(NOT_FOUND));
    }

    /** A Society_Admin adding family names the owner/tenant association it belongs to. */
    private ResidentAssociation requireParentForManager(UUID societyId, UUID flatId, UUID parentAssociationId) {
        if (parentAssociationId == null) {
            throw new ValidationException("parentAssociationId", "required",
                    "Choose the owner or tenant this family member belongs to.");
        }
        return associations.findBySocietyIdAndId(societyId, parentAssociationId)
                .filter(p -> p.getFlatId().equals(flatId) && p.isActive() && p.isHousehold())
                .orElseThrow(() -> new ValidationException("parentAssociationId", "invalid",
                        "Family members must belong to an active owner or tenant of this flat."));
    }

    /**
     * The actor's own active owner/tenant association on the flat; without one the actor may not
     * manage family there (Req 5.7). A named parent must be that association.
     */
    private ResidentAssociation requireOwnHousehold(UUID societyId, UUID flatId, Actor actor, UUID parentAssociationId) {
        ResidentAssociation own = associations
                .findBySocietyIdAndFlatIdAndUserIdAndEndAtIsNull(societyId, flatId, actor.userId())
                .filter(ResidentAssociation::isHousehold)
                .orElseThrow(AuthorizationException::new);
        if (parentAssociationId != null && !parentAssociationId.equals(own.getId())) {
            throw new AuthorizationException();
        }
        return own;
    }

    private void endAndAudit(Actor actor, UUID societyId, ResidentAssociation a, OffsetDateTime when) {
        Map<String, Object> before = summary(a);
        a.end(when);
        associations.saveAndFlush(a);
        record(actor, societyId, "RESIDENT_ASSOCIATION_ENDED", a.getId(), before, summary(a));
    }

    private static ValidationException alreadyAssociated() {
        return new ValidationException("userId", "already-associated",
                "This person is already an active resident of this flat.");
    }

    private static ValidationException activeTenantExists() {
        return new ValidationException("relation", "active-tenant-exists",
                "This flat already has an active tenant. End the current tenancy first.");
    }

    private static ResidentView toView(ResidentAssociation a, FlatView flat, MemberSummary person) {
        return new ResidentView(
                a.getId(),
                a.getFlatId(),
                flat == null ? null : flat.identifier(),
                flat == null ? null : flat.buildingName(),
                a.getUserId(),
                person == null ? null : person.fullName(),
                person == null ? null : person.email(),
                a.getRelation(),
                a.getParentAssociationId(),
                a.getStartAt(),
                a.getEndAt(),
                a.isActive());
    }

    private static Map<String, Object> summary(ResidentAssociation a) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("flatId", a.getFlatId());
        m.put("userId", a.getUserId());
        m.put("relation", a.getRelation().name());
        m.put("parentAssociationId", a.getParentAssociationId());
        m.put("startAt", a.getStartAt() == null ? null : a.getStartAt().toString());
        m.put("endAt", a.getEndAt() == null ? null : a.getEndAt().toString());
        return m;
    }

    private void record(Actor actor, UUID societyId, String action, UUID targetId,
                        Map<String, Object> before, Map<String, Object> after) {
        audit.record(AuditEntry.builder()
                .societyId(societyId)
                .actorUserId(actor.userId())
                .action(action)
                .targetType("ResidentAssociation")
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
