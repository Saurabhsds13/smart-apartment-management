package com.societix.facilitybooking.internal;

import static com.societix.facilitybooking.internal.BookingFixture.SOCIETY_A;
import static com.societix.facilitybooking.internal.BookingFixture.SOCIETY_B;
import static com.societix.facilitybooking.internal.BookingFixture.at;
import static com.societix.facilitybooking.internal.BookingFixture.input;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;

import com.societix.audit.api.AuditEntry;
import com.societix.authorization.api.AuthorizationException;
import com.societix.common.api.ApiFieldError;
import com.societix.common.api.ConflictException;
import com.societix.common.api.NotFoundException;
import com.societix.common.api.ValidationException;
import com.societix.facilitybooking.api.ApprovalPolicy;
import com.societix.facilitybooking.api.BookingFilter;
import com.societix.facilitybooking.api.BookingInput;
import com.societix.facilitybooking.api.BookingStatus;
import com.societix.facilitybooking.api.BookingView;
import com.societix.facilitybooking.api.TakenInterval;
import com.societix.identity.api.MembershipRole;
import com.societix.notification.api.NotificationPayload;

@DisplayName("BookingServiceImpl (task 29.2; Req 12.2-12.11)")
class BookingServiceImplTest {

    private static String codeOf(ValidationException e, String field) {
        return e.getFieldErrors().stream().filter(err -> err.field().equals(field))
                .map(ApiFieldError::code).findFirst().orElse(null);
    }

    private static ValidationException invalid(Runnable call) {
        try {
            call.run();
        } catch (ValidationException e) {
            return e;
        }
        throw new AssertionError("expected a ValidationException");
    }

    /** A resident (Owner) of a fresh flat acting in society A. */
    private static UUID resident(BookingFixture fx) {
        UUID user = UUID.randomUUID();
        fx.actingAs(MembershipRole.OWNER, user);
        return fx.flatOccupiedBy(user);
    }

    @Nested
    @DisplayName("request")
    class Request {

        @Test
        @DisplayName("auto policy confirms immediately; audited under the society (Req 12.2)")
        void autoConfirms() {
            BookingFixture fx = new BookingFixture(MembershipRole.OWNER);
            Facility f = fx.facility(ApprovalPolicy.AUTO);
            UUID flat = resident(fx);

            BookingView v = fx.service.request(input(f, flat, at(1, "10:00"), at(1, "12:00")));

            assertThat(v.status()).isEqualTo(BookingStatus.CONFIRMED);
            assertThat(v.facilityName()).isEqualTo(f.getName());
            assertThat(v.requestedByUserId()).isEqualTo(fx.actorId());
            assertThat(fx.store.get(v.id()).getSocietyId()).isEqualTo(SOCIETY_A);
            ArgumentCaptor<AuditEntry> entry = ArgumentCaptor.forClass(AuditEntry.class);
            verify(fx.audit).record(entry.capture());
            assertThat(entry.getValue().action()).isEqualTo(BookingServiceImpl.REQUESTED);
            assertThat(entry.getValue().afterSummary()).contains("\"status\":\"CONFIRMED\"");
        }

        @Test
        @DisplayName("staff-approval policy creates a pending booking (Req 12.3)")
        void staffApprovalPending() {
            BookingFixture fx = new BookingFixture(MembershipRole.OWNER);
            Facility f = fx.facility(ApprovalPolicy.STAFF_APPROVAL);
            UUID flat = resident(fx);

            BookingView v = fx.service.request(input(f, flat, at(1, "10:00"), at(1, "12:00")));

            assertThat(v.status()).isEqualTo(BookingStatus.PENDING);
        }

        @Test
        @DisplayName("window violations are field errors and create nothing (Req 12.6)")
        void windowViolations() {
            BookingFixture fx = new BookingFixture(MembershipRole.OWNER);
            Facility f = fx.facility(ApprovalPolicy.AUTO);
            UUID flat = resident(fx);

            assertThat(codeOf(invalid(() -> fx.service.request(input(f, flat, at(1, "12:00"), at(1, "10:00")))),
                    "endAt")).isEqualTo("not-after-start");
            assertThat(codeOf(invalid(() -> fx.service.request(input(f, flat, at(1, "12:00"), at(1, "12:00")))),
                    "endAt")).isEqualTo("not-after-start");
            assertThat(codeOf(invalid(() -> fx.service.request(input(f, flat, null, at(1, "12:00")))),
                    "startAt")).isEqualTo("required");
            // today 15:30 IST: 10:00 today is in the past
            assertThat(codeOf(invalid(() -> fx.service.request(input(f, flat, at(0, "10:00"), at(0, "11:00")))),
                    "startAt")).isEqualTo("in-past");
            assertThat(codeOf(invalid(() -> fx.service.request(input(f, flat, at(31, "10:00"), at(31, "11:00")))),
                    "startAt")).isEqualTo("too-far-ahead");
            assertThat(codeOf(invalid(() -> fx.service.request(input(f, flat, at(1, "05:00"), at(1, "06:00")))),
                    "startAt")).isEqualTo("outside-hours");
            assertThat(codeOf(invalid(() -> fx.service.request(input(f, flat, at(1, "10:15"), at(1, "11:15")))),
                    "startAt")).isEqualTo("misaligned");
            assertThat(codeOf(invalid(() -> fx.service.request(input(f, flat, at(1, "10:00"), at(1, "15:00")))),
                    "endAt")).isEqualTo("too-long");
            assertThat(fx.store).isEmpty();
            verify(fx.audit, never()).record(any());
        }

        @Test
        @DisplayName("attendees must be 1..capacity; null means one (Req 12.6)")
        void capacity() {
            BookingFixture fx = new BookingFixture(MembershipRole.OWNER);
            Facility f = fx.facility(SOCIETY_A, ApprovalPolicy.AUTO, 5);
            UUID flat = resident(fx);

            assertThat(codeOf(invalid(() -> fx.service.request(
                    new BookingInput(f.getId(), flat, at(1, "10:00"), at(1, "11:00"), 6))), "attendees"))
                    .isEqualTo("exceeds-capacity");
            assertThat(codeOf(invalid(() -> fx.service.request(
                    new BookingInput(f.getId(), flat, at(1, "10:00"), at(1, "11:00"), 0))), "attendees"))
                    .isEqualTo("range");
            assertThat(fx.store).isEmpty();

            assertThat(fx.service.request(new BookingInput(f.getId(), flat, at(1, "10:00"), at(1, "11:00"), 5))
                    .attendees()).isEqualTo(5);
            assertThat(fx.service.request(new BookingInput(f.getId(), flat, at(1, "11:00"), at(1, "12:00"), null))
                    .attendees()).isEqualTo(1);
        }

        @Test
        @DisplayName("a resident may book only for a flat they are actively associated with")
        void residentFlatAssociation() {
            BookingFixture fx = new BookingFixture(MembershipRole.OWNER);
            Facility f = fx.facility(ApprovalPolicy.AUTO);
            resident(fx);
            UUID otherFlat = fx.flatIn(SOCIETY_A);
            UUID foreignFlat = fx.flatIn(SOCIETY_B);

            assertThat(codeOf(invalid(() -> fx.service.request(input(f, otherFlat, at(1, "10:00"), at(1, "11:00")))),
                    "flatId")).isEqualTo("not-associated");
            assertThat(codeOf(invalid(() -> fx.service.request(input(f, foreignFlat, at(1, "10:00"), at(1, "11:00")))),
                    "flatId")).isEqualTo("not-associated");
            assertThat(fx.store).isEmpty();

            // A manager may book for any flat of the society, but not another society's flat.
            fx.actingAs(MembershipRole.FACILITY_MANAGER, UUID.randomUUID());
            assertThat(fx.service.request(input(f, otherFlat, at(1, "10:00"), at(1, "11:00"))).flatId())
                    .isEqualTo(otherFlat);
            assertThat(codeOf(invalid(() -> fx.service.request(input(f, foreignFlat, at(1, "12:00"), at(1, "13:00")))),
                    "flatId")).isEqualTo("not-associated");
        }

        @Test
        @DisplayName("missing, inactive, and other-society facilities are not-found")
        void facilityNotFound() {
            BookingFixture fx = new BookingFixture(MembershipRole.OWNER);
            Facility inactive = fx.facility(ApprovalPolicy.AUTO);
            inactive.reconfigure(inactive.getName(), ApprovalPolicy.AUTO, 20, inactive.getBookableWindow(), false);
            Facility foreign = fx.facility(SOCIETY_B, ApprovalPolicy.AUTO, 20);
            UUID flat = resident(fx);

            assertThatThrownBy(() -> fx.service.request(input(inactive, flat, at(1, "10:00"), at(1, "11:00"))))
                    .isInstanceOf(NotFoundException.class);
            assertThatThrownBy(() -> fx.service.request(input(foreign, flat, at(1, "10:00"), at(1, "11:00"))))
                    .isInstanceOf(NotFoundException.class);
            assertThatThrownBy(() -> fx.service.request(
                    new BookingInput(UUID.randomUUID(), flat, at(1, "10:00"), at(1, "11:00"), 1)))
                    .isInstanceOf(NotFoundException.class);
            assertThat(fx.store).isEmpty();
        }

        @ParameterizedTest(name = "{0}")
        @EnumSource(value = MembershipRole.class, names = {"FAMILY_MEMBER", "ACCOUNTANT", "SECURITY_GUARD",
                "AUDITOR", "MAINTENANCE_STAFF"})
        @DisplayName("roles without BOOKING_MANAGE cannot request (Req 3.3)")
        void denied(MembershipRole role) {
            BookingFixture fx = new BookingFixture(role);
            Facility f = fx.facility(ApprovalPolicy.AUTO);
            UUID flat = fx.flatOccupiedBy(fx.actorId());

            assertThatThrownBy(() -> fx.service.request(input(f, flat, at(1, "10:00"), at(1, "11:00"))))
                    .isInstanceOf(AuthorizationException.class);
            assertThat(fx.store).isEmpty();
        }
    }

    @Nested
    @DisplayName("conflicts")
    class Conflicts {

        @Test
        @DisplayName("an overlap with a confirmed or pending booking is a 409; adjacent windows are allowed (Req 12.7)")
        void overlapAndAdjacency() {
            BookingFixture fx = new BookingFixture(MembershipRole.OWNER);
            Facility auto = fx.facility(ApprovalPolicy.AUTO);
            Facility staff = fx.facility(ApprovalPolicy.STAFF_APPROVAL);
            UUID flat = resident(fx);
            fx.service.request(input(auto, flat, at(1, "10:00"), at(1, "12:00")));
            fx.service.request(input(staff, flat, at(1, "10:00"), at(1, "12:00")));

            for (Facility f : List.of(auto, staff)) {
                assertThatThrownBy(() -> fx.service.request(input(f, flat, at(1, "11:00"), at(1, "13:00"))))
                        .isInstanceOf(ConflictException.class);
                assertThatThrownBy(() -> fx.service.request(input(f, flat, at(1, "09:00"), at(1, "13:00"))))
                        .isInstanceOf(ConflictException.class);
                // [) semantics: touching windows do not overlap
                fx.service.request(input(f, flat, at(1, "12:00"), at(1, "13:00")));
                fx.service.request(input(f, flat, at(1, "09:00"), at(1, "10:00")));
            }
            assertThat(fx.store).hasSize(6);
        }

        @Test
        @DisplayName("the same window on another facility is not a conflict")
        void otherFacility() {
            BookingFixture fx = new BookingFixture(MembershipRole.OWNER);
            Facility a = fx.facility(ApprovalPolicy.AUTO);
            Facility b = fx.facility(ApprovalPolicy.AUTO);
            UUID flat = resident(fx);
            fx.service.request(input(a, flat, at(1, "10:00"), at(1, "12:00")));

            assertThat(fx.service.request(input(b, flat, at(1, "10:00"), at(1, "12:00"))).status())
                    .isEqualTo(BookingStatus.CONFIRMED);
        }

        @Test
        @DisplayName("an exclusion-constraint violation (SQLSTATE 23P01) of a racing request maps to 409 (Req 12.8)")
        void constraintViolationMapsToConflict() {
            BookingFixture fx = new BookingFixture(MembershipRole.OWNER);
            Facility f = fx.facility(ApprovalPolicy.AUTO);
            UUID flat = resident(fx);
            fx.service.request(input(f, flat, at(1, "10:00"), at(1, "12:00")));
            fx.precheckBlind = true; // the racing request's pre-check ran before the winner committed

            assertThatThrownBy(() -> fx.service.request(input(f, flat, at(1, "11:00"), at(1, "12:00"))))
                    .isInstanceOf(ConflictException.class)
                    .hasMessage(BookingServiceImpl.OVERLAP);
            assertThat(fx.store).hasSize(1);
            verify(fx.audit, times(1)).record(any());
        }
    }

    @Nested
    @DisplayName("approve / reject")
    class Decide {

        @Test
        @DisplayName("a manager approves a pending booking; the requester is notified (Req 12.4)")
        void approve() {
            BookingFixture fx = new BookingFixture(MembershipRole.OWNER);
            Facility f = fx.facility(ApprovalPolicy.STAFF_APPROVAL);
            UUID flat = resident(fx);
            UUID requester = fx.actorId();
            UUID id = fx.service.request(input(f, flat, at(1, "10:00"), at(1, "12:00"))).id();
            UUID manager = UUID.randomUUID();
            fx.actingAs(MembershipRole.FACILITY_MANAGER, manager);

            BookingView v = fx.service.approve(id);

            assertThat(v.status()).isEqualTo(BookingStatus.CONFIRMED);
            assertThat(v.decidedByUserId()).isEqualTo(manager);
            ArgumentCaptor<NotificationPayload> payload = ArgumentCaptor.forClass(NotificationPayload.class);
            verify(fx.notifications).createInApp(eq(requester), eq(SOCIETY_A), payload.capture());
            assertThat(payload.getValue().type()).isEqualTo("BOOKING_APPROVED");
            assertThat(payload.getValue().data()).containsEntry("bookingId", id.toString());
        }

        @Test
        @DisplayName("rejecting releases the window for new bookings; the requester is notified (Req 12.5)")
        void rejectReleases() {
            BookingFixture fx = new BookingFixture(MembershipRole.OWNER);
            Facility f = fx.facility(ApprovalPolicy.STAFF_APPROVAL);
            UUID flat = resident(fx);
            UUID requester = fx.actorId();
            UUID id = fx.service.request(input(f, flat, at(1, "10:00"), at(1, "12:00"))).id();
            assertThatThrownBy(() -> fx.service.request(input(f, flat, at(1, "10:00"), at(1, "12:00"))))
                    .isInstanceOf(ConflictException.class);
            fx.actingAs(MembershipRole.SOCIETY_ADMIN, UUID.randomUUID());

            assertThat(fx.service.reject(id).status()).isEqualTo(BookingStatus.REJECTED);
            verify(fx.notifications).createInApp(eq(requester), eq(SOCIETY_A), any(NotificationPayload.class));

            assertThat(fx.service.request(input(f, flat, at(1, "10:00"), at(1, "12:00"))).status())
                    .isEqualTo(BookingStatus.PENDING);
        }

        @Test
        @DisplayName("only pending bookings can be approved or rejected; otherwise 409 and unchanged")
        void onlyPending() {
            BookingFixture fx = new BookingFixture(MembershipRole.FACILITY_MANAGER);
            Facility auto = fx.facility(ApprovalPolicy.AUTO);
            Facility staff = fx.facility(ApprovalPolicy.STAFF_APPROVAL);
            UUID flat = fx.flatIn(SOCIETY_A);
            UUID confirmed = fx.service.request(input(auto, flat, at(1, "10:00"), at(1, "12:00"))).id();
            UUID rejected = fx.service.request(input(staff, flat, at(1, "10:00"), at(1, "12:00"))).id();
            fx.service.reject(rejected);

            assertThatThrownBy(() -> fx.service.approve(confirmed)).isInstanceOf(ConflictException.class);
            assertThatThrownBy(() -> fx.service.reject(confirmed)).isInstanceOf(ConflictException.class);
            assertThatThrownBy(() -> fx.service.approve(rejected)).isInstanceOf(ConflictException.class);
            assertThat(fx.store.get(confirmed).getStatus()).isEqualTo(BookingStatus.CONFIRMED);
            assertThat(fx.store.get(rejected).getStatus()).isEqualTo(BookingStatus.REJECTED);
        }

        @Test
        @DisplayName("a pending booking that has started can no longer be approved")
        void approveAfterStart() {
            BookingFixture fx = new BookingFixture(MembershipRole.FACILITY_MANAGER);
            Facility f = fx.facility(ApprovalPolicy.STAFF_APPROVAL);
            UUID id = fx.service.request(input(f, fx.flatIn(SOCIETY_A), at(1, "10:00"), at(1, "12:00"))).id();
            fx.clock.set(at(1, "10:00"));

            assertThatThrownBy(() -> fx.service.approve(id)).isInstanceOf(ConflictException.class);
            assertThat(fx.store.get(id).getStatus()).isEqualTo(BookingStatus.PENDING);
        }

        @ParameterizedTest(name = "{0}")
        @EnumSource(value = MembershipRole.class, names = {"OWNER", "TENANT_RESIDENT", "FAMILY_MEMBER", "AUDITOR"})
        @DisplayName("non-managers cannot approve, reject, or record a no-show")
        void deniedForResidents(MembershipRole role) {
            BookingFixture fx = new BookingFixture(MembershipRole.FACILITY_MANAGER);
            Facility f = fx.facility(ApprovalPolicy.STAFF_APPROVAL);
            UUID id = fx.service.request(input(f, fx.flatIn(SOCIETY_A), at(1, "10:00"), at(1, "12:00"))).id();
            fx.actingAs(role, UUID.randomUUID());

            assertThatThrownBy(() -> fx.service.approve(id)).isInstanceOf(AuthorizationException.class);
            assertThatThrownBy(() -> fx.service.reject(id)).isInstanceOf(AuthorizationException.class);
            assertThatThrownBy(() -> fx.service.markNoShow(id)).isInstanceOf(AuthorizationException.class);
            assertThat(fx.store.get(id).getStatus()).isEqualTo(BookingStatus.PENDING);
        }

        @Test
        @DisplayName("a stale concurrent update is a 409 and is not audited")
        void staleVersion() {
            BookingFixture fx = new BookingFixture(MembershipRole.FACILITY_MANAGER);
            Facility f = fx.facility(ApprovalPolicy.STAFF_APPROVAL);
            UUID id = fx.service.request(input(f, fx.flatIn(SOCIETY_A), at(1, "10:00"), at(1, "12:00"))).id();
            fx.nextSaveStale = true;

            assertThatThrownBy(() -> fx.service.approve(id))
                    .isInstanceOf(ConflictException.class).hasMessage(BookingServiceImpl.STALE);
            verify(fx.audit, times(1)).record(any());
            verify(fx.notifications, never()).createInApp(any(), any(), any());
        }
    }

    @Nested
    @DisplayName("cancel")
    class Cancel {

        @Test
        @DisplayName("the requester cancels before the start; the window is released (Req 12.9)")
        void cancelReleases() {
            BookingFixture fx = new BookingFixture(MembershipRole.OWNER);
            Facility f = fx.facility(ApprovalPolicy.AUTO);
            UUID flat = resident(fx);
            UUID id = fx.service.request(input(f, flat, at(1, "10:00"), at(1, "12:00"))).id();

            BookingView v = fx.service.cancel(id);

            assertThat(v.status()).isEqualTo(BookingStatus.CANCELLED);
            assertThat(v.cancelledByUserId()).isEqualTo(fx.actorId());
            assertThat(fx.service.request(input(f, flat, at(1, "10:00"), at(1, "12:00"))).status())
                    .isEqualTo(BookingStatus.CONFIRMED);
            ArgumentCaptor<AuditEntry> entries = ArgumentCaptor.forClass(AuditEntry.class);
            verify(fx.audit, times(3)).record(entries.capture());
            assertThat(entries.getAllValues().get(1).action()).isEqualTo(BookingServiceImpl.CANCELLED);
        }

        @Test
        @DisplayName("a pending booking can be cancelled too")
        void cancelPending() {
            BookingFixture fx = new BookingFixture(MembershipRole.OWNER);
            Facility f = fx.facility(ApprovalPolicy.STAFF_APPROVAL);
            UUID id = fx.service.request(input(f, resident(fx), at(1, "10:00"), at(1, "12:00"))).id();

            assertThat(fx.service.cancel(id).status()).isEqualTo(BookingStatus.CANCELLED);
        }

        @Test
        @DisplayName("cancelling at or after the start, or from a final state, is rejected and changes nothing (Req 12.10)")
        void cancelRejected() {
            BookingFixture fx = new BookingFixture(MembershipRole.OWNER);
            Facility f = fx.facility(ApprovalPolicy.AUTO);
            UUID flat = resident(fx);
            UUID started = fx.service.request(input(f, flat, at(1, "10:00"), at(1, "12:00"))).id();
            UUID cancelled = fx.service.request(input(f, flat, at(2, "10:00"), at(2, "12:00"))).id();
            fx.service.cancel(cancelled);
            fx.clock.set(at(1, "10:00"));

            assertThatThrownBy(() -> fx.service.cancel(started)).isInstanceOf(ConflictException.class);
            assertThatThrownBy(() -> fx.service.cancel(cancelled)).isInstanceOf(ConflictException.class);
            assertThat(fx.store.get(started).getStatus()).isEqualTo(BookingStatus.CONFIRMED);
            assertThat(fx.store.get(cancelled).getStatus()).isEqualTo(BookingStatus.CANCELLED);
            verify(fx.audit, times(3)).record(any());
        }

        @Test
        @DisplayName("a co-resident or a manager may cancel; another flat's resident gets not-found")
        void whoMayCancel() {
            BookingFixture fx = new BookingFixture(MembershipRole.OWNER);
            Facility f = fx.facility(ApprovalPolicy.AUTO);
            UUID flat = resident(fx);
            UUID a = fx.service.request(input(f, flat, at(1, "10:00"), at(1, "11:00"))).id();
            UUID b = fx.service.request(input(f, flat, at(1, "11:00"), at(1, "12:00"))).id();

            resident(fx); // a resident of another flat
            assertThatThrownBy(() -> fx.service.cancel(a)).isInstanceOf(NotFoundException.class);

            UUID coResident = UUID.randomUUID();
            fx.occupants.get(flat).add(coResident);
            fx.actingAs(MembershipRole.TENANT_RESIDENT, coResident);
            assertThat(fx.service.cancel(a).status()).isEqualTo(BookingStatus.CANCELLED);

            fx.actingAs(MembershipRole.SOCIETY_ADMIN, UUID.randomUUID());
            assertThat(fx.service.cancel(b).status()).isEqualTo(BookingStatus.CANCELLED);
        }
    }

    @Nested
    @DisplayName("no-show")
    class NoShow {

        @Test
        @DisplayName("a confirmed booking whose end has passed becomes a retained no-show (Req 12.11)")
        void noShow() {
            BookingFixture fx = new BookingFixture(MembershipRole.FACILITY_MANAGER);
            Facility f = fx.facility(ApprovalPolicy.AUTO);
            UUID id = fx.service.request(input(f, fx.flatIn(SOCIETY_A), at(1, "10:00"), at(1, "12:00"))).id();

            assertThatThrownBy(() -> fx.service.markNoShow(id)).isInstanceOf(ConflictException.class);
            fx.clock.set(at(1, "11:00"));
            assertThatThrownBy(() -> fx.service.markNoShow(id)).isInstanceOf(ConflictException.class);
            fx.clock.set(at(1, "12:00"));

            BookingView v = fx.service.markNoShow(id);

            assertThat(v.status()).isEqualTo(BookingStatus.NO_SHOW);
            assertThat(v.noShowRecordedByUserId()).isEqualTo(fx.actorId());
            assertThat(fx.store).containsKey(id);
            assertThat(fx.service.get(id).status()).isEqualTo(BookingStatus.NO_SHOW);
        }

        @Test
        @DisplayName("pending, cancelled, and already no-show bookings cannot be marked")
        void onlyConfirmed() {
            BookingFixture fx = new BookingFixture(MembershipRole.FACILITY_MANAGER);
            Facility staff = fx.facility(ApprovalPolicy.STAFF_APPROVAL);
            Facility auto = fx.facility(ApprovalPolicy.AUTO);
            UUID flat = fx.flatIn(SOCIETY_A);
            UUID pending = fx.service.request(input(staff, flat, at(1, "10:00"), at(1, "12:00"))).id();
            UUID cancelled = fx.service.request(input(auto, flat, at(1, "10:00"), at(1, "12:00"))).id();
            fx.service.cancel(cancelled);
            UUID marked = fx.service.request(input(auto, flat, at(1, "12:00"), at(1, "13:00"))).id();
            fx.clock.advance(Duration.ofDays(2));
            fx.service.markNoShow(marked);

            for (UUID id : List.of(pending, cancelled, marked)) {
                assertThatThrownBy(() -> fx.service.markNoShow(id)).isInstanceOf(ConflictException.class);
            }
        }
    }

    @Nested
    @DisplayName("reads and tenant isolation")
    class Reads {

        @Test
        @DisplayName("managers see the whole society; residents see only their own flats' bookings")
        void visibility() {
            BookingFixture fx = new BookingFixture(MembershipRole.OWNER);
            Facility f = fx.facility(ApprovalPolicy.AUTO);
            UUID flatA = resident(fx);
            UUID mine = fx.service.request(input(f, flatA, at(1, "10:00"), at(1, "11:00"))).id();
            UUID flatB = resident(fx);
            UUID theirs = fx.service.request(input(f, flatB, at(1, "11:00"), at(1, "12:00"))).id();

            assertThat(fx.service.list(BookingFilter.none(), 0, 20).content())
                    .extracting(BookingView::id).containsExactly(theirs);
            assertThatThrownBy(() -> fx.service.get(mine)).isInstanceOf(NotFoundException.class);
            assertThat(fx.service.list(new BookingFilter(null, flatA, null, null, null), 0, 20).content()).isEmpty();

            fx.actingAs(MembershipRole.FACILITY_MANAGER, UUID.randomUUID());
            assertThat(fx.service.list(BookingFilter.none(), 0, 20).content())
                    .extracting(BookingView::id).containsExactly(mine, theirs);
            assertThat(fx.service.list(new BookingFilter(null, null, BookingStatus.PENDING, null, null), 0, 20)
                    .content()).isEmpty();
            assertThat(fx.service.list(new BookingFilter(f.getId(), flatA, null, null, null), 0, 20).content())
                    .extracting(BookingView::id).containsExactly(mine);
            assertThat(fx.service.list(new BookingFilter(null, null, null, at(1, "11:00"), at(1, "12:00")), 0, 20)
                    .content()).extracting(BookingView::id).containsExactly(theirs);

            fx.actingAs(MembershipRole.AUDITOR, UUID.randomUUID());
            assertThat(fx.service.list(BookingFilter.none(), 0, 20).content()).isEmpty();
        }

        @Test
        @DisplayName("another society's bookings and facilities are not-found and never listed (Req 1.7)")
        void tenantIsolation() {
            BookingFixture fx = new BookingFixture(MembershipRole.SOCIETY_ADMIN);
            Facility f = fx.facility(ApprovalPolicy.STAFF_APPROVAL);
            UUID id = fx.service.request(input(f, fx.flatIn(SOCIETY_A), at(1, "10:00"), at(1, "12:00"))).id();
            fx.actingAs(MembershipRole.SOCIETY_ADMIN, UUID.randomUUID(), SOCIETY_B);

            assertThatThrownBy(() -> fx.service.get(id)).isInstanceOf(NotFoundException.class);
            assertThatThrownBy(() -> fx.service.approve(id)).isInstanceOf(NotFoundException.class);
            assertThatThrownBy(() -> fx.service.reject(id)).isInstanceOf(NotFoundException.class);
            assertThatThrownBy(() -> fx.service.cancel(id)).isInstanceOf(NotFoundException.class);
            assertThatThrownBy(() -> fx.service.markNoShow(id)).isInstanceOf(NotFoundException.class);
            assertThatThrownBy(() -> fx.service.availability(f.getId(), at(1, "00:00").toLocalDate()))
                    .isInstanceOf(NotFoundException.class);
            assertThat(fx.service.list(BookingFilter.none(), 0, 20).content()).isEmpty();
            assertThat(fx.store.get(id).getStatus()).isEqualTo(BookingStatus.PENDING);
        }

        @Test
        @DisplayName("availability lists held windows of the IST day without revealing who booked")
        void availability() {
            BookingFixture fx = new BookingFixture(MembershipRole.OWNER);
            Facility f = fx.facility(ApprovalPolicy.AUTO);
            UUID flat = resident(fx);
            fx.service.request(input(f, flat, at(1, "14:00"), at(1, "15:00")));
            fx.service.request(input(f, flat, at(1, "10:00"), at(1, "11:00")));
            UUID gone = fx.service.request(input(f, flat, at(1, "12:00"), at(1, "13:00"))).id();
            fx.service.cancel(gone);
            fx.service.request(input(f, flat, at(2, "10:00"), at(2, "11:00")));
            fx.actingAs(MembershipRole.FAMILY_MEMBER, UUID.randomUUID());

            List<TakenInterval> taken = fx.service.availability(f.getId(), at(1, "00:00").toLocalDate());

            assertThat(taken).extracting(TakenInterval::startAt)
                    .containsExactly(at(1, "10:00").withOffsetSameInstant(java.time.ZoneOffset.UTC),
                            at(1, "14:00").withOffsetSameInstant(java.time.ZoneOffset.UTC));
            assertThat(taken).noneMatch(TakenInterval::pending);
        }
    }

    @Test
    @DisplayName("exclusion detection recognises SQLSTATE 23P01 anywhere in the cause chain only")
    void exclusionDetection() {
        Exception wrapped = new RuntimeException(new RuntimeException(new java.sql.SQLException("x", "23P01")));
        assertThat(BookingServiceImpl.isExclusionViolation(wrapped)).isTrue();
        assertThat(BookingServiceImpl.isExclusionViolation(new RuntimeException(new java.sql.SQLException("x", "23505"))))
                .isFalse();
    }
}
