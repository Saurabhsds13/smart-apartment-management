package com.societix.facilitybooking.internal;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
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

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.orm.ObjectOptimisticLockingFailureException;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.societix.audit.api.AuditService;
import com.societix.authorization.api.Actor;
import com.societix.authorization.api.CurrentActor;
import com.societix.authorization.internal.AuthorizationServiceImpl;
import com.societix.facilitybooking.api.ApprovalPolicy;
import com.societix.facilitybooking.api.BookableWindow;
import com.societix.facilitybooking.api.BookableWindowInput;
import com.societix.facilitybooking.api.BookingInput;
import com.societix.facilitybooking.api.BookingStatus;
import com.societix.identity.api.MembershipRole;
import com.societix.notification.api.NotificationService;
import com.societix.resident.api.FlatAssociationCheck;
import com.societix.resident.api.ResidentAudience;
import com.societix.societyproperty.api.FlatView;
import com.societix.societyproperty.api.PropertyStructureService;
import com.societix.tenancy.api.TenantContext;
import com.societix.tenancy.api.TenantDataScope;

/**
 * Builds a {@link BookingServiceImpl} over stateful in-memory booking and facility stores, the
 * REAL authorization service and Permission Matrix, a controllable actor/tenant, and a movable
 * clock. The booking store's {@code saveAndFlush} simulates the database exclusion constraint
 * {@code ex_bookings_no_overlap}: a pending/confirmed row overlapping another pending/confirmed
 * row of the same facility ({@code [)} semantics) fails with SQLSTATE 23P01, as PostgreSQL does.
 */
final class BookingFixture {

    static final UUID SOCIETY_A = UUID.randomUUID();
    static final UUID SOCIETY_B = UUID.randomUUID();
    static final ZoneId IST = BookableWindow.ZONE;
    /** 2025-01-15 15:30 IST. */
    static final Instant START = Instant.parse("2025-01-15T10:00:00Z");

    final Map<UUID, Booking> store = new LinkedHashMap<>();
    final Map<UUID, Facility> facilityStore = new LinkedHashMap<>();
    /** flat id -> owning society. */
    final Map<UUID, UUID> flats = new LinkedHashMap<>();
    /** flat id -> users actively associated with it. */
    final Map<UUID, Set<UUID>> occupants = new HashMap<>();
    final AuditService audit = mock(AuditService.class);
    final NotificationService notifications = mock(NotificationService.class);
    final BookingRepository repo = mock(BookingRepository.class);
    final FacilityRepository facilities = mock(FacilityRepository.class);
    final ObjectMapper objectMapper = new ObjectMapper();
    final MutableClock clock = new MutableClock(START);
    final BookingServiceImpl service;

    /** When true the overlap pre-check misses (as in a race), leaving only the constraint. */
    boolean precheckBlind;
    /** When true the next save fails as a stale optimistic-lock version. */
    boolean nextSaveStale;

    private Actor actor;

    BookingFixture(MembershipRole role) {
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
        // Mirrors ResidentFlatAssociationCheck: answers for the current society only.
        FlatAssociationCheck associations = (flatId, userId) ->
                Objects.equals(flats.get(flatId), actor.societyId().orElse(null))
                        && occupants.getOrDefault(flatId, Set.of()).contains(userId);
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

        lenient().when(facilities.findBySocietyIdAndId(any(), any())).thenAnswer(i ->
                Optional.ofNullable(facilityStore.get((UUID) i.getArgument(1)))
                        .filter(f -> f.getSocietyId().equals(i.getArgument(0))));

        lenient().when(repo.findBySocietyIdAndId(any(), any())).thenAnswer(i ->
                Optional.ofNullable(store.get((UUID) i.getArgument(1)))
                        .filter(b -> b.getSocietyId().equals(i.getArgument(0))));
        lenient().when(repo.existsOverlap(any(), any(), any(), any(), any(), any())).thenAnswer(i -> {
            if (precheckBlind) {
                return false;
            }
            UUID society = i.getArgument(0);
            UUID facility = i.getArgument(1);
            Collection<BookingStatus> holding = i.getArgument(2);
            OffsetDateTime s = i.getArgument(3);
            OffsetDateTime e = i.getArgument(4);
            UUID exclude = i.getArgument(5);
            return store.values().stream().anyMatch(b -> b.getSocietyId().equals(society)
                    && b.getFacilityId().equals(facility) && holding.contains(b.getStatus())
                    && b.overlaps(s, e) && !b.getId().equals(exclude));
        });
        lenient().when(repo.findHolding(any(), any(), any(), any(), any())).thenAnswer(i -> {
            Collection<BookingStatus> holding = i.getArgument(2);
            return store.values().stream()
                    .filter(b -> b.getSocietyId().equals(i.getArgument(0)) && b.getFacilityId().equals(i.getArgument(1))
                            && holding.contains(b.getStatus()) && b.overlaps(i.getArgument(3), i.getArgument(4)))
                    .sorted(Comparator.comparing(Booking::getStartAt))
                    .toList();
        });
        lenient().when(repo.findPage(any(), any(), any(), any(), anyBoolean(), any(), anyBoolean(), any(), any(),
                any(Pageable.class))).thenAnswer(i -> {
                    UUID society = i.getArgument(0);
                    Collection<BookingStatus> statuses = i.getArgument(1);
                    OffsetDateTime from = i.getArgument(2);
                    OffsetDateTime to = i.getArgument(3);
                    boolean restrictFacility = i.getArgument(4);
                    UUID facilityId = i.getArgument(5);
                    boolean restrictOwn = i.getArgument(6);
                    Collection<UUID> flatIds = i.getArgument(7);
                    UUID userId = i.getArgument(8);
                    List<Booking> rows = store.values().stream()
                            .filter(b -> b.getSocietyId().equals(society) && statuses.contains(b.getStatus())
                                    && b.overlaps(from, to)
                                    && (!restrictFacility || b.getFacilityId().equals(facilityId))
                                    && (!restrictOwn || flatIds.contains(b.getFlatId())
                                            || b.getRequestedByUserId().equals(userId)))
                            .sorted(Comparator.comparing(Booking::getStartAt))
                            .toList();
                    return new PageImpl<>(rows, i.getArgument(9), rows.size());
                });
        lenient().when(repo.saveAndFlush(any(Booking.class))).thenAnswer(i -> {
            Booking b = i.getArgument(0);
            if (nextSaveStale) {
                nextSaveStale = false;
                throw new ObjectOptimisticLockingFailureException(Booking.class, b.getId());
            }
            if (b.getStatus().holdsWindow() && store.values().stream().anyMatch(o -> !o.getId().equals(b.getId())
                    && o.getFacilityId().equals(b.getFacilityId()) && o.getStatus().holdsWindow()
                    && o.overlaps(b.getStartAt(), b.getEndAt()))) {
                throw new DataIntegrityViolationException("could not execute statement",
                        new SQLException("ERROR: conflicting key value violates exclusion constraint \""
                                + BookingServiceImpl.EXCLUSION_CONSTRAINT + "\"", "23P01"));
            }
            store.put(b.getId(), b);
            return b;
        });

        service = new BookingServiceImpl(repo, facilities, properties, associations, residents, notifications,
                scope, tenant, current, new AuthorizationServiceImpl(), audit, objectMapper, clock);
    }

    // ------------------------------------------------------------------ actors

    BookingFixture actingAs(MembershipRole role, UUID userId) {
        return actingAs(role, userId, SOCIETY_A);
    }

    BookingFixture actingAs(MembershipRole role, UUID userId, UUID society) {
        this.actor = new Actor(userId, Set.of(role), Optional.of(society), Set.of(), false);
        return this;
    }

    UUID actorId() {
        return actor.userId();
    }

    // ------------------------------------------------------------------ seed data

    UUID flatIn(UUID society) {
        UUID id = UUID.randomUUID();
        flats.put(id, society);
        return id;
    }

    /** A flat of society A that {@code userId} occupies. */
    UUID flatOccupiedBy(UUID userId) {
        UUID id = flatIn(SOCIETY_A);
        occupants.computeIfAbsent(id, f -> new HashSet<>()).add(userId);
        return id;
    }

    /** 06:00-22:00 IST, 30 days ahead, 30-240 minutes in 30-minute slots. */
    static BookableWindowInput window() {
        return new BookableWindowInput("06:00", "22:00", 30, 30, 240, 30);
    }

    Facility facility(UUID society, ApprovalPolicy policy, int capacity) {
        Facility f = new Facility(society, "Hall " + facilityStore.size(), policy, capacity,
                BookableWindowCodec.toJson(objectMapper, BookableWindow.from(window())));
        facilityStore.put(f.getId(), f);
        return f;
    }

    Facility facility(ApprovalPolicy policy) {
        return facility(SOCIETY_A, policy, 20);
    }

    // ------------------------------------------------------------------ time

    /** {@code HH:mm} IST on today's IST date plus {@code days}. */
    static OffsetDateTime at(int days, String hhmm) {
        LocalDate day = LocalDate.ofInstant(START, IST).plusDays(days);
        return day.atTime(LocalTime.parse(hhmm)).atZone(IST).toOffsetDateTime();
    }

    static BookingInput input(Facility f, UUID flatId, OffsetDateTime start, OffsetDateTime end) {
        return new BookingInput(f.getId(), flatId, start, end, 4);
    }

    /** A mutable clock so tests can move past a booking's start or end. */
    static final class MutableClock extends Clock {
        private Instant now;

        MutableClock(Instant now) {
            this.now = now;
        }

        void set(OffsetDateTime when) {
            this.now = when.toInstant();
        }

        void advance(Duration d) {
            this.now = now.plus(d);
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
