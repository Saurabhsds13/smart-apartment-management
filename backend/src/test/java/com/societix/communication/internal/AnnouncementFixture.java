package com.societix.communication.internal;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;

import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.societix.audit.api.AuditService;
import com.societix.authorization.api.Actor;
import com.societix.authorization.api.CurrentActor;
import com.societix.authorization.internal.AuthorizationServiceImpl;
import com.societix.common.api.NotFoundException;
import com.societix.common.api.PageResponse;
import com.societix.communication.api.AnnouncementTargetType;
import com.societix.identity.api.MembershipRole;
import com.societix.notification.api.NotificationPayload;
import com.societix.notification.api.NotificationService;
import com.societix.resident.api.ResidentAudience;
import com.societix.societyproperty.api.BuildingView;
import com.societix.societyproperty.api.FlatView;
import com.societix.societyproperty.api.PropertyStructureService;
import com.societix.tenancy.api.TenantContext;
import com.societix.tenancy.api.TenantDataScope;

/**
 * Builds an {@link AnnouncementServiceImpl} over stateful in-memory stores (announcements,
 * buildings/flats, active resident associations, created notifications), the REAL authorization
 * service and Permission Matrix, and a controllable actor/tenant. Every fake honours the society
 * argument exactly as the tenant-scoped database queries do.
 */
final class AnnouncementFixture {

    static final UUID SOCIETY_A = UUID.randomUUID();
    static final UUID SOCIETY_B = UUID.randomUUID();

    /** A created in-app notification. */
    record Sent(UUID recipient, UUID societyId, NotificationPayload payload) {
    }

    private record FlatRow(UUID societyId, UUID buildingId) {
    }

    final Map<UUID, Announcement> store = new LinkedHashMap<>();
    /** building id -> owning society. */
    final Map<UUID, UUID> buildings = new LinkedHashMap<>();
    private final Map<UUID, FlatRow> flats = new LinkedHashMap<>();
    /** flat id -> users actively associated with it. */
    final Map<UUID, Set<UUID>> occupants = new LinkedHashMap<>();
    final List<Sent> sent = new ArrayList<>();
    final AuditService audit = mock(AuditService.class);
    final AnnouncementRepository repo = mock(AnnouncementRepository.class);
    final AnnouncementServiceImpl service;

    private Actor actor;

    AnnouncementFixture(MembershipRole role) {
        actingAs(role, UUID.randomUUID());
        TenantContext tenant = mock(TenantContext.class);
        lenient().when(tenant.currentSocietyId()).thenAnswer(i -> society());
        CurrentActor current = () -> actor;
        TenantDataScope scope = () -> { };

        PropertyStructureService properties = mock(PropertyStructureService.class);
        lenient().when(properties.getBuilding(any())).thenAnswer(i -> {
            UUID id = i.getArgument(0);
            if (!Objects.equals(buildings.get(id), society())) {
                throw new NotFoundException("not found");
            }
            return new BuildingView(id, "B-" + id.toString().substring(0, 4), null, 0, null);
        });
        lenient().when(properties.findFlat(any())).thenAnswer(i -> {
            UUID id = i.getArgument(0);
            FlatRow f = flats.get(id);
            return f != null && f.societyId().equals(society())
                    ? Optional.of(new FlatView(id, f.buildingId(), "Tower", "F-" + id.toString().substring(0, 4), 1, null))
                    : Optional.empty();
        });
        lenient().when(properties.listFlats(any(), any(), anyInt(), anyInt())).thenAnswer(i -> {
            UUID buildingId = i.getArgument(0);
            int page = i.getArgument(2);
            int size = i.getArgument(3);
            if (!Objects.equals(buildings.get(buildingId), society())) {
                throw new NotFoundException("not found");
            }
            List<FlatView> all = flats.entrySet().stream()
                    .filter(e -> e.getValue().buildingId().equals(buildingId))
                    .map(e -> new FlatView(e.getKey(), buildingId, "Tower", "F", 1, null))
                    .toList();
            List<FlatView> slice = all.stream().skip((long) page * size).limit(size).toList();
            return PageResponse.of(slice, page, size, all.size());
        });

        ResidentAudience residents = new ResidentAudience() {
            @Override
            public Set<UUID> activeResidentUserIds() {
                return usersIn(flats.keySet());
            }

            @Override
            public Set<UUID> activeResidentUserIds(Collection<UUID> flatIds) {
                return usersIn(flatIds);
            }

            @Override
            public Set<UUID> activeFlatIdsOf(UUID userId) {
                Set<UUID> out = new LinkedHashSet<>();
                occupants.forEach((flat, users) -> {
                    if (users.contains(userId) && inCurrentSociety(flat)) {
                        out.add(flat);
                    }
                });
                return out;
            }
        };

        NotificationService notifications = mock(NotificationService.class);
        lenient().when(notifications.createInApp(any(), any(), any(NotificationPayload.class))).thenAnswer(i -> {
            if (!society().equals(i.getArgument(1))) {
                throw new IllegalArgumentException("Notification society must be the current Tenant_Context");
            }
            sent.add(new Sent(i.getArgument(0), i.getArgument(1), i.getArgument(2)));
            return UUID.randomUUID();
        });

        lenient().when(repo.saveAndFlush(any(Announcement.class))).thenAnswer(i -> {
            Announcement a = i.getArgument(0);
            store.put(a.getId(), a);
            return a;
        });
        lenient().when(repo.findBySocietyIdAndId(any(), any())).thenAnswer(i ->
                Optional.ofNullable(store.get((UUID) i.getArgument(1)))
                        .filter(a -> a.getSocietyId().equals(i.getArgument(0))));
        lenient().when(repo.findBySocietyId(any(), any(Pageable.class))).thenAnswer(i ->
                page(a -> a.getSocietyId().equals(i.getArgument(0)), i.getArgument(1)));
        lenient().when(repo.findVisibleToResident(any(), any(), any(), any(), any(), any(), any(Pageable.class)))
                .thenAnswer(i -> {
                    UUID societyId = i.getArgument(0);
                    Collection<UUID> buildingIds = i.getArgument(4);
                    Collection<UUID> flatIds = i.getArgument(5);
                    return page(a -> a.getSocietyId().equals(societyId)
                            && (a.getTargetType() == AnnouncementTargetType.SOCIETY
                                || (a.getTargetType() == AnnouncementTargetType.BUILDING
                                    && buildingIds.contains(a.getTargetId()))
                                || (a.getTargetType() == AnnouncementTargetType.FLAT
                                    && flatIds.contains(a.getTargetId()))), i.getArgument(6));
                });

        service = new AnnouncementServiceImpl(repo, properties, residents, notifications, scope, tenant, current,
                new AuthorizationServiceImpl(), audit, new ObjectMapper(), new TickingClock());
    }

    private UUID society() {
        return actor.societyId().orElseThrow();
    }

    private boolean inCurrentSociety(UUID flatId) {
        FlatRow f = flats.get(flatId);
        return f != null && f.societyId().equals(society());
    }

    private Set<UUID> usersIn(Collection<UUID> flatIds) {
        Set<UUID> out = new LinkedHashSet<>();
        for (UUID flat : flatIds) {
            if (inCurrentSociety(flat)) {
                out.addAll(occupants.getOrDefault(flat, Set.of()));
            }
        }
        return out;
    }

    /** Newest first, as the service requests (publishedAt desc, id desc). */
    private PageImpl<Announcement> page(Predicate<Announcement> p, Pageable pageable) {
        List<Announcement> all = store.values().stream().filter(p)
                .sorted(Comparator.comparing(Announcement::getPublishedAt).reversed()
                        .thenComparing(Announcement::getId, Comparator.reverseOrder()))
                .toList();
        List<Announcement> slice = all.stream().skip(pageable.getOffset()).limit(pageable.getPageSize()).toList();
        return new PageImpl<>(slice, pageable, all.size());
    }

    AnnouncementFixture actingAs(MembershipRole role, UUID userId) {
        return actingAs(role, userId, SOCIETY_A);
    }

    AnnouncementFixture actingAs(MembershipRole role, UUID userId, UUID societyId) {
        this.actor = new Actor(userId, Set.of(role), Optional.of(societyId), Set.of(), false);
        return this;
    }

    UUID building(UUID societyId) {
        UUID id = UUID.randomUUID();
        buildings.put(id, societyId);
        return id;
    }

    UUID flat(UUID buildingId) {
        UUID id = UUID.randomUUID();
        flats.put(id, new FlatRow(buildings.get(buildingId), buildingId));
        return id;
    }

    /** Makes {@code userId} an active resident of {@code flatId}. */
    UUID resident(UUID flatId, UUID userId) {
        occupants.computeIfAbsent(flatId, f -> new HashSet<>()).add(userId);
        return userId;
    }

    UUID resident(UUID flatId) {
        return resident(flatId, UUID.randomUUID());
    }

    List<UUID> recipients() {
        return sent.stream().map(Sent::recipient).toList();
    }

    /** A clock that advances one minute per reading, so publication order is observable. */
    static final class TickingClock extends Clock {
        private Instant now = Instant.parse("2025-01-15T10:00:00Z");

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public synchronized Instant instant() {
            now = now.plusSeconds(60);
            return now;
        }
    }
}
