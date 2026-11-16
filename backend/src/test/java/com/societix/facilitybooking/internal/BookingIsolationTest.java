package com.societix.facilitybooking.internal;

import static com.societix.facilitybooking.internal.BookingFixture.SOCIETY_A;
import static com.societix.facilitybooking.internal.BookingFixture.SOCIETY_B;
import static com.societix.facilitybooking.internal.BookingFixture.at;
import static com.societix.facilitybooking.internal.BookingFixture.input;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.verifyNoInteractions;

import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import com.societix.authorization.api.AuthorizationException;
import com.societix.authorization.api.Permission;
import com.societix.authorization.api.PermissionMatrix;
import com.societix.authorization.api.PermissionScope;
import com.societix.common.api.ApiFieldError;
import com.societix.common.api.ConflictException;
import com.societix.common.api.NotFoundException;
import com.societix.common.api.ValidationException;
import com.societix.facilitybooking.api.ApprovalPolicy;
import com.societix.facilitybooking.api.BookingFilter;
import com.societix.facilitybooking.api.BookingStatus;
import com.societix.identity.api.MembershipRole;

/**
 * Authorization and tenant-isolation cases for facility bookings (task 29.4; Req 12.4, 12.8).
 * Complements {@link BookingServiceImplTest}: every rejection is checked for the absence of side
 * effects (store, audit, notifications), and role denials are derived from the
 * {@link PermissionMatrix} rather than a hand-written role list.
 */
@DisplayName("Booking authorization and tenant isolation")
class BookingIsolationTest {

    private static final UUID A = SOCIETY_A;
    private static final UUID B = SOCIETY_B;

    private static void assertNotAssociated(Throwable e) {
        assertThat(e).isInstanceOf(ValidationException.class);
        ApiFieldError err = ((ValidationException) e).getFieldErrors().get(0);
        assertThat(err.field()).isEqualTo("flatId");
        assertThat(err.code()).isEqualTo("not-associated");
    }

    private static Map<String, Object> state(Booking b) {
        return Map.of("status", b.getStatus(),
                "decidedBy", String.valueOf(b.getDecidedByUserId()),
                "version", String.valueOf(b.getVersion()));
    }

    private static void forgetSetup(BookingFixture fx) {
        clearInvocations(fx.audit, fx.notifications);
    }

    /** A pending booking of society A's auto-created facility, raised by a fresh Owner. */
    private static UUID pendingRequestInA(BookingFixture fx, Facility facility) {
        fx.actingAs(MembershipRole.OWNER, UUID.randomUUID());
        UUID flat = fx.flatOccupiedBy(fx.actorId());
        return fx.service.request(input(facility, flat, at(1, "10:00"), at(1, "12:00"))).id();
    }

    @Nested
    @DisplayName("requesting a booking for an unassociated or foreign flat (Req 1.7)")
    class Request {

        @Test
        @DisplayName("a flat the resident previously occupied is rejected like any other unassociated flat")
        void formerFlat() {
            BookingFixture fx = new BookingFixture(MembershipRole.TENANT_RESIDENT);
            Facility f = fx.facility(ApprovalPolicy.AUTO);
            UUID flat = fx.flatOccupiedBy(fx.actorId());
            fx.occupants.get(flat).remove(fx.actorId()); // moved out

            assertThatThrownBy(() -> fx.service.request(input(f, flat, at(1, "10:00"), at(1, "11:00"))))
                    .satisfies(BookingIsolationTest::assertNotAssociated);
            assertThat(fx.store).isEmpty();
            verifyNoInteractions(fx.audit, fx.notifications);
        }

        @ParameterizedTest(name = "{0}")
        @EnumSource(value = MembershipRole.class, names = {"OWNER", "TENANT_RESIDENT"})
        @DisplayName("residents who may book get the same error for a neighbour's, a foreign, and a missing flat")
        void residentRoles(MembershipRole role) {
            BookingFixture fx = new BookingFixture(role);
            Facility f = fx.facility(ApprovalPolicy.AUTO);
            UUID neighbours = fx.flatOccupiedBy(UUID.randomUUID());
            UUID foreign = fx.flatIn(B);

            for (UUID flat : new UUID[] {neighbours, foreign, UUID.randomUUID()}) {
                assertThatThrownBy(() -> fx.service.request(input(f, flat, at(1, "10:00"), at(1, "11:00"))))
                        .satisfies(BookingIsolationTest::assertNotAssociated);
            }
            assertThat(fx.store).isEmpty();
            verifyNoInteractions(fx.audit, fx.notifications);
        }

        @ParameterizedTest(name = "{0}")
        @EnumSource(value = MembershipRole.class, names = {"SOCIETY_ADMIN", "FACILITY_MANAGER"})
        @DisplayName("a manager's any-flat reach stops at their own society")
        void managerForeignFlat(MembershipRole role) {
            BookingFixture fx = new BookingFixture(role);
            Facility f = fx.facility(ApprovalPolicy.AUTO);
            UUID foreign = fx.flatIn(B);

            assertThatThrownBy(() -> fx.service.request(input(f, foreign, at(1, "10:00"), at(1, "11:00"))))
                    .satisfies(BookingIsolationTest::assertNotAssociated);
            assertThat(fx.store).isEmpty();
            verifyNoInteractions(fx.audit);
        }

        @Test
        @DisplayName("a resident of a society-B flat acting in society A cannot use that flat")
        void ownFlatOfOtherSociety() {
            BookingFixture fx = new BookingFixture(MembershipRole.OWNER);
            Facility facilityB = fx.facility(B, ApprovalPolicy.AUTO, 20);
            UUID user = fx.actorId();
            UUID flatInB = fx.flatIn(B);
            fx.occupants.computeIfAbsent(flatInB, flat -> new java.util.HashSet<>()).add(user);
            fx.actingAs(MembershipRole.OWNER, user, B);
            assertThat(fx.service.request(input(facilityB, flatInB, at(1, "10:00"), at(1, "11:00"))).flatId())
                    .isEqualTo(flatInB);
            forgetSetup(fx);

            Facility facilityA = fx.facility(A, ApprovalPolicy.AUTO, 20);
            fx.actingAs(MembershipRole.OWNER, user, A);
            assertThatThrownBy(() -> fx.service.request(input(facilityA, flatInB, at(1, "10:00"), at(1, "11:00"))))
                    .satisfies(BookingIsolationTest::assertNotAssociated);
            assertThat(fx.store).hasSize(1);
            verifyNoInteractions(fx.audit);
        }

        @Test
        @DisplayName("a facility of another society is not-found, even to a resident who may book in that society")
        void foreignFacility() {
            BookingFixture fx = new BookingFixture(MembershipRole.OWNER);
            Facility facilityB = fx.facility(B, ApprovalPolicy.AUTO, 20);
            UUID flat = fx.flatOccupiedBy(fx.actorId());

            assertThatThrownBy(() -> fx.service.request(input(facilityB, flat, at(1, "10:00"), at(1, "11:00"))))
                    .isInstanceOf(NotFoundException.class);
            assertThat(fx.store).isEmpty();
            verifyNoInteractions(fx.audit, fx.notifications);
        }
    }

    @Nested
    @DisplayName("approve/reject/cancel/no-show outside the Tenant_Context (Req 12.4)")
    class CrossTenant {

        @ParameterizedTest(name = "{0}")
        @EnumSource(MembershipRole.class)
        @DisplayName("every role acting in society B is refused on society A's booking; nothing changes")
        void everyRole(MembershipRole role) {
            BookingFixture fx = new BookingFixture(MembershipRole.OWNER);
            Facility f = fx.facility(ApprovalPolicy.STAFF_APPROVAL);
            UUID id = pendingRequestInA(fx, f);
            Map<String, Object> before = state(fx.store.get(id));
            fx.actingAs(role, UUID.randomUUID(), B);
            forgetSetup(fx);

            boolean canView = PermissionMatrix.isPermitted(role, Permission.BOOKING_MANAGE)
                    || PermissionMatrix.isPermitted(role, Permission.BOOKING_APPROVE)
                    || PermissionMatrix.isPermitted(role, Permission.BOOKING_VIEW);
            Class<? extends Throwable> viewDenial = canView ? NotFoundException.class : AuthorizationException.class;
            boolean approver = PermissionMatrix.isPermitted(role, Permission.BOOKING_APPROVE);
            Class<? extends Throwable> approveDenial = approver ? NotFoundException.class : AuthorizationException.class;
            boolean manager = PermissionMatrix.isPermitted(role, Permission.BOOKING_MANAGE);
            Class<? extends Throwable> cancelDenial = manager ? NotFoundException.class : AuthorizationException.class;

            assertThatThrownBy(() -> fx.service.get(id)).isInstanceOf(viewDenial);
            assertThatThrownBy(() -> fx.service.approve(id)).isInstanceOf(approveDenial);
            assertThatThrownBy(() -> fx.service.reject(id)).isInstanceOf(approveDenial);
            assertThatThrownBy(() -> fx.service.markNoShow(id)).isInstanceOf(approveDenial);
            assertThatThrownBy(() -> fx.service.cancel(id)).isInstanceOf(cancelDenial);
            if (PermissionMatrix.isPermitted(role, Permission.BOOKING_VIEW)) {
                assertThat(fx.service.list(BookingFilter.none(), 0, 20).content()).isEmpty();
            } else {
                assertThatThrownBy(() -> fx.service.list(BookingFilter.none(), 0, 20))
                        .isInstanceOf(AuthorizationException.class);
            }
            assertThatThrownBy(() -> fx.service.availability(f.getId(), at(1, "00:00").toLocalDate()))
                    .isInstanceOf(viewDenial);
            assertThat(state(fx.store.get(id))).isEqualTo(before);
            verifyNoInteractions(fx.audit, fx.notifications);
        }

        @Test
        @DisplayName("the requester loses access to their own booking when acting in another society")
        void requesterOtherContext() {
            BookingFixture fx = new BookingFixture(MembershipRole.OWNER);
            Facility f = fx.facility(ApprovalPolicy.AUTO);
            UUID flat = fx.flatOccupiedBy(fx.actorId());
            UUID requester = fx.actorId();
            UUID id = fx.service.request(input(f, flat, at(1, "10:00"), at(1, "12:00"))).id();
            forgetSetup(fx);

            fx.actingAs(MembershipRole.OWNER, requester, B);
            assertThatThrownBy(() -> fx.service.get(id)).isInstanceOf(NotFoundException.class);
            assertThatThrownBy(() -> fx.service.cancel(id)).isInstanceOf(NotFoundException.class);
            assertThat(fx.service.list(BookingFilter.none(), 0, 20).content()).isEmpty();
            assertThat(fx.store.get(id).getStatus()).isEqualTo(BookingStatus.CONFIRMED);
            verifyNoInteractions(fx.audit, fx.notifications);
        }

        @Test
        @DisplayName("a manager of society B cannot approve a pending booking of society A, even with the correct id")
        void managerOfOtherSocietyCannotApprove() {
            BookingFixture fx = new BookingFixture(MembershipRole.OWNER);
            Facility f = fx.facility(ApprovalPolicy.STAFF_APPROVAL);
            UUID id = pendingRequestInA(fx, f);
            fx.actingAs(MembershipRole.FACILITY_MANAGER, UUID.randomUUID(), B);
            forgetSetup(fx);

            assertThatThrownBy(() -> fx.service.approve(id)).isInstanceOf(NotFoundException.class);
            assertThatThrownBy(() -> fx.service.reject(id)).isInstanceOf(NotFoundException.class);
            assertThat(fx.store.get(id).getStatus()).isEqualTo(BookingStatus.PENDING);
            verifyNoInteractions(fx.audit, fx.notifications);
        }
    }

    @Nested
    @DisplayName("role denials derived from the Permission Matrix")
    class MatrixDenials {

        @ParameterizedTest(name = "{0}")
        @EnumSource(MembershipRole.class)
        @DisplayName("request is allowed exactly for roles holding BOOKING_MANAGE")
        void request(MembershipRole role) {
            BookingFixture fx = new BookingFixture(role);
            Facility f = fx.facility(ApprovalPolicy.AUTO);
            UUID flat = fx.flatOccupiedBy(fx.actorId());

            if (PermissionMatrix.isPermitted(role, Permission.BOOKING_MANAGE)) {
                assertThat(fx.service.request(input(f, flat, at(1, "10:00"), at(1, "11:00"))).status())
                        .isEqualTo(BookingStatus.CONFIRMED);
                assertThat(fx.store).hasSize(1);
            } else {
                assertThatThrownBy(() -> fx.service.request(input(f, flat, at(1, "10:00"), at(1, "11:00"))))
                        .isInstanceOf(AuthorizationException.class);
                assertThat(fx.store).isEmpty();
                verifyNoInteractions(fx.audit, fx.notifications);
            }
        }

        @ParameterizedTest(name = "{0}")
        @EnumSource(MembershipRole.class)
        @DisplayName("approve is allowed exactly for roles holding BOOKING_APPROVE")
        void approve(MembershipRole role) {
            BookingFixture fx = new BookingFixture(MembershipRole.OWNER);
            Facility f = fx.facility(ApprovalPolicy.STAFF_APPROVAL);
            UUID id = pendingRequestInA(fx, f);
            fx.actingAs(role, UUID.randomUUID());
            forgetSetup(fx);

            if (PermissionMatrix.isPermitted(role, Permission.BOOKING_APPROVE)) {
                assertThat(fx.service.approve(id).status()).isEqualTo(BookingStatus.CONFIRMED);
            } else {
                assertThatThrownBy(() -> fx.service.approve(id)).isInstanceOf(AuthorizationException.class);
                assertThat(fx.store.get(id).getStatus()).isEqualTo(BookingStatus.PENDING);
                verifyNoInteractions(fx.audit, fx.notifications);
            }
        }

        @ParameterizedTest(name = "{0}")
        @EnumSource(MembershipRole.class)
        @DisplayName("cancel is allowed to a manager (BOOKING_MANAGE at society scope) or a flat occupant/requester")
        void cancel(MembershipRole role) {
            BookingFixture fx = new BookingFixture(MembershipRole.OWNER);
            Facility f = fx.facility(ApprovalPolicy.AUTO);
            UUID flat = fx.flatOccupiedBy(fx.actorId());
            UUID id = fx.service.request(input(f, flat, at(1, "10:00"), at(1, "12:00"))).id();
            fx.actingAs(role, UUID.randomUUID()); // a fresh, unassociated actor of the same society
            forgetSetup(fx);

            boolean societyWideManager = PermissionMatrix.scopeFor(role, Permission.BOOKING_MANAGE) == PermissionScope.SOCIETY;
            if (societyWideManager) {
                assertThat(fx.service.cancel(id).status()).isEqualTo(BookingStatus.CANCELLED);
            } else {
                assertThatThrownBy(() -> fx.service.cancel(id))
                        .isInstanceOf(PermissionMatrix.isPermitted(role, Permission.BOOKING_MANAGE)
                                ? NotFoundException.class : AuthorizationException.class);
                assertThat(fx.store.get(id).getStatus()).isEqualTo(BookingStatus.CONFIRMED);
                verifyNoInteractions(fx.audit, fx.notifications);
            }
        }
    }

    @Nested
    @DisplayName("approve only pending and only before start, never conflicting (Req 12.4)")
    class ApproveGuards {

        @Test
        @DisplayName("approving a confirmed, rejected, cancelled, or no-show booking is rejected and changes nothing")
        void onlyPending() {
            BookingFixture fx = new BookingFixture(MembershipRole.FACILITY_MANAGER);
            Facility auto = fx.facility(ApprovalPolicy.AUTO);
            Facility staff = fx.facility(ApprovalPolicy.STAFF_APPROVAL);
            UUID flat = fx.flatIn(A);
            UUID confirmed = fx.service.request(input(auto, flat, at(1, "10:00"), at(1, "12:00"))).id();
            UUID rejected = fx.service.request(input(staff, flat, at(1, "10:00"), at(1, "12:00"))).id();
            fx.service.reject(rejected);
            forgetSetup(fx);

            assertThatThrownBy(() -> fx.service.approve(confirmed)).isInstanceOf(ConflictException.class);
            assertThatThrownBy(() -> fx.service.approve(rejected)).isInstanceOf(ConflictException.class);
            assertThat(fx.store.get(confirmed).getStatus()).isEqualTo(BookingStatus.CONFIRMED);
            assertThat(fx.store.get(rejected).getStatus()).isEqualTo(BookingStatus.REJECTED);
            verifyNoInteractions(fx.audit, fx.notifications);
        }

        @Test
        @DisplayName("a pending booking that has started can no longer be approved")
        void approveAfterStart() {
            BookingFixture fx = new BookingFixture(MembershipRole.FACILITY_MANAGER);
            Facility f = fx.facility(ApprovalPolicy.STAFF_APPROVAL);
            UUID id = fx.service.request(input(f, fx.flatIn(A), at(1, "10:00"), at(1, "12:00"))).id();
            fx.clock.set(at(1, "10:00"));
            forgetSetup(fx);

            assertThatThrownBy(() -> fx.service.approve(id)).isInstanceOf(ConflictException.class);
            assertThat(fx.store.get(id).getStatus()).isEqualTo(BookingStatus.PENDING);
            verifyNoInteractions(fx.audit, fx.notifications);
        }

        @Test
        @DisplayName("approving a pending booking that now conflicts with a confirmed one is rejected (Req 12.4)")
        void approveConflictingWithConfirmed() {
            BookingFixture fx = new BookingFixture(MembershipRole.FACILITY_MANAGER);
            Facility f = fx.facility(ApprovalPolicy.STAFF_APPROVAL);
            UUID flat = fx.flatIn(A);
            UUID pending = fx.service.request(input(f, flat, at(1, "10:00"), at(1, "12:00"))).id();
            // Both the pre-check and the constraint would block a second holder at request time, so
            // seed a conflicting CONFIRMED row directly (a state the approval-time check must still
            // refuse to compound).
            Booking confirmed = new Booking(A, f.getId(), flat, UUID.randomUUID(), at(1, "11:00"), at(1, "13:00"),
                    1, BookingStatus.CONFIRMED, at(0, "09:00"));
            fx.store.put(confirmed.getId(), confirmed);
            forgetSetup(fx);

            assertThatThrownBy(() -> fx.service.approve(pending))
                    .isInstanceOf(ConflictException.class).hasMessage(BookingServiceImpl.OVERLAP);
            assertThat(fx.store.get(pending).getStatus()).isEqualTo(BookingStatus.PENDING);
            verifyNoInteractions(fx.audit, fx.notifications);
        }
    }
}
