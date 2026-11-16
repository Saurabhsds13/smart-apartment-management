package com.societix.societyproperty.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.math.BigDecimal;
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
import com.societix.societyproperty.api.BuildingView;
import com.societix.societyproperty.api.FlatView;

/**
 * Buildings and flats: behaviour, authorization, and tenant isolation (tasks 15.1, 15.3;
 * Req 4.2-4.8, 1.7, 3.2, 3.3, 16.3).
 */
@DisplayName("PropertyStructureServiceImpl")
class PropertyStructureServiceImplTest {

    @Nested
    @DisplayName("buildings")
    class Buildings {

        @Test
        @DisplayName("a Society_Admin creates a building in their own society, and it is audited")
        void createBuilding() {
            PropertyFixture fx = new PropertyFixture(MembershipRole.SOCIETY_ADMIN);
            BuildingView b = fx.service.createBuilding("  Tower A  ", " North ");

            assertThat(b.name()).isEqualTo("Tower A");
            assertThat(b.wing()).isEqualTo("North");
            assertThat(fx.buildingStore.get(b.id()).getSocietyId()).isEqualTo(PropertyFixture.SOCIETY_A);
            verify(fx.audit).record(argThat((AuditEntry e) -> e.action().equals("BUILDING_CREATED")
                    && PropertyFixture.SOCIETY_A.equals(e.societyId())));
        }

        @Test
        @DisplayName("building names are unique per society, case-insensitively")
        void duplicateNameRejected() {
            PropertyFixture fx = new PropertyFixture(MembershipRole.SOCIETY_ADMIN);
            fx.service.createBuilding("Tower A", null);
            assertThatThrownBy(() -> fx.service.createBuilding("tower a", null))
                    .isInstanceOf(ValidationException.class);
            assertThat(fx.buildingStore).hasSize(1);
        }

        @Test
        @DisplayName("blank or over-long names are rejected (Req 4.2)")
        void nameLengthValidated() {
            PropertyFixture fx = new PropertyFixture(MembershipRole.SOCIETY_ADMIN);
            assertThatThrownBy(() -> fx.service.createBuilding("   ", null)).isInstanceOf(ValidationException.class);
            assertThatThrownBy(() -> fx.service.createBuilding("x".repeat(101), null))
                    .isInstanceOf(ValidationException.class);
            assertThat(fx.buildingStore).isEmpty();
        }

        @Test
        @DisplayName("a Facility_Manager may manage property structure (Permission Matrix)")
        void facilityManagerAllowed() {
            PropertyFixture fx = new PropertyFixture(MembershipRole.FACILITY_MANAGER);
            assertThat(fx.service.createBuilding("Tower B", null).id()).isNotNull();
        }

        @Test
        @DisplayName("roles without PROPERTY_STRUCTURE_MANAGE are denied and nothing changes (Req 3.3)")
        void unpermittedRolesDenied() {
            for (MembershipRole role : new MembershipRole[] {
                    MembershipRole.SECURITY_GUARD, MembershipRole.ACCOUNTANT, MembershipRole.OWNER,
                    MembershipRole.AUDITOR, MembershipRole.VENDOR}) {
                PropertyFixture fx = new PropertyFixture(role);
                assertThatThrownBy(() -> fx.service.createBuilding("Tower C", null))
                        .as(role.name()).isInstanceOf(AuthorizationException.class);
                assertThat(fx.buildingStore).isEmpty();
                verify(fx.audit, never()).record(any());
            }
        }

        @Test
        @DisplayName("any member of the society can read its buildings, with flat counts")
        void membersCanRead() {
            PropertyFixture fx = new PropertyFixture(MembershipRole.SOCIETY_ADMIN);
            BuildingView b = fx.service.createBuilding("Tower A", null);
            fx.service.createFlat(b.id(), "101", 1, null);
            fx.actingAs(MembershipRole.OWNER);

            var page = fx.service.listBuildings(null, 0, 20);
            assertThat(page.content()).singleElement().satisfies(v -> assertThat(v.flatCount()).isEqualTo(1));
        }

        @Test
        @DisplayName("another society's building is invisible: list excludes it, get is not-found (Req 1.7)")
        void foreignBuildingInvisible() {
            PropertyFixture fx = new PropertyFixture(MembershipRole.SOCIETY_ADMIN);
            Building foreign = fx.seedForeignBuilding("Their Tower");

            assertThat(fx.service.listBuildings(null, 0, 20).content()).isEmpty();
            assertThatThrownBy(() -> fx.service.getBuilding(foreign.getId())).isInstanceOf(NotFoundException.class);
            assertThatThrownBy(() -> fx.service.updateBuilding(foreign.getId(), "Mine now", null))
                    .isInstanceOf(NotFoundException.class);
            assertThatThrownBy(() -> fx.service.deleteBuilding(foreign.getId())).isInstanceOf(NotFoundException.class);
            assertThat(fx.buildingStore.get(foreign.getId()).getName()).isEqualTo("Their Tower");
        }

        @Test
        @DisplayName("a building with flats cannot be deleted; an empty one can")
        void deleteRestrictedWhileFlatsExist() {
            PropertyFixture fx = new PropertyFixture(MembershipRole.SOCIETY_ADMIN);
            BuildingView withFlats = fx.service.createBuilding("Tower A", null);
            fx.service.createFlat(withFlats.id(), "101", 1, null);
            BuildingView empty = fx.service.createBuilding("Tower B", null);

            assertThatThrownBy(() -> fx.service.deleteBuilding(withFlats.id())).isInstanceOf(ConflictException.class);
            fx.service.deleteBuilding(empty.id());
            assertThat(fx.buildingStore).containsOnlyKeys(withFlats.id());
        }
    }

    @Nested
    @DisplayName("flats")
    class Flats {

        @Test
        @DisplayName("a flat is created under a building of the same society (Req 4.3)")
        void createFlat() {
            PropertyFixture fx = new PropertyFixture(MembershipRole.SOCIETY_ADMIN);
            BuildingView b = fx.service.createBuilding("Tower A", null);
            FlatView f = fx.service.createFlat(b.id(), " A-101 ", 1, new BigDecimal("950.5"));

            assertThat(f.identifier()).isEqualTo("A-101");
            assertThat(f.buildingName()).isEqualTo("Tower A");
            assertThat(f.areaSqFt()).isEqualByComparingTo("950.50");
            assertThat(fx.flatStore.get(f.id()).getSocietyId()).isEqualTo(PropertyFixture.SOCIETY_A);
        }

        @Test
        @DisplayName("duplicate flat identifiers within a building are rejected; other buildings may reuse them (Req 4.4)")
        void duplicateIdentifierScopedToBuilding() {
            PropertyFixture fx = new PropertyFixture(MembershipRole.SOCIETY_ADMIN);
            BuildingView a = fx.service.createBuilding("Tower A", null);
            BuildingView b = fx.service.createBuilding("Tower B", null);
            fx.service.createFlat(a.id(), "101", 1, null);

            assertThatThrownBy(() -> fx.service.createFlat(a.id(), "101", 1, null))
                    .isInstanceOf(ValidationException.class);
            assertThat(fx.service.createFlat(b.id(), "101", 1, null).id()).isNotNull();
            assertThat(fx.flatStore).hasSize(2);
        }

        @Test
        @DisplayName("a flat cannot be created in another society's building (Req 4.7, 1.7)")
        void cannotCreateInForeignBuilding() {
            PropertyFixture fx = new PropertyFixture(MembershipRole.SOCIETY_ADMIN);
            Building foreign = fx.seedForeignBuilding("Their Tower");
            assertThatThrownBy(() -> fx.service.createFlat(foreign.getId(), "101", 1, null))
                    .isInstanceOf(NotFoundException.class);
            assertThat(fx.flatStore).isEmpty();
        }

        @Test
        @DisplayName("non-positive area is rejected")
        void nonPositiveAreaRejected() {
            PropertyFixture fx = new PropertyFixture(MembershipRole.SOCIETY_ADMIN);
            BuildingView b = fx.service.createBuilding("Tower A", null);
            assertThatThrownBy(() -> fx.service.createFlat(b.id(), "101", 1, BigDecimal.ZERO))
                    .isInstanceOf(ValidationException.class);
        }

        @Test
        @DisplayName("an out-of-range floor is a field validation error, and nothing is created")
        void floorRangeValidated() {
            PropertyFixture fx = new PropertyFixture(MembershipRole.SOCIETY_ADMIN);
            BuildingView b = fx.service.createBuilding("Tower A", null);
            assertThatThrownBy(() -> fx.service.createFlat(b.id(), "101", 301, null))
                    .isInstanceOfSatisfying(ValidationException.class,
                            e -> assertThat(e.getMessage()).contains("Floor"));
            assertThat(fx.flatStore).isEmpty();
        }

        @Test
        @DisplayName("a flat with active residents cannot be deleted (Req 4.8); an empty one can")
        void deleteRestrictedWhileOccupied() {
            PropertyFixture fx = new PropertyFixture(MembershipRole.SOCIETY_ADMIN);
            BuildingView b = fx.service.createBuilding("Tower A", null);
            FlatView occupied = fx.service.createFlat(b.id(), "101", 1, null);
            FlatView vacant = fx.service.createFlat(b.id(), "102", 1, null);
            fx.occupiedFlats.add(occupied.id());

            assertThatThrownBy(() -> fx.service.deleteFlat(occupied.id())).isInstanceOf(ValidationException.class);
            fx.service.deleteFlat(vacant.id());
            assertThat(fx.flatStore).containsOnlyKeys(occupied.id());
        }

        @Test
        @DisplayName("renaming a flat to an identifier already used in its building is rejected")
        void updateToDuplicateRejected() {
            PropertyFixture fx = new PropertyFixture(MembershipRole.SOCIETY_ADMIN);
            BuildingView b = fx.service.createBuilding("Tower A", null);
            fx.service.createFlat(b.id(), "101", 1, null);
            FlatView other = fx.service.createFlat(b.id(), "102", 1, null);
            assertThatThrownBy(() -> fx.service.updateFlat(other.id(), "101", 1, null))
                    .isInstanceOf(ValidationException.class);
            assertThat(fx.service.updateFlat(other.id(), "102A", 2, null).identifier()).isEqualTo("102A");
        }

        @Test
        @DisplayName("an unknown flat id is not-found")
        void unknownFlatNotFound() {
            PropertyFixture fx = new PropertyFixture(MembershipRole.SOCIETY_ADMIN);
            assertThatThrownBy(() -> fx.service.deleteFlat(UUID.randomUUID())).isInstanceOf(NotFoundException.class);
        }
    }

    @Nested
    @DisplayName("authorization and tenant isolation (task 15.3)")
    class Isolation {

        @Test
        @DisplayName("another society's flat cannot be read, modified or deleted, and stays unchanged (Req 4.7, 1.7)")
        void foreignFlatUntouchable() {
            PropertyFixture fx = new PropertyFixture(MembershipRole.SOCIETY_ADMIN);
            Flat foreign = fx.seedForeignFlat("B-101");

            assertThat(fx.service.findFlat(foreign.getId())).isEmpty();
            assertThatThrownBy(() -> fx.service.listFlats(foreign.getBuildingId(), null, 0, 20))
                    .isInstanceOf(NotFoundException.class);
            assertThatThrownBy(() -> fx.service.updateFlat(foreign.getId(), "Mine", 2, BigDecimal.TEN))
                    .isInstanceOf(NotFoundException.class);
            assertThatThrownBy(() -> fx.service.deleteFlat(foreign.getId())).isInstanceOf(NotFoundException.class);

            Flat stored = fx.flatStore.get(foreign.getId());
            assertThat(stored).isNotNull();
            assertThat(stored.getIdentifier()).isEqualTo("B-101");
            assertThat(stored.getSocietyId()).isEqualTo(PropertyFixture.SOCIETY_B);
            verify(fx.audit, never()).record(any());
        }

        @Test
        @DisplayName("a foreign flat's identifier does not collide with an own-society flat (Req 4.4 scoped per society)")
        void foreignIdentifierDoesNotCollide() {
            PropertyFixture fx = new PropertyFixture(MembershipRole.SOCIETY_ADMIN);
            fx.seedForeignFlat("101");
            BuildingView own = fx.service.createBuilding("Tower A", null);
            assertThat(fx.service.createFlat(own.id(), "101", 1, null).id()).isNotNull();
        }

        @Test
        @DisplayName("roles without PROPERTY_STRUCTURE_MANAGE cannot update or delete buildings or flats (Req 3.3)")
        void unpermittedRolesCannotModify() {
            for (MembershipRole role : new MembershipRole[] {
                    MembershipRole.SECURITY_GUARD, MembershipRole.ACCOUNTANT, MembershipRole.OWNER,
                    MembershipRole.AUDITOR, MembershipRole.VENDOR}) {
                PropertyFixture fx = new PropertyFixture(MembershipRole.SOCIETY_ADMIN);
                BuildingView b = fx.service.createBuilding("Tower A", null);
                FlatView f = fx.service.createFlat(b.id(), "101", 1, null);
                fx.actingAs(role);
                org.mockito.Mockito.clearInvocations(fx.audit);

                assertThatThrownBy(() -> fx.service.updateBuilding(b.id(), "Renamed", null))
                        .as(role.name()).isInstanceOf(AuthorizationException.class);
                assertThatThrownBy(() -> fx.service.deleteBuilding(b.id()))
                        .as(role.name()).isInstanceOf(AuthorizationException.class);
                assertThatThrownBy(() -> fx.service.createFlat(b.id(), "102", 1, null))
                        .as(role.name()).isInstanceOf(AuthorizationException.class);
                assertThatThrownBy(() -> fx.service.updateFlat(f.id(), "999", 9, null))
                        .as(role.name()).isInstanceOf(AuthorizationException.class);
                assertThatThrownBy(() -> fx.service.deleteFlat(f.id()))
                        .as(role.name()).isInstanceOf(AuthorizationException.class);

                assertThat(fx.buildingStore.get(b.id()).getName()).as(role.name()).isEqualTo("Tower A");
                assertThat(fx.flatStore).as(role.name()).containsOnlyKeys(f.id());
                assertThat(fx.flatStore.get(f.id()).getIdentifier()).as(role.name()).isEqualTo("101");
                verify(fx.audit, never()).record(any());
            }
        }

        @Test
        @DisplayName("a rejected delete of an occupied flat leaves it in place and writes no deletion audit (Req 4.8)")
        void occupiedDeleteHasNoSideEffects() {
            PropertyFixture fx = new PropertyFixture(MembershipRole.SOCIETY_ADMIN);
            BuildingView b = fx.service.createBuilding("Tower A", null);
            FlatView f = fx.service.createFlat(b.id(), "101", 1, null);
            fx.occupiedFlats.add(f.id());

            assertThatThrownBy(() -> fx.service.deleteFlat(f.id())).isInstanceOf(ValidationException.class);
            assertThat(fx.flatStore).containsKey(f.id());
            verify(fx.audit, never()).record(argThat((AuditEntry e) -> e.action().contains("DELETED")));
        }
    }
}
