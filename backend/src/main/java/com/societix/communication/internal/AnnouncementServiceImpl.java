package com.societix.communication.internal;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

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
import com.societix.authorization.api.AuthorizationService;
import com.societix.authorization.api.CurrentActor;
import com.societix.authorization.api.Permission;
import com.societix.authorization.api.PermissionMatrix;
import com.societix.authorization.api.PermissionScope;
import com.societix.common.api.ApiFieldError;
import com.societix.common.api.NotFoundException;
import com.societix.common.api.PageQuery;
import com.societix.common.api.PageResponse;
import com.societix.common.api.ValidationException;
import com.societix.communication.api.AnnouncementService;
import com.societix.communication.api.AnnouncementTargetType;
import com.societix.communication.api.AnnouncementView;
import com.societix.notification.api.NotificationPayload;
import com.societix.notification.api.NotificationService;
import com.societix.resident.api.ResidentAudience;
import com.societix.societyproperty.api.FlatView;
import com.societix.societyproperty.api.PropertyStructureService;
import com.societix.tenancy.api.TenantContext;
import com.societix.tenancy.api.TenantDataScope;

/**
 * Default {@link AnnouncementService} (task 19.1; Req 6.1-6.7, 16.3).
 *
 * <p>Order of operations: arm tenant isolation, resolve the actor and authorize, validate the
 * input and the target (through the tenant-scoped property lookups, so a foreign target is
 * indistinguishable from a missing one), resolve the audience, and only then write. The
 * announcement, its audit record, and one in-app notification per distinct targeted resident all
 * commit in one transaction, so a rejected publication leaves nothing behind (Req 6.2, 6.3, 6.6).
 */
@Service
class AnnouncementServiceImpl implements AnnouncementService {

    static final String NOTIFICATION_TYPE = "ANNOUNCEMENT_PUBLISHED";
    /** Length of the body preview carried in the notification (full text lives on the announcement). */
    static final int PREVIEW_LENGTH = 280;

    private static final String NOT_FOUND = "The requested resource was not found.";
    /** Stand-in for an empty IN list; UUIDv7 ids never equal the nil UUID. */
    private static final UUID NONE = new UUID(0L, 0L);

    private final AnnouncementRepository announcements;
    private final PropertyStructureService properties;
    private final ResidentAudience residents;
    private final NotificationService notifications;
    private final TenantDataScope tenantDataScope;
    private final TenantContext tenantContext;
    private final CurrentActor currentActor;
    private final AuthorizationService authorization;
    private final AuditService audit;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    AnnouncementServiceImpl(
            AnnouncementRepository announcements,
            PropertyStructureService properties,
            ResidentAudience residents,
            NotificationService notifications,
            TenantDataScope tenantDataScope,
            TenantContext tenantContext,
            CurrentActor currentActor,
            AuthorizationService authorization,
            AuditService audit,
            ObjectMapper objectMapper,
            Clock clock) {
        this.announcements = announcements;
        this.properties = properties;
        this.residents = residents;
        this.notifications = notifications;
        this.tenantDataScope = tenantDataScope;
        this.tenantContext = tenantContext;
        this.currentActor = currentActor;
        this.authorization = authorization;
        this.audit = audit;
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    // ------------------------------------------------------------------ publish

    @Override
    @Transactional
    public AnnouncementView publish(String title, String body, AnnouncementTargetType targetType, UUID targetId) {
        tenantDataScope.activate();
        Actor actor = currentActor.require();
        authorization.checkPermission(actor, Permission.ANNOUNCEMENT_PUBLISH);
        UUID societyId = tenantContext.currentSocietyId();

        String cleanTitle = trimToNull(title);
        String cleanBody = body == null ? "" : body.strip();
        validateContent(cleanTitle, cleanBody);

        AnnouncementTargetType type = targetType == null ? AnnouncementTargetType.SOCIETY : targetType;
        Set<UUID> recipients = switch (type) {
            case SOCIETY -> {
                if (targetId != null) {
                    throw new ValidationException("targetId", "not-allowed",
                            "A society-wide announcement does not name a building or flat.");
                }
                yield residents.activeResidentUserIds();
            }
            case BUILDING -> residents.activeResidentUserIds(flatsOfBuilding(requireBuilding(targetId)));
            case FLAT -> residents.activeResidentUserIds(Set.of(requireFlat(targetId)));
        };

        Announcement a = new Announcement(societyId, cleanTitle, cleanBody, type, targetId,
                actor.userId(), OffsetDateTime.now(clock));
        announcements.saveAndFlush(a);
        record(actor, societyId, a, recipients.size());

        NotificationPayload payload = new NotificationPayload(NOTIFICATION_TYPE, cleanTitle, preview(cleanBody),
                Map.of("announcementId", a.getId().toString()));
        // A Set: a resident of several targeted flats is notified exactly once (Req 6.3).
        for (UUID recipient : recipients) {
            notifications.createInApp(recipient, societyId, payload);
        }
        return toView(a);
    }

    // ------------------------------------------------------------------ read

    @Override
    @Transactional(readOnly = true)
    public PageResponse<AnnouncementView> list(int page, int size) {
        tenantDataScope.activate();
        Actor actor = currentActor.require();
        authorization.checkPermission(actor, Permission.ANNOUNCEMENT_VIEW);
        UUID societyId = tenantContext.currentSocietyId();
        PageRequest pageable = PageRequest.of(PageQuery.normalizePage(page), PageQuery.clampSize(size),
                Sort.by(Sort.Order.desc("publishedAt"), Sort.Order.desc("id")));

        Page<Announcement> result;
        if (seesWholeSociety(actor)) {
            result = announcements.findBySocietyId(societyId, pageable);
        } else {
            Reach reach = reachOf(actor);
            result = announcements.findVisibleToResident(societyId,
                    AnnouncementTargetType.SOCIETY, AnnouncementTargetType.BUILDING, AnnouncementTargetType.FLAT,
                    nonEmpty(reach.buildingIds()), nonEmpty(reach.flatIds()), pageable);
        }
        List<AnnouncementView> views = result.getContent().stream().map(AnnouncementServiceImpl::toView).toList();
        return PageResponse.of(views, result.getNumber(), result.getSize(), result.getTotalElements());
    }

    @Override
    @Transactional(readOnly = true)
    public AnnouncementView get(UUID announcementId) {
        tenantDataScope.activate();
        Actor actor = currentActor.require();
        authorization.checkPermission(actor, Permission.ANNOUNCEMENT_VIEW);
        UUID societyId = tenantContext.currentSocietyId();
        if (announcementId == null) {
            throw new NotFoundException(NOT_FOUND);
        }
        Announcement a = announcements.findBySocietyIdAndId(societyId, announcementId)
                .orElseThrow(() -> new NotFoundException(NOT_FOUND));
        if (!seesWholeSociety(actor) && !reachOf(actor).covers(a)) {
            throw new NotFoundException(NOT_FOUND); // outside the resident's target scope (Req 6.7, 1.7)
        }
        return toView(a);
    }

    // ------------------------------------------------------------------ helpers

    /** The buildings and flats a resident is actively associated with. */
    private record Reach(Set<UUID> buildingIds, Set<UUID> flatIds) {

        boolean covers(Announcement a) {
            return switch (a.getTargetType()) {
                case SOCIETY -> true;
                case BUILDING -> buildingIds.contains(a.getTargetId());
                case FLAT -> flatIds.contains(a.getTargetId());
            };
        }
    }

    /**
     * Whether any of the actor's roles may view announcements at SOCIETY scope (Permission Matrix:
     * publishers and staff). Flat-scoped and assigned-scope roles see only what targets them.
     */
    private static boolean seesWholeSociety(Actor actor) {
        return actor.roles().stream().anyMatch(role ->
                PermissionMatrix.scopeFor(role, Permission.ANNOUNCEMENT_VIEW) == PermissionScope.SOCIETY);
    }

    private Reach reachOf(Actor actor) {
        Set<UUID> flatIds = residents.activeFlatIdsOf(actor.userId());
        Set<UUID> buildingIds = new LinkedHashSet<>();
        for (UUID flatId : flatIds) {
            properties.findFlat(flatId).map(FlatView::buildingId).ifPresent(buildingIds::add);
        }
        return new Reach(Set.copyOf(buildingIds), flatIds);
    }

    private static Set<UUID> nonEmpty(Set<UUID> ids) {
        return ids.isEmpty() ? Set.of(NONE) : ids;
    }

    private static void validateContent(String title, String body) {
        List<ApiFieldError> errors = new ArrayList<>();
        if (title == null) {
            errors.add(new ApiFieldError("title", "required", "Enter a title."));
        } else if (title.length() > MAX_TITLE) {
            errors.add(new ApiFieldError("title", "length", "Title must be at most " + MAX_TITLE + " characters."));
        }
        if (body.length() > MAX_BODY) {
            errors.add(new ApiFieldError("body", "length", "Body must be at most " + MAX_BODY + " characters."));
        }
        if (!errors.isEmpty()) {
            throw new ValidationException("The announcement is not valid.", errors);
        }
    }

    /** Validates a building target in the current Society (Req 6.6). */
    private UUID requireBuilding(UUID buildingId) {
        if (buildingId == null) {
            throw new ValidationException("targetId", "required", "Choose the building to address.");
        }
        try {
            return properties.getBuilding(buildingId).id();
        } catch (NotFoundException missing) {
            throw new ValidationException("targetId", "not-found", "The selected building does not exist.");
        }
    }

    /** Validates a flat target in the current Society (Req 6.6). */
    private UUID requireFlat(UUID flatId) {
        if (flatId == null) {
            throw new ValidationException("targetId", "required", "Choose the flat to address.");
        }
        return properties.findFlat(flatId).map(FlatView::id)
                .orElseThrow(() -> new ValidationException("targetId", "not-found", "The selected flat does not exist."));
    }

    private Set<UUID> flatsOfBuilding(UUID buildingId) {
        Set<UUID> ids = new LinkedHashSet<>();
        int page = 0;
        PageResponse<FlatView> flats;
        do {
            flats = properties.listFlats(buildingId, null, page++, PageQuery.MAX_SIZE);
            flats.content().forEach(f -> ids.add(f.id()));
        } while (page < flats.totalPages());
        return ids;
    }

    static String preview(String body) {
        if (body == null || body.isBlank()) {
            return null;
        }
        return body.length() <= PREVIEW_LENGTH ? body : body.substring(0, PREVIEW_LENGTH - 1).stripTrailing() + "\u2026";
    }

    private static AnnouncementView toView(Announcement a) {
        return new AnnouncementView(a.getId(), a.getTitle(), a.getBody(), a.getTargetType(), a.getTargetId(),
                a.getPublishedByUserId(), a.getPublishedAt());
    }

    private void record(Actor actor, UUID societyId, Announcement a, int recipientCount) {
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("title", a.getTitle());
        after.put("targetType", a.getTargetType().name());
        after.put("targetId", a.getTargetId());
        after.put("recipientCount", recipientCount);
        String summary;
        try {
            summary = objectMapper.writeValueAsString(after);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Could not serialize audit summary", e);
        }
        audit.record(AuditEntry.builder()
                .societyId(societyId)
                .actorUserId(actor.userId())
                .action("ANNOUNCEMENT_PUBLISHED")
                .targetType("Announcement")
                .targetId(a.getId().toString())
                .afterSummary(summary)
                .build());
    }

    private static String trimToNull(String s) {
        if (s == null) {
            return null;
        }
        String t = s.strip();
        return t.isEmpty() ? null : t;
    }
}
