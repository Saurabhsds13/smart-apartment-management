package com.societix.maintenance.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.util.UUID;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import com.societix.audit.api.AuditEntry;
import com.societix.authorization.api.AuthorizationException;
import com.societix.common.api.ConflictException;
import com.societix.common.api.NotFoundException;
import com.societix.common.api.ValidationException;
import com.societix.identity.api.MembershipRole;
import com.societix.maintenance.api.MaintenanceRequestView;
import com.societix.maintenance.api.MaintenanceStatus;

/** Maintenance request lifecycle, authorization, and tenant scoping (task 20.1; Req 7.1-7.7). */
@DisplayName("MaintenanceRequestServiceImpl")
class MaintenanceRequestServiceImplTest {

    private static String code(Throwable e) {
        return ((ValidationException) e).getFieldErrors().get(0).code();
    }

    private static String field(Throwable e) {
        return ((ValidationException) e).getFieldErrors().get(0).field();
    }

    @Nested
    @DisplayName("submission")
    class Submission {

        @Test
        @DisplayName("a resident raises an open request for their own flat, audited (Req 7.1)")
        void ownFlat() {
            MaintenanceFixture fx = new MaintenanceFixture(MembershipRole.OWNER);
            UUID flat = fx.flatOccupiedBy(fx.actorId());

            MaintenanceRequestView v = fx.service.submit(flat, false, "  Leaking tap  ");

            assertThat(v.status()).isEqualTo(MaintenanceStatus.OPEN);
            assertThat(v.flatId()).isEqualTo(flat);
            assertThat(v.description()).isEqualTo("Leaking tap");
            assertThat(v.requestedByUserId()).isEqualTo(fx.actorId());
            assertThat(v.createdAt()).isNotNull();
            assertThat(fx.store.get(v.id()).getSocietyId()).isEqualTo(MaintenanceFixture.SOCIETY_A);
            verify(fx.audit).record(argThat((AuditEntry e) -> e.action().equals("MAINTENANCE_REQUEST_SUBMITTED")));
        }

        @Test
        @DisplayName("a resident raises a common-area request (Req 7.1)")
        void commonArea() {
            MaintenanceFixture fx = new MaintenanceFixture(MembershipRole.TENANT_RESIDENT);

            MaintenanceRequestView v = fx.service.submit(null, true, "Lift stuck on floor 3");

            assertThat(v.commonArea()).isTrue();
            assertThat(v.flatId()).isNull();
        }

        @Test
        @DisplayName("empty and over-long descriptions are rejected on the description field (Req 7.2)")
        void descriptionBounds() {
            MaintenanceFixture fx = new MaintenanceFixture(MembershipRole.OWNER);

            assertThatThrownBy(() -> fx.service.submit(null, true, "   "))
                    .isInstanceOf(ValidationException.class)
                    .satisfies(e -> assertThat(field(e)).isEqualTo("description"))
                    .satisfies(e -> assertThat(code(e)).isEqualTo("required"));
            assertThatThrownBy(() -> fx.service.submit(null, true, "x".repeat(2001)))
                    .isInstanceOf(ValidationException.class)
                    .satisfies(e -> assertThat(code(e)).isEqualTo("too-long"));
            assertThat(fx.service.submit(null, true, "x".repeat(2000)).description()).hasSize(2000);
            assertThat(fx.store).hasSize(1);
        }

        @Test
        @DisplayName("a flat the resident is not associated with (or of another society) is rejected (Req 7.2)")
        void unassociatedFlat() {
            MaintenanceFixture fx = new MaintenanceFixture(MembershipRole.OWNER);
            UUID neighbours = fx.flatIn(MaintenanceFixture.SOCIETY_A);
            UUID foreign = fx.flatIn(MaintenanceFixture.SOCIETY_B);

            for (UUID flat : new UUID[] {neighbours, foreign, UUID.randomUUID()}) {
                assertThatThrownBy(() -> fx.service.submit(flat, false, "Broken window"))
                        .isInstanceOf(ValidationException.class)
                        .satisfies(e -> assertThat(field(e)).isEqualTo("flatId"))
                        .satisfies(e -> assertThat(code(e)).isEqualTo("not-associated"));
            }
            assertThat(fx.store).isEmpty();
            verify(fx.audit, never()).record(any());
        }

        @Test
        @DisplayName("a flat or a common area must be identified, not both")
        void target() {
            MaintenanceFixture fx = new MaintenanceFixture(MembershipRole.OWNER);
            UUID flat = fx.flatOccupiedBy(fx.actorId());

            assertThatThrownBy(() -> fx.service.submit(null, false, "Noise"))
                    .isInstanceOf(ValidationException.class)
                    .satisfies(e -> assertThat(code(e)).isEqualTo("required"));
            assertThatThrownBy(() -> fx.service.submit(flat, true, "Noise"))
                    .isInstanceOf(ValidationException.class)
                    .satisfies(e -> assertThat(code(e)).isEqualTo("ambiguous"));
        }

        @Test
        @DisplayName("a Society_Admin may raise a request for any flat of the society")
        void adminAnyFlat() {
            MaintenanceFixture fx = new MaintenanceFixture(MembershipRole.SOCIETY_ADMIN);
            UUID flat = fx.flatIn(MaintenanceFixture.SOCIETY_A);

            assertThat(fx.service.submit(flat, false, "Seepage").flatId()).isEqualTo(flat);
        }

        @Test
        @DisplayName("roles without the raise grant are denied")
        void denied() {
            MaintenanceFixture fx = new MaintenanceFixture(MembershipRole.SECURITY_GUARD);

            assertThatThrownBy(() -> fx.service.submit(null, true, "Gate light"))
                    .isInstanceOf(AuthorizationException.class);
            assertThat(fx.store).isEmpty();
        }
    }

    @Nested
    @DisplayName("assignment")
    class Assignment {

        @Test
        @DisplayName("a Facility_Manager assigns to in-tenant staff; status becomes assigned (Req 7.3)")
        void assign() {
            MaintenanceFixture fx = new MaintenanceFixture(MembershipRole.OWNER);
            UUID id = fx.service.submit(null, true, "Leak").id();
            UUID staff = fx.staffIn(MaintenanceFixture.SOCIETY_A);
            fx.actingAs(MembershipRole.FACILITY_MANAGER, UUID.randomUUID());

            MaintenanceRequestView v = fx.service.assign(id, staff);

            assertThat(v.status()).isEqualTo(MaintenanceStatus.ASSIGNED);
            assertThat(v.assigneeUserId()).isEqualTo(staff);
            verify(fx.audit).record(argThat((AuditEntry e) -> e.action().equals("MAINTENANCE_REQUEST_ASSIGNED")));
        }

        @Test
        @DisplayName("staff of another society is rejected and the status is unchanged (Req 7.4)")
        void outOfTenantStaff() {
            MaintenanceFixture fx = new MaintenanceFixture(MembershipRole.OWNER);
            UUID id = fx.service.submit(null, true, "Leak").id();
            UUID foreignStaff = fx.staffIn(MaintenanceFixture.SOCIETY_B);
            fx.actingAs(MembershipRole.SOCIETY_ADMIN, UUID.randomUUID());

            assertThatThrownBy(() -> fx.service.assign(id, foreignStaff)).isInstanceOf(AuthorizationException.class);
            assertThat(fx.store.get(id).getStatus()).isEqualTo(MaintenanceStatus.OPEN);
            assertThat(fx.store.get(id).getAssigneeUserId()).isNull();
        }

        @Test
        @DisplayName("an in-society member without the Maintenance_Staff role cannot be assigned")
        void notStaff() {
            MaintenanceFixture fx = new MaintenanceFixture(MembershipRole.OWNER);
            UUID owner = fx.actorId();
            UUID id = fx.service.submit(null, true, "Leak").id();
            fx.actingAs(MembershipRole.SOCIETY_ADMIN, UUID.randomUUID());

            assertThatThrownBy(() -> fx.service.assign(id, owner))
                    .isInstanceOf(ValidationException.class)
                    .satisfies(e -> assertThat(code(e)).isEqualTo("not-maintenance-staff"));
        }

        @Test
        @DisplayName("Maintenance_Staff and residents cannot assign")
        void onlyManagersAssign() {
            MaintenanceFixture fx = new MaintenanceFixture(MembershipRole.OWNER);
            UUID id = fx.service.submit(null, true, "Leak").id();
            UUID staff = fx.staffIn(MaintenanceFixture.SOCIETY_A);

            assertThatThrownBy(() -> fx.service.assign(id, staff)).isInstanceOf(AuthorizationException.class);
            fx.actingAs(MembershipRole.MAINTENANCE_STAFF, staff);
            assertThatThrownBy(() -> fx.service.assign(id, staff)).isInstanceOf(AuthorizationException.class);
        }

        @Test
        @DisplayName("a resolved request cannot be re-assigned")
        void resolvedFinal() {
            MaintenanceFixture fx = new MaintenanceFixture(MembershipRole.FACILITY_MANAGER);
            UUID id = fx.service.submit(null, true, "Leak").id();
            UUID staff = fx.staffIn(MaintenanceFixture.SOCIETY_A);
            fx.service.assign(id, staff);
            fx.service.updateStatus(id, MaintenanceStatus.IN_PROGRESS);
            fx.service.updateStatus(id, MaintenanceStatus.RESOLVED);

            assertThatThrownBy(() -> fx.service.assign(id, fx.staffIn(MaintenanceFixture.SOCIETY_A)))
                    .isInstanceOf(ConflictException.class);
        }
    }

    @Nested
    @DisplayName("status updates")
    class StatusUpdates {

        @Test
        @DisplayName("assigned staff progress and resolve; requester is notified on resolution (Req 7.5, 7.6)")
        void lifecycle() {
            MaintenanceFixture fx = new MaintenanceFixture(MembershipRole.OWNER);
            UUID requester = fx.actorId();
            UUID id = fx.service.submit(null, true, "Leak").id();
            UUID staff = fx.staffIn(MaintenanceFixture.SOCIETY_A);
            fx.actingAs(MembershipRole.SOCIETY_ADMIN, UUID.randomUUID());
            fx.service.assign(id, staff);
            fx.actingAs(MembershipRole.MAINTENANCE_STAFF, staff);

            MaintenanceRequestView started = fx.service.updateStatus(id, MaintenanceStatus.IN_PROGRESS);
            assertThat(started.status()).isEqualTo(MaintenanceStatus.IN_PROGRESS);
            assertThat(started.resolvedAt()).isNull();
            verify(fx.notifications, never()).createInApp(any(), any(), any());

            MaintenanceRequestView done = fx.service.updateStatus(id, MaintenanceStatus.RESOLVED);
            assertThat(done.status()).isEqualTo(MaintenanceStatus.RESOLVED);
            assertThat(done.resolvedAt()).isNotNull();
            assertThat(done.statusUpdatedAt()).isEqualTo(done.resolvedAt());
            verify(fx.notifications).createInApp(eq(requester), eq(MaintenanceFixture.SOCIETY_A),
                    argThat(p -> p.type().equals(MaintenanceRequestServiceImpl.RESOLVED_NOTIFICATION)
                            && p.data().get("maintenanceRequestId").equals(id.toString())));
        }

        @Test
        @DisplayName("transitions other than assigned->in_progress->resolved are rejected")
        void illegalTransitions() {
            MaintenanceFixture fx = new MaintenanceFixture(MembershipRole.FACILITY_MANAGER);
            UUID id = fx.service.submit(null, true, "Leak").id();

            assertThatThrownBy(() -> fx.service.updateStatus(id, MaintenanceStatus.IN_PROGRESS))
                    .isInstanceOf(ConflictException.class); // still open
            fx.service.assign(id, fx.staffIn(MaintenanceFixture.SOCIETY_A));
            assertThatThrownBy(() -> fx.service.updateStatus(id, MaintenanceStatus.RESOLVED))
                    .isInstanceOf(ConflictException.class); // must start work first
            assertThatThrownBy(() -> fx.service.updateStatus(id, MaintenanceStatus.OPEN))
                    .isInstanceOf(ValidationException.class);
            assertThat(fx.store.get(id).getStatus()).isEqualTo(MaintenanceStatus.ASSIGNED);
        }

        @Test
        @DisplayName("staff cannot update a request assigned to someone else (not-found)")
        void otherStaff() {
            MaintenanceFixture fx = new MaintenanceFixture(MembershipRole.FACILITY_MANAGER);
            UUID id = fx.service.submit(null, true, "Leak").id();
            fx.service.assign(id, fx.staffIn(MaintenanceFixture.SOCIETY_A));
            fx.actingAs(MembershipRole.MAINTENANCE_STAFF, fx.staffIn(MaintenanceFixture.SOCIETY_A));

            assertThatThrownBy(() -> fx.service.updateStatus(id, MaintenanceStatus.IN_PROGRESS))
                    .isInstanceOf(NotFoundException.class);
            assertThat(fx.store.get(id).getStatus()).isEqualTo(MaintenanceStatus.ASSIGNED);
        }

        @Test
        @DisplayName("residents cannot update status")
        void residentDenied() {
            MaintenanceFixture fx = new MaintenanceFixture(MembershipRole.OWNER);
            UUID id = fx.service.submit(null, true, "Leak").id();

            assertThatThrownBy(() -> fx.service.updateStatus(id, MaintenanceStatus.IN_PROGRESS))
                    .isInstanceOf(AuthorizationException.class);
        }
    }

    @Nested
    @DisplayName("views")
    class Views {

        @Test
        @DisplayName("residents see their own, staff their assigned, managers all of the society")
        void visibility() {
            MaintenanceFixture fx = new MaintenanceFixture(MembershipRole.OWNER);
            UUID alice = fx.actorId();
            UUID mine = fx.service.submit(null, true, "Mine").id();
            fx.actingAs(MembershipRole.OWNER, UUID.randomUUID());
            UUID theirs = fx.service.submit(null, true, "Theirs").id();
            UUID staff = fx.staffIn(MaintenanceFixture.SOCIETY_A);
            fx.actingAs(MembershipRole.SOCIETY_ADMIN, UUID.randomUUID());
            fx.service.assign(theirs, staff);

            assertThat(fx.service.list(null, 0, 20).content()).hasSize(2);
            assertThat(fx.service.list(MaintenanceStatus.ASSIGNED, 0, 20).content())
                    .extracting(MaintenanceRequestView::id).containsExactly(theirs);

            fx.actingAs(MembershipRole.OWNER, alice);
            assertThat(fx.service.list(null, 0, 20).content()).extracting(MaintenanceRequestView::id)
                    .containsExactly(mine);
            assertThat(fx.service.get(mine).id()).isEqualTo(mine);
            assertThatThrownBy(() -> fx.service.get(theirs)).isInstanceOf(NotFoundException.class);

            fx.actingAs(MembershipRole.MAINTENANCE_STAFF, staff);
            assertThat(fx.service.list(null, 0, 20).content()).extracting(MaintenanceRequestView::id)
                    .containsExactly(theirs);
        }

        @Test
        @DisplayName("a request of another society is not-found, even for its admin role (Req 7.7)")
        void otherSociety() {
            MaintenanceFixture fx = new MaintenanceFixture(MembershipRole.OWNER);
            UUID id = fx.service.submit(null, true, "Leak").id();
            fx.actingAs(MembershipRole.SOCIETY_ADMIN, UUID.randomUUID(), MaintenanceFixture.SOCIETY_B);

            assertThatThrownBy(() -> fx.service.get(id)).isInstanceOf(NotFoundException.class);
            assertThatThrownBy(() -> fx.service.updateStatus(id, MaintenanceStatus.IN_PROGRESS))
                    .isInstanceOf(NotFoundException.class);
            assertThat(fx.service.list(null, 0, 20).content()).isEmpty();
        }
    }

    @Nested
    @DisplayName("attachments")
    class Attachments {

        @Test
        @DisplayName("the requester attaches their own file; it is listed, marked attached, and audited by ids only")
        void addAndList() {
            MaintenanceFixture fx = new MaintenanceFixture(MembershipRole.OWNER);
            UUID id = fx.service.submit(null, true, "Leak").id();
            UUID file = fx.fileBy(fx.actorId());
            MaintenanceRequestView v = fx.service.addAttachment(id, file);
            assertThat(v.attachments()).hasSize(1);
            assertThat(v.attachments().get(0).fileId()).isEqualTo(file);
            assertThat(v.attachments().get(0).name()).isEqualTo("photo.png");
            verify(fx.fileService).markAttached(file);
            verify(fx.audit).record(argThat((AuditEntry e) -> e.action().equals("MAINTENANCE_ATTACHMENT_ADDED")
                    && !e.afterSummary().contains("photo.png")));
            assertThat(fx.service.get(id).attachments()).hasSize(1);
        }

        @Test
        @DisplayName("another user's file, an already attached file, and a sixth file are rejected")
        void rejections() {
            MaintenanceFixture fx = new MaintenanceFixture(MembershipRole.OWNER);
            UUID id = fx.service.submit(null, true, "Leak").id();
            UUID foreign = fx.fileBy(UUID.randomUUID());
            assertThatThrownBy(() -> fx.service.addAttachment(id, foreign))
                    .isInstanceOf(ValidationException.class).extracting(e -> code(e)).isEqualTo("not-found");
            for (int i = 0; i < 5; i++) {
                fx.service.addAttachment(id, fx.fileBy(fx.actorId()));
            }
            UUID sixth = fx.fileBy(fx.actorId());
            assertThatThrownBy(() -> fx.service.addAttachment(id, sixth))
                    .isInstanceOf(ValidationException.class).extracting(e -> code(e)).isEqualTo("limit-reached");
        }

        @Test
        @DisplayName("users who cannot view the request get not-found; the adder or a manager may remove")
        void visibilityAndRemoval() {
            MaintenanceFixture fx = new MaintenanceFixture(MembershipRole.OWNER);
            UUID requester = fx.actorId();
            UUID id = fx.service.submit(null, true, "Leak").id();
            UUID attachment = fx.service.addAttachment(id, fx.fileBy(requester)).attachments().get(0).id();
            UUID staff = fx.staffIn(MaintenanceFixture.SOCIETY_A);

            fx.actingAs(MembershipRole.OWNER, UUID.randomUUID());
            UUID other = fx.fileBy(fx.actorId());
            assertThatThrownBy(() -> fx.service.addAttachment(id, other)).isInstanceOf(NotFoundException.class);
            assertThatThrownBy(() -> fx.service.attachmentDownloadLink(id, attachment))
                    .isInstanceOf(NotFoundException.class);
            assertThatThrownBy(() -> fx.service.removeAttachment(id, attachment))
                    .isInstanceOf(NotFoundException.class);

            fx.actingAs(MembershipRole.SOCIETY_ADMIN, UUID.randomUUID());
            fx.service.assign(id, staff);
            fx.actingAs(MembershipRole.MAINTENANCE_STAFF, staff);
            assertThat(fx.service.get(id).attachments()).hasSize(1);
            assertThatThrownBy(() -> fx.service.removeAttachment(id, attachment))
                    .isInstanceOf(AuthorizationException.class);

            fx.actingAs(MembershipRole.OWNER, requester);
            assertThat(fx.service.removeAttachment(id, attachment).attachments()).isEmpty();
        }
    }
}
