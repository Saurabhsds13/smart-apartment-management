package com.societix.resident.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import com.societix.audit.api.AuditEntry;
import com.societix.authorization.api.AuthorizationException;
import com.societix.common.api.NotFoundException;
import com.societix.common.api.PageResponse;
import com.societix.common.api.ValidationException;
import com.societix.identity.api.MembershipRole;
import com.societix.resident.api.ResidentRelation;
import com.societix.resident.api.ResidentView;

/** Resident associations: lifecycle, authorization, tenant isolation (task 16.1; Req 5.1-5.7, BR8). */
@DisplayName("ResidentServiceImpl")
class ResidentServiceImplTest {

    @Nested
    @DisplayName("owners and tenants")
    class OwnersAndTenants {

        @Test
        @DisplayName("a Society_Admin assigns an owner within the society, and it is audited (Req 5.1)")
        void assignOwner() {
            ResidentFixture fx = new ResidentFixture(MembershipRole.SOCIETY_ADMIN);
            UUID flat = fx.flat();
            UUID user = fx.member();

            ResidentView v = fx.service.addResident(flat, user, ResidentRelation.OWNER, null);

            assertThat(v.relation()).isEqualTo(ResidentRelation.OWNER);
            assertThat(v.active()).isTrue();
            assertThat(v.fullName()).isNotBlank();
            assertThat(fx.store.get(v.id()).getSocietyId()).isEqualTo(ResidentFixture.SOCIETY_A);
            verify(fx.audit).record(argThat((AuditEntry e) -> e.action().equals("RESIDENT_ASSOCIATED")
                    && ResidentFixture.SOCIETY_A.equals(e.societyId())));
        }

        @Test
        @DisplayName("assigning a tenant keeps the existing owner (Req 5.2)")
        void tenantKeepsOwner() {
            ResidentFixture fx = new ResidentFixture(MembershipRole.SOCIETY_ADMIN);
            UUID flat = fx.flat();
            fx.service.addResident(flat, fx.member(), ResidentRelation.OWNER, null);
            fx.service.addResident(flat, fx.member(), ResidentRelation.TENANT, null);

            assertThat(fx.activeCount(flat, ResidentRelation.OWNER)).isEqualTo(1);
            assertThat(fx.activeCount(flat, ResidentRelation.TENANT)).isEqualTo(1);
        }

        @Test
        @DisplayName("a second active tenant is rejected and the current tenant is kept (Req 5.6)")
        void secondTenantRejected() {
            ResidentFixture fx = new ResidentFixture(MembershipRole.SOCIETY_ADMIN);
            UUID flat = fx.flat();
            ResidentView first = fx.service.addResident(flat, fx.member(), ResidentRelation.TENANT, null);

            assertThatThrownBy(() -> fx.service.addResident(flat, fx.member(), ResidentRelation.TENANT, null))
                    .isInstanceOf(ValidationException.class)
                    .satisfies(e -> assertThat(((ValidationException) e).getFieldErrors().get(0).code())
                            .isEqualTo("active-tenant-exists"));
            assertThat(fx.activeCount(flat, ResidentRelation.TENANT)).isEqualTo(1);
            assertThat(fx.store.get(first.id()).isActive()).isTrue();
        }

        @Test
        @DisplayName("a new tenant can be assigned once the previous tenancy has ended")
        void tenantAfterEnd() {
            ResidentFixture fx = new ResidentFixture(MembershipRole.SOCIETY_ADMIN);
            UUID flat = fx.flat();
            ResidentView first = fx.service.addResident(flat, fx.member(), ResidentRelation.TENANT, null);
            fx.service.endAssociation(flat, first.id());

            fx.service.addResident(flat, fx.member(), ResidentRelation.TENANT, null);
            assertThat(fx.activeCount(flat, ResidentRelation.TENANT)).isEqualTo(1);
            assertThat(fx.store).hasSize(2);
        }

        @Test
        @DisplayName("a user who is not a member of the society cannot be associated")
        void nonMemberRejected() {
            ResidentFixture fx = new ResidentFixture(MembershipRole.SOCIETY_ADMIN);
            UUID flat = fx.flat();
            UUID outsider = fx.memberOf(ResidentFixture.SOCIETY_B);

            assertThatThrownBy(() -> fx.service.addResident(flat, outsider, ResidentRelation.OWNER, null))
                    .isInstanceOf(ValidationException.class);
            assertThat(fx.store).isEmpty();
        }

        @Test
        @DisplayName("the same person cannot hold two active associations on one flat")
        void duplicateRejected() {
            ResidentFixture fx = new ResidentFixture(MembershipRole.SOCIETY_ADMIN);
            UUID flat = fx.flat();
            UUID user = fx.member();
            fx.service.addResident(flat, user, ResidentRelation.OWNER, null);

            assertThatThrownBy(() -> fx.service.addResident(flat, user, ResidentRelation.TENANT, null))
                    .isInstanceOf(ValidationException.class);
            assertThat(fx.store).hasSize(1);
        }

        @Test
        @DisplayName("a flat of another society is not found and nothing is written (Req 5.4)")
        void foreignFlatRejected() {
            ResidentFixture fx = new ResidentFixture(MembershipRole.SOCIETY_ADMIN);
            UUID foreignFlat = fx.flatIn(ResidentFixture.SOCIETY_B);

            assertThatThrownBy(() -> fx.service.addResident(foreignFlat, fx.member(), ResidentRelation.OWNER, null))
                    .isInstanceOf(NotFoundException.class);
            assertThat(fx.store).isEmpty();
            verify(fx.audit, never()).record(any());
        }

        @Test
        @DisplayName("roles without RESIDENT_MANAGE cannot assign owners or tenants (Req 3.3)")
        void unpermittedRolesDenied() {
            for (MembershipRole role : new MembershipRole[] {
                    MembershipRole.OWNER, MembershipRole.TENANT_RESIDENT, MembershipRole.FACILITY_MANAGER,
                    MembershipRole.ACCOUNTANT, MembershipRole.AUDITOR, MembershipRole.FAMILY_MEMBER}) {
                ResidentFixture fx = new ResidentFixture(role);
                UUID flat = fx.flat();
                assertThatThrownBy(() -> fx.service.addResident(flat, fx.member(), ResidentRelation.OWNER, null))
                        .as(role.name()).isInstanceOf(AuthorizationException.class);
                assertThat(fx.store).isEmpty();
            }
        }
    }

    @Nested
    @DisplayName("family members")
    class FamilyMembers {

        @Test
        @DisplayName("an owner adds a family member under their own association (Req 5.3)")
        void ownerAddsFamily() {
            ResidentFixture fx = new ResidentFixture(MembershipRole.SOCIETY_ADMIN);
            UUID flat = fx.flat();
            UUID owner = fx.member();
            ResidentView ownerAssoc = fx.service.addResident(flat, owner, ResidentRelation.OWNER, null);

            fx.actingAs(MembershipRole.OWNER, owner);
            ResidentView fam = fx.service.addResident(flat, fx.member(), ResidentRelation.FAMILY, null);

            assertThat(fam.relation()).isEqualTo(ResidentRelation.FAMILY);
            assertThat(fam.parentAssociationId()).isEqualTo(ownerAssoc.id());
        }

        @Test
        @DisplayName("without an active owner/tenant association on the flat, adding family is denied (Req 5.7)")
        void familyWithoutHouseholdDenied() {
            ResidentFixture fx = new ResidentFixture(MembershipRole.SOCIETY_ADMIN);
            UUID flat = fx.flat();
            UUID otherFlat = fx.flat();
            UUID owner = fx.member();
            fx.service.addResident(otherFlat, owner, ResidentRelation.OWNER, null);

            fx.actingAs(MembershipRole.OWNER, owner);
            assertThatThrownBy(() -> fx.service.addResident(flat, fx.member(), ResidentRelation.FAMILY, null))
                    .isInstanceOf(AuthorizationException.class);
            assertThat(fx.store).hasSize(1);
        }

        @Test
        @DisplayName("a resident cannot attach family to someone else's association")
        void foreignParentDenied() {
            ResidentFixture fx = new ResidentFixture(MembershipRole.SOCIETY_ADMIN);
            UUID flat = fx.flat();
            UUID owner = fx.member();
            UUID tenant = fx.member();
            ResidentView ownerAssoc = fx.service.addResident(flat, owner, ResidentRelation.OWNER, null);
            fx.service.addResident(flat, tenant, ResidentRelation.TENANT, null);

            fx.actingAs(MembershipRole.TENANT_RESIDENT, tenant);
            assertThatThrownBy(() -> fx.service.addResident(flat, fx.member(), ResidentRelation.FAMILY, ownerAssoc.id()))
                    .isInstanceOf(AuthorizationException.class);
        }

        @Test
        @DisplayName("a Society_Admin adding family must name an active owner/tenant of the flat")
        void adminNeedsParent() {
            ResidentFixture fx = new ResidentFixture(MembershipRole.SOCIETY_ADMIN);
            UUID flat = fx.flat();
            assertThatThrownBy(() -> fx.service.addResident(flat, fx.member(), ResidentRelation.FAMILY, null))
                    .isInstanceOf(ValidationException.class);

            ResidentView owner = fx.service.addResident(flat, fx.member(), ResidentRelation.OWNER, null);
            ResidentView fam = fx.service.addResident(flat, fx.member(), ResidentRelation.FAMILY, owner.id());
            assertThat(fam.parentAssociationId()).isEqualTo(owner.id());
        }
    }

    @Nested
    @DisplayName("ending occupancy")
    class Ending {

        @Test
        @DisplayName("ending a tenancy stamps the end time and keeps the record; its family leaves too (Req 5.5, BR8)")
        void endTenancyKeepsHistory() {
            ResidentFixture fx = new ResidentFixture(MembershipRole.SOCIETY_ADMIN);
            UUID flat = fx.flat();
            ResidentView owner = fx.service.addResident(flat, fx.member(), ResidentRelation.OWNER, null);
            ResidentView tenant = fx.service.addResident(flat, fx.member(), ResidentRelation.TENANT, null);
            ResidentView fam = fx.service.addResident(flat, fx.member(), ResidentRelation.FAMILY, tenant.id());

            ResidentView ended = fx.service.endAssociation(flat, tenant.id());

            assertThat(ended.active()).isFalse();
            assertThat(ended.endAt()).isNotNull();
            assertThat(fx.store).hasSize(3);
            assertThat(fx.store.get(fam.id()).isActive()).isFalse();
            assertThat(fx.store.get(owner.id()).isActive()).isTrue();
            verify(fx.audit, times(2)).record(argThat((AuditEntry e) -> e.action().equals("RESIDENT_ASSOCIATION_ENDED")));

            List<ResidentView> history = fx.service.listFlatResidents(flat, true);
            assertThat(history).hasSize(3);
            assertThat(fx.service.listFlatResidents(flat, false)).extracting(ResidentView::id).containsExactly(owner.id());
        }

        @Test
        @DisplayName("an association cannot be ended twice")
        void endTwiceRejected() {
            ResidentFixture fx = new ResidentFixture(MembershipRole.SOCIETY_ADMIN);
            UUID flat = fx.flat();
            ResidentView t = fx.service.addResident(flat, fx.member(), ResidentRelation.TENANT, null);
            fx.service.endAssociation(flat, t.id());

            assertThatThrownBy(() -> fx.service.endAssociation(flat, t.id())).isInstanceOf(ValidationException.class);
        }

        @Test
        @DisplayName("a resident may end only family members of their own household")
        void residentEndsOwnFamilyOnly() {
            ResidentFixture fx = new ResidentFixture(MembershipRole.SOCIETY_ADMIN);
            UUID flat = fx.flat();
            UUID owner = fx.member();
            ResidentView ownerAssoc = fx.service.addResident(flat, owner, ResidentRelation.OWNER, null);
            ResidentView tenant = fx.service.addResident(flat, fx.member(), ResidentRelation.TENANT, null);
            ResidentView fam = fx.service.addResident(flat, fx.member(), ResidentRelation.FAMILY, ownerAssoc.id());

            fx.actingAs(MembershipRole.OWNER, owner);
            assertThatThrownBy(() -> fx.service.endAssociation(flat, tenant.id()))
                    .isInstanceOf(AuthorizationException.class);
            assertThat(fx.service.endAssociation(flat, fam.id()).active()).isFalse();
        }
    }

    @Nested
    @DisplayName("reads and occupancy")
    class Reads {

        @Test
        @DisplayName("flat occupancy reflects active associations only (Req 4.8)")
        void occupancy() {
            ResidentFixture fx = new ResidentFixture(MembershipRole.SOCIETY_ADMIN);
            UUID flat = fx.flat();
            assertThat(fx.occupancy.hasActiveResidents(flat)).isFalse();
            ResidentView t = fx.service.addResident(flat, fx.member(), ResidentRelation.TENANT, null);
            assertThat(fx.occupancy.hasActiveResidents(flat)).isTrue();
            fx.service.endAssociation(flat, t.id());
            assertThat(fx.occupancy.hasActiveResidents(flat)).isFalse();
        }

        @Test
        @DisplayName("the directory lists active residents of the society to a Society_Admin only")
        void directory() {
            ResidentFixture fx = new ResidentFixture(MembershipRole.SOCIETY_ADMIN);
            UUID flat = fx.flat();
            fx.service.addResident(flat, fx.member(), ResidentRelation.OWNER, null);
            ResidentView t = fx.service.addResident(flat, fx.member(), ResidentRelation.TENANT, null);
            fx.service.endAssociation(flat, t.id());

            PageResponse<ResidentView> page = fx.service.directory(null, 0, 20);
            assertThat(page.totalElements()).isEqualTo(1);
            assertThat(page.content().get(0).flatIdentifier()).isNotBlank();

            fx.actingAs(MembershipRole.OWNER, UUID.randomUUID());
            assertThatThrownBy(() -> fx.service.directory(null, 0, 20)).isInstanceOf(AuthorizationException.class);
        }

        @Test
        @DisplayName("a resident sees their own flat's residents, and another flat is not found")
        void residentReadsOwnFlat() {
            ResidentFixture fx = new ResidentFixture(MembershipRole.SOCIETY_ADMIN);
            UUID flat = fx.flat();
            UUID otherFlat = fx.flat();
            UUID owner = fx.member();
            fx.service.addResident(flat, owner, ResidentRelation.OWNER, null);

            fx.actingAs(MembershipRole.OWNER, owner);
            assertThat(fx.service.listFlatResidents(flat, false)).hasSize(1);
            assertThatThrownBy(() -> fx.service.listFlatResidents(otherFlat, false))
                    .isInstanceOf(NotFoundException.class);
        }
    }
}
