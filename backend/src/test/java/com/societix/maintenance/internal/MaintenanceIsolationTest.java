package com.societix.maintenance.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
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
import com.societix.common.api.ConflictException;
import com.societix.common.api.NotFoundException;
import com.societix.common.api.ValidationException;
import com.societix.identity.api.MembershipRole;
import com.societix.maintenance.api.MaintenanceRequestView;
import com.societix.maintenance.api.MaintenanceStatus;

/**
 * Authorization and tenant-isolation cases for maintenance requests (task 20.2; Req 7.2, 7.4, 7.7).
 * Complements {@link MaintenanceRequestServiceImplTest}: every rejection is checked for the absence
 * of side effects (store, audit, notifications), and role denials are derived from the
 * {@link PermissionMatrix} rather than a hand-written role list.
 */
@DisplayName("Maintenance authorization and tenant isolation")
class MaintenanceIsolationTest {

    private static final UUID A = MaintenanceFixture.SOCIETY_A;
    private static final UUID B = MaintenanceFixture.SOCIETY_B;

    private static void assertNotAssociated(Throwable e) {
        assertThat(e).isInstanceOf(ValidationException.class);
        var err = ((ValidationException) e).getFieldErrors().get(0);
        assertThat(err.field()).isEqualTo("flatId");
        assertThat(err.code()).isEqualTo("not-associated");
    }

    /** A common-area request of society A raised by a fresh Owner; leaves the fixture acting as that Owner. */
    private static UUID openRequestInA(MaintenanceFixture fx) {
        fx.actingAs(MembershipRole.OWNER, UUID.randomUUID());
        return fx.service.submit(null, true, "Leak in the lobby").id();
    }

    private static Map<String, Object> state(MaintenanceRequest r) {
        return Map.of("status", r.getStatus(),
                "assignee", String.valueOf(r.getAssigneeUserId()),
                "version", String.valueOf(r.getVersion()));
    }

    private static void forgetSetup(MaintenanceFixture fx) {
        clearInvocations(fx.audit, fx.notifications);
    }

    @Nested
    @DisplayName("submission referencing an unassociated flat (Req 7.2)")
    class Submission {

        @Test
        @DisplayName("a flat the resident previously occupied is rejected like any other unassociated flat")
        void formerFlat() {
            MaintenanceFixture fx = new MaintenanceFixture(MembershipRole.TENANT_RESIDENT);
            UUID flat = fx.flatOccupiedBy(fx.actorId());
            fx.occupants.get(flat).remove(fx.actorId()); // moved out

            assertThatThrownBy(() -> fx.service.submit(flat, false, "Fan broken"))
                    .satisfies(MaintenanceIsolationTest::assertNotAssociated);
            assertThat(fx.store).isEmpty();
            verifyNoInteractions(fx.audit, fx.notifications);
        }

        @ParameterizedTest(name = "{0}")
        @EnumSource(value = MembershipRole.class, names = {"OWNER", "TENANT_RESIDENT", "FAMILY_MEMBER"})
        @DisplayName("residents of every kind get the same error for a foreign, a neighbour's, and a missing flat")
        void residentRoles(MembershipRole role) {
            MaintenanceFixture fx = new MaintenanceFixture(role);
            UUID neighbour = UUID.randomUUID();
            UUID neighbours = fx.flatOccupiedBy(neighbour);
            UUID foreign = fx.flatIn(B);
            fx.occupants.computeIfAbsent(foreign, f -> new java.util.HashSet<>()).add(fx.actorId());

            for (UUID flat : new UUID[] {neighbours, foreign, UUID.randomUUID()}) {
                assertThatThrownBy(() -> fx.service.submit(flat, false, "Broken window"))
                        .satisfies(MaintenanceIsolationTest::assertNotAssociated);
            }
            assertThat(fx.store).isEmpty();
            verifyNoInteractions(fx.audit, fx.notifications);
        }

        @ParameterizedTest(name = "{0}")
        @EnumSource(value = MembershipRole.class, names = {"SOCIETY_ADMIN", "FACILITY_MANAGER"})
        @DisplayName("a manager's any-flat reach stops at their own society")
        void managerForeignFlat(MembershipRole role) {
            MaintenanceFixture fx = new MaintenanceFixture(role);
            UUID foreign = fx.flatIn(B);

            assertThatThrownBy(() -> fx.service.submit(foreign, false, "Seepage"))
                    .satisfies(MaintenanceIsolationTest::assertNotAssociated);
            assertThat(fx.store).isEmpty();
            verifyNoInteractions(fx.audit);
        }

        @Test
        @DisplayName("a resident of a society-B flat acting in society A cannot use that flat")
        void ownFlatOfOtherSociety() {
            MaintenanceFixture fx = new MaintenanceFixture(MembershipRole.OWNER);
            UUID user = fx.actorId();
            UUID flatInB = fx.flatIn(B);
            fx.occupants.computeIfAbsent(flatInB, f -> new java.util.HashSet<>()).add(user);
            fx.actingAs(MembershipRole.OWNER, user, B);
            assertThat(fx.service.submit(flatInB, false, "Valid in B").flatId()).isEqualTo(flatInB);
            forgetSetup(fx);

            fx.actingAs(MembershipRole.OWNER, user, A);
            assertThatThrownBy(() -> fx.service.submit(flatInB, false, "Same flat, wrong context"))
                    .satisfies(MaintenanceIsolationTest::assertNotAssociated);
            assertThat(fx.store).hasSize(1);
            verifyNoInteractions(fx.audit);
        }
    }

    @Nested
    @DisplayName("assignment outside the Tenant_Context (Req 7.4)")
    class Assignment {

        @ParameterizedTest(name = "{0}")
        @EnumSource(value = MembershipRole.class, names = {"SOCIETY_ADMIN", "FACILITY_MANAGER"})
        @DisplayName("staff of society B and non-members are rejected; nothing changes or is audited")
        void foreignOrNonMember(MembershipRole role) {
            MaintenanceFixture fx = new MaintenanceFixture(role);
            UUID id = openRequestInA(fx);
            fx.actingAs(role, UUID.randomUUID());
            forgetSetup(fx);

            for (UUID assignee : new UUID[] {fx.staffIn(B), UUID.randomUUID()}) {
                assertThatThrownBy(() -> fx.service.assign(id, assignee)).isInstanceOf(AuthorizationException.class);
            }
            assertThat(fx.store.get(id).getStatus()).isEqualTo(MaintenanceStatus.OPEN);
            assertThat(fx.store.get(id).getAssigneeUserId()).isNull();
            verifyNoInteractions(fx.audit, fx.notifications);
        }

        @Test
        @DisplayName("re-assigning an assigned request to foreign staff keeps the current assignee")
        void reassignToForeign() {
            MaintenanceFixture fx = new MaintenanceFixture(MembershipRole.FACILITY_MANAGER);
            UUID id = openRequestInA(fx);
            UUID staff = fx.staffIn(A);
            fx.actingAs(MembershipRole.FACILITY_MANAGER, UUID.randomUUID());
            fx.service.assign(id, staff);
            Map<String, Object> before = state(fx.store.get(id));
            forgetSetup(fx);

            assertThatThrownBy(() -> fx.service.assign(id, fx.staffIn(B))).isInstanceOf(AuthorizationException.class);
            assertThat(state(fx.store.get(id))).isEqualTo(before);
            assertThat(fx.store.get(id).getAssigneeUserId()).isEqualTo(staff);
            verifyNoInteractions(fx.audit);
        }

        @ParameterizedTest(name = "{0}")
        @EnumSource(value = MembershipRole.class, names = "MAINTENANCE_STAFF", mode = EnumSource.Mode.EXCLUDE)
        @DisplayName("an in-society member without Maintenance_Staff cannot be assigned")
        void memberWithoutStaffRole(MembershipRole memberRole) {
            MaintenanceFixture fx = new MaintenanceFixture(MembershipRole.SOCIETY_ADMIN);
            UUID id = openRequestInA(fx);
            UUID member = UUID.randomUUID();
            fx.member(A, member, memberRole);
            fx.member(B, member, MembershipRole.MAINTENANCE_STAFF); // staff elsewhere does not count
            fx.actingAs(MembershipRole.SOCIETY_ADMIN, UUID.randomUUID());
            forgetSetup(fx);

            assertThatThrownBy(() -> fx.service.assign(id, member))
                    .isInstanceOf(ValidationException.class)
                    .satisfies(e -> assertThat(((ValidationException) e).getFieldErrors().get(0).code())
                            .isEqualTo("not-maintenance-staff"));
            assertThat(fx.store.get(id).getStatus()).isEqualTo(MaintenanceStatus.OPEN);
            assertThat(fx.store.get(id).getAssigneeUserId()).isNull();
            verifyNoInteractions(fx.audit);
        }
    }

    @Nested
    @DisplayName("a society-B actor and a society-A request (Req 7.7)")
    class CrossTenant {

        @ParameterizedTest(name = "{0}")
        @EnumSource(MembershipRole.class)
        @DisplayName("every role is refused get/assign/updateStatus and its list excludes the request")
        void everyRole(MembershipRole role) {
            MaintenanceFixture fx = new MaintenanceFixture(MembershipRole.OWNER);
            UUID id = openRequestInA(fx);
            UUID staffA = fx.staffIn(A);
            fx.actingAs(MembershipRole.FACILITY_MANAGER, UUID.randomUUID());
            fx.service.assign(id, staffA);
            Map<String, Object> before = state(fx.store.get(id));
            UUID staffB = fx.staffIn(B);
            fx.actingAs(role, UUID.randomUUID(), B);
            forgetSetup(fx);

            boolean canView = PermissionMatrix.isPermitted(role, Permission.MAINTENANCE_REQUEST_RAISE)
                    || PermissionMatrix.isPermitted(role, Permission.MAINTENANCE_REQUEST_ASSIGN)
                    || PermissionMatrix.isPermitted(role, Permission.MAINTENANCE_REQUEST_UPDATE_STATUS);
            Class<? extends Throwable> viewDenial = canView ? NotFoundException.class : AuthorizationException.class;
            boolean manager = PermissionMatrix.scopeFor(role, Permission.MAINTENANCE_REQUEST_ASSIGN)
                    == PermissionScope.SOCIETY;
            boolean updater = PermissionMatrix.isPermitted(role, Permission.MAINTENANCE_REQUEST_UPDATE_STATUS);

            assertThatThrownBy(() -> fx.service.get(id)).isInstanceOf(viewDenial);
            assertThatThrownBy(() -> fx.service.assign(id, staffB))
                    .isInstanceOf(manager ? NotFoundException.class : AuthorizationException.class);
            assertThatThrownBy(() -> fx.service.updateStatus(id, MaintenanceStatus.IN_PROGRESS))
                    .isInstanceOf(updater ? NotFoundException.class : AuthorizationException.class);
            if (canView) {
                assertThat(fx.service.list(null, 0, 20).content()).isEmpty();
                assertThat(fx.service.list(MaintenanceStatus.ASSIGNED, 0, 20).content()).isEmpty();
            } else {
                assertThatThrownBy(() -> fx.service.list(null, 0, 20)).isInstanceOf(AuthorizationException.class);
            }
            assertThat(state(fx.store.get(id))).isEqualTo(before);
            verifyNoInteractions(fx.audit, fx.notifications);
        }

        @Test
        @DisplayName("the requester and the assignee lose access when acting in another society")
        void sameUsersOtherContext() {
            MaintenanceFixture fx = new MaintenanceFixture(MembershipRole.OWNER);
            UUID requester = fx.actorId();
            UUID id = fx.service.submit(null, true, "Leak").id();
            UUID staff = fx.staffIn(A);
            fx.actingAs(MembershipRole.SOCIETY_ADMIN, UUID.randomUUID());
            fx.service.assign(id, staff);
            forgetSetup(fx);

            fx.actingAs(MembershipRole.OWNER, requester, B);
            assertThatThrownBy(() -> fx.service.get(id)).isInstanceOf(NotFoundException.class);
            assertThat(fx.service.list(null, 0, 20).content()).isEmpty();

            fx.actingAs(MembershipRole.MAINTENANCE_STAFF, staff, B);
            assertThatThrownBy(() -> fx.service.get(id)).isInstanceOf(NotFoundException.class);
            assertThatThrownBy(() -> fx.service.updateStatus(id, MaintenanceStatus.IN_PROGRESS))
                    .isInstanceOf(NotFoundException.class);
            assertThat(fx.service.list(null, 0, 20).content()).isEmpty();
            assertThat(fx.store.get(id).getStatus()).isEqualTo(MaintenanceStatus.ASSIGNED);
            verifyNoInteractions(fx.audit, fx.notifications);
        }
    }

    @Nested
    @DisplayName("within one society")
    class WithinSociety {

        @ParameterizedTest(name = "{0}")
        @EnumSource(value = MembershipRole.class, names = {"OWNER", "TENANT_RESIDENT", "FAMILY_MEMBER"})
        @DisplayName("a resident cannot see another resident's request in list or get")
        void otherResident(MembershipRole role) {
            MaintenanceFixture fx = new MaintenanceFixture(MembershipRole.OWNER);
            UUID theirs = fx.service.submit(fx.flatOccupiedBy(fx.actorId()), false, "Theirs").id();
            fx.actingAs(role, UUID.randomUUID());
            UUID mine = fx.service.submit(null, true, "Mine").id();

            assertThatThrownBy(() -> fx.service.get(theirs)).isInstanceOf(NotFoundException.class);
            assertThat(fx.service.list(null, 0, 20).content()).extracting(MaintenanceRequestView::id)
                    .containsExactly(mine);
            assertThat(fx.service.list(MaintenanceStatus.OPEN, 0, 20).content())
                    .extracting(MaintenanceRequestView::id).containsExactly(mine);
        }

        @Test
        @DisplayName("staff cannot progress or resolve a request assigned to someone else, nor see it")
        void otherStaff() {
            MaintenanceFixture fx = new MaintenanceFixture(MembershipRole.FACILITY_MANAGER);
            UUID id = openRequestInA(fx);
            UUID assigned = fx.staffIn(A);
            fx.actingAs(MembershipRole.FACILITY_MANAGER, UUID.randomUUID());
            fx.service.assign(id, assigned);
            fx.actingAs(MembershipRole.MAINTENANCE_STAFF, assigned);
            fx.service.updateStatus(id, MaintenanceStatus.IN_PROGRESS);
            Map<String, Object> before = state(fx.store.get(id));
            fx.actingAs(MembershipRole.MAINTENANCE_STAFF, fx.staffIn(A));
            forgetSetup(fx);

            assertThatThrownBy(() -> fx.service.updateStatus(id, MaintenanceStatus.RESOLVED))
                    .isInstanceOf(NotFoundException.class);
            assertThatThrownBy(() -> fx.service.get(id)).isInstanceOf(NotFoundException.class);
            assertThat(fx.service.list(null, 0, 20).content()).isEmpty();
            assertThat(state(fx.store.get(id))).isEqualTo(before);
            verifyNoInteractions(fx.audit, fx.notifications);
        }

        @Test
        @DisplayName("assigned staff cannot assign, not even to themselves or a colleague")
        void staffCannotAssign() {
            MaintenanceFixture fx = new MaintenanceFixture(MembershipRole.FACILITY_MANAGER);
            UUID id = openRequestInA(fx);
            UUID staff = fx.staffIn(A);
            UUID colleague = fx.staffIn(A);
            fx.actingAs(MembershipRole.FACILITY_MANAGER, UUID.randomUUID());
            fx.service.assign(id, staff);
            fx.actingAs(MembershipRole.MAINTENANCE_STAFF, staff);
            forgetSetup(fx);

            assertThatThrownBy(() -> fx.service.assign(id, colleague)).isInstanceOf(AuthorizationException.class);
            assertThatThrownBy(() -> fx.service.assign(id, staff)).isInstanceOf(AuthorizationException.class);
            assertThat(fx.store.get(id).getAssigneeUserId()).isEqualTo(staff);
            verifyNoInteractions(fx.audit);
        }
    }

    @Nested
    @DisplayName("role denials derived from the Permission Matrix")
    class MatrixDenials {

        @ParameterizedTest(name = "{0}")
        @EnumSource(MembershipRole.class)
        @DisplayName("raise is allowed exactly for roles holding MAINTENANCE_REQUEST_RAISE")
        void raise(MembershipRole role) {
            MaintenanceFixture fx = new MaintenanceFixture(role);

            if (PermissionMatrix.isPermitted(role, Permission.MAINTENANCE_REQUEST_RAISE)) {
                assertThat(fx.service.submit(null, true, "Gate light").status()).isEqualTo(MaintenanceStatus.OPEN);
                assertThat(fx.store).hasSize(1);
            } else {
                assertThatThrownBy(() -> fx.service.submit(null, true, "Gate light"))
                        .isInstanceOf(AuthorizationException.class);
                assertThat(fx.store).isEmpty();
                verifyNoInteractions(fx.audit, fx.notifications);
            }
        }

        @ParameterizedTest(name = "{0}")
        @EnumSource(MembershipRole.class)
        @DisplayName("assign is allowed exactly for roles holding MAINTENANCE_REQUEST_ASSIGN at SOCIETY scope")
        void assign(MembershipRole role) {
            MaintenanceFixture fx = new MaintenanceFixture(MembershipRole.OWNER);
            UUID id = openRequestInA(fx);
            UUID staff = fx.staffIn(A);
            fx.actingAs(role, UUID.randomUUID());
            forgetSetup(fx);

            if (PermissionMatrix.scopeFor(role, Permission.MAINTENANCE_REQUEST_ASSIGN) == PermissionScope.SOCIETY) {
                assertThat(fx.service.assign(id, staff).status()).isEqualTo(MaintenanceStatus.ASSIGNED);
            } else {
                assertThatThrownBy(() -> fx.service.assign(id, staff)).isInstanceOf(AuthorizationException.class);
                assertThat(fx.store.get(id).getStatus()).isEqualTo(MaintenanceStatus.OPEN);
                assertThat(fx.store.get(id).getAssigneeUserId()).isNull();
                verifyNoInteractions(fx.audit, fx.notifications);
            }
        }

        @ParameterizedTest(name = "{0}")
        @EnumSource(MembershipRole.class)
        @DisplayName("roles without MAINTENANCE_REQUEST_UPDATE_STATUS are denied with no side effects")
        void updateStatus(MembershipRole role) {
            MaintenanceFixture fx = new MaintenanceFixture(MembershipRole.OWNER);
            UUID id = openRequestInA(fx);
            fx.actingAs(MembershipRole.FACILITY_MANAGER, UUID.randomUUID());
            fx.service.assign(id, fx.staffIn(A));
            Map<String, Object> before = state(fx.store.get(id));
            fx.actingAs(role, UUID.randomUUID());
            forgetSetup(fx);

            PermissionScope scope = PermissionMatrix.scopeFor(role, Permission.MAINTENANCE_REQUEST_UPDATE_STATUS);
            if (scope == PermissionScope.SOCIETY) {
                assertThat(fx.service.updateStatus(id, MaintenanceStatus.IN_PROGRESS).status())
                        .isEqualTo(MaintenanceStatus.IN_PROGRESS);
                return;
            }
            // NONE -> forbidden; ASSIGNED (staff) on someone else's assignment -> not-found.
            assertThatThrownBy(() -> fx.service.updateStatus(id, MaintenanceStatus.IN_PROGRESS))
                    .isInstanceOf(scope == PermissionScope.NONE ? AuthorizationException.class : NotFoundException.class);
            assertThat(state(fx.store.get(id))).isEqualTo(before);
            verifyNoInteractions(fx.audit, fx.notifications);
        }
    }

    @Nested
    @DisplayName("resolution notification")
    class ResolutionNotification {

        @Test
        @DisplayName("goes only to the requester, once, even when a manager resolves")
        void onlyRequester() {
            MaintenanceFixture fx = new MaintenanceFixture(MembershipRole.OWNER);
            UUID requester = fx.actorId();
            UUID id = fx.service.submit(null, true, "Leak").id();
            UUID manager = UUID.randomUUID();
            fx.actingAs(MembershipRole.FACILITY_MANAGER, manager);
            UUID staff = fx.staffIn(A);
            fx.service.assign(id, staff);
            fx.actingAs(MembershipRole.MAINTENANCE_STAFF, staff);
            fx.service.updateStatus(id, MaintenanceStatus.IN_PROGRESS);
            fx.actingAs(MembershipRole.FACILITY_MANAGER, manager);

            fx.service.updateStatus(id, MaintenanceStatus.RESOLVED);

            verify(fx.notifications, times(1)).createInApp(any(), any(), any());
            verify(fx.notifications).createInApp(eq(requester), eq(A), any());
            verify(fx.notifications, never()).createInApp(eq(manager), any(), any());
            verify(fx.notifications, never()).createInApp(eq(staff), any(), any());
        }

        @Test
        @DisplayName("is not sent on rejected transitions")
        void notOnRejection() {
            MaintenanceFixture fx = new MaintenanceFixture(MembershipRole.OWNER);
            UUID id = fx.service.submit(null, true, "Leak").id();
            UUID staff = fx.staffIn(A);
            fx.actingAs(MembershipRole.SOCIETY_ADMIN, UUID.randomUUID());
            fx.service.assign(id, staff);

            // assigned -> resolved skips in-progress
            assertThatThrownBy(() -> fx.service.updateStatus(id, MaintenanceStatus.RESOLVED))
                    .isInstanceOf(ConflictException.class);
            fx.actingAs(MembershipRole.MAINTENANCE_STAFF, staff);
            fx.service.updateStatus(id, MaintenanceStatus.IN_PROGRESS);
            // another staff member, and an admin of another society, try to resolve
            fx.actingAs(MembershipRole.MAINTENANCE_STAFF, fx.staffIn(A));
            assertThatThrownBy(() -> fx.service.updateStatus(id, MaintenanceStatus.RESOLVED))
                    .isInstanceOf(NotFoundException.class);
            fx.actingAs(MembershipRole.SOCIETY_ADMIN, UUID.randomUUID(), B);
            assertThatThrownBy(() -> fx.service.updateStatus(id, MaintenanceStatus.RESOLVED))
                    .isInstanceOf(NotFoundException.class);
            verify(fx.notifications, never()).createInApp(any(), any(), any());

            // a real resolution notifies once; resolving again is rejected and does not re-notify
            fx.actingAs(MembershipRole.MAINTENANCE_STAFF, staff);
            fx.service.updateStatus(id, MaintenanceStatus.RESOLVED);
            assertThatThrownBy(() -> fx.service.updateStatus(id, MaintenanceStatus.RESOLVED))
                    .isInstanceOf(ConflictException.class);
            verify(fx.notifications, times(1)).createInApp(any(), any(), any());
        }
    }
}
