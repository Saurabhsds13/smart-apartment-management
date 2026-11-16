package com.societix.resident.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import com.societix.authorization.api.AuthorizationException;
import com.societix.common.api.NotFoundException;
import com.societix.common.api.ValidationException;
import com.societix.identity.api.MembershipRole;
import com.societix.resident.api.ResidentRelation;
import com.societix.resident.api.ResidentView;

/**
 * Authorization and tenant-isolation guarantees for resident associations (task 16.3;
 * Req 5.4, 5.5, 5.7). Complements {@link ResidentServiceImplTest} with the cases it does not cover.
 */
@DisplayName("Resident authorization and tenant isolation")
class ResidentIsolationTest {

    private static final OffsetDateTime EARLIER = OffsetDateTime.of(2024, 6, 1, 9, 0, 0, 0, ZoneOffset.UTC);

    /** Seeds an association owned by another society directly in the store (as if created there). */
    private static ResidentAssociation seedForeign(ResidentFixture fx, UUID foreignFlat) {
        ResidentAssociation a = new ResidentAssociation(ResidentFixture.SOCIETY_B, foreignFlat,
                fx.memberOf(ResidentFixture.SOCIETY_B), ResidentRelation.OWNER, null, EARLIER);
        fx.store.put(a.getId(), a);
        return a;
    }

    private static void assertNoDeletes(ResidentFixture fx) {
        assertThat(mockingDetails(fx.repo).getInvocations())
                .noneMatch(inv -> inv.getMethod().getName().startsWith("delete"));
    }

    @Nested
    @DisplayName("cross-tenant flats and associations (Req 5.4)")
    class CrossTenant {

        @Test
        @DisplayName("a foreign flat cannot be listed, even with history")
        void foreignFlatNotListed() {
            ResidentFixture fx = new ResidentFixture(MembershipRole.SOCIETY_ADMIN);
            UUID foreignFlat = fx.flatIn(ResidentFixture.SOCIETY_B);
            seedForeign(fx, foreignFlat);

            assertThatThrownBy(() -> fx.service.listFlatResidents(foreignFlat, true))
                    .isInstanceOf(NotFoundException.class);
            assertThatThrownBy(() -> fx.service.listFlatResidents(foreignFlat, false))
                    .isInstanceOf(NotFoundException.class);
        }

        @Test
        @DisplayName("ending an association on a foreign flat is not found; nothing is written or audited")
        void foreignFlatEndNotFound() {
            ResidentFixture fx = new ResidentFixture(MembershipRole.SOCIETY_ADMIN);
            UUID foreignFlat = fx.flatIn(ResidentFixture.SOCIETY_B);
            ResidentAssociation foreign = seedForeign(fx, foreignFlat);

            assertThatThrownBy(() -> fx.service.endAssociation(foreignFlat, foreign.getId()))
                    .isInstanceOf(NotFoundException.class);
            assertThat(foreign.isActive()).isTrue();
            verify(fx.repo, never()).saveAndFlush(any());
            verify(fx.audit, never()).record(any());
        }

        @Test
        @DisplayName("a foreign association id cannot be ended through a flat of the actor's society")
        void foreignAssociationThroughOwnFlat() {
            ResidentFixture fx = new ResidentFixture(MembershipRole.SOCIETY_ADMIN);
            UUID ownFlat = fx.flat();
            ResidentAssociation foreign = seedForeign(fx, fx.flatIn(ResidentFixture.SOCIETY_B));

            assertThatThrownBy(() -> fx.service.endAssociation(ownFlat, foreign.getId()))
                    .isInstanceOf(NotFoundException.class);
            assertThat(foreign.isActive()).isTrue();
            verify(fx.repo, never()).saveAndFlush(any());
            verify(fx.audit, never()).record(any());
        }

        @Test
        @DisplayName("an association of one flat cannot be ended through another flat")
        void associationOfOtherFlat() {
            ResidentFixture fx = new ResidentFixture(MembershipRole.SOCIETY_ADMIN);
            UUID flat = fx.flat();
            UUID otherFlat = fx.flat();
            ResidentView owner = fx.service.addResident(flat, fx.member(), ResidentRelation.OWNER, null);

            assertThatThrownBy(() -> fx.service.endAssociation(otherFlat, owner.id()))
                    .isInstanceOf(NotFoundException.class);
            assertThat(fx.store.get(owner.id()).isActive()).isTrue();
        }

        @Test
        @DisplayName("tenants and family cannot be assigned to a foreign flat; nothing is written or audited")
        void foreignFlatAssignments() {
            ResidentFixture fx = new ResidentFixture(MembershipRole.SOCIETY_ADMIN);
            UUID foreignFlat = fx.flatIn(ResidentFixture.SOCIETY_B);
            ResidentAssociation foreignOwner = seedForeign(fx, foreignFlat);

            assertThatThrownBy(() -> fx.service.addResident(foreignFlat, fx.member(), ResidentRelation.TENANT, null))
                    .isInstanceOf(NotFoundException.class);
            assertThatThrownBy(() -> fx.service.addResident(
                    foreignFlat, fx.member(), ResidentRelation.FAMILY, foreignOwner.getId()))
                    .isInstanceOf(NotFoundException.class);
            assertThat(fx.store).hasSize(1);
            verify(fx.repo, never()).saveAndFlush(any());
            verify(fx.audit, never()).record(any());
        }

        @Test
        @DisplayName("a resident cannot add family to a foreign flat")
        void residentFamilyOnForeignFlat() {
            ResidentFixture fx = new ResidentFixture(MembershipRole.OWNER);
            UUID foreignFlat = fx.flatIn(ResidentFixture.SOCIETY_B);
            seedForeign(fx, foreignFlat);

            assertThatThrownBy(() -> fx.service.addResident(foreignFlat, fx.member(), ResidentRelation.FAMILY, null))
                    .isInstanceOf(NotFoundException.class);
            assertThat(fx.store).hasSize(1);
            verify(fx.audit, never()).record(any());
        }

        @Test
        @DisplayName("a member of another society only cannot be associated, in any relation")
        void foreignMemberRejected() {
            ResidentFixture fx = new ResidentFixture(MembershipRole.SOCIETY_ADMIN);
            UUID flat = fx.flat();
            ResidentView owner = fx.service.addResident(flat, fx.member(), ResidentRelation.OWNER, null);
            UUID outsider = fx.memberOf(ResidentFixture.SOCIETY_B);

            assertThatThrownBy(() -> fx.service.addResident(flat, outsider, ResidentRelation.TENANT, null))
                    .isInstanceOf(ValidationException.class);
            assertThatThrownBy(() -> fx.service.addResident(flat, outsider, ResidentRelation.FAMILY, owner.id()))
                    .isInstanceOf(ValidationException.class);
            assertThat(fx.store).hasSize(1);
        }

        @Test
        @DisplayName("an admin cannot attach family to another society's association")
        void foreignParentRejected() {
            ResidentFixture fx = new ResidentFixture(MembershipRole.SOCIETY_ADMIN);
            UUID flat = fx.flat();
            ResidentAssociation foreign = seedForeign(fx, fx.flatIn(ResidentFixture.SOCIETY_B));

            assertThatThrownBy(() -> fx.service.addResident(flat, fx.member(), ResidentRelation.FAMILY, foreign.getId()))
                    .isInstanceOf(ValidationException.class);
            assertThat(fx.store).hasSize(1);
            verify(fx.audit, never()).record(any());
        }
    }

    @Nested
    @DisplayName("adding family requires an active owner/tenant household (Req 5.7)")
    class FamilyAuthorization {

        @Test
        @DisplayName("an owner/tenant with no association at all on the flat is denied and nothing is written")
        void noAssociationDenied() {
            for (MembershipRole role : new MembershipRole[] {MembershipRole.OWNER, MembershipRole.TENANT_RESIDENT}) {
                ResidentFixture fx = new ResidentFixture(role);
                UUID flat = fx.flat();
                fx.actorIsMember();

                assertThatThrownBy(() -> fx.service.addResident(flat, fx.member(), ResidentRelation.FAMILY, null))
                        .as(role.name()).isInstanceOf(AuthorizationException.class);
                assertThat(fx.store).as(role.name()).isEmpty();
                verify(fx.audit, never()).record(any());
            }
        }

        @Test
        @DisplayName("a family member of the flat cannot add further family")
        void familyMemberCannotAddFamily() {
            ResidentFixture fx = new ResidentFixture(MembershipRole.SOCIETY_ADMIN);
            UUID flat = fx.flat();
            ResidentView owner = fx.service.addResident(flat, fx.member(), ResidentRelation.OWNER, null);
            UUID famUser = fx.member();
            fx.service.addResident(flat, famUser, ResidentRelation.FAMILY, owner.id());

            // As a FAMILY_MEMBER role: no FAMILY_MEMBER_MANAGE permission at all.
            fx.actingAs(MembershipRole.FAMILY_MEMBER, famUser);
            assertThatThrownBy(() -> fx.service.addResident(flat, fx.member(), ResidentRelation.FAMILY, null))
                    .isInstanceOf(AuthorizationException.class);
            // Even holding an OWNER role elsewhere, a FAMILY association is not a household.
            fx.actingAs(MembershipRole.OWNER, famUser);
            assertThatThrownBy(() -> fx.service.addResident(flat, fx.member(), ResidentRelation.FAMILY, owner.id()))
                    .isInstanceOf(AuthorizationException.class);
            assertThat(fx.store).hasSize(2);
        }

        @Test
        @DisplayName("roles without RESIDENT_MANAGE or FAMILY_MEMBER_MANAGE cannot add family")
        void unpermittedRolesDenied() {
            for (MembershipRole role : new MembershipRole[] {
                    MembershipRole.FACILITY_MANAGER, MembershipRole.ACCOUNTANT,
                    MembershipRole.AUDITOR, MembershipRole.FAMILY_MEMBER}) {
                ResidentFixture fx = new ResidentFixture(MembershipRole.SOCIETY_ADMIN);
                UUID flat = fx.flat();
                ResidentView owner = fx.service.addResident(flat, fx.member(), ResidentRelation.OWNER, null);

                fx.actingAs(role, fx.member());
                assertThatThrownBy(() -> fx.service.addResident(flat, fx.member(), ResidentRelation.FAMILY, owner.id()))
                        .as(role.name()).isInstanceOf(AuthorizationException.class);
                assertThat(fx.store).as(role.name()).hasSize(1);
            }
        }

        @Test
        @DisplayName("an owner whose association has ended can no longer add family")
        void endedOwnerDenied() {
            ResidentFixture fx = new ResidentFixture(MembershipRole.SOCIETY_ADMIN);
            UUID flat = fx.flat();
            UUID ownerUser = fx.member();
            ResidentView owner = fx.service.addResident(flat, ownerUser, ResidentRelation.OWNER, null);
            fx.service.endAssociation(flat, owner.id());

            fx.actingAs(MembershipRole.OWNER, ownerUser);
            assertThatThrownBy(() -> fx.service.addResident(flat, fx.member(), ResidentRelation.FAMILY, null))
                    .isInstanceOf(AuthorizationException.class);
            assertThatThrownBy(() -> fx.service.addResident(flat, fx.member(), ResidentRelation.FAMILY, owner.id()))
                    .isInstanceOf(AuthorizationException.class);
            assertThat(fx.store).hasSize(1);
        }

        @Test
        @DisplayName("an owner naming their own association on another flat is rejected")
        void ownerNamesOtherFlatHousehold() {
            ResidentFixture fx = new ResidentFixture(MembershipRole.SOCIETY_ADMIN);
            UUID flat = fx.flat();
            UUID otherFlat = fx.flat();
            UUID ownerUser = fx.member();
            fx.service.addResident(flat, ownerUser, ResidentRelation.OWNER, null);
            ResidentView elsewhere = fx.service.addResident(otherFlat, ownerUser, ResidentRelation.OWNER, null);

            fx.actingAs(MembershipRole.OWNER, ownerUser);
            assertThatThrownBy(() -> fx.service.addResident(flat, fx.member(), ResidentRelation.FAMILY, elsewhere.id()))
                    .isInstanceOf(AuthorizationException.class);
            assertThat(fx.store).hasSize(2);
        }

        @Test
        @DisplayName("an admin naming another flat's household, a family row, or an ended household is rejected")
        void adminInvalidParents() {
            ResidentFixture fx = new ResidentFixture(MembershipRole.SOCIETY_ADMIN);
            UUID flat = fx.flat();
            UUID otherFlat = fx.flat();
            ResidentView owner = fx.service.addResident(flat, fx.member(), ResidentRelation.OWNER, null);
            ResidentView otherOwner = fx.service.addResident(otherFlat, fx.member(), ResidentRelation.OWNER, null);
            ResidentView fam = fx.service.addResident(flat, fx.member(), ResidentRelation.FAMILY, owner.id());
            ResidentView tenant = fx.service.addResident(flat, fx.member(), ResidentRelation.TENANT, null);
            fx.service.endAssociation(flat, tenant.id());
            int before = fx.store.size();

            for (UUID badParent : List.of(otherOwner.id(), fam.id(), tenant.id(), UUID.randomUUID())) {
                assertThatThrownBy(() -> fx.service.addResident(flat, fx.member(), ResidentRelation.FAMILY, badParent))
                        .isInstanceOf(ValidationException.class);
            }
            assertThat(fx.store).hasSize(before);
        }
    }

    @Nested
    @DisplayName("ended associations are retained (Req 5.5)")
    class History {

        @Test
        @DisplayName("ending an owner also ends its family; every row stays with endAt set and none is deleted")
        void endingOwnerEndsFamilyKeepsHistory() {
            ResidentFixture fx = new ResidentFixture(MembershipRole.SOCIETY_ADMIN);
            UUID flat = fx.flat();
            ResidentView owner = fx.service.addResident(flat, fx.member(), ResidentRelation.OWNER, null);
            ResidentView fam1 = fx.service.addResident(flat, fx.member(), ResidentRelation.FAMILY, owner.id());
            ResidentView fam2 = fx.service.addResident(flat, fx.member(), ResidentRelation.FAMILY, owner.id());
            ResidentView tenant = fx.service.addResident(flat, fx.member(), ResidentRelation.TENANT, null);
            ResidentView tenantFam = fx.service.addResident(flat, fx.member(), ResidentRelation.FAMILY, tenant.id());

            ResidentView ended = fx.service.endAssociation(flat, owner.id());

            assertThat(ended.endAt()).isNotNull();
            assertThat(fx.store).hasSize(5);
            for (UUID id : List.of(owner.id(), fam1.id(), fam2.id())) {
                assertThat(fx.store.get(id).isActive()).isFalse();
                assertThat(fx.store.get(id).getEndAt()).isEqualTo(ended.endAt());
            }
            assertThat(fx.store.get(tenant.id()).isActive()).isTrue();
            assertThat(fx.store.get(tenantFam.id()).isActive()).isTrue();

            List<ResidentView> history = fx.service.listFlatResidents(flat, true);
            assertThat(history).hasSize(5);
            assertThat(history).filteredOn(v -> !v.active())
                    .extracting(ResidentView::id)
                    .containsExactlyInAnyOrder(owner.id(), fam1.id(), fam2.id());
            assertThat(history).filteredOn(v -> !v.active()).allSatisfy(v -> assertThat(v.endAt()).isNotNull());
            assertThat(history).filteredOn(ResidentView::active).allSatisfy(v -> assertThat(v.endAt()).isNull());
            // Active rows are listed first.
            assertThat(history.subList(0, 2)).allMatch(ResidentView::active);
            assertThat(fx.service.listFlatResidents(flat, false)).extracting(ResidentView::id)
                    .containsExactlyInAnyOrder(tenant.id(), tenantFam.id());
            assertNoDeletes(fx);
        }

        @Test
        @DisplayName("successive tenancies accumulate as history and never replace each other")
        void successiveTenanciesRetained() {
            ResidentFixture fx = new ResidentFixture(MembershipRole.SOCIETY_ADMIN);
            UUID flat = fx.flat();
            for (int i = 0; i < 3; i++) {
                ResidentView t = fx.service.addResident(flat, fx.member(), ResidentRelation.TENANT, null);
                fx.service.endAssociation(flat, t.id());
            }

            List<ResidentView> history = fx.service.listFlatResidents(flat, true);
            assertThat(history).hasSize(3).allSatisfy(v -> {
                assertThat(v.active()).isFalse();
                assertThat(v.endAt()).isNotNull();
                assertThat(v.relation()).isEqualTo(ResidentRelation.TENANT);
            });
            assertThat(fx.service.listFlatResidents(flat, false)).isEmpty();
            assertNoDeletes(fx);
        }

        @Test
        @DisplayName("a denied end attempt leaves the association active and unaudited")
        void deniedEndChangesNothing() {
            ResidentFixture fx = new ResidentFixture(MembershipRole.SOCIETY_ADMIN);
            UUID flat = fx.flat();
            ResidentView owner = fx.service.addResident(flat, fx.member(), ResidentRelation.OWNER, null);

            for (MembershipRole role : new MembershipRole[] {
                    MembershipRole.FACILITY_MANAGER, MembershipRole.ACCOUNTANT,
                    MembershipRole.AUDITOR, MembershipRole.FAMILY_MEMBER, MembershipRole.TENANT_RESIDENT}) {
                fx.actingAs(role, fx.member());
                assertThatThrownBy(() -> fx.service.endAssociation(flat, owner.id()))
                        .as(role.name()).isInstanceOf(AuthorizationException.class);
            }
            assertThat(fx.store.get(owner.id()).isActive()).isTrue();
            verify(fx.audit, org.mockito.Mockito.times(1)).record(any()); // only the original association
        }
    }

    @Nested
    @DisplayName("directory access")
    class Directory {

        @Test
        @DisplayName("roles without RESIDENT_MANAGE are denied directory access")
        void directoryDenied() {
            for (MembershipRole role : new MembershipRole[] {
                    MembershipRole.OWNER, MembershipRole.TENANT_RESIDENT, MembershipRole.FAMILY_MEMBER,
                    MembershipRole.FACILITY_MANAGER, MembershipRole.ACCOUNTANT, MembershipRole.AUDITOR}) {
                ResidentFixture fx = new ResidentFixture(role);
                assertThatThrownBy(() -> fx.service.directory(null, 0, 20))
                        .as(role.name()).isInstanceOf(AuthorizationException.class);
                assertThatThrownBy(() -> fx.service.directory("person", 0, 20))
                        .as(role.name()).isInstanceOf(AuthorizationException.class);
            }
        }

        @Test
        @DisplayName("the directory never shows another society's residents")
        void directoryIsolated() {
            ResidentFixture fx = new ResidentFixture(MembershipRole.SOCIETY_ADMIN);
            seedForeign(fx, fx.flatIn(ResidentFixture.SOCIETY_B));
            ResidentView own = fx.service.addResident(fx.flat(), fx.member(), ResidentRelation.OWNER, null);

            assertThat(fx.service.directory(null, 0, 20).content())
                    .extracting(ResidentView::id).containsExactly(own.id());
        }
    }
}
