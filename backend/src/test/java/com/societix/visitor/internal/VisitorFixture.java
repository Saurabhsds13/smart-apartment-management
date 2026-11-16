package com.societix.visitor.internal;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.societix.audit.api.AuditService;
import com.societix.authorization.api.Actor;
import com.societix.authorization.api.CurrentActor;
import com.societix.authorization.internal.AuthorizationServiceImpl;
import com.societix.identity.api.MembershipRole;
import com.societix.notification.api.NotificationPayload;
import com.societix.notification.api.NotificationService;
import com.societix.resident.api.FlatAssociationCheck;
import com.societix.resident.api.ResidentAudience;
import com.societix.societyproperty.api.FlatView;
import com.societix.societyproperty.api.PropertyStructureService;
import com.societix.tenancy.api.TenantContext;
import com.societix.tenancy.api.TenantDataScope;
import com.societix.visitor.api.VisitorStatus;

/**
 * Builds a {@link VisitorServiceImpl} over a stateful in-memory record store, the REAL
 * authorization service and Permission Matrix, a controllable actor/tenant, and a clock that can
 * be advanced. The store fakes honour the society argument exactly as the tenant-scoped repository
 * does.
 */
final class VisitorFixture {

    static final UUID SOCIETY_A = UUID.randomUUID();
    static final UUID SOCIETY_B = UUID.randomUUID();
    static final Instant START = Instant.parse("2025-01-15T10:00:00Z");

    final Map<UUID, VisitorRecord> store = new LinkedHashMap<>();
    /** flat id -> owning society. */
    final Map<UUID, UUID> flats = new LinkedHashMap<>();
    /** flat id -> users actively associated with it. */
    final Map<UUID, Set<UUID>> occupants = new HashMap<>();
    final AuditService audit = mock(AuditService.class);
    final VisitorRecordRepository repo = mock(VisitorRecordRepository.class);
    final NotificationService notifications = mock(NotificationService.class);
    /** In-app notifications created, in order. */
    final List<Sent> sent = new ArrayList<>();
    final MutableClock clock = new MutableClock(START);
    final VisitorServiceImpl service;

    private Actor actor;

    VisitorFixture(MembershipRole role) {
        actingAs(role, UUID.randomUUID());
        TenantContext tenant = mock(TenantContext.class);
        lenient().when(tenant.currentSocietyId()).thenAnswer(i -> actor.societyId().orElseThrow());
        CurrentActor current = () -> actor;
        TenantDataScope scope = () -> { };

        PropertyStructureService properties = mock(PropertyStructureService.class);
        lenient().when(properties.findFlat(any())).thenAnswer(i -> {
            UUID id = i.getArgument(0);
            return Objects.equals(flats.get(id), actor.societyId().orElse(null))
                    ? Optional.of(new FlatView(id, UUID.randomUUID(), "Tower A", "A-" + id.toString().substring(0, 4), 1, null))
                    : Optional.empty();
        });

        // Mirrors the resident module: answers for the current society only.
        ResidentAudience residents = mock(ResidentAudience.class);
        lenient().when(residents.activeFlatIdsOf(any())).thenAnswer(i -> {
            Set<UUID> out = new HashSet<>();
            occupants.forEach((flat, users) -> {
                if (users.contains(i.getArgument(0)) && Objects.equals(flats.get(flat), actor.societyId().orElse(null))) {
                    out.add(flat);
                }
            });
            return out;
        });

        lenient().when(residents.activeResidentUserIds(anyCollection())).thenAnswer(i -> {
            Collection<UUID> flatIds = i.getArgument(0);
            Set<UUID> out = new HashSet<>();
            for (UUID flat : flatIds) {
                if (Objects.equals(flats.get(flat), actor.societyId().orElse(null))) {
                    out.addAll(occupants.getOrDefault(flat, Set.of()));
                }
            }
            return out;
        });
        FlatAssociationCheck associations = (flatId, userId) ->
                Objects.equals(flats.get(flatId), actor.societyId().orElse(null))
                        && occupants.getOrDefault(flatId, Set.of()).contains(userId);

        // Records each in-app notification; the society must be the current one, as in the real service.
        lenient().when(notifications.createInApp(any(), any(), any(NotificationPayload.class))).thenAnswer(i -> {
            UUID society = i.getArgument(1);
            if (!society.equals(actor.societyId().orElse(null))) {
                throw new IllegalArgumentException("Notification society must be the current Tenant_Context");
            }
            sent.add(new Sent(i.getArgument(0), society, i.getArgument(2)));
            return UUID.randomUUID();
        });

        lenient().when(repo.findBySocietyIdAndId(any(), any())).thenAnswer(i ->
                Optional.ofNullable(store.get((UUID) i.getArgument(1)))
                        .filter(r -> r.getSocietyId().equals(i.getArgument(0))));
        lenient().when(repo.findLog(any(), any(), any(), any(), anyBoolean(), any(), any(Pageable.class)))
                .thenAnswer(i -> {
                    UUID society = i.getArgument(0);
                    Collection<VisitorStatus> statuses = i.getArgument(1);
                    OffsetDateTime from = i.getArgument(2);
                    OffsetDateTime to = i.getArgument(3);
                    boolean restrict = i.getArgument(4);
                    Collection<UUID> flatIds = i.getArgument(5);
                    Pageable pageable = i.getArgument(6);
                    List<VisitorRecord> rows = store.values().stream()
                            .filter(r -> r.getSocietyId().equals(society))
                            .filter(r -> statuses.contains(r.getStatus()))
                            .filter(r -> !r.getEntryAt().isBefore(from) && r.getEntryAt().isBefore(to))
                            // SQL: NULL IN (...) is never true.
                            .filter(r -> !restrict || (r.getFlatId() != null && flatIds.contains(r.getFlatId())))
                            .sorted(Comparator.comparing(VisitorRecord::getEntryAt)
                                    .thenComparing(VisitorRecord::getId).reversed())
                            .toList();
                    return new PageImpl<>(rows, pageable, rows.size());
                });
        lenient().when(repo.saveAndFlush(any(VisitorRecord.class))).thenAnswer(i -> {
            VisitorRecord r = i.getArgument(0);
            store.put(r.getId(), r);
            return r;
        });

        service = new VisitorServiceImpl(repo, properties, residents, associations, notifications, scope, tenant, current,
                new AuthorizationServiceImpl(), audit, new ObjectMapper(), clock);
    }

    VisitorFixture actingAs(MembershipRole role, UUID userId) {
        return actingAs(role, userId, SOCIETY_A);
    }

    VisitorFixture actingAs(MembershipRole role, UUID userId, UUID society) {
        this.actor = new Actor(userId, Set.of(role), Optional.of(society), Set.of(), false);
        return this;
    }

    UUID actorId() {
        return actor.userId();
    }

    UUID flatIn(UUID society) {
        UUID id = UUID.randomUUID();
        flats.put(id, society);
        return id;
    }

    UUID flatOccupiedBy(UUID userId) {
        UUID id = flatIn(SOCIETY_A);
        occupants.computeIfAbsent(id, f -> new HashSet<>()).add(userId);
        return id;
    }

    /** Associates {@code userId} actively with an existing {@code flatId}. */
    void occupy(UUID flatId, UUID userId) {
        occupants.computeIfAbsent(flatId, f -> new HashSet<>()).add(userId);
    }

    /** One in-app notification handed to the notification module. */
    record Sent(UUID recipient, UUID societyId, NotificationPayload payload) {
    }

    void advance(Duration d) {
        clock.now = clock.now.plus(d);
    }

    /** A UTC clock whose instant the test controls. */
    static final class MutableClock extends Clock {
        Instant now;

        MutableClock(Instant start) {
            this.now = start;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
