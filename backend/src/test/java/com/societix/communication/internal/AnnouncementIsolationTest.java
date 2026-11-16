package com.societix.communication.internal;

import static com.societix.communication.internal.AnnouncementFixture.SOCIETY_A;
import static com.societix.communication.internal.AnnouncementFixture.SOCIETY_B;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import com.societix.authorization.api.AuthorizationException;
import com.societix.authorization.api.Permission;
import com.societix.authorization.api.PermissionMatrix;
import com.societix.authorization.api.PermissionScope;
import com.societix.common.api.ApiFieldError;
import com.societix.common.api.NotFoundException;
import com.societix.common.api.ValidationException;
import com.societix.communication.api.AnnouncementTargetType;
import com.societix.communication.api.AnnouncementView;
import com.societix.identity.api.MembershipRole;

/**
 * Authorization and tenant isolation of announcements (task 19.3; Req 6.5, 6.6, 6.7, 3.2, 3.3, 1.7).
 * Complements {@link AnnouncementServiceImplTest}; decisions come from the real Permission Matrix.
 */
@DisplayName("Announcement authorization and tenant isolation")
class AnnouncementIsolationTest {

    private final AnnouncementFixture fx = new AnnouncementFixture(MembershipRole.SOCIETY_ADMIN);

    // ------------------------------------------------------------------ who may publish

    @ParameterizedTest(name = "{0}")
    @EnumSource(MembershipRole.class)
    @DisplayName("every role publishes exactly when the Permission Matrix grants ANNOUNCEMENT_PUBLISH; a denial creates nothing")
    void publishFollowsMatrix(MembershipRole role) {
        UUID b = fx.building(SOCIETY_A);
        UUID f = fx.flat(b);
        fx.resident(f);
        fx.actingAs(role, UUID.randomUUID());

        if (PermissionMatrix.isPermitted(role, Permission.ANNOUNCEMENT_PUBLISH)) {
            fx.service.publish("Society", "", null, null);
            fx.service.publish("Building", "", AnnouncementTargetType.BUILDING, b);
            fx.service.publish("Flat", "", AnnouncementTargetType.FLAT, f);
            assertThat(fx.store).hasSize(3);
            assertThat(fx.sent).hasSize(3);
        } else {
            assertThatThrownBy(() -> fx.service.publish("Society", "", null, null))
                    .isInstanceOf(AuthorizationException.class);
            assertThatThrownBy(() -> fx.service.publish("Building", "", AnnouncementTargetType.BUILDING, b))
                    .isInstanceOf(AuthorizationException.class);
            assertThatThrownBy(() -> fx.service.publish("Flat", "", AnnouncementTargetType.FLAT, f))
                    .isInstanceOf(AuthorizationException.class);
            assertNothingCreated();
        }
    }

    @Test
    @DisplayName("only Society_Admin and Facility_Manager hold ANNOUNCEMENT_PUBLISH in the matrix")
    void publisherSet() {
        assertThat(List.of(MembershipRole.values()))
                .filteredOn(r -> PermissionMatrix.isPermitted(r, Permission.ANNOUNCEMENT_PUBLISH))
                .containsExactlyInAnyOrder(MembershipRole.SOCIETY_ADMIN, MembershipRole.FACILITY_MANAGER);
    }

    // ------------------------------------------------------------------ targets outside Tenant_Context

    @ParameterizedTest(name = "{0}")
    @EnumSource(value = MembershipRole.class, names = {"SOCIETY_ADMIN", "FACILITY_MANAGER"})
    @DisplayName("a publisher cannot target another society's building or flat; nothing is created (Req 6.6)")
    void foreignTargetsRejected(MembershipRole publisher) {
        UUID foreignBuilding = fx.building(SOCIETY_B);
        UUID foreignFlat = fx.flat(foreignBuilding);
        fx.resident(foreignFlat);
        fx.resident(fx.flat(fx.building(SOCIETY_A)));
        fx.actingAs(publisher, UUID.randomUUID(), SOCIETY_A);

        assertTargetRejected(() -> fx.service.publish("t", "", AnnouncementTargetType.BUILDING, foreignBuilding));
        assertTargetRejected(() -> fx.service.publish("t", "", AnnouncementTargetType.FLAT, foreignFlat));
        assertNothingCreated();
    }

    @Test
    @DisplayName("the same building is a valid target in its own society and rejected from the other (Req 6.6)")
    void targetValidityDependsOnTenantContext() {
        UUID buildingOfA = fx.building(SOCIETY_A);
        UUID residentOfA = fx.resident(fx.flat(buildingOfA));

        fx.actingAs(MembershipRole.SOCIETY_ADMIN, UUID.randomUUID(), SOCIETY_B);
        assertTargetRejected(() -> fx.service.publish("t", "", AnnouncementTargetType.BUILDING, buildingOfA));
        assertNothingCreated();

        fx.actingAs(MembershipRole.SOCIETY_ADMIN, UUID.randomUUID(), SOCIETY_A);
        AnnouncementView v = fx.service.publish("t", "", AnnouncementTargetType.BUILDING, buildingOfA);
        assertThat(fx.store.get(v.id()).getSocietyId()).isEqualTo(SOCIETY_A);
        assertThat(fx.recipients()).containsExactly(residentOfA);
    }

    // ------------------------------------------------------------------ cross-tenant visibility

    @Test
    @DisplayName("an actor of society B neither lists nor gets society A's announcements (Req 6.7, 1.7)")
    void otherSocietyCannotSee() {
        UUID f = fx.flat(fx.building(SOCIETY_A));
        UUID wide = fx.service.publish("A wide", "", null, null).id();
        UUID flatOnly = fx.service.publish("A flat", "", AnnouncementTargetType.FLAT, f).id();
        fx.actingAs(MembershipRole.SOCIETY_ADMIN, UUID.randomUUID(), SOCIETY_B);
        UUID own = fx.service.publish("B wide", "", null, null).id();

        assertThat(ids(fx.service.list(0, 20).content())).containsExactly(own);
        assertThatThrownBy(() -> fx.service.get(wide)).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> fx.service.get(flatOnly)).isInstanceOf(NotFoundException.class);

        fx.actingAs(MembershipRole.OWNER, UUID.randomUUID(), SOCIETY_B);
        assertThat(ids(fx.service.list(0, 20).content())).containsExactly(own);
        assertThatThrownBy(() -> fx.service.get(wide)).isInstanceOf(NotFoundException.class);
    }

    @Test
    @DisplayName("a user resident in society A, acting in society B, does not see A's flat announcement there")
    void residencyDoesNotLeakAcrossSocieties() {
        UUID flatOfA = fx.flat(fx.building(SOCIETY_A));
        UUID user = fx.resident(flatOfA);
        UUID aFlat = fx.service.publish("A flat", "", AnnouncementTargetType.FLAT, flatOfA).id();
        fx.actingAs(MembershipRole.SOCIETY_ADMIN, UUID.randomUUID(), SOCIETY_B);
        UUID bWide = fx.service.publish("B wide", "", null, null).id();

        fx.actingAs(MembershipRole.OWNER, user, SOCIETY_B);
        assertThat(ids(fx.service.list(0, 20).content())).containsExactly(bWide);
        assertThatThrownBy(() -> fx.service.get(aFlat)).isInstanceOf(NotFoundException.class);

        fx.actingAs(MembershipRole.OWNER, user, SOCIETY_A);
        assertThat(fx.service.get(aFlat).id()).isEqualTo(aFlat);
    }

    // ------------------------------------------------------------------ in-society target scope

    @ParameterizedTest(name = "{0}")
    @EnumSource(value = MembershipRole.class, names = {"OWNER", "TENANT_RESIDENT", "FAMILY_MEMBER"})
    @DisplayName("each flat-scoped role sees society-wide, own-building and own-flat announcements only (Req 6.5, 6.7)")
    void residentScope(MembershipRole role) {
        UUID myBuilding = fx.building(SOCIETY_A);
        UUID otherBuilding = fx.building(SOCIETY_A);
        UUID myFlat = fx.flat(myBuilding);
        UUID neighbourFlat = fx.flat(myBuilding);
        UUID farFlat = fx.flat(otherBuilding);
        UUID me = fx.resident(myFlat);

        UUID wide = fx.service.publish("All", "", null, null).id();
        UUID block = fx.service.publish("Block", "", AnnouncementTargetType.BUILDING, myBuilding).id();
        UUID mine = fx.service.publish("Mine", "", AnnouncementTargetType.FLAT, myFlat).id();
        UUID neighbour = fx.service.publish("Neighbour", "", AnnouncementTargetType.FLAT, neighbourFlat).id();
        UUID otherBlock = fx.service.publish("Other block", "", AnnouncementTargetType.BUILDING, otherBuilding).id();
        UUID far = fx.service.publish("Far", "", AnnouncementTargetType.FLAT, farFlat).id();

        fx.actingAs(role, me);

        assertThat(ids(fx.service.list(0, 20).content())).containsExactlyInAnyOrder(wide, block, mine);
        for (UUID visible : List.of(wide, block, mine)) {
            assertThat(fx.service.get(visible).id()).isEqualTo(visible);
        }
        for (UUID hidden : List.of(neighbour, otherBlock, far)) {
            assertThatThrownBy(() -> fx.service.get(hidden)).isInstanceOf(NotFoundException.class);
        }
    }

    @Test
    @DisplayName("a resident whose association ended no longer sees flat or building announcements (Req 6.5, 6.7)")
    void endedAssociationLosesScope() {
        UUID b = fx.building(SOCIETY_A);
        UUID f = fx.flat(b);
        UUID me = fx.resident(f);
        UUID wide = fx.service.publish("All", "", null, null).id();
        UUID block = fx.service.publish("Block", "", AnnouncementTargetType.BUILDING, b).id();
        UUID mine = fx.service.publish("Mine", "", AnnouncementTargetType.FLAT, f).id();

        fx.actingAs(MembershipRole.TENANT_RESIDENT, me);
        assertThat(ids(fx.service.list(0, 20).content())).containsExactlyInAnyOrder(wide, block, mine);

        fx.occupants.get(f).remove(me); // move-out: association no longer active

        assertThat(ids(fx.service.list(0, 20).content())).containsExactly(wide);
        assertThatThrownBy(() -> fx.service.get(block)).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> fx.service.get(mine)).isInstanceOf(NotFoundException.class);
    }

    @Test
    @DisplayName("the Auditor's assigned scope sees society-wide announcements but none aimed at buildings or flats")
    void auditorAssignedScope() {
        assertThat(PermissionMatrix.scopeFor(MembershipRole.AUDITOR, Permission.ANNOUNCEMENT_VIEW))
                .isEqualTo(PermissionScope.ASSIGNED);
        UUID b = fx.building(SOCIETY_A);
        UUID f = fx.flat(b);
        UUID wide = fx.service.publish("All", "", null, null).id();
        UUID block = fx.service.publish("Block", "", AnnouncementTargetType.BUILDING, b).id();
        UUID flat = fx.service.publish("Flat", "", AnnouncementTargetType.FLAT, f).id();

        fx.actingAs(MembershipRole.AUDITOR, UUID.randomUUID());

        assertThat(ids(fx.service.list(0, 20).content())).containsExactly(wide);
        assertThatThrownBy(() -> fx.service.get(block)).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> fx.service.get(flat)).isInstanceOf(NotFoundException.class);
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(MembershipRole.class)
    @DisplayName("roles without ANNOUNCEMENT_VIEW can neither list nor get; society-scoped roles see every target")
    void viewFollowsMatrix(MembershipRole role) {
        UUID b = fx.building(SOCIETY_A);
        UUID f = fx.flat(b);
        UUID wide = fx.service.publish("All", "", null, null).id();
        UUID block = fx.service.publish("Block", "", AnnouncementTargetType.BUILDING, b).id();
        UUID flat = fx.service.publish("Flat", "", AnnouncementTargetType.FLAT, f).id();

        fx.actingAs(role, UUID.randomUUID());
        PermissionScope scope = PermissionMatrix.scopeFor(role, Permission.ANNOUNCEMENT_VIEW);

        if (scope == PermissionScope.NONE) {
            assertThatThrownBy(() -> fx.service.list(0, 20)).isInstanceOf(AuthorizationException.class);
            assertThatThrownBy(() -> fx.service.get(wide)).isInstanceOf(AuthorizationException.class);
        } else if (scope == PermissionScope.SOCIETY) {
            assertThat(ids(fx.service.list(0, 20).content())).containsExactlyInAnyOrder(wide, block, flat);
            assertThat(fx.service.get(flat).id()).isEqualTo(flat);
        } else {
            // FLAT / ASSIGNED with no active association: society-wide only.
            assertThat(ids(fx.service.list(0, 20).content())).containsExactly(wide);
            assertThatThrownBy(() -> fx.service.get(flat)).isInstanceOf(NotFoundException.class);
        }
    }

    // ------------------------------------------------------------------ helpers

    private static List<UUID> ids(List<AnnouncementView> views) {
        return views.stream().map(AnnouncementView::id).toList();
    }

    private static void assertTargetRejected(Runnable call) {
        assertThatThrownBy(call::run)
                .isInstanceOfSatisfying(ValidationException.class, e ->
                        assertThat(e.getFieldErrors()).extracting(ApiFieldError::field).contains("targetId"));
    }

    private void assertNothingCreated() {
        assertThat(fx.store).isEmpty();
        assertThat(fx.sent).isEmpty();
        verify(fx.repo, never()).saveAndFlush(any());
        verify(fx.audit, never()).record(any());
    }
}
