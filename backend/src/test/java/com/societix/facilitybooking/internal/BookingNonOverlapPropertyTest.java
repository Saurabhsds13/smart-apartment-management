package com.societix.facilitybooking.internal;

import static com.societix.facilitybooking.internal.BookingFixture.SOCIETY_A;
import static com.societix.facilitybooking.internal.BookingFixture.at;
import static com.societix.facilitybooking.internal.BookingFixture.input;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mockingDetails;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import com.societix.common.api.ConflictException;
import com.societix.common.api.ValidationException;
import com.societix.facilitybooking.api.ApprovalPolicy;
import com.societix.facilitybooking.api.BookingStatus;
import com.societix.facilitybooking.api.BookingView;
import com.societix.identity.api.MembershipRole;

import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.Tuple;

/**
 * Property-based test for booking conflict prevention (task 29.3; design.md Correctness Property 8;
 * Req 12.7, 12.8, BR5).
 *
 * <p><strong>Feature: societix-platform, Property 8: Booking non-overlap invariant</strong> - for
 * all sequences, over 1-3 facilities of Society A (each {@code auto} or {@code staff_approval}) and
 * the next three days, of booking requests (fresh slot-aligned windows inside the bookable hours,
 * windows identical to or adjacent to an existing booking's window, on the same or another
 * facility), approvals, rejections, cancellations, no-shows and clock advances - each optionally
 * "racing": the overlap pre-check is blinded as if a concurrent overlapping request had not yet
 * committed, so only the {@code ex_bookings_no_overlap} exclusion-constraint backstop (simulated by
 * the fixture's {@code saveAndFlush}, SQLSTATE 23P01) can stop it - after every step:
 * <ul>
 *   <li>no two holding (pending/confirmed) bookings of the same facility overlap ({@code [)}
 *       semantics);</li>
 *   <li>a request is accepted iff its window overlaps no holding booking of the same facility
 *       (model-based expectation); adjacent windows are therefore always accepted and bookings of
 *       other facilities never conflict;</li>
 *   <li>a conflicting request is rejected with {@link ConflictException}, a request starting in the
 *       past with {@link ValidationException}, and either rejection changes no booking and writes no
 *       audit record;</li>
 *   <li>rejecting or cancelling frees the window, so an identical later request succeeds.</li>
 * </ul>
 *
 * <p>Real-thread concurrency is not exercised here (the fixture's stores and Mockito answers are
 * not thread-safe); concurrent requests against a real database are covered by task 29.4.
 *
 * <p>Validates: Requirements 12.7, 12.8
 */
@org.junit.jupiter.api.Tag("property")
@net.jqwik.api.Tag("property")
class BookingNonOverlapPropertyTest {

    enum Kind { FRESH, IDENTICAL, ADJACENT_AFTER, ADJACENT_BEFORE, APPROVE, REJECT, CANCEL, NO_SHOW, ADVANCE }

    /** 06:00-22:00 IST in 30-minute slots: 32 slots per day. */
    private static final int SLOTS_PER_DAY = 32;
    private static final Duration SLOT = Duration.ofMinutes(30);

    /**
     * One generated step.
     *
     * @param kind     what to do
     * @param facility index of the target facility (mod facility count)
     * @param day      FRESH: day offset 1..3 from the start date
     * @param slot     FRESH: start slot 0..31 from 06:00; ADVANCE: number of 30-minute slots to move the clock
     * @param len      request length in slots 1..8 (30-240 minutes)
     * @param pick     selects an existing booking (mod booking count)
     * @param racing   blind the overlap pre-check for this attempt (simulated concurrent request)
     * @param manager  act as the Facility Manager (society scope) rather than the requesting resident
     * @param rebook   REJECT/CANCEL: immediately re-request the freed window on the same facility
     */
    record Step(Kind kind, int facility, int day, int slot, int len, int pick, boolean racing,
                boolean manager, boolean rebook) {
    }

    /** Model of one booking. */
    private static final class Model {
        final UUID id;
        final UUID facilityId;
        final OffsetDateTime start;
        final OffsetDateTime end;
        final UUID occupant;
        BookingStatus status;

        Model(UUID id, UUID facilityId, OffsetDateTime start, OffsetDateTime end, UUID occupant, BookingStatus status) {
            this.id = id;
            this.facilityId = facilityId;
            this.start = start;
            this.end = end;
            this.occupant = occupant;
            this.status = status;
        }

        boolean overlaps(OffsetDateTime s, OffsetDateTime e) {
            return start.isBefore(e) && s.isBefore(end);
        }
    }

    /** The world: fixture, facilities, residents and the model. */
    private static final class World {
        final BookingFixture fx = new BookingFixture(MembershipRole.OWNER);
        final List<Facility> facilities = new ArrayList<>();
        final List<UUID> residents = new ArrayList<>();
        final Map<UUID, UUID> flatOf = new LinkedHashMap<>();
        final Map<UUID, Model> model = new LinkedHashMap<>();
        final List<Model> order = new ArrayList<>();
        final UUID managerId = UUID.randomUUID();
    }

    /**
     * <strong>Validates: Requirements 12.7, 12.8</strong>
     */
    @Property(tries = 200)
    void holdingBookingsNeverOverlap(@ForAll("policies") List<ApprovalPolicy> policies,
                                     @ForAll("steps") List<Step> steps) {
        World w = new World();
        for (ApprovalPolicy p : policies) {
            w.facilities.add(w.fx.facility(p));
        }
        for (int i = 0; i < 2; i++) {
            UUID user = UUID.randomUUID();
            w.residents.add(user);
            w.flatOf.put(user, w.fx.flatOccupiedBy(user));
        }

        for (Step step : steps) {
            Facility facility = w.facilities.get(step.facility() % w.facilities.size());
            UUID resident = w.residents.get(step.pick() % w.residents.size());
            switch (step.kind()) {
                case FRESH -> {
                    int slot = Math.min(step.slot(), SLOTS_PER_DAY - step.len());
                    OffsetDateTime s = at(step.day(), "06:00").plus(SLOT.multipliedBy(slot));
                    request(w, step, facility, resident, s, s.plus(SLOT.multipliedBy(step.len())));
                }
                case IDENTICAL, ADJACENT_AFTER, ADJACENT_BEFORE -> {
                    Model src = pick(w, step);
                    if (src == null) {
                        continue;
                    }
                    OffsetDateTime s;
                    OffsetDateTime e;
                    Duration length = SLOT.multipliedBy(step.len());
                    if (step.kind() == Kind.IDENTICAL) {
                        s = src.start;
                        e = src.end;
                    } else if (step.kind() == Kind.ADJACENT_AFTER) {
                        s = src.end;
                        e = s.plus(length);
                    } else {
                        e = src.start;
                        s = e.minus(length);
                    }
                    if (!withinHours(s, e)) {
                        continue; // keep generated windows inside the bookable hours
                    }
                    request(w, step, facility, resident, s, e);
                }
                case APPROVE, REJECT, CANCEL, NO_SHOW -> transition(w, step);
                case ADVANCE -> w.fx.clock.advance(SLOT.multipliedBy(step.slot() + 1L));
                default -> throw new IllegalStateException();
            }
            assertInvariant(w, step);
        }
    }

    // ------------------------------------------------------------------ steps

    private static BookingView request(World w, Step step, Facility facility, UUID resident,
                                       OffsetDateTime s, OffsetDateTime e) {
        BookingFixture fx = w.fx;
        if (step.manager()) {
            fx.actingAs(MembershipRole.FACILITY_MANAGER, w.managerId);
        } else {
            fx.actingAs(MembershipRole.OWNER, resident);
        }
        UUID flat = w.flatOf.get(resident);
        boolean past = s.toInstant().isBefore(fx.clock.instant());
        boolean conflicting = w.model.values().stream().anyMatch(m -> m.facilityId.equals(facility.getId())
                && m.status.holdsWindow() && m.overlaps(s, e));
        Map<UUID, BookingStatus> before = statuses(fx);
        int auditsBefore = auditCount(fx);

        fx.precheckBlind = step.racing();
        try {
            if (past) {
                assertThatThrownBy(() -> fx.service.request(input(facility, flat, s, e)))
                        .as("past request %s-%s: %s", s, e, step).isInstanceOf(ValidationException.class);
            } else if (conflicting) {
                assertThatThrownBy(() -> fx.service.request(input(facility, flat, s, e)))
                        .as("overlapping request %s-%s (%s): %s", s, e, step.racing() ? "racing" : "normal", step)
                        .isInstanceOf(ConflictException.class)
                        .hasMessage(BookingServiceImpl.OVERLAP);
            } else {
                BookingView v = fx.service.request(input(facility, flat, s, e));
                BookingStatus expected = facility.getApprovalPolicy() == ApprovalPolicy.AUTO
                        ? BookingStatus.CONFIRMED : BookingStatus.PENDING;
                assertThat(v.status()).as("non-overlapping request accepted: %s", step).isEqualTo(expected);
                Model m = new Model(v.id(), facility.getId(), s, e, resident, expected);
                w.model.put(m.id, m);
                w.order.add(m);
                assertThat(statuses(fx)).as("only the new booking was added: %s", step)
                        .hasSize(before.size() + 1).containsAllEntriesOf(before);
                return v;
            }
        } finally {
            fx.precheckBlind = false;
        }
        assertThat(statuses(fx)).as("rejected request changes nothing: %s", step).isEqualTo(before);
        assertThat(auditCount(fx)).as("rejected request is not audited: %s", step).isEqualTo(auditsBefore);
        return null;
    }

    private static void transition(World w, Step step) {
        Model m = pick(w, step);
        if (m == null) {
            return;
        }
        BookingFixture fx = w.fx;
        OffsetDateTime now = OffsetDateTime.ofInstant(fx.clock.instant(), BookingFixture.IST);
        boolean beforeStart = now.isBefore(m.start);
        BookingStatus next;
        boolean allowed;
        switch (step.kind()) {
            case APPROVE -> {
                allowed = m.status == BookingStatus.PENDING && beforeStart;
                next = BookingStatus.CONFIRMED;
            }
            case REJECT -> {
                allowed = m.status == BookingStatus.PENDING;
                next = BookingStatus.REJECTED;
            }
            case CANCEL -> {
                allowed = m.status.holdsWindow() && beforeStart;
                next = BookingStatus.CANCELLED;
            }
            case NO_SHOW -> {
                allowed = m.status == BookingStatus.CONFIRMED && !now.isBefore(m.end);
                next = BookingStatus.NO_SHOW;
            }
            default -> throw new IllegalStateException();
        }
        if (step.kind() == Kind.CANCEL && !step.manager()) {
            // The occupant of the booked flat (the requester, or the resident a manager booked for).
            fx.actingAs(MembershipRole.OWNER, m.occupant);
        } else {
            fx.actingAs(MembershipRole.FACILITY_MANAGER, w.managerId);
        }
        Map<UUID, BookingStatus> before = statuses(fx);
        int auditsBefore = auditCount(fx);

        fx.precheckBlind = step.racing();
        try {
            Runnable call = switch (step.kind()) {
                case APPROVE -> () -> fx.service.approve(m.id);
                case REJECT -> () -> fx.service.reject(m.id);
                case CANCEL -> () -> fx.service.cancel(m.id);
                default -> () -> fx.service.markNoShow(m.id);
            };
            if (allowed) {
                call.run();
                m.status = next;
                Map<UUID, BookingStatus> expected = new LinkedHashMap<>(before);
                expected.put(m.id, next);
                assertThat(statuses(fx)).as("%s changes only its booking: %s", step.kind(), step).isEqualTo(expected);
            } else {
                assertThatThrownBy(call::run).as("disallowed %s on %s booking: %s", step.kind(), m.status, step)
                        .isInstanceOf(ConflictException.class);
                assertThat(statuses(fx)).as("refused transition changes nothing: %s", step).isEqualTo(before);
                assertThat(auditCount(fx)).isEqualTo(auditsBefore);
            }
        } finally {
            fx.precheckBlind = false;
        }

        // Rejecting/cancelling frees the window: an identical request on the same facility succeeds.
        if (allowed && step.rebook() && !next.holdsWindow()
                && !m.start.toInstant().isBefore(fx.clock.instant())) {
            Facility facility = w.facilities.stream().filter(f -> f.getId().equals(m.facilityId)).findFirst().orElseThrow();
            UUID resident = w.residents.get(step.pick() % w.residents.size());
            BookingView v = request(w, step, facility, resident, m.start, m.end);
            assertThat(v).as("freed window %s-%s is bookable again: %s", m.start, m.end, step).isNotNull();
        }
    }

    // ------------------------------------------------------------------ assertions

    private static void assertInvariant(World w, Step step) {
        Map<UUID, List<Booking>> holding = w.fx.store.values().stream()
                .filter(b -> b.getStatus().holdsWindow())
                .collect(Collectors.groupingBy(Booking::getFacilityId));
        holding.forEach((facility, list) -> {
            for (int i = 0; i < list.size(); i++) {
                for (int j = i + 1; j < list.size(); j++) {
                    Booking a = list.get(i);
                    Booking b = list.get(j);
                    assertThat(a.overlaps(b.getStartAt(), b.getEndAt()))
                            .as("holding bookings %s-%s and %s-%s overlap after %s",
                                    a.getStartAt(), a.getEndAt(), b.getStartAt(), b.getEndAt(), step)
                            .isFalse();
                }
            }
        });
        Map<UUID, BookingStatus> modelled = new LinkedHashMap<>();
        w.model.values().forEach(m -> modelled.put(m.id, m.status));
        assertThat(statuses(w.fx)).as("store matches model after %s", step).isEqualTo(modelled);
        assertThat(w.fx.store.values()).allSatisfy(b -> assertThat(b.getSocietyId()).isEqualTo(SOCIETY_A));
    }

    // ------------------------------------------------------------------ helpers

    private static Model pick(World w, Step step) {
        return w.order.isEmpty() ? null : w.order.get(step.pick() % w.order.size());
    }

    private static boolean withinHours(OffsetDateTime s, OffsetDateTime e) {
        var ls = s.atZoneSameInstant(BookingFixture.IST).toLocalDateTime();
        var le = e.atZoneSameInstant(BookingFixture.IST).toLocalDateTime();
        return ls.toLocalDate().equals(le.toLocalDate())
                && !ls.toLocalTime().isBefore(java.time.LocalTime.of(6, 0))
                && !le.toLocalTime().isAfter(java.time.LocalTime.of(22, 0));
    }

    private static Map<UUID, BookingStatus> statuses(BookingFixture fx) {
        Map<UUID, BookingStatus> out = new LinkedHashMap<>();
        fx.store.forEach((id, b) -> out.put(id, b.getStatus()));
        return out;
    }

    private static int auditCount(BookingFixture fx) {
        return mockingDetails(fx.audit).getInvocations().size();
    }

    // ------------------------------------------------------------------ generators

    @Provide
    Arbitrary<List<ApprovalPolicy>> policies() {
        return Arbitraries.of(ApprovalPolicy.class).list().ofMinSize(1).ofMaxSize(3);
    }

    @Provide
    Arbitrary<List<Step>> steps() {
        Arbitrary<Kind> kinds = Arbitraries.frequencyOf(
                Tuple.of(6, Arbitraries.just(Kind.FRESH)),
                Tuple.of(3, Arbitraries.just(Kind.IDENTICAL)),
                Tuple.of(2, Arbitraries.just(Kind.ADJACENT_AFTER)),
                Tuple.of(2, Arbitraries.just(Kind.ADJACENT_BEFORE)),
                Tuple.of(3, Arbitraries.just(Kind.APPROVE)),
                Tuple.of(2, Arbitraries.just(Kind.REJECT)),
                Tuple.of(2, Arbitraries.just(Kind.CANCEL)),
                Tuple.of(1, Arbitraries.just(Kind.NO_SHOW)),
                Tuple.of(1, Arbitraries.just(Kind.ADVANCE)));
        return Combinators.combine(
                        kinds,
                        Arbitraries.integers().between(0, 2),
                        Arbitraries.integers().between(1, 3),
                        Arbitraries.integers().between(0, SLOTS_PER_DAY - 1),
                        Arbitraries.integers().between(1, 8),
                        Arbitraries.integers().between(0, 99),
                        Arbitraries.integers().between(0, 7))
                .as((k, f, d, s, l, p, flags) -> new Step(k, f, d, s, l, p,
                        (flags & 1) != 0, (flags & 2) != 0, (flags & 4) != 0))
                .list().ofMinSize(1).ofMaxSize(40);
    }
}
